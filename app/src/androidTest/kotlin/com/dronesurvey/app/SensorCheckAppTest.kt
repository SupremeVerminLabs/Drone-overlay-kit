package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.DemoSim
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Menu › Flight › Sensor check on the demo drone: readings and readiness, a pretend compass calibration, the gimbal check on
 * a working gimbal and on the demo's pretend stuck one, and the gimbal warning in the banner. Evidence for the app's side
 * only, NOT for what a real Mini 2 or Mavic Air 2 reports through DJI's SDK (FLIGHT_TESTS.md C1-C8).
 */
@RunWith(AndroidJUnit4::class)
class SensorCheckAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(what: String, ms: Long = 15_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }
        check(ok()) { "sensor check: $what" }
        compose.waitForIdle()
    }
    private fun tap(tag: String) { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo().performClick(); compose.waitForIdle() }
    private fun scrollTo(tag: String) { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo(); compose.waitForIdle() }
    private fun openPanel() {
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-flight").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-sensors").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("panel open") { shown("sensor-panel") }
    }

    @Test fun readingsCalibrationAndGimbalCheck() {
        launch()
        // on the ground, so the calibrations may start
        Ds.withSim { s -> Ds.field(s, "phase").set(s, DemoSim.Phase.GROUND); Ds.field(s, "height").set(s, 0.0) }
        waitFor("demo drone on the ground") { !Ds.app().telemetry.value.flying && Ds.app().telemetry.value.stateFresh }
        compose.runOnUiThread { Ds.demoDrone().setGimbalPitch(-30.0) {} }
        openPanel()
        check(has("Survey: ready")) { "a healthy demo drone isn't ready to survey" }
        check(has("Compass: OK")) { "compass not read" }
        Ds.shot("sensor_1_panel"); checkNoTextCutVertically("sensor panel")

        // a pretend compass calibration: the steps first, then DJI's stages as they come
        tap("calib-compass")
        waitFor("compass steps shown") { shown("calib-intro") }
        Ds.shot("sensor_2_compass_steps")
        tap("calib-start")
        waitFor("compass calibration under way") { has("turn it a full circle", substring = true) }
        Ds.shot("sensor_3_compass_turning")
        waitFor("compass calibration done", 20_000) { has("Compass calibrated.") }

        // the gimbal check on a working gimbal: it moves and the picture follows
        tap("gimbal-check")
        waitFor("gimbal check finished", 20_000) { shown("gimbal-verdict") }
        check(has("Moves normally")) { "a working demo gimbal wasn't judged normal" }
        scrollTo("gimbal-next")
        Ds.shot("sensor_4_gimbal_ok")

        // the demo's pretend stuck gimbal: DJI's message in the banner, and the check says stuck with the next steps
        tap("demo-gimbal-fault")
        waitFor("gimbal fault row") { has("Gimbal: Problem") }
        tap("gimbal-check")
        waitFor("stuck gimbal check finished", 20_000) { shown("gimbal-verdict") }
        check(has("Stuck or blocked")) { "a stuck demo gimbal wasn't judged stuck" }
        check(has("can't see dust", substring = true)) { "the stuck verdict doesn't say it can't see dust" }
        scrollTo("gimbal-next")
        Ds.shot("sensor_5_gimbal_stuck")
        desc("Close").performClick(); compose.waitForIdle()
        waitFor("gimbal warning in the banner") { has("overloaded", substring = true) }
        Ds.shot("sensor_6_banner")
        compose.runOnUiThread { Ds.demoDrone().demoGimbalFault(false) }
        assertNoProblems("sensor check")
    }
}
