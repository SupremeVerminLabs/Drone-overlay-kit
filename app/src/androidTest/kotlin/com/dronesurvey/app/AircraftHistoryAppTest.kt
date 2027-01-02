package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.core.Flight
import com.dronesurvey.core.LatLon
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith

/** Flight log › How each drone has flown, with made-up saved flights put in the log's memory only (none is written to the phone). */
@RunWith(AndroidJUnit4::class)
class AircraftHistoryAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(what: String, ok: () -> Boolean) { runCatching { compose.waitUntil(15_000) { ok() } }; check(ok()) { "aircraft history: $what" } }
    private fun fits(where: String) { checkNoTextCutVertically(where); checkNothingScrolls(where) }
    private fun open() {
        openMenuTool(MenuCategory.RECORDS, "menu-flight-log"); waitFor("the flight log") { shown("flight-log-panel") }
        compose.onAllNodes(hasTestTag("aircraft-history")).onFirst().let { runCatching { it.performScrollTo() }; it.performClick() }; walkSettle()
        waitFor("the panel") { shown("history-panel") }
    }

    private fun flights(): List<Flight> {
        val now = System.currentTimeMillis()
        fun f(daysAgo: Int, watts: Double, drone: String, fw: String?, demo: Boolean = false) = (now - daysAgo * 86_400_000L - 600_000).let { s ->
            Flight(s, s + 600_000, demo, drone, LatLon(38.9071, -120.8388), landed = true, startBatteryPct = 95, endBatteryPct = 62 + daysAgo % 3, batterySerial = "SN1",
                energyWh = watts / 6, poweredSecExact = 600.0, flownM = 2000.0, firmware = fw) }
        return listOf(f(1, 58.0, "Mavic Air 2", "01.01.0610"), f(2, 60.0, "Mavic Air 2", "01.01.0610"), f(3, 62.0, "Mavic Air 2", "01.01.0610"),
            f(4, 61.0, "Mavic Air 2", "01.01.0610"), f(5, 59.0, "Mavic Air 2", "01.01.0610"), f(6, 48.0, "Mini 2", null), f(7, 10.0, "Demo drone", null, demo = true))
    }

    private fun walk(scale: String) {
        launch()
        @Suppress("UNCHECKED_CAST") val log = Ds.field(Ds.app().flightLog, "_flights").get(Ds.app().flightLog) as MutableStateFlow<List<Flight>>
        walkSettle()
        val before = log.value
        try {
            compose.runOnUiThread { log.value = flights() }
            open()
            compose.runOnUiThread { log.value = flights().filter { it.demo } }
            waitFor("the empty page") { shown("history-empty") }
            check(!shown("history-aircraft")) { "demo flights count as real ones" }
            fits("history, empty, $scale")
            compose.runOnUiThread { log.value = flights() }
            waitFor("the aircraft") { shown("history-aircraft") }
            check(shown("history-limits")) { "it doesn't say it is for reading only" }
            walkSettle(); Ds.shot("history_$scale"); fits("history, $scale")
            scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }; walkSettle()
            check(shown("flight-log-panel") && !shown("history-panel")) { "Back doesn't return to the flight log" }
        } finally { compose.runOnUiThread { log.value = before } }
        assertNoProblems("aircraft history, $scale")
    }

    @Test fun showsWhatTheFlightsSay() = walk("normal")

    @Test fun holdsAtLargeText() {
        Ds.shell("settings put system font_scale 1.3")
        try { Thread.sleep(1500); walk("large") } finally { Ds.shell("settings put system font_scale 1.0") }
    }
}
