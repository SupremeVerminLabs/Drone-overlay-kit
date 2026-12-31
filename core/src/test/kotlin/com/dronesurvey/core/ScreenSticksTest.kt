package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** On-screen sticks: the touch maths, the expo curve, Mode 2 mapping, and the guard rules they fly under. */
class ScreenSticksTest {
    private val eps = 1e-9

    @Test fun deadZoneAndRescale() {
        assertEquals(0.0 to 0.0, ScreenSticks.normalize(5.0, 0.0, 100.0))          // inside 8 %
        val (x, _) = ScreenSticks.normalize(8.0 + 1e-6, 0.0, 100.0)
        assertTrue("just past the zone starts near zero, not with a jump", x < 1e-4)
        val (fx, fy) = ScreenSticks.normalize(0.0, 100.0, 100.0)
        assertEquals(0.0, fx, eps); assertEquals(1.0, fy, eps)
        val (dx, dy) = ScreenSticks.normalize(300.0, 300.0, 100.0)               // past the edge: capped at 1 on the diagonal
        assertEquals(1.0, kotlin.math.hypot(dx, dy), eps)
        assertEquals(dx, dy, eps)
        assertEquals(0.0 to 0.0, ScreenSticks.normalize(Double.NaN, 1.0, 100.0))
        assertEquals(0.0 to 0.0, ScreenSticks.normalize(10.0, 10.0, 0.0))
    }

    @Test fun expoIsSoftInTheMiddleAndFullAtTheEdge() {
        assertEquals(1.0, ScreenSticks.expo(1.0), eps)
        assertEquals(-1.0, ScreenSticks.expo(-1.0), eps)
        assertEquals(0.0, ScreenSticks.expo(0.0), eps)
        assertTrue(ScreenSticks.expo(0.2) in 0.0..0.1)                            // 0.4*0.2 + 0.6*0.008
        assertEquals(0.3, ScreenSticks.expo(0.3, 0.0), eps)                       // k = 0 is linear
        assertEquals(1.0, ScreenSticks.expo(5.0), eps)
        assertEquals(0.0, ScreenSticks.expo(Double.NaN), eps)
        var last = -2.0
        for (i in -100..100) { val v = ScreenSticks.expo(i / 100.0); assertTrue("rises everywhere", v > last); last = v }
    }

    @Test fun mode2MappingWithinTheAppsLimits() {
        val c = ScreenSticks.command(StickPositions(leftX = 1.0, leftY = -1.0, rightX = 0.0, rightY = 1.0))
        assertEquals(StickCommand.MAX_YAW_DEG_S, c.yawDegS, eps)
        assertEquals(-StickCommand.MAX_VERTICAL_MS, c.upMs, eps)
        assertEquals(StickCommand.MAX_HORIZONTAL_MS, c.forwardMs, eps)
        assertEquals(0.0, c.rightMs, eps)
        val diag = ScreenSticks.command(StickPositions(rightX = 1.0, rightY = 1.0))
        assertTrue("horizontal speed capped as a whole", kotlin.math.hypot(diag.forwardMs, diag.rightMs) <= StickCommand.MAX_HORIZONTAL_MS + eps)
        assertTrue(ScreenSticks.command(StickPositions.CENTRE).isZero)
    }

    // ---------------- through the guard ----------------

    private val home = LatLon(38.9071, -120.8388)
    private val flyingT = Telemetry(
        connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
        flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90,
    )
    private val ok = StickInput(flyingT, pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER)

    private fun tracking(i: StickInput = ok): AutoStickGuard = AutoStickGuard().apply {
        turnOn(); assertNull(arm(0, i)); assertNull(start(Motion.Hand, 0, i))
        (0L..4_900L step 100).forEach { tick(i, it) }
        tick(i, 5_000); enableVerified(5_100)
        tick(i, 5_200); sendAcked(); tick(i, 5_300); sendAcked()
        tick(i, 5_400); assertEquals(Authority.TRACK, auth)
    }

