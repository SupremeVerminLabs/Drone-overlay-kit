package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/*
 * Departure planning (Q23 PR 3, docs/DEPARTURE_PLAN.md): the way from where the drone is, or will take off, to the mission's
 * first required spot, worked out from that way alone instead of from the whole route.
 *
 * SIMULATION FIRST. Nothing here changes what a real drone flies. The one-tap start ([MissionQuickStart.approach] with
 * [MissionQuickStart.transitHeightM]) stays the real-aircraft path. This plan is for the preview (comparing it with today's
 * approach) and for the demo drone and the DJI simulator ([DeparturePlanner.simRoute] returns null for a real drone). Letting a
 * real drone fly it is Q23 deliverable 4 and waits for Vermin's separate approval ([DeparturePlanner.REAL_AIRCRAFT]).
 *
 * What it only ever adds: refusals and cautions. It never lifts the 400 ft ceiling, a fly zone, the power-line keep-out, the
 * route-into-ground refusal (core/RouteGround.kt), the battery stops or STOP, and [AutoStickGuard] still decides what may be
 * sent. Ground with no height is never clear: where any is unknown the plan crosses no lower than today's approach does.
 */

/** How the drone gets to the first spot. */
enum class DepartureKind(val label: String) {
    /** On the ground: DJI's take-off, then the departure. */
    GROUND("Automatic departure"),
    /** Already flying: from where it is and its height, changing height only where the clearance asks for it. */
    JOIN("Join from current position"),
    /** The pilot flies it there; the plan only shows how far off it is and what's under the straight line. */
    MANUAL("Manual positioning"),
}

/**
 * How much is known about what the drone passes over. There is no "clear": the best is [KNOWN], and even that is only as good
 * as the surface data (thin wires, snags and anything newer than the data can be missed).
 */
enum class ClearanceLevel(val label: String) {
    /** Surface heights (tree and roof tops) under the whole way, plus the margin. */
    KNOWN("Known"),
    /** Bare earth only: an assumed obstacle height stands in for the trees and buildings that aren't in it. */
    ESTIMATED("Estimated"),
    /** Somewhere on the way no height is known at all, or the takeoff's own ground height isn't. Never treated as clear. */
    UNKNOWN("Unknown"),
}

/** The shape of the way there. */
enum class DepartureShape(val label: String) {
    /** Already over the first spot: straight up or down onto it. */
    AT_FIRST("Changes height onto the first spot"),
    /** One sloped line from where it is to the first spot: no climb or descent the clearance doesn't ask for. */
    DIRECT("Straight line to the first spot"),
    /** A sloped line, with a climb first and/or a descent onto the first spot where the clearance there asks for one. */
    SLOPED("Sloped line, climbing first or coming down at the end"),
    /** Straight up, across at one height, then down onto the first spot (today's approach has this shape). */
    CLIMB_ACROSS("Climbs, crosses at one height, comes down"),
    /** Manual positioning, or refused: no automated way. */
    NONE("No automated way"),
}

/** Everything the plan needs. Heights are above where the drone took off (or will take off). */
data class DepartureInput(
    val kind: DepartureKind,
    val position: LatLon,
    /** Height above takeoff now; 0 on the ground. */
    val heightM: Double,
    /** Ground height above sea level the drone's heights count from (its takeoff); null: unknown, so no clearance is known. */
    val takeoffGroundM: Double?,
    /** The first required spot, its height already above this takeoff (the takeoff check's offset in). */
    val first: ScanSpot,
    /** Every spot height of the running plan (what today's transit height takes in), for the comparison and the unknown-ground fallback. */
    val routeHeightsM: List<Double>,
    /** The plan's safe start climb above the takeoff, if any: a ground departure climbs to it first. */
    val safeStartM: Double? = null,
    /** Bare-earth height above sea level, or null where unknown. */
    val groundAt: (LatLon) -> Double? = { null },
    /** Tree or roof top above sea level (lidar first return), or null where unknown. */
    val surfaceAt: (LatLon) -> Double? = { null },
    /** The mission's above-obstacles settings (clearance, assumed height for unknown surfaces), or null for the defaults. */
    val surface: MissionSurface? = null,
    val wires: List<MissionPowerLine> = emptyList(),
    val zones: List<MissionZone> = emptyList(),
    val flyZones: List<FlyZone> = emptyList(),
    /** The mission's own flight boundary, not stretched to take in the way there; null when there isn't one. */
    val boundary: FlightEnvelope? = null,
    val model: DroneModel,
    val topMs: Double,
    val feel: FlightFeel = FlightFeel.NORMAL,
    val batteryPct: Int? = null,
    /** The mission's own time from the first spot, for the whole run's battery. */
    val missionTimeS: Double = 0.0,
    /** Across: how far the drone may be from where the phone thinks (GPS). */
    val gpsErrorM: Double = DeparturePlanner.GPS_ERROR_M,
)

