package com.dronesurvey.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Guided scan (feature fork): the pilot draws an area, the app lays out photo spots for a 3D model, and leads the pilot to
 * each one. The pilot flies every metre with the sticks; nothing here sends a flight command.
 *
 * Planning follows the research spec (docs/FEATURE_FORK.md, "Guided scan"): overlap is planned at the treetops, not the
 * ground; one straight-down grid plus two crossing 45° grids; spot heights follow lidar ground heights when known, because
 * the drone's height is measured from the take-off point.
 */

/** One pass over the area. Lines of the angled passes cross each other at 90°. */
enum class ScanPass(val label: String, val short: String, val pitchDeg: Double) {
    NADIR("Straight down", "Down", -90.0),
    ANGLED_A("Angled 45°, first way", "45° A", -45.0),
    ANGLED_B("Angled 45°, crossing", "45° B", -45.0),
    /** A waypoint from a planner mission file (core/Mission.kt) whose camera isn't straight down. Never planned by a scan. */
    WAYPOINT("Mission waypoint", "WP", -45.0),
}

enum class ScanPattern(val label: String) {
    MAP("Map: straight down only"),
    THREE_D("3D: straight down + two 45° passes"),
}

enum class ScanCapture(val label: String) {
    PHOTOS("Photos: stop at each spot"),
    VIDEO("Video: fly through the spots"),
    /** Hand-flown mapping: the pilot flies the lines and the app takes a photo every few metres (core/HandMapping.kt). */
    DISTANCE("Photos by distance: fly the lines, the app shoots"),
}

/** What the pilot sets. Heights in metres; overlaps as fractions (0.80 = 80 %). */
data class ScanSettings(
    /** D in the spec: how far the camera stays above the tallest treetops. */
    val aboveTreesM: Double = 25.0,
    /** The tallest tree (or building) in the area, 0 for open ground. */
    val treeHeightM: Double = 0.0,
    val pattern: ScanPattern = ScanPattern.THREE_D,
    val nadirFront: Double = 0.80,
    val nadirSide: Double = 0.75,
    val angledFront: Double = 0.75,
    val angledSide: Double = 0.75,
    val capture: ScanCapture = ScanCapture.PHOTOS,
    val model: DroneModel = DroneModel.MAVIC_AIR_2,
    /** Photo width in pixels: 4000 for the 12 MP drones' default mode, 5472 for the 20 MP ones (DroneModel.photoWidthPx). */
    val imageWidthPx: Int = 4000,
) {
    /** The same settings held inside the allowed ranges (spec, Settings table). */
    fun clamped() = copy(
        aboveTreesM = aboveTreesM.coerceIn(MIN_ABOVE_TREES_M, MAX_ABOVE_TREES_M),
        treeHeightM = treeHeightM.coerceIn(0.0, MAX_TREE_M),
        nadirFront = nadirFront.coerceIn(0.70, 0.90), nadirSide = nadirSide.coerceIn(0.70, 0.90),
        angledFront = angledFront.coerceIn(0.70, 0.85), angledSide = angledSide.coerceIn(0.70, 0.85),
        imageWidthPx = imageWidthPx.coerceIn(1000, 10000),
    )

    /** Dense trees: the spec's 85 / 80 % straight-down overlap. */
    val dense: Boolean get() = nadirFront >= 0.85

    fun withDense(on: Boolean) = if (on) copy(nadirFront = 0.85, nadirSide = 0.80) else copy(nadirFront = 0.80, nadirSide = 0.75)

    /** Height above the ground under each spot. */
    val aboveGroundM: Double get() = treeHeightM + aboveTreesM

    companion object {
        const val MIN_ABOVE_TREES_M = 15.0
        const val MAX_ABOVE_TREES_M = 60.0
        const val MAX_TREE_M = 60.0
    }
}

/**
 * One place to take a photo. [heightM] is above the take-off point, which is what the drone shows; [aboveGroundM] above the
 * ground under the spot. [groundKnown] is false when no lidar height was found, so the height assumes flat ground.
 */
data class ScanSpot(
    val index: Int, val pass: ScanPass, val line: Int, val position: LatLon, val heightM: Double, val aboveGroundM: Double,
    val yawDeg: Double, val pitchDeg: Double, val groundKnown: Boolean,
    /** A mission file's planned speed for the leg to this spot; the leg flies at it or the pilot's top speed, whichever is lower. */
    val speedMs: Double? = null,
    /** A planner mission's waypoint that asks for nothing: a fluid run flies through it without stopping (core/RouteRun.kt). */
    val flyThrough: Boolean = false,
)

/** Spacing between photos along a line ([forwardM]) and between lines ([sideM]). */
data class Spacing(val forwardM: Double, val sideM: Double)

