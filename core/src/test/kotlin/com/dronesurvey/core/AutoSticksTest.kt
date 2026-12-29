package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automated sticks (feature fork): the pilot's rules from Dec 24 and Astra pack 05's supervisor (state contract, review
 * findings, test matrix A/B/C), as tests with fake time. Nothing here talks to a drone.
 */
class AutoSticksTest {
    private val home = LatLon(38.9071, -120.8388)
    private val flyingT = Telemetry(
        connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
        flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90,
    )
    private val ok = StickInput(flyingT, pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER)
    private val fwd = Motion.AxisCheck(TestMoves.all.first { it.id == "fwd" })

    private fun armed(): AutoStickGuard = AutoStickGuard().apply { turnOn(); assertNull(arm(0, ok)) }

    private fun AutoStickGuard.run(from: Long, to: Long, input: (Long) -> StickInput = { ok }): List<Pair<Long, StickOutput>> =
        (from..to step 100).map { it to tick(input(it), it) }

    /** Through the warning and the enable confirmation into the neutral interval, then TRACK at 5.4 s. */
    private fun AutoStickGuard.toTrack(m: Motion = fwd, i: StickInput = ok) {
        assertNull(start(m, 0, i))
        run(0, 4_900) { i }
        tick(i, 5_000); assertEquals(Authority.ENABLING, auth)
        enableVerified(5_100); assertEquals(Authority.NEUTRAL, auth)
        tick(i, 5_200); sendAcked(); tick(i, 5_300); sendAcked()
        tick(i, 5_400); assertEquals(Authority.TRACK, auth)
    }

    // ---------------- off, arming, latches ----------------

    @Test fun offByDefaultAndNothingSent() {
        val g = AutoStickGuard()
        assertEquals(Authority.OFF, g.auth)
        assertNotNull(g.arm(0, ok))
        assertTrue(g.run(0, 2_000).all { !it.second.virtualSticks && it.second.send == null })
    }

    @Test fun armingNeedsEveryIndependentCheck() {
        val g = AutoStickGuard().apply { turnOn() }
        val cases = mapOf(
            "must be flying" to ok.copy(t = flyingT.copy(flying = false)),
            "steady link" to ok.copy(t = flyingT.copy(uplinkPct = 60)),
            "A02 one direction missing" to ok.copy(t = flyingT.copy(downlinkPct = null, uplinkPct = 95)),
            "fail-safe read" to ok.copy(failSafe = FailSafe.UNKNOWN),
            "fail-safe read lately" to ok.copy(failSafeAgeMs = 60_000),
            "battery" to ok.copy(t = flyingT.copy(batteryPct = 45)),
            "height" to ok.copy(t = flyingT.copy(heightM = 3.0)),
            "GPS" to ok.copy(t = flyingT.copy(gpsLevel = 3)),
            "A03 no remote sticks" to ok.copy(pilot = PilotInput(sticks = null), pilotAgeMs = null),
            "A03 late remote sticks" to ok.copy(pilotAgeMs = 2_000),
            "hands off" to ok.copy(pilot = PilotInput(StickPositions(rightY = 0.5))),
            "flight controller stale" to ok.copy(stateAgeMs = 1_500),
            "virtual sticks not read back off" to ok.copy(offVerifiedAgeMs = null),
            "returning home" to ok.copy(t = flyingT.copy(goingHome = true)),
            "not supported" to ok.copy(supported = false),
            "real flight" to ok.copy(real = true),
        )
        for ((name, bad) in cases) assertNotNull(name, g.armBlock(bad))
        assertNull(g.armBlock(ok))
        assertNull("DJI simulator on a real drone", g.armBlock(ok.copy(real = true, t = flyingT.copy(simulatorActive = true))))
    }

