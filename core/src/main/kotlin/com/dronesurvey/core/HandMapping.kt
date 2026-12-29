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

    /**
     * The plan's lines, in flying order: runs of spots one after another on the same pass and line, going the same way. A
     * scan numbers its lines; a planner or field grid mission doesn't, but the step across to its next line changes direction.
     */
    fun lines(plan: ScanPlan): List<List<ScanSpot>> {
        val out = ArrayList<MutableList<ScanSpot>>()
        for (sp in plan.spots) {
            val run = out.lastOrNull()
            val last = run?.last()
            val sameWay = run != null && last != null && (run.size < 2 || Geo.distanceM(last.position, sp.position) < 0.5 ||
                abs(Geo.norm180(Geo.bearingDeg(last.position, sp.position) - Geo.bearingDeg(run[run.size - 2].position, last.position))) <= 20.0)
            if (sameWay && last!!.pass == sp.pass && last.line == sp.line) run!! += sp else out += mutableListOf(sp)
        }
        return out
    }

    /** True when the route is a grid of lines (most spots sit on lines of 3 or more): photos by distance make sense for it. */
    fun gridLike(plan: ScanPlan): Boolean {
        val lines = lines(plan)
        return lines.size >= 2 && lines.filter { it.size >= 3 }.sumOf { it.size } >= 0.8 * plan.spots.size
    }

    private fun lineOf(lines: List<List<ScanSpot>>, spot: ScanSpot): Int = lines.indexOfFirst { l -> l.any { it.index == spot.index } }

    /** Directions along the line the target spot is on; null when the position isn't known or there's no target. */
    fun guide(session: ScanSession, t: Telemetry, minIntervalS: Double): LineGuide? {
        val target = session.targetSpot ?: return null
        val pos = t.position?.takeIf { it.valid } ?: return null
        val all = lines(session.plan)
        val at = lineOf(all, target)
        val spots = all[at]
        val start = spots.first().position
        val end = spots.last().position
        val length = Geo.distanceM(start, end)
        val bearing = if (length > 0.1) Geo.bearingDeg(start, end) else target.yawDeg
        val b = Geo.rad(bearing)
        val (e, n) = Geo.toEastNorth(start, pos)
        val along = e * sin(b) + n * cos(b)
        val cross = e * cos(b) - n * sin(b)
        val spacing = spacingM(spots, minIntervalS)
        // the arrow points at a place a little ahead on the line, so it brings the drone onto it and along it
        val aimAlong = (max(along, 0.0) + 15.0).coerceAtMost(length)
        val aim = Geo.fromEastNorth(start, aimAlong * sin(b), aimAlong * cos(b))
        val yaw = t.gimbalYawDeg ?: t.aircraftYawDeg
        return LineGuide(at, target.pass, all.size, start, end, bearing, length, along, cross,
            corridorM = max(4.0, spacing * 0.8), spacingM = spacing, speedMs = t.horizontalSpeedMs, maxSpeedMs = maxSpeedMs(spacing, minIntervalS),
            relBearingDeg = yaw?.let { Geo.norm180(Geo.bearingDeg(pos, aim) - it) }, climbM = t.heightM?.let { target.heightM - it },
            doneOnLine = spots.count { it.index in session.done.keys }, spotsOnLine = spots.size)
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

    /** The spot a distance photo counts for: the nearest one not done on line [line] (an index into [lines]), within [posM]. */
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
) {
    /** 1-based, for the pilot. */
    val number: Int get() = line + 1
    /** Inside the corridor, from one photo before the start to one photo past the end. */
    val onLine: Boolean get() = abs(crossM) <= corridorM && alongM >= -spacingM && alongM <= lengthM + spacingM
    /** Flown past the end of the line by more than one photo: time for the next line. */
    val pastEnd: Boolean get() = alongM > lengthM + spacingM
    val leftM: Double get() = (lengthM - alongM).coerceIn(0.0, lengthM)
    val tooFast: Boolean get() = speedMs > maxSpeedMs
    val heightOk: Boolean get() = climbM == null || abs(climbM) <= 2.5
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
