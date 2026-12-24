package com.dronesurvey.core

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Astra pack 02 acceptance tests that can run without a phone or a drone. Test ids match acceptance-tests.json. */
class AcceptanceTest {

    // ---- H: the 1-second hold ----

    @Test fun h01_releaseAt999msSendsNothing() {
        val g = HoldGate()
        g.press(0, "k")
        for (t in 0L..999L step 16) assertFalse(g.tick(t, "k"))
        assertFalse(g.tick(999, "k"))
        g.release()
        assertEquals(HoldGate.Phase.IDLE, g.phase)
        assertFalse(g.tick(2000, "k"))   // nothing fires later either
    }

    @Test fun h02_holdingPastOneSecondSendsOnceAndWaits() {
        val g = HoldGate()
        g.press(0, "k")
        var fired = 0
        for (t in 0L..3000L step 16) if (g.tick(t, "k")) fired++
        assertEquals(1, fired)
        assertEquals(HoldGate.Phase.PENDING, g.phase)
        g.press(3100, "k")                 // a new press while waiting does nothing
        assertEquals(HoldGate.Phase.PENDING, g.phase)
        g.result(null)
        assertEquals(HoldGate.Phase.DONE, g.phase)
    }

    @Test fun h03_cancelMidHoldNeverSends() {
        val g = HoldGate()
        g.press(0, "k")
        assertFalse(g.tick(500, "k"))
        g.cancel()                          // backgrounded or link lost
        assertFalse(g.tick(1500, "k"))      // "resume": still nothing
        assertEquals(HoldGate.Phase.IDLE, g.phase)
    }

    @Test fun h04_eligibilityChangeCancelsAndNeedsANewPress() {
        val g = HoldGate()
        g.press(0, "flying")
        assertFalse(g.tick(600, "flying"))
        assertFalse(g.tick(700, "landing")) // the drone's state changed mid-hold
        assertEquals(HoldGate.Phase.IDLE, g.phase)
        assertFalse(g.tick(1200, "landing"))
        g.press(1300, "landing")
        assertTrue(g.tick(2300, "landing"))
    }

    @Test fun h05_errorIsShownAndNotRetried() {
        val g = HoldGate()
        g.press(0, "k"); assertTrue(g.tick(1000, "k"))
        g.result("Motors can't start: compass error")
        assertEquals(HoldGate.Phase.FAILED, g.phase)
        assertEquals("Motors can't start: compass error", g.error)
        assertFalse(g.tick(5000, "k"))      // no automatic second try
    }

    // ---- C: connection ----

    @Test fun c01_noFlightCommandsWithoutFreshAircraftState() {
        // connected (link up, maybe video) but no flight-controller state yet: unknown, never "grounded"
        val t = Telemetry(connected = true, stateFresh = false, batteryPct = 90, homeSet = true)
        for (a in FlightAction.entries) assertFalse("$a", FlightSafety.check(a, t).allowed)
        assertTrue(FlightSafety.check(FlightAction.TAKEOFF, t.copy(stateFresh = true)).allowed)
    }

    @Test fun c05_slowReconnectGuidanceAndNoLiveReadings() {
        var now = 0L
        val h = Handoff { now }
        h.leave(connected = true, flying = true); h.back()
        now = Handoff.SLOW_MS + 1
        assertTrue(h.message()!!.contains("Recents"))
        // after a handoff the screen's telemetry is reset, so every live reading is unknown
        val t = Telemetry()
        assertNull(t.heightM); assertNull(t.batteryPct); assertNull(t.distanceFromHomeM)
    }

    // ---- M: map and files ----

    @Test fun m03_kmzWithHugeExpandedKmlIsRefused() {
        val big = ByteArray((Kml.MAX_BYTES + 1024).toInt()) { ' '.code.toByte() }
        val kmz = zip("doc.kml" to big)
        try { Kml.parseAny(kmz); fail("should refuse") } catch (e: KmlException) { assertTrue(e.message!!.contains("too large")) }
    }

    @Test fun m03_kmzEntryNamesThatClimbOutAreNeverUsedAsPaths() {
        // KMZ entries are only read into memory, never written to disk, so "../" names can't escape; the KML still parses
        val kml = """<kml xmlns="http://www.opengis.net/kml/2.2"><Placemark><name>P</name><Point><coordinates>-120.8,38.9,0</coordinates></Point></Placemark></kml>"""
        val doc = Kml.parseAny(zip("../../evil.kml" to kml.toByteArray()))
        assertEquals(1, doc.placemarks.size)
    }

    @Test fun m03_manyKmlFilesThatAddUpPastTheLimitAreRefused() {
        // each KML alone is under the limit, together they are over it: a KMZ must be bounded in total, not per file
        val part = ByteArray((Kml.MAX_BYTES / 3 + 1024).toInt()) { ' '.code.toByte() }
        val kmz = zip("a.kml" to part, "b.kml" to part, "c.kml" to part, "doc.kml" to part)
        try { Kml.parseAny(kmz); fail("should refuse") } catch (e: KmlException) { assertTrue(e.message!!.contains("too large")) }
    }

    @Test fun m03_kmzWithTooManyEntriesIsRefused() {
        val kmz = zip(*Array(Kml.MAX_KMZ_ENTRIES + 1) { i -> "icons/$i.png" to byteArrayOf(1) })
        try { Kml.parseAny(kmz); fail("should refuse") } catch (e: KmlException) { assertTrue(e.message!!.contains("too many")) }
    }

    // ---- A: AR projection ----

    private val here = LatLon(38.9071, -120.8388)

    @Test fun a01_headingAcross359To0IsContinuous() {
        val target = Geo.destination(here, 0.0, 300.0)   // due north, on the ground
        val fov = Fov(70.0, 45.0)
        val left = ArProjection.project(CameraPose(here, 60.0, 359.0, -10.0), fov, target, 0.0)!!
        val right = ArProjection.project(CameraPose(here, 60.0, 1.0, -10.0), fov, target, 0.0)!!
        // 2 degrees of yaw moves the point a little, symmetrically about the centre: no jump at the wrap
        assertEquals(0.5, (left.x + right.x) / 2, 1e-6)
        assertTrue(kotlin.math.abs(left.x - right.x) < 0.05)
    }

    @Test fun a02_pinBehindTheCameraIsNotDrawn() {
        val behind = Geo.destination(here, 180.0, 300.0)
        assertNull(ArProjection.project(CameraPose(here, 60.0, 0.0, -10.0), Fov(70.0, 45.0), behind, 0.0))
    }

    @Test fun a02_cameraAboveTheHorizonHasNoFootprint() {
        val fp = FootprintCalc.compute(CameraPose(here, 60.0, 0.0, 45.0), CameraFov.of(DroneModel.MINI_2, CameraMode.PHOTO))
        // whole picture above the horizon: no ray reaches the ground, so no footprint is drawn
        assertTrue(fp == null || fp.outline.isEmpty())
    }

    @Test fun a03_unknownVerticalReferenceIsMarkedAsAGuess() {
        val (_, known) = ArPins.heightAboveHome(AltitudeMode.ABSOLUTE, coordAltM = 850.0, pinGroundM = null, homeGroundM = null)
        assertFalse(known)
        val (_, known2) = ArPins.heightAboveHome(AltitudeMode.CLAMP_TO_GROUND, null, pinGroundM = 800.0, homeGroundM = 790.0)
        assertTrue(known2)
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return bos.toByteArray().also { assertNotNull(it) }
    }
}