    @Test fun legsNeverDriveARealDrone() {
        val g = AutoStickGuard().apply { turnOn() }
        val sim = ok.copy(real = true, t = flyingT.copy(simulatorActive = true))
        assertNull(g.arm(0, sim))
        val spec = LegSpec(0, "1", Geo.destination(home, 0.0, 20.0), 30.0, home, 30.0, planRevision = 7)
        val leg = Motion.Leg(spec)
        val ready = sim.copy(planRevision = 7, spot = spotAt(spec.target, 30.0, known = false), envelope = FlightEnvelope(square(home, 60.0), 0.0))
        assertNotNull("off by default, simulator or not", g.startBlock(leg, ready))
        assertNull("switched on, in DJI's simulator", g.startBlock(leg, ready.copy(simLegs = true)))
        assertNotNull("switched on, in the air", g.startBlock(leg, ready.copy(simLegs = true, t = flyingT)))
        assertNull("axis checks run in DJI's simulator", g.startBlock(fwd, sim))
        // the simulator stopping mid-leg ends the run and locks
        g.toTrack(leg, ready.copy(simLegs = true))
        g.tick(ready.copy(simLegs = true, t = flyingT), 6_600)
        assertEquals(Authority.LOCKED, g.also { it.offVerified(6_700) }.auth)
        assertEquals("DJI's simulator stopped.", g.reason)
    }

    @Test fun offNeverClearsALatchA06() {
        val g = armed()
        g.toTrack()
        g.tick(ok.copy(t = flyingT.copy(connected = false)), 6_000)
        assertEquals(Authority.LAND_FIRST, g.auth)
        g.turnOff(6_100); g.turnOn()
        assertEquals(Authority.LAND_FIRST, g.auth)
        assertNotNull(g.arm(6_200, ok))
    }

    @Test fun restartWithAnOpenRunLandsFirstA01C08() {
        val g = AutoStickGuard(); g.restore(null, motionWasOpen = true, why = null)
        assertEquals(Authority.LAND_FIRST, g.auth)
        g.turnOn(); assertNotNull(g.arm(0, ok))
        val g2 = AutoStickGuard(); g2.restore(Authority.UNKNOWN, motionWasOpen = false, why = "x")
        assertEquals("an unknown authority saved before a restart becomes land-first", Authority.LAND_FIRST, g2.auth)
        val g3 = AutoStickGuard(); g3.restore(Authority.LOCKED, motionWasOpen = false, why = "x")
        assertEquals(Authority.LOCKED, g3.auth)
    }

    // ---------------- one run, start to finish ----------------

    @Test fun axisCheckRunsThroughEveryVerifiedStep() {
        val g = armed()
        assertNull(g.start(fwd, 1_000, ok))
        // the 5-second warning: virtual sticks off, nothing sent, the preview shows the move
        assertTrue(g.run(1_000, 5_900).all { !it.second.virtualSticks && it.second.send == null })
        assertEquals(fwd.move.command, g.preview())
        assertEquals(1, g.countdownLeftSec(5_900))
        // virtual sticks asked for, still nothing sent until confirmed
        val en = g.tick(ok, 6_000)
        assertTrue(en.virtualSticks); assertNull(en.send); assertEquals(Authority.ENABLING, g.auth)
        g.enableVerified(6_100)
        // neutral interval: zeros only, until 200 ms and two answered zeros
        assertEquals(StickCommand.ZERO, g.tick(ok, 6_150).send); g.sendAcked()
        g.tick(ok, 6_250); assertEquals(Authority.NEUTRAL, g.auth); g.sendAcked()
        g.tick(ok, 6_350); assertEquals(Authority.TRACK, g.auth)
        assertEquals(fwd.move.command, g.tick(ok, 6_450).send)
        // 2 s move, then braking with zeros
        g.tick(ok, 8_400); assertEquals(Authority.BRAKE, g.auth)
        assertEquals(StickCommand.ZERO, g.tick(ok, 8_500).send)
        // settled (slower than 0.3 m/s for 1.5 s): release, virtual sticks off, nothing sent
        g.run(8_600, 10_000)
        assertEquals(Authority.RELEASE, g.auth)
        val rel = g.tick(ok, 10_100); assertFalse(rel.virtualSticks); assertNull(rel.send)
        // release counts only when read back off
        g.offVerified(10_200); assertEquals(Authority.ARRIVED, g.auth)
        g.tick(ok, 10_300)
        assertEquals("each axis check is its own authorisation", Authority.DISARMED, g.auth)
    }

