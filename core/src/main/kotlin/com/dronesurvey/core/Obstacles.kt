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
 * far it reads. Figures are DJI's published specs for each drone.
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
 * [atMs] is the newest update; [sensorAtMs] says when each sensor's view was last actually covered by the drone's data. A sensor
 * missing from it has sent nothing, so its nulls mean "no reading", never "nothing seen".
 */
data class ObstacleScan(
    val horizontalM: List<Double?>, val stepDeg: Double, val source: ObstacleSource, val atMs: Long,
    val sensorAtMs: Map<SensorDir, Long> = emptyMap(),
) {
    fun at(bearing: Double): Double? {
        if (horizontalM.isEmpty() || stepDeg <= 0) return null
        val i = (Geo.norm360(bearing) / stepDeg).roundToInt()
        // a full circle wraps round to the nose; a partial one has nothing past its last bearing
        return if (horizontalM.size * stepDeg >= 360 - 1e-6) horizontalM[i % horizontalM.size] else horizontalM.getOrNull(i)
    }

    /** Each bearing with something seen, as (bearing, metres). */
    fun hits(): List<Pair<Double, Double>> = horizontalM.mapIndexedNotNull { i, d -> d?.let { i * stepDeg to it } }
}

/** How close, for the colours: red under 3 m, amber under 8 m, green beyond. */
enum class Closeness { CLOSE, NEAR, CLEAR }

/** What one sensor has to show now: no data from the drone at all, only old data, or a fresh reading. */
enum class SensorState { NO_READING, OLD, FRESH }

/**
 * The downward time-of-flight sensor's own state, as the drone reports it (DJI calls it ultrasonic). Only while [IN_USE] is
 * its height a reading; [NOT_IN_USE] and [ERROR] mean no reading, never "nothing below".
 */
enum class DownTof { IN_USE, NOT_IN_USE, ERROR }

object Obstacles {
    // DJI's Mavic Air 2 specs: forward 0.35-22 m precise (44 m detection), 71 x 56 deg; backward 0.37-23.6 m (47.2 m), 57 x 44 deg;
    // downward ToF 0.1-8 m. The Mini 2 has downward sensors only (vision and ToF).
    private val AIR2_FRONT = ObstacleSensor(SensorDir.FRONT, "Front", 0.0, 71.0, 56.0, 0.35, 22.0)
    private val AIR2_BACK = ObstacleSensor(SensorDir.BACK, "Back", 180.0, 57.0, 44.0, 0.37, 23.6)
    private val DOWN_TOF = ObstacleSensor(SensorDir.DOWN, "Down", 180.0, 50.0, 50.0, 0.1, 8.0)
    // Air 2S: forward 0.38-23.8 m, 72 x 58 deg; backward 0.37-23.4 m, 57 x 44 deg; downward ToF 0.1-8 m (its upward sensor isn't read).
    private val AIR2S_FRONT = ObstacleSensor(SensorDir.FRONT, "Front", 0.0, 72.0, 58.0, 0.38, 23.8)
    private val AIR2S_BACK = ObstacleSensor(SensorDir.BACK, "Back", 180.0, 57.0, 44.0, 0.37, 23.4)
    // Mavic 2: forward 0.5-20 m, 40 x 70 deg; backward 0.5-16 m, 60 x 77 deg; downward 0.5-11 m. Its side sensors only work in
    // Tripod and ActiveTrack, and its upward one isn't read.
    private val MAVIC2_FRONT = ObstacleSensor(SensorDir.FRONT, "Front", 0.0, 40.0, 70.0, 0.5, 20.0)
    private val MAVIC2_BACK = ObstacleSensor(SensorDir.BACK, "Back", 180.0, 60.0, 77.0, 0.5, 16.0)
    private val MAVIC2_DOWN = ObstacleSensor(SensorDir.DOWN, "Down", 180.0, 50.0, 50.0, 0.5, 11.0)
    // Mini SE: downward vision only, 0.5-10 m. DJI says it has no obstacle avoidance.
    // Phantom 4 Pro V2: forward and backward 0.7-30 m, 60 x 54 deg; downward 0.5-10 m. Its left and right infrared sensors (0.2-7 m)
    // only work in Beginner and Tripod modes, and DJI's SDK doesn't report them.
    private val P4P_FRONT = ObstacleSensor(SensorDir.FRONT, "Front", 0.0, 60.0, 54.0, 0.7, 30.0)
    private val P4P_BACK = ObstacleSensor(SensorDir.BACK, "Back", 180.0, 60.0, 54.0, 0.7, 30.0)
    private val P4P_DOWN = ObstacleSensor(SensorDir.DOWN, "Down", 180.0, 50.0, 50.0, 0.5, 10.0)
    private val MINI_SE_DOWN = ObstacleSensor(SensorDir.DOWN, "Down", 180.0, 50.0, 50.0, 0.5, 10.0)

