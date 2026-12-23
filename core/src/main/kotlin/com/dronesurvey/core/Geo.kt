package com.dronesurvey.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A point on the ground: WGS84 degrees. */
data class LatLon(val lat: Double, val lon: Double) {
    val valid: Boolean get() = lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
}

/** Spherical-earth helpers. Good to well under a metre over the few kilometres a Mini 2 or Mavic Air 2 can fly. */
object Geo {
    const val EARTH_RADIUS_M = 6_371_008.8

    fun rad(d: Double) = d * PI / 180.0
    fun deg(r: Double) = r * 180.0 / PI

    /** Wraps any angle into 0 until 360. */
    fun norm360(d: Double): Double { val r = d % 360.0; return if (r < 0) r + 360.0 else r }

    /** Wraps any angle into -180 until 180. */
    fun norm180(d: Double): Double { val r = norm360(d); return if (r >= 180.0) r - 360.0 else r }

    /** Great-circle distance in metres. */
    fun distanceM(a: LatLon, b: LatLon): Double {
        val dLat = rad(b.lat - a.lat); val dLon = rad(b.lon - a.lon)
        val h = sin(dLat / 2).let { it * it } + cos(rad(a.lat)) * cos(rad(b.lat)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Initial bearing from [a] to [b], degrees clockwise from true north, 0 until 360. */
    fun bearingDeg(a: LatLon, b: LatLon): Double {
        val p1 = rad(a.lat); val p2 = rad(b.lat); val dl = rad(b.lon - a.lon)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return norm360(deg(atan2(y, x)))
    }

    /** The point [distM] metres from [from] along [bearingDeg]. */
    fun destination(from: LatLon, bearingDeg: Double, distM: Double): LatLon {
        val d = distM / EARTH_RADIUS_M; val b = rad(bearingDeg)
        val p1 = rad(from.lat); val l1 = rad(from.lon)
        val p2 = asin(sin(p1) * cos(d) + cos(p1) * sin(d) * cos(b))
        val l2 = l1 + atan2(sin(b) * sin(d) * cos(p1), cos(d) - sin(p1) * sin(p2))
        return LatLon(deg(p2), norm180(deg(l2)))
    }

    /** East and north offsets in metres of [p] from [origin] (flat local plane; fine within a few km). */
    fun toEastNorth(origin: LatLon, p: LatLon): Pair<Double, Double> {
        val north = rad(p.lat - origin.lat) * EARTH_RADIUS_M
        val east = rad(norm180(p.lon - origin.lon)) * EARTH_RADIUS_M * cos(rad(origin.lat))
        return east to north
    }

    /** Inverse of [toEastNorth]. */
    fun fromEastNorth(origin: LatLon, east: Double, north: Double): LatLon {
        val lat = origin.lat + deg(north / EARTH_RADIUS_M)
        val lon = origin.lon + deg(east / (EARTH_RADIUS_M * cos(rad(origin.lat))))
        return LatLon(lat, norm180(lon))
    }
}
