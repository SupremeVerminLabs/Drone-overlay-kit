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
 * A fluid run through a planner mission (Dec 31, Vermin: "it should fly fluid unless told to rigidly stop/take photo"): from
 * where the drone is, through every waypoint that asks for nothing ([ScanSpot.flyThrough]) without stopping, to the first one
 * that asks for a stop, a photo or another action (or the end of the route or battery part), where it brakes and stops like a
 * leg. One review and one hold cover the whole run. Corners are rounded and flown slower the sharper they turn; heights change
 * smoothly between waypoints. Same supervisor, holds, 5-second warning, STOP, stick takeover and weak-link handback as a leg
 * ([AutoStickGuard]). Pure maths: it only proposes a command for the current tick.
 */
data class RouteSpec(
    /** Spot indices in flying order: every fly-through spot, then the spot it stops at (last). */
    val spots: List<Int>,
    /** The drone's place when reviewed, then each of [spots]. */
    val corners: List<LatLon>,
    /** Height above takeoff at each of [corners]. */
    val heights: List<Double>,
    /** Speed cap for stretch i (corners[i] to corners[i+1]): its waypoint's planned speed or the pilot's top speed, whichever is lower. */
    val speeds: List<Double>,
    val groundKnown: Boolean,
    val planRevision: Int,
    /** How hard it speeds up and brakes, and how fast it turns and climbs (Smooth, Normal, Sport). */
    val feel: FlightFeel = FlightFeel.NORMAL,
    /** Ask for more than the stretch's speed, up to [maxMs], to hold that speed over the ground in a headwind. */
    val fightWind: Boolean = false,
    /** The drone's most: its fastest mode or DJI's virtual stick limit (core/AutoSpeed.kt maxMs). */
    val maxMs: Double = StickCommand.CEILING_MS,
) {
    val stretches: Int get() = corners.size - 1
    val lengthM: Double get() = corners.zipWithNext { a, b -> Geo.distanceM(a, b) }.sum()
    val label: String get() = "${(spots.firstOrNull { it >= 0 } ?: stopSpot) + 1} to ${spots.last() + 1}"
    val stopSpot: Int get() = spots.last()
}

object RouteRun {
    /** About 3,300 ft in one run; longer routes are flown in several runs, each with its own hold. */
    const val MAX_RUN_M = 1_000.0
    /** No single stretch longer than a leg. */
    const val MAX_STRETCH_M = LegSupervisor.MAX_LEG_M
    /** A waypoint counts as passed this close (across), so the drone rounds it instead of stopping on it. */
    const val PASS_M = 3.0
    /** ...and this close to its height, so a climb waypoint (a safe start above the takeoff) is climbed to before moving on. */
    const val PASS_HEIGHT_M = 3.0
    const val CORNER_FULL_DEG = 15.0
    /** The slowest a corner is taken. */
    const val CORNER_MIN_MS = 1.5
    const val LOOK_AHEAD_M = 5.0
    /** Facing further than this from the way to go at the start of a run: turn on the spot first. Mid-run, keep moving. */
    const val TURN_FIRST_DEG = 75.0
    /** Room kept past the stop for an overshoot; past it by more than this cancels the run. */
    const val OVERSHOOT_M = 5.0
    const val CORRIDOR_M = LegSupervisor.CORRIDOR_M

