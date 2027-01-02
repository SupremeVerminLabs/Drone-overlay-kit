package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.core.Telemetry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith

/** The nine menu groups (Astra's flight redesign), and Going offline keeping off the flight buttons once the drone flies. */
@RunWith(AndroidJUnit4::class)
class MenuGroupsTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performScrollTo().performClick(); walkSettle() }
    private fun waitFor(tag: String) { compose.waitUntil(10_000) { shown(tag) }; compose.waitForIdle() }

    /** Every tool the old four-part menu had, and where it is now; DJI Fly came from the top bar. */
    private val tools = mapOf(
        MenuCategory.MISSIONS to listOf("menu-mission", "menu-new-mission", "menu-full-survey", "menu-sticks"),
        MenuCategory.LAYERS to listOf("menu-airports", "menu-flyzones", "menu-offline"),
        MenuCategory.CAMERA to listOf("menu-camera", "menu-exposure", "menu-ar-layers"),
        MenuCategory.SAFETY to listOf("menu-checklist", "menu-weather", "menu-airspace", "menu-tfr", "menu-traffic", "menu-remote-id"),
        MenuCategory.INSPECT to listOf("menu-inspect", "menu-measure"),
        MenuCategory.SHARE to listOf("menu-companion", "menu-live", "menu-mavlink"),
        MenuCategory.AIRCRAFT to listOf("menu-djifly", "menu-flight-status", "menu-sensors", "menu-flight-check", "menu-obstacles", "menu-power"),
        MenuCategory.RECORDS to listOf("menu-survey", "menu-survey-logging", "menu-flight-log", "menu-models"),
        MenuCategory.SETTINGS to listOf("menu-night", "menu-gamepad", "menu-guide", "menu-demo-low-battery", "menu-local-data", "menu-crash-reports"),
    )

    @Test fun nineGroupsOnOnePageAndEveryToolIsStillThere() {
        val s = launch()
        openMenuGroups()
        val win = window(s)
        for (c in MenuCategory.entries) target(c.label, compose.onNodeWithTag(c.tag))?.let { checkInsideAndUnclipped(listOf(it), win, "the nine groups") }
        check(!shown("sheet-page")) { "the nine groups don't fit on one page" }
        Ds.shot("groups_1_nine")
        for (c in MenuCategory.entries) {
            openMenu(c)
            for (t in tools.getValue(c)) check(shown(t)) { "${c.label} doesn't list $t" }
            Ds.shot("groups_2_${c.name.lowercase()}")
        }
        // Back goes to the nine, then closes the menu
        closePanel(s)
        check(shown(MenuCategory.MISSIONS.tag)) { "Back inside a group didn't return to the nine" }
        closePanel(s)
        check(!shown("menu-panel")) { "Back on the nine didn't close the menu" }
        assertNoProblems("menu groups")
    }

    @Test fun cameraAndStatusRowsOpenTheirPanelsAndMeasureClosesToTheFlightScreen() {
        launch()
        openMenu(MenuCategory.CAMERA); tap("menu-exposure"); waitFor("camera-panel")
        desc("Close").performClick(); walkSettle()
        openMenu(MenuCategory.AIRCRAFT); tap("menu-flight-status"); Ds.shot("groups_3_status")
        check(!shown("menu-panel")) { "Flight status didn't open" }
        desc("Close").performClick(); walkSettle()
        openMenu(MenuCategory.INSPECT); tap("menu-measure")
        runCatching { compose.waitUntil(15_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Close")).fetchSemanticsNodes().isNotEmpty() } }
        Ds.shot("groups_4_measure")
        assertNoProblems("menu rows")
    }

    /** The screen covers Land, Return home and STOP, so a real drone in the air closes it, from every way in. */
    @Test fun goingOfflineClosesWhenTheRealDroneFlies() {
        launch()
        openMenu(MenuCategory.LAYERS); tap("menu-offline")
        compose.waitUntil(10_000) { has("Download this area") }
        @Suppress("UNCHECKED_CAST") val real = Ds.field(DjiDrone, "_telemetry").get(DjiDrone) as MutableStateFlow<Telemetry>
        val before = real.value
        try {
            real.value = before.copy(connected = true, flying = true, motorsOn = true)
            compose.waitUntil(5_000) { !has("Download this area") }
            check(has("Land")) { "the flight buttons aren't back" }
            openMenu(MenuCategory.LAYERS); tap("menu-offline"); walkSettle()
            check(!has("Download this area")) { "Going offline opened while the drone flies" }
            Ds.shot("groups_5_offline_refused")
        } finally { real.value = before }
        walkSettle()
        assertNoProblems("going offline in the air")
    }
}
