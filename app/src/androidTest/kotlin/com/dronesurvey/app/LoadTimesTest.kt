package com.dronesurvey.app

import android.os.SystemClock
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.app.ui.MenuCategory
import kotlinx.coroutines.cancel
import org.junit.Test
import org.junit.runner.RunWith

/**
 * How long the app takes to open and to open its heavier panels, in demo mode at the OnePlus Nord / Galaxy S20 FE screen
 * size (1080 x 2400 at 420 dpi). Prints "load time:" lines into the CI log; fails only if the app doesn't open at all.
 * Software-rendered CI emulator times are slower than a phone's, but compare well between runs.
 */
@RunWith(AndroidJUnit4::class)
class LoadTimesTest : DemoAppTestBase() {
    private val times = mutableListOf<String>()
    private fun note(what: String, ns: Long) { val line = "load time: $what ${ns / 1_000_000} ms"; times += line; Ds.log(line) }
    private inline fun <T> timed(what: String, block: () -> T): T { val t0 = SystemClock.elapsedRealtimeNanos(); return block().also { note(what, SystemClock.elapsedRealtimeNanos() - t0) } }

    private val inMenu = hasAnyAncestor(hasTestTag("menu-panel"))

    /**
     * Samples the main thread's stack every 5 ms while [block] runs and logs the app's own methods seen most often (each
     * counted once per sample, so a composable counts with everything it calls) and the methods most often on top.
     */
    private fun <T> profiled(what: String, block: () -> T): T {
        val main = android.os.Looper.getMainLooper().thread
        val incl = HashMap<String, Int>(); val top = HashMap<String, Int>()
        var samples = 0
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val sampler = Thread {
            while (running.get()) {
                val st = main.stackTrace
                if (st.isNotEmpty()) {
                    samples++
                    st.firstOrNull()?.let { val k = "${it.className}.${it.methodName}"; top[k] = (top[k] ?: 0) + 1 }
                    st.filter { it.className.startsWith("com.dronesurvey") && !it.className.contains("LoadTimesTest") }
                        .map { "${it.className.substringAfterLast('.')}.${it.methodName}" }.toSet()
                        .forEach { incl[it] = (incl[it] ?: 0) + 1 }
                }
                Thread.sleep(5)
            }
        }.apply { isDaemon = true; start() }
        try { return block() } finally {
            running.set(false); sampler.join(500)
            Ds.log("load hot: $what, $samples samples, app methods: " + incl.entries.sortedByDescending { it.value }.take(18).joinToString(" | ") { "${it.key} ${it.value}" })
            Ds.log("load hot: $what, on top: " + top.entries.sortedByDescending { it.value }.take(8).joinToString(" | ") { "${it.key} ${it.value}" })
        }
    }

    /** Launch to the flying screen showing the demo drone, split into Android opening the screen and the first full frame. */
    private fun timedLaunch(label: String): ActivityScenario<MainActivity> {
        Ds.seed(demo = true)
        val t0 = SystemClock.elapsedRealtimeNanos()
        val s = profiled("$label, screen opened") { ActivityScenario.launch(MainActivity::class.java) }
        scenario = s
        val t1 = SystemClock.elapsedRealtimeNanos()
        profiled("$label, flying screen drawn") {
            compose.waitUntil(30_000) { Ds.appOrNull()?.source?.value is DemoDrone && has("DEMO") }
            compose.waitForIdle()
        }
        val t2 = SystemClock.elapsedRealtimeNanos()
        note("$label, screen opened (AppState built)", t1 - t0)
        note("$label, flying screen drawn", t2 - t1)
        note("$label, total", t2 - t0)
        return s
    }