/** The plan and what it adds up to. */
data class ScanPlan(
    val area: List<LatLon>,
    val settings: ScanSettings,
    val spots: List<ScanSpot>,
    /** Compass direction of the straight-down lines (the area's longest edge). */
    val lineBearingDeg: Double,
    val warnings: List<String> = emptyList(),
    /**
     * The ground height above sea level the spot heights are measured from (where take-off is expected), when lidar knew it.
     * Null when the heights assume level ground.
     */
    val refGroundM: Double? = null,
) {
    /**
     * The same plan measured from a different take-off ground ([groundM] above sea level): spots with lidar heights move by the
     * difference, so each keeps its height above the ground under it. Unchanged when either height is unknown.
     */
    fun rebased(groundM: Double?): ScanPlan {
        val ref = refGroundM ?: return this
        if (groundM == null) return this
        val shift = ref - groundM
        if (kotlin.math.abs(shift) < 0.01) return this
        return copy(spots = spots.map { if (it.groundKnown) it.copy(heightM = it.heightM + shift) else it }, refGroundM = groundM)
    }

    val nadirSpacing: Spacing get() = ScanPlanner.spacing(settings, settings.nadirFront, settings.nadirSide)
    val angledSpacing: Spacing get() = ScanPlanner.spacing(settings, settings.angledFront, settings.angledSide)
    val areaM2: Double get() = ScanPlanner.areaM2(area)
    /** Detail at the treetops, cm per pixel. */
    val detailCmPerPx: Double get() = ScanPlanner.detailCmPerPx(settings)
    val countByPass: Map<ScanPass, Int> get() = spots.groupingBy { it.pass }.eachCount()
    /** The spec's 6 s per photo (stop, settle, shoot, move on). */
    val minutes: Double get() = spots.size * ScanPlanner.SECONDS_PER_SPOT / 60.0
    val spotsPerBattery: Int get() = ScanPlanner.spotsPerBattery(settings.model)
    val batteries: Int get() = if (spots.isEmpty()) 0 else (spots.size + spotsPerBattery - 1) / spotsPerBattery
    /** Spot numbers (1-based) where each battery starts. */
    val batteryStarts: List<Int> get() = (0 until batteries).map { it * spotsPerBattery + 1 }
    val groundKnownCount: Int get() = spots.count { it.groundKnown }
    val maxHeightM: Double? get() = spots.maxOfOrNull { it.heightM }
    val minHeightM: Double? get() = spots.minOfOrNull { it.heightM }
}

object ScanPlanner {
    const val SECONDS_PER_SPOT = 6.0
    /** Both drones hold position only to about ±1.5 m on GPS, so spots closer than this aren't worth it. */
    const val MIN_SPACING_M = 3.0
    /** Most spots one plan may hold: a few hours of flying, and still a smooth map. */
    const val MAX_SPOTS = 2000
    /** 400 ft: the US limit above the ground. */
    const val LEGAL_HEIGHT_M = 121.92

    /** Spec, "The math": k = 2 · side / diagonal · tan(diagonal FOV / 2), for the photo's wide (w) and short (l) sides. */
    fun kw(model: DroneModel): Double = 2 * CameraFov.of(model, CameraMode.PHOTO).tanHalfH
    fun kl(model: DroneModel): Double = 2 * CameraFov.of(model, CameraMode.PHOTO).tanHalfV

    /** Spacing at the treetops, rounded down to 0.1 m and never under [MIN_SPACING_M]. */
    fun spacing(s: ScanSettings, front: Double, side: Double): Spacing {
        fun down(v: Double) = max(MIN_SPACING_M, floor(v * 10 + 1e-9) / 10)
        return Spacing(down(kl(s.model) * s.aboveTreesM * (1 - front)), down(kw(s.model) * s.aboveTreesM * (1 - side)))
    }

    fun detailCmPerPx(s: ScanSettings): Double = 100 * kw(s.model) * s.aboveTreesM / s.imageWidthPx

    /** Spec, "From area to photo spots": lines = ⌈B / S_side⌉ + 1, photos per line = ⌈A / S_fwd⌉ + 1 (edge photos not counted). */
    fun gridCounts(alongM: Double, acrossM: Double, sp: Spacing): Pair<Int, Int> =
        (ceil(acrossM / sp.sideM - 1e-9).toInt() + 1) to (ceil(alongM / sp.forwardM - 1e-9).toInt() + 1)

    /** Usable flying per battery, minutes (DroneSpecs: well short of DJI's still-air rating); 18 for a drone the app doesn't know. */
    fun batteryMinutes(model: DroneModel): Double = DroneSpecs.of(model)?.usableMin ?: 18.0

    fun spotsPerBattery(model: DroneModel): Int = max(1, (batteryMinutes(model) * 60 / SECONDS_PER_SPOT).toInt())

