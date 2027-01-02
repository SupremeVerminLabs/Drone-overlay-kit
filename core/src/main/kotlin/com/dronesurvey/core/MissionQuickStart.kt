package com.dronesurvey.core

import kotlin.math.ceil
import kotlin.math.max

/**
 * One-tap mission start (Jan 1, Vermin: "hitting start from a safe altitude should just make it start heading to the start of
 * the mission from wherever it is ... as simple to start as a quickshot in the dji fly app").
 *
 * With a mission open and its start within [REACH_M] of the drone, one confirm card and one hold take off if needed, climb
 * straight up to a transit height, fly across at that height to above the start, come down onto it and fly the whole
 * mission: each stop's photo is taken by the app and the next leg follows without another hold. Every lock of the automated
 * sticks stays: STOP, any stick touch, pause, return home, weak link, battery at 35 %, the 400 ft ceiling.
 *
 * Pure maths: what the card shows and the approach run's shape. [AutoStickGuard] still decides what may be sent.
 */
data class QuickStartPlan(
    /** Straight-line distance from the drone to the mission's start spot, metres. */
    val distanceM: Double,
    /** Height above takeoff the approach crosses at. */
    val transitHeightM: Double,
    /** The start spot's height above takeoff. */
    val startHeightM: Double,
    val approachTimeS: Double,
    val missionTimeS: Double,
    /** Approach, the mission from its start spot, and a take-off when the drone is on the ground. */
    val totalTimeS: Double,
    /** Battery the whole run needs, from the drone's usable minutes per battery; null for a drone the app doesn't know. */
    val batteryNeedPct: Int?,
    /** Each one stops the start (the card's Start stays off). */
    val blockers: List<String>,
    /** Shown on the card; pressing Start accepts them. */
    val cautions: List<String>,
    /** The spot the run starts at (0-based) and how many spots the route has. */
    val from: Int = 0,
    val spotCount: Int = 0,
)

object MissionQuickStart {
    /** The farthest the mission's start may be: one fluid run or leg, about 3,300 ft. */
    const val REACH_M = LegSupervisor.MAX_LEG_M
    /** Seconds for DJI's own take-off to reach its hover. */
    const val TAKEOFF_S = 10.0
    /** Marks the approach's climb and across corners in a [RouteSpec]: they are no mission waypoint. */
    const val NOT_A_SPOT = -1

    /**
     * Why the pilot has the drone, or may have it, whenever a one-tap mission isn't flying a leg (taking off, getting ready, a
     * photo stop): any stick, pause, return home or mode switch. A quiet link and sticks never seen count too, because then a
     * touch can't be seen. Null: nobody touched it. Old stick reports are fine: some remotes only report a change.
     */
    fun takenOver(i: StickInput): String? = i.edges.reason() ?: i.pilot.sticks.let { s ->
        when {
            !i.t.connected || (i.stateAgeMs ?: Long.MAX_VALUE) > AutoStickGuard.STALE_MS -> "The link to the remote and drone went quiet, so the app can't tell if you took over."
            s == null || i.pilotAgeMs == null || !i.sticksSeen -> AutoStickGuard.MOVE_A_STICK
            s.maxAbs > AutoStickGuard.PILOT_DEADBAND -> "You moved the sticks."
            else -> null
        }
    }

    /**
     * The height the approach crosses at: the highest of where the drone is, the plan's safe start climb and every waypoint of
     * the route (the plan's own clearance over what it knows), never above 400 ft.
     */
    fun transitHeightM(spotHeightsM: List<Double>, safeStartM: Double?, currentHeightM: Double): Double =
        (listOf(currentHeightM, safeStartM ?: 0.0) + spotHeightsM).filter { it.isFinite() }.max().coerceAtMost(AutoStickGuard.MAX_HEIGHT_M)

