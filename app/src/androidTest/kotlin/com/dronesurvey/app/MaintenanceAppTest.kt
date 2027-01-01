package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.Flight
import com.dronesurvey.core.ServicePart
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Flight log > Aircraft (Matrice-style maintenance records): totals per drone, hours since each part was marked serviced,
 * "check due" past the rule-of-thumb interval, and Mark serviced. The real flights are put in memory only, so no other
 * test's battery book sees them. Nothing goes to the drone.
 */
@RunWith(AndroidJUnit4::class)
class MaintenanceAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun aircraftSectionShowsTotalsAndMarksAPartServiced() {
        launch()
        val app = Ds.app()
        @Suppress("UNCHECKED_CAST")
        val log = Ds.field(app.flightLog, "_flights").get(app.flightLog) as MutableStateFlow<List<Flight>>
        val hour = 3_600_000L
        val t0 = System.currentTimeMillis() - 30 * hour
        // 24 half-hour flights = 12 h, past the propellers' 10 h but not the general check's 20 h
        val real = List(24) { i -> Flight(t0 + i * hour, t0 + i * hour + 30 * 60_000L, false, "Test Air 2", null, landed = true, flownM = 2000.0) }
        log.value = (log.value + real).sortedByDescending { it.startMs }

        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-records").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-flight-log").performScrollTo().performClick(); compose.waitForIdle()
        compose.waitUntil(10_000) { shown("aircraft") }; compose.waitForIdle()
        check(has("24 flights, 12.0 h in the air", substring = true)) { "the aircraft totals aren't shown" }
        check(has("Propellers: 12.0 h since the first flight (not marked yet) · check due")) { "propellers past 10 h aren't marked check due" }
        check(!has("General check: 12.0 h since the first flight (not marked yet) · check due")) { "the general check is due before 20 h" }
        check(has("not DJI figures", substring = true)) { "the caption doesn't say the intervals are rules of thumb" }
        Ds.shot("maint_1_aircraft"); checkNoTextCutVertically("aircraft")

        // ServicePart order: propellers first
        compose.onAllNodesWithTag("aircraft-mark").onFirst().performClick(); compose.waitForIdle()
        check(app.flightLog.serviced.value.containsKey(ServicePart.PROPELLERS.key("Test Air 2"))) { "Mark serviced didn't store the time" }
        check(has("Propellers: 0.0 h since serviced", substring = true)) { "the propellers' hours didn't restart" }
        Ds.shot("maint_2_marked")

        log.value = log.value - real.toSet()
        assertNoProblems("maintenance")
    }
}
