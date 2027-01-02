package com.dronesurvey.app

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.core.DemoSim
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The flight shell in demo mode: the bottom strip (stop slot, five readings, view selector), the camera rail and its adjust
 * flyout (tilt keys, zoom, camera settings), Missions in the menu, the menu's categories, the paged camera settings, the
 * map view's Lidar and Layers in the flight column, and Cancel return as an immediate tap while starting a return still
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
        for (tag in listOf("flight-details", "top-menu", "telemetry-strip", "stop-slot", "view-selector", "tilt-scale", "zoom-now", "camera-exposure"))
            check(tagged(tag).isNotEmpty()) { "'$tag' isn't on the flight screen" }
        // the top bar keeps two targets; Missions and DJI Fly are in the menu
        check(tagged("top-missions").isEmpty() && tagged("top-djifly").isEmpty()) { "Missions or DJI Fly is still in the top bar" }
        // the bottom strip runs the full width, with the stop slot at its left end and the view selector at its right
        val win = window(s)
        val strip = target("telemetry strip", compose.onNodeWithTag("telemetry-strip", useUnmergedTree = true))
        val ends = listOfNotNull(target("stop slot", compose.onNodeWithTag("stop-slot", useUnmergedTree = true)), target("view selector", compose.onNodeWithTag("view-selector")))
        val values = listOf("Height", "To home", "Speed", "Climb", "Heading").mapNotNull { target("$it value", compose.onNodeWithTag("tele-$it", useUnmergedTree = true)) }
        checkInsideAndUnclipped(ends + values + listOfNotNull(strip), win, "P07 bottom strip")
        checkNoOverlap(ends + values, "P07 bottom strip")
        for (t in ends) check(dp(t.full.height.toInt()) >= 47.5f) { "P07: ${t.name} is ${dp(t.full.height.toInt())} dp tall, under 48" }
        if (strip != null && ends.size == 2) check(strip.full.width >= win.width * 0.9f && ends[0].full.left < values.minOf { it.full.left } && ends[1].full.right > values.maxOf { it.full.right }) {
            "P07: the strip ${strip.full} doesn't run from the stop slot ${ends[0].full} to the view selector ${ends[1].full}"
        }
        checkNoTextCutVertically("P07 standard")

        // the flyout has the rest of the camera controls
        openAdjust()
        for (tag in listOf("zoom-bar", "zoom-source", "camera-settings")) check(tagged(tag).isNotEmpty()) { "'$tag' isn't in the adjust flyout" }
        for (d in listOf("Tilt camera up", "Level the camera", "Tilt camera down", "Point camera straight down"))
            check(compose.onAllNodes(hasContentDescription(d)).fetchSemanticsNodes().isNotEmpty()) { "'$d' isn't in the adjust flyout" }
        checkNoTextCutVertically("P07 adjust flyout")
        closeAdjust()

        // Menu > Missions > Open mission opens the missions panel
        openMissions()
        compose.waitUntil(5_000) { tagged("mission-panel").isNotEmpty() }
        Ds.shot("p07_2_missions")
        desc("Close").performClick(); compose.waitForIdle()
        check(tagged("mission-panel").isEmpty()) { "Close didn't close the missions panel" }

        // Menu: nine groups, each opening its tools; Back or All returns to the nine (MenuGroupsTest walks them all)
        openMenuGroups()
        for (c in MenuCategory.entries) check(tagged(c.tag).isNotEmpty()) { "the menu doesn't show ${c.label}" }
        Ds.shot("p07_3_menu")
        openMenu(MenuCategory.MISSIONS)
        check(tagged("menu-sticks").isNotEmpty() && tagged("menu-mission").isNotEmpty()) { "Missions doesn't list automated sticks and missions" }
        Ds.shot("p07_4_menu_missions")
        checkNoTextCutVertically("P07 menu")
        closeMenu()

        // camera settings: the EV tile opens Exposure; with a warning up the sheet is shorter and pages ("1 OF 2")
        compose.onNodeWithTag("camera-exposure").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { tagged("camera-panel").isNotEmpty() }
        Ds.shot("p07_6_camera_exposure")
        desc("Close").performClick(); compose.waitForIdle()
        landingRequestWithTwoWarnings()
        openAdjust(); compose.onNodeWithTag("camera-settings").performClick(); compose.waitForIdle()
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
        runCatching { compose.waitUntil(10_000) { tagUp("stop-return") } }
        check(Ds.simPhase().name.startsWith("RTH")) { "the hold didn't start the demo return (phase ${Ds.simPhase()})" }
        Ds.shot("p07_10_returning_stop")
        compose.onNodeWithTag("stop-return", useUnmergedTree = true).performClick()
        runCatching { compose.waitUntil(8_000) { !Ds.simPhase().name.startsWith("RTH") } }
        check(!Ds.simPhase().name.startsWith("RTH") || Ds.simPhase() == DemoSim.Phase.GROUND) { "Cancel return didn't stop the demo return at once (phase ${Ds.simPhase()})" }
        check(!has("Hold to cancel", substring = true) && !has("Hold to stop", substring = true)) { "Cancel return asked for a hold" }
        compose.waitForIdle()
        Ds.shot("p07_11_after_stop")
        assertNoProblems("P07 map and stop")
    }
}
