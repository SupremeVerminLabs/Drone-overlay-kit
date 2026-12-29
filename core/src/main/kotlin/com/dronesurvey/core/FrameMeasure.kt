package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * One line of sight from the drone's camera through a spot of a frozen picture: where the camera was, its height above the
 * take-off point, and the compass direction and elevation of the ray (negative looks down).
 */
data class ViewRay(val origin: LatLon, val heightAboveTakeoffM: Double, val bearingDeg: Double, val elevationDeg: Double, val tiltReported: Boolean, val atMs: Long = 0)

/** An object's height from its base and top tapped on one still: [baseRangeM] is the flat distance to its base. */
data class HeightMeasure(val heightM: Double, val likelyErrorM: Double, val baseRangeM: Double, val levelGround: Boolean)

/** A ground distance between two tapped spots, with the height difference when both have USGS ground heights. */
data class GroundMeasure(val distanceM: Double, val likelyErrorM: Double, val climbM: Double?)

/** Where two lines of sight to the same thing cross: [radius95M] is a rough 95% circle; height is above the take-off point. */
data class TwoViewFix(
    val position: LatLon, val heightAboveTakeoffM: Double, val heightSpreadM: Double, val radius95M: Double,
    val crossAngleDeg: Double, val rangeFirstM: Double, val rangeSecondM: Double,
)

/**
 * Measuring on a frozen picture (FieldSurveyCamera's photographic height and multi-photo positions, worked for a drone):
 * the camera pose and field of view at the freeze turn a tapped spot into a ray, as tap to locate does. The likely-error
 * figures use the same usual drone errors as [TapLocate]; they are rough, and the real error can be bigger.
 */
object FrameMeasure {
    /** Two lines of sight closer than this (or nearly opposite) cross too flatly to place anything. */
    const val MIN_CROSS_DEG = 15.0
    /** Each ray's own compass and tilt error, and the part shared by both (the same compass on the same flight). */
    const val RANDOM_BEARING_DEG = 1.5
    const val SHARED_BEARING_DEG = 2.5
    /** How well two spots in one picture are measured against each other (the field of view's own error), as a share of the angle. */
    const val FOV_SHARE = 0.02

    /** The ray through ([x], [y]) of the picture (0..1 from the top-left) for the camera at [pose]; null for a bad pose or spot. */
    fun ray(pose: CameraPose, fov: Fov, x: Double, y: Double, heightAboveTakeoffM: Double, tiltReported: Boolean, atMs: Long = 0): ViewRay? {
        if (!pose.position.valid || !heightAboveTakeoffM.isFinite() || x !in 0.0..1.0 || y !in 0.0..1.0) return null
        val d = direction(pose, fov, x, y)
        val horiz = hypot(d.e, d.n)
        val bearing = if (horiz < 1e-9) pose.yawDeg else Geo.deg(atan2(d.e, d.n))
        return ViewRay(pose.position, heightAboveTakeoffM, Geo.norm360(bearing), Geo.deg(atan2(d.u, horiz)), tiltReported, atMs)
    }

    /** How far below the horizon the ray through ([x], [y]) points (negative above it). */
    fun lookDownDeg(pose: CameraPose, fov: Fov, x: Double, y: Double): Double {
        val d = direction(pose, fov, x, y)
        return Geo.deg(atan2(-d.u, hypot(d.e, d.n)))
    }

    private fun direction(pose: CameraPose, fov: Fov, x: Double, y: Double): Vec3 {
        val a = CameraAxes.of(pose)
        return a.forward + a.right * ((2 * x - 1) * fov.tanHalfH) + a.up * ((1 - 2 * y) * fov.tanHalfV)
    }

