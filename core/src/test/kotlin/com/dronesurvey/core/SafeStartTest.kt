package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Safe start (feature fork): field missions start with a climb straight above the takeoff, and a leg climbs or comes down on
 * its way (since Dec 31; it no longer climbs first). Synthetic centre.
 */
class SafeStartTest {
    private val home = LatLon(40.0, -105.0)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)
    private fun t(pos: LatLon, h: Double, yaw: Double = 0.0) = Telemetry(
        connected = true, stateFresh = true, position = pos, heightM = h, home = home, homeSet = true, aircraftYawDeg = yaw,
        flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90,
    )

    // ---------------- how a leg flies ----------------

    @Test fun aHigherSpotIsClimbedToWhileMovingAcross() {
        // Dec 31 (Vermin: "it shouldnt pause anywhere its not told to"): the climb is flown on the way, not first
        val spec = LegSpec(0, "1", at(0.0, 40.0), 50.0, home, 3.0, 1)
        val s = LegSupervisor.step(spec, t(home, 3.0), 0, 0, LegSupervisor.Progress())
        assertNull(s.fault)
        assertTrue("forward: ${s.command.forwardMs}", s.command.forwardMs > 0.1)
        assertTrue("climbing: ${s.command.upMs}", s.command.upMs > 0.5)
    }

    @Test fun aLowerSpotIsComeDownToOnTheWayAndOverIt() {
        val spec = LegSpec(0, "1", at(0.0, 40.0), 20.0, home, 50.0, 1)
        val s = LegSupervisor.step(spec, t(home, 50.0), 0, 0, LegSupervisor.Progress())
        assertNull(s.fault)
        assertTrue("coming down on the way: ${s.command.upMs}", s.command.upMs < -0.1)
        assertTrue(s.command.forwardMs > 0.1)
        // over the spot with height still to lose: straight down
        val over = LegSupervisor.step(spec, t(at(0.0, 39.5), 50.0), 1_000, 0, LegSupervisor.Progress())
        assertTrue("coming down: ${over.command.upMs}", over.command.upMs < -0.5)
        assertEquals(0.0, over.command.forwardMs, 1e-9)
    }

    @Test fun aStraightUpClimbIsNotStoppedAsNotGettingCloser() {
        val spec = LegSpec(0, "1", home, 50.0, home, 3.0, 1)
        val p = LegSupervisor.Progress()
        var h = 3.0
        var ms = 0L
        while (h < 48.0) {
            val s = LegSupervisor.step(spec, t(home, h), ms, 0, p)
            assertNull("at ${h} m: ${s.fault}", s.fault)
            h += 1.0; ms += 1_000
        }
    }

    @Test fun aClimbThatStallsIsStopped() {
        val spec = LegSpec(0, "1", home, 50.0, home, 3.0, 1)
        val p = LegSupervisor.Progress()
        assertNull(LegSupervisor.step(spec, t(home, 10.0), 0, 0, p).fault)
        assertNull(LegSupervisor.step(spec, t(home, 10.0), 5_000, 0, p).fault)
        assertNotNull("no height gained for over 6 s", LegSupervisor.step(spec, t(home, 10.0), 6_500, 0, p).fault)
    }

    @Test fun appTimeFliesTheClimbOnTheWayAcross() {
        val m = Mission(
            version = 1, name = "t", createdBy = "t", createdAt = "t", drone = DroneModel.MAVIC_AIR_2, droneName = "MAVIC_AIR_2",
            takeoff = MissionTakeoff(home, null), settings = MissionSettings(),
            route = listOf(MissionWaypoint(0, at(0.0, 40.0), 50.0, speedMps = 2.0)), items = emptyList(),
        )
        // 40 m at 2 m/s (the 50 m climb at 3 m/s fits inside it), then the stop: slowing from 2 m/s and the stop's time
        assertEquals(20.0 + 2.0 / FlightFeel.NORMAL.accelMs2 + MissionCheck.SECONDS_PER_STOP, m.appTimeS, 1e-6)
        // Smooth climbs at 2 m/s, so the climb is the longer part
        assertEquals(25.0 + 2.0 / FlightFeel.SMOOTH.accelMs2 + MissionCheck.SECONDS_PER_STOP, m.timeS(5.0, FlightFeel.SMOOTH), 1e-6)
    }

    // ---------------- field missions ----------------

    private val square = listOf(at(20.0, 60.0), at(80.0, 60.0), at(80.0, 120.0), at(20.0, 120.0))

    @Test fun fieldMissionsStartWithAClimbStraightAboveTheTakeoff() {
        val r = FieldPlanner.build(FieldDraft(FieldMode.SCAN, takeoff = home, points = square, aglM = 30.0), { null }, "t", 1_766_620_800_000)
        val m = r.mission!!
        val climb = m.route[0]
        assertTrue(Geo.distanceM(home, climb.position) < 0.01)
        assertEquals(50.0, climb.altM, 1e-9)
        assertTrue(climb.actions.isEmpty())
        assertEquals(30.0, m.route[1].altM, 1e-9)
        assertEquals((0 until m.route.size).toList(), m.route.map { it.index })
        assertEquals(50.0, m.settings.safeStartM!!, 1e-9)
        assertTrue(r.notes.any { it.startsWith("Safe start") })
        // written and read back
        val back = MissionFormat.parse(MissionFormat.write(m))
        assertEquals(50.0, back.settings.safeStartM!!, 1e-9)
        assertEquals(m.route.size, back.route.size)
    }

    @Test fun theClimbGoesToTheFirstSpotsHeightWhenThatIsHigher() {
        val m = FieldPlanner.build(FieldDraft(FieldMode.SCAN, takeoff = home, points = square, aglM = 80.0), { null }, "t", 0).mission!!
        assertEquals(80.0, m.route[0].altM, 1e-9)
    }

    @Test fun plainSpotsOnTheWayOutStayAtTheClimbHeight() {
        val far = listOf(at(0.0, 300.0), at(60.0, 300.0), at(60.0, 360.0), at(0.0, 360.0))
        val m = FieldPlanner.build(FieldDraft(FieldMode.SCAN, takeoff = home, points = far, aglM = 20.0), { null }, "t", 0).mission!!
        val firstPhoto = m.route.indexOfFirst { it.takesPhoto }
        assertTrue(firstPhoto > 1)
        for (i in 1 until firstPhoto) assertEquals("spot ${i + 1}", 50.0, m.route[i].altM, 1e-9)
        assertEquals(20.0, m.route[firstPhoto].altM, 1e-9)
    }

    @Test fun offMeansNoClimbSpotAndANote() {
        val r = FieldPlanner.build(FieldDraft(FieldMode.SCAN, takeoff = home, points = square, aglM = 30.0, safeStartM = null), { null }, "t", 0)
        val m = r.mission!!
        assertTrue(m.route[0].takesPhoto || Geo.distanceM(home, m.route[0].position) > 2.0)
        assertTrue(r.notes.any { it.startsWith("Safe start is off") })
        val back = MissionFormat.parse(MissionFormat.write(m))
        assertNull(back.settings.safeStartM)
        assertTrue("written as null so the planner keeps it off", back.settings.safeStartSaid)
    }

    @Test fun aFirstSpotAlreadyOverTheTakeoffAddsNothing() {
        val wp = listOf(FieldPoint(home, 30.0), FieldPoint(at(0.0, 20.0), 30.0))
        val m = FieldPlanner.build(FieldDraft(FieldMode.WAYPOINTS, takeoff = home, waypoints = wp), { null }, "t", 0).mission!!
        assertEquals(2, m.route.size)
        assertTrue(abs(m.route[0].altM - 30.0) < 1e-9)
    }
}
