package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.ZoneOffset

class SitesPdfTest {
    private val here = LatLon(38.9071, -120.8388)
    private val day = 86_400_000L
    private fun photo(id: String, at: Long, e: Double, n: Double, number: Int? = null): SurveyRecord {
        val p = Geo.fromEastNorth(here, e, n)
        val t = Telemetry(connected = true, stateFresh = true, model = DroneModel.MAVIC_AIR_2, modelName = "MAVIC_AIR_2", position = p, heightM = 60.0,
            home = here, homeSet = true, aircraftYawDeg = 45.0, gimbalYawDeg = 45.0, gimbalPitchDeg = -60.0, gimbalPitchReported = true, gpsLevel = 5,
            satellites = 16, cameraMode = CameraMode.PHOTO)
        return SurveyRecords.withFile(SurveyRecords.build(id, at, CaptureKind.PHOTO, t, SurveyGround(0.0, 500.0, 500.0), false, "PHOTO_SINGLE", "0.9"),
            "DJI_%04d.JPG".format(id.hashCode() and 0xFFF), null).copy(photoNumber = number, tags = if (number == 1) listOf("adit") else emptyList())
    }

    private val t0 = 1_766_600_000_000L
    private val photos = listOf(photo("a", t0, 0.0, 0.0, 1), photo("b", t0 + 60_000, 20.0, 5.0, 2), photo("c", t0 + 3 * day, 10.0, 30.0, 3), photo("far", t0 + 4 * day, 900.0, 900.0, 4))
    private val mine = MineSite(MineOpening.ADIT, MineCondition.PARTLY_COLLAPSED, bearingDeg = 312.0, dipDeg = 5.0, widthM = 1.8, heightM = 2.1,
        hazards = setOf(MineHazard.BAD_AIR, MineHazard.LOOSE_ROCK), access = "Locked gate on the county road")
    private val site = SurveySite("s1", "Lucky Strike adit", "Collapsed portal above the creek", "Timber set rotten", setOf("a", "b", "c"), mine, t0)

    @Test fun siteVisitsCentreAndNearby() {
        assertEquals(2, Sites.visits(site, photos, ZoneOffset.UTC).size)
        assertTrue(Sites.summary(site, photos).startsWith("3 photos over 2 visits"))
        assertTrue(Sites.nearby(site, photos).isEmpty())
        val smaller = site.copy(recordIds = setOf("a", "b"))
        assertEquals(listOf("c"), Sites.nearby(smaller, photos).map { it.id })
        assertNull(Sites.centre(site.copy(recordIds = emptySet()), photos))
        assertEquals("No photos yet", Sites.summary(site.copy(recordIds = emptySet()), photos))
    }

    @Test fun mineFormLinesAndJsonRoundTrip() {
        val lines = Sites.mineLines(mine)
        assertEquals("Mine site: Adit, partly collapsed; runs 312° true, dip 5°; opening 6 ft wide × 7 ft high", lines[0])
        assertEquals("Hazards: bad air, loose rock", lines[1]); assertEquals("Access: Locked gate on the county road", lines[2])
        assertEquals(site, Sites.fromJson(Sites.toJson(site)))
        val plain = SurveySite("s2", "Tank \"B\"", recordIds = emptySet())
        assertEquals(plain, Sites.fromJson(Sites.toJson(plain)))
        assertNull(Sites.fromJson("{\"name\":\"no id\"}"))
    }

    @Test fun pdfHasCoverIndexSheetsAndSitePage() {
        val jpeg = ByteArrayOutputStream().also { out ->
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(96, 54, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpg", out)
        }.toByteArray()
        val input = PdfInput(photos, SurveyJob("Hillside mine", "24-118", "A. Lee", ""), listOf(site), "Hillside mine survey",
            place = { CoordFormat.format(CoordMode.UTM, it) }, preview = { if (it.id == "a") jpeg else null }, madeMs = t0, appVersion = "0.9")
        val out = ByteArrayOutputStream()
        val pages = SurveyPdf.write(out, input)
        // cover, one index page, two sheet pages (2 photos each), one site page
        assertEquals(5, pages)
        val bytes = out.toByteArray()
        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue(text.contains("/Count 5")); assertTrue(text.trimEnd().endsWith("%%EOF"))
        assertTrue("the preview is carried", text.contains("/Subtype /Image"))
        // cancelling stops after the cover
        assertEquals(1, SurveyPdf.write(ByteArrayOutputStream(), input, Paper.A4) { true })
    }
}
