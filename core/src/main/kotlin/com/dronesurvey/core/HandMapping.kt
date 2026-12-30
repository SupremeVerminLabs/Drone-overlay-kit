package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Hand-flown mapping (ScanCapture.DISTANCE): the pilot flies a scan's lines with the sticks, the app shows the line to follow
 * and takes a photo every few metres, like ArduPilot's distance trigger. Nothing here sends a flight command; the only thing
 * the app asks of the drone is a single photo.
 *
 * How fast photos can come: DJI lists 2 s as the shortest Timed shot for JPEG on both drones, 5 s with RAW, 7 s for the
 * Air 2's 48 MP mode (CameraProfiles.minIntervalSec), and DJI's SDK refuses a new photo while the last one is still being
 * saved (SystemState.isStoringPhoto). So the gap between photos is never shorter than that, and the speed shown to the pilot
 * keeps each photo's spacing at that pace.
 */
object HandMapping {
    /** The slowest steady speed worth asking of a pilot on the sticks, m/s (about 2 mph). */
    const val SLOWEST_MS = 1.0
    /** Allowance for the round trip of each photo request (the app's mode check alone waits 300 ms). */
    const val REQUEST_MARGIN_S = 0.5

    /** The closest spacing worth flying: the photo gap at the slowest speed, and never under the plan's own floor. */
    fun minSpacingM(minIntervalS: Double): Double = max(ScanPlanner.MIN_SPACING_M, minIntervalS * SLOWEST_MS)

    /** Spacing between photos along [line]: the gap its spots were planned at, held to [minSpacingM]. */
    fun spacingM(line: List<ScanSpot>, minIntervalS: Double): Double {
        val gaps = line.zipWithNext { a, b -> Geo.distanceM(a.position, b.position) }.sorted()
        return max(minSpacingM(minIntervalS), gaps.getOrNull(gaps.size / 2) ?: 0.0)
    }

    /** The fastest the pilot can fly and still get a photo every [spacingM]. */
    fun maxSpeedMs(spacingM: Double, minIntervalS: Double): Double = spacingM / (minIntervalS + REQUEST_MARGIN_S)

    /** The sharpest turn between spots that still counts as the same line: corridor bends and facade circles bend, a grid's step across turns 90°. */
    const val MAX_TURN_DEG = 60.0
    /** Straight up or down by more than this starts a new line (the next row up a facade). */
    const val ROW_STEP_M = 2.0

    /**
     * The plan's lines, in flying order: runs of spots one after another on the same pass, line and height, bending no more
     * than [MAX_TURN_DEG] at a time. A scan numbers its lines; a planner or field mission doesn't, but the step across to its
     * next line turns sharply, and a facade's next row starts straight above the last.
     */
    fun lines(plan: ScanPlan): List<List<ScanSpot>> {
        val out = ArrayList<MutableList<ScanSpot>>()
        for (sp in plan.spots) {
            val run = out.lastOrNull()
            val last = run?.last()
            val gap = last?.let { Geo.distanceM(it.position, sp.position) } ?: 0.0
            // straight up or down to the next spot is a facade's next row (terrain-following lines climb as they go, so they stay one line)
            val climbOnly = last != null && gap < 0.5 && abs(last.heightM - sp.heightM) > ROW_STEP_M
            val sameWay = run != null && last != null && !climbOnly && (run.size < 2 || gap < 0.5 ||
                abs(Geo.norm180(Geo.bearingDeg(last.position, sp.position) - Geo.bearingDeg(run[run.size - 2].position, last.position))) <= MAX_TURN_DEG)
            if (sameWay && last!!.pass == sp.pass && last.line == sp.line) run!! += sp else out += mutableListOf(sp)
        }
        return out
    }

    /**
     * True when the route is made of lines (most spots sit on lines of 3 or more): a grid, a corridor, a facade's rows or
     * an oblique pass. Photos by distance make sense for it.
     */
    fun gridLike(plan: ScanPlan): Boolean {
        val lines = lines(plan)
        return lines.any { it.size >= 3 } && lines.filter { it.size >= 3 }.sumOf { it.size } >= 0.8 * plan.spots.size
    }

    /** Along, across (+ = right of the line) and bearing where [p] is nearest the path [pts]; null when the path has no length. */
    private fun project(pts: List<LatLon>, p: LatLon): Triple<Double, Double, Double>? {
        val segs = pts.zipWithNext().filter { (a, b) -> Geo.distanceM(a, b) >= 0.1 }
        var best: Triple<Double, Double, Double>? = null
        var bestOff = Double.MAX_VALUE
        var base = 0.0
        segs.forEachIndexed { i, (a, b) ->
            val len = Geo.distanceM(a, b)
            val br = Geo.bearingDeg(a, b)
            val r = Geo.rad(br)
            val (e, n) = Geo.toEastNorth(a, p)
            val along = e * sin(r) + n * cos(r)
            val cross = e * cos(r) - n * sin(r)
            val off = kotlin.math.hypot(along - along.coerceIn(0.0, len), cross)
            // only the first and last parts run on past the path's ends
            val a2 = if (i == 0 && i == segs.lastIndex) along else if (i == 0) min(along, len) else if (i == segs.lastIndex) max(along, 0.0) else along.coerceIn(0.0, len)
            if (off < bestOff) { bestOff = off; best = Triple(base + a2, cross, br) }
            base += len
        }
        return best
    }