    @Test fun stopDuringTheWarningSendsNothingB02() {
        val g = armed()
        g.start(fwd, 0, ok)
        val e = g.epoch
        g.tick(ok, 4_900)
        g.stop(4_950)
        assertEquals(Authority.DISARMED, g.auth)
        assertEquals("Canceled. No motion submitted.", g.note)
        assertNotEquals(e, g.epoch)
        assertTrue(g.run(5_000, 7_000).all { !it.second.virtualSticks && it.second.send == null })
    }

    @Test fun lateEnableSuccessAfterStopNeverTracksB03() {
        val g = armed()
        g.start(fwd, 0, ok); g.run(0, 5_000)
        assertEquals(Authority.ENABLING, g.auth)
        g.stop(5_050); assertEquals(Authority.CANCELING, g.auth)
        g.enableVerified(5_100)
        assertEquals(Authority.UNKNOWN, g.auth)
        assertTrue(g.run(5_200, 6_000).all { it.second.send == null && !it.second.virtualSticks })
        g.offVerified(6_100); assertEquals(Authority.LOCKED, g.auth)
    }

    @Test fun stopMidMoveReleasesThenLocks() {
        val g = armed(); g.toTrack()
        val e = g.epoch
        g.stop(6_000)
        assertEquals(Authority.CANCELING, g.auth)
        assertNotEquals("outputs from the run are obsolete", e, g.epoch)
        val o = g.tick(ok, 6_100); assertFalse(o.virtualSticks); assertNull(o.send)
        assertTrue(g.note!!.contains("not confirmed"))
        g.offVerified(6_200); assertEquals(Authority.LOCKED, g.auth)
        // clearing needs a fresh off readback and a separate press
        assertNotNull(g.clearLock(6_300, ok.copy(offVerifiedAgeMs = null)))
        assertNull(g.clearLock(6_400, ok))
        assertEquals(Authority.DISARMED, g.auth)
    }

    // ---------------- faults (test matrix B) ----------------

    @Test fun weakDipCancelsAtOnceAndNeverResumesB07() {
        val g = armed(); g.toTrack()
        g.tick(ok.copy(t = flyingT.copy(uplinkPct = 30)), 6_000)
        assertEquals(Authority.CANCELING, g.auth)
        g.tick(ok, 6_500); g.offVerified(6_600)
        assertEquals(Authority.LOCKED, g.auth)
        assertTrue(g.run(6_700, 9_000).all { it.second.send == null })
        assertEquals(Authority.LOCKED, g.auth)
    }

    @Test fun weakFiveSecondsAfterAMoveLandsFirstB08() {
        val g = armed(); g.toTrack()
        val weak = ok.copy(t = flyingT.copy(downlinkPct = 20))
        g.tick(weak, 6_000); g.offVerified(6_200)
        assertEquals(Authority.LOCKED, g.auth)
        g.run(6_300, 10_900) { weak }
        assertEquals(Authority.LOCKED, g.auth)
        g.tick(weak, 11_000)
        assertEquals(Authority.LAND_FIRST, g.auth)
    }

    @Test fun disconnectOrStaleStreamLandsFirstB09() {
        val g = armed(); g.toTrack()
        val o = g.tick(ok.copy(t = flyingT.copy(connected = false)), 6_000)
        assertEquals(Authority.LAND_FIRST, g.auth); assertNull(o.send); assertFalse(o.virtualSticks)
        val g2 = armed(); g2.toTrack()
        g2.tick(ok.copy(stateAgeMs = 1_100), 6_000)
        assertEquals(Authority.LAND_FIRST, g2.auth)
    }

