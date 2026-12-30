package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Wind at the drone, worked out from how far it leaned while hovering. [atLeast]: it leaned past the range the figures cover. */
data class WindReading(val speedMs: Double, val fromDeg: Double, val heightM: Double, val tiltDeg: Double, val atMs: Long, val atLeast: Boolean) {
    /** "about 14 mph from the NW" (or "calm, under 2 mph"). */
    val text: String get() = if (speedMs < WindAloft.CALM_MS) "calm, under ${Units.mph(WindAloft.CALM_MS)}"
        else "${if (atLeast) "at least" else "about"} ${Units.mph(speedMs)} from the ${WindAloft.compass(fromDeg)}"
}

/**
 * Wind at the drone from its lean while it hovers still: it tilts into the wind just enough for its thrust to hold against it.
 * Advice only: nothing here flies or blocks anything.
 *
 * The model is tan(tilt) = a·v + b·v² (rotor drag grows with airspeed, body drag with its square). a and b come from DJI's own
 * figures for each drone: its top speed in S and N mode and the tilt it allows there (dji.com specs). Studies that calibrated a
 * drone against a wind meter (DJI Phantom 4: MDPI Atmosphere 13(4) 551, 2022; DJI Air 3S: EGUsphere 2026-5393) got within
 * about 0.3 to 0.5 m/s; this one is NOT calibrated that way, so it is rough: expect it off by a third or more, most in gusts.
 */
object WindAloft {
    /** Below this it is shown as calm: a level drone still reads a degree or so of tilt. */
    const val CALM_MS = 1.0
    /** Hovering, for this purpose: drifting less than this, climbing or sinking less than this, high enough to be clear of the ground's effect. */
    const val MAX_DRIFT_MS = 0.7
    const val MAX_CLIMB_MS = 0.5
    const val MIN_HEIGHT_M = 5.0
    /** It must hover this long for a reading; the lean is averaged over it, which also smooths out small gusts. */
    const val WINDOW_MS = 5_000L
    /** A reading older than this no longer raises a warning. */
    const val WARN_AGE_MS = 2 * 60_000L

    /** a, b and the steepest tilt the figures cover, per drone; null when the drone's figures aren't known. */
    private class Fit(val a: Double, val b: Double, val maxTiltDeg: Double)
    private fun fit(v1: Double, t1Deg: Double, v2: Double, t2Deg: Double): Fit {
        // two points, two unknowns: tan t = a v + b v²
        val y1 = tan(Geo.rad(t1Deg)); val y2 = tan(Geo.rad(t2Deg))
        val b = (y1 / v1 - y2 / v2) / (v1 - v2)
        return Fit(y1 / v1 - b * v1, b, maxOf(t1Deg, t2Deg))
    }
    // from each drone's top speed and tilt in its fastest and normal modes (DroneSpecs); the demo drone uses the Mini 2's
    private val fits = DroneModel.entries.associateWith { m -> DroneSpecs.of(m)?.let { fit(it.fastMs, it.fastTiltDeg, it.normalMs, it.normalTiltDeg) } }
    private fun fitFor(m: DroneModel) = fits[m]

    fun supported(m: DroneModel) = fitFor(m) != null

    /** Wind speed for a lean of [tiltDeg]; null for a drone without figures. */
    fun speedMs(tiltDeg: Double, m: DroneModel): Double? {
        val f = fitFor(m) ?: return null
        val y = tan(Geo.rad(tiltDeg.coerceIn(0.0, f.maxTiltDeg)))
        // a nearly straight-line fit (the Mini SE's) has b close to 0, where the quadratic form loses its digits
        if (kotlin.math.abs(f.b) < 1e-6) return y / f.a
        return (-f.a + sqrt(f.a * f.a + 4 * f.b * y)) / (2 * f.b)
    }

    /** The lean a drone shows hovering in [speedMs] of wind (for the demo drone). */
    fun tiltDeg(speedMs: Double, m: DroneModel): Double? = fitFor(m)?.let { f -> Geo.deg(atan(f.a * speedMs + f.b * speedMs * speedMs)) }

    fun maxTiltDeg(m: DroneModel): Double? = fitFor(m)?.maxTiltDeg

    private val POINTS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    fun compass(deg: Double): String = POINTS[((Geo.norm360(deg) + 22.5) / 45.0).toInt() % 8]