/** One looked-up place on the way, [alongM] from the start. [neededM]: the least height above takeoff that keeps the margin there. */
data class DepartureSample(val position: LatLon, val alongM: Double, val level: ClearanceLevel, val obstacleTopM: Double?, val neededM: Double?)

data class DeparturePlan(
    val kind: DepartureKind,
    val shape: DepartureShape,
    /** The way there: where the drone is, then each corner. Empty for [DepartureKind.MANUAL] and for a refused plan. */
    val corners: List<LatLon>,
    /** Height above takeoff at each of [corners]. */
    val heights: List<Double>,
    /** The highest height the way flies (or, refused, would need). */
    val crossHeightM: Double,
    val clearance: ClearanceLevel,
    /** Least room between the way and the obstacle tops under it, after the margin for height error; null where nothing is known. */
    val lowestMarginM: Double?,
    val distanceM: Double,
    /** The first spot's height minus the drone's: positive means it has to climb. */
    val heightDiffM: Double,
    val bearingDeg: Double,
    /** Within the takeoff check's 5 m across and 3 m up or down of the first spot. */
    val aligned: Boolean,
    /** How far it goes after STOP at the way's speed (a second to react, then braking). */
    val brakingM: Double,
    /** Take-off (on the ground), the way there with speeding up and slowing down, seconds. */
    val timeS: Double,
    /** Battery for the way there plus the mission; null for a drone the app doesn't know. */
    val batteryNeedPct: Int?,
    /** What today's approach would do, for the comparison. */
    val legacyTransitM: Double,
    val legacyTimeS: Double,
    /** Null: no mission boundary. True: the way leaves the mission's own boundary (stretching the boundary is no clearance). */
    val leavesBoundary: Boolean?,
    val blockers: List<String>,
    val cautions: List<String>,
    /** What the clearance label stands on, in words. Always holds [DeparturePlanner.ENVELOPE_NOTE]. */
    val notes: List<String>,
    val samples: List<DepartureSample>,
) {
    /** How much lower than today's approach it crosses; negative: higher (it found something today's approach doesn't see). */
    val climbSavedM: Double get() = legacyTransitM - crossHeightM
    val flyable: Boolean get() = blockers.isEmpty() && corners.size >= 2
}

object DeparturePlanner {
    /**
     * False: no real drone flies a departure plan. Turning this on is Q23 deliverable 4 (docs/DEPARTURE_PLAN.md, "Proposed for
     * real aircraft") and waits for Vermin's separate approval after simulator and ground testing.
     */
    const val REAL_AIRCRAFT = false

    /** Across: GPS error, added to [LegSupervisor.CORRIDOR_M] (the most a run may drift before it stops). */
    const val GPS_ERROR_M = 5.0
    /** Up or down: the barometer's drift over a flight plus the height data's own error. */
    const val VERTICAL_ERROR_M = 5.0
    /** Kept over the obstacle tops when the mission doesn't say ([MissionSurface.DEFAULT_CLEARANCE_M]). */
    const val CLEARANCE_M = MissionSurface.DEFAULT_CLEARANCE_M
    /**
     * Over bare earth with no surface heights: trees and buildings are assumed this tall unless the mission says
     * ([MissionSurface.assumeUnknownM]). shortcut: one figure for every place; tall conifers in the Sierra foothills reach it.
     */
    const val ASSUMED_OBSTACLE_M = 30.0
    /** Distance between looked-up places along the way; longer ways spread [MAX_STATIONS] evenly. */
    const val STEP_M = 20.0
    const val MAX_STATIONS = 51
    /** Closer than this across counts as already over the first spot ([RouteRun.PASS_M]). */
    const val AT_FIRST_M = RouteRun.PASS_M

