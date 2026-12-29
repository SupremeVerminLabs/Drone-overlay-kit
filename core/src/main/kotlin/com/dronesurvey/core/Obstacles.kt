package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Which way an obstacle sensor looks, in the drone's own frame. */
enum class SensorDir { FRONT, BACK, DOWN }

/**
 * One of the drone's obstacle sensors: where it looks (bearing clockwise from the nose), how wide and tall its view is, and how
 * far it reads. Figures are DJI's published specs for the Mavic Air 2 and Mini 2.
 */
data class ObstacleSensor(
    val dir: SensorDir, val label: String, val bearingDeg: Double, val hFovDeg: Double, val vFovDeg: Double,
    val minM: Double, val maxM: Double,
) {
    /** True when [bearing] (clockwise from the nose) is inside this sensor's horizontal view. */
    fun sees(bearing: Double): Boolean = dir != SensorDir.DOWN && abs(Geo.norm180(bearing - bearingDeg)) <= hFovDeg / 2 + 1e-9
}

/** Where a horizontal reading came from. */
enum class ObstacleSource { PERCEPTION, SECTORS, DEMO }

/**
 * The drone's horizontal obstacle readings: the nearest thing seen at each bearing, metres. [horizontalM] index i is the bearing
 * i x [stepDeg] clockwise from the nose; null where nothing was seen. Distances only: nothing here carries an object's shape or height.
 */
data class ObstacleScan(val horizontalM: List<Double?>, val stepDeg: Double, val source: ObstacleSource, val atMs: Long) {
    fun at(bearing: Double): Double? {
        if (horizontalM.isEmpty() || stepDeg <= 0) return null
        val i = (Geo.norm360(bearing) / stepDeg).roundToInt() % horizontalM.size
        return horizontalM[i]
    }

    /** Each bearing with something seen, as (bearing, metres). */
    fun hits(): List<Pair<Double, Double>> = horizontalM.mapIndexedNotNull { i, d -> d?.let { i * stepDeg to it } }
}

/** How close, for the colours: red under 3 m, amber under 8 m, green beyond. */
enum class Closeness { CLOSE, NEAR, CLEAR }

object Obstacles {
    // DJI's Mavic Air 2 specs: forward 0.35-22 m precise (44 m detection), 71 x 56 deg; backward 0.37-23.6 m (47.2 m), 57 x 44 deg;
    // downward ToF 0.1-8 m. The Mini 2 has downward sensors only (vision and ToF).
    private val AIR2_FRONT = ObstacleSensor(SensorDir.FRONT, "Front", 0.0, 71.0, 56.0, 0.35, 22.0)
    private val AIR2_BACK = ObstacleSensor(SensorDir.BACK, "Back", 180.0, 57.0, 44.0, 0.37, 23.6)
    private val DOWN_TOF = ObstacleSensor(SensorDir.DOWN, "Down", 180.0, 50.0, 50.0, 0.1, 8.0)

    /** DJI's own furthest detection (beyond the precise range); readings past it are noise. */
    const val MAX_DETECT_M = 47.2
    /** A reading older than this is shown as stale, not as clear. */
    const val STALE_MS = 2_000L
    /** DJI's PerceptionInformation uses 60000 mm for "nothing seen". */
    const val PERCEPTION_NONE_MM = 60_000

    /** This drone's obstacle sensors. The demo drone has the Mavic Air 2's. Unknown drones show none. */
    fun sensors(model: DroneModel): List<ObstacleSensor> = when (model) {
        DroneModel.MAVIC_AIR_2, DroneModel.DEMO -> listOf(AIR2_FRONT, AIR2_BACK, DOWN_TOF)
        DroneModel.MINI_2 -> listOf(DOWN_TOF)
        DroneModel.OTHER -> emptyList()
    }

    fun closeness(m: Double): Closeness = when {
        m < 3.0 -> Closeness.CLOSE
        m < 8.0 -> Closeness.NEAR
        else -> Closeness.CLEAR
    }

