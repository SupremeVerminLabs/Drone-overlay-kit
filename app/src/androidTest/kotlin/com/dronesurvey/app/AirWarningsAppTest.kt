package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.data.WebCheck
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Plane
import com.dronesurvey.core.Saved
import com.dronesurvey.core.Tfr
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Temporary restrictions and nearby planes in demo mode, with a made-up TFR and planes round the demo drone (labelled as
 * samples), so the screenshots show the warnings without depending on what the FAA or the feed say today.
 */
@RunWith(AndroidJUnit4::class)
class AirWarningsAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) { compose.waitUntil(10_000) { shown(tag) }; compose.waitForIdle() }
    private fun menu(item: String) {
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-safety").performClick(); compose.waitForIdle()
        compose.onNodeWithTag(item).performScrollTo().performClick(); compose.waitForIdle()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> put(check: WebCheck<T>, value: T, at: LatLon) {
        val f = WebCheck::class.java.getDeclaredField("_saved").apply { isAccessible = true }
        (f.get(check) as MutableStateFlow<Saved<T>?>).value = Saved(value, at, System.currentTimeMillis())
    }

    private fun samples() {
        compose.waitUntil(15_000) { Ds.app().telemetry.value.position != null }
        val c = Ds.app().checkPlace() ?: Ds.app().telemetry.value.position!!
        // a square 800 m across, its near edge 500 m east of the demo circle's middle: near, not inside, and on the map
        val mid = Geo.fromEastNorth(c, 900.0, 0.0)
        val ring = listOf(-400.0 to -400.0, 400.0 to -400.0, 400.0 to 400.0, -400.0 to 400.0).map { (e, n) -> Geo.fromEastNorth(mid, e, n) }
        put(Ds.app().tfrs, listOf(Tfr("6/0001", "HAZARDS", "SAMPLE for screenshots, not a real TFR: brush fire, Dec 29 through Dec 31", listOf(ring))), c)
        put(Ds.app().traffic, listOf(
            Plane("sample1", "N123AB", Geo.fromEastNorth(c, -150.0, 350.0), 1_300, false, 85.0, 160.0, 1.0),
            Plane("sample2", "UAL123", Geo.fromEastNorth(c, -4_000.0, 6_000.0), 31_000, false, 440.0, 90.0, 1.0),
        ), c)
        compose.waitForIdle()
    }

    @Test fun warningsShowOnTheMapPanelsChecklistAndTakeoff() {
        launch()
        Ds.withSim { s -> Ds.field(s, "phase").set(s, DemoSim.Phase.GROUND); Ds.field(s, "height").set(s, 0.0) }
        samples()
        menu("menu-tfr"); waitFor("tfr-panel")
        // a live FAA lookup still running can replace the sample: put it back until the panel shows it
        for (i in 1..10) { if (has("Near a temporary flight restriction", substring = true)) break; samples(); Thread.sleep(500) }
        Ds.shot("air_1_tfr")
        check(has("Near a temporary flight restriction", substring = true)) { "the sample TFR didn't read as near" }
        checkNoTextCutVertically("tfr panel")
        desc("Close").performClick(); compose.waitForIdle()

        samples()
        menu("menu-traffic"); waitFor("traffic-panel"); Ds.shot("air_2_planes")
        // the live feed may replace the sample at any moment, so this is only logged
        Ds.log("planes panel shows sample: ${has("N123AB", substring = true)}")
        checkNoTextCutVertically("planes panel")
        desc("Close").performClick(); compose.waitForIdle()

        samples()
        menu("menu-checklist"); waitFor("checklist-panel")
        compose.onNodeWithTag("check-tfr").performScrollTo(); compose.waitForIdle(); Ds.shot("air_3_checklist")
        desc("Close").performClick(); compose.waitForIdle()

        samples()
        compose.waitUntil(10_000) { has("Take off") }
        button("Take off").performClick(); waitFor("takeoff-air"); Ds.shot("air_4_takeoff")
        holdBar("Hold to take off")
        compose.waitUntil(15_000) { Ds.simPhase() != DemoSim.Phase.GROUND }

        // in the air: the map with the orange TFR, the plane dots and the banner
        samples()
        compose.onNodeWithTag("pip-map").performClick()
        compose.waitUntil(10_000) { shown("pip-video") }
        Thread.sleep(3000)   // map tiles
        samples()
        compose.waitForIdle(); Ds.shot("air_5_map")
        Ds.log("air banner: tfr=${has("Temporary flight restriction", substring = true)} plane=${has("N123AB", substring = true)}")
        assertNoProblems("air warnings")
    }
}
