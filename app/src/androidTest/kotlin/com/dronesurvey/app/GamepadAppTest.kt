package com.dronesurvey.app

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.core.Gamepad
import org.junit.Test
import org.junit.runner.RunWith

/** A game controller's buttons tilt the demo drone's camera; a keyboard's same keys don't. The guide lists the buttons. */
@RunWith(AndroidJUnit4::class)
class GamepadAppTest : DemoAppTestBase() {
    private fun press(code: Int, source: Int = InputDevice.SOURCE_GAMEPAD) {
        val i = InstrumentationRegistry.getInstrumentation()
        val t = SystemClock.uptimeMillis()
        i.sendKeySync(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, 0, 0, 0, 0, source))
        i.sendKeySync(KeyEvent(t, t + 50, KeyEvent.ACTION_UP, code, 0, 0, 0, 0, 0, source))
        compose.waitForIdle()
    }
    private fun pitch() = Ds.app().telemetry.value.gimbalPitchDeg

    @Test fun controllerButtonsWorkTheCamera() {
        launch()
        compose.waitUntil(10_000) { pitch() != null }
        press(Gamepad.BUTTON_Y)
        runCatching { compose.waitUntil(5_000) { (pitch() ?: 0.0) < -85 } }
        check((pitch() ?: 0.0) < -85) { "Y didn't point the camera down: ${pitch()}" }
        press(Gamepad.BUTTON_X)
        runCatching { compose.waitUntil(5_000) { kotlin.math.abs(pitch() ?: -90.0) < 2 } }
        check(kotlin.math.abs(pitch() ?: -90.0) < 2) { "X didn't level the camera: ${pitch()}" }
        press(Gamepad.DPAD_DOWN)
        runCatching { compose.waitUntil(5_000) { (pitch() ?: 0.0) < -8 } }
        check((pitch() ?: 0.0) < -8) { "D-pad down didn't tilt: ${pitch()}" }
        // the same key from a keyboard is left alone
        val before = pitch()
        press(Gamepad.BUTTON_Y, InputDevice.SOURCE_KEYBOARD)
        Thread.sleep(1500)
        check(pitch() == before) { "a keyboard key moved the camera: $before -> ${pitch()}" }

        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-app").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-guide").performScrollTo().performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { has("Next") }
        // the guide is paged: Next until the controller page
        repeat(6) { if (!has("Game controller")) { button("Next").performClick(); compose.waitForIdle() } }
        check(has("Game controller")) { "the guide has no controller page" }
        compose.waitForIdle(); Ds.shot("gamepad_1_guide")
        checkNoTextCutVertically("guide controller page")
        assertNoProblems("gamepad")
    }
}
