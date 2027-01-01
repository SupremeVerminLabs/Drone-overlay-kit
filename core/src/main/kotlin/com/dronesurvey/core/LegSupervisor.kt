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
 * One supervised leg to one reviewed scan spot (Astra pack 05). Since Dec 31 an ordinary leg is flown the fluid way
 * ([RouteRun.single]): it turns, climbs or comes down while it moves, speeds up and brakes as the pilot's Smooth, Normal or
 * Sport feel says, and stops at the spot. A turn in place and a second phone's held-heading move keep the steps below. Pure
 * maths; it only proposes a command for the current tick, and [AutoStickGuard] decides whether anything may be sent. Never a
 * queue of timed pulses, never more than one spot per authorisation.
 */
data class LegSpec(
    val spotIndex: Int,
    val spotLabel: String,
    val target: LatLon,
    /** Height above takeoff to arrive at. */
    val targetHeightM: Double,
    val start: LatLon,
    val startHeightM: Double,
    /** Fingerprint of the plan the leg was reviewed against: any change cancels the leg. */
    val planRevision: Int,
    /**
     * A turn-and-shoot spot (MISSION_FORMAT.md): the heading to turn to in place, with no move across or up and down. Null for
     * an ordinary leg. Same review, holds, warning and stops as any leg; only the motion is a turn.
     */
    val turnToYawDeg: Double? = null,
    /** Top speed across and up or down. A second phone's short move (core/CoPilot.kt) flies slower than a leg. */
    val speedCapMs: Double = LegSupervisor.SPEED_MS,
    /** How close counts as there, across and in height. */
    val arriveM: Double = LegSupervisor.ARRIVE_M,
    /** Fly sideways or backwards without turning the nose (a second phone's short move keeps the camera's view). */
    val holdHeading: Boolean = false,
    /**
     * A fluid run through a planner mission's fly-through waypoints to [spotIndex] (core/RouteRun.kt), or null for an ordinary
     * leg. With a run, [start] is where the drone was and [target] the waypoint it stops at; the run's own review and steps apply.
     */
    val route: RouteSpec? = null,
    /** How hard it speeds up and brakes, and how fast it turns and climbs (Smooth, Normal, Sport; core/AutoSpeed.kt). */
    val feel: FlightFeel = FlightFeel.NORMAL,
    /** Ask for more than [speedCapMs], up to [maxMs], to hold it over the ground in a headwind (core/RouteRun.kt). */
    val fightWind: Boolean = false,
    /** The drone's most: its fastest mode or DJI's virtual stick limit. */
    val maxMs: Double = StickCommand.CEILING_MS,
    /**
     * A one-tap start's approach to the mission's start spot (core/MissionQuickStart.kt): its review takes in its own path
     * from outside the mission's boundary, and the takeoff check doesn't refuse it, since reaching the start spot is what that
     * check asks for. Every other check and stop is the same as any leg.
     */
    val approach: Boolean = false,
) {
    val turnInPlace: Boolean get() = turnToYawDeg != null
    val distanceM: Double get() = Geo.distanceM(start, target)
    val bearingDeg: Double get() = Geo.bearingDeg(start, target)
}

/** The flight boundary a leg must stay inside: the scan area, widened enough to take in every planned spot. */
data class FlightEnvelope(val area: List<LatLon>, val bufferM: Double) {
    fun contains(p: LatLon): Boolean = area.size >= 3 && (inside(area, p) || distanceToEdge(area, p) <= bufferM)

    companion object {
        /** Area plus the farthest any spot lies outside it, plus [marginM]. */
        fun of(area: List<LatLon>, spots: List<LatLon>, marginM: Double = 5.0): FlightEnvelope {
            val out = spots.filter { !inside(area, it) }.maxOfOrNull { distanceToEdge(area, it) } ?: 0.0
            return FlightEnvelope(area, out + marginM)
        }

        fun inside(poly: List<LatLon>, p: LatLon): Boolean {
            if (poly.size < 3) return false
            val o = poly[0]
            val pts = poly.map { Geo.toEastNorth(o, it) }
            val (x, y) = Geo.toEastNorth(o, p)
            var c = false
            var j = pts.size - 1
            for (i in pts.indices) {
                val (xi, yi) = pts[i]; val (xj, yj) = pts[j]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) c = !c
                j = i
            }
            return c
        }

