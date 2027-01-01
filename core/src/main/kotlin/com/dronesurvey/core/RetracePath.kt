package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Return along my path (default off, the pilot's setting): the app keeps a light breadcrumb trail of where the drone flew,
 * and on the pilot's hold flies it back the same way with virtual sticks, nose first, never lower than the trail was (plus a
 * margin), slower where the pilot flew slowly or the trail turns sharply. It's stick emulation, so it can't be perfect: GPS
 * drift, wind and DJI's own braking all move the drone a little off the line. Anything that looks wrong stops it, and the
 * drone then hovers (the guard releases virtual sticks); DJI's own Return home and its signal-loss setting are untouched.
 * Pure maths: [AutoStickGuard] still decides whether anything is sent.
 *
 * Where it runs: the demo drone, DJI's simulator and a real drone in the air (since Dec 31, 8798975b). [review] checks the
 * path, position, heading, height ceiling, battery and obstacle sensors; it doesn't ask for the demo drone or the simulator,
 * and neither does the guard's motion check for [Motion.Retrace]. Untested in real flight (docs/FLIGHT_TESTS.md).
 */
data class TrailPoint(val pos: LatLon, val heightM: Double, val speedMs: Double)

/** Keeps the trail: a point every [STEP_M] across or [STEP_H_M] up or down while flying with good GPS, never during a return. */
class TrailRecorder(private val maxPoints: Int = MAX_POINTS) {
    private val pts = ArrayList<TrailPoint>()
    val points: List<TrailPoint> get() = pts
    /** Changes whenever the trail changes, so a cached plan knows it is out of date. */
    var version = 0; private set
    private var wasFlying = false
    private var paused = false
    private var batteryStart: Pair<Long, Int>? = null
    private var batteryNow: Pair<Long, Int>? = null

    /** [returning]: a return along the trail is running, so its own flight isn't added (and the trail is cut where it stopped). */
    fun observe(t: Telemetry, nowMs: Long, returning: Boolean) {
        val flying = t.connected && t.stateFresh && t.flying
        if (flying && !wasFlying && !returning) { pts.clear(); batteryStart = null; version++ }
        wasFlying = flying || (wasFlying && !t.stateFresh)
        if (!flying) return
        t.batteryPct?.let { b -> if (batteryStart == null) batteryStart = nowMs to b; batteryNow = nowMs to b }
        val p = t.position?.takeIf { it.valid } ?: return
        val h = t.heightM?.takeIf { it.isFinite() } ?: return
        if (returning) { paused = true; return }
        if (paused) { paused = false; cutAt(p) }
        // a fix that wanders isn't a path to follow back: leave a gap instead
        if ((t.gpsLevel ?: 0) < AutoStickGuard.MIN_GPS_START) return
        val last = pts.lastOrNull()
        if (last == null || Geo.distanceM(last.pos, p) >= STEP_M * 0.99 || abs(last.heightM - h) >= STEP_H_M) {
            pts += TrailPoint(p, h, t.horizontalSpeedMs)
            if (pts.size > maxPoints) thin()
            version++
        }
    }

    /** Battery used per second so far, when there is enough flight to tell (two minutes and two points); else null. */
    fun batteryRatePctS(): Double? {
        val (t0, b0) = batteryStart ?: return null
        val (t1, b1) = batteryNow ?: return null
        val s = (t1 - t0) / 1000.0
        return if (s >= 120 && b0 - b1 >= 2) (b0 - b1) / s else null
    }

    /** After a return stopped part way: drop the trail beyond the point nearest the drone, so new flying carries on from there. */
    private fun cutAt(p: LatLon) {
        val k = pts.indices.minByOrNull { Geo.distanceM(pts[it].pos, p) } ?: return
        while (pts.size > k + 1) pts.removeAt(pts.lastIndex)
        version++
    }

    /** Full: keep the shape and heights of the older half with fewer points (the newest stay as flown). */
    private fun thin() {
        val half = pts.size / 2
        val kept = RetracePath.simplify(pts.subList(0, half + 1).toList(), 1.0).map { pts[it] }
        val rest = pts.subList(half + 1, pts.size).toList()
        pts.clear(); pts += kept; pts += rest
        // shortcut: a trail that is still too long after one thinning drops every other old point; fine for one battery's flying
        if (pts.size > maxPoints) { val old = pts.filterIndexed { i, _ -> i % 2 == 0 || i >= pts.size - maxPoints / 4 }; pts.clear(); pts += old }
    }