    const val ENVELOPE_NOTE = "The flight boundary is stretched to take in the way there so the run may start outside it. That is a shape, not a check of what's on the way: only the clearance above says that."
    const val UNKNOWN_NOTE = "Part of the way there has no ground height, so nothing there is taken as clear. It crosses no lower than today's approach does (the route's highest spot)."
    const val SIM_ONLY_NOTE = "Preview only: a real drone still flies today's approach. The demo drone and the DJI simulator can fly this plan."

    /** The departure from [i]. Pure: the same input gives the same plan. */
    fun plan(i: DepartureInput): DeparturePlan {
        val blockers = ArrayList<String>(); val cautions = ArrayList<String>(); val notes = ArrayList<String>()
        val pos = i.position; val h = i.heightM; val first = i.first
        val dist = Geo.distanceM(pos, first.position)
        val bearing = if (dist < 0.01) 0.0 else Geo.bearingDeg(pos, first.position)
        val diff = first.heightM - h
        val aligned = dist <= TakeoffCheck.SPOT_HORIZONTAL_M && abs(diff) <= TakeoffCheck.SPOT_VERTICAL_M
        val legacy = MissionQuickStart.transitHeightM(i.routeHeightsM, i.safeStartM, h)

        if (!pos.valid || !first.position.valid || !h.isFinite() || !first.heightM.isFinite()) blockers += "The drone's or the first spot's position isn't usable."
        if (dist > MissionQuickStart.REACH_M) blockers += "The first spot is ${Units.distance(dist)} away. Fly within ${Units.ft(MissionQuickStart.REACH_M)} of it first."
        if (first.heightM > AutoStickGuard.MAX_HEIGHT_M) blockers += "The first spot is above 400 ft."
        if (i.kind == DepartureKind.GROUND && h > TakeoffCheck.SPOT_VERTICAL_M) cautions += "The drone reads ${Units.ft(h)} up: join from its position instead of a ground departure."

        val samples = if (blockers.isEmpty()) samples(i, dist, bearing) else emptyList()
        val level = samples.maxOfOrNull { it.level } ?: ClearanceLevel.UNKNOWN
        notes += when {
            i.takeoffGroundM == null -> "The takeoff's ground height isn't known, so no height on the way can be compared with the drone's."
            level == ClearanceLevel.KNOWN -> "Known: tree and roof tops under the whole way, plus ${Units.ft(clearanceM(i))} and ${Units.ft(VERTICAL_ERROR_M)} for height error. Thin wires, snags and anything newer than the data can still be missed."
            level == ClearanceLevel.ESTIMATED -> "Estimated: bare earth only in places, with obstacles there assumed ${Units.ft(assumedM(i))} tall, plus ${Units.ft(clearanceM(i))} and ${Units.ft(VERTICAL_ERROR_M)} for height error."
            else -> UNKNOWN_NOTE
        }
        notes += ENVELOPE_NOTE

        // the room after STOP at the way's speed: the drone keeps going that far along the way, which the samples already cover
        val v = i.topMs.coerceIn(AutoSpeed.MIN_MS, AutoSpeed.maxMs(i.model).coerceAtLeast(AutoSpeed.MIN_MS))
        val braking = AutoSpeed.REACT_S * v + v * v / (2 * AutoSpeed.BRAKE_MS2)

        var shape = DepartureShape.NONE
        var corners: List<LatLon> = emptyList(); var heights: List<Double> = emptyList()
        var cross = max(h, first.heightM)
        if (blockers.isEmpty() && i.kind != DepartureKind.MANUAL) {
            val known = samples.filter { it.neededM != null }
            val stations = known.groupBy { it.alongM }.mapValues { (_, s) -> s.maxOf { it.neededM!! } }.toSortedMap()
            val peak = stations.values.maxOrNull() ?: Double.NEGATIVE_INFINITY
            val safe = if (i.kind == DepartureKind.GROUND) i.safeStartM ?: 0.0 else 0.0
            // the height the way starts across at, and the one it arrives over the first spot at (then down onto the spot)
            val c = maxOf(h, stations.filterKeys { it <= AT_FIRST_M }.values.maxOrNull() ?: Double.NEGATIVE_INFINITY, safe)
            val e = max(first.heightM, stations.filterKeys { it >= dist - AT_FIRST_M }.values.maxOrNull() ?: Double.NEGATIVE_INFINITY)
            fun way(hs: List<Double>): Pair<List<LatLon>, List<Double>> {
                val pts = listOf(pos, pos, first.position, first.position)
                val out = ArrayList<Pair<LatLon, Double>>()
                // a corner that changes nothing (no move across, no change of height) is left out
                for (k in pts.indices) {
                    val prev = out.lastOrNull()
                    if (prev == null || Geo.distanceM(prev.first, pts[k]) > 0.01 || abs(prev.second - hs[k]) > 1e-6) out += pts[k] to hs[k]
                }
                return out.unzip()
            }
            when {
                dist <= AT_FIRST_M -> {
                    shape = DepartureShape.AT_FIRST
                    corners = listOf(pos, first.position); heights = listOf(h, first.heightM)
                }
                level == ClearanceLevel.UNKNOWN -> {
                    // unknown ground is never clear: no lower than today's approach, and higher where something known asks
                    val t = maxOf(legacy, peak, h, first.heightM, safe)
                    shape = DepartureShape.CLIMB_ACROSS
                    way(listOf(h, t, t, first.heightM)).let { corners = it.first; heights = it.second }
                }
                stations.filterKeys { it <= dist }.all { (d, need) -> need <= c + (e - c) * (d / dist) + 1e-6 } -> {
                    shape = if (c - h < 1e-6 && e - first.heightM < 1e-6) DepartureShape.DIRECT else DepartureShape.SLOPED
                    way(listOf(h, c, e, first.heightM)).let { corners = it.first; heights = it.second }
                }
                else -> {
                    val t = maxOf(peak, c, e)
                    shape = DepartureShape.CLIMB_ACROSS
                    way(listOf(h, t, t, first.heightM)).let { corners = it.first; heights = it.second }
                }
            }
            cross = heights.maxOrNull() ?: cross
            if (cross > AutoStickGuard.MAX_HEIGHT_M + 1e-6) {
                blockers += "The way to the first spot needs ${Units.ft(cross)} to keep its clearance, above the 400 ft ceiling. Fly there by hand."
                corners = emptyList(); heights = emptyList()
            }
            // the first spot itself sits lower than the clearance the way keeps there: that's the mission's own height
            if (dist > AT_FIRST_M && level != ClearanceLevel.UNKNOWN && e > first.heightM + 1e-6)
                cautions += "Spot ${first.index + 1} is ${Units.ft(e - first.heightM)} lower than this plan's clearance there. It comes down onto it as the mission asks; check that height in the planner."
            if (level == ClearanceLevel.UNKNOWN) cautions += "Ground under part of the way there is unknown: it crosses at ${Units.ft(cross)}, as today's approach does."
        }
        if (i.kind == DepartureKind.MANUAL) cautions += if (aligned) "Over the first spot: automated flight can take over from here." else
            "Fly to spot ${first.index + 1}: ${Units.distance(dist)} across, ${if (diff >= 0) "up" else "down"} ${Units.ft(abs(diff))}."

        // what's on the way, with the room the drone may drift across: each one only ever refuses an automated departure; flying
        // there by hand, they're cautions about the straight line
        fun hazard(what: String) {
            if (i.kind == DepartureKind.MANUAL) cautions += "The straight line to the first spot $what." else blockers += "The way to the first spot $what. Fly there by hand."
        }
        val path = if (corners.size >= 2) corners else listOf(pos, first.position)
        val pathTop = if (heights.isNotEmpty()) heights.max() else cross
        val across = LegSupervisor.CORRIDOR_M + i.gpsErrorM
        val pts = along(path, STEP_M)
        for (l in i.wires) {
            val d = pts.mapNotNull { RemoteSticks.nearestOnLine(it, l.points)?.second }.minOrNull() ?: continue
            if (d <= l.bubbleWidthM + RemoteSticks.WIRE_MARGIN_M + across)
                hazard("passes ${Units.ft(d)} from the power line ${l.name.ifBlank { "on the map" }}, inside its keep-out")
        }
        val keepIn = i.zones.filter { it.kind == ZoneKind.KEEP_IN && it.ring().size >= 3 }
        for (z in i.zones) {
            val ring = z.ring(); if (ring.size < 3) continue
            if (z.kind == ZoneKind.NO_FLY && pts.any { FlyZones.inPolygon(it, ring) || FlyZones.distanceToOutlineM(it, ring) <= across })
                hazard("crosses the no-fly planning zone ${z.name}")
        }
        if (keepIn.isNotEmpty() && pts.any { p -> keepIn.none { FlyZones.inPolygon(p, it.ring()) } })
            cautions += "Part of the way there is outside the keep-in planning zone."
        for (z in i.flyZones) {
            if (z.unlocked || pts.none { z.contains(it) }) continue
            val limit = z.lowestHeightLimitM
            when {
                z.category == ZoneCategory.RESTRICTED || z.category == ZoneCategory.AUTHORIZATION ->
                    hazard("enters the DJI ${z.category.label.lowercase()} ${z.name}")
                limit != null && pathTop > limit -> hazard("would fly above ${z.name}'s ${Units.ft(limit.toDouble())} limit")
                else -> cautions += "The way to the first spot passes through the DJI ${z.category.label.lowercase()} ${z.name}."
            }
        }
        val leaves = i.boundary?.let { b -> pts.any { !b.contains(it) } }
        if (leaves == true) notes += "The way there leaves the mission's own boundary."

        val spec = DroneSpecs.of(i.model)
        if (spec == null) cautions += "The app doesn't know this drone's speeds or battery."
        val timeS = timeS(corners, heights, v, i.feel) + if (i.kind == DepartureKind.GROUND) MissionQuickStart.TAKEOFF_S else 0.0
        val legacyRun = if (pos.valid && first.position.valid && h.isFinite()) MissionQuickStart.approach(first, pos, h, legacy, 0, i.topMs, i.feel) else null
        val legacyTime = (legacyRun?.let { RouteRun.timeS(it) } ?: 0.0) + if (i.kind == DepartureKind.GROUND) MissionQuickStart.TAKEOFF_S else 0.0
        val need = spec?.usableMin?.let { ceil((timeS + i.missionTimeS) / (it * 60.0) * 100.0).toInt() }
        val battery = i.batteryPct
        if (need != null && battery != null && battery - need < AutoStickGuard.STOP_BATTERY)
            cautions += "It needs about $need% of a battery and automation stops at ${AutoStickGuard.STOP_BATTERY}%."

        val margin = if (heights.isEmpty()) null else samples.mapNotNull { s ->
            s.obstacleTopM?.let { heightAt(corners, heights, s.alongM) - it - VERTICAL_ERROR_M }
        }.minOrNull()
        if (blockers.isNotEmpty()) { corners = emptyList(); heights = emptyList(); shape = DepartureShape.NONE }
        return DeparturePlan(i.kind, shape, corners, heights, cross, if (i.takeoffGroundM == null) ClearanceLevel.UNKNOWN else level, margin,
            dist, diff, bearing, aligned, braking, timeS, need, legacy, legacyTime, leaves, blockers.distinct(), cautions.distinct(), notes, samples)
    }