    /** DJI's own furthest detection (beyond the precise range); readings past it are noise. */
    const val MAX_DETECT_M = 47.2
    /** A reading older than this is shown as stale, not as clear. */
    const val STALE_MS = 2_000L
    /** DJI's PerceptionInformation uses 60000 mm for "nothing seen". */
    const val PERCEPTION_NONE_MM = 60_000
    /**
     * Whether the perception data's direction (index 0 the nose, angles growing clockwise) has been checked on a real Air 2
     * (FLIGHT_TESTS.md O3). DJI's v4 docs contradict each other; until it is checked the panel says left and right are unconfirmed.
     */
    const val PERCEPTION_SIDES_CONFIRMED = false
    /** The same for the older sectors' back sensor order (fromSectors). */
    const val SECTORS_BACK_SIDES_CONFIRMED = false

    /** This drone's obstacle sensors. The demo drone has the Mavic Air 2's. Unknown drones show none. */
    fun sensors(model: DroneModel): List<ObstacleSensor> = when (model) {
        DroneModel.MAVIC_AIR_2, DroneModel.DEMO -> listOf(AIR2_FRONT, AIR2_BACK, DOWN_TOF)
        DroneModel.MINI_2 -> listOf(DOWN_TOF)
        DroneModel.AIR_2S -> listOf(AIR2S_FRONT, AIR2S_BACK, DOWN_TOF)
        DroneModel.MAVIC_2_PRO, DroneModel.MAVIC_2_ZOOM -> listOf(MAVIC2_FRONT, MAVIC2_BACK, MAVIC2_DOWN)
        DroneModel.MINI_SE -> listOf(MINI_SE_DOWN)
        DroneModel.PHANTOM_4_PRO_V2 -> listOf(P4P_FRONT, P4P_BACK, P4P_DOWN)
        DroneModel.OTHER -> emptyList()
    }

    fun closeness(m: Double): Closeness = when {
        m < 3.0 -> Closeness.CLOSE
        m < 8.0 -> Closeness.NEAR
        else -> Closeness.CLEAR
    }

    /**
     * From DJI's PerceptionInformation (Mavic Air 2, MSDK 4.14+): distances in mm per [angleStepDeg] clockwise from the nose.
     * 60000 or more means nothing seen; 0 or less isn't a reading. A sensor counts as covered only when nearly all (90%) of the bearings
     * in its view came with a real value (a distance or 60000), so part of the circle not sent, or sent empty, reads as no reading.
     */
    fun fromPerception(distancesMm: IntArray?, angleStepDeg: Float, atMs: Long, model: DroneModel = DroneModel.MAVIC_AIR_2): ObstacleScan? {
        if (distancesMm == null || distancesMm.isEmpty() || !(angleStepDeg > 0f)) return null
        val m = distancesMm.map { mm -> if (mm <= 0 || mm >= PERCEPTION_NONE_MM) null else (mm / 1000.0).takeIf { it <= MAX_DETECT_M } }
        val step = angleStepDeg.toDouble()
        val full = distancesMm.size * step >= 360 - 1e-6
        fun sent(b: Int): Boolean {
            val i = (b / step).roundToInt()
            val j = if (full) i % distancesMm.size else i
            return j < distancesMm.size && distancesMm[j] > 0
        }
        val covered = sensors(model).filter { it.dir != SensorDir.DOWN }.filter { s ->
            val view = (0 until 360).filter { s.sees(it.toDouble()) }
            view.isNotEmpty() && view.count(::sent) * 10 >= view.size * 9
        }.associate { it.dir to atMs }
        return ObstacleScan(m, step, ObstacleSource.PERCEPTION, atMs, covered)
    }