        fun distanceToEdge(poly: List<LatLon>, p: LatLon): Double {
            if (poly.size < 2) return Double.MAX_VALUE
            val (px, py) = Geo.toEastNorth(p, p)
            var best = Double.MAX_VALUE
            for (i in poly.indices) {
                val (ax, ay) = Geo.toEastNorth(p, poly[i]); val (bx, by) = Geo.toEastNorth(p, poly[(i + 1) % poly.size])
                val dx = bx - ax; val dy = by - ay
                val l2 = dx * dx + dy * dy
                val t = if (l2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0.0, 1.0)
                best = min(best, hypot(ax + t * dx - px, ay + t * dy - py))
            }
            return best
        }
    }
}

/** What a leg wants this tick. [command] is a proposal; the guard still filters and may send nothing. */
data class LegStep(
    val command: StickCommand,
    val remainingM: Double,
    val heightErrorM: Double,
    /** Inside the arrival envelope: start braking. */
    val arrive: Boolean = false,
    /** A reason to cancel the leg now (drift, no progress, timeout, bad input). */
    val fault: String? = null,
    val phase: String = "",
    /** A fly-through line passed this spot on this tick: take its photo now (LineSupervisor). */
    val shootSpot: Int? = null,
    /** Waypoints a fluid route run flew through on this tick: they are done (RouteRun). */
    val passedSpots: List<Int> = emptyList(),
)

object LegSupervisor {
    /** Default automated speed and caps (research spec: 2 m/s default, 1 m/s climb, 20°/s turn). */
    const val SPEED_MS = 2.0
    const val CLIMB_MS = 1.0
    const val TURN_DEG_S = 20.0
    /** Planned deceleration for braking well before the spot. */
    const val DECEL_MS2 = 0.5
    const val ARRIVE_M = 1.5
    const val ARRIVE_HEIGHT_M = 1.5
    /** Turn to face the spot first; fly only when the nose is within this of the path (spec S17: nose-first). */
    const val FACE_DEG = 10.0
    /** Off the straight start→spot line by more than this: cancel. */
    const val CORRIDOR_M = 5.0
    /** About 3,300 ft, the same as a fluid run: one hold covers it (Dec 31, Vermin: no pauses it isn't told to make). */
    const val MAX_LEG_M = 1_000.0
    const val MIN_LEG_M = 2.0
    /** Settled: slower than this for [SETTLE_MS]. */
    const val SETTLE_SPEED_MS = 0.3
    const val SETTLE_MS = 1_500L
    const val SETTLE_TIMEOUT_MS = 8_000L
    /** No closer by this much in [PROGRESS_WINDOW_MS] while flying forward: not converging. */
    const val PROGRESS_M = 0.5
    const val PROGRESS_WINDOW_MS = 6_000L
    /** A turn in place is done once the nose is within this of the spot's heading. */
    const val TURN_DONE_DEG = 3.0
    /** Turning: no nearer the heading by this much in [PROGRESS_WINDOW_MS]: not turning. */
    const val TURN_PROGRESS_DEG = 2.0

    /**
     * The leg to [spot] from where the drone is. A turn-and-shoot spot ([MissionExtras.isTurnSpot] after [prev]) with the drone
     * already within [MIN_LEG_M] across and [ARRIVE_HEIGHT_M] up or down of it is a turn in place to the spot's heading;
     * anything else is an ordinary leg (which flies to the spot first).
     */
    fun specFor(spot: ScanSpot, prev: ScanSpot?, pos: LatLon, heightM: Double, planRevision: Int, topMs: Double = SPEED_MS,
                feel: FlightFeel = FlightFeel.NORMAL, fightWind: Boolean = false, maxMs: Double = StickCommand.CEILING_MS): LegSpec {
        val turn = MissionExtras.isTurnSpot(prev, spot) && Geo.distanceM(pos, spot.position) < MIN_LEG_M && abs(heightM - spot.heightM) < ARRIVE_HEIGHT_M
        return LegSpec(spot.index, "${spot.index + 1}", spot.position, spot.heightM, pos, heightM, planRevision, if (turn) Geo.norm360(spot.yawDeg) else null,
            speedCapMs = min(topMs, spot.speedMs?.takeIf { it > 0 } ?: topMs).coerceIn(AutoSpeed.MIN_MS, StickCommand.CEILING_MS),
            feel = feel, fightWind = fightWind, maxMs = maxMs)
    }