    /** Area of a polygon in square metres (flat local plane). */
    fun areaM2(area: List<LatLon>): Double {
        if (area.size < 3) return 0.0
        val o = centroid(area)
        val pts = area.map { Geo.toEastNorth(o, it) }
        var a = 0.0
        for (i in pts.indices) { val (x1, y1) = pts[i]; val (x2, y2) = pts[(i + 1) % pts.size]; a += x1 * y2 - x2 * y1 }
        return abs(a) / 2
    }

    fun centroid(area: List<LatLon>): LatLon = LatLon(area.sumOf { it.lat } / area.size, area.sumOf { it.lon } / area.size)

    /** Bearing of the longest edge: lines along it make the fewest turns. */
    fun longestEdgeBearing(area: List<LatLon>): Double {
        var best = 0.0; var bearing = 0.0
        for (i in area.indices) {
            val a = area[i]; val b = area[(i + 1) % area.size]
            val d = Geo.distanceM(a, b)
            if (d > best) { best = d; bearing = Geo.bearingDeg(a, b) }
        }
        // a line runs both ways; keep 0..180 so the same area always gives the same plan
        return Geo.norm360(bearing).let { if (it >= 180) it - 180 else it }
    }

    /** Why an area can't be planned, or null when it can. */
    fun problem(area: List<LatLon>): String? = when {
        area.size < 3 -> "Tap at least 3 corners on the map."
        area.any { !it.valid } -> "One of the corners isn't a valid position."
        areaM2(area) < 100 -> "The area is too small (under about 1,000 sq ft)."
        area.zipWithNext().any { (a, b) -> Geo.distanceM(a, b) > 3000 } || Geo.distanceM(area.first(), area.last()) > 3000 ->
            "The area is over 2 miles across: split it into smaller scans."
        selfCrossing(area) -> "The outline crosses itself: tap the corners in order around the edge."
        else -> null
    }

    /**
     * Lays out every spot. [groundAboveTakeoffM] gives the lidar ground height at a place minus the ground height at take-off
     * (null when unknown); with it, each spot keeps [ScanSettings.aboveGroundM] over the ground under it.
     */
    fun plan(area: List<LatLon>, settingsIn: ScanSettings, groundAboveTakeoffM: (LatLon) -> Double? = { null }): ScanPlan {
        val s = settingsIn.clamped()
        val bearing = if (area.size >= 2) longestEdgeBearing(area) else 0.0
        if (problem(area) != null) return ScanPlan(area, s, emptyList(), bearing, listOfNotNull(problem(area)))
        val origin = centroid(area)
        val passes = if (s.pattern == ScanPattern.MAP) listOf(ScanPass.NADIR) else listOf(ScanPass.NADIR, ScanPass.ANGLED_A, ScanPass.ANGLED_B)
        val raw = ArrayList<RawSpot>()
        for (pass in passes) {
            val (lineBearing, sp, shift) = when (pass) {
                ScanPass.NADIR -> Triple(bearing, spacing(s, s.nadirFront, s.nadirSide), 0.0)
                // spec step 5: the 45° camera looks D ahead to the treetops, so the spots move back by D
                ScanPass.ANGLED_A -> Triple(bearing, spacing(s, s.angledFront, s.angledSide), s.aboveTreesM)
                ScanPass.ANGLED_B -> Triple(Geo.norm360(bearing + 90), spacing(s, s.angledFront, s.angledSide), s.aboveTreesM)
                ScanPass.WAYPOINT -> continue
            }
            raw += passSpots(area, origin, pass, lineBearing, sp, shift)
            if (raw.size > MAX_SPOTS) break
        }
        val warnings = ArrayList<String>()
        if (raw.size > MAX_SPOTS) {
            warnings += "Over $MAX_SPOTS photo spots: draw a smaller area or fly higher."
            return ScanPlan(area, s, emptyList(), bearing, warnings)
        }
        var known = 0
        val spots = raw.mapIndexed { i, r ->
            val g = groundAboveTakeoffM(r.position)
            if (g != null) known++
            ScanSpot(i, r.pass, r.line, r.position, s.aboveGroundM + (g ?: 0.0), s.aboveGroundM, r.yawDeg, r.pass.pitchDeg, g != null)
        }
        if (spots.isNotEmpty() && known == 0) warnings += "No lidar ground heights here: heights assume the ground is level with take-off. Fly higher if the ground rises."
        else if (known < spots.size) warnings += "Lidar heights missing for ${spots.size - known} of ${spots.size} spots; those assume level ground."
        if (s.aboveGroundM > LEGAL_HEIGHT_M) warnings += "Trees plus height above them is over 400 ft above the ground."
        return ScanPlan(area, s, spots, bearing, warnings)
    }

