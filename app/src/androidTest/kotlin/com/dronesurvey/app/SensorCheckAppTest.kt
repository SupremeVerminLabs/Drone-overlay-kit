package com.dronesurvey.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.core.DemoSim
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Menu › Aircraft › Sensor check on the demo drone: readings and readiness, a pretend compass calibration, the gimbal check on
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
        openMenuTool(MenuCategory.AIRCRAFT, "menu-sensors")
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

        // a pretend compass calibration on the Calibrate tab: the steps first, then DJI's stages as they come
        tap("sensor-tab-calibrate")
        tap("calib-compass")
        waitFor("compass steps shown") { shown("calib-intro") }
        Ds.shot("sensor_2_compass_steps")
        tap("calib-start")
        waitFor("compass calibration under way") { has("turn it a full circle", substring = true) }
        Ds.shot("sensor_3_compass_turning")
        waitFor("compass calibration done", 20_000) { has("Compass calibrated.") }

        // the gimbal check on a working gimbal (Gimbal tab): it moves and the picture follows
        tap("sensor-tab-gimbal")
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
        check(waitWarning("the gimbal may be blocked", 15_000) || warningSays("overloaded")) { "the gimbal fault isn't in the warnings" }
        Ds.shot("sensor_6_banner")
        compose.runOnUiThread { Ds.demoDrone().demoGimbalFault(false) }
        assertNoProblems("sensor check")
    }

    /** The warning lines are read in full at the real font scale 1.3 (pack 02 U03): the flying compass warning keeps "Fly it home carefully". */
    @Test fun sensorWarningsFitAtLargeFont() {
        Ds.shell("settings put system font_scale 1.3")
        try {
            Thread.sleep(1500)
            val s = launch()
            var scale = 0f
            s.onActivity { scale = it.resources.configuration.fontScale }
            check(kotlin.math.abs(scale - 1.3f) < 0.01f) { "the activity runs at font scale $scale, not 1.3" }
            waitFor("demo drone flying") { Ds.app().telemetry.value.flying }
            compose.runOnUiThread { Ds.demoDrone().demoCompassFault(true) }
            check(waitWarning("Compass problem", 15_000)) { "no compass warning" }
            Ds.shot("sensor_7_compass_large_font")
            checkNoTextCutVertically("large font compass warning on the pill")
            // the whole line, with what to do about it, is in the list
            openWarnings()
            check(has("Fly it home carefully", substring = true)) { "the compass warning lost what to do about it" }
            val line = compose.onNode(hasText("Compass problem", substring = true) and hasAnyAncestor(hasTestTag("warning-list")), useUnmergedTree = true)
            checkReadable("compass warning", line, "large font")
            checkNoTextCutVertically("large font compass warning in the list")
            closeWarnings()
            compose.runOnUiThread { Ds.demoDrone().demoCompassFault(false) }
        } finally {
            runCatching { scenario?.close() }; scenario = null
            Ds.shell("settings put system font_scale 1.0")
            Thread.sleep(1000)
        }
        assertNoProblems("sensor warnings at large font")
    }
}