    /**
     * The plan as a run for the demo drone or the DJI simulator, flown by [RouteRun] like today's approach (its corners are
     * [MissionQuickStart.NOT_A_SPOT]). Null for a real drone (while [REAL_AIRCRAFT] is off), a manual or refused plan, or a
     * drone that moved since the plan.
     */
    fun simRoute(p: DeparturePlan, t: Telemetry, first: ScanSpot, planRevision: Int, topMs: Double, feel: FlightFeel = FlightFeel.NORMAL,
                 fightWind: Boolean = false, maxMs: Double = StickCommand.CEILING_MS): RouteSpec? {
        if (DataFrom.of(t).real && !REAL_AIRCRAFT) return null
        if (!p.flyable || p.kind == DepartureKind.MANUAL) return null
        val pos = t.position?.takeIf { it.valid } ?: return null
        if (Geo.distanceM(pos, p.corners[0]) > RouteRun.PASS_M) return null
        val corners = ArrayList(p.corners); val heights = ArrayList(p.heights)
        val spots = ArrayList<Int>(List(corners.size - 2) { MissionQuickStart.NOT_A_SPOT } + first.index)
        // a run needs two stops in its list; a drone already on the first spot just settles onto it
        if (spots.size < 2) { corners.add(1, corners[0]); heights.add(1, heights[0]); spots.add(0, MissionQuickStart.NOT_A_SPOT) }
        val top = topMs.coerceIn(AutoSpeed.MIN_MS, StickCommand.CEILING_MS)
        return RouteSpec(spots, corners, heights, List(corners.size - 1) { top }, p.clearance != ClearanceLevel.UNKNOWN, planRevision, feel, fightWind, maxOf(maxMs, top))
    }

