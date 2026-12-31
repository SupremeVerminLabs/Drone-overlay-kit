package com.dronesurvey.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.dronesurvey.core.Geo
import com.dronesurvey.core.HeightTile
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.SyntheticTerrain
import com.dronesurvey.core.Terrarium
import com.dronesurvey.core.TileId
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Ground heights for whole areas, for the synthetic view: AWS Terrain Tiles (terrarium PNGs, USGS 3DEP in the US, about 15 m
 * pixels at zoom 13). Tiles are kept on the phone (filesDir/terrain-tiles, oldest dropped past [MAX_DISK_BYTES]) and the
 * newest few decoded in memory. Areas saved in Going offline answer first. Reading never blocks on the network: [heightAt]
 * answers from what is already loaded, and [ensure] fetches what an area needs.
 */
class TerrainTiles(context: Context, private val offline: OfflineHeights?) {
    private val dir = File(context.filesDir, "terrain-tiles").apply { mkdirs() }
    private val mem = object : LinkedHashMap<String, HeightTile>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, HeightTile>?): Boolean = size > MAX_MEM_TILES
    }
    private val failedAt = ConcurrentHashMap<String, Long>()
    private val gate = Semaphore(3)

    /** Height above sea level at [p] from a saved offline area or a loaded tile; null when neither has it (nothing is fetched). */
    fun heightAt(p: LatLon): Double? {
        offline?.let { o -> runCatching { o.heightAt(p) }.getOrNull() }?.let { return it }
        val id = Terrarium.tileOf(p)
        val t = synchronized(mem) { mem[id.key] } ?: return null
        return t.heightAt(p)
    }

    /** Loads every tile within [radiusM] of [center] (phone first, then the network), nearest first. Returns how many are ready. */
    suspend fun ensure(center: LatLon, radiusM: Double): Int = coroutineScope {
        Terrarium.tilesAround(center, radiusM).map { id -> async(Dispatchers.IO) { tile(id) != null } }.awaitAll().count { it }
    }

    private suspend fun tile(id: TileId): HeightTile? {
        synchronized(mem) { mem[id.key] }?.let { return it }
        val file = File(dir, id.key.replace('/', '_') + ".png")
        if (file.isFile) {
            val t = runCatching { decode(id, file.readBytes()) }.getOrNull()
            if (t != null) { file.setLastModified(System.currentTimeMillis()); synchronized(mem) { mem[id.key] = t }; return t }
            file.delete()
        }
        failedAt[id.key]?.let { if (System.currentTimeMillis() - it < RETRY_MS) return null }
        if (LocalData.on.value) return null   // tiles already on the phone only
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                try {
                    val c = URL(id.url).openConnection() as HttpURLConnection
                    c.connectTimeout = 8000; c.readTimeout = 15000
                    c.setRequestProperty("User-Agent", "DroneSurvey Android app")
                    val code = c.responseCode
                    if (code != 200) throw IllegalStateException("HTTP $code")
                    val bytes = c.inputStream.use { it.readBytes() }
                    val t = decode(id, bytes) ?: throw IllegalStateException("unreadable tile")
                    val tmp = File(dir, file.name + ".tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(file)) tmp.delete()
                    trimDisk()
                    synchronized(mem) { mem[id.key] = t }
                    failedAt.remove(id.key)
                    t
                } catch (e: Exception) {
                    failedAt[id.key] = System.currentTimeMillis()
                    Log.w("DroneSurvey/Terrain", "tile ${id.key} failed: ${e.message}")
                    null
                }
            }
        }
    }

    private fun decode(id: TileId, bytes: ByteArray): HeightTile? {
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888; inPremultiplied = false }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        try {
            if (bmp.width != bmp.height || bmp.width < 2) return null
            val n = bmp.width
            val px = IntArray(n * n)
            bmp.getPixels(px, 0, n, 0, 0, n, n)
            return HeightTile(id, n, FloatArray(n * n) { Terrarium.decodeArgb(px[it]) })
        } finally { bmp.recycle() }
    }

    @Synchronized private fun trimDisk() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".png") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_BYTES) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= MAX_DISK_BYTES * 3 / 4) break
            total -= f.length(); f.delete()
        }
    }

    companion object {
        const val MAX_MEM_TILES = 16
        const val MAX_DISK_BYTES = 80L * 1024 * 1024
        /** A tile that failed isn't asked for again for this long (no signal, or no tile there). */
        const val RETRY_MS = 5 * 60_000L
        /** Tiles are fetched this far round the drone: a little past the synthetic view's far grid. */
        const val AREA_M = 2200.0
    }
}

/**
 * The synthetic view's height grids round the drone, sampled again once it has moved [SyntheticTerrain.RESAMPLE_M] from their
 * centre. Sampling and downloads run off the main thread; the screen only reads [terrain].
 */
class SyntheticTerrainSource(private val tiles: TerrainTiles, private val scope: CoroutineScope) {
    private val _terrain = MutableStateFlow<SyntheticTerrain?>(null)
    val terrain: StateFlow<SyntheticTerrain?> = _terrain
    private var job: Job? = null

    /** The takeoff ground from the same heights as the grids (so they agree), or null while not loaded. */
    fun heightAt(p: LatLon): Double? = tiles.heightAt(p)

    fun update(center: LatLon) {
        if (!center.valid) return
        val cur = _terrain.value
        if (cur != null && Geo.distanceM(cur.origin, center) < SyntheticTerrain.RESAMPLE_M && cur.fine.coverage >= 0.999 && cur.coarse.coverage >= 0.999) return
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.Default) {
            // what's already on the phone first, so something shows at once; then fetch the rest and sample again
            _terrain.value = SyntheticTerrain.sample(center) { tiles.heightAt(it) }
            val ready = runCatching { tiles.ensure(center, TerrainTiles.AREA_M) }.getOrDefault(0)
            if (ready > 0) _terrain.value = SyntheticTerrain.sample(center) { tiles.heightAt(it) }
        }
    }
}