    companion object {
        const val STEP_M = 2.0
        const val STEP_H_M = 1.0
        /** About 16 km of flying at one point every 2 m before thinning starts: more than a Mini 2's battery. */
        const val MAX_POINTS = 8_000
    }
}

/** The way back, worked out from the trail: corners in flying order (drone end first), and per stretch its floor and speed. */
data class RetraceSpec(
    val corners: List<LatLon>,
    /** For stretch i (corners[i] to corners[i+1]): never lower than this, metres above takeoff (highest trail point there + margin). */
    val floors: List<Double>,
    /** For stretch i: the speed cap, slower where the pilot flew slowly. */
    val speeds: List<Double>,
    /** The trail version it was worked out from. */
    val trailVersion: Int,
    /** Battery per second to plan with. */
    val batteryRatePctS: Double,
    /** How far the drone was from the trail's end when this was worked out. */
    val offTrailM: Double,
) {
    val stretches: Int get() = corners.size - 1
    val lengthM: Double get() = corners.zipWithNext { a, b -> Geo.distanceM(a, b) }.sum()
    val highestM: Double get() = floors.maxOrNull() ?: 0.0
    /** Corners where the path turns by more than [RetracePath.CORNER_DEG]. */
    val sharpTurns: Int get() = (1 until corners.size - 1).count { RetracePath.turnDeg(corners[it - 1], corners[it], corners[it + 1]) > RetracePath.CORNER_DEG }
}

object RetracePath {
    /** How far the simplified path may cut inside the trail, across. */
    const val SIMPLIFY_M = 2.0
    /** Above the highest point of the trail on each stretch. */
    const val HEIGHT_MARGIN_M = 2.0
    const val SPEED_MS = LegSupervisor.SPEED_MS
    /** Where the pilot flew slowly, or at a sharp corner. */
    const val TIGHT_SPEED_MS = 1.0
    /** A trail flown slower than this was a tight spot. */
    const val TIGHT_TRAIL_MS = 1.5
    const val CORNER_DEG = 45.0
    /** The drone must be this close to the trail's end to start. */
    const val START_M = 10.0
    const val MIN_PATH_M = 10.0
    const val CORRIDOR_M = LegSupervisor.CORRIDOR_M
    const val ARRIVE_M = 2.0
    /** Battery left at the end of the path, at the least. */
    const val RESERVE_PCT = 15
    /** Planned when the flight is too short to tell: 100 % in under 17 minutes, worse than any supported drone. */
    const val FALLBACK_RATE_PCT_S = 0.1
    /** DJI's own flight time left must cover the time back plus this. */
    const val RESERVE_S = 60
    /** Something the front sensor sees this close ahead stops the return. */
    const val OBSTACLE_STOP_M = 5.0
    const val LOOK_AHEAD_M = 5.0
    const val DECEL_MS2 = LegSupervisor.DECEL_MS2

