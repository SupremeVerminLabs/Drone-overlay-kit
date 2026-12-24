package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Acceptance M02 (Astra pack 02), the pure-Kotlin half: a missing ground height is carried as "unknown", never as a made-up
 * zero that looks like a real answer. The emulator half (network off, Elevation answers null) is in app androidTest
 * ElevationOfflineTest.
 */
class ElevationRulesTest {
    private val kml = """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>M02</name>
<Placemark><name>Clamped</name><Point><coordinates>-120.8388,38.9100,0</coordinates></Point></Placemark>
<Placemark><name>Relative</name><Point><altitudeMode>relativeToGround</altitudeMode><coordinates>-120.8350,38.9071,12</coordinates></Point></Placemark>
<Placemark><name>Absolute, no altitude</name><Point><altitudeMode>absolute</altitudeMode><coordinates>-120.8400,38.9050</coordinates></Point></Placemark>
<Placemark><name>Line anchor</name><LineString><coordinates>-120.842,38.905 -120.836,38.909</coordinates></LineString></Placemark>
</Document></kml>"""

    @Test fun m02_noGroundHeightGivesHeightUnknownForEveryPin() {
        val doc = Kml.parse(kml.toByteArray())
        val pins = ArPins.fromDocument("m02", doc, ground = { null }, homeGroundM = null)
        assertTrue("expected pins from the test KML, got ${pins.size}", pins.size >= 3)
        for (p in pins) assertFalse("pin '${p.name}' claims a known height (${p.heightAboveHomeM} m) with no ground data", p.heightKnown)
        // the home ground alone known: still unknown for clamped/relative pins, whose own ground is missing
        val halfKnown = ArPins.fromDocument("m02", doc, ground = { null }, homeGroundM = 800.0)
        for (p in halfKnown.filter { it.name != "Absolute, no altitude" }) assertFalse("pin '${p.name}' claims a known height with only the home ground", p.heightKnown)
        assertFalse(halfKnown.first { it.name == "Absolute, no altitude" }.heightKnown)
    }

    @Test fun m02_knownGroundGivesKnownHeight() {
        val doc = Kml.parse(kml.toByteArray())
        val pins = ArPins.fromDocument("m02", doc, ground = { 812.0 }, homeGroundM = 800.0)
        val clamped = pins.first { it.name == "Clamped" }
        assertTrue(clamped.heightKnown); assertEquals(12.0, clamped.heightAboveHomeM, 1e-9)
        val rel = pins.first { it.name == "Relative" }
        assertTrue(rel.heightKnown); assertEquals(24.0, rel.heightAboveHomeM, 1e-9)
    }

    @Test fun m02_heightAboveHomeFlagsEveryGuess() {
        for (mode in AltitudeMode.values()) {
            val (_, known) = ArPins.heightAboveHome(mode, coordAltM = null, pinGroundM = null, homeGroundM = null)
            assertFalse("$mode with no heights at all must be flagged as a guess", known)
        }
        // a real zero (sea level, or the same ground as home) is still a known zero
        val (h, known) = ArPins.heightAboveHome(AltitudeMode.CLAMP_TO_GROUND, null, 0.0, 0.0)
        assertTrue(known); assertEquals(0.0, h, 0.0)
    }

    @Test fun m02_telemetryDefaultsAreUnknownNotZero() {
        val t = Telemetry()
        assertNull("height", t.heightM)
        assertNull("battery", t.batteryPct)
        assertNull("distance from home", t.distanceFromHomeM)
        assertNull("position", t.position)
        assertNull("home", t.home)
        assertNull("GPS level", t.gpsLevel)
        assertNull("satellites", t.satellites)
        assertNull("gimbal pitch", t.gimbalPitchDeg)
        assertNull("heading", t.aircraftYawDeg)
        assertNull("uplink", t.uplinkPct)
        assertNull("downlink", t.downlinkPct)
        assertNull("no camera pose without position/height/heading", t.cameraPose())
        // connected but nothing reported yet: still unknown
        val linked = Telemetry(connected = true, stateFresh = true)
        assertNull(linked.heightM); assertNull(linked.batteryPct); assertNull(linked.distanceFromHomeM)
    }

    @Test fun m02_pointQueryNoDataIsNullButRealZeroIsKept() {
        assertNull(Usgs3dep.parsePointQuery("""{"value":-1000000}"""))
        assertNull(Usgs3dep.parsePointQuery(""))
        assertNull(Usgs3dep.parsePointQuery("""{"error":{"code":500}}"""))
        assertEquals(0.0, Usgs3dep.parsePointQuery("""{"value":0}""")!!, 0.0)
    }
}
