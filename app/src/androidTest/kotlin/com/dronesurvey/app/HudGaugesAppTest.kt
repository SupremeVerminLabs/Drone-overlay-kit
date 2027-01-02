package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.HudGauge
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The flight gauges (core/FlightGauges.kt) on the demo drone: battery to get home, height above ground, footprint and wind
 * show while flying, front overlap once mapping photos are taken, each switch in Camera overlays hides its own gauge, and
 * the cards stay inside the centre, clear of the flight column and the right rail. Demo mode only.
 */
@RunWith(AndroidJUnit4::class)
class HudGaugesAppTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun gauge(g: HudGauge) = "hud-${g.name.lowercase()}"
    private fun waitTag(tag: String, ms: Long = 15_000) = runCatching { compose.waitUntil(ms) { tagged(tag).isNotEmpty() } }.isSuccess

    @Test fun gaugesShowInFlightAndEachSwitchHidesItsOwn() {
        val s = launch()
        // a pretend 5 m/s west wind (under the demo Air 2's warning line), hovering still so the lean gives a reading
        Ds.withSim { it.windMs = 5.0; it.windFromDeg = 270.0; it.holdHere() }
        compose.waitUntil(25_000) { Ds.app().windAloft.value != null }
        for (g in listOf(HudGauge.HOME_BATTERY, HudGauge.ABOVE_GROUND, HudGauge.FOOTPRINT, HudGauge.WIND))
            check(waitTag(gauge(g))) { "${g.label} isn't on the flying screen" }
        check(tagged(gauge(HudGauge.OVERLAP)).isEmpty()) { "overlap shows without mapping photos" }
        // the rangefinder card: where the middle of the picture lands (level ground in the demo when no USGS tiles load)
        check(waitTag(gauge(HudGauge.RANGE), 10_000)) { "the range card isn't on the flying screen" }
        compose.waitForIdle(); Ds.shot("hud_1_flying")

        // inside the window, clear of each other, the flight column and the rail
        val win = window(s)
        // a card that gave way to keep the camera view at most half covered (ViewCoverUi) stays in the tree but isn't placed
        val placed = HudGauge.entries.filter { g -> tagged(gauge(g)).any { it.layoutInfo.isPlaced } }
        Ds.log("gauges placed: $placed, gave way: ${HudGauge.entries.filter { tagged(gauge(it)).isNotEmpty() } - placed.toSet()}")
        check(HudGauge.HOME_BATTERY in placed) { "the home battery gauge gave way; it should be the last to go" }
        val cards = placed.mapNotNull { target(it.label, compose.onNodeWithTag(gauge(it), useUnmergedTree = true)) }
        val others = listOfNotNull(target("battery", battery()), target("Land button", button("Land")), target("Return home button", button("Return home")),
            target("Tilt up key", desc("Tilt camera up")), target("Level key", desc("Level the camera"))) +
            (if (tagged("voice-note").isNotEmpty()) listOfNotNull(target("Voice note button", compose.onNodeWithTag("voice-note", useUnmergedTree = true))) else emptyList())
        checkInsideAndUnclipped(cards, win, "gauges")
        checkNoOverlap(cards + others, "gauges")

        // mapping photos looking straight down while circling: front overlap from the last two photos
        Ds.withSim { it.cameraMode = CameraMode.PHOTO; it.gimbalPitchDeg = -90.0; Ds.field(it, "phase").set(it, DemoSim.Phase.CIRCLE) }
        compose.waitUntil(5_000) { Ds.app().telemetry.value.cameraMode == CameraMode.PHOTO }
        val app = Ds.app()
        app.survey.capture(CaptureKind.PHOTO, app.telemetry.value, true, null, 1.0)
        Thread.sleep(2_000)
        app.survey.capture(CaptureKind.PHOTO, app.telemetry.value, true, null, 1.0)
        check(waitTag(gauge(HudGauge.OVERLAP), 8_000)) { "no overlap gauge after two downward photos" }
        compose.waitForIdle(); Ds.shot("hud_2_overlap")

        // Camera overlays lists a switch for each gauge; Wind off hides only the wind arrow
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-camera").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-ar-layers").performScrollTo().performClick()
        compose.waitUntil(5_000) { tagged("ar-layers").isNotEmpty() }
        compose.onNodeWithTag("hud-switch-wind").performScrollTo(); compose.waitForIdle(); Ds.shot("hud_3_switches")
        compose.onNodeWithTag("hud-switch-wind").performClick(); compose.waitForIdle()
        check(HudGauge.WIND.name in app.settings.settings.value.hudOff) { "the Wind arrow switch didn't turn it off" }
        desc("Close").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { tagged("ar-layers").isEmpty() }
        check(tagged(gauge(HudGauge.WIND)).isEmpty()) { "the wind gauge still shows after switching it off" }
        check(tagged(gauge(HudGauge.HOME_BATTERY)).isNotEmpty()) { "switching wind off hid the home battery gauge" }
        app.settings.update { it.copy(hudOff = emptySet()) }   // back on for the other tests
        assertNoProblems("flight gauges")
    }
}