    /** Douglas-Peucker on the trail, across only: the indices kept, first and last always. */
    fun simplify(trail: List<TrailPoint>, tolM: Double): List<Int> {
        if (trail.size <= 2) return trail.indices.toList()
        val keep = BooleanArray(trail.size).also { it[0] = true; it[it.lastIndex] = true }
        val stack = ArrayDeque(listOf(0 to trail.lastIndex))
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var far = -1; var farD = tolM
            for (i in a + 1 until b) {
                // a height change of more than the margin counts too, so a climb over a tree stays a corner
                val d = max(LegSupervisor.crossTrackM(trail[a].pos, trail[b].pos, trail[i].pos),
                    abs(trail[i].heightM - (trail[a].heightM + (trail[b].heightM - trail[a].heightM) * (i - a).toDouble() / (b - a))))
                if (d > farD) { far = i; farD = d }
            }
            if (far >= 0) { keep[far] = true; stack += a to far; stack += far to b }
        }
        return keep.indices.filter { keep[it] }
    }

    /** Degrees the path turns at [b] (0 = straight on, 180 = straight back). */
    fun turnDeg(a: LatLon, b: LatLon, c: LatLon): Double = abs(Geo.norm180(Geo.bearingDeg(b, c) - Geo.bearingDeg(a, b)))

    /**
     * The way back from [pos], or null when there's no usable trail: fewer than two points, or the drone more than [START_M]
     * from every point near the end. It starts at the newest trail point within [START_M] of the drone.
     */
    fun plan(trail: TrailRecorder, pos: LatLon, topMs: Double = SPEED_MS): RetraceSpec? {
        val fast = topMs.coerceIn(TIGHT_SPEED_MS, StickCommand.CEILING_MS)
        val pts = trail.points
        if (pts.size < 2) return null
        val k = (pts.lastIndex downTo 0).firstOrNull { Geo.distanceM(pts[it].pos, pos) <= START_M } ?: return null
        val back = pts.subList(0, k + 1).reversed()
        if (back.size < 2) return null
        val keep = simplify(back, SIMPLIFY_M)
        val corners = ArrayList<LatLon>(keep.size + 1)
        val floors = ArrayList<Double>(); val speeds = ArrayList<Double>()
        corners += pos
        // the stretch from the drone to the trail's end: as high as the end of the trail and the drone's own height there
        for ((j, i) in keep.withIndex()) {
            val from = if (j == 0) 0 else keep[j - 1]
            val span = back.subList(from, i + 1)
            if (j == 0 && Geo.distanceM(pos, back[0].pos) < 0.5) continue
            corners += back[i].pos
            floors += span.maxOf { it.heightM } + HEIGHT_MARGIN_M
            val slow = span.map { it.speedMs }.sorted()[span.size / 2] < TIGHT_TRAIL_MS
            speeds += if (slow) TIGHT_SPEED_MS else fast
        }
        if (corners.size < 2) return null
        return RetraceSpec(corners, floors, speeds, trail.version, trail.batteryRatePctS() ?: FALLBACK_RATE_PCT_S, Geo.distanceM(pos, back[0].pos))
    }

    /** Seconds to fly the rest from stretch [from], at [h] metres now: each stretch at its speed, climbs at 1 m/s, a pause per sharp turn. */
    fun timeLeftS(s: RetraceSpec, from: Int, h: Double, pos: LatLon? = null): Double {
        var t = 0.0; var height = h
        for (i in from until s.stretches) {
            val a = if (i == from && pos != null) pos else s.corners[i]
            t += Geo.distanceM(a, s.corners[i + 1]) / s.speeds[i]
            if (s.floors[i] > height) t += (s.floors[i] - height) / LegSupervisor.CLIMB_MS
            height = s.floors[i]
            if (i + 1 < s.stretches && turnDeg(s.corners[i], s.corners[i + 1], s.corners[i + 2]) > CORNER_DEG) t += 5.0
        }
        return t
    }

    /** Battery the rest would use, percent, with a third added for wind and braking. */
    fun batteryNeedPct(s: RetraceSpec, from: Int, h: Double, pos: LatLon? = null): Double = timeLeftS(s, from, h, pos) * s.batteryRatePctS * 1.33

    /** Why the battery can't carry the rest, or null. Checks the trail's own rate, and DJI's flight time left when it's reported. */
    fun batteryProblem(s: RetraceSpec, t: Telemetry, from: Int, pos: LatLon?): String? {
        val h = t.heightM ?: return null
        val need = batteryNeedPct(s, from, h, pos)
        val b = t.batteryPct ?: return "Battery level isn't reported."
        if (t.batteryCritical || b - need < RESERVE_PCT) return String.format(Locale.US, "Battery %d%%: the way back needs about %.0f%% and %d%% must be left.", b, need, RESERVE_PCT)
        val left = t.flightTimeLeftSec
        val time = timeLeftS(s, from, h, pos)
        if (left != null && left > 0 && left < time + RESERVE_S) return "DJI says ${Units.clock(left)} of flying is left; the way back takes about ${Units.clock(time.toInt())}."
        return null
    }

    /**
     * Something the drone's obstacle sensors see ahead (the nose, which faces where it flies), closer than [OBSTACLE_STOP_M] or
     * the room it needs to stop from its speed now (core/AutoSpeed.kt), whichever is more.
     * [wallMs] is the phone's clock, which the readings are stamped with. The demo drone's pretend tree moves with the drone and
     * isn't anywhere, so it never stops a return. Drones without front sensors (Mini 2, Mini SE) see nothing here.
     */
    fun obstacleAhead(t: Telemetry, wallMs: Long): Double? {
        val o = t.obstacles?.takeIf { it.source != ObstacleSource.DEMO } ?: return null
        if (wallMs - o.atMs !in 0..Obstacles.STALE_MS) return null
        val stop = max(OBSTACLE_STOP_M, AutoSpeed.stopM(t.horizontalSpeedMs.takeIf { it.isFinite() } ?: 0.0))
        return listOf(-15.0, 0.0, 15.0).mapNotNull { o.at(it) }.minOrNull()?.takeIf { it < stop }
    }

    /** Problems before a return can start. Empty = OK to authorise. */
    fun review(s: RetraceSpec?, t: Telemetry, wallMs: Long = System.currentTimeMillis()): List<String> {
        val p = mutableListOf<String>()
        if (s == null) return listOf("No recorded path near the drone yet. The path is kept from takeoff while GPS is good (level ${AutoStickGuard.MIN_GPS_START} or more).")
        val pos = t.position?.takeIf { it.valid }
        val h = t.heightM?.takeIf { it.isFinite() }
        if (pos == null || h == null) p += "The drone's position isn't known."
        if (t.aircraftYawDeg?.isFinite() != true) p += "The drone's heading isn't known."
        if (s.lengthM < MIN_PATH_M) p += "The recorded path is only ${Units.ft(s.lengthM)}: fly back by hand."
        if (s.highestM > AutoStickGuard.MAX_HEIGHT_M) p += "Part of the path would fly above 400 ft."
        if (pos != null && Geo.distanceM(pos, s.corners[0]) > START_M) p += "The drone has moved: look at the path again."
        if (pos != null && h != null) batteryProblem(s, t, 0, pos)?.let { p += it }
        obstacleAhead(t, wallMs)?.let { p += "The obstacle sensors see something ${Units.ft(it)} ahead." }
        return p.distinct()
    }

    /** Where the return is: the stretch it's on, and the closing-in watch. */
    class Progress {
        var stretch = 0
        val watch = LegSupervisor.Progress()
        fun reset(nowMs: Long) { stretch = 0; watch.reset(nowMs, Double.MAX_VALUE) }
    }

    /** One tick of the return. [startMs] is when TRACK began. */
    fun step(s: RetraceSpec, t: Telemetry, nowMs: Long, startMs: Long, pr: Progress, wallMs: Long = System.currentTimeMillis()): LegStep {
        val pos = t.position?.takeIf { it.valid } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's position was lost.")
        val h = t.heightM?.takeIf { it.isFinite() } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's height was lost.")
        val yaw = t.aircraftYawDeg?.takeIf { it.isFinite() } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's heading was lost.")
        if ((t.gpsLevel ?: 0) < AutoStickGuard.MIN_GPS_START) return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "GPS got weaker (level ${t.gpsLevel ?: 0}): hovering.")

        // move on to the next stretch once this one's corner is reached, or passed
        while (pr.stretch < s.stretches - 1) {
            val a = s.corners[pr.stretch]; val b = s.corners[pr.stretch + 1]
            if (Geo.distanceM(pos, b) <= ARRIVE_M || along(a, b, pos) >= Geo.distanceM(a, b)) { pr.stretch++; pr.watch.reset(nowMs, Double.MAX_VALUE) } else break
        }
        val i = pr.stretch
        val a = s.corners[i]; val b = s.corners[i + 1]
        val floor = s.floors[i]
        val remaining = Geo.distanceM(pos, b) + (i + 1 until s.stretches).sumOf { Geo.distanceM(s.corners[it], s.corners[it + 1]) }
        val dh = floor - h
        // near a corner the drone may cut inside a little: the closer of this stretch and the last one counts
        val cross = min(LegSupervisor.crossTrackM(a, b, pos), if (i > 0) LegSupervisor.crossTrackM(s.corners[i - 1], a, pos) else Double.MAX_VALUE)
        if (cross > CORRIDOR_M) return LegStep(StickCommand.ZERO, remaining, dh, fault = String.format(Locale.US, "Drifted %s off the recorded path.", Units.ft(cross)))
        val budgetMs = ((timeLeftS(s, 0, h) * 2 + 30) * 1000).toLong()
        if (nowMs - startMs > budgetMs) return LegStep(StickCommand.ZERO, remaining, dh, fault = "The return took too long.")
        batteryProblem(s, t, i, pos)?.let { return LegStep(StickCommand.ZERO, remaining, dh, fault = it) }
        obstacleAhead(t, wallMs)?.let { return LegStep(StickCommand.ZERO, remaining, dh, fault = "Obstacle sensors: something ${Units.ft(it)} ahead.") }

        val last = i == s.stretches - 1
        if (last && Geo.distanceM(pos, b) <= ARRIVE_M && dh <= LegSupervisor.ARRIVE_HEIGHT_M)
            return LegStep(StickCommand.ZERO, remaining, dh, arrive = true, phase = "Back at the start of the path")

        // never lower than the floor: climb in place first when below it; come down to it gently while moving
        val up = (0.5 * dh).coerceIn(-0.5, LegSupervisor.CLIMB_MS)
        if (dh > 1.0) {
            pr.watch.reset(nowMs, remaining)
            if (!pr.watch.heightOk(nowMs, dh)) return LegStep(StickCommand.ZERO, remaining, dh, fault = "Not climbing.")
            return LegStep(StickCommand(upMs = up).clamped(), remaining, dh, phase = "Climbing to the path's height")
        }
        pr.watch.heightReset()

        // nose first toward a point a little ahead on the path, so the front sensors look where it goes
        val aim = ahead(s, i, pos, max(LOOK_AHEAD_M, 1.5 * s.speeds[i]))
        val err = Geo.norm180(Geo.bearingDeg(pos, aim) - yaw)
        val yawRate = (1.0 * err).coerceIn(-LegSupervisor.TURN_DEG_S, LegSupervisor.TURN_DEG_S)
        if (abs(err) > LegSupervisor.FACE_DEG + 10) {
            pr.watch.reset(nowMs, remaining)
            return LegStep(StickCommand(upMs = up, yawDegS = yawRate).clamped(), remaining, dh, phase = "Turning to face the path")
        }
        // slow for the next sharp corner and for the end; slow all along a stretch the pilot flew slowly
        val toB = Geo.distanceM(pos, b)
        val cornerV = when {
            last -> 0.0
            turnDeg(a, b, s.corners[i + 2]) > CORNER_DEG -> TIGHT_SPEED_MS
            else -> s.speeds[i + 1]
        }
        val v = min(s.speeds[i], sqrt(cornerV * cornerV + 2 * DECEL_MS2 * max(0.0, toB - if (last) ARRIVE_M else 0.0))).coerceAtLeast(0.3)
        val r = Geo.rad(err)
        if (!pr.watch.ok(nowMs, remaining)) return LegStep(StickCommand.ZERO, remaining, dh, fault = "Not getting along the path.")
        return LegStep(StickCommand(v * cos(r), (v * sin(r)).coerceIn(-0.5, 0.5), up, yawRate).clamped(s.speeds[i]), remaining, dh,
            phase = if (v < s.speeds.max() - 0.01) "Following the path slowly" else "Following the path")
    }

    /** How far along a→b the point [p] lies, metres. */
    private fun along(a: LatLon, b: LatLon, p: LatLon): Double {
        val (bx, by) = Geo.toEastNorth(a, b); val (px, py) = Geo.toEastNorth(a, p)
        val l = hypot(bx, by)
        return if (l < 1e-6) 0.0 else (px * bx + py * by) / l
    }

    /** The point [dist] metres ahead along the path from the drone's place on stretch [i]. */
    private fun ahead(s: RetraceSpec, i: Int, pos: LatLon, dist: Double): LatLon {
        var a = s.corners[i]; var b = s.corners[i + 1]
        var at = along(a, b, pos).coerceAtLeast(0.0)
        var left = dist
        var k = i
        while (true) {
            val len = Geo.distanceM(a, b)
            if (at + left <= len || k + 1 >= s.stretches) return Geo.destination(a, Geo.bearingDeg(a, b), min(len, at + left))
            left -= len - at; at = 0.0; k++
            a = s.corners[k]; b = s.corners[k + 1]
        }
    }
}