    /**
     * The run from the guided [target] onward, or null when there isn't one: [target] must be a fly-through spot with at least
     * one more spot after it that isn't done. The run takes the following spots in plan order while they fly through, and ends
     * at the first one that doesn't (that one included), a done spot, [MAX_RUN_M] or a stretch over [MAX_STRETCH_M].
     */
    fun specFor(plan: ScanPlan, done: Set<Int>, target: ScanSpot, pos: LatLon, heightM: Double, planRevision: Int, topMs: Double,
                feel: FlightFeel = FlightFeel.NORMAL, fightWind: Boolean = false, maxMs: Double = StickCommand.CEILING_MS): RouteSpec? {
        if (!target.flyThrough || target.index in done) return null
        val run = ArrayList<ScanSpot>()
        var at = pos; var len = 0.0
        for (i in target.index until plan.spots.size) {
            val s = plan.spots[i]
            val d = Geo.distanceM(at, s.position)
            if (s.index in done || d > MAX_STRETCH_M || len + d > MAX_RUN_M) break
            run += s; len += d; at = s.position
            if (!s.flyThrough) break
        }
        if (run.size < 2) return null
        val top = topMs.coerceIn(AutoSpeed.MIN_MS, StickCommand.CEILING_MS)
        return RouteSpec(
            spots = run.map { it.index },
            corners = listOf(pos) + run.map { it.position },
            heights = listOf(heightM) + run.map { it.heightM },
            speeds = run.map { s -> min(top, s.speedMs?.takeIf { it > 0 } ?: top).coerceAtLeast(AutoSpeed.MIN_MS) },
            groundKnown = run.all { it.groundKnown },
            planRevision = planRevision,
            feel = feel, fightWind = fightWind, maxMs = maxOf(maxMs, top),
        )
    }

    /** A single leg flown the fluid way: from where the drone is straight to [spec]'s spot, climbing or coming down on the way. */
    fun single(spec: LegSpec): RouteSpec = RouteSpec(
        spots = listOf(spec.spotIndex), corners = listOf(spec.start, spec.target), heights = listOf(spec.startHeightM, spec.targetHeightM),
        speeds = listOf(spec.speedCapMs), groundKnown = true, planRevision = spec.planRevision, feel = spec.feel, fightWind = spec.fightWind,
        maxMs = maxOf(spec.maxMs, spec.speedCapMs),
    )

    /** Degrees the route turns at corner [k] (0 = straight on). */
    fun turnDeg(s: RouteSpec, k: Int): Double =
        if (k <= 0 || k >= s.stretches) 0.0 else RetracePath.turnDeg(s.corners[k - 1], s.corners[k], s.corners[k + 1])

    /** How fast to be going at corner [k]: the stretch's speed on a straight, slower the sharper the turn, 0 at the stop. */
    fun cornerMs(s: RouteSpec, k: Int): Double {
        if (k >= s.stretches) return 0.0
        // the next stretch is straight up or down (a climb over a corner): stop over it, then change height
        if (Geo.distanceM(s.corners[k], s.corners[k + 1]) < PASS_M) return 0.0
        val v = min(s.speeds[k - 1], s.speeds[k])
        val turn = turnDeg(s, k)
        if (turn <= CORNER_FULL_DEG) return v
        // a cosine fall-off: 90 degrees or more is taken at the slowest corner speed
        val f = if (turn >= 90.0) 0.0 else cos(Geo.rad(turn))
        return max(CORNER_MIN_MS, v * f).coerceAtMost(v)
    }

    /** Stretch i's speed, also held so the climb or descent along it stays under the feel's vertical speed. */
    fun stretchMs(s: RouteSpec, i: Int): Double {
        val len = Geo.distanceM(s.corners[i], s.corners[i + 1])
        val dh = abs(s.heights[i + 1] - s.heights[i])
        return if (dh < 0.01) s.speeds[i] else min(s.speeds[i], max(AutoSpeed.MIN_MS, s.feel.verticalMs * len / dh))
    }

    /** Seconds to fly the run at its speeds (no accelerating or slowing counted), for the review card and the time budget. */
    fun timeS(s: RouteSpec): Double = (0 until s.stretches).sumOf { i ->
        val len = Geo.distanceM(s.corners[i], s.corners[i + 1])
        max(len / stretchMs(s, i), abs(s.heights[i + 1] - s.heights[i]) / s.feel.verticalMs)
    }