    /** The forecast's wind at [heightM]: between the 33 ft, 260 ft and 400 ft figures. Null when none is reported. */
    fun forecastAt(w: Weather, heightM: Double): Double? {
        val pts = listOfNotNull(w.windLowMs?.let { 10.0 to it }, w.wind80Ms?.let { 80.0 to it }, w.wind120Ms?.let { 120.0 to it })
        if (pts.isEmpty()) return null
        if (heightM <= pts.first().first) return pts.first().second
        for ((lo, hi) in pts.zipWithNext()) if (heightM <= hi.first) return lo.second + (hi.second - lo.second) * (heightM - lo.first) / (hi.first - lo.first)
        return pts.last().second
    }

    /** Warnings for the in-flight banner: wind near or over the drone's limit, or well over the forecast. Empty when calm or old. */
    const val WIND_STEP_MS = 2.0

    fun warnings(r: WindReading?, t: Telemetry, forecast: Weather?, nowMs: Long): List<Warning> {
        if (r == null || !t.flying || nowMs - r.atMs !in 0..WARN_AGE_MS) return emptyList()
        val limit = FlightWeather.windLimitMs(t.model)
        val at = "at ${Units.ft(r.heightM)}, from how the drone leans"
        // the demo drone's wind is pretend, so it isn't held against the real forecast
        val f = forecast?.takeIf { t.model != DroneModel.DEMO }?.let { forecastAt(it, r.heightM) }
        // an accepted wind warning comes back when the wind rises another 2 m/s (about 4.5 mph)
        val marks = WarningAcks.steps("wind", (r.speedMs / WIND_STEP_MS).toInt())
        return listOf(when {
            r.speedMs > limit -> Warning("wind-aloft", Severity.DANGER, "Wind ${r.text} $at: over the drone's ${Units.mph(limit)} limit. Come lower or head back.", marks)
            r.speedMs >= limit * 0.7 -> Warning("wind-aloft", Severity.CAUTION, "Wind ${r.text} $at: close to the drone's ${Units.mph(limit)} limit. Keep the way home short.", marks)
            f != null && r.speedMs >= f + maxOf(2.5, f * 0.4) -> Warning("wind-aloft", Severity.CAUTION, "Wind ${r.text} $at: stronger than the forecast's ${Units.mph(f)} up here.", marks)
            else -> return emptyList()
        })
    }

    /** One line for the weather panel, with its age. */
    fun line(r: WindReading, nowMs: Long): String {
        val s = ((nowMs - r.atMs) / 1000).coerceAtLeast(0)
        val age = if (s < 60) "just now" else if (s < 3600) "${s / 60} min ago" else "${s / 3600} h ago"
        return "Wind ${r.text} at ${Units.ft(r.heightM)} ($age, lean ${String.format(Locale.US, "%.0f", r.tiltDeg)}°)"
    }

    /** Turns the drone's attitude into readings. Feed it every telemetry update; it answers once the drone has hovered still for [WINDOW_MS]. */
    class Estimator {
        private class Sample(val atMs: Long, val north: Double, val east: Double, val heightM: Double)
        private val samples = ArrayDeque<Sample>()

        fun feed(t: Telemetry, nowMs: Long): WindReading? {
            val p = t.aircraftPitchDeg; val r = t.aircraftRollDeg; val yaw = t.aircraftYawDeg; val h = t.heightM
            val still = t.connected && t.stateFresh && t.flying && !t.landing && !t.goingHome && supported(t.model) &&
                p != null && r != null && yaw != null && h != null && h >= MIN_HEIGHT_M &&
                t.horizontalSpeedMs <= MAX_DRIFT_MS && abs(t.velD) <= MAX_CLIMB_MS
            // a clock that went backwards, or a gap in the updates, starts over
            if (!still || samples.lastOrNull()?.let { nowMs < it.atMs || nowMs - it.atMs > 1_000 } == true) samples.clear()
            if (!still) return null
            // leaning forward (nose down) and right, as tangents, turned from the drone's frame to north and east
            val fwd = tan(Geo.rad(-p!!)); val right = tan(Geo.rad(r!!)); val y = Geo.rad(yaw!!)
            samples.addLast(Sample(nowMs, fwd * cos(y) - right * sin(y), fwd * sin(y) + right * cos(y), h!!))
            while (nowMs - samples.first().atMs > WINDOW_MS) samples.removeFirst()
            if (nowMs - samples.first().atMs < WINDOW_MS - 500) return null
            val n = samples.sumOf { it.north } / samples.size; val e = samples.sumOf { it.east } / samples.size
            val tilt = Geo.deg(atan(hypot(n, e)))
            val v = speedMs(tilt, t.model) ?: return null
            // the drone leans into the wind, so the wind comes from the way it leans
            return WindReading(v, Geo.norm360(Geo.deg(atan2(e, n))), samples.sumOf { it.heightM } / samples.size, tilt, nowMs, tilt >= maxTiltDeg(t.model)!!)
        }
    }
}