    /**
     * From DJI's PerceptionInformation (Mavic Air 2, MSDK 4.14+): distances in mm per [angleStepDeg] clockwise from the nose.
     * 60000 or more, and 0 or less, mean nothing seen.
     */
    fun fromPerception(distancesMm: IntArray?, angleStepDeg: Float, atMs: Long): ObstacleScan? {
        if (distancesMm == null || distancesMm.isEmpty() || !(angleStepDeg > 0f)) return null
        val m = distancesMm.map { mm -> if (mm <= 0 || mm >= PERCEPTION_NONE_MM) null else (mm / 1000.0).takeIf { it <= MAX_DETECT_M } }
        return ObstacleScan(m, angleStepDeg.toDouble(), ObstacleSource.PERCEPTION, atMs)
    }

    /**
     * From DJI's VisionDetectionState for one sensor: its sectors spread evenly across that sensor's view, left to right as the
     * sensor sees them (for the back sensor its left is the drone's right). Each sector's distance fills the 1-degree bearings it
     * covers in [prev] (or a fresh 360-step scan); the other sensor's bearings are kept.
     * shortcut: the sector order for the back sensor is our reading of DJI's docs, unchecked on a real Air 2 (FLIGHT_TESTS.md O3).
     */
    fun fromSectors(prev: ObstacleScan?, sensor: ObstacleSensor, sectorsM: List<Double?>, atMs: Long): ObstacleScan {
        val base = prev?.takeIf { it.source == ObstacleSource.SECTORS && it.stepDeg == 1.0 && it.horizontalM.size == 360 }?.horizontalM?.toMutableList()
            ?: MutableList<Double?>(360) { null }
        if (sectorsM.isNotEmpty()) {
            val n = sectorsM.size
            val left = sensor.bearingDeg - sensor.hFovDeg / 2
            for (b in 0 until 360) {
                if (!sensor.sees(b.toDouble())) continue
                val off = Geo.norm360(b - left).let { if (it > sensor.hFovDeg) it - 360 else it }
                val k = (off / sensor.hFovDeg * n).toInt().coerceIn(0, n - 1)
                base[b] = sectorsM[k]?.takeIf { it > 0 && it <= MAX_DETECT_M }
            }
        }
        return ObstacleScan(base, 1.0, ObstacleSource.SECTORS, atMs)
    }

    /** The nearest reading inside [s]'s view, as (bearing, metres), or null when it sees nothing. */
    fun nearest(scan: ObstacleScan?, s: ObstacleSensor): Pair<Double, Double>? =
        scan?.hits()?.filter { s.sees(it.first) }?.minByOrNull { it.second }

    /** "a little left of the nose", "dead ahead", "behind, to the right"... for one bearing clockwise from the nose. */
    fun side(bearing: Double): String {
        val b = Geo.norm180(bearing)
        val back = abs(b) > 90
        val off = if (back) 180 - abs(b) else abs(b)
        val lr = if (b > 0) "right" else "left"
        return when {
            off < 6 -> if (back) "straight behind" else "straight ahead"
            off < 20 -> if (back) "behind, a little to the $lr" else "a little $lr of the nose"
            else -> if (back) "behind, to the $lr" else "ahead, to the $lr"
        }
    }

    /** One line per sensor for the panel, plus what isn't sensed. */
    fun lines(model: DroneModel, scan: ObstacleScan?, downM: Double?, flying: Boolean, nowMs: Long): List<String> {
        val sensors = sensors(model)
        if (sensors.isEmpty()) return listOf("This drone's obstacle sensors aren't known to the app.")
        val fresh = scan != null && nowMs - scan.atMs in 0..STALE_MS
        return sensors.map { s ->
            when (s.dir) {
                SensorDir.DOWN -> when {
                    downM != null -> "Down: ${fmt(downM)} (time-of-flight, reads up to ${fmt(s.maxM)})"
                    flying -> "Down: nothing within ${fmt(s.maxM)} (time-of-flight reads to ${fmt(s.maxM)})"
                    else -> "Down: no reading yet"
                }
                else -> when {
                    scan == null -> "${s.label}: no reading from the drone yet"
                    !fresh -> "${s.label}: the last reading is old"
                    else -> nearest(scan, s)?.let { (b, m) -> "${s.label}: ${fmt(m)}, ${side(b)}" } ?: "${s.label}: nothing within ${fmt(s.maxM)}"
                }
            }
        } + when (model) {
            DroneModel.MINI_2 -> "The Mini 2 has no forward, backward or side obstacle sensors. Only the ground below is measured."
            else -> "Not sensed on the Mavic Air 2: up, left and right."
        }
    }