    /** Clearance kept over obstacle tops. */
    fun clearanceM(i: DepartureInput): Double = i.surface?.clearanceM ?: CLEARANCE_M
    /** Obstacle height assumed over bare earth. */
    fun assumedM(i: DepartureInput): Double = i.surface?.assumeUnknownM ?: ASSUMED_OBSTACLE_M

    /** The places looked up: along the straight line and either side of it by the drift room, a little past the first spot. */
    private fun samples(i: DepartureInput, dist: Double, bearing: Double): List<DepartureSample> {
        val across = LegSupervisor.CORRIDOR_M + i.gpsErrorM
        val len = dist + RouteRun.OVERSHOOT_M
        val n = min(MAX_STATIONS - 1, max(1, ceil(len / STEP_M).toInt()))
        val base = i.takeoffGroundM
        val out = ArrayList<DepartureSample>()
        for (k in 0..n) {
            val d = len * k / n
            val c = Geo.destination(i.position, bearing, d)
            for (side in listOf(0.0, -across, across)) {
                val p = if (side == 0.0) c else Geo.destination(c, bearing + 90.0, side)
                val g = i.groundAt(p)?.takeIf { it.isFinite() }
                val s = i.surfaceAt(p)?.takeIf { it.isFinite() }
                val (level, top) = when {
                    base == null -> ClearanceLevel.UNKNOWN to null
                    s != null -> ClearanceLevel.KNOWN to max(s, g ?: s)
                    g != null -> ClearanceLevel.ESTIMATED to g + assumedM(i)
                    else -> ClearanceLevel.UNKNOWN to null
                }
                val topRel = if (top != null && base != null) top - base else null
                out += DepartureSample(p, d, level, topRel, topRel?.let { it + clearanceM(i) + VERTICAL_ERROR_M })
            }
        }
        return out
    }

