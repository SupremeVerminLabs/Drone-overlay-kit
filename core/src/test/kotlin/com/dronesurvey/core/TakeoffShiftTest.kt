package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Takeoff shift tolerance: the pilot's decision when the drone isn't where the mission expects to take off. */
class TakeoffShiftTest {
    private val planned = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(planned, e, n)

    /** A terrain-following mission planned at 800 m ground: spot 1 is 20 m north at 40 m above the ground (ground 802 m). */
    private val mission: Mission = FieldPlanner.build(
        FieldDraft(FieldMode.WAYPOINTS, safeStartM = null, takeoff = planned, aglM = 40.0, waypoints = listOf(FieldPoint(at(0.0, 20.0)), FieldPoint(at(0.0, 60.0)))),
        { p -> 800.0 + Geo.toEastNorth(planned, p).second * 0.1 }, "test", 0,
    ).mission!!

    private fun ground(map: Map<LatLon, Double>) = { p: LatLon -> map[p] ?: (800.0 + Geo.toEastNorth(planned, p).second * 0.1) }

    private fun onGround(pos: LatLon) = Telemetry(connected = true, position = pos, heightM = 0.0)
    private fun flying(home: LatLon, pos: LatLon, h: Double) = Telemetry(connected = true, flying = true, position = pos, heightM = h, home = home, homeSet = true)

    @Test fun missionIsAsExpected() {
        assertEquals(800.0, mission.takeoff.groundM!!, 1e-6)
        assertEquals(42.0, mission.route[0].altM, 0.01)
    }

    @Test fun noDecisionWhenCloseAndLevel() {
        val home = at(10.0, 10.0)
        val s = TakeoffCheck.shift(mission, flying(home, home, 0.0), ground(mapOf(home to 802.0)))!!
        assertEquals(TakeoffRef.HOME, s.ref)
        assertEquals(Geo.distanceM(home, planned), s.horizontalM, 1e-6)
        assertFalse(s.needsDecision)
        assertNull(TakeoffCheck.block(s, TakeoffState()))
        assertEquals(0.0, TakeoffCheck.offsetM(TakeoffState(), s), 0.0)
    }

    @Test fun farAwayNeedsADecision() {
        val home = at(40.0, 0.0)
        val s = TakeoffCheck.shift(mission, flying(home, home, 0.0), ground(mapOf(home to 800.0)))!!
        assertTrue(s.needsDecision)
        assertEquals(0.0, s.groundDiffM!!, 1e-9)
        assertNotNull(TakeoffCheck.block(s, TakeoffState()))
        val msg = TakeoffCheck.message(s)
        assertTrue(msg, msg.startsWith("The drone isn't where this mission expects to take off (131 ft away, same ground height)."))
        assertTrue(msg.contains("manually fly to a known safe position first"))
        assertTrue(msg.contains("manually override this safety check"))
    }

    @Test fun groundDifferenceAloneNeedsADecision() {
        val home = at(5.0, 0.0)
        val s = TakeoffCheck.shift(mission, flying(home, home, 0.0), ground(mapOf(home to 807.0)))!!
        assertTrue(s.horizontalM < 30)
        assertEquals(7.0, s.groundDiffM!!, 1e-9)
        assertTrue(s.needsDecision)
        assertTrue(TakeoffCheck.message(s).contains("23 ft higher"))
        assertEquals(-7.0, s.offsetM, 1e-9)
        // 4 m is inside the tolerance
        val s4 = TakeoffCheck.shift(mission, flying(home, home, 0.0), ground(mapOf(home to 796.0)))!!
        assertFalse(s4.needsDecision)
        assertTrue(TakeoffCheck.heightWords(s4).contains("13 ft lower"))
    }