    internal data class RawSpot(val pass: ScanPass, val line: Int, val position: LatLon, val yawDeg: Double)

    /** One pass: parallel lines across the area, back and forth, one extra photo past each end of every line. */
    private fun passSpots(area: List<LatLon>, origin: LatLon, pass: ScanPass, bearingDeg: Double, sp: Spacing, shiftBackM: Double): List<RawSpot> {
        val b = Geo.rad(bearingDeg)
        // along = the line's direction; across = 90° to its right (east-north components)
        val ae = sin(b); val an = cos(b); val ce = cos(b); val cn = -sin(b)
        val uv = area.map { p -> val (e, n) = Geo.toEastNorth(origin, p); (e * ae + n * an) to (e * ce + n * cn) }
        val vMin = uv.minOf { it.second }; val vMax = uv.maxOf { it.second }
        val lines = ceil((vMax - vMin) / sp.sideM - 1e-9).toInt() + 1
        val v0 = (vMin + vMax) / 2 - (lines - 1) * sp.sideM / 2
        val out = ArrayList<RawSpot>()
        var lineNo = 0
        for (i in 0 until lines) {
            val v = v0 + i * sp.sideM
            // each line covers a band one line spacing wide: take the outline's widest crossing within that band, so a slanted
            // edge is still covered and lines just outside the area (the grid is centred on it) still get the nearest span
            val eps = 0.01 * (vMax - vMin) + 1e-6
            val us = (-2..2).flatMap { k -> crossings(uv, (v + k * sp.sideM / 4).coerceIn(vMin + eps, vMax - eps)) }
            if (us.size < 2) continue
            val uMin = us.min(); val uMax = us.max()
            val n = ceil((uMax - uMin) / sp.forwardM - 1e-9).toInt() + 1
            val u0 = (uMin + uMax) / 2 - (n - 1) * sp.forwardM / 2
            val forward = lineNo % 2 == 0
            val idx = (-1..n).toList().let { if (forward) it else it.reversed() }
            val dir = if (forward) 1.0 else -1.0
            val yaw = Geo.norm360(bearingDeg + if (forward) 0.0 else 180.0)
            for (k in idx) {
                val u = u0 + k * sp.forwardM - dir * shiftBackM
                val e = u * ae + v * ce; val nn = u * an + v * cn
                out += RawSpot(pass, lineNo, Geo.fromEastNorth(origin, e, nn), yaw)
            }
            lineNo++
        }
        return out
    }

    /** Where the horizontal line v = [v] crosses the outline, as u values. */
    private fun crossings(uv: List<Pair<Double, Double>>, v: Double): List<Double> {
        val out = ArrayList<Double>()
        for (i in uv.indices) {
            val (u1, v1) = uv[i]; val (u2, v2) = uv[(i + 1) % uv.size]
            if ((v1 <= v && v2 > v) || (v2 <= v && v1 > v)) out += u1 + (v - v1) / (v2 - v1) * (u2 - u1)
        }
        return out
    }

    private fun selfCrossing(area: List<LatLon>): Boolean {
        if (area.size < 4) return false
        val o = centroid(area)
        val p = area.map { Geo.toEastNorth(o, it) }
        fun cross(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double) = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
        fun hit(a: Pair<Double, Double>, b: Pair<Double, Double>, c: Pair<Double, Double>, d: Pair<Double, Double>): Boolean {
            val d1 = cross(c.first, c.second, d.first, d.second, a.first, a.second)
            val d2 = cross(c.first, c.second, d.first, d.second, b.first, b.second)
            val d3 = cross(a.first, a.second, b.first, b.second, c.first, c.second)
            val d4 = cross(a.first, a.second, b.first, b.second, d.first, d.second)
            return d1 * d2 < 0 && d3 * d4 < 0
        }
        val n = p.size
        for (i in 0 until n) for (j in i + 1 until n) {
            if (j == i + 1 || (i == 0 && j == n - 1)) continue
            if (hit(p[i], p[(i + 1) % n], p[j], p[(j + 1) % n])) return true
        }
        return false
    }
}

/** How close counts as on the spot. Position and height to about GPS accuracy (spec: spots within 2 m). */
data class SpotTolerance(val posM: Double = 2.5, val heightM: Double = 2.5, val yawDeg: Double = 15.0, val pitchDeg: Double = 8.0, val maxSpeedMs: Double = 0.7)

