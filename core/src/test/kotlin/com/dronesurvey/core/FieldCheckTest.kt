package com.dronesurvey.core

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldCheckTest {
    private val o = LatLon(38.9, -120.8)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(o, e, n)
    private fun square(e0: Double, n0: Double, e1: Double, n1: Double) = listOf(at(e0, n0), at(e1, n0), at(e1, n1), at(e0, n1))

    private fun photo(id: String, footprint: List<LatLon>, epochMs: Long = 1_767_000_000_000L) = SurveyRecord(
        id = id, epochMs = epochMs, kind = CaptureKind.PHOTO, demo = false, appVersion = null, droneModel = "Mini 2",
        cameraMode = "PHOTO", cameraSetting = null, position = footprint.firstOrNull(), heightAboveTakeoffM = 40.0,
        heightAboveGroundM = 40.0, takeoffAboveGroundM = 0.0, groundAtHomeM = null, groundBelowM = null, home = null,
        cameraHeadingDeg = 0.0, headingSource = "gimbal", gimbalPitchDeg = -90.0, gimbalPitchSource = "reported",
        aircraftYawDeg = 0.0, aircraftPitchDeg = 0.0, aircraftRollDeg = 0.0, hfovDeg = 70.0, vfovDeg = 50.0,
        groundCenter = null, groundCenterDistanceM = null, footprint = footprint, footprintClipped = false,
        gpsLevel = 5, satellites = 15, flags = emptyList(),
    )

    // a 100 x 100 m area shot twice over its left 60 m and once over the rest
    private val area = square(0.0, 0.0, 100.0, 100.0)
    private val left = square(-5.0, -5.0, 60.0, 105.0)
    private val right = square(55.0, -5.0, 105.0, 105.0)

    @Test fun fullyCoveredTwiceHasNoSpots() {
        val big = square(-10.0, -10.0, 110.0, 110.0)
        val r = FieldCheck.run(listOf(photo("a", big), photo("b", big)), area)
        assertTrue(r.planned)
        assertEquals(100.0, r.coveredPct!!, 0.01)
        assertTrue(r.spots.isEmpty())
        assertEquals(10_000.0, r.areaM2, 50.0)
    }

    @Test fun findsTheStripOnlyOnePhotoSees() {
        val r = FieldCheck.run(listOf(photo("a", left), photo("b", left), photo("c", right)), area)
        val spot = r.spots.single()
        assertEquals(GapReason.ONE_VIEW, spot.reason)
        val (e, n) = Geo.toEastNorth(o, spot.center)
        assertEquals(80.0, e, 3.0); assertEquals(50.0, n, 3.0)
        assertEquals(4_000.0, spot.areaM2, 400.0)
        assertEquals(60.0, r.coveredPct!!, 3.0)
    }

    @Test fun aMissedCornerHasNoPhoto() {
        val most = square(-5.0, -5.0, 105.0, 70.0)
        val top = square(-5.0, 65.0, 70.0, 105.0)
        val r = FieldCheck.run(listOf(photo("a", most), photo("b", most), photo("c", top), photo("d", top)), area)
        val worst = r.spots.first()
        assertEquals(GapReason.NO_PHOTO, worst.reason)
        val (e, n) = Geo.toEastNorth(o, worst.center)
        assertTrue("corner spot at $e, $n", e > 70 && n > 70)
    }

    @Test fun blurredPhotosDontCountAsCover() {
        val full = square(-5.0, -5.0, 105.0, 105.0)
        val photos = listOf(photo("a", full), photo("b", full))
        val sharpness = mapOf("a" to 300.0, "b" to 2.0)
        val r = FieldCheck.run(photos, area, sharpness)
        assertEquals(listOf("b"), r.blurred)
        assertEquals(GapReason.ONE_VIEW, r.spots.single().reason)

        val both = FieldCheck.run(photos, area, mapOf("a" to 3.0, "b" to 2.0))
        assertEquals(GapReason.BLURRED_ONLY, both.spots.single().reason)
        assertEquals(0.0, both.coveredPct!!, 0.01)
    }

    @Test fun blurIsJudgedAgainstTheRestOfTheSet() {
        val set = mapOf("a" to 400.0, "b" to 380.0, "c" to 420.0, "d" to 390.0, "e" to 120.0, "f" to 10.0)
        assertEquals(listOf("f", "e"), FieldCheck.blurred(set))
        // too few to compare: only the floor applies
        assertEquals(listOf("f"), FieldCheck.blurred(mapOf("a" to 400.0, "e" to 120.0, "f" to 10.0)))
    }

    @Test fun withNoPlanTheOutlineRoundTheFootprintsIsChecked() {
        val r = FieldCheck.run(listOf(photo("a", left), photo("b", left), photo("c", right)), null)
        assertTrue(!r.planned)
        assertTrue(r.areaM2 > 10_000.0)
        assertEquals(GapReason.ONE_VIEW, r.spots.single().reason)
    }

    @Test fun nothingToCheckWithoutFootprints() {
        val r = FieldCheck.run(listOf(photo("a", emptyList())), null)
        assertEquals(1, r.photos); assertEquals(0, r.withFootprint)
        assertNull(r.coveredPct)
        assertTrue(r.spots.isEmpty())
    }

    @Test fun dayPhotosAreTheNewestPhotosDay() {
        val day = 86_400_000L
        val t = 1_767_000_000_000L
        val rs = listOf(photo("old", left, t - day), photo("a", left, t), photo("b", left, t + 3_600_000L))
        assertEquals(listOf("a", "b"), FieldCheck.dayPhotos(rs, ZoneOffset.UTC).map { it.id })
    }

    @Test fun sharpEdgesScoreHigherThanBlur() {
        val w = 64; val h = 48
        val checker = IntArray(w * h) { i -> if (((i % w) / 4 + (i / w) / 4) % 2 == 0) 230 else 20 }
        val blurred = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            var s = 0; var n = 0
            for (dy in -4..4) for (dx in -4..4) { val xx = x + dx; val yy = y + dy; if (xx in 0 until w && yy in 0 until h) { s += checker[yy * w + xx]; n++ } }
            s / n
        }
        val sharp = Sharpness.score(checker, w, h)
        val soft = Sharpness.score(blurred, w, h)
        assertTrue("sharp $sharp vs blurred $soft", sharp > 10 * soft)
        assertTrue(soft < FieldCheck.BLUR_FLOOR * 10)
        assertEquals(0.0, Sharpness.score(IntArray(w * h) { 128 }, w, h), 1e-9)
        assertEquals(76, Sharpness.luminance(intArrayOf(0xFFFF0000.toInt()))[0])
    }
}