    @Test fun beforeTakeoffTheDronesOwnPositionIsUsed() {
        val pos = at(50.0, 0.0)
        val s = TakeoffCheck.shift(mission, onGround(pos), ground(emptyMap()))!!
        assertEquals(TakeoffRef.DRONE, s.ref)
        assertTrue(s.needsDecision)
        // flying with no home point and no reference: can't be checked, and legs are refused
        assertNull(TakeoffCheck.shift(mission, Telemetry(connected = true, flying = true, position = pos, heightM = 20.0), ground(emptyMap())))
        assertNotNull(TakeoffCheck.block(null, TakeoffState()))
    }

    @Test fun unknownGroundChecksDistanceOnly() {
        val m = mission.copy(takeoff = mission.takeoff.copy(groundM = null))
        val home = at(5.0, 0.0)
        val s = TakeoffCheck.shift(m, flying(home, home, 0.0), ground(mapOf(home to 850.0)))!!
        assertNull(s.groundDiffM)
        assertFalse(s.needsDecision)
        assertEquals(0.0, s.offsetM, 0.0)
        val far = TakeoffCheck.shift(m, flying(at(60.0, 0.0), at(60.0, 0.0), 0.0), ground(emptyMap()))!!
        assertTrue(TakeoffCheck.message(far).contains("ground height difference unknown"))
        assertTrue(TakeoffCheck.overrideWarning(far).contains("unknown amount"))
    }

    @Test fun overrideLiftsOnlyTheTakeoffCheck() {
        val home = at(40.0, 0.0)
        val s = TakeoffCheck.shift(mission, flying(home, home, 0.0), ground(mapOf(home to 810.0)))!!
        val st = TakeoffCheck.decide(TakeoffChoice.OVERRIDE, s)
        assertNull(TakeoffCheck.block(s, st))
        // heights as planned
        assertEquals(0.0, TakeoffCheck.offsetM(st, s), 0.0)
        assertTrue(TakeoffCheck.overrideWarning(s).contains("33 ft (10 m)"))
        assertTrue(TakeoffCheck.logLine(st, s).contains("overridden"))
        for (lock in listOf("only the takeoff check", "off by default", "arming hold", "5-second warning", "stick-touch stop", "weak-link lockout",
            "Land first", "16 ft floor", "400 ft ceiling", "7 mph", "1 m/s", "30°/s", "328 ft (100 m)", "never sent, on a real drone"))
            assertTrue(lock, TakeoffCheck.OVERRIDE_SCOPE.contains(lock))
    }

    @Test fun overrideNeverLiftsALegLock() {
        // the route block is only ever one more refusal: with it cleared, the supervisor's own review still refuses a leg above 400 ft
        val home = at(40.0, 0.0)
        val m = mission.copy(route = mission.route.mapIndexed { i, w -> if (i == 1) w.copy(altM = 125.0) else w })
        val plan = MissionRoute.plan(m, 0.0)
        val spot = plan.spots[1]
        val t = flying(home, plan.spots[0].position, 42.0)
        val spec = LegSpec(1, "2", spot.position, spot.heightM, t.position!!, 42.0, 1)
        val problems = LegSupervisor.review(spec, spot, FlightEnvelope.of(plan.area, plan.spots.map { it.position }), t, requireTerrain = false)
        assertTrue(problems.toString(), problems.contains("The spot is above 400 ft."))
    }

