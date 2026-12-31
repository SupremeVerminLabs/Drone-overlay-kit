package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fly-through photo lines (Dec 28): which spots make a line, the review, and a whole line flown on the demo drone. */
class LineSupervisorTest {
    private val home = LatLon(38.9071, -120.8388)
    private val ok = StickInput(
        Telemetry(connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
            flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 90, uplinkPct = 90, downlinkPct = 90, cameraMode = CameraMode.PHOTO),
        pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER,
    )

    /** One straight-down line of [n] spots due north from [from], [gap] m apart, then a second line beside it. */
    private fun plan(from: LatLon, n: Int = 6, gap: Double = 20.0, h: (Int) -> Double = { 30.0 }): ScanPlan {
        val a = (0 until n).map { k -> ScanSpot(k, ScanPass.NADIR, 0, Geo.destination(from, 0.0, k * gap), h(k), h(k), 0.0, -90.0, true) }
        val b = (0 until n).map { k -> ScanSpot(n + k, ScanPass.NADIR, 1, Geo.destination(Geo.destination(from, 90.0, 20.0), 0.0, (n - 1 - k) * gap), 30.0, 30.0, 180.0, -90.0, true) }
        val area = listOf(Geo.destination(from, 225.0, 15.0), Geo.destination(from, 315.0, 15.0),
            Geo.destination(Geo.destination(from, 0.0, (n - 1) * gap + 15.0), 270.0, 10.0), Geo.destination(Geo.destination(from, 0.0, (n - 1) * gap + 15.0), 90.0, 35.0),
            Geo.destination(from, 135.0, 40.0))
        return ScanPlan(area, ScanSettings(), a + b, 0.0)
    }

    @Test fun aLineRunsToTheEndOfItsGridLineAtTheCappedSpeed() {
        val p = plan(home)
        val spec = LineSupervisor.specFor(p, emptySet(), p.spots[0], home, 30.0, 1)
        assertNotNull(spec)
        assertEquals((0..5).toList(), spec!!.spots)
        // 20 m between photos allows 10 m/s at one photo per 2 s; the line cap is lower
        assertEquals(LineSupervisor.MAX_SPEED_MS, spec.speedMs, 1e-9)
        assertEquals(100.0, spec.lengthM, 0.5)
    }

    @Test fun startsFromTheDoneSpotBeforeTheTargetAndNeedsTheDroneThere() {
        val p = plan(home)
        val spec = LineSupervisor.specFor(p, setOf(0), p.spots[1], home, 30.0, 1)
        assertEquals((1..5).toList(), spec!!.spots)
        assertEquals(0.0, spec.alongM.first() - 20.0, 0.3)
        // not over the start: no line here, an ordinary leg gets it there first
        assertNull(LineSupervisor.specFor(p, emptySet(), p.spots[0], Geo.destination(home, 90.0, 10.0), 30.0, 1))
    }

    @Test fun tooFewSpotsDoneSpotsAndTheNextLineEndALine() {
        val p = plan(home)
        assertNull(LineSupervisor.specFor(p, setOf(2), p.spots[0], home, 30.0, 1)) // only 2 spots before a done one
        val spec = LineSupervisor.specFor(p, emptySet(), p.spots[3], p.spots[3].position, 30.0, 1)
        assertEquals(listOf(3, 4, 5), spec!!.spots) // stops at the end of line 0, never runs on into line 1
    }

    @Test fun closePhotosAndSteepGroundSlowTheLine() {
        val close = plan(home, n = 6, gap = 6.0)
        assertEquals(3.0, LineSupervisor.specFor(close, emptySet(), close.spots[0], home, 30.0, 1)!!.speedMs, 1e-6)
        // 4 m up between spots 20 m apart: the climb sets the speed (1 m/s up, with a margin)
        val hill = plan(home, h = { 30.0 + 4.0 * it })
        assertEquals(LegSupervisor.CLIMB_MS * 0.8 * 20.0 / 4.0, LineSupervisor.specFor(hill, emptySet(), hill.spots[0], home, 30.0, 1)!!.speedMs, 0.05)
    }

    @Test fun reviewKeepsTheLineAndItsOvershootInsideTheBoundary() {
        val p = plan(home)
        val spec = LineSupervisor.specFor(p, emptySet(), p.spots[0], home, 30.0, 1)!!
        assertEquals(emptyList<String>(), LineSupervisor.review(spec, FlightEnvelope(p.area, 5.0), ok.t, requireTerrain = true))
        val tight = FlightEnvelope(listOf(Geo.destination(home, 225.0, 5.0), Geo.destination(home, 315.0, 5.0),
            Geo.destination(Geo.destination(home, 0.0, 100.0), 315.0, 3.0), Geo.destination(Geo.destination(home, 0.0, 100.0), 45.0, 3.0), Geo.destination(home, 135.0, 5.0)), 0.0)
        assertTrue(LineSupervisor.review(spec, tight, ok.t, requireTerrain = true).any { "overshoot" in it })
        assertTrue(LineSupervisor.review(spec, FlightEnvelope(p.area, 5.0), ok.t.copy(cameraMode = CameraMode.VIDEO), requireTerrain = true).any { "photo mode" in it })
        val low = spec.copy(heights = spec.heights.map { 2.0 })
        assertTrue(LineSupervisor.review(low, FlightEnvelope(p.area, 5.0), ok.t, requireTerrain = true).any { "floor" in it })
    }

