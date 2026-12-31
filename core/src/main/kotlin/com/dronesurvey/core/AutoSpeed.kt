package com.dronesurvey.core

import java.util.Locale
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The pilot's top speed for automated flight (legs, fly-through lines, Return along my path, on-screen sticks), and the rule that
 * keeps it safe: above [StickCommand.MAX_HORIZONTAL_MS] the drone may only fly toward where a fresh obstacle sensor reading covers
 * the way, and only as fast as it can still stop before the nearest thing that sensor sees (or before the end of its range).
 * Anywhere else (no sensor that way, stale readings, a drone without front sensors) it stays at the old 3 m/s cap.
 *
 * Second phone sticks and second phone short moves keep their own slower limits (RemoteSticks, CoPilot).
 */
object AutoSpeed {
    /** About 11 mph. Drones without front sensors stay at [StickCommand.MAX_HORIZONTAL_MS]. */
    const val DEFAULT_MS = 5.0
    const val MIN_MS = 1.0
    const val STEP_MS = 0.5
    /** Sensor lag, the app's tick and the link, before braking starts. */
    const val REACT_S = 1.0
    /** Planned braking, well under what DJI's own brake manages in normal mode. */
    const val BRAKE_MS2 = 2.5
    /** Room left between the stopped drone and the thing seen. */
    const val MARGIN_M = 3.0
    /** Readings this far either side of the way the drone moves count too. */
    const val SIDE_DEG = 15.0

    /** Distance to stop from [v] m/s: reaction, braking, margin. */
    fun stopM(v: Double): Double = v * REACT_S + v * v / (2 * BRAKE_MS2) + MARGIN_M

    /** The fastest speed that still stops within [d] metres (the inverse of [stopM]); 0 when [d] is inside the margin. */
    fun speedToStopWithin(d: Double): Double {
        if (d <= MARGIN_M) return 0.0
        return BRAKE_MS2 * (-REACT_S + sqrt(REACT_S * REACT_S + 2 * (d - MARGIN_M) / BRAKE_MS2))
    }

    /** The front sensor, or null for a drone without one (Mini 2, Mini SE, unknown drones). */
    fun front(model: DroneModel): ObstacleSensor? = Obstacles.sensors(model).firstOrNull { it.dir == SensorDir.FRONT }

    /**
     * The fastest top speed the pilot can pick for [model]: what stops inside the front sensor's precise range, no faster than the
     * drone's normal-mode top speed or [StickCommand.CEILING_MS] (DJI's virtual sticks take up to 15 m/s), in [STEP_MS] steps.
     * Without a front sensor: [StickCommand.MAX_HORIZONTAL_MS].
     */
    fun maxMs(model: DroneModel): Double {
        val f = front(model) ?: return StickCommand.MAX_HORIZONTAL_MS
        val normal = DroneSpecs.of(model)?.normalMs ?: return StickCommand.MAX_HORIZONTAL_MS
        val v = minOf(speedToStopWithin(f.maxM), normal, StickCommand.CEILING_MS)
        return max(StickCommand.MAX_HORIZONTAL_MS, floor(v / STEP_MS) * STEP_MS)
    }

    /** The pilot's [chosen] top speed, kept between [MIN_MS] and this drone's [maxMs]. */
    fun topMs(model: DroneModel, chosen: Double): Double =
        (if (chosen.isFinite()) chosen else DEFAULT_MS).coerceIn(MIN_MS, maxMs(model))

    /**
     * How fast [c] may move across right now: never limited below [StickCommand.MAX_HORIZONTAL_MS]; above it only where a fresh
     * reading from a sensor that looks the way the drone moves allows it. [wallMs] is the phone's clock the readings are stamped
     * with (null: readings aren't used, so no extra speed).
     */
    fun allowedMs(c: StickCommand, model: DroneModel, scan: ObstacleScan?, wallMs: Long?): Double {
        val base = StickCommand.MAX_HORIZONTAL_MS
        if (hypot(c.forwardMs, c.rightMs) <= base || scan == null || wallMs == null) return base
        val way = Math.toDegrees(atan2(c.rightMs, c.forwardMs))
        val s = Obstacles.sensors(model).firstOrNull { it.sees(way) } ?: return base
        val at = scan.sensorAtMs[s.dir] ?: return base
        if (wallMs - at !in 0..Obstacles.STALE_MS) return base
        val seen = listOf(-SIDE_DEG, 0.0, SIDE_DEG).map { way + it }.filter { s.sees(it) }.mapNotNull { scan.at(it) }.minOrNull()
        return max(base, speedToStopWithin(min(seen ?: s.maxM, s.maxM)))
    }

    /** One line for the setting: the speed, and the room it needs to stop. */
    fun describe(topMs: Double): String =
        String.format(Locale.US, "%s (%.1f m/s) · stops within %s", Units.mph(topMs), topMs, Units.ft(stopM(topMs)))
}