    @Test fun flyToFirstSpotRefusesLegsUntilHeldThere() {
        val home = at(40.0, 0.0)
        val g = ground(mapOf(home to 810.0))   // 10 m higher than planned: spot heights drop by 10 m
        val s0 = TakeoffCheck.shift(mission, flying(home, home, 0.0), g)!!
        var st = TakeoffCheck.decide(TakeoffChoice.FLY_TO_FIRST, s0)
        assertEquals(-10.0, TakeoffCheck.offsetM(st, s0), 1e-9)
        assertNotNull(TakeoffCheck.block(s0, st))
        val spot1 = mission.route[0]
        val target = spot1.altM - 10.0   // 32 m above the real takeoff
        // far away: still refused
        var t = flying(home, home, 20.0)
        st = TakeoffCheck.update(st, mission, TakeoffCheck.shift(mission, t, g), t, 0)
        assertFalse(st.confirmed)
        val guide = TakeoffCheck.firstSpot(mission, TakeoffCheck.offsetM(st, s0), t)!!
        assertEquals(Geo.distanceM(home, spot1.position), guide.horizontalM, 1e-6)
        assertEquals(20.0 - target, guide.heightErrorM, 1e-6)
        assertFalse(guide.within)
        // 4 m away but 4 m too high: still refused
        t = flying(home, Geo.destination(spot1.position, 90.0, 4.0), target + 4.0)
        st = TakeoffCheck.update(st, mission, TakeoffCheck.shift(mission, t, g), t, 1_000)
        assertFalse(st.confirmed); assertNull(st.withinSinceMs)
        // within 4 m across and 2 m up: must be held 2 s
        t = flying(home, Geo.destination(spot1.position, 90.0, 4.0), target + 2.0)
        st = TakeoffCheck.update(st, mission, TakeoffCheck.shift(mission, t, g), t, 2_000)
        assertFalse(st.confirmed); assertEquals(2_000L, st.withinSinceMs)
        st = TakeoffCheck.update(st, mission, TakeoffCheck.shift(mission, t, g), t, 3_500)
        assertFalse(st.confirmed)
        assertNotNull(TakeoffCheck.block(s0, st))
        st = TakeoffCheck.update(st, mission, TakeoffCheck.shift(mission, t, g), t, 4_000)
        assertTrue(st.confirmed)
        assertEquals(-10.0, st.offsetM, 1e-9)
        assertNull(TakeoffCheck.block(s0, st))
        assertTrue(TakeoffCheck.logLine(st, s0).contains("down 33 ft"))
        // confirmed stays confirmed
        val later = TakeoffCheck.update(st, mission, s0, flying(home, home, 50.0), 9_000)
        assertSame(st, later)
    }

    @Test fun leavingTheSpotBeforeTheHoldStartsOver() {
        val home = at(40.0, 0.0)
        val g = ground(mapOf(home to 800.0))
        val s0 = TakeoffCheck.shift(mission, flying(home, home, 0.0), g)!!
        var st = TakeoffCheck.decide(TakeoffChoice.FLY_TO_FIRST, s0)
        val spot1 = mission.route[0]
        val on = flying(home, spot1.position, spot1.altM)
        st = TakeoffCheck.update(st, mission, s0, on, 0)
        st = TakeoffCheck.update(st, mission, s0, flying(home, home, spot1.altM), 1_500)
        assertNull(st.withinSinceMs)
        st = TakeoffCheck.update(st, mission, s0, on, 2_000)
        st = TakeoffCheck.update(st, mission, s0, on, 3_000)
        assertFalse(st.confirmed)
        // on the ground it never confirms, even in the right place
        val grounded = TakeoffCheck.update(TakeoffCheck.decide(TakeoffChoice.FLY_TO_FIRST, s0), mission, s0, Telemetry(connected = true, position = spot1.position, heightM = spot1.altM), 0)
        assertNull(grounded.withinSinceMs)
    }

    @Test fun aChoiceIsAskedAgainIfTheTakeoffMoves() {
        val a = at(40.0, 0.0)
        val s = TakeoffCheck.shift(mission, onGround(a), ground(emptyMap()))!!
        val st = TakeoffCheck.decide(TakeoffChoice.OVERRIDE, s)
        val b = at(40.0, 15.0)
        val moved = TakeoffCheck.shift(mission, onGround(b), ground(emptyMap()))!!
        assertEquals(TakeoffState(), TakeoffCheck.update(st, mission, moved, onGround(b), 0))
        // a small move keeps it
        val c = at(43.0, 0.0)
        assertEquals(st, TakeoffCheck.update(st, mission, TakeoffCheck.shift(mission, onGround(c), ground(emptyMap())), onGround(c), 0))
    }

