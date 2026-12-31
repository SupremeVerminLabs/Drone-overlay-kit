package com.dronesurvey.core

import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The aircraft this app knows the camera of. Specs are DJI's published figures: diagonal field of view, the full sensor's photo
 * shape (4:3 on the small sensors, 3:2 on the 1-inch ones) and its full-size photo width. Per-drone flight facts are in [DroneSpecs].
 * Names are saved in missions and settings, so they never change.
 */
enum class DroneModel(
    val label: String,
    /** Short name for tight spaces. */
    val short: String,
    val diagonalFovDeg: Double,
    val supported: Boolean,
    val photoAspect: Double = 4.0 / 3.0,
    val photoWidthPx: Int = 4000,
) {
    MINI_2("DJI Mini 2", "Mini 2", 83.0, true),
    MAVIC_AIR_2("DJI Mavic Air 2", "Air 2", 84.0, true),
    /** 1-inch 20 MP, 22 mm equivalent, 88 degrees, 5472 x 3648. */
    AIR_2S("DJI Air 2S", "Air 2S", 88.0, true, 3.0 / 2.0, 5472),
    /** 1/2.3-inch 12 MP, 24 mm equivalent, 83 degrees, 4000 x 3000. */
    MINI_SE("DJI Mini SE", "Mini SE", 83.0, true),
    /** Hasselblad 1-inch 20 MP, 28 mm equivalent, about 77 degrees, 5472 x 3648. */
    MAVIC_2_PRO("DJI Mavic 2 Pro", "Mavic 2 Pro", 77.0, true, 3.0 / 2.0, 5472),
    /** 1/2.3-inch 12 MP, 24-48 mm optical zoom: about 83 degrees at 24 mm, the end the app plans and draws with. */
    MAVIC_2_ZOOM("DJI Mavic 2 Zoom", "Mavic 2 Zoom", 83.0, true),
    /** 1-inch 20 MP with a mechanical shutter, 24 mm equivalent, 84 degrees, 5472 x 3648 (3:2). */
    PHANTOM_4_PRO_V2("DJI Phantom 4 Pro V2", "Phantom 4 Pro", 84.0, true, 3.0 / 2.0, 5472),
    OTHER("Other DJI aircraft", "DJI drone", 84.0, false),
    DEMO("Demo drone (no aircraft)", "Demo", 83.0, true);

    /** A real drone the app has figures for (not the demo drone, not an unknown one). */
    val known: Boolean get() = supported && this != DEMO

    companion object {
        /**
         * The model for the name of DJI SDK 4's aircraft Model value (dji.common.product.Model); [OTHER] for any other drone.
         * The plain MAVIC_2 (variant not reported) stays [OTHER]: its camera could be either one.
         */
        fun fromDji(name: String?): DroneModel = when (name) {
            "DJI_MINI_2" -> MINI_2
            "MAVIC_AIR_2" -> MAVIC_AIR_2
            "DJI_AIR_2S" -> AIR_2S
            "DJI_MINI_SE" -> MINI_SE
            "MAVIC_2_PRO" -> MAVIC_2_PRO
            "MAVIC_2_ZOOM" -> MAVIC_2_ZOOM
            "PHANTOM_4_PRO_V2" -> PHANTOM_4_PRO_V2
            else -> OTHER
        }
    }
}

/** Field of view of one picture shape. Horizontal and vertical, degrees. */
data class Fov(val hDeg: Double, val vDeg: Double) {
    val tanHalfH: Double get() = tan(Geo.rad(hDeg / 2))
    val tanHalfV: Double get() = tan(Geo.rad(vDeg / 2))
}

enum class CameraMode { PHOTO, VIDEO }

object CameraFov {
    /**
     * Photos use the whole sensor (4:3 or 3:2). Video (16:9) is cut from the same width, so it keeps the horizontal view and loses some
     * height. The live picture from the drone follows the mode the camera is in.
     */
    fun of(model: DroneModel, mode: CameraMode): Fov {
        val tanD = tan(Geo.rad(model.diagonalFovDeg / 2))
        val photoAspect = model.photoAspect
        val tanH = tanD * photoAspect / sqrt(1 + photoAspect * photoAspect)
        val aspect = if (mode == CameraMode.PHOTO) photoAspect else 16.0 / 9.0
        val tanV = tanH / aspect
        return Fov(Geo.deg(2 * atan(tanH)), Geo.deg(2 * atan(tanV)))
    }
}

/**
 * Where the camera is and which way it points. [heightM] is above the ground the footprint is drawn on (the takeoff point
 * unless a ground height is known). [yawDeg] is the camera's compass direction, [pitchDeg] the gimbal tilt
 * (0 = level, -90 = straight down), [rollDeg] the tilt of the picture (normally 0).
 */