    @Test fun latchedPilotEdgesB10() {
        for (edge in listOf(PilotEdges(pause = true), PilotEdges(goHome = true), PilotEdges(switchChanged = true), PilotEdges(stickMoved = true))) {
            val g = armed(); g.toTrack()
            val o = g.tick(ok.copy(edges = edge), 6_000)
            assertEquals(edge.toString(), Authority.CANCELING, g.auth); assertNull(o.send)
        }
        // during the warning, the pilot taking the sticks just disarms
        val g = armed(); g.start(fwd, 0, ok)
        g.tick(ok.copy(edges = PilotEdges(stickMoved = true)), 1_000)
        assertEquals(Authority.DISARMED, g.auth)
    }

    @Test fun releaseWithNoConfirmationIsUnknownB11() {
        val g = armed(); g.toTrack()
        g.stop(6_000)
        g.run(6_100, 10_000)
        assertEquals(Authority.CANCELING, g.auth)
        g.tick(ok, 10_100)
        assertEquals(Authority.UNKNOWN, g.auth)
        assertTrue(g.stopShown)
        assertNotNull(g.clearLock(10_200, ok))
        g.offVerified(10_300); assertEquals(Authority.LOCKED, g.auth)
    }

    @Test fun djiActionsAndFaultsYieldB12() {
        val cases = mapOf(
            "return home" to ok.copy(t = flyingT.copy(goingHome = true)),
            "landing" to ok.copy(t = flyingT.copy(landing = true)),
            "battery" to ok.copy(t = flyingT.copy(batteryLow = true)),
            "GPS" to ok.copy(t = flyingT.copy(gpsLevel = 2)),
            "fly zone" to ok.copy(flyZoneNotice = "Restricted"),
            "app left" to ok.copy(appInFront = false),
        )
        for ((name, bad) in cases) {
            val g = armed(); g.toTrack()
            val o = g.tick(bad, 6_000)
            assertEquals(name, Authority.CANCELING, g.auth)
            assertNull(name, o.send); assertFalse(name, o.virtualSticks)
        }
    }

    @Test fun secondLockoutLandsFirstAndOnlyGroundEvidenceClearsIt() {
        val g = armed(); g.toTrack()
        g.fault("first", 6_000); g.offVerified(6_100)
        assertEquals(Authority.LOCKED, g.auth)
        assertNull(g.clearLock(6_200, ok)); assertNull(g.arm(6_300, ok))
        assertNull(g.start(fwd, 6_600, ok)); g.run(6_600, 11_600)
        g.enableVerified(11_700); g.tick(ok, 11_800); g.sendAcked(); g.tick(ok, 11_900); g.sendAcked(); g.tick(ok, 12_000)
        assertEquals(Authority.TRACK, g.auth)
        g.fault("second", 12_100)
        assertEquals(Authority.LAND_FIRST, g.auth)
        val ground = ok.copy(t = flyingT.copy(flying = false, motorsOn = false))
        assertNotNull(g.clearLock(12_200, ground))
        g.tick(ground.copy(offVerifiedAgeMs = null), 12_300)
        assertEquals("virtual sticks must be read back off too", Authority.LAND_FIRST, g.auth)
        g.tick(ground, 12_400)
        assertEquals(Authority.LOCKED, g.auth)
        assertNull(g.clearLock(12_500, ground))
        assertEquals(Authority.DISARMED, g.auth)
        assertEquals(0, g.locksSinceLanding)
    }

    @Test fun neverSinksBelowFloorOrClimbsPastCeilingB06() {
        val down = Motion.AxisCheck(TestMoves.all.first { it.id == "down" })
        val g = armed(); g.toTrack(down)
        assertEquals(0.0, g.tick(ok.copy(t = flyingT.copy(heightM = 4.9)), 5_500).send!!.upMs, 0.0)
        assertEquals("the screen shows the filtered value", 0.0, g.filtered!!.upMs, 0.0)
        assertEquals(-0.5, g.tick(ok, 5_600).send!!.upMs, 1e-9)
        val up = Motion.AxisCheck(TestMoves.all.first { it.id == "up" })
        val g2 = armed(); g2.toTrack(up)
        assertEquals(0.0, g2.tick(ok.copy(t = flyingT.copy(heightM = 125.0)), 5_500).send!!.upMs, 0.0)
    }

