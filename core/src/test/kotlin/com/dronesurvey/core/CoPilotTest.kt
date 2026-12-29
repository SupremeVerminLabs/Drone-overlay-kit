package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Second phone co-pilot moves (core/CoPilot.kt) flown through the guard against the demo drone, with fake time. */
class CoPilotTest {
    private val home = LatLon(38.9071, -120.8388)
    private val ok = StickInput(Telemetry(), pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER)

    private fun req(dir: MoveDir, amount: Double) = MoveRequest("m1", dir, amount, "Pixel")

    private class Flight(val g: AutoStickGuard, val before: Telemetry, val after: Telemetry)

    /** Arms, holds, and runs the move until it arrives or locks, the way the controller does. [edges] are the pilot's actions per tick. */
    private fun fly(r: MoveRequest, edges: (Long) -> PilotEdges = { PilotEdges() }, untilMs: Long = 60_000): Flight {
        val sim = DemoSim(home)
        sim.holdHere()
        repeat(5) { sim.step(0.1) }
        val t0 = sim.telemetry()
        val spec = CoPilot.spec(r, t0)!!
        fun inp(now: Long) = ok.copy(t = sim.telemetry().copy(batteryPct = 90), edges = edges(now))
        val g = AutoStickGuard().apply { turnOn() }
        assertNull(g.arm(0, inp(0)))
        assertNull(g.start(Motion.Nudge(spec, r.from), 0, inp(0)))
        var now = 0L
        var vsOn = false
        while (now < untilMs && g.auth != Authority.ARRIVED && !g.auth.latched && g.auth != Authority.DISARMED) {
            val o = g.tick(inp(now), now)
            if (o.virtualSticks && !vsOn) { assertNull(sim.setVirtualSticks(true)); vsOn = true; g.enableVerified(now) }
            else if (!o.virtualSticks && vsOn) { sim.setVirtualSticks(false); vsOn = false; g.offVerified(now) }
            o.send?.let { if (vsOn) { assertNull(sim.sendSticks(it)); g.sendAcked() } }
            sim.step(0.1); now += 100
        }
        return Flight(g, t0, sim.telemetry())
    }

    @Test fun sidewaysMoveKeepsTheNoseAndStopsWithinHalfAMetre() {
        val f = fly(req(MoveDir.RIGHT, 2.0))
        assertEquals(f.g.reason ?: "", Authority.ARRIVED, f.g.auth)
        val want = Geo.destination(f.before.position!!, Geo.norm360(f.before.aircraftYawDeg!! + 90.0), 2.0)
        assertTrue("near the target", Geo.distanceM(f.after.position!!, want) <= CoPilot.ARRIVE_M + 0.3)
        assertEquals("nose unchanged", 0.0, Geo.norm180(f.after.aircraftYawDeg!! - f.before.aircraftYawDeg!!), 2.0)
        assertEquals("height held", f.before.heightM!!, f.after.heightM!!, CoPilot.ARRIVE_M)
        // done: released, and the next move needs its own hold
        f.g.tick(ok.copy(t = f.after), 100_000)
        assertEquals(Authority.DISARMED, f.g.auth)
        assertNotNull(f.g.note)
    }

    @Test fun upMoveClimbsOnly() {
        val f = fly(req(MoveDir.UP, 3.0))
        assertEquals(f.g.reason ?: "", Authority.ARRIVED, f.g.auth)
        assertEquals(f.before.heightM!! + 3.0, f.after.heightM!!, CoPilot.ARRIVE_M)
        assertTrue(Geo.distanceM(f.before.position!!, f.after.position!!) < 1.0)
    }

    @Test fun turnMoveTurnsInPlace() {
        val f = fly(req(MoveDir.TURN_RIGHT, 15.0))
        assertEquals(f.g.reason ?: "", Authority.ARRIVED, f.g.auth)
        assertEquals(15.0, Geo.norm180(f.after.aircraftYawDeg!! - f.before.aircraftYawDeg!!), LegSupervisor.TURN_DONE_DEG + 0.5)
    }

    @Test fun neverFasterThanTheCap() {
        val sim = DemoSim(home); sim.holdHere(); repeat(5) { sim.step(0.1) }
        val t = sim.telemetry()
        for (r in listOf(req(MoveDir.FORWARD, 5.0), req(MoveDir.LEFT, 5.0), req(MoveDir.DOWN, 3.0))) {
            val s = CoPilot.spec(r, t)!!
            val step = LegSupervisor.step(s, t, 0, 0, LegSupervisor.Progress())
            val c = step.command
            assertTrue(r.label, kotlin.math.hypot(c.forwardMs, c.rightMs) <= CoPilot.SPEED_MS + 1e-9)
            assertTrue(r.label, abs(c.upMs) <= CoPilot.SPEED_MS + 1e-9)
            assertEquals(r.label, 0.0, c.yawDegS, 1e-9)
        }
    }

