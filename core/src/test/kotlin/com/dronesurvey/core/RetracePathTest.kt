package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Return along my path: the trail, the way back worked out from it, its stop rules, and a whole return on the demo drone's maths. */
class RetracePathTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)
    private val base = Telemetry(
        connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
        flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90, velN = 3.0,
    )

    /** A trail flown north 60 m at 20 m, then east 40 m climbing over something to 30 m. */
    private fun lTrail(slowEast: Boolean = false): TrailRecorder {
        val r = TrailRecorder()
        var ms = 0L
        for (n in 0..60) { r.observe(base.copy(position = at(0.0, n.toDouble()), heightM = 20.0), ms, false); ms += 500 }
        for (e in 1..40) {
            val h = if (e in 15..25) 30.0 else 20.0
            r.observe(base.copy(position = at(e.toDouble(), 60.0), heightM = h, velN = 0.0, velE = if (slowEast) 0.8 else 3.0), ms, false); ms += 500
        }
        return r
    }

    @Test fun trailKeepsAPointEveryTwoMetresAndSkipsWeakGps() {
        val r = TrailRecorder()
        for (n in 0..20) r.observe(base.copy(position = at(0.0, n.toDouble())), n * 100L, false)
        assertEquals(11, r.points.size)
        r.observe(base.copy(position = at(0.0, 40.0), gpsLevel = 2), 3000, false)
        assertEquals("weak GPS is a gap, not a point", 11, r.points.size)
        // a new takeoff starts a new trail
        r.observe(base.copy(flying = false), 4000, false)
        r.observe(base.copy(position = at(5.0, 5.0)), 5000, false)
        assertEquals(1, r.points.size)
    }

    @Test fun aReturnIsNotRecordedAndTheTrailIsCutWhereItStopped() {
        val r = lTrail()
        val n = r.points.size
        r.observe(base.copy(position = at(20.0, 60.0)), 100_000, true)
        r.observe(base.copy(position = at(10.0, 60.0)), 100_500, true)
        assertEquals(n, r.points.size)
        // the pilot takes over at 10 m east: the trail now ends there, and new flying carries on from it
        r.observe(base.copy(position = at(10.0, 62.0)), 101_000, false)
        assertTrue(Geo.distanceM(r.points.last().pos, at(10.0, 62.0)) < 0.5)
        assertTrue(r.points.none { Geo.distanceM(it.pos, at(30.0, 60.0)) < 1.0 })
    }

    @Test fun simplifyKeepsCornersAndClimbs() {
        val straight = (0..50).map { TrailPoint(at(0.0, it.toDouble()), 20.0, 3.0) }
        assertEquals(listOf(0, 50), RetracePath.simplify(straight, 2.0))
        val r = lTrail()
        val kept = RetracePath.simplify(r.points, 2.0).map { r.points[it] }
        assertTrue("the corner stays", kept.any { Geo.distanceM(it.pos, at(0.0, 60.0)) < 2.5 })
        assertTrue("the climb stays", kept.any { it.heightM == 30.0 })
        assertTrue(kept.size < 10)
    }

    @Test fun theWayBackRunsBackwardsNeverLowerThanTheTrail() {
        val r = lTrail()
        val s = RetracePath.plan(r, at(40.0, 60.0))!!
        assertTrue(Geo.distanceM(s.corners.last(), home) < 1.0)
        assertTrue(Geo.distanceM(s.corners.first(), at(40.0, 60.0)) < 1.0)
        // the stretches over the 30 m climb fly at least 32 m; the north leg at 22 m
        assertTrue(s.floors.any { it >= 32.0 })
        assertEquals(22.0, s.floors.last(), 0.01)
        assertEquals(100.0, s.lengthM, 2.0)
        // the corner at the top of the L is a sharp turn
        assertTrue(s.sharpTurns >= 1)
        assertNull("too far from the trail", RetracePath.plan(r, at(80.0, 60.0)))
    }

    @Test fun slowFlyingMakesASlowStretch() {
        val s = RetracePath.plan(lTrail(slowEast = true), at(40.0, 60.0))!!
        assertEquals(RetracePath.TIGHT_SPEED_MS, s.speeds.first(), 0.0)
        assertEquals(RetracePath.SPEED_MS, s.speeds.last(), 0.0)
    }

    @Test fun reviewRefusesWithoutEnoughBattery() {
        val s = RetracePath.plan(lTrail(), at(40.0, 60.0))!!
        val t = base.copy(position = at(40.0, 60.0), heightM = 20.0)
        assertTrue(RetracePath.review(s, t).isEmpty())
        assertTrue(RetracePath.review(s, t.copy(batteryPct = 18)).first().startsWith("Battery 18%"))
        assertTrue(RetracePath.review(s, t.copy(flightTimeLeftSec = 40)).first().startsWith("DJI says"))
        assertTrue(RetracePath.review(null, t).first().startsWith("No recorded path"))
    }

    @Test fun stepClimbsInPlaceBeforeMovingAndStopsOnDriftObstacleAndGps() {
        val s = RetracePath.plan(lTrail(), at(40.0, 60.0))!!
        val pr = RetracePath.Progress().also { it.reset(0) }
        // below the floor: straight up, nothing across
        val low = RetracePath.step(s, base.copy(position = at(40.0, 60.0), heightM = 15.0, aircraftYawDeg = 270.0), 100, 0, pr)
        assertTrue(low.command.upMs > 0 && low.command.forwardMs == 0.0 && low.command.rightMs == 0.0)
        // facing the path at its height: forward
        val go = RetracePath.step(s, base.copy(position = at(39.0, 60.0), heightM = s.floors[0], aircraftYawDeg = 270.0), 200, 0, pr)
        assertNull(go.fault)
        assertTrue(go.command.forwardMs > 0)
        val drift = RetracePath.step(s, base.copy(position = at(30.0, 70.0), heightM = s.floors[0], aircraftYawDeg = 270.0), 300, 0, pr)
        assertTrue(drift.fault!!.startsWith("Drifted"))
        val now = System.currentTimeMillis()
        val scan = ObstacleScan(List(360) { if (it == 0) 3.0 else null }, 1.0, ObstacleSource.PERCEPTION, now)
        val tree = RetracePath.step(s, base.copy(position = at(39.0, 60.0), heightM = s.floors[0], aircraftYawDeg = 270.0, obstacles = scan), 400, 0, pr, now)
        assertTrue(tree.fault!!.startsWith("Obstacle"))
        // the demo drone's pretend tree never stops it
        val demo = RetracePath.step(s, base.copy(position = at(39.0, 60.0), heightM = s.floors[0], aircraftYawDeg = 270.0, obstacles = scan.copy(source = ObstacleSource.DEMO)), 500, 0, pr, now)
        assertNull(demo.fault)
        val gps = RetracePath.step(s, base.copy(position = at(39.0, 60.0), heightM = s.floors[0], gpsLevel = 3), 600, 0, pr)
        assertTrue(gps.fault!!.startsWith("GPS"))
    }

    /** A whole return on the demo drone's own maths: it gets back, stays near the path and never sinks below the trail. */
    @Test fun aWholeReturnOnTheDemoDrone() {
        val sim = DemoSim(home)
        val r = TrailRecorder()
        var ms = 0L
        repeat(400) { sim.step(0.1); ms += 100; r.observe(sim.telemetry(), ms, false) } // 40 s round the circle, about 320 m
        val start = sim.telemetry()
        val s = RetracePath.plan(r, start.position!!)!!
        assertTrue(RetracePath.review(s, start).isEmpty())
        assertNull(sim.setVirtualSticks(true))
        val pr = RetracePath.Progress().also { it.reset(ms) }
        val t0 = ms
        var done = false
        var worstBelow = 0.0
        var worstCross = 0.0
        val trail = r.points.toList()
        while (ms - t0 < 600_000 && !done) {
            val t = sim.telemetry()
            val step = RetracePath.step(s, t, ms, t0, pr)
            assertNull("fault at ${(ms - t0) / 1000} s: ${step.fault}", step.fault)
            if (step.arrive) done = true
            sim.sendSticks(step.command.clamped())
            sim.step(0.1); ms += 100
            val p = sim.telemetry().position!!
            val near = trail.minByOrNull { Geo.distanceM(it.pos, p) }!!
            worstBelow = maxOf(worstBelow, near.heightM - sim.telemetry().heightM!!)
            worstCross = maxOf(worstCross, Geo.distanceM(near.pos, p))
        }
        assertTrue("didn't get back", done)
        assertTrue(Geo.distanceM(sim.telemetry().position!!, trail.first().pos) <= RetracePath.ARRIVE_M + 0.5)
        assertTrue("sank $worstBelow m below the trail", worstBelow <= 0.5)
        assertTrue("strayed $worstCross m", worstCross <= RetracePath.CORRIDOR_M)
        assertTrue(abs(sim.telemetry().heightM!! - 62.0) < 2.0)
    }

    @Test fun guardRunsAReturnBelowTheUsualBatteryStopButNotWhenCritical() {
        val s = RetracePath.plan(lTrail(), at(40.0, 60.0))!!
        val t = base.copy(position = at(40.0, 60.0), heightM = 22.0, aircraftYawDeg = 270.0, batteryPct = 32, velN = 0.0)
        val i = StickInput(t, pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER)
        val g = AutoStickGuard().apply { turnOn() }
        assertTrue("an ordinary arm stops at 35%", g.armBlock(i, null)!!.startsWith("Battery 32%"))
        assertNull(g.arm(0, i, Motion.Retrace(s)))
        assertNull(g.start(Motion.Retrace(s), 0, i))
        (0..4_900L step 100).forEach { g.tick(i, it) }
        g.tick(i, 5_000); assertEquals(Authority.ENABLING, g.auth)
        g.enableVerified(5_100); g.tick(i, 5_200); g.sendAcked(); g.tick(i, 5_300); g.sendAcked()
        g.tick(i, 5_400); assertEquals(Authority.TRACK, g.auth)
        assertTrue(g.tick(i, 5_500).send!!.let { !it.isZero })
        // critical battery ends it
        g.tick(i.copy(t = t.copy(batteryPct = 19)), 5_600)
        assertEquals(Authority.CANCELING, g.auth)
    }

    @Test fun pilotSticksCancelAReturnAndRealDronesRefuseIt() {
        val s = RetracePath.plan(lTrail(), at(40.0, 60.0))!!
        val t = base.copy(position = at(40.0, 60.0), heightM = 22.0, aircraftYawDeg = 270.0, velN = 0.0)
        val i = StickInput(t, pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER)
        val real = AutoStickGuard().apply { turnOn() }
        assertTrue(real.arm(0, i.copy(real = true, t = t.copy(simulatorActive = false)), Motion.Retrace(s))!!.startsWith("Real-flight automation is off"))
        val g = AutoStickGuard().apply { turnOn(); assertNull(arm(0, i, Motion.Retrace(s))) }
        assertNull(g.start(Motion.Retrace(s), 0, i))
        (0..4_900L step 100).forEach { g.tick(i, it) }
        g.tick(i, 5_000); g.enableVerified(5_100); g.tick(i, 5_200); g.sendAcked(); g.tick(i, 5_300); g.sendAcked(); g.tick(i, 5_400)
        assertEquals(Authority.TRACK, g.auth)
        g.tick(i.copy(edges = PilotEdges(stickMoved = true)), 5_500)
        assertEquals(Authority.CANCELING, g.auth)
        assertEquals("You moved the sticks.", g.reason)
    }
}