    @Test fun nothingMovesDuringTheWarningEvenWithAStickHeld() {
        val held = ok.copy(screen = StickPositions(rightY = 1.0))
        val g = AutoStickGuard().apply { turnOn(); assertNull(arm(0, ok)); assertNull(start(Motion.Hand, 0, held)) }
        assertTrue((0L..4_900L step 100).all { g.tick(held, it).send == null })
    }

    @Test fun sendsTheScreenSticksEveryTickWhileTracking() {
        val g = tracking()
        val push = ok.copy(screen = StickPositions(rightY = 1.0))
        val sent = (5_500L..6_500L step 100).map { g.tick(push, it).send }
        assertTrue("a command every tick, even with the finger held still", sent.all { it != null && it.forwardMs == StickCommand.MAX_HORIZONTAL_MS })
        assertTrue(g.tick(ok, 6_600).send!!.isZero)
    }

    @Test fun aFullStickFliesTheTopSpeedOnlyWhereTheFrontSensorsReadClear() {
        val wall = 1_000_000L
        val clear = ObstacleScan(List(360) { null }, 1.0, ObstacleSource.PERCEPTION, wall, mapOf(SensorDir.FRONT to wall, SensorDir.BACK to wall))
        val i = ok.copy(t = flyingT.copy(model = DroneModel.MAVIC_AIR_2, obstacles = clear), topMs = 6.0, wallMs = wall, obstacleSlow = true)
        val g = tracking(i)
        assertEquals(6.0, g.tick(i.copy(screen = StickPositions(rightY = 1.0)), 5_500).send!!.forwardMs, 1e-9)
        // sideways: no side sensors, so the old cap
        assertEquals(StickCommand.MAX_HORIZONTAL_MS, g.tick(i.copy(screen = StickPositions(rightX = 1.0)), 5_600).send!!.rightMs, 1e-9)
        // readings not usable: the old cap
        assertEquals(StickCommand.MAX_HORIZONTAL_MS, g.tick(i.copy(wallMs = null, screen = StickPositions(rightY = 1.0)), 5_700).send!!.forwardMs, 1e-9)
        // the slowdown is the pilot's choice: off, the top speed holds every way
        assertEquals(6.0, g.tick(i.copy(obstacleSlow = false, screen = StickPositions(rightX = 1.0)), 5_800).send!!.rightMs, 1e-9)
    }

    @Test fun theRemoteSticksWinAndLock() {
        val g = tracking()
        g.tick(ok.copy(screen = StickPositions(rightY = 1.0), edges = PilotEdges(stickMoved = true)), 5_500)
        assertEquals(Authority.CANCELING, g.auth)
        assertNull(g.tick(ok.copy(screen = StickPositions(rightY = 1.0)), 5_600).send)
    }

    @Test fun stopEndsItAtOnce() {
        val g = tracking()
        g.stop(5_500)
        assertNull(g.tick(ok.copy(screen = StickPositions(rightY = 1.0)), 5_600).send)
    }

    @Test fun idleSticksBrakeAndGiveControlBack() {
        val g = tracking()
        val push = ok.copy(screen = StickPositions(leftX = 0.5))
        g.tick(push, 6_000)
        (6_100L..25_900L step 100).forEach { g.tick(ok, it) }
        assertEquals(Authority.TRACK, g.auth)
        g.tick(ok, 26_000)
        assertEquals(Authority.BRAKE, g.auth)
    }

    @Test fun noHeightFloorAndFliesARealDrone() {
        val low = ok.copy(t = flyingT.copy(heightM = 2.0))
        val g = tracking()
        assertEquals(-StickCommand.MAX_VERTICAL_MS, g.tick(low.copy(screen = StickPositions(leftY = -1.0)), 5_500).send!!.upMs, eps)
        // near the 400 ft ceiling a climb eases in: never more than the room left, per second
        val high = ok.copy(t = flyingT.copy(heightM = AutoStickGuard.MAX_HEIGHT_M - 1.0))
        assertEquals(1.0, g.tick(high.copy(screen = StickPositions(leftY = 1.0)), 5_600).send!!.upMs, eps)
        val real = AutoStickGuard().apply { turnOn() }
        assertNull(real.arm(0, ok.copy(real = true)))
        assertNull("flies the real drone", real.startBlock(Motion.Hand, ok.copy(real = true)))
    }
}