    /** The leg for a fluid [route] run: from where the drone was to the waypoint the run stops at. */
    fun specFor(route: RouteSpec, topMs: Double): LegSpec = LegSpec(route.stopSpot, "${route.stopSpot + 1}", route.corners.last(), route.heights.last(),
        route.corners.first(), route.heights.first(), route.planRevision, speedCapMs = topMs.coerceIn(AutoSpeed.MIN_MS, StickCommand.CEILING_MS), route = route,
        feel = route.feel, fightWind = route.fightWind, maxMs = route.maxMs)

    /** Problems that block the leg at review (and again at the end of the warning). Empty = OK to authorise. */
    fun review(spec: LegSpec, spot: ScanSpot?, envelope: FlightEnvelope?, t: Telemetry, requireTerrain: Boolean): List<String> {
        spec.route?.let { return RouteRun.review(it, envelope, t, requireTerrain) }
        val p = mutableListOf<String>()
        val pos = t.position?.takeIf { it.valid }
        val h = t.heightM
        if (spot == null) p += "No scan spot selected."
        if (pos == null || h == null || !h.isFinite()) p += "The drone's position isn't known."
        if (!spec.target.valid || !spec.targetHeightM.isFinite()) p += "The spot's position or height isn't usable."
        if (spot != null && requireTerrain && !spot.groundKnown) p += "Ground height under this spot is unknown (no lidar), so the height can't be trusted."
        if (spec.targetHeightM > AutoStickGuard.MAX_HEIGHT_M) p += "The spot is above 400 ft."
        if (pos != null && spec.turnInPlace) {
            // a turn in place: the drone must be over the spot already, and must start inside the boundary; nothing moves across
            val d = Geo.distanceM(pos, spec.target)
            if (d >= MIN_LEG_M || abs((h ?: 0.0) - spec.targetHeightM) >= ARRIVE_HEIGHT_M) p += "A turn-in-place shot needs the drone over its spot (within ${Units.ft(MIN_LEG_M)} across)."
            val yaw = t.aircraftYawDeg
            if (yaw == null || !yaw.isFinite()) p += "The drone's heading isn't known."
            else if (abs(Geo.norm180(spec.turnToYawDeg!! - yaw)) <= TURN_DONE_DEG) p += "Already facing this shot's heading."
            if (envelope == null) p += "No flight boundary: the scan area is missing."
            else if (!envelope.contains(pos)) p += "The drone is outside the flight boundary."
        } else if (pos != null) {
            val d = Geo.distanceM(pos, spec.target)
            if (d > MAX_LEG_M) p += String.format(Locale.US, "The spot is %s away; legs are %s at most in this build.", Units.ft(d), Units.ft(MAX_LEG_M))
            if (d < MIN_LEG_M && abs((h ?: 0.0) - spec.targetHeightM) < ARRIVE_HEIGHT_M) p += "Already at the spot."
            if (envelope == null) p += "No flight boundary: the scan area is missing."
            else {
                // the whole straight path, plus a braking margin past the spot, must stay inside the boundary (C02)
                val brake = spec.speedCapMs * spec.speedCapMs / (2 * spec.feel.accelMs2) + ARRIVE_M
                val n = max(2, (d + brake).toInt() + 1)
                val brg = Geo.bearingDeg(pos, spec.target)
                for (i in 0..n) {
                    val q = Geo.destination(pos, brg, (d + brake) * i / n)
                    if (!envelope.contains(q)) { p += "The path or its braking room leaves the flight boundary."; break }
                }
                if (!envelope.contains(pos)) p += "The drone is outside the flight boundary."
            }
        }
        return p.distinct()
    }