/** Directions to one spot from where the drone is now. Positive [climbM] = go up; positive [turnDeg] = turn right. */
data class SpotGuide(
    val spot: ScanSpot,
    val distanceM: Double,
    val bearingDeg: Double,
    /** Direction to the spot relative to the drone's nose, -180..180 (0 = straight ahead), null if the heading is unknown. */
    val relBearingDeg: Double?,
    val climbM: Double?,
    val turnDeg: Double?,
    /** Positive = tilt the camera up. Null when the drone doesn't report its tilt (the Mini 2 may not). */
    val tiltDeg: Double?,
    val speedMs: Double,
    val positionOk: Boolean, val heightOk: Boolean, val headingOk: Boolean, val tiltOk: Boolean, val steady: Boolean,
) {
    val onSpot: Boolean get() = positionOk && heightOk && headingOk && tiltOk && steady
}

object ScanGuide {
    /** Directions to [spot]; null when the drone's position or height isn't known. */
    fun guide(spot: ScanSpot, t: Telemetry, tol: SpotTolerance = SpotTolerance(), assumedPitchDeg: Double? = null): SpotGuide? {
        val p = t.position?.takeIf { it.valid } ?: return null
        val h = t.heightM ?: return null
        val dist = Geo.distanceM(p, spot.position)
        val brg = Geo.bearingDeg(p, spot.position)
        val yaw = t.gimbalYawDeg ?: t.aircraftYawDeg
        val rel = yaw?.let { Geo.norm180(brg - it) }
        val turn = yaw?.let { Geo.norm180(spot.yawDeg - it) }
        val pitch = t.gimbalPitchDeg ?: assumedPitchDeg
        val tilt = pitch?.let { spot.pitchDeg - it }
        val climb = spot.heightM - h
        // straight down, the heading only turns the picture: it needn't match
        val headingOk = spot.pass == ScanPass.NADIR || (turn != null && abs(turn) <= tol.yawDeg)
        val tiltOk = tilt == null || abs(tilt) <= tol.pitchDeg
        val speed = kotlin.math.hypot(t.horizontalSpeedMs, t.verticalSpeedMs)
        return SpotGuide(spot, dist, brg, rel, climb, turn, tilt, speed, dist <= tol.posM, abs(climb) <= tol.heightM, headingOk, tiltOk, speed <= tol.maxSpeedMs)
    }

    /**
     * The spot a photo (or a moment of video) belongs to: the [preferred] spot if the drone is close enough to it, else the
     * nearest spot not yet done. Looser than [SpotTolerance] so a photo a step off still counts; null when none is close.
     */
    fun match(plan: ScanPlan, done: Set<Int>, t: Telemetry, preferred: Int? = null, posM: Double = 4.0, heightM: Double = 4.0,
              yawDeg: Double = 30.0, pitchDeg: Double = 15.0, assumedPitchDeg: Double? = null): ScanSpot? {
        val p = t.position?.takeIf { it.valid } ?: return null
        val h = t.heightM ?: return null
        val yaw = t.gimbalYawDeg ?: t.aircraftYawDeg
        val pitch = t.gimbalPitchDeg ?: assumedPitchDeg
        fun fits(s: ScanSpot): Boolean {
            if (Geo.distanceM(p, s.position) > posM || abs(s.heightM - h) > heightM) return false
            if (pitch != null && abs(s.pitchDeg - pitch) > pitchDeg) return false
            if (s.pass != ScanPass.NADIR && yaw != null && abs(Geo.norm180(s.yawDeg - yaw)) > yawDeg) return false
            return true
        }
        preferred?.let { i -> plan.spots.getOrNull(i)?.takeIf { it.index !in done && fits(it) }?.let { return it } }
        return plan.spots.asSequence().filter { it.index !in done && fits(it) }.minByOrNull { Geo.distanceM(p, it.position) }
    }
}

/** One photo taken during a scan: where the drone really was, and the spot it counted for (null = off the plan). */
data class ScanShot(val tMs: Long, val position: LatLon, val heightM: Double?, val yawDeg: Double?, val pitchDeg: Double?, val spot: Int?)

