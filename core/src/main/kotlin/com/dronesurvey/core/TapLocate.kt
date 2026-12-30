package com.dronesurvey.core

import java.util.Locale
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** What a tapped spot's ground came from: USGS heights along the ray, or a level plane under the camera. */
enum class TapGround { LIDAR, FLAT }

/**
 * Where a spot tapped on the live picture lands on the ground. [likelyErrorM] is a rough "probably within" distance worked out
 * from the usual errors of these drones (GPS, compass, gimbal tilt, height); the real error can be bigger.
 */
data class TapFix(
    val position: LatLon,
    /** Flat distance from the drone to the spot. */
    val groundRangeM: Double,
    /** How far below the horizon the tapped ray points. */
    val lookDownDeg: Double,
    val ground: TapGround,
    val likelyErrorM: Double,
    /** How far the camera is above the spot (straight up), for the straight-line range. */
    val heightAboveSpotM: Double = 0.0,
    /** The spot's ground height above sea level, when the camera's own height above sea level is known. */
    val spotMslM: Double? = null,
) {
    /** Straight-line distance from the camera to the spot, as a laser rangefinder would read it. */
    val slantRangeM: Double get() = hypot(groundRangeM, heightAboveSpotM)

    /** One line for the pin's note in My spots and for the screen. */
    fun note(demo: Boolean = false, how: String = "tapped on the video"): String =
        "$how, " + Units.distance(groundRangeM) + " from the drone, likely within " + Units.distance(likelyErrorM) +
            (if (ground == TapGround.FLAT) " (assumes level ground, no ground heights here)" else " (USGS ground heights)") +
            if (demo) " (demo)" else ""

    /**
     * A short label (at most 40 characters, the second phone's pin limit) for sending this spot as a pin: the second phone's
     * pin message is { lat, lon, label }, so position.lat, position.lon and this label are all it needs.
     */
    val pinLabel: String get() = ("Tapped, ±" + Units.distance(likelyErrorM) + if (ground == TapGround.FLAT) ", level ground" else "").take(40)
}

object TapLocate {
    /** Rays flatter than this are not placed on assumed level ground: a small tilt or height error moves them a long way. */
    const val MIN_FLAT_LOOK_DOWN_DEG = FootprintCalc.MIN_LOOK_DOWN_DEG
    /** Rays flatter than this are not placed at all, even with ground heights. */
    const val MIN_LOOK_DOWN_DEG = 2.0
    const val MAX_RANGE_M = FootprintCalc.DEFAULT_MAX_RANGE_M
    /** March step along the ground; the terrain tiles are about 15 m apart, so this doesn't skip a ridge. */
    const val STEP_M = 4.0

    // usual errors (one standard deviation) of a Mini 2 / Air 2 class drone, used for the "likely within" figure
    const val GPS_ERROR_M = 2.5
    const val COMPASS_ERROR_DEG = 3.0
    const val TILT_REPORTED_ERROR_DEG = 1.0
    /** When the gimbal doesn't report its tilt (the Mini 2 often), the last tilt asked for is used. */
    const val TILT_COMMANDED_ERROR_DEG = 3.0
    const val HEIGHT_ERROR_LIDAR_M = 2.0
    /** Level ground is a guess: a gentle slope or a dip is easily this much. */
    const val HEIGHT_ERROR_FLAT_M = 5.0

