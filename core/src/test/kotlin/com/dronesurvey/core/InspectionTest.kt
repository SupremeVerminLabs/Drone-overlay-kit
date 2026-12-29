package com.dronesurvey.core

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InspectionTest {
    private val t0 = 1_767_000_000_000L

    private fun note(id: String, text: String, spot: LatLon?, drone: LatLon? = LatLon(38.5, -121.5), t: Long = t0) = InspectionNote(
        id = id, epochMs = t, note = text, box = PicBox.of(0.6, 0.7, 0.4, 0.3), spot = spot, likelyErrorM = spot?.let { 4.2 },
        levelGround = false, drone = drone, heightM = 30.0, headingDeg = 90.0, tiltDeg = -45.0, droneFile = "DJI_0042.JPG", demo = false,
    )

    private fun photo(id: String, t: Long, files: List<String>) = SurveyRecord(
        id = id, epochMs = t, kind = CaptureKind.PHOTO, demo = false, appVersion = null, droneModel = "Mini 2",
        cameraMode = "PHOTO", cameraSetting = null, position = null, heightAboveTakeoffM = 40.0,
        heightAboveGroundM = 40.0, takeoffAboveGroundM = 0.0, groundAtHomeM = null, groundBelowM = null, home = null,
        cameraHeadingDeg = 0.0, headingSource = "gimbal", gimbalPitchDeg = -90.0, gimbalPitchSource = "reported",
        aircraftYawDeg = 0.0, aircraftPitchDeg = 0.0, aircraftRollDeg = 0.0, hfovDeg = 70.0, vfovDeg = 50.0,
        groundCenter = null, groundCenterDistanceM = null, footprint = emptyList(), footprintClipped = false,
        gpsLevel = 5, satellites = 15, flags = emptyList(), droneFiles = files,
    )

    @Test fun boxCornersAnyOrderAndClamped() {
        val b = PicBox.of(1.2, 0.8, 0.2, -0.1)
        assertEquals(PicBox(0.2, 0.0, 1.0, 0.8), b)
        assertEquals(0.6, b.centerX, 1e-9)
        assertFalse(PicBox.of(0.5, 0.5, 0.51, 0.9).usable)
        assertTrue(b.usable)
    }

    @Test fun jsonRoundTrip() {
        val n = note("a1", "Cracked tile, \"north\" side\nnear vent", LatLon(38.5001234, -121.4998765))
        val back = Inspections.fromJson(Inspections.toJson(n))!!
        assertEquals(n.copy(spot = back.spot), back)
        assertEquals(38.5001234, back.spot!!.lat, 1e-7)
        val unplaced = note("a2", "", null)
        assertEquals(unplaced, Inspections.fromJson(Inspections.toJson(unplaced)))
        assertNull(Inspections.fromJson("{broken"))
    }

    @Test fun droneFileIsNewestPhotoJustBefore() {
        val recs = listOf(
            photo("old", t0 - 60_000, listOf("DJI_0001.JPG")),
            photo("raw", t0 - 5_000, listOf("DJI_0002.DNG", "DJI_0002.JPG")),
            photo("none", t0 - 1_000, emptyList()),
            photo("later", t0 + 10_000, listOf("DJI_0003.JPG")),
        )
        assertEquals("DJI_0002.JPG", Inspections.droneFileNear(recs, t0))
        assertNull(Inspections.droneFileNear(recs.take(1), t0))
    }

    @Test fun reportHasEveryProblemEscapedWithMapAndBox() {
        val a = note("a", "Loose <flashing> & rust", LatLon(38.5002, -121.5003))
        val b = note("b", "", null, t = t0 + 120_000)
        val html = Inspections.reportHtml("Barn roof", listOf(b, a), { if (it.id == "a") byteArrayOf(1, 2, 3) else null }, t0 + 200_000, ZoneId.of("America/Los_Angeles"), "0.9")
        assertTrue(html.contains("2 problems"))
        assertTrue(html.contains("Loose &lt;flashing&gt; &amp; rust"))
        assertFalse(html.contains("<flashing>"))
        assertTrue("oldest first", html.indexOf("Loose") < html.indexOf("No note"))
        assertTrue(html.contains("data:image/jpeg;base64,AQID"))
        assertTrue(html.contains("left:40.00%;top:30.00%;width:20.00%;height:40.00%"))
        assertTrue(html.contains("<svg"))
        assertTrue(html.contains("38.500200, -121.500300, likely within 14 ft"))
        assertTrue(html.contains("be placed on the ground; the drone was at 38.500000, -121.500000"))
        assertTrue(html.contains("The still for this problem is missing"))
        assertTrue(html.contains("PST"))
        assertTrue(html.contains("openstreetmap.org/?mlat=38.500200&amp;mlon=-121.500300"))
    }

    @Test fun mapNullWithoutPlacesAndNiceScale() {
        assertNull(Inspections.mapSvg(listOf(note("x", "", null, drone = null))))
        assertEquals(50.0, Inspections.niceLength(73.0), 1e-9)
        assertEquals(200.0, Inspections.niceLength(260.0), 1e-9)
        assertEquals(1.0, Inspections.niceLength(1.9), 1e-9)
    }
}
