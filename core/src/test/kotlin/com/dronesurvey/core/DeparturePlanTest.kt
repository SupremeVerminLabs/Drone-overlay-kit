package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Departure planning (core/DeparturePlan.kt, docs/DEPARTURE_PLAN.md): ground start, airborne join, already at spot 1, missing
 * terrain, a changed takeoff, a power line near the way, a route whose highest point is far away, the clearance labels, the
 * limits it only ever adds to, and the simulation-only switch. Heights: the takeoff's ground is 700 m above sea level.
 */
class DeparturePlanTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)
    private fun spot(i: Int, p: LatLon, h: Double) = ScanSpot(i, ScanPass.NADIR, 0, p, h, h, 0.0, -90.0, true)
    private val base = 700.0
    /** Flat bare earth at the takeoff's height, with 20 m trees measured on top of it everywhere. */
    private val flat: (LatLon) -> Double? = { base }
    private val trees20: (LatLon) -> Double? = { base + 20.0 }
    private val first = spot(0, at(0.0, 300.0), 60.0)
    /** The route's highest spot is far from the start: today's approach climbs to it first. */
    private val route = listOf(60.0, 60.0, 80.0, 110.0)

    private fun input(kind: DepartureKind = DepartureKind.GROUND, pos: LatLon = at(0.0, 0.0), h: Double = 0.0, f: ScanSpot = first,
                      ground: (LatLon) -> Double? = flat, surface: (LatLon) -> Double? = trees20, takeoff: Double? = base,
                      heights: List<Double> = route, wires: List<MissionPowerLine> = emptyList(), zones: List<MissionZone> = emptyList(),
                      flyZones: List<FlyZone> = emptyList(), model: DroneModel = DroneModel.MAVIC_AIR_2, safe: Double? = null,
                      boundary: FlightEnvelope? = null, battery: Int? = 90) =
        DepartureInput(kind, pos, h, takeoff, f, heights, safe, ground, surface, null, wires, zones, flyZones, boundary, model, 10.0,
            batteryPct = battery)

    /** Known surface: 20 m trees + 10 m clearance + 5 m for height error = 35 m needed all the way. */
    private val need = 35.0

    @Test fun groundStartClimbsOnlyAsHighAsTheWayThereNeeds() {
        val p = DeparturePlanner.plan(input())
        assertEquals(emptyList<String>(), p.blockers)
        assertEquals(DepartureKind.GROUND, p.kind)
        assertEquals(ClearanceLevel.KNOWN, p.clearance)
        // straight up to the clearance, then a sloped line up to spot 1's own height: never the far 110 m spot
        assertEquals(DepartureShape.SLOPED, p.shape)
        assertEquals(listOf(0.0, need, 60.0), p.heights)
        assertEquals(60.0, p.crossHeightM, 1e-9)
        assertEquals(110.0, p.legacyTransitM, 1e-9)
        assertEquals(50.0, p.climbSavedM, 1e-9)
        assertTrue("the plan's way is quicker than today's: ${p.timeS} vs ${p.legacyTimeS}", p.timeS < p.legacyTimeS)
        assertTrue("take-off counted", p.timeS > MissionQuickStart.TAKEOFF_S)
        // the least room over the tree tops is the clearance itself, after the height error
        assertEquals(DeparturePlanner.CLEARANCE_M, p.lowestMarginM!!, 1e-6)
        assertNotNull(p.batteryNeedPct)
    }

    @Test fun groundStartTakesThePlansSafeStartClimbFirst() {
        val p = DeparturePlanner.plan(input(safe = 50.0))
        assertEquals(50.0, p.heights[1], 1e-9)
        assertTrue(p.heights.drop(1).all { it >= need })
    }

    @Test fun airborneJoinChangesHeightOnlyWhereTheClearanceAsks() {
        // at 50 m, spot 1 at 60 m: one sloped line, no climb first
        val join = DeparturePlanner.plan(input(DepartureKind.JOIN, h = 50.0))
        assertEquals(DepartureShape.DIRECT, join.shape)
        assertEquals(listOf(50.0, 60.0), join.heights)
        assertEquals(2, join.corners.size)
        // today's approach climbs to the route's highest spot, 110 m, first
        assertEquals(110.0, join.legacyTransitM, 1e-9)
        val legacy = MissionQuickStart.approach(first, at(0.0, 0.0), 50.0, join.legacyTransitM, 0, 10.0)
        assertEquals(110.0, legacy.heights.max(), 1e-9)
        // higher than spot 1: comes down along the way, never climbs first
        val high = DeparturePlanner.plan(input(DepartureKind.JOIN, h = 90.0))
        assertEquals(DepartureShape.DIRECT, high.shape)
        assertEquals(listOf(90.0, 60.0), high.heights)
        // lower than the trees need: climbs to the clearance first, then slopes up to spot 1
        val low = DeparturePlanner.plan(input(DepartureKind.JOIN, h = 20.0))
        assertEquals(DepartureShape.SLOPED, low.shape)
        assertEquals(listOf(20.0, need, 60.0), low.heights)
    }

    @Test fun alreadyAtWaypointOneOnlyChangesHeightOntoIt() {
        val p = DeparturePlanner.plan(input(DepartureKind.JOIN, pos = at(1.0, 299.5), h = 52.0))
        assertEquals(DepartureShape.AT_FIRST, p.shape)
        assertEquals(listOf(52.0, 60.0), p.heights)
        assertEquals(60.0, p.crossHeightM, 1e-9)
        assertFalse("8 m off in height isn't aligned", p.aligned)
        assertTrue(DeparturePlanner.plan(input(DepartureKind.MANUAL, pos = at(1.0, 299.5), h = 58.0)).aligned)
    }

    @Test fun groundDepartureWhenAlreadyFlyingIsACaution() {
        assertTrue(DeparturePlanner.plan(input(h = 30.0)).cautions.any { it.contains("join from its position") })
    }

    @Test fun missingTerrainIsUnknownAndNeverCrossesLowerThanToday() {
        // no ground height past 100 m north: unknown, so no lower than today's 110 m
        val gap: (LatLon) -> Double? = { p -> if (Geo.toEastNorth(home, p).second > 100.0) null else base }
        val p = DeparturePlanner.plan(input(DepartureKind.JOIN, h = 50.0, ground = gap, surface = { null }))
        assertEquals(ClearanceLevel.UNKNOWN, p.clearance)
        assertEquals(DepartureShape.CLIMB_ACROSS, p.shape)
        assertTrue(p.crossHeightM >= p.legacyTransitM)
        assertEquals(110.0, p.crossHeightM, 1e-9)
        assertTrue(p.notes.contains(DeparturePlanner.UNKNOWN_NOTE))
        assertTrue(p.cautions.any { it.contains("unknown") })
        assertTrue(p.samples.any { it.level == ClearanceLevel.UNKNOWN && it.neededM == null })
        // the takeoff's own ground height unknown: nothing on the way can be compared with the drone's heights
        val noBase = DeparturePlanner.plan(input(DepartureKind.JOIN, h = 50.0, takeoff = null))
        assertEquals(ClearanceLevel.UNKNOWN, noBase.clearance)
        assertEquals(110.0, noBase.crossHeightM, 1e-9)
        assertNull(noBase.lowestMarginM)
        // unknown, but something known asks for more than today's approach: the higher one wins
        val tall: (LatLon) -> Double? = { p -> if (Geo.toEastNorth(home, p).second < 50.0) base + 100.0 else null }
        val higher = DeparturePlanner.plan(input(DepartureKind.JOIN, h = 50.0, ground = gap, surface = tall))
        assertEquals(ClearanceLevel.UNKNOWN, higher.clearance)
        assertEquals(100.0 + need - 20.0, higher.crossHeightM, 1e-9)
    }

    @Test fun bareEarthOnlyIsEstimatedWithAnAssumedObstacleHeight() {
        val p = DeparturePlanner.plan(input(surface = { null }))
        assertEquals(ClearanceLevel.ESTIMATED, p.clearance)
        val assumed = DeparturePlanner.ASSUMED_OBSTACLE_M + DeparturePlanner.CLEARANCE_M + DeparturePlanner.VERTICAL_ERROR_M
        assertTrue(p.heights.drop(1).all { it >= assumed - 1e-9 })
        assertTrue(p.notes.first().startsWith("Estimated"))
        // a mission's own assumed height for unknown surfaces is used instead
        val own = DeparturePlanner.plan(input(surface = { null }).copy(surface = MissionSurface(obstacles = true, assumeUnknownM = 15.0)))
        assertEquals(15.0 + 10.0 + 5.0, own.heights[1], 1e-9)
    }

    @Test fun changedTakeoffLocationCountsFromWhereTheDroneReallyTookOff() {
        // took off on ground 15 m higher than planned: spot 1's height above this takeoff is 15 m less (the takeoff check's offset)
        val moved = DeparturePlanner.plan(input(takeoff = base + 15.0, f = first.copy(heightM = 45.0), heights = route.map { it - 15.0 }))
        assertEquals(emptyList<String>(), moved.blockers)
        // the trees are 5 m above this takeoff, so 20 m is needed above it: the same 35 m over the ground as before
        assertTrue(moved.samples.all { abs(it.obstacleTopM!! - 5.0) < 1e-9 })
        assertEquals(20.0, moved.heights[1], 1e-9)
        assertEquals(DeparturePlanner.CLEARANCE_M, moved.lowestMarginM!!, 1e-6)
        // the same departure counted from the planned takeoff would have asked for 35 m: the reference is the real takeoff
        assertEquals(need, DeparturePlanner.plan(input()).heights[1], 1e-9)
    }

    @Test fun aPowerLineNearTheWayRefusesItAndManualOnlyWarns() {
        // an east-west line 150 m north, right across the way
        val line = MissionPowerLine("l1", "Ridge 60 kV", listOf(at(-300.0, 150.0), at(300.0, 150.0)), null, null, null, null, emptyList(), voltageKv = 60.0)
        val p = DeparturePlanner.plan(input(wires = listOf(line)))
        assertTrue(p.blockers.any { it.contains("power line Ridge 60 kV") && it.contains("keep-out") })
        assertEquals(DepartureShape.NONE, p.shape)
        assertTrue(p.corners.isEmpty())
        assertFalse(p.flyable)
        // the keep-out counts however high the way would cross: no going over the top of a mapped line on a departure
        assertTrue(DeparturePlanner.plan(input(DepartureKind.JOIN, h = 110.0, wires = listOf(line))).blockers.isNotEmpty())
        // beside the way, outside its keep-out (21 m + 10 m margin + 10 m drift room): fine
        val beside = line.copy(points = listOf(at(80.0, -100.0), at(80.0, 400.0)))
        assertEquals(emptyList<String>(), DeparturePlanner.plan(input(wires = listOf(beside))).blockers)
        // ...but 35 m away is inside it
        val near = line.copy(points = listOf(at(35.0, -100.0), at(35.0, 400.0)))
        assertTrue(DeparturePlanner.plan(input(wires = listOf(near))).blockers.isNotEmpty())
        // flying there by hand: a caution about the straight line, not a refusal
        val manual = DeparturePlanner.plan(input(DepartureKind.MANUAL, h = 40.0, wires = listOf(line)))
        assertEquals(emptyList<String>(), manual.blockers)
        assertTrue(manual.cautions.any { it.startsWith("The straight line") && it.contains("Ridge") })
    }

    @Test fun routeWhoseHighestPointIsFarFromTheStartDoesntSetTheCrossing() {
        val near = spot(0, at(0.0, 100.0), 40.0)
        val p = DeparturePlanner.plan(input(f = near, heights = listOf(40.0, 40.0, 60.0, 120.0), surface = { null }))
        assertEquals(ClearanceLevel.ESTIMATED, p.clearance)
        // bare earth, 30 m assumed + 10 + 5 = 45 m: above spot 1's 40 m, so it arrives over spot 1 at 45 and comes down onto it
        assertEquals(listOf(0.0, 45.0, 45.0, 40.0), p.heights)
        assertEquals(120.0, p.legacyTransitM, 1e-9)
        assertEquals(75.0, p.climbSavedM, 1e-9)
        assertTrue(p.cautions.any { it.contains("Spot 1") && it.contains("lower than this plan's clearance") })
    }

    @Test fun aTallObstacleOnTheWayIsCrossedAtOneHeight() {
        val block: (LatLon) -> Double? = { p -> val n = Geo.toEastNorth(home, p).second; if (n in 100.0..160.0) base + 50.0 else base + 20.0 }
        val p = DeparturePlanner.plan(input(DepartureKind.JOIN, h = 40.0, f = first.copy(heightM = 40.0), surface = block))
        assertEquals(DepartureShape.CLIMB_ACROSS, p.shape)
        assertEquals(listOf(40.0, 65.0, 65.0, 40.0), p.heights)
        assertEquals(DeparturePlanner.CLEARANCE_M, p.lowestMarginM!!, 1e-6)
    }

    @Test fun neverPastThe400ftCeiling() {
        val p = DeparturePlanner.plan(input(surface = { base + 110.0 }))
        assertTrue(p.blockers.any { it.contains("400 ft") })
        assertTrue(p.corners.isEmpty())
        assertTrue(DeparturePlanner.plan(input(f = first.copy(heightM = 130.0))).blockers.any { it.contains("above 400 ft") })
    }

    @Test fun tooFarIsRefusedAsToday() {
        val p = DeparturePlanner.plan(input(f = spot(0, at(0.0, 1_500.0), 60.0)))
        assertTrue(p.blockers.any { it.contains("away") })
    }

    @Test fun planningAndDjiZonesOnTheWayRefuseIt() {
        val noFly = MissionZone("z", "Adit", ZoneKind.NO_FLY, center = at(0.0, 150.0), radiusM = 20.0)
        assertTrue(DeparturePlanner.plan(input(zones = listOf(noFly))).blockers.any { it.contains("no-fly planning zone Adit") })
        val restricted = FlyZone(1, "Field", ZoneCategory.RESTRICTED, center = at(0.0, 200.0), radiusM = 30.0)
        assertTrue(DeparturePlanner.plan(input(flyZones = listOf(restricted))).blockers.any { it.contains("restricted zone Field") })
        val limited = FlyZone(2, "Airport", ZoneCategory.WARNING, parts = listOf(ZonePart(at(0.0, 200.0), 60.0, maxHeightM = 45)))
        assertTrue(DeparturePlanner.plan(input(flyZones = listOf(limited))).blockers.any { it.contains("limit") })
        val warn = FlyZone(3, "Park", ZoneCategory.WARNING, center = at(0.0, 200.0), radiusM = 30.0)
        val w = DeparturePlanner.plan(input(flyZones = listOf(warn)))
        assertEquals(emptyList<String>(), w.blockers)
        assertTrue(w.cautions.any { it.contains("Park") })
        val keepIn = MissionZone("k", "Site", ZoneKind.KEEP_IN, polygon = listOf(at(-50.0, 250.0), at(50.0, 250.0), at(50.0, 350.0), at(-50.0, 350.0)))
        assertTrue(DeparturePlanner.plan(input(zones = listOf(keepIn))).cautions.any { it.contains("keep-in") })
    }

    @Test fun aStretchedBoundaryIsNotClearance() {
        val area = listOf(at(-40.0, 280.0), at(40.0, 280.0), at(40.0, 400.0), at(-40.0, 400.0))
        val env = FlightEnvelope(area, 10.0)
        val p = DeparturePlanner.plan(input(boundary = env))
        assertEquals(true, p.leavesBoundary)
        assertTrue(p.notes.contains(DeparturePlanner.ENVELOPE_NOTE))
        assertTrue(p.notes.any { it.contains("leaves the mission's own boundary") })
        // the stretched boundary takes the way in, yet the clearance label comes only from the heights under it
        val legacy = MissionQuickStart.approach(first, at(0.0, 0.0), 0.0, 110.0, 0, 10.0)
        assertTrue(MissionQuickStart.envelope(env, legacy).contains(at(0.0, 150.0)))
        val unknown = DeparturePlanner.plan(input(boundary = env, ground = { null }, surface = { null }))
        assertEquals(ClearanceLevel.UNKNOWN, unknown.clearance)
        assertTrue(unknown.notes.contains(DeparturePlanner.ENVELOPE_NOTE))
    }

    @Test fun batteryTimeAndBraking() {
        val p = DeparturePlanner.plan(input(DepartureKind.JOIN, h = 50.0).copy(missionTimeS = 600.0))
        // 10 m/s: a second to react, then 100 / (2 x 2.5) = 20 m of braking
        assertEquals(30.0, p.brakingM, 1e-9)
        assertTrue(p.batteryNeedPct!! > 40)
        assertTrue(DeparturePlanner.plan(input(DepartureKind.JOIN, h = 50.0, battery = 50).copy(missionTimeS = 600.0)).cautions.any { it.contains("35%") })
        val other = DeparturePlanner.plan(input(model = DroneModel.OTHER))
        assertNull(other.batteryNeedPct)
        assertTrue(other.cautions.any { it.contains("doesn't know this drone") })
    }

    @Test fun manualPositioningShowsHowFarOffAndFliesNothing() {
        val p = DeparturePlanner.plan(input(DepartureKind.MANUAL, h = 40.0))
        assertEquals(DepartureShape.NONE, p.shape)
        assertTrue(p.corners.isEmpty())
        assertEquals(300.0, p.distanceM, 0.5)
        assertEquals(20.0, p.heightDiffM, 1e-9)
        assertEquals(0.0, p.bearingDeg, 0.5)
        assertFalse(p.aligned)
        assertTrue(p.cautions.any { it.startsWith("Fly to spot 1") })
        assertEquals(ClearanceLevel.KNOWN, p.clearance)
        val demo = Telemetry(connected = true, position = at(0.0, 0.0), heightM = 40.0, model = DroneModel.DEMO, flying = true)
        assertNull(DeparturePlanner.simRoute(p, demo, first, 1, 10.0))
    }

    @Test fun onlyTheDemoDroneAndTheSimulatorGetARoute() {
        assertFalse(DeparturePlanner.REAL_AIRCRAFT)
        val p = DeparturePlanner.plan(input(DepartureKind.JOIN, h = 50.0))
        val t = Telemetry(connected = true, position = at(0.0, 0.0), heightM = 50.0, model = DroneModel.MAVIC_AIR_2, flying = true)
        assertNull("a real drone flies today's approach", DeparturePlanner.simRoute(p, t, first, 1, 10.0))
        assertNotNull(DeparturePlanner.simRoute(p, t.copy(simulatorActive = true), first, 1, 10.0))
        val r = DeparturePlanner.simRoute(p, t.copy(model = DroneModel.DEMO), first, 1, 10.0)!!
        // a straight line has one stop; a run needs two in its list, so the drone's own place is added as a non-spot corner
        assertEquals(listOf(MissionQuickStart.NOT_A_SPOT, 0), r.spots)
        assertEquals(listOf(50.0, 50.0, 60.0), r.heights)
        // moved since the plan: no route
        assertNull(DeparturePlanner.simRoute(p, t.copy(model = DroneModel.DEMO, position = at(20.0, 0.0)), first, 1, 10.0))
        // refused: no route
        val refused = DeparturePlanner.plan(input(DepartureKind.JOIN, h = 50.0, surface = { base + 110.0 }))
        assertNull(DeparturePlanner.simRoute(refused, t.copy(model = DroneModel.DEMO), first, 1, 10.0))
        // already on spot 1: a run still needs two stops in its list
        val atFirst = DeparturePlanner.plan(input(DepartureKind.JOIN, pos = at(0.5, 300.0), h = 55.0))
        val ra = DeparturePlanner.simRoute(atFirst, t.copy(model = DroneModel.DEMO, position = at(0.5, 300.0), heightM = 55.0), first, 1, 10.0)!!
        assertEquals(listOf(MissionQuickStart.NOT_A_SPOT, 0), ra.spots)
        assertEquals(3, ra.corners.size)
    }

    @Test fun demoDroneJoinsAlongTheDeparturePlanWithoutTheNeedlessClimb() {
        val sim = DemoSim(home)
        assertNull(sim.setVirtualSticks(true))
        sim.holdHere()
        repeat(5) { sim.step(0.1) }
        val t0 = sim.telemetry()
        val start = spot(0, Geo.destination(t0.position!!, 60.0, 200.0), t0.heightM!! + 5.0)
        val p = DeparturePlanner.plan(input(DepartureKind.JOIN, pos = t0.position!!, h = t0.heightM!!, f = start,
            heights = listOf(start.heightM, 110.0), model = DroneModel.DEMO))
        assertEquals(DepartureShape.DIRECT, p.shape)
        val run = DeparturePlanner.simRoute(p, t0, start, 1, 8.0)!!
        val leg = LegSupervisor.specFor(run, 8.0).copy(approach = true)
        val pr = LegSupervisor.Progress().also { it.reset(0, Double.MAX_VALUE) }
        var ms = 0L; var peak = 0.0; var arrived = false
        while (ms < 240_000 && !arrived) {
            val t = sim.telemetry()
            val s = LegSupervisor.step(leg, t, ms, 0, pr)
            assertNull("fault at ${ms / 1000} s: ${s.fault}", s.fault)
            peak = maxOf(peak, t.heightM!!)
            if (s.arrive) arrived = true
            sim.sendSticks(s.command.clamped(StickCommand.CEILING_MS))
            sim.step(0.1); ms += 100
        }
        assertTrue("didn't arrive", arrived)
        val end = sim.telemetry()
        assertTrue(Geo.distanceM(end.position!!, start.position) <= LegSupervisor.ARRIVE_M + 0.5)
        assertTrue(abs(end.heightM!! - start.heightM) <= LegSupervisor.ARRIVE_HEIGHT_M)
        // never climbed toward today's 110 m transit
        assertTrue("peak $peak", peak <= start.heightM + LegSupervisor.ARRIVE_HEIGHT_M + 1.0)
    }
}
