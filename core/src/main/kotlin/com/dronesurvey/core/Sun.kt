package com.dronesurvey.core

import java.util.Locale
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

data class SunCall(val verdict: Verdict, val reasons: List<String>) {
    val line: String get() = "Sun for mapping: ${verdict.label}"
}

/** Where the sun is, and whether the light suits mapping photos. Advice only: nothing here blocks anything. */
object Sun {
    /** Below this height the sun casts shadows over 2.7 times as long as things are tall, which hide ground and move during a flight. */
    const val LOW_DEG = 20.0
    /** A mapping flight is checked over this long, so a sun that will be low before the end is warned about at the start. */
    const val FLIGHT_MS = 30 * 60_000L

    /** Height above the horizon and compass direction (clockwise from true north), degrees. The usual low-precision formulas: within about a degree. */
    fun position(p: LatLon, epochMs: Long): Pair<Double, Double> {
        val d = epochMs / 86_400_000.0 - 10_957.5 // days since noon on 1 January 2000 (UTC)
        val g = Geo.rad(357.529 + 0.98560028 * d)
        val l = Geo.rad(280.459 + 0.98564736 * d + 1.915 * sin(g) + 0.020 * sin(2 * g))
        val e = Geo.rad(23.439 - 0.00000036 * d)
        val ra = atan2(cos(e) * sin(l), cos(l)); val dec = asin(sin(e) * sin(l))
        val hourAngle = Geo.rad(280.46061837 + 360.98564736629 * d + p.lon) - ra
        val lat = Geo.rad(p.lat)
        val elev = asin(sin(lat) * sin(dec) + cos(lat) * cos(dec) * cos(hourAngle))
        val az = atan2(-sin(hourAngle), cos(lat) * tan(dec) - sin(lat) * cos(hourAngle))
        return Geo.deg(elev) to Geo.norm360(Geo.deg(az))
    }

    /** How many times longer than its height a shadow is, with the sun [elevDeg] up. */
    fun shadowRatio(elevDeg: Double): Double = 1.0 / tan(Geo.rad(elevDeg))

    fun call(p: LatLon?, nowMs: Long): SunCall {
        if (p == null || !p.valid) return SunCall(Verdict.UNKNOWN, listOf("No position yet."))
        val (now, az) = position(p, nowMs)
        val later = position(p, nowMs + FLIGHT_MS).first
        val nowText = String.format(Locale.US, "Sun %.0f° up in the %s", now, WindAloft.compass(az))
        fun shadows(e: Double) = String.format(Locale.US, "shadows %.1f times as long as things are tall", shadowRatio(e))
        return when {
            now <= 0.0 -> SunCall(Verdict.NO_GO, listOf("The sun is down: mapping photos will be too dark and noisy."))
            now < LOW_DEG -> SunCall(Verdict.CAUTION, listOf("$nowText: low, so ${shadows(now)}. Long shadows hide ground and shift between photos."))
            later < LOW_DEG -> SunCall(Verdict.CAUTION, listOf(String.format(Locale.US, "$nowText, but down to %.0f° within 30 min: shadows grow during the flight.", later.coerceAtLeast(0.0))))
            else -> SunCall(Verdict.GO, listOf("$nowText: ${shadows(now)}."))
        }
    }
}