    /** The command for one tick of the leg. [startMs] is when TRACK began; [best] tracks progress for the convergence check. */
    fun step(spec: LegSpec, t: Telemetry, nowMs: Long, startMs: Long, progress: Progress): LegStep {
        spec.route?.let { return RouteRun.step(it, t, nowMs, startMs, progress) }
        // an ordinary leg flies the fluid way too: climbing or coming down and turning while it moves, speeding up and braking
        // as the feel says (Dec 31, Vermin: "it shouldnt pause anywhere its not told to"). A second phone's held-heading move
        // and a turn in place keep their own steps below.
        if (!spec.holdHeading && spec.turnToYawDeg == null) return RouteRun.step(RouteRun.single(spec), t, nowMs, startMs, progress)
        val pos = t.position?.takeIf { it.valid } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's position was lost.")
        val h = t.heightM?.takeIf { it.isFinite() } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's height was lost.")
        val yaw = t.aircraftYawDeg?.takeIf { it.isFinite() } ?: return LegStep(StickCommand.ZERO, Double.NaN, Double.NaN, fault = "The drone's heading was lost.")
        val d = Geo.distanceM(pos, spec.target)
        val dh = spec.targetHeightM - h
        if (spec.turnToYawDeg != null) return turnStep(spec, spec.turnToYawDeg, pos, yaw, d, dh, nowMs, startMs, progress)
        // corridor: distance off the straight start→spot line (C04)
        val cross = crossTrackM(spec.start, spec.target, pos)
        if (cross > CORRIDOR_M) return LegStep(StickCommand.ZERO, d, dh, fault = String.format(Locale.US, "Drifted %s off the path.", Units.ft(cross)))
        // time budget: never stretch a leg to make up for lag
        val budgetMs = ((spec.distanceM / 1.0 + abs(spec.targetHeightM - spec.startHeightM) / 0.5 + 25.0) * 1000).toLong()
        if (nowMs - startMs > budgetMs) return LegStep(StickCommand.ZERO, d, dh, fault = "The leg took too long.")
        val arriveM = spec.arriveM
        if (d <= arriveM && abs(dh) <= arriveM) return LegStep(StickCommand.ZERO, d, dh, arrive = true, phase = "Arriving")

        val brg = Geo.bearingDeg(pos, spec.target)
        val err = Geo.norm180(brg - yaw) // short way round, also across north (C03)
        val climb = min(CLIMB_MS, spec.speedCapMs)
        val up = (0.5 * dh).coerceIn(-climb, climb).let { if (abs(dh) <= arriveM / 2) 0.0 else it }
        val yawRate = if (spec.holdHeading) 0.0 else (1.0 * err).coerceIn(-TURN_DEG_S, TURN_DEG_S)
        // Height changes are flown on their own: climb straight up before moving across (a launch from a clearing among
        // trees must clear them first), and come straight down only once over the spot (stay high as long as possible).
        if (dh > arriveM && d > arriveM) {
            progress.reset(nowMs, d)
            if (!progress.heightOk(nowMs, abs(dh))) return LegStep(StickCommand.ZERO, d, dh, fault = "Not climbing.")
            return LegStep(StickCommand(upMs = up, yawDegS = yawRate).clamped(), d, dh, phase = "Climbing straight up before moving")
        }
        if (d <= arriveM) {
            // Over the spot: only the height is left. Straight up or down, no turning (the bearing means nothing here).
            progress.reset(nowMs, d)
            if (!progress.heightOk(nowMs, abs(dh))) return LegStep(StickCommand.ZERO, d, dh, fault = "Not getting to the spot's height.")
            return LegStep(StickCommand(upMs = up).clamped(), d, dh, phase = if (dh > 0) "Climbing at the spot" else "Coming down at the spot")
        }
        progress.heightReset()
        // Going down later: hold the height while moving across.
        val level = if (dh < -arriveM) 0.0 else up
        if (!spec.holdHeading && abs(err) > FACE_DEG) {
            progress.reset(nowMs, d)
            return LegStep(StickCommand(upMs = level, yawDegS = yawRate).clamped(), d, dh, phase = "Turning to face the spot")
        }
        // brake early: the speed that can still stop by the arrival radius
        val stopping = sqrt(2 * DECEL_MS2 * max(0.0, d - arriveM))
        val fwdSpeed = min(spec.speedCapMs, min(stopping, 0.6 * d)).coerceAtLeast(0.2)
        val r = Geo.rad(err)
        val forward = fwdSpeed * cos(r)
        // a leg faces the spot, so sideways is only a small correction; a held-heading move flies sideways on purpose
        val right = (fwdSpeed * sin(r)).let { if (spec.holdHeading) it else it.coerceIn(-0.5, 0.5) }
        if (!progress.ok(nowMs, d)) return LegStep(StickCommand.ZERO, d, dh, fault = "Not getting closer to the spot.")
        return LegStep(StickCommand(forward, right, level, yawRate).clamped(spec.speedCapMs), d, dh, phase = if (spec.holdHeading) "Moving" else "Flying to the spot")
    }

