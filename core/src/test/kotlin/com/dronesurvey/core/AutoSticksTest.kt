package com.dronesurvey.core

import com.dronesurvey.core.AutoStickGuard.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Automated sticks (feature fork): the pilot's rules from Dec 24, as tests. Nothing here talks to a drone. */
class AutoSticksTest {
    private val home = LatLon(38.9071, -120.8388)
    private val flyingT = Telemetry(
        connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
        flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90,
    )
    private val ok = StickInput(flyingT, failSafe = FailSafe.HOVER)
    private val fwd = TestMoves.all.first { it.id == "fwd" }

    private fun armed(): AutoStickGuard = AutoStickGuard().apply { turnOn(); assertNull(arm(0, ok)) }

    /** Runs ticks every 100 ms from [from] to [to] (inclusive) and returns every output. */
    private fun AutoStickGuard.run(from: Long, to: Long, input: (Long) -> StickInput = { ok }): List<Pair<Long, StickOutput>> =
        (from..to step 100).map { it to tick(input(it), it) }

    @Test fun offByDefaultAndNothingSent() {
        val g = AutoStickGuard()
        assertEquals(State.Off, g.state)
        assertNotNull(g.arm(0, ok))
        assertTrue(g.run(0, 2_000).all { !it.second.virtualSticks && it.second.send == null })
    }

    @Test fun armingNeedsTheRightConditions() {
        val g = AutoStickGuard().apply { turnOn() }
        assertNotNull("must be flying", g.armBlock(ok.copy(t = flyingT.copy(flying = false))))
        assertNotNull("steady link", g.armBlock(ok.copy(t = flyingT.copy(uplinkPct = 50))))
        assertNotNull("unknown link", g.armBlock(ok.copy(t = flyingT.copy(uplinkPct = null, downlinkPct = null))))
        assertNotNull("fail-safe read", g.armBlock(ok.copy(failSafe = FailSafe.UNKNOWN)))
        assertNotNull("battery", g.armBlock(ok.copy(t = flyingT.copy(batteryPct = 30))))
        assertNotNull("battery to arm", g.armBlock(ok.copy(t = flyingT.copy(batteryPct = 45))))
        assertNotNull("stale heartbeat", g.armBlock(ok.copy(stateAgeMs = 1_500)))
        assertNotNull("fail-safe not read back lately", g.armBlock(ok.copy(failSafeAgeMs = 60_000)))
        assertNotNull("fail-safe never read back", g.armBlock(ok.copy(failSafeAgeMs = null)))
        assertNotNull("height", g.armBlock(ok.copy(t = flyingT.copy(heightM = 3.0))))
        assertNotNull("GPS", g.armBlock(ok.copy(t = flyingT.copy(gpsLevel = 3))))
        assertNotNull("pilot hands off", g.armBlock(ok.copy(pilot = PilotInput(StickPositions(rightY = 0.5)))))
        assertNotNull("returning home", g.armBlock(ok.copy(t = flyingT.copy(goingHome = true))))
        assertNotNull("not supported", g.armBlock(ok.copy(supported = false)))
        assertNull(g.armBlock(ok))
    }

    @Test fun startNeedsArming() {
        val g = AutoStickGuard().apply { turnOn() }
        assertNotNull(g.start(listOf(fwd), 0, ok))
        assertNull(g.arm(0, ok))
        assertNull(g.start(listOf(fwd), 0, ok))
    }

    @Test fun fiveSecondWarningSendsNothingAndPreviewsTheMove() {
        val g = armed()
        g.start(listOf(fwd), 1_000, ok)
        val during = g.run(1_000, 5_900)
        assertTrue("nothing during the warning", during.all { !it.second.virtualSticks && it.second.send == null })
        assertEquals(fwd.command, g.preview())
        assertEquals(1, g.countdownLeftSec(5_900))
        assertEquals(5, g.countdownLeftSec(1_000))
        // at 5 s, virtual sticks are asked for, but still nothing moves until the drone confirms them
        val at = g.tick(ok, 6_000)
        assertTrue(at.virtualSticks); assertNull(at.send)
        assertTrue(g.state is State.Starting)
        g.virtualSticksConfirmed(true, 6_100)
        // the first command after virtual sticks come on is zero
        assertEquals(StickCommand.ZERO, g.tick(ok, 6_200).send)
        val moving = g.tick(ok, 6_400)
        assertEquals(fwd.command, moving.send)
    }