data class CameraPose(val position: LatLon, val heightM: Double, val yawDeg: Double, val pitchDeg: Double, val rollDeg: Double = 0.0)

/** A direction in local east, north, up metres. */
data class Vec3(val e: Double, val n: Double, val u: Double) {
    operator fun plus(o: Vec3) = Vec3(e + o.e, n + o.n, u + o.u)
    operator fun times(k: Double) = Vec3(e * k, n * k, u * k)
    infix fun dot(o: Vec3) = e * o.e + n * o.n + u * o.u
}

/** The camera's three axes in east-north-up: forward, right and up as seen in the picture. */
internal data class CameraAxes(val forward: Vec3, val right: Vec3, val up: Vec3) {
    companion object {
        fun of(pose: CameraPose): CameraAxes {
            val y = Geo.rad(pose.yawDeg); val p = Geo.rad(pose.pitchDeg.coerceIn(-90.0, 30.0))
            val f = Vec3(sin(y) * cos(p), cos(y) * cos(p), sin(p))
            val r0 = Vec3(cos(y), -sin(y), 0.0)
            // up = right x forward
            val u0 = Vec3(r0.n * f.u - r0.u * f.n, r0.u * f.e - r0.e * f.u, r0.e * f.n - r0.n * f.e)
            if (pose.rollDeg == 0.0) return CameraAxes(f, r0, u0)
            val c = cos(Geo.rad(pose.rollDeg)); val s = sin(Geo.rad(pose.rollDeg))
            // a clockwise roll of the camera turns the picture's right axis down
            return CameraAxes(f, r0 * c + u0 * (-s), r0 * s + u0 * c)
        }
    }
}

/** The patch of ground the camera sees, drawn on the map. */
data class Footprint(
    /** Outline, clockwise from bottom left of the picture; closed by the map. */
    val outline: List<LatLon>,
    /** Where the middle of the picture meets the ground, or null when the camera looks at or above the horizon. */
    val center: LatLon?,
    /** True when part of the picture shows sky, so the far edge was cut at [maxRangeM]. */
    val clipped: Boolean,
)

object FootprintCalc {
    /** Far edge used when the picture reaches the horizon. Both drones stay legible on the map out to about this. */
    const val DEFAULT_MAX_RANGE_M = 1500.0

    /**
     * Ground seen less than this far below the horizon isn't drawn. Past it the camera sees the ground almost edge-on, so the
     * picture shows little of it, and trees, buildings and small rises hide most of it. That limit matters most low down:
     * at 10 m up it is 57 m out; at 120 m up, 680 m. Without it, a level camera at 10 m drew ground out to 1.5 km.
     */
    const val MIN_LOOK_DOWN_DEG = 10.0

    /** How far out the footprint and the view cone reach from [heightM] above the ground: [MIN_LOOK_DOWN_DEG], capped at the map limit. */
    fun usefulRangeM(heightM: Double, maxRangeM: Double = DEFAULT_MAX_RANGE_M): Double =
        if (!heightM.isFinite() || heightM <= 0.0) 0.0 else minOf(maxRangeM, heightM / tan(Geo.rad(MIN_LOOK_DOWN_DEG)))

    /**
     * Ground footprint on flat ground [pose].heightM below the camera. Samples the picture's edge so a view that reaches the
     * horizon still gives a sensible shape (cut at [usefulRangeM]: [MIN_LOOK_DOWN_DEG] below the horizon, at most [maxRangeM]). Null when the camera is on the ground, the pose is unknown, or no part of the picture reaches the ground.
     */
    fun compute(pose: CameraPose, fov: Fov, maxRangeM: Double = DEFAULT_MAX_RANGE_M, samplesPerEdge: Int = 6): Footprint? {
        if (!pose.position.valid || !pose.heightM.isFinite() || pose.heightM < 0.5) return null
        val axes = CameraAxes.of(pose)
        val range = usefulRangeM(pose.heightM, maxRangeM)
        val edge = ArrayList<Pair<Double, Double>>()
        val n = samplesPerEdge.coerceAtLeast(1)
        for (i in 0 until n) edge += (-1.0 + 2.0 * i / n) to -1.0      // bottom, left to right
        for (i in 0 until n) edge += 1.0 to (-1.0 + 2.0 * i / n)       // right, bottom to top
        for (i in 0 until n) edge += (1.0 - 2.0 * i / n) to 1.0        // top, right to left
        for (i in 0 until n) edge += -1.0 to (1.0 - 2.0 * i / n)       // left, top to bottom
        var clipped = false
        var hits = 0
        val pts = edge.map { (x, y) -> ground(pose, axes, fov, x, y, range).also { if (it.second) clipped = true else hits++ }.first }
        // no ray of the picture reaches the ground (camera above the horizon): no footprint at all, rather than a made-up band
        if (hits == 0) return null
        val center = ground(pose, axes, fov, 0.0, 0.0, range).let { if (it.second) null else it.first }
        return Footprint(pts, center, clipped)
    }

