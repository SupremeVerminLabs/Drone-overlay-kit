package com.dronesurvey.core

import java.util.Locale
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The pilot's top speed for automated flight (legs, fly-through lines, Return along my path, on-screen and second phone sticks).
 * The app sets no cap below the drone's own: the most is the drone's fastest mode or DJI's 15 m/s virtual stick limit,
 * whichever is lower, and the drone's flight mode limits it further (Normal mode is slower than Sport).
 *
 * [stopM] and [sensorStopMs] say how fast the drone can go and still stop inside its front sensors' range. They are shown as a
 * warning. Slowing for what the sensors see ([allowedMs]) runs only when the pilot turns it on.
 */
object AutoSpeed {
    /** About 11 mph. */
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
     * The fastest top speed the pilot can pick for [model]: its fastest (Sport) mode or DJI's virtual stick limit
     * ([StickCommand.CEILING_MS]), whichever is lower, in [STEP_MS] steps. A drone the app has no figures for: the old 3 m/s.
     */
    fun maxMs(model: DroneModel): Double {
        val fast = DroneSpecs.of(model)?.fastMs ?: return StickCommand.MAX_HORIZONTAL_MS
        return floor(min(fast, StickCommand.CEILING_MS) / STEP_MS) * STEP_MS
    }

    /** The fastest speed that still stops inside [model]'s front sensor range, in [STEP_MS] steps; null without front sensors. */
    fun sensorStopMs(model: DroneModel): Double? = front(model)?.let { floor(speedToStopWithin(it.maxM) / STEP_MS) * STEP_MS }

    /** The pilot's [chosen] top speed, kept between [MIN_MS] and this drone's [maxMs]. */
    fun topMs(model: DroneModel, chosen: Double): Double =
        (if (chosen.isFinite()) chosen else DEFAULT_MS).coerceIn(MIN_MS, maxMs(model))

    /**
     * With the pilot's obstacle slowdown on: how fast [c] may move across right now. Never limited below
     * [StickCommand.MAX_HORIZONTAL_MS]; above it only where a fresh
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

/**
 * How automated flight feels (Dec 31, Vermin: "smooth, normal, sport selection"): how hard it speeds up and brakes, how fast it
 * turns and climbs, and the top speed that picking it sets (the pilot's Top speed slider can change that afterwards).
 */
enum class FlightFeel(val label: String, val accelMs2: Double, val yawDegS: Double, val verticalMs: Double) {
    SMOOTH("Smooth", 0.8, 30.0, 2.0),
    NORMAL("Normal", 1.5, 60.0, 3.0),
    // under the guard's 4 m/s vertical limit so that limit is never the one that bites
    SPORT("Sport", 2.5, 100.0, 3.5);

    /** The top speed picking this sets for [model]: 11 mph, the drone's Normal mode speed, or its most ([AutoSpeed.maxMs]). */
    fun speedMs(model: DroneModel): Double {
        val max = AutoSpeed.maxMs(model)
        return when (this) {
            SMOOTH -> AutoSpeed.DEFAULT_MS.coerceAtMost(max)
            NORMAL -> (DroneSpecs.of(model)?.normalMs?.let { floor(it / AutoSpeed.STEP_MS) * AutoSpeed.STEP_MS } ?: AutoSpeed.DEFAULT_MS).coerceIn(AutoSpeed.MIN_MS, max)
            SPORT -> max
        }
    }

    companion object {
        fun of(name: String?): FlightFeel = entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