    /** The way's height above takeoff [d] metres along it (straight up or down at a corner counts its higher end). */
    private fun heightAt(corners: List<LatLon>, heights: List<Double>, d: Double): Double {
        if (corners.size < 2) return heights.firstOrNull() ?: 0.0
        var at = 0.0
        for (k in 0 until corners.size - 1) {
            val len = Geo.distanceM(corners[k], corners[k + 1])
            if (len < 0.01) { if (abs(d - at) < 0.01) return max(heights[k], heights[k + 1]); continue }
            if (d <= at + len + 1e-6) return heights[k] + (heights[k + 1] - heights[k]) * ((d - at) / len).coerceIn(0.0, 1.0)
            at += len
        }
        // past the first spot (the overshoot room): the height it arrives at
        return heights.last()
    }

    /** Points every [step] metres along a path (corners included). */
    private fun along(path: List<LatLon>, step: Double): List<LatLon> {
        val out = ArrayList<LatLon>(); out += path[0]
        for (k in 0 until path.size - 1) {
            val a = path[k]; val b = path[k + 1]
            val len = Geo.distanceM(a, b); if (len < 0.01) continue
            val n = max(1, ceil(len / step).toInt())
            val brg = Geo.bearingDeg(a, b)
            for (j in 1..n) out += Geo.destination(a, brg, len * j / n)
        }
        return out
    }

    /**
     * Seconds for the way: each stretch at [v] (held to the feel's climb rate on slopes), straight up or down at the feel's
     * vertical speed, plus the speeding up and slowing down at each end of a stretch across (v / acceleration per stretch).
     */
    private fun timeS(corners: List<LatLon>, heights: List<Double>, v: Double, feel: FlightFeel): Double {
        var t = 0.0
        for (k in 0 until corners.size - 1) {
            val len = Geo.distanceM(corners[k], corners[k + 1])
            val dh = abs(heights[k + 1] - heights[k])
            t += max(len / v, dh / feel.verticalMs)
            if (len >= 0.01) t += v / feel.accelMs2
        }
        return t
    }
}