    /** Problems that block the run at review (and again at the end of the warning). Empty = OK to authorise. */
    fun review(s: RouteSpec, envelope: FlightEnvelope?, t: Telemetry, requireTerrain: Boolean): List<String> {
        val p = mutableListOf<String>()
        val pos = t.position?.takeIf { it.valid }
        val h = t.heightM?.takeIf { it.isFinite() }
        if (pos == null || h == null) p += "The drone's position isn't known."
        if (t.aircraftYawDeg?.isFinite() != true) p += "The drone's heading isn't known."
        if (s.spots.size < 2) p += "A run needs at least two waypoints."
        if (requireTerrain && !s.groundKnown) p += "Ground height under part of this run is unknown (no lidar), so the heights can't be trusted."
        if (s.heights.drop(1).any { it > AutoStickGuard.MAX_HEIGHT_M }) p += "Part of the run is above 400 ft."
        if (s.corners.drop(1).any { !it.valid } || s.heights.any { !it.isFinite() }) p += "A waypoint's position or height isn't usable."
        if (pos != null) {
            if (Geo.distanceM(pos, s.corners[0]) > PASS_M) p += "The drone has moved: look at the run again."
            if (envelope == null) p += "No flight boundary: the mission area is missing."
            else {
                if (!envelope.contains(pos)) p += "The drone is outside the flight boundary."
                // every stretch, plus braking room past the stop, must stay inside the boundary
                val last = s.stretches - 1
                outer@ for (i in 0..last) {
                    val a = s.corners[i]; val b = s.corners[i + 1]
                    val brg = Geo.bearingDeg(a, b)
                    // the run slows to a stop at its last waypoint, so only a little overshoot room is kept past it
                    val len = Geo.distanceM(a, b) + if (i == last) OVERSHOOT_M else 0.0
                    val n = max(2, len.toInt() + 1)
                    for (k in 0..n) if (!envelope.contains(Geo.destination(a, brg, len * k / n))) {
                        p += "The run or its overshoot room leaves the flight boundary."; break@outer
                    }
                }
            }
        }
        return p.distinct()
    }

