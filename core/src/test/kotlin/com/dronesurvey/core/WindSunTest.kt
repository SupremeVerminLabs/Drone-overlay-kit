package com.dronesurvey.core

import java.time.Instant
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindSunTest {
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test fun fitGoesThroughDjisOwnSpeedAndTiltFigures() {
        assertEquals(16.0, WindAloft.speedMs(40.0, DroneModel.MINI_2)!!, 0.01)
        assertEquals(10.0, WindAloft.speedMs(25.0, DroneModel.MINI_2)!!, 0.01)
        assertEquals(19.0, WindAloft.speedMs(35.0, DroneModel.MAVIC_AIR_2)!!, 0.01)
        assertEquals(12.0, WindAloft.speedMs(20.0, DroneModel.MAVIC_AIR_2)!!, 0.01)
        assertEquals(0.0, WindAloft.speedMs(0.0, DroneModel.MINI_2)!!, 1e-9)
        assertNull("no figures for other drones", WindAloft.speedMs(10.0, DroneModel.OTHER))
        // the lighter Mini 2 leans further than the Air 2 in the same wind
        assertTrue(WindAloft.tiltDeg(8.0, DroneModel.MINI_2)!! > WindAloft.tiltDeg(8.0, DroneModel.MAVIC_AIR_2)!!)
    }

    private fun hover(pitch: Double, roll: Double, yaw: Double, h: Double = 40.0, speed: Double = 0.0) = Telemetry(
        connected = true, stateFresh = true, model = DroneModel.MINI_2, flying = true, motorsOn = true, heightM = h,
        aircraftYawDeg = yaw, aircraftPitchDeg = pitch, aircraftRollDeg = roll, velN = speed)

    private fun feed(e: WindAloft.Estimator, t: Telemetry, seconds: Int, start: Long = 1_000_000L): WindReading? {
        var r: WindReading? = null
        for (i in 0..seconds * 10) r = e.feed(t, start + i * 100L)
        return r
    }

    @Test fun readsSpeedAndDirectionAfterFiveSecondsOfHovering() {
        val tilt = WindAloft.tiltDeg(7.0, DroneModel.MINI_2)!!
        // facing east, leaning to its left (north): the wind comes from the north
        val e = WindAloft.Estimator()
        assertNull("not before 5 s", feed(e, hover(0.0, -tilt, 90.0), 3))
        val r = feed(e, hover(0.0, -tilt, 90.0), 6)!!
        assertEquals(7.0, r.speedMs, 0.05)
        assertTrue("from ${r.fromDeg}", abs(Geo.norm180(r.fromDeg)) < 1.0)
        assertEquals("N", WindAloft.compass(r.fromDeg))
        // facing north, nose down: wind from the north too
        assertEquals(0.0, Geo.norm180(feed(WindAloft.Estimator(), hover(-tilt, 0.0, 0.0), 6)!!.fromDeg), 1.0)
    }

    @Test fun noReadingWhileMovingLowOrForAnUnknownDrone() {
        assertNull(feed(WindAloft.Estimator(), hover(-10.0, 0.0, 0.0, speed = 3.0), 6))
        assertNull(feed(WindAloft.Estimator(), hover(-10.0, 0.0, 0.0, h = 2.0), 6))
        assertNull(feed(WindAloft.Estimator(), hover(-10.0, 0.0, 0.0).copy(model = DroneModel.OTHER), 6))
        // a stop in the middle starts the 5 s over
        val e = WindAloft.Estimator()
        feed(e, hover(-10.0, 0.0, 0.0), 3)
        assertNull(e.feed(hover(-10.0, 0.0, 0.0, speed = 3.0), 1_004_000L))
        assertNull(feed(e, hover(-10.0, 0.0, 0.0), 3, 1_004_100L))
    }

    @Test fun warnsNearTheLimitAndAboveTheForecast() {
        val t = hover(0.0, 0.0, 0.0)
        fun r(v: Double) = WindReading(v, 0.0, 60.0, 10.0, 0L, false)
        val calmForecast = Weather(10.0, 0.0, 0, 2.0, 3.0, 3.0, 4.0, 0.0, 20_000.0)
        assertEquals(Severity.DANGER, WindAloft.warnings(r(11.0), t, null, 1000L).single().severity)
        assertEquals(Severity.CAUTION, WindAloft.warnings(r(8.0), t, null, 1000L).single().severity)
        assertTrue(WindAloft.warnings(r(6.5), t, calmForecast, 1000L).single().text.contains("stronger than the forecast"))
        assertTrue(WindAloft.warnings(r(4.0), t, calmForecast, 1000L).isEmpty())
        assertTrue("pretend demo wind isn't compared with the real forecast", WindAloft.warnings(r(5.5), t.copy(model = DroneModel.DEMO), calmForecast, 1000L).isEmpty())  // 5.5 m/s: under 70% of the Air 2 limit that the demo now uses
        assertTrue("old readings stay quiet", WindAloft.warnings(r(11.0), t, null, WindAloft.WARN_AGE_MS + 1).isEmpty())
        assertTrue("not on the ground", WindAloft.warnings(r(11.0), t.copy(flying = false), null, 1000L).isEmpty())
        // between 260 ft (3) and 400 ft (4): 100 m is half way
        assertEquals(3.5, WindAloft.forecastAt(calmForecast, 100.0)!!, 1e-9)
    }

    @Test fun demoDroneLeansIntoItsWind() {
        val sim = DemoSim(LatLon(47.6, -122.3))
        sim.windMs = 6.0; sim.windFromDeg = 225.0
        sim.holdHere(); sim.step(0.1)
        val e = WindAloft.Estimator()
        var r: WindReading? = null
        for (i in 0..60) r = e.feed(sim.telemetry(), 1_000_000L + i * 100L)
        assertNotNull(r)
        assertEquals(6.0, r!!.speedMs, 0.1)
        assertEquals("SW", WindAloft.compass(r.fromDeg))
    }

    @Test fun sunPositionMatchesKnownValues() {
        // Seattle, June solstice, near solar noon: 90 - 47.6 + 23.44 = 65.8 degrees, due south
        val (e, a) = Sun.position(LatLon(47.6, -122.33), ms("2026-06-21T20:12:00Z"))
        assertEquals(65.8, e, 1.0); assertEquals(180.0, a, 5.0)
        // midnight in Seattle: down
        assertTrue(Sun.position(LatLon(47.6, -122.33), ms("2026-12-29T08:00:00Z")).first < 0)
        // sunrise side: mid-morning in winter the sun is in the south-east
        assertEquals("SE", WindAloft.compass(Sun.position(LatLon(47.6, -122.33), ms("2026-12-29T18:00:00Z")).second))
    }

    @Test fun sunCallForMapping() {
        val sea = LatLon(47.6, -122.33)
        assertEquals(Verdict.GO, Sun.call(sea, ms("2026-06-21T20:00:00Z")).verdict)
        assertEquals(Verdict.NO_GO, Sun.call(sea, ms("2026-12-29T08:00:00Z")).verdict)
        // a winter afternoon in Seattle: under 20 degrees all day
        val low = Sun.call(sea, ms("2026-12-29T22:00:00Z"))
        assertEquals(Verdict.CAUTION, low.verdict); assertTrue(low.reasons.single(), low.reasons.single().contains("times as long"))
        assertEquals(Verdict.UNKNOWN, Sun.call(null, 0L).verdict)
        assertEquals(1.0, Sun.shadowRatio(45.0), 1e-9)
    }
}
