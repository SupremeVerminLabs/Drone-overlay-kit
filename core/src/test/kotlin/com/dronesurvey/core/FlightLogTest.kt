package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightLogTest {
    private val home = LatLon(38.9071, -120.8388)
    private val t0 = 1_800_000_000_000L
    private fun ground(battery: Int = 95) = Telemetry(connected = true, stateFresh = true, model = DroneModel.MAVIC_AIR_2, position = home, home = home, homeSet = true, heightM = 0.0, batteryPct = battery)
    private fun air(eastM: Double, h: Double, battery: Int) = ground(battery).copy(flying = true, position = Geo.fromEastNorth(home, eastM, 0.0), heightM = h,
        batterySerial = "SN1", batteryCycles = 12, batteryLifePct = 97)

    private fun flown(): Flight {
        val r = FlightRecorder()
        assertNull(r.observe(ground(), t0, false))
        for (i in 0..60) assertNull(r.observe(air(i * 2.0, if (i < 30) i.toDouble() else 60.0 - i, 95 - i / 10), t0 + i * 1000L, false))
        return r.observe(ground(89), t0 + 61_000, false)!!
    }

    @Test fun recordsOneFlight() {
        val f = flown()
        assertTrue(f.landed); assertFalse(f.demo)
        assertEquals(61, f.durationSec); assertEquals(0.0, Geo.distanceM(home, f.takeoff!!), 0.01)
        assertEquals(30.0, f.maxHeightM!!, 0.01); assertEquals(120.0, f.maxDistanceM!!, 0.5)
        assertEquals(95, f.startBatteryPct); assertEquals(89, f.endBatteryPct)
        assertEquals("SN1", f.batterySerial); assertNull("not reported is not zero", f.batteryCapacityMah)
        // samples 2 m apart are thinned to a point every 5 m or more
        assertEquals(21, f.track.size)
    }

    @Test fun aShortDropoutKeepsTheFlightTogether() {
        val r = FlightRecorder()
        r.observe(ground(), t0, false); r.observe(air(0.0, 5.0, 90), t0 + 1000, false)
        assertNull(r.observe(Telemetry(), t0 + 2000, false))
        assertNull(r.observe(air(9.0, 5.0, 89).copy(stateFresh = false), t0 + 60_000, false))
        assertNull(r.observe(air(9.0, 5.0, 88), t0 + 120_000, false))
        assertEquals(t0 + 1000, r.current!!.startMs)
    }

    @Test fun aLandingMissedInADropoutEndsWhenLastSeen() {
        val r = FlightRecorder()
        r.observe(ground(), t0, false); r.observe(air(0.0, 5.0, 90), t0 + 1000, false); r.observe(air(0.0, 5.0, 90), t0 + 9000, false)
        assertEquals(t0 + 9000, r.observe(ground(), t0 + 300_000, false)!!.endMs)
    }

    @Test fun aLongGapStartsANewFlightAndTheFirstIsNotCalledLanded() {
        val r = FlightRecorder()
        r.observe(ground(), t0, false); r.observe(air(0.0, 5.0, 90), t0 + 1000, false)
        val first = r.observe(air(0.0, 5.0, 99), t0 + 3_600_000, false)
        assertFalse(first!!.landed)
        assertEquals(t0 + 3_600_000, r.current!!.startMs)
        assertNull("its take-off wasn't seen", r.current!!.takeoff)
    }

    @Test fun savedFlightReadsBackTheSame() {
        val f = flown().copy(takeoff = home)
        val back = FlightLogFormat.fromJson(FlightLogFormat.toJson(f))!!
        assertEquals(f.copy(track = emptyList(), maxHeightM = null, maxDistanceM = null), back.copy(track = emptyList(), maxHeightM = null, maxDistanceM = null))
        assertEquals(f.track.size, back.track.size)
        assertEquals(f.track.last().at.lon, back.track.last().at.lon, 1e-6)
        assertNull(FlightLogFormat.fromJson("{\"start\":1"))
        val bare = Flight(t0, t0, true, "x", null, track = listOf(TrackPoint(0, home, null)))
        assertEquals(bare, FlightLogFormat.fromJson(FlightLogFormat.toJson(bare)))
    }

    @Test fun batteryBookLeavesOutDemoAndGroupsBySerial() {
        val f = flown()
        val other = f.copy(startMs = t0 + 1_000_000, endMs = t0 + 1_060_000, batterySerial = null)
        val b = FlightLogFormat.batteries(listOf(other, f, f.copy(startMs = t0 - 100_000, endMs = t0 - 40_000), f.copy(demo = true)))
        assertEquals(listOf(null, "SN1"), b.map { it.serial })
        assertEquals(2, b[1].flights.size); assertEquals(121, b[1].totalSec)
    }

    @Test fun simulatorFlightsCountAsPractice() {
        val r = FlightRecorder()
        r.observe(air(0.0, 5.0, 90).copy(simulatorActive = true), t0, false)
        assertTrue(r.current!!.demo)
    }

    @Test fun exports() {
        val f = flown().copy(drone = "Air 2, blue & \"mine\"")
        val csv = FlightLogFormat.csv(listOf(f)).split("\r\n")
        assertEquals(22, csv[0].split(",").size)
        assertTrue(csv[1], csv[1].contains("\"Air 2, blue & \"\"mine\"\"\"") && csv[1].endsWith(",SN1,12,97,,,,,,,"))
        for (x in listOf(FlightLogFormat.gpx(f), FlightLogFormat.kml(f)))
            assertNotNull(javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(x.byteInputStream()))
        assertEquals(21, Regex("<trkpt ").findAll(FlightLogFormat.gpx(f)).count())
        assertTrue(FlightLogFormat.kml(f).contains("relativeToGround"))
        assertTrue(FlightLogFormat.kml(f.copy(track = f.track + TrackPoint(99, home, null))).contains("clampToGround"))
    }
}