    /**
     * An upright object's height from its [base] (tap to locate's ground fix of the tapped base) and how far below the
     * horizon its top was tapped ([topLookDownDeg]). Null when the base is straight under the drone (no side view) or the
     * top isn't above the base.
     */
    fun height(base: TapFix, topLookDownDeg: Double): HeightMeasure? {
        val r = base.groundRangeM
        if (r < 1.0 || base.lookDownDeg >= 89.0 || topLookDownDeg >= base.lookDownDeg) return null
        val h = r * (tan(Geo.rad(base.lookDownDeg)) - tan(Geo.rad(topLookDownDeg)))
        if (h < 0.3) return null
        // range error scales the whole height; the two taps against each other add a little
        val fromRange = h * base.likelyErrorM / r
        val fromFov = FOV_SHARE * h
        val fromTap = r * Geo.rad(0.2)
        val err = sqrt(fromRange * fromRange + fromFov * fromFov + fromTap * fromTap)
        return HeightMeasure(h, TapLocate.roundUp(err.coerceAtLeast(0.3)), r, base.ground == TapGround.FLAT)
    }

    /** The flat distance between two ground fixes; the climb only when both stand on USGS ground heights ([groundA], [groundB]). */
    fun ground(a: TapFix, b: TapFix, groundA: Double? = null, groundB: Double? = null): GroundMeasure {
        val d = Geo.distanceM(a.position, b.position)
        // much of the two errors is the same (the same GPS, compass and tilt), so they don't simply add; half of each is shared
        val err = sqrt(a.likelyErrorM * a.likelyErrorM + b.likelyErrorM * b.likelyErrorM) * 0.75
        val climb = if (a.ground == TapGround.LIDAR && b.ground == TapGround.LIDAR && groundA != null && groundB != null) groundB - groundA else null
        return GroundMeasure(d, TapLocate.roundUp(err), climb)
    }

    sealed interface Cross {
        data class Fix(val fix: TwoViewFix) : Cross
        data class Refused(val reason: String) : Cross
    }

    /**
     * Where the lines of sight [a] and [b] (the same thing tapped from two drone spots) cross on the map, and how high the
     * thing is above the take-off point. Refused when they cross too flatly, or behind either camera.
     */
    fun cross(a: ViewRay, b: ViewRay): Cross {
        val (be, bn) = Geo.toEastNorth(a.origin, b.origin)
        val baseline = hypot(be, bn)
        if (baseline < 3.0) return Cross.Refused("The two views were taken from nearly the same spot. Fly at least 10 m to the side and try again.")
        val ua = unit(a.bearingDeg); val ub = unit(b.bearingDeg)
        val angle = Geo.deg(kotlin.math.acos((ua.first * ub.first + ua.second * ub.second).coerceIn(-1.0, 1.0)))
        if (angle < MIN_CROSS_DEG || angle > 180.0 - MIN_CROSS_DEG)
            return Cross.Refused(String.format(java.util.Locale.US, "The two lines of sight cross at only %.0f°. Move the drone so the views differ by %.0f° or more.", minOf(angle, 180 - angle), MIN_CROSS_DEG))
        // a + t*ua = b + s*ub, in east/north metres from a
        val det = ua.first * (-ub.second) - ua.second * (-ub.first)
        val t = (be * (-ub.second) - bn * (-ub.first)) / det
        val s = (ua.first * bn - ua.second * be) / det
        if (t <= 0 || s <= 0) return Cross.Refused("The lines of sight meet behind the drone. Tap the same thing in both pictures.")
        val pos = Geo.fromEastNorth(a.origin, ua.first * t, ua.second * t)
        val ha = a.heightAboveTakeoffM + t * tan(Geo.rad(a.elevationDeg))
        val hb = b.heightAboveTakeoffM + s * tan(Geo.rad(b.elevationDeg))
        val sinX = sin(Geo.rad(angle))
        // each ray's own error across its line, crossed at the angle; the shared compass error swings the whole fix about the camera
        val ra = t * Geo.rad(RANDOM_BEARING_DEG); val rb = s * Geo.rad(RANDOM_BEARING_DEG)
        val random = sqrt(ra * ra + rb * rb) / sinX
        val shared = (t + s) / 2 * Geo.rad(SHARED_BEARING_DEG)
        val gps = TapLocate.GPS_ERROR_M
        val sigma = sqrt(random * random + shared * shared + gps * gps)
        return Cross.Fix(TwoViewFix(pos, (ha + hb) / 2, abs(ha - hb), TapLocate.roundUp(2.45 * sigma), angle, t, s))
    }

    private fun unit(bearingDeg: Double) = sin(Geo.rad(bearingDeg)) to cos(Geo.rad(bearingDeg))
}
