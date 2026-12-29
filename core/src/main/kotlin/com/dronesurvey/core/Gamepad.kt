package com.dronesurvey.core

/**
 * A Bluetooth game controller's buttons for the camera, so a second hand (or a gloved one) can shoot without the screen.
 * Camera and gimbal only: no button ever flies the drone, takes off, lands or returns home.
 */
enum class PadAction(val label: String) {
    SHUTTER("Photo, or start / stop video"), MODE("Photo / video mode"),
    TILT_UP("Tilt up 10°"), TILT_DOWN("Tilt down 10°"), LEVEL("Camera level"), STRAIGHT_DOWN("Camera straight down"),
    ZOOM_IN("Zoom in"), ZOOM_OUT("Zoom out"),
}

object Gamepad {
    // Android's KeyEvent codes (kept here so the mapping is tested without Android)
    const val DPAD_UP = 19; const val DPAD_DOWN = 20
    const val BUTTON_A = 96; const val BUTTON_B = 97; const val BUTTON_X = 99; const val BUTTON_Y = 100
    const val BUTTON_L1 = 102; const val BUTTON_R1 = 103

    private val KEYS = mapOf(
        BUTTON_A to PadAction.SHUTTER, BUTTON_B to PadAction.MODE, BUTTON_X to PadAction.LEVEL, BUTTON_Y to PadAction.STRAIGHT_DOWN,
        DPAD_UP to PadAction.TILT_UP, DPAD_DOWN to PadAction.TILT_DOWN, BUTTON_L1 to PadAction.ZOOM_OUT, BUTTON_R1 to PadAction.ZOOM_IN,
    )

    fun action(keyCode: Int): PadAction? = KEYS[keyCode]

    /** Many controllers send the D-pad as a hat axis instead of keys: up or down once it passes half way. */
    fun hat(previousY: Float, y: Float): PadAction? = when {
        y < -0.5f && previousY >= -0.5f -> PadAction.TILT_UP
        y > 0.5f && previousY <= 0.5f -> PadAction.TILT_DOWN
        else -> null
    }

    /** The next zoom step up or down from [current] among [ZoomFlow.FACTORS]; null at the end. */
    fun zoomStep(current: Double?, up: Boolean): String? {
        val f = ZoomFlow.FACTORS
        val at = f.indexOfFirst { kotlin.math.abs(it.toDouble() - (current ?: 1.0)) < 0.05 }.takeIf { it >= 0 } ?: 0
        return f.getOrNull(if (up) at + 1 else at - 1)
    }

    /** One line per button, for the quick guide. */
    val GUIDE = listOf("A: photo, or start / stop video", "B: photo / video mode", "X: camera level", "Y: camera straight down",
        "D-pad up / down: tilt 10°", "LB / RB: zoom out / in")
}