    @Test fun realDronesFlyLinesOnceTheGroundIsKnown() {
        val p = plan(home)
        val spec = LineSupervisor.specFor(p, emptySet(), p.spots[0], home, 30.0, 1)!!
        val g = AutoStickGuard().apply { turnOn() }
        val i = ok.copy(real = true, planRevision = 1, envelope = FlightEnvelope(p.area, 5.0))
        assertNull(g.arm(0, i))
        val why = g.startBlock(Motion.Line(spec), i)
        assertTrue("only the line's own checks: $why", why == null || !why.contains("demo"))
    }

    @Test fun onlyALineMayGoPastTheLegSpeedAndNothingPastTheCeiling() {
        assertEquals(3.0, StickCommand(forwardMs = 10.0).clamped().forwardMs, 1e-9)
        assertEquals(LineSupervisor.MAX_SPEED_MS, StickCommand(forwardMs = 10.0).clamped(LineSupervisor.MAX_SPEED_MS).forwardMs, 1e-9)
        assertEquals(StickCommand.CEILING_MS, StickCommand(forwardMs = 99.0).clamped(99.0).forwardMs, 1e-9)
        // the send boundary is only the hard ceiling: the guard caps each run before it (core/AutoSpeed.kt)
        assertEquals(6.0f, DjiVirtualStick.of(StickCommand(forwardMs = 6.0)).roll, 1e-6f)
        assertEquals(StickCommand.CEILING_MS.toFloat(), DjiVirtualStick.of(StickCommand(forwardMs = 20.0)).roll, 1e-6f)
    }

    /**
     * Flies a whole line on the demo drone through the guard, from a plan laid out where the demo drone hovers. Returns the photos
     * asked for, the fastest command sent and the guard.
     */
    private fun fly(done: (Long) -> Set<Int> = { emptySet() }, until: (AutoStickGuard) -> Boolean = { it.auth == Authority.ARRIVED },
                    edges: (Long) -> PilotEdges = { PilotEdges() }): Triple<List<Int>, Double, AutoStickGuard> {
        val sim = DemoSim(home)
        sim.holdHere(); repeat(5) { sim.step(0.1) }
        val t0 = sim.telemetry()
        val h0 = t0.heightM!!
        val p = plan(t0.position!!) { h0 }
        val spec = LineSupervisor.specFor(p, emptySet(), p.spots[0], t0.position, h0, 7)!!
        val env = FlightEnvelope.of(p.area, p.spots.map { it.position })
        fun inp(now: Long) = ok.copy(t = sim.telemetry().copy(batteryPct = 90, cameraMode = CameraMode.PHOTO), planRevision = 7, envelope = env, spotsDone = done(now), edges = edges(now),
            topMs = LineSupervisor.MAX_SPEED_MS, wallMs = System.currentTimeMillis())
        val g = AutoStickGuard().apply { turnOn() }
        assertNull(g.arm(0, inp(0)))
        assertNull(g.start(Motion.Line(spec), 0, inp(0)))
        val photos = ArrayList<Int>()
        var fastest = 0.0
        var now = 0L
        var vsOn = false
        while (now < 180_000 && !until(g) && !g.auth.latched) {
            val o = g.tick(inp(now), now)
            o.shootSpot?.let { photos += it }
            if (o.virtualSticks && !vsOn) { assertNull(sim.setVirtualSticks(true)); vsOn = true; g.enableVerified(now) }
            else if (!o.virtualSticks && vsOn) { sim.setVirtualSticks(false); vsOn = false; g.offVerified(now) }
            o.send?.let { if (vsOn) { assertNull(sim.sendSticks(it)); g.sendAcked(); fastest = maxOf(fastest, kotlin.math.hypot(it.forwardMs, it.rightMs)) } }
            sim.step(0.1); now += 100
        }
        return Triple(photos, fastest, g)
    }

    @Test fun demoLineAsksForEachPhotoOnceInOrderAndStopsAtTheEnd() {
        val (photos, fastest, g) = fly()
        assertEquals(g.reason ?: "", Authority.ARRIVED, g.auth)
        assertEquals((0..5).toList(), photos)
        assertTrue("used the line speed: $fastest", fastest > StickCommand.MAX_HORIZONTAL_MS && fastest <= LineSupervisor.MAX_SPEED_MS + 1e-9)
    }

    @Test fun lastPhotoSavedCompletesTheLineAndNamesMissedSpots() {
        var arrivedAt = Long.MAX_VALUE
        val (_, _, g) = fly(done = { now -> if (now > arrivedAt) setOf(0, 1, 3, 4, 5) else emptySet() },
            until = { g -> if (g.auth == Authority.ARRIVED && arrivedAt == Long.MAX_VALUE) arrivedAt = 0L; g.auth == Authority.CAPTURED })
        assertEquals(g.reason ?: "", Authority.CAPTURED, g.auth)
        assertTrue(g.note!!, "5 of 6" in g.note!! && "spots 3" in g.note!!)
    }

    @Test fun aStickTouchMidLineCancelsAndNoPhotoFollows() {
        var touched = false
        val (photos, _, g) = fly(edges = { now -> if (now == 12_000L) { touched = true; PilotEdges(stickMoved = true) } else PilotEdges() },
            until = { g -> g.auth == Authority.CANCELING || g.auth == Authority.LOCKED })
        assertTrue(touched)
        assertTrue(g.auth == Authority.CANCELING || g.auth == Authority.LOCKED)
        assertEquals("You moved the sticks.", g.reason)
        // cancel: the photos asked for stop with it
        assertTrue(photos.size < 6)
        assertNull(g.tick(ok, 200_000).shootSpot)
    }
}
