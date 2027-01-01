package com.dronesurvey.core

import kotlin.math.hypot

/**
 * On-screen sticks (default off): two touch sticks that fly through the automated-sticks guard as [Motion.Hand], so the same
 * arm, 5-second warning, STOP, remote-stick takeover and lockouts apply. The guard has no demo-or-simulator condition for
 * [Motion.Hand], so since Dec 31 (8798975b) they fly the demo drone, DJI's simulator or a real drone; untested in real flight.
 * The touch maths started from Codex's VirtualJoystickView (Dec 29): centre dead zone, rescaled so the edge of the zone is
 * zero, not a jump.
 */
object ScreenSticks {
    /** Share of the stick's travel that counts as centred. */
    const val DEAD_ZONE = 0.08
    /** Expo: 0 is a straight line, 1 a pure cube. 0.6 makes small survey corrections easier while the edge stays full speed. */
    const val EXPO = 0.6
    /** Both sticks centred for this long: the session brakes and gives the drone back to the remote. */
    const val IDLE_MS = 20_000L

    /** A touch offset from the stick's centre (x right, y up, any unit) to a position from -1 to 1 on each axis. */
    fun normalize(x: Double, y: Double, radius: Double, deadZone: Double = DEAD_ZONE): Pair<Double, Double> {
        if (!x.isFinite() || !y.isFinite() || !radius.isFinite() || radius <= 0.0 || !deadZone.isFinite()) return 0.0 to 0.0
        val d = hypot(x, y)
        val zone = deadZone.coerceIn(0.0, 0.95)
        if (d <= radius * zone) return 0.0 to 0.0
        val m = ((d / radius - zone) / (1.0 - zone)).coerceIn(0.0, 1.0)
        return x / d * m to y / d * m
    }

    /** The usual RC expo curve: soft near the centre, the same sign, and exactly ±1 at the edge. */
    fun expo(v: Double, k: Double = EXPO): Double {
        if (!v.isFinite()) return 0.0
        val x = v.coerceIn(-1.0, 1.0)
        val e = k.coerceIn(0.0, 1.0)
        return (1 - e) * x + e * x * x * x
    }

    /**
     * Mode 2: left stick turns (x) and climbs (y), right stick flies sideways (x) and forward (y). A full right stick asks for
     * [maxMs] (the pilot's top speed for on-screen sticks; second phone sticks keep the old cap); the guard still caps it.
     */
    fun command(s: StickPositions, k: Double = EXPO, maxMs: Double = StickCommand.MAX_HORIZONTAL_MS): StickCommand = StickCommand(
        forwardMs = expo(s.rightY, k) * maxMs,
        rightMs = expo(s.rightX, k) * maxMs,
        upMs = expo(s.leftY, k) * StickCommand.MAX_VERTICAL_MS,
        yawDegS = expo(s.leftX, k) * StickCommand.MAX_YAW_DEG_S,
    ).clamped(maxMs)
}
