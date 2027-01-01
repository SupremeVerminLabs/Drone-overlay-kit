package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fly-through photo line (default off: the pilot's Fly-through lines setting, guided scans only, not planner missions): from
 * the spot the drone is over, straight along one grid or corridor line at a steady speed, asking for a photo as it passes each
 * spot, then braking to stop at the line's last spot. Same supervisor, holds, 5-second warning, stops and lockouts as a leg
 * ([AutoStickGuard]); only the motion differs. Pure maths, it only proposes a command and a photo for the current tick.
 *
 * Where it runs: wherever the guard runs automated sticks, which since Dec 31 (8798975b) is the demo drone, DJI's simulator
 * and a real drone in the air. [AutoStickGuard]'s motion check for a line looks only at the route's own refusal, the plan
 * revision and [review]; nothing there asks for the demo drone or the simulator. On any real aircraft (simulator included)
 * [review] needs known lidar ground under every spot. Speed: up to [MAX_SPEED_MS] (DJI's 15 m/s virtual stick limit), lowered
 * by the pilot's top speed, the photo spacing and the climb rate; lines don't use the Smooth / Normal / Sport feel that legs
 * do. Untested in DJI's simulator and in real flight (docs/FLIGHT_TESTS.md).
 */
data class LineSpec(
    /** Spot indices to photograph, in flying order. */
    val spots: List<Int>,
    /** Where each of [spots] is, and its height above takeoff. */
    val marks: List<LatLon>,
    val heights: List<Double>,
    /** Where the line starts: the spot the drone is over (the first of [spots], or the done one just before it). */
    val start: LatLon,
    val startHeightM: Double,
    /** The steady speed along the line, worked out from the photo spacing, height changes and [LineSupervisor.MAX_SPEED_MS]. */
    val speedMs: Double,
    /** False when any spot on the line has no lidar ground height. */
    val groundKnown: Boolean,
    val planRevision: Int,
) {
    val end: LatLon get() = marks.last()
    val lengthM: Double get() = Geo.distanceM(start, end)
    val bearingDeg: Double get() = Geo.bearingDeg(start, end)
    val label: String get() = "${spots.first() + 1} to ${spots.last() + 1}"

    /** How far along the line [p] lies, metres from [start] (negative behind it). */
    fun along(p: LatLon): Double {
        val (ex, ey) = Geo.toEastNorth(start, end); val (px, py) = Geo.toEastNorth(start, p)
        val l = sqrt(ex * ex + ey * ey)
        return if (l < 1e-6) 0.0 else (px * ex + py * ey) / l
    }

    val alongM: List<Double> by lazy { marks.map { along(it) } }

    /** The planned height [a] metres along: straight between neighbouring spots, so the drone follows the ground smoothly. */
    fun heightAt(a: Double): Double {
        var a0 = 0.0; var h0 = startHeightM
        for (k in alongM.indices) {
            if (a <= alongM[k]) return if (alongM[k] - a0 < 1e-6) heights[k] else h0 + (heights[k] - h0) * ((a - a0) / (alongM[k] - a0)).coerceIn(0.0, 1.0)
            a0 = alongM[k]; h0 = heights[k]
        }
        return heights.last()
    }
}

object LineSupervisor {
    /** The most a line may ask for; the pilot's top speed (core/AutoSpeed.kt) and the photo spacing usually set it lower. */
    const val MAX_SPEED_MS = StickCommand.CEILING_MS
    /** About 1,300 ft: longer lines are flown in pieces. A leg may be up to [LegSupervisor.MAX_LEG_M] (1,000 m). */
    const val MAX_LINE_M = 400.0
    /** A line needs at least this many photo spots; shorter runs are ordinary legs. */
    const val MIN_SPOTS = 3
    /** Time to allow between photos: the camera's shortest timed shot in JPEG (CameraSettings.kt). Unchecked for single shots. */
    const val SHOT_INTERVAL_S = 2.0
    /** Planned speeding up and slowing down. */
    const val ACCEL_MS2 = 1.0
    /** The drone must be this close (across) to the line's start to begin. */
    const val START_M = 3.0
    /** Spots further than this from the straight start-to-end line end the line there. */
    const val STRAIGHT_M = 2.0
    /** Spots whose planned heading is off the line's direction by more than this end the line (nose-first, like legs). */
    const val HEADING_DEG = 15.0
    /** Past the end by more than this: cancel. The boundary check keeps this much room past the end. */
    const val OVERSHOOT_M = 5.0
    /** Aim this far ahead along the line, so small drift is steered out smoothly. */
    const val LOOK_AHEAD_M = 8.0
    /** Slowest useful line: below this, photos are too close together and ordinary legs are as quick. */
    const val MIN_SPEED_MS = 0.5

    /**
     * The line from the guided [target] onward, or null when there isn't one here: a run of at least [MIN_SPOTS] spots not yet
     * done, in plan order, on the same pass and line, straight, with headings along the line, up to [MAX_LINE_M] long. It starts
     * at [target] or at the done spot just before it, whichever the drone is over; null when it is over neither.
     */
    fun specFor(plan: ScanPlan, done: Set<Int>, target: ScanSpot, pos: LatLon, heightM: Double, planRevision: Int, topMs: Double = MAX_SPEED_MS): LineSpec? {
        val spots = plan.spots
        fun sameLine(a: ScanSpot, b: ScanSpot) = a.pass == b.pass && a.line == b.line
        fun over(s: ScanSpot) = Geo.distanceM(pos, s.position) < START_M && abs(heightM - s.heightM) < LegSupervisor.ARRIVE_HEIGHT_M
        val prev = spots.getOrNull(target.index - 1)?.takeIf { it.index in done && sameLine(it, target) }
        val start = when { over(target) -> target; prev != null && over(prev) -> prev; else -> return null }
        val run = ArrayList<ScanSpot>()
        for (i in target.index until spots.size) {
            val s = spots[i]
            if (s.index in done || !sameLine(s, target) || Geo.distanceM(start.position, s.position) > MAX_LINE_M) break
            val trial = run + s
            val end = trial.last().position
            if (trial.size >= 2 || start !== target) {
                val brg = Geo.bearingDeg(start.position, end)
                val straight = trial.all { LegSupervisor.crossTrackM(start.position, end, it.position) <= STRAIGHT_M }
                val headed = trial.all { abs(Geo.norm180(it.yawDeg - brg)) <= HEADING_DEG }
                if (!straight || !headed) break
            }
            run += s
        }
        if (run.size < MIN_SPOTS) return null
        val pts = listOf(start) + run.filter { it !== start }
        // as fast as the pilot's top speed allows, with time for each photo and for each height change at the vertical cap
        var speed = min(topMs, MAX_SPEED_MS)
        for ((a, b) in pts.zipWithNext()) {
            val gap = Geo.distanceM(a.position, b.position)
            speed = min(speed, gap / SHOT_INTERVAL_S)
            val dh = abs(b.heightM - a.heightM)
            if (dh > 0.01) speed = min(speed, LegSupervisor.CLIMB_MS * 0.8 * gap / dh)
        }
        return LineSpec(run.map { it.index }, run.map { it.position }, run.map { it.heightM }, start.position, start.heightM, speed,
            run.all { it.groundKnown } && start.groundKnown, planRevision)
    }

    /** Problems that block the line at review (and again at the end of the warning). Empty = OK to authorise. */
    fun review(spec: LineSpec, envelope: FlightEnvelope?, t: Telemetry, requireTerrain: Boolean): List<String> {
        val p = mutableListOf<String>()
        val pos = t.position?.takeIf { it.valid }
        val h = t.heightM?.takeIf { it.isFinite() }
        if (pos == null || h == null) p += "The drone's position isn't known."
        if (t.aircraftYawDeg?.isFinite() != true) p += "The drone's heading isn't known."
        if (spec.spots.size < MIN_SPOTS) p += "A line needs at least $MIN_SPOTS photo spots."
        if (t.cameraMode != CameraMode.PHOTO || t.recording) p += "Switch the camera to photo mode: the line takes a photo at each spot."
        else if (t.shootingTimed) p += "Stop the timed shot first: the line takes its own photos."
        if (requireTerrain && !spec.groundKnown) p += "Ground height under part of this line is unknown (no lidar), so the heights can't be trusted."
        if (spec.heights.any { it > AutoStickGuard.MAX_HEIGHT_M }) p += "Part of the line is above 400 ft."
        if (spec.lengthM > MAX_LINE_M) p += "The line is ${Units.ft(spec.lengthM)}; lines are ${Units.ft(MAX_LINE_M)} at most."
        if (spec.speedMs < MIN_SPEED_MS) p += "The photos are too close together for a fly-through line. Fly it spot by spot."
        if (pos != null && h != null) {
            if (Geo.distanceM(pos, spec.start) >= START_M || abs(h - spec.startHeightM) >= LegSupervisor.ARRIVE_HEIGHT_M)
                p += "Fly to the line's first spot first (within ${Units.ft(START_M)})."
            if (envelope == null) p += "No flight boundary: the scan area is missing."
            else {
                // the whole line plus the overshoot room past its end must stay inside the boundary
                val run = spec.lengthM + OVERSHOOT_M
                val n = max(2, run.toInt() + 1)
                for (i in 0..n) if (!envelope.contains(Geo.destination(spec.start, spec.bearingDeg, run * i / n))) {
                    p += "The line or its overshoot room leaves the flight boundary."; break
                }
                if (!envelope.contains(pos)) p += "The drone is outside the flight boundary."
            }
        }
        return p.distinct()
    }

    /**
     * The command for one tick of the line. [startMs] is when TRACK began. [progress] tracks closing in, and which photo is due
     * next ([LegSupervisor.Progress.nextMark]); a step carries [LegStep.shootSpot] on the tick the drone passes that spot.
     */
    fun step(spec: LineSpec, t: Telemetry, nowMs: Long, startMs: Long, progress: LegSupervisor.Progress): LegStep {
        val pos = t.position?.takeIf { it.valid } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's position was lost.")
        val h = t.heightM?.takeIf { it.isFinite() } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's height was lost.")
        val yaw = t.aircraftYawDeg?.takeIf { it.isFinite() } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's heading was lost.")
        val len = spec.lengthM
        val a = spec.along(pos)
        val remaining = len - a
        val dh = spec.heightAt(a) - h
        val cross = LegSupervisor.crossTrackM(spec.start, spec.end, pos)
        if (cross > LegSupervisor.CORRIDOR_M) return LegStep(StickCommand.ZERO, remaining, dh, fault = String.format(Locale.US, "Drifted %s off the line.", Units.ft(cross)))
        if (a > len + OVERSHOOT_M) return LegStep(StickCommand.ZERO, remaining, dh, fault = "Overshot the end of the line.")
        // time budget at half the line speed: never stretch a line to make up for lag
        val budgetMs = ((len / (0.5 * spec.speedMs) + 25.0) * 1000).toLong()
        if (nowMs - startMs > budgetMs) return LegStep(StickCommand.ZERO, remaining, dh, fault = "The line took too long.")

        // a photo as the drone passes each spot; the last one is taken on arrival
        val last = spec.spots.lastIndex
        var shoot: Int? = null
        if (progress.nextMark < last && a >= spec.alongM[progress.nextMark]) {
            shoot = spec.spots[progress.nextMark]
            progress.nextMark++
            while (progress.nextMark < last && a >= spec.alongM[progress.nextMark]) progress.nextMark++ // passed two in one tick: one is missed
        }
        if (remaining <= LegSupervisor.ARRIVE_M && abs(spec.heights.last() - h) <= LegSupervisor.ARRIVE_HEIGHT_M) {
            val endShot = if (progress.nextMark == last) { progress.nextMark++; spec.spots[last] } else null
            return LegStep(StickCommand.ZERO, remaining, dh, arrive = true, phase = "Stopping at the end of the line", shootSpot = shoot ?: endShot)
        }

        val err = Geo.norm180(spec.bearingDeg - yaw)
        val yawRate = (1.0 * err).coerceIn(-LegSupervisor.TURN_DEG_S, LegSupervisor.TURN_DEG_S)
        val upHold = (0.5 * dh).coerceIn(-LegSupervisor.CLIMB_MS, LegSupervisor.CLIMB_MS)
        if (abs(err) > LegSupervisor.FACE_DEG) {
            progress.reset(nowMs, remaining)
            return LegStep(StickCommand(upMs = upHold, yawDegS = yawRate).clamped(), remaining, dh, phase = "Turning to face the line", shootSpot = shoot)
        }
        // speed up from the start and slow down to stop at the end, steady in between
        val v = minOf(spec.speedMs, sqrt(2 * ACCEL_MS2 * max(0.0, a)) + MIN_SPEED_MS, sqrt(2 * ACCEL_MS2 * max(0.0, remaining - LegSupervisor.ARRIVE_M)))
            .coerceAtLeast(0.2)
        // steer for a point a little ahead on the line, so drift is taken out without leaving the corridor
        // aim further ahead at speed, so steering stays smooth
        val aim = Geo.destination(spec.start, spec.bearingDeg, (max(0.0, a) + max(LOOK_AHEAD_M, 2 * spec.speedMs)).coerceAtMost(len))
        val r = Geo.rad(Geo.norm180(Geo.bearingDeg(pos, aim) - yaw))
        // climb with the ground: the slope ahead times the speed, plus a correction for the height still off
        val slope = (spec.heightAt(a + 1.0) - spec.heightAt(a)) / 1.0
        val up = (slope * v + upHold).coerceIn(-LegSupervisor.CLIMB_MS, LegSupervisor.CLIMB_MS)
        if (!progress.ok(nowMs, remaining)) return LegStep(StickCommand.ZERO, remaining, dh, fault = "Not getting along the line.", shootSpot = shoot)
        return LegStep(StickCommand(v * cos(r), (v * sin(r)).coerceIn(-1.0, 1.0), up, yawRate).clamped(MAX_SPEED_MS), remaining, dh,
            phase = "Flying the line", shootSpot = shoot)
    }
}
