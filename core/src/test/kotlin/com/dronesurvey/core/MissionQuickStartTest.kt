package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** One-tap mission start: the transit height, the approach's shape and review, a whole approach on the demo drone, and the no-second-warning next leg. */
class MissionQuickStartTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)
    private fun spot(i: Int, p: LatLon, h: Double) = ScanSpot(i, ScanPass.NADIR, 0, p, h, h, 0.0, -90.0, true)

    private val flying = Telemetry(
        connected = true, stateFresh = true, position = at(0.0, 0.0), heightM = 10.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
        flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 90, uplinkPct = 90, downlinkPct = 90, model = DroneModel.MAVIC_AIR_2,
    )

    @Test fun transitIsTheHighestOfDroneSafeStartAndRouteNeverPast400ft() {
        assertEquals(45.0, MissionQuickStart.transitHeightM(listOf(20.0, 45.0, 30.0), 35.0, 10.0), 0.0)
        assertEquals(60.0, MissionQuickStart.transitHeightM(listOf(20.0), 35.0, 60.0), 0.0)
        assertEquals(AutoStickGuard.MAX_HEIGHT_M, MissionQuickStart.transitHeightM(listOf(200.0), null, 0.0), 0.0)
    }

    @Test fun approachClimbsCrossesAndComesDownOntoTheStart() {
        val s = spot(0, at(0.0, 200.0), 25.0)
        val r = MissionQuickStart.approach(s, at(0.0, 0.0), 10.0, 40.0, 1, 10.0)
        assertEquals(listOf(MissionQuickStart.NOT_A_SPOT, MissionQuickStart.NOT_A_SPOT, 0), r.spots)
        assertEquals(listOf(10.0, 40.0, 40.0, 25.0), r.heights)
        assertEquals(0, r.stopSpot)
        // already high enough and over the start height: straight across
        val flat = MissionQuickStart.approach(spot(0, at(0.0, 200.0), 40.0), at(0.0, 0.0), 40.0, 40.0, 1, 10.0)
        assertEquals(listOf(MissionQuickStart.NOT_A_SPOT, 0), flat.spots)
        assertEquals(listOf(40.0, 40.0, 40.0), flat.heights)
        // already over the start: just comes down onto it
        val over = MissionQuickStart.approach(spot(0, at(0.0, 0.5), 20.0), at(0.0, 0.0), 30.0, 30.0, 1, 10.0)
        assertEquals(0, over.stopSpot)
        assertTrue(over.spots.size >= 2)
        // the stop before going down over the start, and the climb corner, are taken at a standstill
        assertEquals(0.0, RouteRun.cornerMs(r, 2), 0.0)
    }

    @Test fun reviewTakesInThePathFromOutsideTheMissionsBoundary() {
        val area = listOf(at(-20.0, 180.0), at(20.0, 180.0), at(20.0, 260.0), at(-20.0, 260.0))
        val base = FlightEnvelope(area, 10.0)
        val s = spot(0, at(0.0, 200.0), 25.0)
        val r = MissionQuickStart.approach(s, at(0.0, 0.0), 10.0, 40.0, 1, 10.0)
        assertTrue(RouteRun.review(r, base, flying, false).any { it.contains("outside") })
        assertEquals(emptyList<String>(), RouteRun.review(r, MissionQuickStart.envelope(base, r), flying, false))
    }

    @Test fun cardNumbersAndBlockers() {
        val spots = listOf(spot(0, at(0.0, 200.0), 25.0), spot(1, at(40.0, 200.0), 30.0))
        val p = MissionQuickStart.plan(spots, 0, 35.0, flying, missionTimeS = 120.0, topMs = 10.0)
        assertEquals(emptyList<String>(), p.blockers)
        assertEquals(200.0, p.distanceM, 0.5)
        assertEquals(35.0, p.transitHeightM, 0.0)
        assertTrue(p.approachTimeS > 20.0)
        assertNotNull(p.batteryNeedPct)
        // on the ground the take-off is counted; too far is refused
        val landed = MissionQuickStart.plan(spots, 0, 35.0, flying.copy(flying = false, heightM = 0.0), 120.0, 10.0)
        assertTrue(landed.totalTimeS > p.totalTimeS)
        val far = MissionQuickStart.plan(listOf(spot(0, at(0.0, 1500.0), 25.0)), 0, null, flying, 60.0, 10.0)
        assertTrue(far.blockers.any { it.contains("away") })
        // a low battery is a caution, not a stop
        val low = MissionQuickStart.plan(spots, 0, 35.0, flying.copy(batteryPct = 40), 120.0, 10.0)
        assertTrue(low.cautions.any { it.contains("35%") })
    }

    @Test fun demoDroneFliesTheWholeApproachAndStopsOnTheStart() {
        val sim = DemoSim(home)
        assertNull(sim.setVirtualSticks(true))
        sim.holdHere()
        repeat(5) { sim.step(0.1) }
        val t0 = sim.telemetry()
        val start = spot(0, Geo.destination(t0.position!!, 60.0, 150.0), t0.heightM!! + 5.0)
        val run = MissionQuickStart.approach(start, t0.position!!, t0.heightM!!, t0.heightM!! + 20.0, 1, 8.0)
        val leg = LegSupervisor.specFor(run, 8.0).copy(approach = true)
        val pr = LegSupervisor.Progress().also { it.reset(0, Double.MAX_VALUE) }
        var ms = 0L
        var peak = 0.0
        var arrived = false
        while (ms < 240_000 && !arrived) {
            val t = sim.telemetry()
            val s = LegSupervisor.step(leg, t, ms, 0, pr)
            assertNull("fault at ${ms / 1000} s: ${s.fault}", s.fault)
            assertTrue("no waypoint is passed on the way: ${s.passedSpots}", s.passedSpots.isEmpty())
            peak = maxOf(peak, t.heightM!!)
            // nothing goes across until the drone has most of its climb
            if (Geo.distanceM(t.position!!, t0.position!!) > 8.0 && Geo.distanceM(t.position!!, start.position) > 8.0) assertTrue("crossing low at ${t.heightM}", t.heightM!! > t0.heightM!! + 15.0)
            if (s.arrive) arrived = true
            sim.sendSticks(s.command.clamped(StickCommand.CEILING_MS))
            sim.step(0.1); ms += 100
        }
        assertTrue("didn't arrive", arrived)
        val end = sim.telemetry()
        assertTrue(Geo.distanceM(end.position!!, start.position) <= LegSupervisor.ARRIVE_M + 0.5)
        assertTrue(abs(end.heightM!! - start.heightM) <= LegSupervisor.ARRIVE_HEIGHT_M)
        assertTrue("climbed to transit: $peak", peak >= t0.heightM!! + 18.0)
    }

    @Test fun nextLegStartsWithoutASecondWarningButOnlyAfterACapture() {
        val here = at(0.0, 0.0)
        val tgt = at(0.0, 25.0)
        val env = FlightEnvelope(listOf(at(-30.0, -30.0), at(30.0, -30.0), at(30.0, 60.0), at(-30.0, 60.0)), 5.0)
        val ok = StickInput(flying.copy(position = here, heightM = 30.0), pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER,
            planRevision = 1, spot = spot(1, tgt, 30.0), envelope = env)
        val leg = Motion.Leg(LegSpec(1, "2", tgt, 30.0, here, 30.0, 1))
        val g = AutoStickGuard().apply { turnOn() }
        // not from Not armed: a mission's first leg always has the hold and the 5-second warning
        assertEquals("The last leg hasn't finished.", g.continueLeg(leg, 0, ok))
        // a lockout stays a lockout
        assertNull(g.arm(0, ok)); assertNull(g.start(leg, 0, ok)); g.stop(100)
        assertTrue(g.continueLeg(leg, 200, ok) != null)
    }

    @Test fun afterACapturedLegTheNextOneGoesStraightToEnabling() {
        val sim = DemoSim(home)
        sim.holdHere()
        repeat(5) { sim.step(0.1) }
        val p0 = sim.telemetry().position!!
        val h0 = sim.telemetry().heightM!!
        val a = spot(0, Geo.destination(p0, 0.0, 20.0), h0)
        val b = spot(1, Geo.destination(p0, 0.0, 40.0), h0)
        val env = FlightEnvelope.of(listOf(Geo.destination(p0, 225.0, 30.0), Geo.destination(p0, 135.0, 30.0), Geo.destination(p0, 45.0, 80.0), Geo.destination(p0, 315.0, 80.0)), listOf(a.position, b.position))
        var target = a
        fun inp(done: Set<Int>) = StickInput(sim.telemetry().copy(batteryPct = 45), pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER,
            planRevision = 1, spot = target, envelope = env, spotsDone = done)
        val g = AutoStickGuard().apply { turnOn() }
        val t = sim.telemetry()
        assertNull(g.arm(0, inp(emptySet()).copy(t = t.copy(batteryPct = 90))))
        assertNull(g.start(Motion.Leg(LegSpec(0, "1", a.position, a.heightM, t.position!!, t.heightM!!, 1)), 0, inp(emptySet())))
        var now = 0L; var vsOn = false
        val done = HashSet<Int>()
        fun fly(until: () -> Boolean) {
            while (now < 120_000 && !until() && !g.auth.latched) {
                val o = g.tick(inp(done), now)
                if (o.virtualSticks && !vsOn) { assertNull(sim.setVirtualSticks(true)); vsOn = true; g.enableVerified(now) }
                else if (!o.virtualSticks && vsOn) { sim.setVirtualSticks(false); vsOn = false; g.offVerified(now) }
                o.send?.let { if (vsOn) { assertNull(sim.sendSticks(it)); g.sendAcked() } }
                sim.step(0.1); now += 100
            }
        }
        fly { g.auth == Authority.ARRIVED }
        assertEquals(g.reason ?: "", Authority.ARRIVED, g.auth)
        done += 0
        fly { g.auth == Authority.CAPTURED }
        // battery 45 %: too low to arm by hand, still above the 35 % stop, so the mission carries on
        target = b
        val t2 = sim.telemetry()
        assertNull(g.continueLeg(Motion.Leg(LegSpec(1, "2", b.position, b.heightM, t2.position!!, t2.heightM!!, 1)), now, inp(done)))
        assertEquals(Authority.WARN, g.auth)
        assertEquals(0, g.countdownLeftSec(now))
        g.tick(inp(done), now + 100)
        assertEquals("no second 5-second warning", Authority.ENABLING, g.auth)
    }

    /** A demo drone at the end of its first leg: [g] in ARRIVED, then CAPTURED once spot 0 is in [done]. */
    private inner class BetweenLegs {
        val sim = DemoSim(home).apply { holdHere(); repeat(5) { step(0.1) } }
        private val p0 = sim.telemetry().position!!
        private val h0 = sim.telemetry().heightM!!
        private val a = spot(0, Geo.destination(p0, 0.0, 20.0), h0)
        private val b = spot(1, Geo.destination(p0, 0.0, 40.0), h0)
        private val env = FlightEnvelope.of(listOf(Geo.destination(p0, 225.0, 30.0), Geo.destination(p0, 135.0, 30.0), Geo.destination(p0, 45.0, 80.0), Geo.destination(p0, 315.0, 80.0)), listOf(a.position, b.position))
        private var target = a
        private var vsOn = false
        val done = HashSet<Int>()
        val g = AutoStickGuard().apply { turnOn() }
        var now = 0L

        fun inp() = StickInput(sim.telemetry().copy(batteryPct = 90), pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER,
            planRevision = 1, spot = target, envelope = env, spotsDone = done.toSet())
        fun tick(i: StickInput = inp()) {
            val o = g.tick(i, now)
            if (o.virtualSticks && !vsOn) { assertNull(sim.setVirtualSticks(true)); vsOn = true; g.enableVerified(now) }
            else if (!o.virtualSticks && vsOn) { sim.setVirtualSticks(false); vsOn = false; g.offVerified(now) }
            o.send?.let { if (vsOn) { assertNull(sim.sendSticks(it)); g.sendAcked() } }
            sim.step(0.1); now += 100
        }
        private fun legTo(s: ScanSpot): Motion.Leg { val t = sim.telemetry(); return Motion.Leg(LegSpec(s.index, "${s.index + 1}", s.position, s.heightM, t.position!!, t.heightM!!, 1)) }
        fun next(): String? { target = b; return g.continueLeg(legTo(b), now, inp()) }
        fun byHand(): String? { target = b; return g.arm(now, inp()) ?: g.start(legTo(b), now, inp()) }

        init {
            assertNull(g.arm(0, inp())); assertNull(g.start(legTo(a), 0, inp()))
            while (now < 120_000 && g.auth != Authority.ARRIVED && !g.auth.latched) tick()
            assertEquals(g.reason ?: "", Authority.ARRIVED, g.auth)
        }
        fun capture() { done += 0; tick(); assertEquals(Authority.CAPTURED, g.auth) }
    }

    private val touches: Map<String, (StickInput) -> StickInput> = mapOf(
        "a stick pulse between two ticks, centred again" to { i -> i.copy(edges = PilotEdges(stickMoved = true)) },
        "a stick held over" to { i -> i.copy(pilot = PilotInput(StickPositions(rightY = 0.6))) },
        "pause" to { i -> i.copy(edges = PilotEdges(pause = true)) },
        "return home" to { i -> i.copy(edges = PilotEdges(goHome = true)) },
        "the mode switch" to { i -> i.copy(edges = PilotEdges(switchChanged = true)) },
        "sticks never seen on this link" to { i -> i.copy(sticksSeen = false) },
        "no stick reports" to { i -> i.copy(pilot = PilotInput(null)) },
        "no stick report on this link yet" to { i -> i.copy(pilotAgeMs = null) },
    )

    /** The pilot takes over at a photo stop for one tick and lets go: the mission must never take the drone back. */
    @Test fun anyPilotTouchBetweenLegsEndsTheMissionForGood() {
        for ((what, touch) in touches) for (captured in listOf(false, true)) {
            val r = BetweenLegs()
            val at = "$what, ${if (captured) "captured" else "arrived"}"
            if (captured) r.capture()
            r.tick(touch(r.inp()))
            assertTrue("$at: no lockout for it", !r.g.auth.latched)
            if (!captured) r.capture()
            // hands off again, all checks fine, right away and half a minute later
            repeat(3) { r.tick(); assertNotNull("$at: the next leg started by itself", r.next()) }
            repeat(300) { r.tick() }
            assertNotNull("$at: the next leg started by itself later", r.next())
            assertEquals(at, Authority.CAPTURED, r.g.auth)
        }
    }

    /** The same rule before the first leg, while the drone takes off and gets ready (the controller asks it on each tick). */
    @Test fun aTouchBeforeTheFirstLegCountsToo() {
        val idle = StickInput(flying, pilot = PilotInput(StickPositions.CENTRE))
        assertNull(MissionQuickStart.takenOver(idle))
        assertNotNull("the whole link gone quiet", MissionQuickStart.takenOver(idle.copy(stateAgeMs = 1_500)))
        assertNull("the Air 2's remote reports only a change: 90 s old with hands off", MissionQuickStart.takenOver(idle.copy(pilotAgeMs = 90_000)))
        assertNull("a centred stick's jitter isn't a touch", MissionQuickStart.takenOver(idle.copy(pilot = PilotInput(StickPositions(rightX = 0.03)))))
        for ((what, touch) in touches) assertNotNull(what, MissionQuickStart.takenOver(touch(idle)))
        assertEquals("You moved the sticks.", MissionQuickStart.takenOver(idle.copy(edges = PilotEdges(stickMoved = true))))
    }

    @Test fun untouchedTheMissionStillCarriesOn() {
        val r = BetweenLegs()
        repeat(20) { r.tick() }
        r.capture()
        repeat(20) { r.tick() }
        assertNull(r.next())
        r.tick()
        assertTrue("the next leg got under way: ${r.g.auth}", r.g.auth.motionCapable)
    }

    /** By hand the pilot may fly between legs: the next leg needs its own arm, hold and warning, and nothing else changes. */
    @Test fun byHandLegsDontMindTheSticksBetweenThem() {
        for ((what, touch) in touches) {
            val r = BetweenLegs()
            r.tick(touch(r.inp()))
            assertEquals(what, Authority.ARRIVED, r.g.auth)
            r.capture()
            r.tick(touch(r.inp()))
            assertEquals(what, Authority.CAPTURED, r.g.auth)
            r.tick()
            assertNull(what, r.byHand())
            assertEquals(what, Authority.WARN, r.g.auth)
            assertEquals(what, 5, r.g.countdownLeftSec(r.now))
        }
    }

    @Test fun approachIgnoresTheTakeoffCheckButNothingElse() {
        val here = at(0.0, 0.0)
        val s = spot(0, at(0.0, 120.0), 30.0)
        val run = MissionQuickStart.approach(s, here, 30.0, 30.0, 1, 8.0)
        val spec = LegSupervisor.specFor(run, 8.0)
        val area = listOf(at(-20.0, 100.0), at(20.0, 100.0), at(20.0, 160.0), at(-20.0, 160.0))
        val ok = StickInput(flying.copy(position = here, heightM = 30.0), pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER,
            planRevision = 1, spot = s, envelope = FlightEnvelope(area, 10.0), routeBlock = "Fly to the first spot by hand first.")
        val g = AutoStickGuard().apply { turnOn(); assertNull(arm(0, ok)) }
        // an ordinary leg: refused by the takeoff check
        assertEquals("Fly to the first spot by hand first.", g.startBlock(Motion.Leg(spec), ok))
        // the approach: allowed (its own path is inside its widened boundary)
        assertNull(g.startBlock(Motion.Leg(spec.copy(approach = true)), ok))
        // ...but a touched stick still refuses it
        assertTrue(g.startBlock(Motion.Leg(spec.copy(approach = true)), ok.copy(pilot = PilotInput(StickPositions(0.0, 0.5, 0.0, 0.0)))) != null)
    }
}
