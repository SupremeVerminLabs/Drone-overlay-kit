package com.dronesurvey.app.data

import android.content.Context
import android.util.Log
import com.dronesurvey.core.GeoBox
import com.dronesurvey.core.MapLayers
import com.dronesurvey.core.OfflineCatalog
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition

/** How the map talks to tile servers: one client that names the app and asks each server for a few tiles at a time. */
object MapNetwork {
    const val USER_AGENT = "DroneSurvey Android app (github.com/SupremeVerminLabs/DroneSurvey-releases)"
    /** Tiles fetched from one server at once, for the live map and offline downloads together. */
    const val PER_HOST = 6
    /** Map tiles looked at stay on the phone up to this size, apart from saved offline areas (MapLibre's default is 50 MB). */
    const val VIEWED_CACHE_BYTES = 300L * 1024 * 1024
    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        MapLibre.getInstance(context.applicationContext)
        val client = OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = PER_HOST; maxRequests = 24 })
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)   // USGS draws lidar pictures on request
            .addInterceptor { chain ->
                LocalData.check("Map downloads")   // a second lock behind setConnected below
                chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
            }
            .build()
        HttpRequestUtil.setOkHttpClient(client)
        runCatching {
            OfflineManager.getInstance(context.applicationContext).setMaximumAmbientCacheSize(VIEWED_CACHE_BYTES, null)
        }.onFailure { Log.w("DroneSurvey/Offline", "cache size not set: ${it.message}") }
        applyLocalData(LocalData.on.value)
    }

    /** Local data mode on: MapLibre only reads tiles already on the phone. Off: it follows the phone's own connection again. */
    fun applyLocalData(on: Boolean) {
        if (!installed) return   // install() applies it once MapLibre is set up
        runCatching { MapLibre.setConnected(if (on) false else null) }.onFailure { Log.w("DroneSurvey/Offline", "map connection not set: ${it.message}") }
    }
}

/**
 * Map tiles saved for offline use, through MapLibre's own offline store. Each saved area is one MapLibre offline region whose
 * style holds only the layers picked for it, so only those are downloaded. The live map asks for exactly the same tile
 * addresses, so it finds the saved tiles by itself when there's no signal. Progress and sizes are kept in a small index
 * (offline-maps.json), because MapLibre only reports them while a download runs.
 */
class OfflineMaps(private val context: Context) {
    data class Area(
        val regionId: Long, val name: String, val box: GeoBox, val zMin: Int, val zMax: Int, val layers: List<String>, val savedMs: Long,
        val done: Long = 0, val required: Long = 0, val bytes: Long = 0, val complete: Boolean = false, val running: Boolean = false, val error: String? = null,
    )

    private val styleDir = File(context.filesDir, "offline-styles").apply { mkdirs() }
    private val indexFile = File(context.filesDir, "offline-maps.json")
    private val manager by lazy { OfflineManager.getInstance(context.applicationContext) }
    private val regions = HashMap<Long, OfflineRegion>()

    private val _areas = MutableStateFlow(loadIndex())
    val areas: StateFlow<List<Area>> = _areas

