package com.dronesurvey.app.data

import android.content.Context
import android.util.Log
import com.dronesurvey.core.GeoBox
import com.dronesurvey.core.GridPlace
import com.dronesurvey.core.HeightPiece
import com.dronesurvey.core.HeightPlan
import com.dronesurvey.core.HeightTiff
import com.dronesurvey.core.LatLon
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Raw ground heights saved for areas picked in Going offline: the 1 m lidar elevation (USGS 3DEP) as numbers, not pictures,
 * so height above ground and AR pin heights work with no signal. Each area is a folder under filesDir/offline-heights with one
 * file of 32-bit floats per piece (little-endian, NaN where USGS has no data) and an area.json that says where each piece sits.
 * Lookups read the four cells around a point straight from the file, so nothing big is held in memory.
 */
class OfflineHeights(context: Context) {
    data class Piece(val file: String, val place: GridPlace)
    data class Area(val id: String, val name: String, val box: GeoBox, val cellM: Double, val pieces: List<Piece>, val expected: Int, val bytes: Long, val savedMs: Long) {
        val complete: Boolean get() = pieces.size >= expected
    }

    private val root = File(context.filesDir, "offline-heights").apply { mkdirs() }
    private val _areas = MutableStateFlow(load())
    val areas: StateFlow<List<Area>> = _areas
    private val open = HashMap<String, RandomAccessFile>()

    /** Height above sea level (metres) at [p] from a saved area, newest first; null where nothing saved covers it. */
    fun heightAt(p: LatLon): Double? {
        for (a in _areas.value.asReversed()) {
            if (!a.box.contains(p)) continue
            for (pc in a.pieces) {
                if (!pc.place.contains(p)) continue
                val h = synchronized(open) {
                    val raf = open.getOrPut("${a.id}/${pc.file}") { RandomAccessFile(File(File(root, a.id), pc.file), "r") }
                    val buf = ByteArray(4)
                    runCatching { pc.place.sample(p) { c, r -> raf.seek(4L * (r.toLong() * pc.place.cols + c)); raf.readFully(buf); ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).float } }.getOrNull()
                }
                if (h != null) return h
            }
        }
        return null
    }

    fun covers(p: LatLon): Boolean = _areas.value.any { a -> a.box.contains(p) && a.pieces.any { it.place.contains(p) } }

    val totalBytes: Long get() = _areas.value.sumOf { it.bytes }

    /**
     * Downloads raw heights for [box], one piece at a time (polite to USGS, and a weak signal only loses one piece). Pieces
     * already saved under [id] are skipped, so running it again finishes an area that stopped part way. [progress] gets
     * (pieces done, pieces in all, bytes saved). Returns null when every piece was saved, otherwise why not.
     */
    suspend fun download(id: String, name: String, box: GeoBox, cellM: Double, cancelled: () -> Boolean, progress: (Int, Int, Long) -> Unit): String? = withContext(Dispatchers.IO) {
        val pieces = HeightPlan.pieces(box, cellM)
        if (pieces.isEmpty()) return@withContext "That area can't be saved."
        val dir = File(root, id).apply { mkdirs() }
        var area = _areas.value.firstOrNull { it.id == id } ?: Area(id, name, box, cellM, emptyList(), pieces.size, 0, System.currentTimeMillis())
        var failed = 0; var lastError: String? = null
        for ((i, pc) in pieces.withIndex()) {
            if (cancelled()) return@withContext "Stopped. The heights saved so far are kept."
            val fileName = "p$i.f32"
            if (area.pieces.any { it.file == fileName }) { progress(i + 1, pieces.size, area.bytes); continue }
            val err = runCatching { savePiece(pc, File(dir, fileName)) }.getOrElse { it.message ?: it.javaClass.simpleName }
            if (err is GridPlace) {
                area = area.copy(pieces = area.pieces + Piece(fileName, err), bytes = area.bytes + File(dir, fileName).length())
                put(area)
            } else { failed++; lastError = err.toString(); Log.w("DroneSurvey/Offline", "heights piece $i failed: $err") }
            progress(i + 1, pieces.size, area.bytes)
        }
        if (failed == 0) null else "$failed of ${pieces.size} height pieces didn't download ($lastError). Download again to fill the gaps."
    }

    /** Downloads one piece and writes it as raw floats. Returns where the heights sit, or a message saying why not. */
    private fun savePiece(pc: HeightPiece, to: File): Any {
        val c = URL(pc.url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 180_000         // USGS builds the file on request
        c.setRequestProperty("User-Agent", MapNetwork.USER_AGENT)
        val bytes = try {
            if (c.responseCode != 200) return "USGS answered HTTP ${c.responseCode}"
            c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
        val grid = HeightTiff.read(bytes, pc.place)
        if (grid.values.none { !it.isNaN() }) return "USGS has no heights here (outside the US?)"
        val tmp = File(to.parentFile, to.name + ".tmp")
        val bb = ByteBuffer.allocate(grid.values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in grid.values) bb.putFloat(v)
        tmp.writeBytes(bb.array())
        if (!tmp.renameTo(to)) { tmp.delete(); return "Couldn't save on the phone" }
        return grid.place
    }

    fun delete(id: String) {
        synchronized(open) { open.keys.filter { it.startsWith("$id/") }.forEach { k -> runCatching { open.remove(k)?.close() } } }
        _areas.value = _areas.value.filter { it.id != id }; save()
        File(root, id).deleteRecursively()
    }

    private fun put(a: Area) {
        _areas.value = _areas.value.filter { it.id != a.id } + a
        save()
    }

    @Synchronized private fun save() = runCatching {
        val arr = JSONArray()
        for (a in _areas.value) arr.put(JSONObject().put("id", a.id).put("name", a.name).put("s", a.box.s).put("w", a.box.w).put("n", a.box.n).put("e", a.box.e)
            .put("cell", a.cellM).put("expected", a.expected).put("bytes", a.bytes).put("saved", a.savedMs)
            .put("pieces", JSONArray(a.pieces.map { pc -> JSONObject().put("f", pc.file).put("c", pc.place.cols).put("r", pc.place.rows)
                .put("w", pc.place.west).put("n", pc.place.north).put("dx", pc.place.dLon).put("dy", pc.place.dLat) })))
        val f = File(root, "areas.json"); val tmp = File(root, "areas.json.tmp")
        tmp.writeText(arr.toString()); if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }.onFailure { Log.w("DroneSurvey/Offline", "heights list not saved: ${it.message}") }

    private fun load(): List<Area> = runCatching {
        val arr = JSONArray(File(root, "areas.json").readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i); val ps = o.getJSONArray("pieces")
            Area(o.getString("id"), o.getString("name"), GeoBox(o.getDouble("s"), o.getDouble("w"), o.getDouble("n"), o.getDouble("e")), o.getDouble("cell"),
                (0 until ps.length()).map { j -> val p = ps.getJSONObject(j)
                    Piece(p.getString("f"), GridPlace(p.getInt("c"), p.getInt("r"), p.getDouble("w"), p.getDouble("n"), p.getDouble("dx"), p.getDouble("dy"))) }
                    .filter { File(File(root, o.getString("id")), it.file).isFile },
                o.getInt("expected"), o.getLong("bytes"), o.getLong("saved"))
        }
    }.getOrDefault(emptyList())
}