    @Test fun moveRunsItsTimeThenBrakesThenVirtualSticksOff() {
        val g = armed()
        g.start(listOf(fwd), 0, ok)
        g.run(0, 5_000); g.virtualSticksConfirmed(true, 5_000)
        assertEquals(StickCommand.ZERO, g.tick(ok, 5_100).send)
        val sends = g.run(5_200, 7_100).map { it.second.send }
        assertTrue(sends.all { it == fwd.command })
        // 2 s move after the 0.2 s zero: braking with zero sticks, then off and back to armed
        val brake = g.tick(ok, 7_200)
        assertEquals(StickCommand.ZERO, brake.send)
        g.run(7_300, 7_800)
        val after = g.tick(ok, 7_900)
        assertFalse(after.virtualSticks)
        assertTrue(g.state is State.Armed)
    }

    @Test fun everyMoveInAPlanGetsItsOwnWarning() {
        val g = armed()
        val back = TestMoves.all.first { it.id == "back" }
        g.start(listOf(fwd, back), 0, ok)
        g.run(0, 5_000); g.virtualSticksConfirmed(true, 5_000)
        g.run(5_100, 7_800); g.virtualSticksConfirmed(false, 7_800)
        assertTrue(g.state is State.Countdown)
        assertEquals(back.command, g.preview())
        assertTrue(g.run(7_900, 12_700).all { it.second.send == null })
    }

    @Test fun weakLinkHoversAtOnceAndLocksAfterFiveSeconds() {
        val g = armed()
        g.start(listOf(fwd.copy(durationMs = 20_000)), 0, ok)
        g.run(0, 5_000); g.virtualSticksConfirmed(true, 5_000)
        val weak = ok.copy(t = flyingT.copy(uplinkPct = 20))
        val first = g.tick(weak, 6_000)
        assertEquals("zero sticks the moment the link is weak", StickCommand.ZERO, first.send)
        assertTrue(g.state is State.Holding)
        assertTrue(g.run(6_100, 10_900) { weak }.all { it.second.send == StickCommand.ZERO })
        val locked = g.tick(weak, 11_000)
        assertFalse(locked.virtualSticks); assertNull(locked.send)
        assertTrue(g.state is State.Locked)
    }

    @Test fun linkBackWithinFiveSecondsCancelsTheMove() {
        val g = armed()
        g.start(listOf(fwd.copy(durationMs = 20_000)), 0, ok)
        g.run(0, 5_000); g.virtualSticksConfirmed(true, 5_000)
        g.tick(ok.copy(t = flyingT.copy(downlinkPct = 10)), 6_000)
        val back = g.tick(ok, 8_000)
        assertFalse(back.virtualSticks)
        assertTrue("never resumes by itself", g.state is State.Armed)
    }

    @Test fun lockNeedsClearAndArmAgain() {
        val g = armed()
        g.start(listOf(fwd), 0, ok)
        g.tick(ok.copy(pilot = PilotInput(StickPositions(leftX = 0.4))), 1_000)
        assertTrue(g.state is State.Locked)
        assertNotNull(g.arm(2_000, ok))
        assertNotNull(g.start(listOf(fwd), 2_000, ok))
        g.clearLock()
        assertTrue(g.state is State.Disarmed)
        assertNotNull("still has to arm", g.start(listOf(fwd), 2_000, ok))
        assertNull(g.arm(2_000, ok))
        assertNull(g.start(listOf(fwd), 2_000, ok))
    }

    @Test fun faultsLockMidMove() {
        val cases = mapOf(
            "lost reporting" to ok.copy(t = flyingT.copy(stateFresh = false)),
            "disconnected" to ok.copy(t = flyingT.copy(connected = false)),
            "pause" to ok.copy(pilot = PilotInput(pausePressed = true)),
            "go home button" to ok.copy(pilot = PilotInput(goHomePressed = true)),
            "DJI return home" to ok.copy(t = flyingT.copy(goingHome = true)),
            "landing" to ok.copy(t = flyingT.copy(landing = true)),
            "battery" to ok.copy(t = flyingT.copy(batteryLow = true)),
            "GPS" to ok.copy(t = flyingT.copy(gpsLevel = 2)),
            "app left" to ok.copy(appInFront = false),
            "fly zone" to ok.copy(t = flyingT.copy(flySafeNotice = "Restricted")),
        )
        for ((name, bad) in cases) {
            val g = armed()
            g.start(listOf(fwd), 0, ok)
            g.run(0, 5_000); g.virtualSticksConfirmed(true, 5_000)
            g.tick(ok, 5_100)
            val out = g.tick(bad, 5_200)
            assertTrue(name, g.state is State.Locked)
            assertFalse(name, out.virtualSticks)
            assertNull(name, out.send)
        }
    }