    init {
        // pick up the regions MapLibre has, so Resume and Delete work after the app restarts; drop index entries it no longer has
        runCatching {
            manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
                override fun onList(offlineRegions: Array<OfflineRegion>?) {
                    val list = offlineRegions ?: emptyArray()
                    list.forEach { regions[it.id] = it; restoreStyle(it) }
                    val known = list.map { it.id }.toSet()
                    val kept = _areas.value.filter { it.regionId in known }.map { it.copy(running = false) }
                    val added = list.filter { r -> kept.none { it.regionId == r.id } }.mapNotNull { fromMetadata(it) }
                    _areas.value = kept + added; saveIndex()
                }
                override fun onError(error: String) { Log.w("DroneSurvey/Offline", "listing offline areas failed: $error") }
            })
        }.onFailure { Log.w("DroneSurvey/Offline", "offline store unavailable: ${it.message}") }
    }

    val totalBytes: Long get() = _areas.value.sumOf { it.bytes }

    /** Starts saving [layerIds] for [box] at zooms [zMin]..[zMax]. [onStarted] gets the region id, or null and why not. */
    fun download(name: String, box: GeoBox, layerIds: List<String>, zMin: Int, zMax: Int, onStarted: (Long?, String?) -> Unit) {
        val layers = layerIds.mapNotNull { MapLayers.byId(it) }.filter { OfflineCatalog.byId(it.id)?.allowed == true }
        if (layers.isEmpty()) { onStarted(null, "Pick at least one map layer to save."); return }
        val styleFile = File(styleDir, "s" + System.currentTimeMillis() + ".json")
        runCatching { styleFile.writeText(styleJson(layers)) }.onFailure { onStarted(null, "Couldn't write on the phone: ${it.message}"); return }
        val bounds = LatLngBounds.Builder().include(LatLng(box.n, box.e)).include(LatLng(box.s, box.w)).build()
        // MapLibre's offline downloader fetches the style through its online file source, which can't read files on the phone
        // (a file:// style never loads, and the download sits at 0 of 1). It looks in its own store first, though, so the style
        // goes in there under an address that can never be reached on the internet.
        val styleUrl = STYLE_HOST + styleFile.name
        putStyle(styleUrl, styleFile)
        val def = OfflineTilePyramidRegionDefinition(styleUrl, bounds, zMin.toDouble(), zMax.toDouble(), 1f)
        val meta = JSONObject().put("name", name).put("s", box.s).put("w", box.w).put("n", box.n).put("e", box.e).put("zMin", zMin).put("zMax", zMax)
            .put("layers", JSONArray(layers.map { it.id })).put("style", styleFile.name).put("saved", System.currentTimeMillis())
        manager.createOfflineRegion(def, meta.toString().toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                regions[offlineRegion.id] = offlineRegion
                _areas.value = _areas.value + Area(offlineRegion.id, name, box, zMin, zMax, layers.map { it.id }, System.currentTimeMillis(), running = true)
                saveIndex()
                start(offlineRegion)
                onStarted(offlineRegion.id, null)
            }
            override fun onError(error: String) { styleFile.delete(); onStarted(null, "Couldn't start the download: $error") }
        })
    }

    /** Puts a saved area's style into MapLibre's store under [url], so the offline downloader finds it without the network. */
    private fun putStyle(url: String, file: File) = runCatching {
        val nowS = System.currentTimeMillis() / 1000
        manager.putResourceWithUrl(url, file.readBytes(), nowS, nowS + 10L * 365 * 24 * 3600, "", false)
    }.onFailure { Log.w("DroneSurvey/Offline", "style not stored for $url: ${it.message}") }

    /**
     * Areas saved by builds 92 to 107 point at a file:// style, which the downloader can't read, so they stayed at 0%. Putting the
     * same file into the store under that address lets Resume finish them.
     */
    private fun restoreStyle(r: OfflineRegion) {
        val def = r.definition as? OfflineTilePyramidRegionDefinition ?: return
        val url = def.styleURL ?: return
        val name = runCatching { JSONObject(String(r.metadata)).optString("style") }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return
        val f = File(styleDir, name)
        if (f.isFile && (url.startsWith("file://") || url.startsWith(STYLE_HOST))) putStyle(url, f)
    }

    private fun start(r: OfflineRegion) {
        r.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                update(r.id) { it.copy(done = status.completedResourceCount, required = status.requiredResourceCount, bytes = status.completedResourceSize,
                    complete = status.isComplete, running = !status.isComplete, error = null) }
                if (status.isComplete) { r.setObserver(null); r.setDownloadState(OfflineRegion.STATE_INACTIVE); saveIndex() }
            }
            override fun onError(error: OfflineRegionError) {
                // MapLibre keeps retrying by itself; this is what to show meanwhile (usually no signal or a server error)
                update(r.id) { it.copy(error = error.message) }
                Log.w("DroneSurvey/Offline", "offline area ${r.id}: ${error.reason} ${error.message}")
            }
            override fun mapboxTileCountLimitExceeded(limit: Long) {}
        })
        r.setDownloadState(OfflineRegion.STATE_ACTIVE)
    }

    fun isRunning(id: Long) = _areas.value.any { it.regionId == id && it.running }
    val anyRunning: Boolean get() = _areas.value.any { it.running }

    fun pause(id: Long) {
        regions[id]?.let { it.setObserver(null); it.setDownloadState(OfflineRegion.STATE_INACTIVE) }
        update(id) { it.copy(running = false) }; saveIndex()
    }

    fun resume(id: Long) {
        val r = regions[id] ?: return
        LocalData.blocked("Map downloads")?.let { msg -> update(id) { it.copy(error = msg) }; return }
        update(id) { it.copy(running = true, error = null) }
        start(r)
    }

    fun delete(id: Long, onDone: () -> Unit = {}) {
        val a = _areas.value.firstOrNull { it.regionId == id }
        val r = regions.remove(id)
        _areas.value = _areas.value.filter { it.regionId != id }; saveIndex()
        val style = r?.let { runCatching { JSONObject(String(it.metadata)).optString("style") }.getOrNull() }
        if (r == null) { onDone(); return }
        r.setObserver(null); r.setDownloadState(OfflineRegion.STATE_INACTIVE)
        r.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() { style?.takeIf { it.isNotEmpty() }?.let { File(styleDir, it).delete() }; onDone() }
            override fun onError(error: String) { Log.w("DroneSurvey/Offline", "deleting ${a?.name}: $error"); onDone() }
        })
    }

    private fun update(id: Long, f: (Area) -> Area) {
        _areas.value = _areas.value.map { if (it.regionId == id) f(it) else it }
        // the index is written on milestones, not on every tile
        val a = _areas.value.firstOrNull { it.regionId == id } ?: return
        if (a.done % 50 == 0L) saveIndex()
    }

    private fun fromMetadata(r: OfflineRegion): Area? = runCatching {
        val o = JSONObject(String(r.metadata))
        val l = o.getJSONArray("layers")
        Area(r.id, o.getString("name"), GeoBox(o.getDouble("s"), o.getDouble("w"), o.getDouble("n"), o.getDouble("e")), o.getInt("zMin"), o.getInt("zMax"),
            (0 until l.length()).map { l.getString(it) }, o.optLong("saved"))
    }.getOrNull()

    @Synchronized private fun saveIndex() = runCatching {
        val arr = JSONArray(_areas.value.map { a ->
            JSONObject().put("id", a.regionId).put("name", a.name).put("s", a.box.s).put("w", a.box.w).put("n", a.box.n).put("e", a.box.e)
                .put("zMin", a.zMin).put("zMax", a.zMax).put("layers", JSONArray(a.layers)).put("saved", a.savedMs)
                .put("done", a.done).put("required", a.required).put("bytes", a.bytes).put("complete", a.complete)
        })
        val tmp = File(indexFile.parentFile, indexFile.name + ".tmp"); tmp.writeText(arr.toString())
        if (!tmp.renameTo(indexFile)) { indexFile.delete(); tmp.renameTo(indexFile) }
    }

    private fun loadIndex(): List<Area> = runCatching {
        val arr = JSONArray(indexFile.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i); val l = o.getJSONArray("layers")
            Area(o.getLong("id"), o.getString("name"), GeoBox(o.getDouble("s"), o.getDouble("w"), o.getDouble("n"), o.getDouble("e")), o.getInt("zMin"), o.getInt("zMax"),
                (0 until l.length()).map { l.getString(it) }, o.optLong("saved"), o.optLong("done"), o.optLong("required"), o.optLong("bytes"), o.optBoolean("complete"))
        }
    }.getOrDefault(emptyList())

    companion object {
        /** Where saved areas' styles live in MapLibre's store. ".invalid" names can never exist on the internet (RFC 2606). */
        const val STYLE_HOST = "https://offline-styles.dronesurvey.invalid/"

        /** A style with only [layers] as raster sources, using the same tile addresses as the live map so it finds the saved tiles. */
        fun styleJson(layers: List<com.dronesurvey.core.MapLayer>): String {
            val sources = JSONObject(); val out = JSONArray()
            for (l in layers) {
                sources.put(l.id, JSONObject().put("type", "raster").put("tiles", JSONArray().put(l.tiles)).put("tileSize", l.tileSize)
                    .put("minzoom", l.minZoom).put("maxzoom", l.maxZoom).put("attribution", l.attribution))
                out.put(JSONObject().put("id", l.id).put("type", "raster").put("source", l.id))
            }
            return JSONObject().put("version", 8).put("sources", sources).put("layers", out).toString()
        }
    }
}