    @Test fun neutralIntervalTimesOutWithoutAnswers() {
        val g = armed()
        g.start(fwd, 0, ok); g.run(0, 5_000); g.enableVerified(5_100)
        g.run(5_200, 7_200)
        assertEquals(Authority.CANCELING, g.auth)
    }

    @Test fun enableNotConfirmedIsUnknown() {
        val g = armed()
        g.start(fwd, 0, ok); g.run(0, 8_100)
        assertEquals(Authority.UNKNOWN, g.auth)
        assertTrue(g.stopShown)
    }

    // ---------------- one leg to a scan spot (test matrix C) ----------------

    private fun square(c: LatLon, half: Double) = listOf(
        Geo.fromEastNorth(c, -half, -half), Geo.fromEastNorth(c, half, -half), Geo.fromEastNorth(c, half, half), Geo.fromEastNorth(c, -half, half),
    )

    private fun spotAt(p: LatLon, h: Double, known: Boolean = true) = ScanSpot(3, ScanPass.NADIR, 0, p, h, h, 0.0, -90.0, known)

    @Test fun reviewRejectsAPathThatLeavesAConcaveBoundaryC02() {
        // an L: both ends inside, the straight line between them cuts across the missing corner
        val o = home
        val l = listOf(
            Geo.fromEastNorth(o, 0.0, 0.0), Geo.fromEastNorth(o, 60.0, 0.0), Geo.fromEastNorth(o, 60.0, 20.0),
            Geo.fromEastNorth(o, 20.0, 20.0), Geo.fromEastNorth(o, 20.0, 60.0), Geo.fromEastNorth(o, 0.0, 60.0),
        )
        val env = FlightEnvelope(l, 1.0)
        val a = Geo.fromEastNorth(o, 10.0, 50.0); val b = Geo.fromEastNorth(o, 50.0, 10.0)
        assertTrue(env.contains(a) && env.contains(b))
        val spec = LegSpec(3, "4", b, 30.0, a, 30.0, 1)
        val problems = LegSupervisor.review(spec, spotAt(b, 30.0), env, flyingT.copy(position = a), requireTerrain = false)
        assertTrue(problems.toString(), problems.any { it.contains("boundary") })
    }

    @Test fun unknownGroundBlocksWhenRequiredC03() {
        val env = FlightEnvelope(square(home, 50.0), 0.0)
        val tgt = Geo.destination(home, 90.0, 20.0)
        val spec = LegSpec(3, "4", tgt, 30.0, home, 30.0, 1)
        assertTrue(LegSupervisor.review(spec, spotAt(tgt, 30.0, known = false), env, flyingT, requireTerrain = true).any { it.contains("unknown") })
        assertTrue(LegSupervisor.review(spec, spotAt(tgt, 30.0, known = false), env, flyingT, requireTerrain = false).isEmpty())
    }

    @Test fun headingWrapTurnsTheShortWayC03() {
        val tgt = Geo.destination(home, 10.0, 20.0) // bearing 10°, nose at 350°: turn right 20°, not left 340°
        val spec = LegSpec(3, "4", tgt, 30.0, home, 30.0, 1)
        val s = LegSupervisor.step(spec, flyingT.copy(aircraftYawDeg = 350.0), 0, 0, LegSupervisor.Progress())
        assertTrue(s.command.yawDegS > 0)
        assertEquals(0.0, s.command.forwardMs, 0.0)
    }

    @Test fun driftAndNoProgressCancelC04() {
        val tgt = Geo.destination(home, 0.0, 40.0)
        val spec = LegSpec(3, "4", tgt, 30.0, home, 30.0, 1)
        val off = Geo.destination(Geo.destination(home, 0.0, 20.0), 90.0, 6.0)
        assertNotNull(LegSupervisor.step(spec, flyingT.copy(position = off), 0, 0, LegSupervisor.Progress()).fault)
        val p = LegSupervisor.Progress()
        assertNull(LegSupervisor.step(spec, flyingT, 0, 0, p).fault)
        assertNull(LegSupervisor.step(spec, flyingT, 5_000, 0, p).fault)
        assertNotNull("not getting closer for 6 s", LegSupervisor.step(spec, flyingT, 6_500, 0, p).fault)
    }