    @Test fun rebasingKeepsHeightsRightAboveTheGround() {
        val home = at(40.0, 0.0)
        val homeGround = 810.0
        val s = TakeoffCheck.shift(mission, flying(home, home, 0.0), ground(mapOf(home to homeGround)))!!
        val re = TakeoffCheck.rebase(mission, s.offsetM)
        for ((a, b) in mission.route.zip(re.route)) {
            // height above the real takeoff = ground under the spot - ground at the real takeoff + height above ground
            assertEquals(b.groundM!! - homeGround + b.aglM!!, b.altM, 1e-6)
            assertEquals(a.altM - 10.0, b.altM, 1e-6)
        }
        // the guided route gets the same heights
        val plan = MissionRoute.plan(mission, s.offsetM)
        assertEquals(re.route.map { it.altM }, plan.spots.map { it.heightM })
        assertSame(mission, TakeoffCheck.rebase(mission, 0.0))
    }

    @Test fun theRouteBlockStopsALegAtTheSupervisor() {
        val home = LatLon(38.9071, -120.8388)
        val t = Telemetry(connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
            flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90)
        val tgt = Geo.destination(home, 0.0, 20.0)
        val area = listOf(Geo.fromEastNorth(home, -60.0, -60.0), Geo.fromEastNorth(home, 60.0, -60.0), Geo.fromEastNorth(home, 60.0, 60.0), Geo.fromEastNorth(home, -60.0, 60.0))
        val spot = ScanSpot(0, ScanPass.WAYPOINT, 0, tgt, 30.0, 30.0, 0.0, -45.0, true)
        val ok = StickInput(t, pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER, planRevision = 1, spot = spot, envelope = FlightEnvelope(area, 0.0))
        val leg = Motion.Leg(LegSpec(0, "1", tgt, 30.0, home, 30.0, 1))
        val g = AutoStickGuard().apply { turnOn(); assertNull(arm(0, ok)) }
        assertNull(g.startBlock(leg, ok))
        val blocked = ok.copy(routeBlock = "Fly to the mission's first spot by hand first.")
        assertEquals("Fly to the mission's first spot by hand first.", g.startBlock(leg, blocked))
        assertEquals("Fly to the mission's first spot by hand first.", g.start(leg, 0, blocked))
        assertEquals(Authority.ARMED, g.auth)
    }

    // review of the Dec 30 merges: under a power line, the clearance below the wire hangs on the takeoff's ground height
    private val underWire = mission.copy(powerLines = listOf(MissionPowerLine("l", "Line", listOf(at(-40.0, 40.0), at(40.0, 40.0)), 12.0, "tower", 9.0, "manual",
        listOf(PowerLineCrossing(at(0.0, 40.0), 0, 1, 804.0, 816.0, 813.0, PowerLinePlan.UNDER, 808.0, 5.0, true)))))

    @Test fun underAWireASmallGroundDifferenceNeedsADecisionAndCantBeOverridden() {
        val home = at(5.0, 0.0)
        val small = TakeoffCheck.shift(underWire, flying(home, home, 0.0), ground(mapOf(home to 802.5)))!!
        assertTrue(small.underWire)
        assertTrue(small.needsDecision)
        assertFalse(TakeoffCheck.shift(mission, flying(home, home, 0.0), ground(mapOf(home to 802.5)))!!.needsDecision)
        assertFalse(TakeoffCheck.shift(underWire, flying(home, home, 0.0), ground(mapOf(home to 800.5)))!!.needsDecision)
        // an unknown ground height can't be corrected by flying to the first spot, so it doesn't ask (as before)
        assertFalse(TakeoffCheck.shift(underWire, onGround(home), { null })!!.needsDecision)
        assertEquals(TakeoffCheck.UNDER_WIRE_NO_OVERRIDE, TakeoffCheck.block(small, TakeoffCheck.decide(TakeoffChoice.OVERRIDE, small)))
        // flying to the first spot by hand still works, with heights moved by the ground difference
        val a = TakeoffCheck.decide(TakeoffChoice.FLY_TO_FIRST, small)
        assertEquals(-2.5, a.offsetM, 1e-9)
    }
}