    /**
     * From DJI's VisionDetectionState for one sensor: its sectors spread evenly across that sensor's view, left to right as the
     * sensor sees them (for the back sensor its left is the drone's right). Each sector's distance fills the 1-degree bearings it
     * covers in [prev] (or a fresh 360-step scan); the other sensor's bearings, and when it last reported, are kept. An empty
     * [sectorsM] changes nothing and doesn't count as a report.
     * shortcut: the sector order for the back sensor is our reading of DJI's docs, unchecked on a real Air 2 (FLIGHT_TESTS.md O3).
     */
    fun fromSectors(prev: ObstacleScan?, sensor: ObstacleSensor, sectorsM: List<Double?>, atMs: Long): ObstacleScan {
        val keep = prev?.takeIf { it.source == ObstacleSource.SECTORS && it.stepDeg == 1.0 && it.horizontalM.size == 360 }
        val base = keep?.horizontalM?.toMutableList() ?: MutableList<Double?>(360) { null }
        val times = keep?.sensorAtMs.orEmpty().toMutableMap()
        if (sectorsM.isNotEmpty()) {
            val n = sectorsM.size
            val left = sensor.bearingDeg - sensor.hFovDeg / 2
            for (b in 0 until 360) {
                if (!sensor.sees(b.toDouble())) continue
                val off = Geo.norm360(b - left).let { if (it > sensor.hFovDeg) it - 360 else it }
                val k = (off / sensor.hFovDeg * n).toInt().coerceIn(0, n - 1)
                base[b] = sectorsM[k]?.takeIf { it > 0 && it <= MAX_DETECT_M }
            }
            times[sensor.dir] = atMs
        }
        return ObstacleScan(base, 1.0, ObstacleSource.SECTORS, atMs, times)
    }

    /** Whether [s] has a fresh reading in [scan], only old ones, or none at all from the drone. */
    fun state(scan: ObstacleScan?, s: ObstacleSensor, nowMs: Long): SensorState {
        val at = scan?.sensorAtMs?.get(s.dir) ?: return SensorState.NO_READING
        return if (nowMs - at in 0..STALE_MS) SensorState.FRESH else SensorState.OLD
    }

    /** The down sensor's reading when it is in use, fresh and has a height; null for every kind of no reading. */
    fun downReading(downM: Double?, downState: DownTof?, downAtMs: Long?, nowMs: Long): Double? =
        downM?.takeIf { downState == DownTof.IN_USE && downAtMs != null && nowMs - downAtMs in 0..STALE_MS }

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