    @Test fun arrivingAtSpeedDoesNotSettleC05() {
        val g = armed()
        val tgt = Geo.destination(home, 0.0, 20.0)
        val i = ok.copy(planRevision = 1, spot = spotAt(tgt, 30.0), envelope = FlightEnvelope(square(home, 60.0), 0.0))
        g.toTrack(Motion.Leg(LegSpec(3, "4", tgt, 30.0, home, 30.0, 1)), i)
        val fast = i.copy(t = flyingT.copy(position = tgt, velN = 1.0))
        g.tick(fast, 6_000); assertEquals(Authority.BRAKE, g.auth)
        g.run(6_100, 9_000) { fast }
        assertEquals(Authority.BRAKE, g.auth)
    }

    @Test fun planChangeCancelsTheLegC01() {
        val g = armed()
        val tgt = Geo.destination(home, 0.0, 20.0)
        val i = ok.copy(planRevision = 1, spot = spotAt(tgt, 30.0), envelope = FlightEnvelope(square(home, 60.0), 0.0))
        g.toTrack(Motion.Leg(LegSpec(3, "4", tgt, 30.0, home, 30.0, 1)), i)
        g.tick(i.copy(planRevision = 2), 6_000)
        assertEquals(Authority.CANCELING, g.auth)
    }

    @Test fun demoLegFliesToTheSpotStopsAndWaitsForThePhoto() {
        val sim = DemoSim(home)
        sim.holdHere()
        repeat(5) { sim.step(0.1) }
        val t0 = sim.telemetry()
        val start = t0.position!!
        val tgt = Geo.destination(start, 135.0, 25.0)
        val h = t0.heightM!! + 4.0
        val env = FlightEnvelope.of(square(Geo.destination(start, 135.0, 12.0), 40.0), listOf(tgt))
        val spot = spotAt(tgt, h)
        val spec = LegSpec(3, "4", tgt, h, start, t0.heightM!!, 9)
        fun inp(done: Set<Int> = emptySet()) =
            ok.copy(t = sim.telemetry().copy(batteryPct = 90), planRevision = 9, spot = spot, envelope = env, spotsDone = done)
        val g = AutoStickGuard().apply { turnOn() }
        assertNull(g.arm(0, inp()))
        assertNull(g.start(Motion.Leg(spec), 0, inp()))
        var now = 0L
        var vsOn = false
        while (now < 120_000 && g.auth != Authority.ARRIVED && !g.auth.latched) {
            val o = g.tick(inp(), now)
            if (o.virtualSticks && !vsOn) { assertNull(sim.setVirtualSticks(true)); vsOn = true; g.enableVerified(now) }
            else if (!o.virtualSticks && vsOn) { sim.setVirtualSticks(false); vsOn = false; g.offVerified(now) }
            o.send?.let { if (vsOn) { assertNull(sim.sendSticks(it)); g.sendAcked() } }
            sim.step(0.1); now += 100
        }
        assertEquals(g.reason ?: "", Authority.ARRIVED, g.auth)
        val end = sim.telemetry()
        assertTrue("within the arrival radius", Geo.distanceM(end.position!!, tgt) <= LegSupervisor.ARRIVE_M + 0.3)
        assertEquals(h, end.heightM!!, LegSupervisor.ARRIVE_HEIGHT_M)
        // released and waiting: nothing more is sent; the photo saved at this spot completes the leg (no automatic next leg)
        assertNull(g.tick(inp(), now).send)
        g.tick(inp(setOf(3)), now + 100)
        assertEquals(Authority.CAPTURED, g.auth)
        assertNull(g.tick(inp(setOf(3)), now + 200).send)
    }

    @Test fun envelopeTakesInSpotsOutsideTheArea() {
        val outside = Geo.destination(home, 0.0, 35.0)
        val env = FlightEnvelope.of(square(home, 20.0), listOf(outside))
        assertTrue(env.contains(outside))
        assertFalse(env.contains(Geo.destination(home, 0.0, 60.0)))
    }

