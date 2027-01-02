package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.PowerSummary
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Menu > Aircraft > Battery power on the demo drone: off until turned on, then live watts, the flight's graph and energy per
 * minute and per km, and the flight log keeps the power figures. Demo mode only.
 */
@RunWith(AndroidJUnit4::class)
class PowerAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String, ms: Long = 10_000) { compose.waitUntil(ms) { shown(tag) }; compose.waitForIdle() }
    private fun menu(item: String, group: String = "aircraft") {
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-$group").performClick(); compose.waitForIdle()
        compose.onNodeWithTag(item).performScrollTo().performClick(); compose.waitForIdle()
    }

    @Test fun powerTabIsOffUntilTurnedOnThenShowsWattsAndTheGraph() {
        launch()
        val app = Ds.app()
        app.settings.update { it.copy(powerTab = false) }
        menu("menu-power"); waitFor("power-panel")
        check(!shown("power-live") && shown("power-on")) { "the power tab showed figures before it was turned on" }
        Ds.shot("power_1_off"); checkNoTextCutVertically("power off")

        compose.onNodeWithTag("power-on").performClick(); compose.waitForIdle()
        check(app.settings.settings.value.powerTab) { "Turn on didn't switch the power tab on" }
        waitFor("power-live")
        // circling for a while gives a graph, a distance and Wh per km
        compose.waitUntil(40_000) { (app.liveFlight.value?.flownM ?: 0.0) >= PowerSummary.MIN_KM_M && (app.liveFlight.value?.power?.size ?: 0) >= 8 }
        // then a hover in wind, so the graph steps
        Ds.withSim { it.windMs = 5.0; it.holdHere() }
        Thread.sleep(8_000)
        waitFor("power-graph"); compose.waitForIdle()
        check(compose.onAllNodesWithTag("power-stat", useUnmergedTree = true).fetchSemanticsNodes().size == 4) { "the four power figures aren't shown" }
        Ds.shot("power_2_live"); checkNoTextCutVertically("power on")

        // a lost link: the watts don't stay up as if live; the panel says how long since the last reading
        Ds.withSim { it.linkLost = true }
        compose.waitUntil(10_000) { shown("power-stale") }
        check(!shown("power-live")) { "the watts still show as live after the link dropped" }
        Thread.sleep(2_500); compose.waitForIdle(); Ds.shot("power_2b_link_lost")
        Ds.withSim { it.linkLost = false }
        waitFor("power-live")
        desc("Close").performClick(); compose.waitForIdle()

        // land: the flight log keeps the energy used
        Ds.withSim { s -> Ds.field(s, "phase").set(s, DemoSim.Phase.GROUND); Ds.field(s, "height").set(s, 0.0) }
        compose.waitUntil(10_000) { app.flightLog.flights.value.any { it.demo && it.energyWh != null && it.landed } }
        menu("menu-flight-log", "records"); waitFor("flight-row")
        compose.onAllNodesWithTag("flight-row").onFirst().performClick(); waitFor("flight-detail")
        check(has("Wh used", substring = true)) { "the flight details don't show the battery power" }
        Ds.shot("power_3_flight_log")
        app.settings.update { it.copy(powerTab = false) }
        assertNoProblems("battery power")
    }
}
