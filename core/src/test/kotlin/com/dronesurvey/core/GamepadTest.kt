package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GamepadTest {
    @Test fun buttonsAreCameraOnly() {
        assertEquals(PadAction.SHUTTER, Gamepad.action(Gamepad.BUTTON_A))
        assertEquals(PadAction.TILT_DOWN, Gamepad.action(Gamepad.DPAD_DOWN))
        assertNull(Gamepad.action(108))   // Start: nothing
        assertEquals(8, PadAction.entries.size)
    }

    @Test fun hatFiresOncePerPush() {
        assertEquals(PadAction.TILT_UP, Gamepad.hat(0f, -1f))
        assertNull(Gamepad.hat(-1f, -1f))
        assertEquals(PadAction.TILT_DOWN, Gamepad.hat(0f, 0.9f))
        assertNull(Gamepad.hat(0.9f, 0f))
    }

    @Test fun zoomStepsAndStopsAtTheEnds() {
        assertEquals("2", Gamepad.zoomStep(1.0, up = true))
        assertEquals("4", Gamepad.zoomStep(2.0, up = true))
        assertNull(Gamepad.zoomStep(4.0, up = true))
        assertNull(Gamepad.zoomStep(null, up = false))
        assertEquals("1", Gamepad.zoomStep(2.0, up = false))
    }
}
