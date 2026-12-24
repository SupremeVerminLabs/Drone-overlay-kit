package com.dronesurvey.app

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.app.drone.DemoDrone
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.RasterLayer

/**
 * Small helpers for the map and elevation acceptance tests (M01, M02, C02). Test code only; nothing here changes the app or
 * can reach a drone (demo mode is a pure-maths simulation, and DJI's SDK doesn't load on the x86_64 emulator).
 */
internal object Mk {
    const val TAG = "DroneSurvey/MapTest"   // the CI log step keeps lines that mention DroneSurvey

    val instr get() = InstrumentationRegistry.getInstrumentation()
    val ctx: Context get() = instr.targetContext

    fun log(msg: String) { Log.i(TAG, msg) }

    fun shell(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instr.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }

    fun shot(name: String) { shell("screencap -p /data/local/tmp/ds_$name.png") }

    // ---- MainActivity keeps one AppState per process (companion field "holder"); tests that seed settings drop it first

    private val holderField by lazy { MainActivity::class.java.getDeclaredField("holder").apply { isAccessible = true } }
    fun appOrNull(): AppState? = holderField.get(null) as AppState?
    fun app(): AppState = appOrNull() ?: error("MainActivity hasn't built its AppState yet")

    fun resetApp() {
        val old = appOrNull() ?: return
        runCatching { (AppState::class.java.getDeclaredField("demo").apply { isAccessible = true }.get(old) as DemoDrone?)?.stop() }
        runCatching { old.scope.cancel() }
        holderField.set(null, null)
    }

    fun seed(json: String) { ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json", json).commit() }

    fun writeKml(id: String, name: String, kml: String) {
        val dir = File(ctx.filesDir, "kml").apply { mkdirs() }
        File(dir, "$id.bin").writeText(kml)
        File(dir, "index.json").writeText("""[{"id":"$id","name":"$name","visible":true}]""")
    }

    fun clearKml() { File(ctx.filesDir, "kml").deleteRecursively() }

    // ---- network

    /** True if a plain HTTPS request to the USGS point service gets any answer at all. */
    fun online(): Boolean = runCatching {
        val c = URL("https://epqs.nationalmap.gov/v1/json?x=-120.8388&y=38.9071&wkid=4326&units=Meters").openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 4000
        c.responseCode; c.disconnect(); true
    }.getOrDefault(false)

    /** Turns wifi, mobile data and (if the shell may) airplane mode off-line; returns true once nothing answers. */
    fun goOffline(): Boolean {
        log("offline: " + shell("svc wifi disable").trim() + " | " + shell("svc data disable").trim())
        runCatching { log("airplane: " + shell("cmd connectivity airplane-mode enable").trim()) }
        repeat(10) { if (!online()) return true; Thread.sleep(1500) }
        return !online()
    }

    fun goOnline() {
        runCatching { shell("cmd connectivity airplane-mode disable") }
        shell("svc wifi enable"); shell("svc data enable")
        repeat(15) { if (online()) return; Thread.sleep(2000) }
        log("network did not come back within 30 s")
    }

    // ---- map

    fun findMapView(v: View?): MapView? = when (v) {
        null -> null
        is MapView -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findMapView(v.getChildAt(it)) }
        else -> null
    }

    fun mapOf(view: MapView): MapLibreMap {
        var map: MapLibreMap? = null
        val latch = CountDownLatch(1)
        instr.runOnMainSync { view.getMapAsync { m -> map = m; latch.countDown() } }
        check(latch.await(30, TimeUnit.SECONDS)) { "the MapView never gave its MapLibreMap" }
        return map!!
    }

    /** Waits for the style (local JSON; no tiles needed) to finish loading and returns it. */
    fun loadedStyle(map: MapLibreMap, timeoutMs: Long = 30_000): Style {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            var st: Style? = null
            instr.runOnMainSync { st = map.style?.takeIf { it.isFullyLoaded } }
            if (st != null) return st!!
            Thread.sleep(250)
        }
        error("the map style did not finish loading within $timeoutMs ms")
    }

    data class LayerInfo(val id: String, val visible: Boolean, val rasterOpacity: Float?)

    /** Every layer in drawing order (bottom first), read on the main thread. */
    fun layers(map: MapLibreMap): List<LayerInfo> {
        val out = ArrayList<LayerInfo>()
        instr.runOnMainSync {
            val st = map.style ?: return@runOnMainSync
            for (l in st.layers) out += LayerInfo(l.id, l.visibility.value != "none", (l as? RasterLayer)?.rasterOpacity?.value)
        }
        return out
    }

    fun sourceIds(map: MapLibreMap): List<String> {
        val out = ArrayList<String>()
        instr.runOnMainSync { map.style?.sources?.forEach { out += it.id } }
        return out
    }
}
