package com.dronesurvey.core

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Where the sun is: true compass direction (0 = north) and height above the horizon, both in degrees. */
data class SunPosition(val azimuthDeg: Double, val elevationDeg: Double)

/**
 * One local day's sun times (pack 03 N). Golden hour is an estimate: the evening one starts when the sun drops below
 * 6 degrees, on a flat horizon. A ridge can shade a portal much earlier, so the app labels it as an estimate.
 * Null times mean the sun doesn't cross that height that day (far north or south).
 */
data class SunDay(
    val sunriseMs: Long?, val sunsetMs: Long?,
    /** Morning golden hour ends (sun climbs past 6 degrees). */
    val morningGoldenEndMs: Long?,
    /** Evening golden hour starts (sun drops below 6 degrees). */
    val eveningGoldenStartMs: Long?,
    val alwaysUp: Boolean = false, val alwaysDown: Boolean = false,
)

/** NOAA's solar position equations, good to about a minute for times and a fraction of a degree for direction. */
object Sun {
    const val HORIZON_DEG = -0.833 // the sun's upper edge on the horizon, with average refraction
    const val GOLDEN_DEG = 6.0

    fun position(timeMs: Long, at: LatLon): SunPosition {
        val jd = timeMs / 86_400_000.0 + 2440587.5
        val t = (jd - 2451545.0) / 36525.0
        val l0 = Geo.norm360(280.46646 + t * (36000.76983 + t * 0.0003032))
        val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val mr = Geo.rad(m)
        val c = sin(mr) * (1.914602 - t * (0.004817 + 0.000014 * t)) + sin(2 * mr) * (0.019993 - 0.000101 * t) + sin(3 * mr) * 0.000289
        val omega = Geo.rad(125.04 - 1934.136 * t)
        val lambda = Geo.rad(l0 + c - 0.00569 - 0.00478 * sin(omega))
        val eps0 = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
        val eps = Geo.rad(eps0 + 0.00256 * cos(omega))
        val decl = asin(sin(eps) * sin(lambda))
        val y = tan(eps / 2).let { it * it }
        val l0r = Geo.rad(l0)
        val eqTimeMin = 4 * Geo.deg(y * sin(2 * l0r) - 2 * e * sin(mr) + 4 * e * y * sin(mr) * cos(2 * l0r) - 0.5 * y * y * sin(4 * l0r) - 1.25 * e * e * sin(2 * mr))
        val utcMin = ((timeMs % 86_400_000L + 86_400_000L) % 86_400_000L) / 60_000.0
        val tst = ((utcMin + eqTimeMin + 4 * at.lon) % 1440 + 1440) % 1440
        val ha = Geo.rad(tst / 4 - 180)
        val lat = Geo.rad(at.lat)
        val cosZen = (sin(lat) * sin(decl) + cos(lat) * cos(decl) * cos(ha)).coerceIn(-1.0, 1.0)
        val elev = 90 - Geo.deg(acos(cosZen))
        val az = Geo.norm360(Geo.deg(atan2(sin(ha), cos(ha) * sin(lat) - tan(decl) * cos(lat))) + 180)
        return SunPosition(az, elev)
    }

    /**
     * The sun times for the date that [dayMs] falls on in [zone], over the site's own solar day (local solar noon of that
     * date plus and minus 12 hours), so sunrise, golden hour and sunset always belong to the same day at the site even when
     * the phone's clock is set to another time zone. Show the times in the phone's zone.
     */
    fun day(dayMs: Long, at: LatLon, zone: TimeZone): SunDay {
        val local = Calendar.getInstance(zone).apply { timeInMillis = dayMs }
        val utcNoon = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear(); set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH), 12, 0, 0)
        }.timeInMillis
        val solarNoon = utcNoon - (at.lon * 4 * 60_000).toLong()
        val start = solarNoon - 12 * 3_600_000L
        val end = solarNoon + 12 * 3_600_000L
        val step = 5 * 60_000L
        fun elev(ms: Long) = position(ms, at).elevationDeg
        fun crossing(level: Double, rising: Boolean): Long? {
            var a = start; var ea = elev(a)
            while (a < end) {
                val b = minOf(a + step, end); val eb = elev(b)
                if (rising && ea < level && eb >= level || !rising && ea >= level && eb < level) {
                    var lo = a; var hi = b
                    repeat(20) { val mid = (lo + hi) / 2; val em = elev(mid); if ((em >= level) == rising) hi = mid else lo = mid }
                    return (lo + hi) / 2
                }
                a = b; ea = eb
            }
            return null
        }
        val rise = crossing(HORIZON_DEG, true)
        val set = crossing(HORIZON_DEG, false)
        val noonish = (start until end step 30 * 60_000L).maxOf { elev(it) }
        val lowest = (start until end step 30 * 60_000L).minOf { elev(it) }
        return SunDay(rise, set, crossing(GOLDEN_DEG, true), crossing(GOLDEN_DEG, false),
            alwaysUp = rise == null && set == null && lowest > HORIZON_DEG, alwaysDown = rise == null && set == null && noonish < HORIZON_DEG)
    }

    /** "238° SW": a true bearing with its compass point. */
    fun bearingText(deg: Double): String {
        val names = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val d = Geo.norm360(deg)
        return "${Math.round(d) % 360}° ${names[(((d + 22.5) % 360) / 45).toInt()]}"
    }
}