    /** A turn in place: only the heading moves; drifting off the spot, no turning progress or the time budget cancel it. */
    private fun turnStep(spec: LegSpec, want: Double, pos: LatLon, yaw: Double, d: Double, dh: Double, nowMs: Long, startMs: Long, progress: Progress): LegStep {
        val moved = Geo.distanceM(spec.start, pos)
        if (moved > CORRIDOR_M) return LegStep(StickCommand.ZERO, d, dh, fault = String.format(Locale.US, "Drifted %s off the spot while turning.", Units.ft(moved)))
        val budgetMs = ((180.0 / TURN_DEG_S + 25.0) * 1000).toLong()
        if (nowMs - startMs > budgetMs) return LegStep(StickCommand.ZERO, d, dh, fault = "The turn took too long.")
        val err = Geo.norm180(want - yaw)
        if (abs(err) <= TURN_DONE_DEG) return LegStep(StickCommand.ZERO, d, dh, arrive = true, phase = "Facing the shot")
        if (!progress.turnOk(nowMs, abs(err))) return LegStep(StickCommand.ZERO, d, dh, fault = "Not turning.")
        val rate = (1.0 * err).let { if (abs(it) < 2.0) 2.0 * kotlin.math.sign(it) else it }.coerceIn(-TURN_DEG_S, TURN_DEG_S)
        return LegStep(StickCommand(yawDegS = rate).clamped(), d, dh, phase = "Turning in place")
    }

    /** Distance of [p] from the straight line through [a] and [b] (as a segment), metres. */
    fun crossTrackM(a: LatLon, b: LatLon, p: LatLon): Double {
        val (bx, by) = Geo.toEastNorth(a, b); val (px, py) = Geo.toEastNorth(a, p)
        val l2 = bx * bx + by * by
        if (l2 < 1e-6) return hypot(px, py)
        val t = ((px * bx + py * by) / l2).coerceIn(0.0, 1.0)
        return hypot(px - t * bx, py - t * by)
    }

    /** Watches that the drone keeps getting closer while flying forward, and nearer the spot's height while climbing or coming down. */
    class Progress {
        private var since = 0L
        private var bestM = Double.MAX_VALUE
        private var hSince = 0L
        private var bestH = Double.MAX_VALUE
        /** A fly-through line's next spot to photograph (index into its spots); back to 0 at the start of a run. */
        var nextMark = 0
        /** A fluid route run (core/RouteRun.kt): the stretch it's on and how many fly-through spots it has reported passed. */
        var stretch = 0
        var passed = 0
        /** Fight wind: the speed added to make up for a headwind, and the last tick's time. */
        var boost = 0.0
        var lastMs = 0L
        /** Starts the closing-in watch again (and, at the start of a run, the turn watch and the photo and route counts with it). */
        fun reset(nowMs: Long, d: Double) {
            since = nowMs; bestM = d
            if (d == Double.MAX_VALUE) { bestTurn = Double.MAX_VALUE; nextMark = 0; stretch = 0; passed = 0; boost = 0.0; lastMs = 0L }
        }
        fun heightReset() { bestH = Double.MAX_VALUE }
        private var tSince = 0L
        private var bestTurn = Double.MAX_VALUE
        /** [errDeg] = heading still to turn. Fails after [PROGRESS_WINDOW_MS] without getting [TURN_PROGRESS_DEG] nearer. */
        fun turnOk(nowMs: Long, errDeg: Double): Boolean {
            if (bestTurn == Double.MAX_VALUE || errDeg < bestTurn - TURN_PROGRESS_DEG) { tSince = nowMs; bestTurn = errDeg; return true }
            return nowMs - tSince < PROGRESS_WINDOW_MS
        }
        /** [dh] = height still to go, metres. Fails after [PROGRESS_WINDOW_MS] without getting [PROGRESS_M] nearer. */
        fun heightOk(nowMs: Long, dh: Double): Boolean {
            if (bestH == Double.MAX_VALUE || dh < bestH - PROGRESS_M) { hSince = nowMs; bestH = dh; return true }
            return nowMs - hSince < PROGRESS_WINDOW_MS
        }
        fun ok(nowMs: Long, d: Double): Boolean {
            if (bestM == Double.MAX_VALUE) { reset(nowMs, d); return true }
            if (d < bestM - PROGRESS_M) { reset(nowMs, d); return true }
            return nowMs - since < PROGRESS_WINDOW_MS
        }
    }
}