    // ---------------- maths and the demo drone, kept from the first version ----------------

    @Test fun commandsAreClamped() {
        val c = StickCommand(forwardMs = 10.0, rightMs = 10.0, upMs = 9.0, yawDegS = -200.0).clamped()
        assertEquals(StickCommand.MAX_HORIZONTAL_MS, kotlin.math.hypot(c.forwardMs, c.rightMs), 1e-9)
        assertEquals(StickCommand.MAX_VERTICAL_MS, c.upMs, 0.0)
        assertEquals(-StickCommand.MAX_YAW_DEG_S, c.yawDegS, 0.0)
        assertEquals(StickCommand.ZERO, StickCommand(forwardMs = Double.NaN).clamped())
    }

    @Test fun djiBodyVelocityMappingSwapsRollAndPitch() {
        val v = DjiVirtualStick.of(StickCommand(forwardMs = 1.5, rightMs = -0.5, upMs = 0.3, yawDegS = 10.0))
        assertEquals("roll is forward", 1.5f, v.roll, 0f)
        assertEquals("pitch is sideways", -0.5f, v.pitch, 0f)
        assertEquals(0.3f, v.verticalThrottle, 1e-6f)
        assertEquals(10f, v.yaw, 0f)
    }

    @Test fun previewSticksMatchTheMove() {
        val s = TestMoves.all.first { it.id == "fwd" }.command.asSticks()
        assertTrue(s.rightY > 0); assertEquals(0.0, s.rightX, 0.0); assertEquals(0.0, s.leftY, 0.0)
        val yaw = TestMoves.all.first { it.id == "yawL" }.command.asSticks()
        assertEquals(-20.0 / 30.0, yaw.leftX, 1e-9)
        assertEquals(1.0, StickPositions.fromDji(660, 0, 0, -660).leftX, 0.0)
    }

    // ---------------- the demo drone ----------------

    @Test fun demoDroneFollowsSticksAlongItsHeading() {
        val sim = DemoSim(home)
        sim.holdHere()
        repeat(10) { sim.step(0.1) }
        val t0 = sim.telemetry()
        assertNull(sim.setVirtualSticks(true))
        repeat(20) { assertNull(sim.sendSticks(StickCommand(forwardMs = 1.0))); sim.step(0.1) }
        val t1 = sim.telemetry()
        val moved = Geo.distanceM(t0.position!!, t1.position!!)
        assertEquals(2.0, moved, 0.2)
        // moved along the nose, not sideways
        assertEquals(t0.aircraftYawDeg!!, Geo.bearingDeg(t0.position!!, t1.position!!), 2.0)
        assertEquals(t0.aircraftYawDeg!!, t1.aircraftYawDeg!!, 1e-6)
    }

    @Test fun demoDroneHoversWhenCommandsStop() {
        val sim = DemoSim(home)
        sim.holdHere(); sim.setVirtualSticks(true); sim.sendSticks(StickCommand(rightMs = 1.0))
        repeat(15) { sim.step(0.1) }
        val p = sim.telemetry().position!!
        repeat(10) { sim.step(0.1) }
        assertEquals(0.0, Geo.distanceM(p, sim.telemetry().position!!), 1e-6)
    }

    @Test fun demoLinkLossRunsTheFailSafe() {
        val sim = DemoSim(home)
        sim.failSafe = FailSafe.RETURN_HOME
        sim.holdHere(); sim.setVirtualSticks(true)
        sim.linkLost = true
        sim.step(0.1)
        assertFalse(sim.telemetry().stateFresh)
        assertNotNull(sim.sendSticks(StickCommand(forwardMs = 1.0)))
        repeat(35) { sim.step(0.1) }
        assertTrue(sim.phase.name.startsWith("RTH"))

        val hover = DemoSim(home).apply { failSafe = FailSafe.HOVER; holdHere(); linkLost = true }
        repeat(40) { hover.step(0.1) }
        assertEquals(DemoSim.Phase.STICK_HOLD, hover.phase)
    }
}