    @Test fun thePilotsSticksEndTheMove() {
        val f = fly(req(MoveDir.FORWARD, 5.0), edges = { now -> PilotEdges(stickMoved = now == 7_000L) })
        assertTrue(f.g.auth != Authority.ARRIVED && f.g.auth != Authority.TRACK)
        assertTrue("stopped short", Geo.distanceM(f.before.position!!, f.after.position!!) < 4.0)
    }

    @Test fun stopEndsTheMoveAndSendsNothingMoving() {
        val sim = DemoSim(home); sim.holdHere(); repeat(5) { sim.step(0.1) }
        val t = sim.telemetry().copy(batteryPct = 90)
        val g = AutoStickGuard().apply { turnOn() }
        val i = ok.copy(t = t)
        assertNull(g.arm(0, i))
        assertNull(g.start(Motion.Nudge(CoPilot.spec(req(MoveDir.FORWARD, 2.0), t)!!, "Pixel"), 0, i))
        g.stop(1_000)
        assertFalse(g.active)
        val out = g.tick(i, 1_100)
        assertTrue(out.send == null || out.send == StickCommand.ZERO)
    }

    @Test fun capsAndChecks() {
        assertNull(CoPilot.problem(req(MoveDir.FORWARD, 5.0)))
        assertNotNull(CoPilot.problem(req(MoveDir.FORWARD, 6.0)))
        assertNotNull(CoPilot.problem(req(MoveDir.BACK, 0.5)))
        assertNotNull(CoPilot.problem(req(MoveDir.UP, 4.0)))
        assertNotNull(CoPilot.problem(req(MoveDir.TURN_LEFT, 60.0)))
        assertNull(CoPilot.problem(req(MoveDir.TURN_LEFT, 45.0)))
        // below the 16 ft floor
        val low = Telemetry(position = home, heightM = 6.0, aircraftYawDeg = 0.0)
        val down = CoPilot.spec(req(MoveDir.DOWN, 3.0), low)!!
        assertTrue(CoPilot.review(down, low).isNotEmpty())
        // the drone moved away from where the request was worked out
        val s = CoPilot.spec(req(MoveDir.FORWARD, 2.0), low.copy(heightM = 30.0))!!
        assertTrue(CoPilot.review(s, low.copy(heightM = 30.0, position = Geo.destination(home, 90.0, 10.0))).isNotEmpty())
        // no heading: no move
        assertNull(CoPilot.spec(req(MoveDir.FORWARD, 2.0), low.copy(aircraftYawDeg = null)))
    }

    @Test fun movesNeverDriveARealDrone() {
        val t = Telemetry(connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
            flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90)
        val m = Motion.Nudge(CoPilot.spec(req(MoveDir.FORWARD, 2.0), t)!!, "Pixel")
        val g = AutoStickGuard().apply { turnOn() }
        val real = ok.copy(t = t, real = true)
        assertNotNull(g.armBlock(real))
        val sim = ok.copy(t = t.copy(simulatorActive = true), real = true)
        assertNull(g.arm(0, sim))
        assertNull("allowed in DJI's simulator", g.startBlock(m, sim))
    }

    @Test fun wireRoundTrip() {
        val r = MoveRequest("abc", MoveDir.TURN_LEFT, 15.0, "x")
        val back = CoPilot.fromMsg(r.toMsg().msg, "Pixel")!!
        assertEquals(MoveDir.TURN_LEFT, back.dir); assertEquals(15.0, back.amount, 0.0); assertEquals("Pixel", back.from)
        assertNull(CoPilot.fromMsg(mapOf("t" to "move", "id" to "a", "dir" to "spin", "amount" to 2.0), "p"))
        val tel = TelemetryWire.encode(Telemetry(), null, emptyList(), 0, auto = "Forward 7 ft", moves = true).msg
        assertEquals("Forward 7 ft", TelemetryWire.auto(tel)); assertTrue(TelemetryWire.moves(tel))
        val none = TelemetryWire.encode(Telemetry(), null, emptyList(), 0).msg
        assertNull(TelemetryWire.auto(none)); assertFalse(TelemetryWire.moves(none))
    }
}