    /** Where one ray of the picture meets the ground; second = true if it was cut at the range limit. */
    private fun ground(pose: CameraPose, a: CameraAxes, fov: Fov, x: Double, y: Double, maxRangeM: Double): Pair<LatLon, Boolean> {
        val d = a.forward + a.right * (x * fov.tanHalfH) + a.up * (y * fov.tanHalfV)
        val horiz = hypot(d.e, d.n)
        if (d.u < 0) {
            val t = pose.heightM / -d.u
            val distH = horiz * t
            if (distH <= maxRangeM) return Geo.fromEastNorth(pose.position, d.e * t, d.n * t) to false
        }
        // ray misses the ground (or lands very far): cut it at the range limit in its compass direction
        if (horiz < 1e-9) return pose.position to true
        return Geo.fromEastNorth(pose.position, d.e / horiz * maxRangeM, d.n / horiz * maxRangeM) to true
    }
}

/** A world point placed on the picture. x and y are 0..1 from the top-left; [inView] says if it is inside the frame. */
data class ScreenPoint(val x: Double, val y: Double, val distanceM: Double, val inView: Boolean)

object ArProjection {
    /**
     * Places [target] (with [targetHeightM] above the same ground the camera height is measured from) on the live picture.
     * Null when the point is behind the camera. Points just outside the frame still come back (inView false) so the screen can
     * show an arrow at the edge.
     */
    fun project(pose: CameraPose, fov: Fov, target: LatLon, targetHeightM: Double): ScreenPoint? {
        if (!pose.position.valid || !target.valid) return null
        val (e, n) = Geo.toEastNorth(pose.position, target)
        val v = Vec3(e, n, targetHeightM - pose.heightM)
        val a = CameraAxes.of(pose)
        val zc = v dot a.forward
        if (zc <= 0.1) return null
        val xn = ((v dot a.right) / zc) / fov.tanHalfH
        val yn = ((v dot a.up) / zc) / fov.tanHalfV
        val dist = sqrt(v dot v)
        val inView = xn in -1.0..1.0 && yn in -1.0..1.0
        return ScreenPoint((xn + 1) / 2, (1 - yn) / 2, dist, inView)
    }
}

/** A flat wedge on the map showing which way the camera faces, for when no ground footprint can be drawn (on the ground, or looking at the horizon). */
object ViewCone {
    /** Closed outline: the drone, then an arc [lengthM] out spanning [hfovDeg] around [yawDeg]. */
    fun wedge(origin: LatLon, yawDeg: Double, hfovDeg: Double, lengthM: Double = 150.0, steps: Int = 8): List<LatLon> {
        if (!origin.valid || !yawDeg.isFinite() || hfovDeg <= 0.0 || lengthM <= 0.0) return emptyList()
        val half = hfovDeg.coerceAtMost(170.0) / 2
        val arc = (0..steps).map { i -> Geo.destination(origin, Geo.norm360(yawDeg - half + 2 * half * i / steps), lengthM) }
        return listOf(origin) + arc + origin
    }
}

/**
 * Height above the ground under the drone, for the footprint. The drone reports height above its take-off spot; this adds the
 * take-off spot's own height above ground (a deck or rooftop, set by the pilot) and, where the ground heights at home and under
 * the drone are known (USGS lidar), the change in ground between them. GPS altitude alone is too rough (several metres) for this.
 */
object GroundHeight {
    const val MAX_TAKEOFF_AGL_M = 60.0
    /** One step of the take-off height control: 1 m (about 3 ft); GPS can't tell finer than that anyway. */
    const val STEP_M = 1.0

    fun aboveGroundM(heightAboveTakeoffM: Double, takeoffAboveGroundM: Double, homeGroundM: Double?, groundBelowM: Double?): Double {
        val terrain = if (homeGroundM != null && groundBelowM != null && homeGroundM.isFinite() && groundBelowM.isFinite()) homeGroundM - groundBelowM else 0.0
        return heightAboveTakeoffM + takeoffAboveGroundM.coerceIn(0.0, MAX_TAKEOFF_AGL_M) + terrain
    }

    /** What to pass to [Telemetry.cameraPose] as its ground offset so the pose height is height above the ground below. */
    fun groundOffsetM(heightAboveTakeoffM: Double, takeoffAboveGroundM: Double, homeGroundM: Double?, groundBelowM: Double?): Double =
        heightAboveTakeoffM - aboveGroundM(heightAboveTakeoffM, takeoffAboveGroundM, homeGroundM, groundBelowM)

    fun step(currentM: Double, dir: Int): Double = (Math.round(currentM / STEP_M) + dir).times(STEP_M).coerceIn(0.0, MAX_TAKEOFF_AGL_M)
}