    private fun pointAlong(pts: List<LatLon>, d: Double): LatLon {
        var left = d
        for ((a, b) in pts.zipWithNext()) {
            val len = Geo.distanceM(a, b)
            if (left <= len && len > 0) return Geo.destination(a, Geo.bearingDeg(a, b), left)
            left -= len
        }
        return pts.last()
    }

    private fun lineOf(lines: List<List<ScanSpot>>, spot: ScanSpot): Int = lines.indexOfFirst { l -> l.any { it.index == spot.index } }

    /** Directions along the line the target spot is on; null when the position isn't known or there's no target. */
    fun guide(session: ScanSession, t: Telemetry, minIntervalS: Double): LineGuide? {
        val target = session.targetSpot ?: return null
        val pos = t.position?.takeIf { it.valid } ?: return null
        val all = lines(session.plan)
        val at = lineOf(all, target)
        val spots = all[at]
        val path = spots.map { it.position }
        val start = path.first()
        val end = path.last()
        val length = path.zipWithNext { a, b -> Geo.distanceM(a, b) }.sum()
        // a line can bend (corridors, round a tower): the drone is measured against its nearest part
        val (along, cross, bearing) = project(path, pos) ?: run {
            val b = Geo.rad(target.yawDeg)
            val (e, n) = Geo.toEastNorth(start, pos)
            Triple(e * sin(b) + n * cos(b), e * cos(b) - n * sin(b), target.yawDeg)
        }
        val spacing = spacingM(spots, minIntervalS)
        // the arrow points at a place a little ahead on the line, so it brings the drone onto it and along it
        val aim = if (length > 0.1) pointAlong(path, (max(along, 0.0) + 15.0).coerceAtMost(length)) else start
        val yaw = t.gimbalYawDeg ?: t.aircraftYawDeg
        // height and facing come from the spot the drone is at, not the target: a photo that matched no spot leaves the target
        // behind, and round a tower or a bend its facing is no longer the drone's
        val here = spots.minBy { Geo.distanceM(pos, it.position) }
        return LineGuide(at, target.pass, all.size, start, end, bearing, length, along, cross,
            corridorM = max(4.0, spacing * 0.8), spacingM = spacing, speedMs = t.horizontalSpeedMs, maxSpeedMs = maxSpeedMs(spacing, minIntervalS),
            relBearingDeg = yaw?.let { Geo.norm180(Geo.bearingDeg(pos, aim) - it) }, climbM = t.heightM?.let { here.heightM - it },
            doneOnLine = spots.count { it.index in session.done.keys }, spotsOnLine = spots.size,
            heightTolM = heightTolM(all, at, here, spacing),
            // a straight-down photo only turns with the heading; a tilted one (facade, oblique) must face the planned way
            turnDeg = if (here.pass == ScanPass.NADIR) null else yaw?.let { Geo.norm180(here.yawDeg - it) },
            // without a reported tilt gimbalPitchDeg is only the last tilt the app asked for: unknown, so not checked
            tiltDeg = t.gimbalPitchDeg?.takeIf { t.gimbalPitchReported }?.let { here.pitchDeg - it }, plannedPitchDeg = here.pitchDeg)
    }

    /**
     * How far from [spot]'s height still counts as at it: 2.5 m, or a tenth of its height above ground, but under half the
     * gap to a row straight above or below (another line with a spot stacked over it, within 1.5 m or 0.3 [spacingM] across), so
     * a facade's rows stay apart. A terrain-following grid's next line up a slope is beside it, not above, and doesn't count.
     */
    private fun heightTolM(all: List<List<ScanSpot>>, line: Int, spot: ScanSpot, spacingM: Double): Double {
        val stackedM = min(1.5, 0.3 * spacingM)
        val gap = all.filterIndexed { i, _ -> i != line }.flatten()
            .filter { Geo.distanceM(it.position, spot.position) <= stackedM && abs(it.heightM - spot.heightM) > ROW_STEP_M }
            .minOfOrNull { abs(it.heightM - spot.heightM) }
        val tol = max(2.5, 0.1 * spot.aboveGroundM)
        return if (gap == null) tol else min(tol, 0.45 * gap)
    }