    /**
     * Where the point ([x], [y]) of the picture (0..1 from the top-left, as [ScreenPoint]) meets the ground.
     * [pose].heightM is the camera's height above the ground below it (as the footprint uses). When [cameraMslM] and [groundMsl]
     * are given, the ray is followed over the USGS ground heights; if they run out along the way it falls back to level ground.
     * Null when the ray points at or near the horizon, or the pose is unusable.
     */
    fun locate(
        pose: CameraPose, fov: Fov, x: Double, y: Double, tiltReported: Boolean,
        cameraMslM: Double? = null, groundMsl: ((LatLon) -> Double?)? = null,
    ): TapFix? {
        if (!pose.position.valid || !pose.heightM.isFinite() || pose.heightM < 0.5 || x !in 0.0..1.0 || y !in 0.0..1.0) return null
        val a = CameraAxes.of(pose)
        val d = a.forward + a.right * ((2 * x - 1) * fov.tanHalfH) + a.up * ((1 - 2 * y) * fov.tanHalfV)
        val horiz = hypot(d.e, d.n)
        if (d.u >= 0 || horiz < 1e-9) return straightDown(pose, d, tiltReported)
        val lookDown = Geo.deg(atan2(-d.u, horiz))
        if (lookDown < MIN_LOOK_DOWN_DEG) return null
        val ue = d.e / horiz; val un = d.n / horiz; val drop = -d.u / horiz   // per metre along the ground
        val tiltErr = if (tiltReported) TILT_REPORTED_ERROR_DEG else TILT_COMMANDED_ERROR_DEG

        if (cameraMslM != null && cameraMslM.isFinite() && groundMsl != null) {
            march(pose.position, ue, un, drop, cameraMslM, groundMsl)?.let { (r, g) ->
                return fix(pose.position, ue, un, r, cameraMslM - g, lookDown, TapGround.LIDAR, tiltErr, HEIGHT_ERROR_LIDAR_M, g)
            }
        }
        if (lookDown < MIN_FLAT_LOOK_DOWN_DEG) return null
        val r = pose.heightM / drop
        if (r > MAX_RANGE_M) return null
        return fix(pose.position, ue, un, r, pose.heightM, lookDown, TapGround.FLAT, tiltErr, HEIGHT_ERROR_FLAT_M,
            cameraMslM?.takeIf { it.isFinite() }?.minus(pose.heightM))
    }

    /** Ground range and ground height where the ray first goes below the ground, or null if the heights run out first. */
    private fun march(origin: LatLon, ue: Double, un: Double, drop: Double, camMsl: Double, ground: (LatLon) -> Double?): Pair<Double, Double>? {
        fun gAt(r: Double) = ground(Geo.fromEastNorth(origin, ue * r, un * r))?.takeIf { it.isFinite() }
        var prev = 0.0
        val steps = ceil(MAX_RANGE_M / STEP_M).toInt()
        for (i in 1..steps) {
            val r = i * STEP_M
            val g = gAt(r) ?: return null
            if (camMsl - drop * r > g) { prev = r; continue }
            // the ray went under between prev and r: halve the gap down to a few centimetres
            var lo = prev; var hi = r
            repeat(8) {
                val mid = (lo + hi) / 2
                val gm = gAt(mid) ?: return@repeat
                if (camMsl - drop * mid > gm) lo = mid else hi = mid
            }
            return hi to (gAt(hi) ?: g)
        }
        return null
    }

    private fun fix(origin: LatLon, ue: Double, un: Double, r: Double, heightAboveHitM: Double, lookDownDeg: Double,
                    ground: TapGround, tiltErrDeg: Double, heightErrM: Double, spotMslM: Double?): TapFix {
        val th = Geo.rad(lookDownDeg)
        val h = heightAboveHitM.coerceAtLeast(0.5)
        val across = r * Geo.rad(COMPASS_ERROR_DEG)
        val alongTilt = h / (sin(th) * sin(th)) * Geo.rad(tiltErrDeg)
        val alongHeight = heightErrM / tan(th)
        val err = sqrt(GPS_ERROR_M * GPS_ERROR_M + across * across + alongTilt * alongTilt + alongHeight * alongHeight)
        return TapFix(Geo.fromEastNorth(origin, ue * r, un * r), r, lookDownDeg, ground, roundUp(err), heightAboveHitM, spotMslM)
    }

    /** A ray straight down (or any ray when the camera looks down at 90°): the spot under the drone. */
    private fun straightDown(pose: CameraPose, d: Vec3, tiltReported: Boolean): TapFix? {
        if (d.u >= 0) return null
        val tiltErr = if (tiltReported) TILT_REPORTED_ERROR_DEG else TILT_COMMANDED_ERROR_DEG
        val err = sqrt(GPS_ERROR_M * GPS_ERROR_M + (pose.heightM * Geo.rad(tiltErr)).let { it * it })
        return TapFix(pose.position, 0.0, 90.0, TapGround.FLAT, roundUp(err), pose.heightM)
    }

    /** Rounds an error up to a figure that doesn't claim more than it knows: whole metres to 10, then 5s, then 10s. */
    internal fun roundUp(m: Double): Double = when {
        m <= 10 -> ceil(m)
        m <= 50 -> ceil(m / 5) * 5
        else -> ceil(m / 10) * 10
    }

    /** "37.123456, -122.123456": the spot's coordinates as shown to the pilot. */
    fun coords(p: LatLon): String = String.format(Locale.US, "%.6f, %.6f", p.lat, p.lon)
}