    /**
     * One line per sensor for the panel, plus what isn't sensed and, for data whose left and right aren't checked yet, a note.
     * Missing data never reads as clear: "nothing within" only for a sensor that freshly reported and saw nothing.
     */
    fun lines(model: DroneModel, scan: ObstacleScan?, downM: Double?, downState: DownTof?, downAtMs: Long?, nowMs: Long): List<String> {
        val sensors = sensors(model)
        if (sensors.isEmpty()) return listOf("This drone's obstacle sensors aren't known to the app.")
        return sensors.map { s ->
            when (s.dir) {
                SensorDir.DOWN -> when {
                    downState == null || downAtMs == null -> "Down: no reading from the drone yet"
                    nowMs - downAtMs !in 0..STALE_MS -> "Down: no recent reading"
                    downState == DownTof.ERROR -> "Down: sensor error, no reading"
                    downState == DownTof.NOT_IN_USE -> "Down: sensor not in use, no reading"
                    downM != null -> "Down: ${fmt(downM)} (${if (s === DOWN_TOF) "time-of-flight" else "downward sensor"}, reads up to ${fmt(s.maxM)})"
                    else -> "Down: no reading"
                }
                else -> when (state(scan, s, nowMs)) {
                    SensorState.NO_READING -> "${s.label}: no reading from the drone yet"
                    SensorState.OLD -> "${s.label}: no recent reading"
                    SensorState.FRESH -> nearest(scan, s)?.let { (b, m) -> "${s.label}: ${fmt(m)}, ${side(b)}" } ?: "${s.label}: nothing within ${fmt(s.maxM)}"
                }
            }
        } + when (model) {
            DroneModel.MINI_2, DroneModel.MINI_SE -> "The ${model.short} has no forward, backward or side obstacle sensors. Only the ground below is measured."
            DroneModel.AIR_2S -> "Not sensed on the Air 2S: left and right. Its upward sensor isn't shown."
            DroneModel.MAVIC_2_PRO, DroneModel.MAVIC_2_ZOOM -> "Not sensed on the Mavic 2 in normal flight: left and right (DJI uses its side sensors only in Tripod and ActiveTrack). Its upward sensor isn't shown."
            DroneModel.PHANTOM_4_PRO_V2 -> "Not sensed on the Phantom 4 Pro V2: up, and left and right in normal flight (its side sensors work only in Beginner and Tripod modes)."
            else -> "Not sensed on the Mavic Air 2: up, left and right."
        } + listOfNotNull(sidesNote(scan))
    }

    /** A short note when the scan's left and right haven't been checked on a real drone yet, else null. */
    fun sidesNote(scan: ObstacleScan?): String? = when (scan?.source) {
        ObstacleSource.PERCEPTION -> if (PERCEPTION_SIDES_CONFIRMED) null else "Left and right aren't confirmed yet for this data: a slice may be on the wrong side."
        ObstacleSource.SECTORS -> if (SECTORS_BACK_SIDES_CONFIRMED) null else "Left and right behind the drone aren't confirmed yet: a back slice may be on the wrong side."
        else -> null
    }

    /**
     * The flight screen card's two short lines: "Front 13 ft · Back >77 ft" and "Down 26 ft". ">" plus the sensor's range when it
     * freshly reported and saw nothing; "–" only when there is no reading (none yet, an old one, or the down sensor not in use);
     * "error" when the down sensor reports one.
     */
    fun cardLines(model: DroneModel, scan: ObstacleScan?, downM: Double?, downState: DownTof?, downAtMs: Long?, nowMs: Long): List<String> {
        val sensors = sensors(model)
        val side = sensors.filter { it.dir != SensorDir.DOWN }.joinToString(" · ") { s ->
            val v = when (state(scan, s, nowMs)) {
                SensorState.FRESH -> nearest(scan, s)?.second?.let { fmt(it) } ?: ">${fmt(s.maxM)}"
                else -> "–"
            }
            "${s.label} $v"
        }
        val downFresh = downAtMs != null && nowMs - downAtMs in 0..STALE_MS
        val down = if (sensors.any { it.dir == SensorDir.DOWN }) "Down " + when {
            downFresh && downState == DownTof.ERROR -> "error"
            else -> downReading(downM, downState, downAtMs, nowMs)?.let { fmt(it) } ?: "–"
        } else ""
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
        return ObstacleScan(out, 1.0, ObstacleSource.DEMO, atMs, mapOf(SensorDir.FRONT to atMs, SensorDir.BACK to atMs))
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
