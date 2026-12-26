package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.DemoSim
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Astra pack 07 flight shell, in demo mode: the bottom row (view switch, five readings, zoom), the right rail (tilt scale,
 * tilt keys, camera keys) and the zoom source, the Missions button, the menu's categories, the paged camera settings, the
 * map view's Lidar and Layers in the flight column, and Stop return home as an immediate tap while starting a return still
 * needs its hold. Screenshots ds_p07_*.png. Evidence for the screen only, NOT for anything that talks to a drone.
 */
@RunWith(AndroidJUnit4::class)
class Pack07FlightTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun dp(px: Int): Float = px / Ds.ctx.resources.displayMetrics.density

    @Test fun shellPiecesMenuCategoriesAndPagedSettings() {
        val s = launch()
        compose.waitForIdle(); Thread.sleep(1500)
        Ds.shot("p07_1_standard")
        for (tag in listOf("view-switch", "telemetry-strip", "zoom-bar", "zoom-source", "tilt-scale", "tilt-zero", "camera-settings", "camera-exposure", "top-missions", "top-menu"))
            check(tagged(tag).isNotEmpty()) { "pack 07 piece '$tag' isn't on the flight screen" }
        // the bottom row's three parts are 48 dp tall and don't overlap; the old floating zoom row over the picture is gone
        val win = window(s)
        val row = listOfNotNull(target("view switch", compose.onNodeWithTag("view-switch")), target("readings", compose.onNodeWithTag("telemetry-strip", useUnmergedTree = true)),
            target("zoom strip", compose.onNodeWithTag("zoom-bar")))
        checkInsideAndUnclipped(row, win, "P07 bottom row")
        checkNoOverlap(row, "P07 bottom row")
        for (t in row) check(dp(t.full.height.toInt()) in 46f..50f) { "P07: ${t.name} is ${dp(t.full.height.toInt())} dp tall, not 48" }
        checkNoTextCutVertically("P07 standard")

        // Missions on the top bar opens the missions panel
        compose.onNodeWithTag("top-missions").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { tagged("mission-panel").isNotEmpty() }
        Ds.shot("p07_2_missions")
        compose.onNodeWithTag("top-missions").performClick(); compose.waitForIdle()
        check(tagged("mission-panel").isEmpty()) { "a second tap on Missions didn't close the panel" }

        // Menu: categories on the left, a grid on the right
        button("Menu").performClick(); compose.waitForIdle()
        check(tagged("menu-cat-map").isNotEmpty() && tagged("menu-ar-layers").isNotEmpty()) { "the menu doesn't open on Map & AR" }
        Ds.shot("p07_3_menu_map_ar")
        compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
        check(tagged("menu-survey").isNotEmpty() && tagged("menu-mission").isNotEmpty()) { "Tools doesn't list survey records and missions" }
        Ds.shot("p07_4_menu_tools")
        compose.onNodeWithTag("menu-cat-flight").performClick(); compose.waitForIdle()
        check(tagged("menu-sticks").isNotEmpty()) { "Flight doesn't list automated sticks" }
        compose.onNodeWithTag("menu-cat-app").performClick(); compose.waitForIdle()
        check(has("Bright-sun colours")) { "App doesn't list bright-sun colours" }
        Ds.shot("p07_5_menu_app")
        checkNoTextCutVertically("P07 menu")
        desc("Close").performClick(); compose.waitForIdle()

        // camera settings: the EV tile opens Exposure; with a warning up the sheet is shorter and pages ("1 OF 2")
        compose.onNodeWithTag("camera-exposure").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { tagged("camera-panel").isNotEmpty() }
        Ds.shot("p07_6_camera_exposure")
        desc("Close").performClick(); compose.waitForIdle()
        landingRequestWithTwoWarnings()
        compose.onNodeWithTag("camera-settings").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { tagged("camera-panel").isNotEmpty() }
        Thread.sleep(500); compose.waitForIdle()
        Ds.shot("p07_7_camera_paged_with_warning")
        if (tagged("sheet-page").isNotEmpty()) {
            compose.onNodeWithTag("sheet-page").performClick(); compose.waitForIdle()
            Ds.shot("p07_8_camera_page_2")
        } else Ds.log("P07: camera settings fit one page here")
        // the flight actions and the battery stay clear of the sheet
        val rail = railTargets() + listOfNotNull(target("camera sheet", compose.onNodeWithTag("camera-panel")))
        checkNoOverlap(rail, "P07 camera sheet")
        checkNoTextCutVertically("P07 camera sheet")
        desc("Close").performClick(); compose.waitForIdle()
        assertNoProblems("P07 shell")
    }

    @Test fun mapViewLidarLayersAndImmediateStop() {
        launch()
        compose.onNodeWithTag("pip-map").performClick()
        compose.waitUntil(10_000) { tagged("pip-video").isNotEmpty() }
        Thread.sleep(3000); compose.waitForIdle()
        check(has("Lidar") && has("Layers")) { "the map view has no Lidar and Layers buttons in the flight column" }
        Ds.shot("p07_9_map_view")
        compose.onNodeWithTag("pip-video").performClick(); compose.waitForIdle()

        // starting a return needs the hold; stopping it is one tap
        compose.waitUntil(10_000) { has("Return home") }
        button("Return home").performClick()
        compose.waitUntil(5_000) { has("Hold to return home", substring = true) }
        check(!Ds.simPhase().name.startsWith("RTH")) { "a tap on Return home started the return without the hold" }
        holdBar("Hold to return home")
        runCatching { compose.waitUntil(10_000) { has("Stop return home") } }
        check(Ds.simPhase().name.startsWith("RTH")) { "the hold didn't start the demo return (phase ${Ds.simPhase()})" }
        Ds.shot("p07_10_returning_stop")
        button("Stop return home").performClick()
        runCatching { compose.waitUntil(8_000) { !Ds.simPhase().name.startsWith("RTH") } }
        check(!Ds.simPhase().name.startsWith("RTH") || Ds.simPhase() == DemoSim.Phase.GROUND) { "Stop return home didn't stop the demo return at once (phase ${Ds.simPhase()})" }
        check(!has("Hold to stop return home", substring = true)) { "Stop return home asked for a hold" }
        compose.waitForIdle()
        Ds.shot("p07_11_after_stop")
        assertNoProblems("P07 map and stop")
    }
}