    /**
     * One tick of the run. [startMs] is when TRACK began. A step carries [LegStep.passedSpots] on the tick the drone passes
     * fly-through spots; the stop spot is never reported passed (it is done when its own action is).
     */
    fun step(s: RouteSpec, t: Telemetry, nowMs: Long, startMs: Long, pr: LegSupervisor.Progress): LegStep {
        val pos = t.position?.takeIf { it.valid } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's position was lost.")
        val h = t.heightM?.takeIf { it.isFinite() } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's height was lost.")
        val yaw = t.aircraftYawDeg?.takeIf { it.isFinite() } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's heading was lost.")

        // on to the next stretch once its corner is within [PASS_M] or behind the drone, and its height is near: the corner is
        // rounded, not stopped on
        while (pr.stretch < s.stretches - 1) {
            val a = s.corners[pr.stretch]; val b = s.corners[pr.stretch + 1]
            val near = Geo.distanceM(pos, b) <= PASS_M || along(a, b, pos) >= Geo.distanceM(a, b)
            if (near && abs(h - s.heights[pr.stretch + 1]) <= PASS_HEIGHT_M) pr.stretch++ else break
        }
        // corners passed so far are fly-through spots done (stretch i ends at spots[i]); each is reported once
        // (a one-tap start's climb and across corners are no waypoint: MissionQuickStart.NOT_A_SPOT)
        val passed = s.spots.subList(pr.passed, pr.stretch).filter { it >= 0 }.also { pr.passed = pr.stretch }

        val i = pr.stretch
        val a = s.corners[i]; val b = s.corners[i + 1]
        val last = i == s.stretches - 1
        val lenAB = Geo.distanceM(a, b)
        val f = if (lenAB < 1e-6) 1.0 else (along(a, b, pos) / lenAB).coerceIn(0.0, 1.0)
        val want = s.heights[i] + (s.heights[i + 1] - s.heights[i]) * f
        val dh = want - h
        val toB = Geo.distanceM(pos, b)
        val remaining = toB + (i + 1 until s.stretches).sumOf { Geo.distanceM(s.corners[it], s.corners[it + 1]) }
        val vert = s.feel.verticalMs

        // near a corner the drone cuts inside a little: the closer of this stretch and the last one counts
        val cross = min(LegSupervisor.crossTrackM(a, b, pos), if (i > 0) LegSupervisor.crossTrackM(s.corners[i - 1], a, pos) else Double.MAX_VALUE)
        if (cross > CORRIDOR_M) return LegStep(StickCommand.ZERO, remaining, dh, fault = String.format(Locale.US, "Drifted %s off the route.", Units.ft(cross)), passedSpots = passed)
        // time budget: twice the planned time plus slack; never stretch a run to make up for lag
        if (nowMs - startMs > ((timeS(s) * 2 + 30) * 1000).toLong()) return LegStep(StickCommand.ZERO, remaining, dh, fault = "The run took too long.", passedSpots = passed)

        if (last && along(a, b, pos) > lenAB + OVERSHOOT_M) return LegStep(StickCommand.ZERO, remaining, dh, fault = "Overshot the last waypoint.", passedSpots = passed)
        if (last && toB <= LegSupervisor.ARRIVE_M && abs(s.heights.last() - h) <= LegSupervisor.ARRIVE_HEIGHT_M)
            return LegStep(StickCommand.ZERO, remaining, dh, arrive = true, phase = "Stopping at waypoint ${s.stopSpot + 1}", passedSpots = passed)
        // progress counts height still to go too, so a climb in place isn't taken for being stuck
        val left = remaining + abs(dh)
        if (toB <= LegSupervisor.ARRIVE_M) {
            // over the corner (or the stop) with only height left: straight up or down, no turning
            val upOnly = (0.6 * (s.heights[i + 1] - h)).coerceIn(-vert, vert)
            if (!pr.ok(nowMs, left)) return LegStep(StickCommand.ZERO, remaining, dh, fault = "Not getting to the waypoint's height.", passedSpots = passed)
            return LegStep(StickCommand(upMs = upOnly).clamped(StickCommand.CEILING_MS), remaining, dh,
                phase = when {
                    // a one-tap start's climb or descent in place (no waypoint there)
                    s.spots[i] < 0 -> if (s.heights[i + 1] > h) "Climbing to ${Units.ft(s.heights[i + 1])} to cross" else "Coming down"
                    s.heights[i + 1] > h -> "Climbing at waypoint ${s.spots[i] + 1}"
                    else -> "Coming down at waypoint ${s.spots[i] + 1}"
                }, passedSpots = passed)
        }

        // nose first toward a point a little ahead on the route, further ahead at speed so steering stays smooth
        val vNow = t.horizontalSpeedMs.takeIf { it.isFinite() } ?: 0.0
        val aim = ahead(s, i, pos, max(LOOK_AHEAD_M, 1.5 * vNow))
        val err = Geo.norm180(Geo.bearingDeg(pos, aim) - yaw)
        val yawRate = (1.5 * err).coerceIn(-s.feel.yawDegS, s.feel.yawDegS)
        val upHold = (0.6 * dh).coerceIn(-vert, vert)
        val started = Geo.distanceM(s.corners[0], pos)
        // ...and the same after a climb or descent in place (a one-tap start's climb), before it sets off across
        val afterClimb = i > 0 && Geo.distanceM(s.corners[i - 1], a) < PASS_M && Geo.distanceM(a, pos) < PASS_M
        if (abs(err) > TURN_FIRST_DEG && (i == 0 && started < PASS_M || afterClimb)) {
            // facing well away at the start of the run: turn first, holding the height
            pr.reset(nowMs, left)
            return LegStep(StickCommand(upMs = upHold, yawDegS = yawRate).clamped(StickCommand.CEILING_MS), remaining, dh, phase = "Turning onto the route", passedSpots = passed)
        }
        // speed: this stretch's, slower for the corner ahead and to stop at the end, and up from the start
        val cornerV = if (last) 0.0 else cornerMs(s, i + 1)
        val brakeTo = if (last) max(0.0, toB - LegSupervisor.ARRIVE_M) else max(0.0, toB - PASS_M)
        val acc = s.feel.accelMs2
        var v = minOf(stretchMs(s, i), sqrt(cornerV * cornerV + 2 * acc * brakeTo), sqrt(2 * acc * started) + AutoSpeed.MIN_MS)
        // slower when the height still to go at the corner can't be made up on the way there
        val hLeft = abs(s.heights[i + 1] - h)
        if (hLeft > LegSupervisor.ARRIVE_HEIGHT_M) v = min(v, max(0.3, vert * toB / hLeft))
        // ease off while still turning, so the turn isn't flown wide; round a sharp corner (nose well behind the way to go) at
        // corner speed, moving the way to go while the nose catches up, rather than stopping to turn
        v *= cos(Geo.rad(abs(err))).coerceAtLeast(0.3)
        if (abs(err) > TURN_FIRST_DEG) v = min(v, CORNER_MIN_MS)
        v = v.coerceAtLeast(0.3)
        // fight wind: add what the drone falls short of over the ground, a little at a time, never past the drone's most
        val dt = if (pr.lastMs == 0L) 0.0 else ((nowMs - pr.lastMs) / 1000.0).coerceIn(0.0, 0.5)
        pr.lastMs = nowMs
        if (s.fightWind && abs(err) < 30.0) {
            val way = Geo.rad(Geo.bearingDeg(pos, aim))
            val overGround = t.velN * cos(way) + t.velE * sin(way)
            pr.boost = (pr.boost + 0.5 * (v - overGround) * dt).coerceIn(0.0, max(0.0, s.maxMs - v))
        } else pr.boost *= 0.9
        val ask = v + pr.boost
        // climb or come down with the route: the slope ahead times the speed, plus the height still off
        val slope = if (lenAB < 1e-6) 0.0 else (s.heights[i + 1] - s.heights[i]) / lenAB
        val up = (slope * v + upHold).coerceIn(-vert, vert)
        if (!pr.ok(nowMs, left)) return LegStep(StickCommand.ZERO, remaining, dh, fault = "Not getting along the route.", passedSpots = passed)
        val r = Geo.rad(err)
        return LegStep(StickCommand(ask * cos(r), (ask * sin(r)).coerceIn(-2.0, 2.0), up, yawRate).clamped(StickCommand.CEILING_MS), remaining, dh,
            phase = when {
                last -> "Flying to waypoint ${s.stopSpot + 1}"
                s.spots[i] < 0 -> "Crossing to waypoint ${s.stopSpot + 1} at ${Units.ft(s.heights[i + 1])}"
                else -> "Flying through waypoint ${s.spots[i] + 1}"
            }, passedSpots = passed)
    }

    /** How far along a→b the point [p] lies, metres. */
    private fun along(a: LatLon, b: LatLon, p: LatLon): Double {
        val (bx, by) = Geo.toEastNorth(a, b); val (px, py) = Geo.toEastNorth(a, p)
        val l = hypot(bx, by)
        return if (l < 1e-6) 0.0 else (px * bx + py * by) / l
    }

    /** The point [dist] metres ahead along the route from the drone's place on stretch [i] (never past the stop). */
    private fun ahead(s: RouteSpec, i: Int, pos: LatLon, dist: Double): LatLon {
        var k = i
        var at = along(s.corners[k], s.corners[k + 1], pos).coerceAtLeast(0.0)
        var left = dist
        while (true) {
            val a = s.corners[k]; val b = s.corners[k + 1]
            val len = Geo.distanceM(a, b)
            if (at + left <= len || k + 1 >= s.stretches) return Geo.destination(a, Geo.bearingDeg(a, b), min(len, at + left))
            left -= len - at; at = 0.0; k++
        }
    }
}
