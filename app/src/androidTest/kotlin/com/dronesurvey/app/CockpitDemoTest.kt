package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.data.Appearance
import org.junit.Test
import org.junit.runner.RunWith

/**
 * GUI 2 (Astra pack 13 cockpit) on the demo drone: the flight instruments are off until Camera overlays › Flight instruments
 * turns them on; with no attitude from the drone (the demo circling) no horizon is drawn; hovering gives an attitude and the
 * horizon shows; the obstacle ring reads the demo Air 2's sensors; the instruments stay inside the window and clear of the
 * flight buttons, battery, left gauges, rail and voice note button. Camera overlays › Amber colours switches the appearance
 * on and off. Demo mode only.
 */
@RunWith(AndroidJUnit4::class)
class CockpitDemoTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun waitTag(tag: String, ms: Long = 15_000) = runCatching { compose.waitUntil(ms) { tagged(tag).isNotEmpty() } }.isSuccess

    private fun openOverlays() {
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-camera").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-ar-layers").performScrollTo().performClick()
        compose.waitUntil(5_000) { tagged("ar-layers").isNotEmpty() }
    }

    private fun closePanel() {
        desc("Close").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { tagged("ar-layers").isEmpty() }
    }

    @Test fun instrumentsAndAmber() {
        val s = launch()
        val app = Ds.app()
        check(!app.settings.settings.value.cockpit) { "the flight instruments are on before the pilot turns them on" }
        check(tagged("cockpit").isEmpty()) { "the flight instruments show with their switch off" }

        // circling: the demo drone sends no attitude then, so no horizon may be drawn
        openOverlays()
        compose.onNodeWithTag("ar-cockpit").performScrollTo().performClick(); compose.waitForIdle()
        check(app.settings.settings.value.cockpit) { "the Flight instruments switch didn't turn them on" }
        closePanel()
        check(waitTag("cockpit")) { "no flight instruments on the flying screen after switching them on" }
        compose.waitUntil(10_000) { tagged("cockpit-proximity").isNotEmpty() }
        if (app.telemetry.value.aircraftRollDeg == null)
            check(tagged("cockpit-attitude").isEmpty()) { "a horizon is drawn with no attitude from the drone" }
        compose.waitForIdle(); Ds.shot("cockpit_1_no_attitude")

        // hovering still in a light wind: the demo drone leans, so the attitude is real and the horizon shows
        Ds.withSim { it.windMs = 4.0; it.windFromDeg = 270.0; it.holdHere() }
        compose.waitUntil(20_000) { app.telemetry.value.aircraftRollDeg != null && app.telemetry.value.aircraftPitchDeg != null }
        val full = runCatching { compose.waitUntil(10_000) { tagged("cockpit-attitude").isNotEmpty() || tagged("cockpit-compact").isNotEmpty() } }.isSuccess
        check(full) { "neither the attitude nor the compact readings show while hovering" }
        if (tagged("cockpit-compact").isEmpty()) {
            check(tagged("cockpit-heading").isNotEmpty()) { "no heading tape with a live heading" }
            check(tagged("cockpit-speed").isNotEmpty() && tagged("cockpit-height").isNotEmpty()) { "a speed or height tape is missing" }
        }
        compose.waitForIdle(); Ds.shot("cockpit_2_hovering")

        // inside the window, clear of the flight buttons, battery, left gauges, rail and voice note button
        val win = window(s)
        val cockpit = listOfNotNull(target("flight instruments", compose.onNodeWithTag("cockpit", useUnmergedTree = true)))
        val others = listOfNotNull(target("Land button", button("Land")), target("Return home button", button("Return home")),
            target("battery", battery()), target("Tilt up key", desc("Tilt camera up")), target("Level key", desc("Level the camera"))) +
            (if (tagged("hud-left").isNotEmpty()) listOfNotNull(target("left gauges", compose.onNodeWithTag("hud-left", useUnmergedTree = true))) else emptyList()) +
            (if (tagged("voice-note").isNotEmpty()) listOfNotNull(target("Voice note button", compose.onNodeWithTag("voice-note", useUnmergedTree = true))) else emptyList())
        checkInsideAndUnclipped(cockpit, win, "flight instruments")
        checkNoOverlap(cockpit + others, "flight instruments")
        check(tagged("hud-right").isEmpty()) { "the right-hand gauges still show under the flight instruments" }

        // Amber on, then back to Outdoor
        openOverlays()
        compose.onNodeWithTag("ar-amber").performScrollTo().performClick(); compose.waitForIdle()
        check(app.settings.settings.value.look == Appearance.AMBER) { "the Amber switch didn't pick the Amber colours" }
        closePanel()
        compose.waitForIdle(); Ds.shot("cockpit_3_amber")
        openOverlays()
        compose.onNodeWithTag("ar-amber").performScrollTo().performClick(); compose.waitForIdle()
        check(app.settings.settings.value.look == Appearance.OUTDOOR) { "the Amber switch didn't go back to Outdoor" }
        compose.onNodeWithTag("ar-cockpit").performScrollTo().performClick(); compose.waitForIdle()
        check(!app.settings.settings.value.cockpit) { "the Flight instruments switch didn't turn them off" }
        closePanel()
        check(tagged("cockpit").isEmpty()) { "the flight instruments still show after switching them off" }
        app.settings.update { it.copy(cockpit = false, appearance = Appearance.OUTDOOR, brightSun = false) }
        assertNoProblems("flight instruments")
    }
}