    @Test fun lostLinkOrSecondLockMeansLandFirst() {
        // a stale heartbeat mid-move: locked, and clearing is refused until the drone has been on the ground
        val g = armed()
        g.start(listOf(fwd), 0, ok)
        g.tick(ok.copy(stateAgeMs = 1_200), 1_000)
        val l = g.state as State.Locked
        assertTrue(l.landFirst)
        assertNotNull(g.clearLock())
        g.tick(ok.copy(t = flyingT.copy(flying = false, motorsOn = false)), 2_000)
        assertNull(g.clearLock())
        assertTrue(g.state is State.Disarmed)

        // two ordinary lockouts in one flight: the second needs a landing
        val g2 = armed()
        g2.start(listOf(fwd), 0, ok)
        g2.tick(ok.copy(pilot = PilotInput(pausePressed = true)), 1_000)
        assertFalse((g2.state as State.Locked).landFirst)
        assertNull(g2.clearLock()); assertNull(g2.arm(2_000, ok)); assertNull(g2.start(listOf(fwd), 2_000, ok))
        g2.tick(ok.copy(pilot = PilotInput(pausePressed = true)), 3_000)
        assertTrue((g2.state as State.Locked).landFirst)
    }

    @Test fun smallStickTouchCounts() {
        val g = armed()
        g.start(listOf(fwd), 0, ok)
        g.tick(ok.copy(pilot = PilotInput(StickPositions(rightX = 0.04))), 500)
        assertTrue("under 5 % is noise", g.state is State.Countdown)
        g.tick(ok.copy(pilot = PilotInput(StickPositions(rightX = 0.06))), 600)
        assertTrue(g.state is State.Locked)
    }

    @Test fun faultWhileOnlyArmedJustDisarms() {
        val g = armed()
        g.tick(ok.copy(t = flyingT.copy(goingHome = true)), 1_000)
        assertTrue(g.state is State.Disarmed)
    }

    @Test fun pilotFliesFreelyWhileArmed() {
        val g = armed()
        g.tick(ok.copy(pilot = PilotInput(StickPositions(rightY = 1.0))), 1_000)
        assertTrue(g.state is State.Armed)
    }

    @Test fun startTimeoutAndCommandErrorsLock() {
        val g = armed()
        g.start(listOf(fwd), 0, ok)
        g.run(0, 5_000)
        g.tick(ok, 8_100)
        assertTrue(g.state is State.Locked)

        val g2 = armed()
        g2.start(listOf(fwd), 0, ok)
        g2.run(0, 5_000); g2.virtualSticksConfirmed(true, 5_000)
        g2.fault("DJI said no", 5_500)
        assertTrue(g2.state is State.Locked)
    }

    @Test fun stopDisarmsAndHovers() {
        val g = armed()
        g.start(listOf(fwd), 0, ok)
        g.run(0, 5_000); g.virtualSticksConfirmed(true, 5_000)
        g.stop()
        val out = g.tick(ok, 5_200)
        assertFalse(out.virtualSticks); assertNull(out.send)
        assertTrue(g.state is State.Disarmed)
    }

    @Test fun armingExpires() {
        val g = armed()
        g.tick(ok, AutoStickGuard.ARM_TIMEOUT_MS + 1)
        assertTrue(g.state is State.Disarmed)
    }

    @Test fun neverSinksBelowFloorOrClimbsPastCeiling() {
        val down = TestMoves.all.first { it.id == "down" }
        val g = armed()
        g.start(listOf(down), 0, ok)
        g.run(0, 5_000); g.virtualSticksConfirmed(true, 5_000)
        val low = ok.copy(t = flyingT.copy(heightM = 4.9))
        assertEquals(0.0, g.tick(low, 5_300).send!!.upMs, 0.0)
        assertEquals(-0.5, g.tick(ok, 5_400).send!!.upMs, 1e-9)
        val up = TestMoves.all.first { it.id == "up" }
        val g2 = armed()
        g2.start(listOf(up), 0, ok)
        g2.run(0, 5_000); g2.virtualSticksConfirmed(true, 5_000)
        assertEquals(0.0, g2.tick(ok.copy(t = flyingT.copy(heightM = 125.0)), 5_300).send!!.upMs, 0.0)
    }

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