    @Test fun startupAndPanelTimes() {
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        val info = Ds.ctx.applicationInfo
        Ds.log("load time: build debuggable=${info.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0}, " +
            "baseline profile in APK=${runCatching { Ds.ctx.assets.open("dexopt/baseline.prof").close(); true }.getOrDefault(false)} 0 ms")
        try {
            Ds.shell("wm size 1080x2400"); Ds.shell("wm density 420"); Thread.sleep(2000)

            // first launch in this test process (classes not loaded yet), then a second one with them loaded
            var s = timedLaunch("first launch")
            s.close(); scenario = null; Ds.resetApp(); Thread.sleep(1000)
            s = timedLaunch("second launch")

            timed("menu open") { profiled("menu open") { compose.onNodeWithTagClick("top-menu") } }
            val panels = listOf(
                MenuCategory.LAYERS to "Map layers", MenuCategory.LAYERS to "KML / KMZ files", MenuCategory.CAMERA to "Camera overlays",
                MenuCategory.LAYERS to "Airports", MenuCategory.LAYERS to "Fly zones",
                MenuCategory.MISSIONS to "Full survey mode", MenuCategory.RECORDS to "Survey records", MenuCategory.MISSIONS to "Open mission",
                MenuCategory.MISSIONS to "New mission", MenuCategory.SHARE to "Second phone",
                MenuCategory.SAFETY to "Pre-flight checklist", MenuCategory.SAFETY to "Flight weather", MenuCategory.AIRCRAFT to "Obstacle sensors",
                MenuCategory.RECORDS to "Flight log", MenuCategory.AIRCRAFT to "Battery power",
                MenuCategory.LAYERS to "Going offline", MenuCategory.SETTINGS to "About", MenuCategory.SETTINGS to "Quick guide",
            )
            for ((cat, row) in panels) {
                openMenu(cat)
                val node = compose.onNode(hasText(row) and hasClickAction() and inMenu)
                runCatching { node.performScrollTo() }
                timed("panel ${cat.label} > $row") { profiled("panel $row") { node.performClick(); compose.waitForIdle() } }
                closePanel(s)
            }
            s.close(); scenario = null

            // the app's shared state on its own (no screen), then its parts one by one, all on the main thread as the app does
            Ds.resetApp()
            val ctx = Ds.ctx
            Ds.instr.runOnMainSync {
                val a = timed("AppState alone") { profiled("AppState alone") { AppState(ctx) } }
                runCatching { (Ds.field(a, "demo").get(a) as DemoDrone?)?.stop() }
                a.scope.cancel()
                timed("part SettingsStore") { com.dronesurvey.app.data.SettingsStore(ctx) }
                val oh = timed("part OfflineHeights") { com.dronesurvey.app.data.OfflineHeights(ctx) }
                val el = timed("part Elevation") { com.dronesurvey.app.data.Elevation(ctx, oh) }
                timed("part TerrainTiles") { com.dronesurvey.app.data.TerrainTiles(ctx, oh) }
                timed("part PhoneGps") { com.dronesurvey.app.data.PhoneGps(ctx) }
                timed("part AirportData") { com.dronesurvey.app.data.AirportData(ctx) }
                timed("part KmlLibrary") { com.dronesurvey.app.data.KmlLibrary(ctx, el) }
                timed("part VoiceNoteStore") { com.dronesurvey.app.data.VoiceNoteStore(ctx) }
                timed("part OfflineMaps") { com.dronesurvey.app.data.OfflineMaps(ctx) }
                timed("part Updater") { com.dronesurvey.app.update.Updater(ctx) }
                timed("part SurveyLog") { com.dronesurvey.app.data.SurveyLog(ctx) }
                timed("part SurveyModeStore") { com.dronesurvey.app.data.SurveyModeStore(ctx) }
                timed("part ControlPoints") { com.dronesurvey.app.data.ControlPoints(ctx) }
                timed("part SiteStore") { com.dronesurvey.app.data.SiteStore(ctx) }
                timed("part FlightTestStore") { com.dronesurvey.app.data.FlightTestStore(ctx) }
                timed("part InspectionNotes") { com.dronesurvey.app.data.InspectionNotes(ctx) }
                timed("part FlightLog") { com.dronesurvey.app.data.FlightLog(ctx) }
                timed("part FlightTracks") { com.dronesurvey.app.data.FlightTracks(ctx) }
                timed("part RemoteIdScanner") { com.dronesurvey.app.data.RemoteIdScanner(ctx) }
                timed("part PhoneMaps") { com.dronesurvey.app.data.PhoneMaps(ctx) }
                timed("part CompanionClient") { com.dronesurvey.app.companion.CompanionClient(ctx) }
            }
        } finally {
            runCatching { scenario?.close() }; scenario = null
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        Ds.log("load times: ${times.size} lines")
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onNodeWithTagClick(tag: String) {
        onNode(hasTestTag(tag)).performClick(); waitForIdle()
    }
}