/** A scan in progress or finished: the plan, what's done, and every photo. Saved after each change. */
data class ScanSession(
    val id: String,
    val createdMs: Long,
    val plan: ScanPlan,
    /** Spot index to the time it was done. */
    val done: Map<Int, Long> = emptyMap(),
    val shots: List<ScanShot> = emptyList(),
    /** The spot the pilot is being led to. */
    val target: Int = 0,
) {
    val total: Int get() = plan.spots.size
    val doneCount: Int get() = done.size
    val finished: Boolean get() = total > 0 && done.size >= total
    val targetSpot: ScanSpot? get() = plan.spots.getOrNull(target)?.takeIf { it.index !in done.keys } ?: nextAfter(target - 1)

    /** The first spot not done after [index], wrapping round to the start; null when all are done. */
    fun nextAfter(index: Int): ScanSpot? {
        val n = plan.spots.size
        if (n == 0) return null
        for (k in 1..n) { val i = Math.floorMod(index + k, n); if (i !in done.keys) return plan.spots[i] }
        return null
    }

    fun previousBefore(index: Int): ScanSpot? {
        val n = plan.spots.size
        if (n == 0) return null
        for (k in 1..n) { val i = Math.floorMod(index - k, n); if (i !in done.keys) return plan.spots[i] }
        return null
    }

    /** Marks [spot] done at [tMs] and moves the target on to the next spot not done. */
    fun markDone(spot: Int, tMs: Long): ScanSession {
        if (spot in done.keys || spot !in plan.spots.indices) return this
        val d = done + (spot to tMs)
        val s = copy(done = d)
        val next = if (spot == target || target in d.keys) s.nextAfter(spot)?.index ?: target else target
        return s.copy(target = next)
    }

    fun withShot(shot: ScanShot): ScanSession = copy(shots = shots + shot).let { s -> shot.spot?.let { s.markDone(it, shot.tMs) } ?: s }
    fun skip(): ScanSession = nextAfter(target)?.let { copy(target = it.index) } ?: this
    fun back(): ScanSession = previousBefore(target)?.let { copy(target = it.index) } ?: this
    fun countDone(pass: ScanPass): Int = done.keys.count { plan.spots.getOrNull(it)?.pass == pass }
    /** Which battery the target spot is in (1-based). */
    val battery: Int get() = (targetSpot?.index ?: 0) / plan.spotsPerBattery + 1
}

/** Saving a session to one text file, and the files handed over for WebODM or Meshroom. */
object ScanFormat {
    private const val HEAD = "# DroneSurvey scan v1"
    private fun ll(v: Double) = String.format(Locale.US, "%.7f", v)
    private fun n(v: Double?, d: Int = 2) = v?.let { String.format(Locale.US, "%.${d}f", it) } ?: ""

    fun write(s: ScanSession): String = buildString {
        val st = s.plan.settings
        append(HEAD).append('\n')
        append("id,").append(s.id).append(',').append(s.createdMs).append(',').append(s.target).append('\n')
        append("settings,").append(listOf(n(st.aboveTreesM), n(st.treeHeightM), st.pattern.name, n(st.nadirFront), n(st.nadirSide), n(st.angledFront), n(st.angledSide),
            st.capture.name, st.model.name, st.imageWidthPx.toString(), n(s.plan.lineBearingDeg, 3)).joinToString(",")).append('\n')
        append("area,").append(s.plan.area.joinToString(";") { ll(it.lat) + " " + ll(it.lon) }).append('\n')
        s.plan.refGroundM?.let { append("ref,").append(n(it, 3)).append('\n') }
        for (w in s.plan.warnings) append("warn,").append(w.replace('\n', ' ')).append('\n')
        for (p in s.plan.spots) append("spot,").append(listOf(p.index.toString(), p.pass.name, p.line.toString(), ll(p.position.lat), ll(p.position.lon), n(p.heightM),
            n(p.aboveGroundM), n(p.yawDeg), n(p.pitchDeg), if (p.groundKnown) "1" else "0").joinToString(",")).append('\n')
        for ((i, t) in s.done.entries.sortedBy { it.key }) append("done,").append(i).append(',').append(t).append('\n')
        for (h in s.shots) append("shot,").append(listOf(h.tMs.toString(), ll(h.position.lat), ll(h.position.lon), n(h.heightM), n(h.yawDeg), n(h.pitchDeg), h.spot?.toString() ?: "").joinToString(",")).append('\n')
    }

