package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Menu > Aircraft > Obstacle sensors on the demo drone (laid out like a Mavic Air 2): the 3D drone with its front and back cones,
 * the demo tree and wall, a line per sensor, turning by drag, and the off-by-default switch that puts the small card on the
 * flight screen, inside the window and clear of the flight buttons and gauges. Demo mode only.
 */
@RunWith(AndroidJUnit4::class)
class ObstacleSensorsAppTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun waitTag(tag: String, ms: Long = 10_000) = runCatching { compose.waitUntil(ms) { tagged(tag).isNotEmpty() } }.isSuccess

    @Test fun panelShowsSensorsAndCardGoesOnTheFlightScreen() {
        val s = launch()
        val app = Ds.app()
        check(!app.settings.settings.value.obstacles3d) { "the flight screen card is on before the pilot turns it on" }
        check(tagged("obstacle-card").isEmpty()) { "the obstacle card shows with its switch off" }
        compose.waitUntil(15_000) { app.telemetry.value.obstacles != null }

        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-aircraft").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-obstacles").performScrollTo().performClick(); compose.waitForIdle()
        check(waitTag("obstacle-panel")) { "Obstacle sensors panel didn't open" }
        check(waitTag("obstacle-3d")) { "no 3D drone in the panel" }
        check(has("Front:", substring = true) && has("Back:", substring = true) && has("Down:", substring = true)) { "a sensor line is missing" }
        check(has("up, left and right", substring = true)) { "the panel doesn't say what isn't sensed" }
        compose.waitForIdle(); Ds.shot("obst_1_panel")

        compose.onNodeWithTag("obstacle-3d", useUnmergedTree = true).performTouchInput { swipeLeft() }
        compose.waitForIdle(); Ds.shot("obst_2_turned")

        compose.onNodeWithTag("obstacle-switch").performScrollTo().performClick(); compose.waitForIdle()
        check(app.settings.settings.value.obstacles3d) { "the flight screen switch didn't turn on" }
        desc("Close").performClick(); compose.waitForIdle()
        check(waitTag("obstacle-card")) { "no obstacle card on the flight screen after switching it on" }
        compose.waitForIdle(); Ds.shot("obst_3_card")

        val win = window(s)
        val card = listOfNotNull(target("obstacle card", compose.onNodeWithTag("obstacle-card", useUnmergedTree = true)))
        val others = listOfNotNull(target("Land button", button("Land")), target("Return home button", button("Return home")),
            target("battery", battery())) +
            (if (tagged("hud-left").isNotEmpty()) listOfNotNull(target("left gauges", compose.onNodeWithTag("hud-left", useUnmergedTree = true))) else emptyList())
        checkInsideAndUnclipped(card, win, "obstacle card")
        checkNoOverlap(card + others, "obstacle card")

        // tapping the card opens the panel again
        compose.onNodeWithTag("obstacle-card", useUnmergedTree = true).performClick(); compose.waitForIdle()
        check(waitTag("obstacle-panel")) { "tapping the card didn't open the panel" }
        app.settings.update { it.copy(obstacles3d = false) }
        assertNoProblems("obstacle sensors")
    }
}
