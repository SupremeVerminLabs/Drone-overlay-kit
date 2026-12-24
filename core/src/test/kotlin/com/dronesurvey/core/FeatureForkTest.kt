package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureForkTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun flying(pos: LatLon, h: Double, bat: Int = 80, link: Int = 90) = Telemetry(
        connected = true, stateFresh = true, flying = true, position = pos, heightM = h, home = home, homeSet = true,
        batteryPct = bat, uplinkPct = link, downlinkPct = link, aircraftYawDeg = 90.0, gimbalPitchDeg = -30.0,
    )

    // ---- flight log ----

    @Test fun recorderThinsHoversButKeepsAPointEveryFewSeconds() {
        val r = FlightLogRecorder("f1", 1000)
        assertTrue(r.add(flying(home, 10.0), 1000))
        assertFalse(r.add(flying(home, 10.0), 2000))           // hovering, 1 s later: skipped
        assertTrue(r.add(flying(home, 10.0), 7000))            // still hovering, but 6 s later: kept
        assertTrue(r.add(flying(Geo.destination(home, 90.0, 10.0), 12.0), 7500))   // moved 10 m
        assertFalse(r.add(flying(home, 10.0), 7500))           // same time again: skipped
        assertEquals(3, r.snapshot().points.size)
    }

    @Test fun recorderIgnoresSnapshotsWithNoPosition() {
        val r = FlightLogRecorder("f1", 0)
        assertFalse(r.add(Telemetry(connected = true, flying = true), 0))
        assertNull(r.addPhoto(Telemetry(connected = true, flying = true), null, 0))
    }

    @Test fun csvRoundTripKeepsPointsAndPhotos() {
        val r = FlightLogRecorder("2026-12-24-1200", 1_766_577_600_000, "Mavic Air 2")
        for (i in 0..5) r.add(flying(Geo.destination(home, 45.0, i * 20.0), 30.0 + i, 90 - i), 1_766_577_600_000 + i * 2000L)
        val t = flying(Geo.destination(home, 45.0, 100.0), 60.0)
        val fp = FootprintCalc.compute(t.cameraPose()!!, CameraFov.of(DroneModel.MAVIC_AIR_2, CameraMode.PHOTO))
        assertNotNull(r.addPhoto(t, fp, 1_766_577_612_000))
        val log = r.snapshot()
        val back = FlightLogFormat.fromCsv(FlightLogFormat.toCsv(log))!!
        assertEquals(log.id, back.id)
        assertEquals(log.startMs, back.startMs)
        assertEquals("Mavic Air 2", back.model)
        assertEquals(6, back.points.size)
        assertEquals(30.0, back.points.first().heightM!!, 0.05)
        assertEquals(85, back.points.last().batteryPct)
        assertEquals(log.points.last().position.lat, back.points.last().position.lat, 1e-6)
        assertEquals(1, back.photos.size)
        assertEquals(fp!!.outline.size, back.photos.first().footprint.size)
        assertEquals(fp.center!!.lon, back.photos.first().center!!.lon, 1e-6)
        assertEquals(10, back.durationSec)
        assertEquals(100.0, back.pathLengthM, 1.0)
    }

    @Test fun csvReaderSkipsBadRowsAndRefusesOtherFiles() {
        assertNull(FlightLogFormat.fromCsv("lat,lon\n1,2\n"))
        val log = FlightLogFormat.fromCsv("# DroneSurvey flight log,x,5,\ntime_utc,...\nnot,a,row\n")!!
        assertEquals(0, log.points.size)
    }

    @Test fun gpxAndKmlCarryTheTrackAndPhotos() {
        val r = FlightLogRecorder("f", 0)
        r.add(flying(home, 20.0), 0); r.add(flying(Geo.destination(home, 0.0, 30.0), 25.0), 1000)
        val t = flying(Geo.destination(home, 0.0, 30.0), 25.0)
        r.addPhoto(t, FootprintCalc.compute(t.cameraPose()!!, CameraFov.of(DroneModel.MINI_2, CameraMode.PHOTO)), 1500)
        val log = r.snapshot()
        val gpx = FlightLogFormat.toGpx(log, takeoffGroundM = 700.0)
        assertEquals(2, Regex("<trkpt ").findAll(gpx).count())
        assertTrue(gpx.contains("<ele>720.0</ele>"))
        assertTrue(gpx.contains("<wpt "))
        assertFalse(FlightLogFormat.toGpx(log).contains("<ele>"))   // no ground height, no made-up elevation
        val kml = FlightLogFormat.toKml(log)
        assertTrue(kml.contains("<LineString>"))
        assertTrue(kml.contains("<Polygon>"))
        assertTrue(kml.contains("Photo 1"))
    }

    // ---- terrain ----

    @Test fun heightAboveGroundUsesBothGroundHeights() {
        assertEquals(40.0, Terrain.aboveGroundM(60.0, 700.0, 720.0)!!, 1e-9)
        assertNull(Terrain.aboveGroundM(60.0, null, 720.0))
        assertNull(Terrain.aboveGroundM(60.0, 700.0, null))
    }

    @Test fun samplesIncludeBothEndsInOrder() {
        val b = Geo.destination(home, 30.0, 500.0)
        val s = Terrain.samples(home, b)
        assertEquals(0.0, s.first().first, 0.0)
        assertEquals(1.0, s.last().first, 0.0)
        assertEquals(b.lat, s.last().second.lat, 1e-7)
        assertEquals(21, s.size)   // 500 m / 25 m
        assertTrue(s.zipWithNext().all { (a, c) -> c.first > a.first })
    }

    @Test fun lineOfSightClearCloseBlockedAndUnknown() {
        fun ground(mid: Double?) = listOf(0.0 to 700.0, 0.25 to 700.0, 0.5 to mid, 0.75 to 700.0, 1.0 to 700.0)
        // line from 701.5 to 801.5: at the middle it is at 751.5
        assertEquals(SightState.CLEAR, Terrain.lineOfSight(701.5, 801.5, ground(720.0), 400.0).state)
        assertEquals(SightState.CLOSE, Terrain.lineOfSight(701.5, 801.5, ground(745.0), 400.0).state)
        val blocked = Terrain.lineOfSight(701.5, 801.5, ground(760.0), 400.0)
        assertEquals(SightState.BLOCKED, blocked.state)
        assertEquals(0.5, blocked.worstAt!!, 0.0)
        assertTrue(blocked.minClearanceM!! < 0)
        // one of three inside points unknown is too many to call it
        assertEquals(SightState.UNKNOWN, Terrain.lineOfSight(701.5, 801.5, ground(null), 400.0).state)
        assertEquals(SightState.UNKNOWN, Terrain.lineOfSight(null, 801.5, ground(720.0), 400.0).state)
    }

    @Test fun earthCurveMattersOnlyOverLongLines() {
        val flat = listOf(0.0 to 0.0, 0.5 to 0.0, 1.0 to 0.0)
        // 20 km at 10 m both ends: the bulge in the middle is about 5.9 m with the 4/3 earth
        val far = Terrain.lineOfSight(10.0, 10.0, flat, 20_000.0)
        assertEquals(10.0 - 5.9, far.minClearanceM!!, 0.1)
        val near = Terrain.lineOfSight(10.0, 10.0, flat, 500.0)
        assertEquals(10.0, near.minClearanceM!!, 0.01)
    }

    @Test fun radioHorizonAt100mIsAbout41km() {
        assertEquals(41_200.0, Terrain.radioHorizonM(100.0), 300.0)
        assertEquals(0.0, Terrain.radioHorizonM(-1.0), 0.0)
    }

    // ---- call-outs ----

    @Test fun calloutsSpeakOncePerStepAndNotAtTakeoff() {
        val c = CalloutTracker()
        assertEquals(emptyList<String>(), c.update(flying(home, 0.5, bat = 76)))   // first snapshot only primes
        assertEquals(emptyList<String>(), c.update(flying(home, 20.0, bat = 72)))
        assertEquals(listOf("100 feet"), c.update(flying(home, 31.0, bat = 72)))
        assertEquals(emptyList<String>(), c.update(flying(home, 32.0, bat = 72)))
        assertEquals(listOf("Battery 69 percent"), c.update(flying(home, 32.0, bat = 69)))
        assertEquals(emptyList<String>(), c.update(flying(home, 25.0, bat = 69)))   // going down says nothing
        assertEquals(emptyList<String>(), c.update(flying(home, 31.0, bat = 69)))   // back up to a step already passed
        val far = Geo.destination(home, 0.0, 160.0)                                  // 525 ft
        assertEquals(listOf("500 feet out"), c.update(flying(far, 31.0, bat = 69)))
        assertEquals(listOf("Weak signal"), c.update(flying(far, 31.0, bat = 69, link = 20)))
        assertEquals(emptyList<String>(), c.update(flying(far, 31.0, bat = 69, link = 15)))
    }

    @Test fun calloutsSayAbove400Once() {
        val c = CalloutTracker(CalloutPrefs(height = false))
        c.update(flying(home, 110.0))
        assertEquals(listOf("Above 400 feet"), c.update(flying(home, 123.0)))
        assertEquals(emptyList<String>(), c.update(flying(home, 125.0)))
    }

    @Test fun calloutsStartFreshAfterLanding() {
        val c = CalloutTracker()
        c.update(flying(home, 10.0, bat = 50)); c.update(flying(home, 10.0, bat = 45))
        assertEquals(emptyList<String>(), c.update(flying(home, 0.0, bat = 45).copy(flying = false)))
        assertEquals(emptyList<String>(), c.update(flying(home, 0.0, bat = 39)))     // new flight: primes again
    }
}