    /** The first spot not done on a later line ([forward]) or an earlier one; null when there's none. */
    fun otherLineStart(session: ScanSession, forward: Boolean): ScanSpot? {
        val target = session.targetSpot ?: return null
        val all = lines(session.plan)
        val here = lineOf(all, target)
        val order = if (forward) (here + 1 until all.size) + (0 until here) else (here - 1 downTo 0) + (all.size - 1 downTo here + 1)
        for (i in order) all[i].firstOrNull { it.index !in session.done.keys }?.let { return it }
        return null
    }

    /** The spot a distance photo counts for: the nearest one not done on line [line] (an index into [lines]), within [posM] and [heightM] (pass [LineGuide.heightTolM]). */
    fun matchOnLine(session: ScanSession, line: Int, t: Telemetry, posM: Double, heightM: Double = 4.0): ScanSpot? {
        val p = t.position?.takeIf { it.valid } ?: return null
        val h = t.heightM ?: return null
        return lines(session.plan).getOrNull(line).orEmpty().filter { it.index !in session.done.keys && abs(it.heightM - h) <= heightM }
            .map { it to Geo.distanceM(p, it.position) }.filter { it.second <= posM }.minByOrNull { it.second }?.first
    }
}

/** Where the drone is against the line it's flying. [crossM] positive = the drone is right of the line (steer left). */
data class LineGuide(
    /** This line's place among [HandMapping.lines] (0-based), its pass, and how many lines there are. */
    val line: Int, val pass: ScanPass, val lines: Int,
    val start: LatLon, val end: LatLon, val bearingDeg: Double, val lengthM: Double,
    val alongM: Double, val crossM: Double,
    /** How far off the line still counts as on it (most of a photo's spacing, at least 4 m). */
    val corridorM: Double,
    val spacingM: Double, val speedMs: Double, val maxSpeedMs: Double,
    /** Where to steer, relative to the nose (-180..180); null when the heading isn't known. */
    val relBearingDeg: Double?,
    /** Positive = climb to the line's height; null when the height isn't known. */
    val climbM: Double?,
    val doneOnLine: Int, val spotsOnLine: Int,
    /** How far from the line's height still counts as at it: 2.5 m, or a tenth of the height above ground, under half the gap to the next row. */
    val heightTolM: Double = 2.5,
    /** Turn the nose this way (+ = right) to face the planned way; null when the heading doesn't matter or isn't known. */
    val turnDeg: Double? = null,
    /** Tilt the camera this much (+ = up) to the planned tilt; null when the drone doesn't report its tilt. */
    val tiltDeg: Double? = null,
    val plannedPitchDeg: Double = -90.0,
) {
    /** 1-based, for the pilot. */
    val number: Int get() = line + 1
    /** Inside the corridor, from one photo before the start to one photo past the end. */
    val onLine: Boolean get() = abs(crossM) <= corridorM && alongM >= -spacingM && alongM <= lengthM + spacingM
    /** Flown past the end of the line by more than one photo: time for the next line. */
    val pastEnd: Boolean get() = alongM > lengthM + spacingM
    val leftM: Double get() = (lengthM - alongM).coerceIn(0.0, lengthM)
    val tooFast: Boolean get() = speedMs > maxSpeedMs
    val heightOk: Boolean get() = climbM == null || abs(climbM) <= heightTolM
    /** The camera faces the planned way (within 25°) at the planned tilt (within 10°), where those are known. */
    val aimOk: Boolean get() = (turnDeg == null || abs(turnDeg) <= 25.0) && (tiltDeg == null || abs(tiltDeg) <= 10.0)
    /** Fraction of the line flown, 0..1. */
    val progress: Double get() = if (lengthM <= 0.0) 1.0 else min(1.0, max(0.0, alongM / lengthM))
}

/**
 * When the next distance photo is due. One request at a time: a new one waits for the drone's answer to the last, for the
 * camera's shortest gap, and for the drone to have moved [spacingM] from the last photo that went through.
 */
data class PhotoTrigger(val lastOk: LatLon? = null, val lastMs: Long = 0, val waiting: Boolean = false) {
    fun due(pos: LatLon, nowMs: Long, spacingM: Double, minIntervalS: Double): Boolean =
        !waiting && nowMs - lastMs >= (minIntervalS * 1000).toLong() && (lastOk == null || Geo.distanceM(lastOk, pos) >= spacingM)

    fun fired(nowMs: Long): PhotoTrigger = copy(lastMs = nowMs, waiting = true)

    /** The drone's answer. A photo that went through moves the spacing on from [at]; a missed one is tried again after the gap. */
    fun answered(ok: Boolean, at: LatLon?): PhotoTrigger = if (ok && at != null) copy(lastOk = at, waiting = false) else copy(waiting = false)
}
