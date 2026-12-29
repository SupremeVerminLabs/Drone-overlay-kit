package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurveyModeTest {
    private val here = LatLon(38.9071, -120.8388)
    private val tel = Telemetry(
        connected = true, stateFresh = true, model = DroneModel.MAVIC_AIR_2, modelName = "MAVIC_AIR_2", position = here, heightM = 60.0,
        home = here, homeSet = true, aircraftYawDeg = 10.0, gpsLevel = 5, satellites = 17, gimbalPitchDeg = -90.0, gimbalPitchReported = true,
        gimbalYawDeg = 10.0, cameraMode = CameraMode.PHOTO,
    )
    private fun rec(id: String, kind: CaptureKind = CaptureKind.PHOTO) =
        SurveyRecords.build(id, 1_766_600_000_000L, kind, tel, SurveyGround(0.0, 500.0, 500.0), false, "PHOTO_SINGLE", "0.9")
    private val job = SurveyJob("Hillside mine", "24-118", "A. Lee", "Vermin Labs")

    @Test fun numbersCountUpPerProjectAndLeaveGapsAlone() {
        val a = SurveyMode.stamp(rec("a"), job, emptyList(), emptyList())
        assertEquals(1, a.photoNumber)
        val b = SurveyMode.stamp(rec("b"), job, emptyList(), listOf(a))
        assertEquals(2, b.photoNumber)
        // another project starts at 1; the same name in other case and spacing is the same project
        assertEquals(1, SurveyMode.stamp(rec("c"), job.copy(project = "Creek"), emptyList(), listOf(a, b)).photoNumber)
        assertEquals(3, SurveyMode.stamp(rec("d"), job.copy(project = " hillside MINE "), emptyList(), listOf(a, b)).photoNumber)
        assertEquals(6, SurveyMode.nextNumber(listOf(a.copy(photoNumber = 5)), "Hillside mine"))
        assertEquals("P-007", SurveyMode.label(7)); assertEquals("P-1234", SurveyMode.label(1234))
    }

    @Test fun plainLoggingIsUnchangedAndVideosGetNoNumber() {
        val r = rec("a")
        assertEquals(r, SurveyMode.stamp(r, SurveyJob(), emptyList(), emptyList()))
        val v = SurveyMode.stamp(rec("v", CaptureKind.VIDEO_START), job, listOf("Roof"), emptyList())
        assertNull(v.photoNumber); assertEquals(listOf("roof"), v.tags); assertEquals("Hillside mine", v.job!!.project)
        // tags alone: no number, since there is no project to number in
        val t = SurveyMode.stamp(r, SurveyJob(), listOf("roof"), emptyList())
        assertNull(t.photoNumber); assertNull(t.job); assertEquals(listOf("roof"), t.tags)
    }

    @Test fun tagsAreTidied() {
        assertEquals("north-wall", SurveyMode.normTag("  North  Wall "))
        assertEquals("adit_2", SurveyMode.normTag("Adit_2!"))
        assertNull(SurveyMode.normTag(" !! "))
        val r = SurveyMode.stamp(rec("a"), SurveyJob(), listOf("Roof", "roof", "", "Crack line"), emptyList())
        assertEquals(listOf("roof", "crack-line"), r.tags)
    }

    @Test fun jsonKeepsTheNewFieldsAndOldLinesStayTheSame() {
        val plain = rec("a")
        val line = SurveyRecords.toJson(plain)
        assertFalse(line.contains("photo_number")); assertFalse(line.contains("\"tags\"")); assertFalse(line.contains("project"))
        val r = SurveyMode.stamp(plain, job.copy(organisation = ""), listOf("roof", "crack"), emptyList())
        val back = SurveyRecords.fromJson(SurveyRecords.toJson(r))!!
        assertEquals(1, back.photoNumber); assertEquals(listOf("roof", "crack"), back.tags)
        assertEquals(SurveyJob("Hillside mine", "24-118", "A. Lee", ""), back.job)
        assertEquals(line, SurveyRecords.toJson(SurveyRecords.fromJson(line)!!))
    }

    @Test fun exportsCarryNumberJobAndTags() {
        val r = SurveyMode.stamp(rec("a"), job.copy(surveyor = "=cmd"), listOf("roof"), emptyList())
        val rows = SurveyRecords.toCsv(listOf(r)).split("\r\n")
        val head = rows[0].split(","); val cells = rows[1].split(",")
        assertEquals(head.size, cells.size)
        assertEquals("P-001", cells[head.indexOf("photo_number")]); assertEquals("roof", cells[head.indexOf("tags")])
        assertEquals("'=cmd", cells[head.indexOf("surveyor")])
        val x = SurveyExport.csv(listOf(r), emptyList(), false).split("\r\n")
        val xh = x[0].split(","); val xc = x[1].split(",")
        assertEquals("P-001", xc[xh.indexOf("photo_number")]); assertEquals("24-118", xc[xh.indexOf("job_number")])
        assertTrue(SurveyRecords.placemarkName(r).startsWith("P-001 Photo "))
    }

    @Test fun searchFindsByTagNumberAndText() {
        val a = SurveyRecords.withFile(SurveyMode.stamp(rec("a"), job, listOf("roof", "crack"), emptyList()), "DCIM/DJI_0042.JPG", 42)
        val b = SurveyMode.stamp(rec("b"), job, listOf("wall"), listOf(a))
        assertTrue(SurveyMode.matches(a, "tag:roof")); assertFalse(SurveyMode.matches(b, "tag:roof"))
        assertTrue(SurveyMode.matches(b, "P-002")); assertTrue(SurveyMode.matches(b, "p2")); assertFalse(SurveyMode.matches(a, "p-002"))
        assertTrue(SurveyMode.matches(a, "0042")); assertTrue(SurveyMode.matches(a, "hillside tag:crack"))
        assertTrue(SurveyMode.matches(a, "  ")); assertFalse(SurveyMode.matches(a, "creek"))
        assertEquals(listOf("crack" to 1, "roof" to 1, "wall" to 1), SurveyMode.tagCounts(listOf(a, b)))
    }

    @Test fun jobIsTidiedToOneShortLine() {
        val j = SurveyJob("  Hill\nside ", "x".repeat(80), "", "").cleaned()
        assertEquals("Hill side", j.project); assertEquals(SurveyJob.MAX, j.jobNumber.length)
        assertEquals("Hillside mine · Job 24-118 · A. Lee · Vermin Labs", job.summary())
        assertTrue(SurveyJob(" ", "", "", "").isEmpty)
    }

    @Test fun coordinateModesReadBackByIdAndFormatAPlace() {
        for (m in CoordMode.entries) assertEquals(m, CoordMode.of(m.id))
        assertEquals(CoordMode.DECIMAL, CoordMode.of("nonsense"))
        assertEquals("10S 690780E 4307980N", CoordFormat.format(CoordMode.UTM, LatLon(38.9, -120.8)))
        // UTM stops at 84° N, so the decimal place is shown
        assertEquals("85.000000, 0.000000", CoordFormat.format(CoordMode.UTM, LatLon(85.0, 0.0)))
    }

    @Test fun menuNoteShowsStickyTagsAndTheNextNumber() {
        org.junit.Assert.assertNull(SurveyMode.menuNote(SurveyJob("", "", "", ""), emptyList(), emptyList()))
        org.junit.Assert.assertEquals("#roof · P-001 next", SurveyMode.menuNote(SurveyJob("Hill", "", "", ""), listOf("roof"), emptyList()))
    }
}