    /**
     * The approach from [pos] at [heightM]: straight up to [transitM], across at that height to above [start], then down onto
     * it, where it stops like any leg. [RouteRun] flies it; its climb and across corners are [NOT_A_SPOT].
     */
    fun approach(start: ScanSpot, pos: LatLon, heightM: Double, transitM: Double, planRevision: Int, topMs: Double,
                 feel: FlightFeel = FlightFeel.NORMAL, fightWind: Boolean = false, maxMs: Double = StickCommand.CEILING_MS): RouteSpec {
        // the way there isn't part of the plan, so it flies at the pilot's top speed, not the start spot's planned speed
        val top = topMs.coerceIn(AutoSpeed.MIN_MS, StickCommand.CEILING_MS)
        val corners = ArrayList<LatLon>(); val heights = ArrayList<Double>(); val spots = ArrayList<Int>()
        corners += pos; heights += heightM
        // each corner is only added when it changes something, so a drone already high enough goes straight across
        if (transitM - heightM > LegSupervisor.ARRIVE_HEIGHT_M) { corners += pos; heights += transitM; spots += NOT_A_SPOT }
        val h = max(heightM, transitM)
        if (Geo.distanceM(pos, start.position) > RouteRun.PASS_M && h - start.heightM > LegSupervisor.ARRIVE_HEIGHT_M) {
            corners += start.position; heights += h; spots += NOT_A_SPOT
        }
        corners += start.position; heights += start.heightM; spots += start.index
        // a run needs two stops in its list; a drone already over the start just comes down (or up) onto it
        if (spots.size < 2) { corners.add(1, pos); heights.add(1, heightM); spots.add(0, NOT_A_SPOT) }
        return RouteSpec(spots, corners, heights, List(corners.size - 1) { top }, start.groundKnown, planRevision, feel, fightWind, maxOf(maxMs, top))
    }

    /** The mission's flight boundary widened to take in the approach's path, so the drone may start from outside it. */
    fun envelope(base: FlightEnvelope, run: RouteSpec): FlightEnvelope = FlightEnvelope(FieldCheck.hull(base.area + run.corners), base.bufferM)

    /**
     * What the card shows. [spots] are the running plan's spots (heights above takeoff, the takeoff check's offset in),
     * [from] the spot the run starts at, [missionTimeS] the mission's own time from there at the pilot's pace.
     */
    fun plan(spots: List<ScanSpot>, from: Int, safeStartM: Double?, t: Telemetry, missionTimeS: Double, topMs: Double,
             feel: FlightFeel = FlightFeel.NORMAL): QuickStartPlan {
        val blockers = ArrayList<String>(); val cautions = ArrayList<String>()
        val start = spots.getOrNull(from)
        val pos = t.position?.takeIf { it.valid }
        val h = if (t.flying) t.heightM?.takeIf { it.isFinite() } else 0.0
        if (start == null) blockers += "The mission has no spots left to fly."
        if (!t.connected) blockers += "Connect the drone."
        else if (pos == null || h == null) blockers += "Waiting for the drone's position."
        val transit = transitHeightM(spots.map { it.heightM }, safeStartM, h ?: 0.0)
        val d = if (start != null && pos != null) Geo.distanceM(pos, start.position) else 0.0
        if (d > REACH_M) blockers += "The start is ${Units.distance(d)} away. Fly within ${Units.ft(REACH_M)} of it first."
        if (start != null && start.heightM > AutoStickGuard.MAX_HEIGHT_M) blockers += "The start spot is above 400 ft."
        val approachS = if (start != null && pos != null && h != null) RouteRun.timeS(approach(start, pos, h, transit, 0, topMs, feel)) else 0.0
        val total = approachS + missionTimeS + if (t.flying) 0.0 else TAKEOFF_S
        val usable = DroneSpecs.of(t.model)?.usableMin
        val need = usable?.let { ceil(total / (it * 60.0) * 100.0).toInt() }
        val battery = t.batteryPct
        if (need != null && battery != null && battery - need < AutoStickGuard.STOP_BATTERY)
            cautions += "It needs about $need% of a battery and automation stops at ${AutoStickGuard.STOP_BATTERY}%. It stops partway; Start mission after a battery swap carries on from there."
        if (transit >= AutoStickGuard.MAX_HEIGHT_M - 0.01 && spots.any { it.heightM > transit }) cautions += "Part of the route is above 400 ft."
        return QuickStartPlan(d, transit, start?.heightM ?: 0.0, approachS, missionTimeS, total, need, blockers.distinct(), cautions, from, spots.size)
    }
}
