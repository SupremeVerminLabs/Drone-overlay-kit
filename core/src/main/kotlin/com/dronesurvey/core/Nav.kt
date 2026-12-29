package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// Vincenty's inverse and the nav calculator from FieldSurveyCamera's core Nav.kt (the same owner's project); only the
// angle helpers changed to this kit's Geo, and points are LatLon.

data class GeodesicResult(val distanceM: Double, val initialBearingDeg: Double, val finalBearingDeg: Double)

/** Vincenty's inverse formula on WGS84 (sub-millimetre; null if it fails to converge for near-antipodal points). */
object Geodesic {
    private const val A = 6_378_137.0
    private const val F = 1 / 298.257223563
    private const val B = A * (1 - F)

    fun inverse(lat1: Double, lon1: Double, lat2: Double, lon2: Double): GeodesicResult? {
        val l = Math.toRadians(lon2 - lon1)
        val u1 = atan((1 - F) * tan(Math.toRadians(lat1))); val u2 = atan((1 - F) * tan(Math.toRadians(lat2)))
        val sinU1 = sin(u1); val cosU1 = cos(u1); val sinU2 = sin(u2); val cosU2 = cos(u2)
        var lambda = l
        var iter = 0
        var sinSigma: Double; var cosSigma: Double; var sigma: Double; var cosSqAlpha: Double; var cos2SigmaM: Double
        var sinLambda: Double; var cosLambda: Double
        do {
            sinLambda = sin(lambda); cosLambda = cos(lambda)
            sinSigma = sqrt((cosU2 * sinLambda) * (cosU2 * sinLambda) + (cosU1 * sinU2 - sinU1 * cosU2 * cosLambda) * (cosU1 * sinU2 - sinU1 * cosU2 * cosLambda))
            if (sinSigma == 0.0) return GeodesicResult(0.0, 0.0, 0.0)
            cosSigma = sinU1 * sinU2 + cosU1 * cosU2 * cosLambda
            sigma = atan2(sinSigma, cosSigma)
            val sinAlpha = cosU1 * cosU2 * sinLambda / sinSigma
            cosSqAlpha = 1 - sinAlpha * sinAlpha
            cos2SigmaM = if (cosSqAlpha != 0.0) cosSigma - 2 * sinU1 * sinU2 / cosSqAlpha else 0.0
            val c = F / 16 * cosSqAlpha * (4 + F * (4 - 3 * cosSqAlpha))
            val prev = lambda
            lambda = l + (1 - c) * F * sinAlpha * (sigma + c * sinSigma * (cos2SigmaM + c * cosSigma * (-1 + 2 * cos2SigmaM * cos2SigmaM)))
            if (abs(lambda - prev) < 1e-12) break
        } while (++iter < 200)
        if (iter >= 200) return null
        val uSq = cosSqAlpha * (A * A - B * B) / (B * B)
        val bigA = 1 + uSq / 16384 * (4096 + uSq * (-768 + uSq * (320 - 175 * uSq)))
        val bigB = uSq / 1024 * (256 + uSq * (-128 + uSq * (74 - 47 * uSq)))
        val deltaSigma = bigB * sinSigma * (cos2SigmaM + bigB / 4 * (cosSigma * (-1 + 2 * cos2SigmaM * cos2SigmaM) -
            bigB / 6 * cos2SigmaM * (-3 + 4 * sinSigma * sinSigma) * (-3 + 4 * cos2SigmaM * cos2SigmaM)))
        val s = B * bigA * (sigma - deltaSigma)
        val a1 = atan2(cosU2 * sinLambda, cosU1 * sinU2 - sinU1 * cosU2 * cosLambda)
        val a2 = atan2(cosU1 * sinLambda, -sinU1 * cosU2 + cosU1 * sinU2 * cosLambda)
        return GeodesicResult(s, Geo.norm360(Math.toDegrees(a1)), Geo.norm360(Math.toDegrees(a2)))
    }
}

/** Point-to-point results for the nav calculator. Heights are metres above sea level when known. */
data class NavResult(val distanceM: Double, val bearingDeg: Double, val backBearingDeg: Double, val heightDiffM: Double?, val slopeDeg: Double?, val slopeDistanceM: Double?)

object NavCalc {
    fun between(lat1: Double, lon1: Double, h1: Double?, lat2: Double, lon2: Double, h2: Double?): NavResult {
        val g = Geodesic.inverse(lat1, lon1, lat2, lon2)
        val (d, b, back) = if (g != null) Triple(g.distanceM, g.initialBearingDeg, Geo.norm360(g.finalBearingDeg + 180))
            else LatLon(lat1, lon1).let { p1 -> val p2 = LatLon(lat2, lon2); Triple(Geo.distanceM(p1, p2), Geo.bearingDeg(p1, p2), Geo.norm360(Geo.bearingDeg(p1, p2) + 180)) }
        val dh = if (h1 != null && h2 != null) h2 - h1 else null
        return NavResult(d, b, back, dh, dh?.let { Math.toDegrees(atan2(it, d)) }, dh?.let { sqrt(d * d + it * it) })
    }

    fun between(a: LatLon, ha: Double?, b: LatLon, hb: Double?): NavResult = between(a.lat, a.lon, ha, b.lat, b.lon, hb)

    /** The point [distanceM] from [from] towards [bearingDeg] (a sphere: within about 0.3% of the ellipsoid, fine for field work). */
    fun project(from: LatLon, bearingDeg: Double, distanceM: Double): LatLon = Geo.destination(from, bearingDeg, distanceM)
}