    /** Reads what [write] wrote; null if it isn't a scan file. Lines it can't read are skipped. */
    fun read(text: String): ScanSession? {
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.firstOrNull() != HEAD) return null
        fun d(x: String?) = x?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
        var id: String? = null; var created = 0L; var target = 0
        var settings = ScanSettings(); var bearing = 0.0
        var area = emptyList<LatLon>()
        var ref: Double? = null
        val warns = ArrayList<String>(); val spots = ArrayList<ScanSpot>(); val done = LinkedHashMap<Int, Long>(); val shots = ArrayList<ScanShot>()
        for (line in lines.drop(1)) {
            val c = line.split(',')
            runCatching {
                when (c[0]) {
                    "id" -> { id = c[1]; created = c[2].toLong(); target = c[3].toInt() }
                    "settings" -> {
                        settings = ScanSettings(c[1].toDouble(), c[2].toDouble(), ScanPattern.valueOf(c[3]), c[4].toDouble(), c[5].toDouble(), c[6].toDouble(), c[7].toDouble(),
                            ScanCapture.valueOf(c[8]), DroneModel.valueOf(c[9]), c[10].toInt())
                        bearing = c[11].toDouble()
                    }
                    "area" -> area = line.removePrefix("area,").split(';').mapNotNull { pr -> pr.trim().split(' ').takeIf { it.size == 2 }?.let { LatLon(it[0].toDouble(), it[1].toDouble()) } }
                    "warn" -> warns += line.removePrefix("warn,")
                    "ref" -> ref = c[1].toDouble()
                    "spot" -> spots += ScanSpot(c[1].toInt(), ScanPass.valueOf(c[2]), c[3].toInt(), LatLon(c[4].toDouble(), c[5].toDouble()), c[6].toDouble(), c[7].toDouble(),
                        c[8].toDouble(), c[9].toDouble(), c[10] == "1")
                    "done" -> done[c[1].toInt()] = c[2].toLong()
                    "shot" -> shots += ScanShot(c[1].toLong(), LatLon(c[2].toDouble(), c[3].toDouble()), d(c[4]), d(c[5]), d(c[6]), c.getOrNull(7)?.toIntOrNull())
                }
            }
        }
        val sid = id ?: return null
        // spots are numbered by position in the list; a file with gaps is renumbered rather than trusted
        val ordered = spots.sortedBy { it.index }.mapIndexed { i, s -> s.copy(index = i) }
        return ScanSession(sid, created, ScanPlan(area, settings, ordered, bearing, warns, ref), done.filterKeys { it in ordered.indices }, shots, target.coerceIn(0, max(0, ordered.size - 1)))
    }

    private fun iso(ms: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))
    private fun local(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
    private const val FT = 3.28084
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** The area outline as GeoJSON: WebODM's "boundary" option takes it to crop the result. */
    fun areaGeoJson(s: ScanSession): String {
        val ring = (s.plan.area + s.plan.area.take(1)).joinToString(",") { "[${ll(it.lon)},${ll(it.lat)}]" }
        return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"name":"DroneSurvey scan ${s.id}"},"geometry":{"type":"Polygon","coordinates":[[$ring]]}}]}""" + "\n"
    }

    /**
     * The capture log (spec, "What the app must hand over"): each photo with its planned spot, where the drone really was,
     * the camera tilt and the pass. Times are the phone's clock, to match photos on the SD card by their time.
     */
    fun captureLogCsv(s: ScanSession): String = buildString {
        append("photo,time_utc,time_phone_local,unix_ms,lat,lon,height_above_takeoff_ft,heading_deg,gimbal_pitch_deg,pass,planned_spot,planned_lat,planned_lon,planned_height_ft,off_by_ft\n")
        for ((i, h) in s.shots.withIndex()) {
            val sp = h.spot?.let { s.plan.spots.getOrNull(it) }
            append(i + 1).append(',').append(iso(h.tMs)).append(',').append(local(h.tMs)).append(',').append(h.tMs).append(',')
            append(ll(h.position.lat)).append(',').append(ll(h.position.lon)).append(',').append(n(h.heightM?.times(FT), 1)).append(',')
            append(n(h.yawDeg, 0)).append(',').append(n(h.pitchDeg, 0)).append(',').append(sp?.pass?.short ?: "off plan").append(',')
            append(sp?.let { (it.index + 1).toString() } ?: "").append(',').append(sp?.let { ll(it.position.lat) } ?: "").append(',').append(sp?.let { ll(it.position.lon) } ?: "").append(',')
            append(sp?.let { n(it.heightM * FT, 1) } ?: "").append(',').append(sp?.let { n(Geo.distanceM(it.position, h.position) * FT, 1) } ?: "").append('\n')
        }
    }

    /** The plan for Google Earth or CalTopo: the area, then each pass's spots, done ones and missed ones in their own folders. */
    fun planKml(s: ScanSession): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>DroneSurvey scan ${esc(s.id)}</name>""").append('\n')
        append("<Style id=\"area\"><LineStyle><color>ffffdf19</color><width>3</width></LineStyle><PolyStyle><color>2019dfff</color></PolyStyle></Style>\n")
        append("<Style id=\"done\"><IconStyle><color>ffdff270</color><scale>0.6</scale></IconStyle></Style>\n")
        append("<Style id=\"missed\"><IconStyle><color>ff49aeff</color><scale>0.8</scale></IconStyle></Style>\n")
        if (s.plan.area.size >= 3) {
            append("<Placemark><name>Scan area</name><styleUrl>#area</styleUrl><Polygon><outerBoundaryIs><LinearRing><coordinates>")
            (s.plan.area + s.plan.area.first()).forEach { append(ll(it.lon)).append(',').append(ll(it.lat)).append(",0 ") }
            append("</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>\n")
        }
        for (pass in ScanPass.entries) {
            val spots = s.plan.spots.filter { it.pass == pass }
            if (spots.isEmpty()) continue
            for ((label, list) in listOf("done" to spots.filter { it.index in s.done.keys }, "missed" to spots.filter { it.index !in s.done.keys })) {
                if (list.isEmpty()) continue
                append("<Folder><name>").append(esc(pass.label)).append(" · ").append(if (label == "done") "taken" else "missed").append(" (").append(list.size).append(")</name>\n")
                for (p in list) {
                    append("<Placemark><name>").append(p.index + 1).append("</name><styleUrl>#").append(label).append("</styleUrl><description>")
                    append(esc("${pass.label}, ${n(p.heightM * FT, 0)} ft above take-off, heading ${n(p.yawDeg, 0)}°, tilt ${n(p.pitchDeg, 0)}°"))
                    append("</description><Point><altitudeMode>relativeToGround</altitudeMode><coordinates>").append(ll(p.position.lon)).append(',').append(ll(p.position.lat))
                    append(',').append(n(p.aboveGroundM, 1)).append("</coordinates></Point></Placemark>\n")
                }
                append("</Folder>\n")
            }
        }
        append("</Document></kml>\n")
    }

    /** Plain steps for the PC side, with this scan's own numbers. */
    fun readme(s: ScanSession): String = buildString {
        val p = s.plan; val st = p.settings
        val first = s.shots.minOfOrNull { it.tMs }; val last = s.shots.maxOfOrNull { it.tMs }
        append("DroneSurvey scan ").append(s.id).append('\n')
        append("=".repeat(16 + s.id.length)).append("\n\n")
        append("What's in this folder\n")
        append("- capture-log.csv: every photo the app saw taken, with its planned spot, where the drone really was, tilt and pass.\n")
        append("- scan-area.geojson: the area you drew (WebODM can crop to it).\n")
        append("- scan-plan.kml: the area and every spot, taken and missed (Google Earth, CalTopo).\n\n")
        append("This scan\n")
        append("- ").append(s.doneCount).append(" of ").append(s.total).append(" spots taken, ").append(s.shots.size).append(" photos in the log.\n")
        append("- Pattern: ").append(st.pattern.label).append(". Camera ").append(n(st.aboveTreesM * FT, 0)).append(" ft above treetops of ").append(n(st.treeHeightM * FT, 0)).append(" ft.\n")
        append("- Detail at the treetops: about ").append(n(p.detailCmPerPx / 2.54, 2)).append(" in per pixel.\n")
        if (first != null && last != null) append("- Photos taken between ").append(local(first)).append(" and ").append(local(last)).append(" (phone's clock).\n")
        append("\nStep 1: copy the photos\n")
        append("Take the drone's microSD card (or plug the drone in by USB) and copy the full-size original photos taken between the times above\n")
        append("from DCIM into one folder on the PC. Don't use photos sent through a chat app or the DJI Fly album: those copies can lose the GPS\n")
        append("and camera data the 3D software needs. The drone writes its own GPS position and gimbal angle into every original.\n")
        append("Delete any photos of the take-off and landing (sky, feet, the ground right under the drone).\n\n")
        append("Step 2a: WebODM (best for terrain, trees and anything with a real-world position)\n")
        append("1. New project > Select images and GCP > pick all the photos.\n")
        append("2. Options: start from the \"3D Model\" preset. Turn on gltf (it is off by default) so you also get a GLB file.\n")
        append("   For a copy that opens smoothly on the phone, set mesh-size to 50000 (default 200000). For dense trees,\n")
        append("   feature-quality high or ultra helps. Under boundary you can load scan-area.geojson to crop the result.\n")
        append("3. Start. About 16 GB of RAM handles ~250 photos, 32 GB ~500.\n")
        append("4. To view it in DroneSurvey: Download assets > Textured model (a zip with the OBJ, MTL and textures), or Point cloud as PLY or LAS.\n")
        append("   GLB and the default LAZ point cloud don't open in this app yet.\n\n")
        append("Step 2b: Meshroom (best for one object close up; its default pipeline needs an NVIDIA graphics card)\n")
        append("1. Drag the photos into Meshroom, save the project, press Start.\n")
        append("2. When it's done, zip the Texturing folder (texturedMesh.obj, .mtl and the texture images) from the project's MeshroomCache.\n\n")
        append("Step 3: view it on the phone\n")
        append("Copy the zip (or the .ply / .las) to the phone, then in DroneSurvey: Menu > Tools > 3D results > Import.\n\n")
        append("Only if the photos have no GPS (for example after an editing program stripped it): WebODM takes a geo.txt file whose first\n")
        append("line is EPSG:4326 and each later line is: filename longitude latitude altitude. Build it from capture-log.csv by matching\n")
        append("each photo's time. With the drone's original photos you don't need it.\n\n")
        append("Heights and positions in these files are what the app planned and saw; nothing here has been checked against survey markers.\n")
    }
}