    /**
     * The flight screen card's two short lines: "Front 72 ft · Back 77 ft" and "Down 26 ft" ("–" for no reading or an old one).
     * Two lines so the longest readings still fit the card's 168 dp.
     */
    fun cardLines(model: DroneModel, scan: ObstacleScan?, downM: Double?, nowMs: Long): List<String> {
        val fresh = scan != null && nowMs - scan.atMs in 0..STALE_MS
        val sensors = sensors(model)
        val side = sensors.filter { it.dir != SensorDir.DOWN }.joinToString(" · ") { s ->
            "${s.label} ${(if (fresh) nearest(scan, s)?.second else null)?.let { fmt(it) } ?: "–"}"
        }
        val down = if (sensors.any { it.dir == SensorDir.DOWN }) "Down ${downM?.let { fmt(it) } ?: "–"}" else ""
        return listOf(side, down).filter { it.isNotEmpty() }
    }

    /** Feet, like the rest of the app. */
    fun fmt(m: Double) = Units.ft(m)

    /**
     * The demo drone's pretend readings: a tree trunk (1.2 m wide) that drifts across the front view between 4 and 14 m, and a
     * wall 15 m behind across the back view, traced 1 degree at a time like the Air 2's perception data.
     */
    fun demo(tSec: Double, atMs: Long): ObstacleScan {
        val a = 2 * Math.PI * tSec / 24.0
        val tree = Pair(9.0 * sin(a), 9.0 + 5.0 * cos(a * 0.7)) // (right, forward), metres
        val out = MutableList<Double?>(360) { null }
        for (b in 0 until 360) {
            val dx = sin(Geo.rad(b.toDouble())); val dy = cos(Geo.rad(b.toDouble()))
            val front = AIR2_FRONT.sees(b.toDouble()); val back = AIR2_BACK.sees(b.toDouble())
            out[b] = when {
                front -> ray(dx, dy, tree.first, tree.second, 0.6)?.takeIf { it <= AIR2_FRONT.maxM }
                back -> (15.0 / abs(dy)).takeIf { it <= AIR2_BACK.maxM }
                else -> null
            }
        }
        return ObstacleScan(out, 1.0, ObstacleSource.DEMO, atMs)
    }

    /** Distance along the unit ray (dx, dy) from the origin to a circle at (cx, cy) of radius r, or null when it misses. */
    internal fun ray(dx: Double, dy: Double, cx: Double, cy: Double, r: Double): Double? {
        val along = dx * cx + dy * cy
        if (along <= 0) return null
        val d2 = cx * cx + cy * cy - along * along
        if (d2 > r * r) return null
        return along - sqrt(r * r - d2)
    }
}

/**
 * A simple turntable camera for the 3D drone view: x right, y forward (the nose), z up, all in the drone's frame. [yawDeg] turns
 * the view round the drone, [pitchDeg] looks down from above. Returns screen x (right) and y (down) in units of the view's half
 * size, and depth (larger is further).
 */
data class Orbit(val yawDeg: Double, val pitchDeg: Double, val distance: Double = 6.0, val zoom: Double = 2.2) {
    fun project(x: Double, y: Double, z: Double): Triple<Double, Double, Double> {
        val cy = cos(Geo.rad(yawDeg)); val sy = sin(Geo.rad(yawDeg))
        // turn round the vertical axis, then tip by pitch round the screen's horizontal axis
        val xr = x * cy - y * sy
        val yr = x * sy + y * cy
        val cp = cos(Geo.rad(pitchDeg)); val sp = sin(Geo.rad(pitchDeg))
        val depth = yr * cp - z * sp + distance
        val up = yr * sp + z * cp
        val k = zoom / depth.coerceAtLeast(0.2)
        return Triple(xr * k, -up * k, depth)
    }
}
