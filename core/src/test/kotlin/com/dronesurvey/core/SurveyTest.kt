package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

class SurveyTest {
    private val here = LatLon(38.9071, -120.8388)
    private val t0 = 1_766_600_000_123L

    private fun tel(
        pitch: Double? = -90.0, reported: Boolean = true, heightM: Double? = 100.0, gimbalYaw: Double? = 0.0, aircraftYaw: Double? = 0.0,
        position: LatLon? = here, gps: Int? = 5,
    ) = Telemetry(
        connected = true, stateFresh = true, model = DroneModel.MAVIC_AIR_2, modelName = "MAVIC_AIR_2", position = position, heightM = heightM,
        home = here, homeSet = true, aircraftYawDeg = aircraftYaw, aircraftPitchDeg = -3.0, aircraftRollDeg = 1.5, gpsLevel = gps, satellites = 17,
        gimbalPitchDeg = pitch, gimbalPitchReported = reported, gimbalYawDeg = gimbalYaw, cameraMode = CameraMode.PHOTO,
    )

    private fun rec(t: Telemetry = tel(), ground: SurveyGround = SurveyGround(0.0, 500.0, 500.0), kind: CaptureKind = CaptureKind.PHOTO,
                    demo: Boolean = false, id: String = "r1", at: Long = t0) =
        SurveyRecords.build(id, at, kind, t, ground, demo, cameraSetting = "PHOTO_SINGLE", appVersion = "0.2.99")

    // ---- building a record

    @Test fun straightDownPutsTheGroundCentreUnderTheDrone() {
        val r = rec()
        assertNotNull(r.groundCenter)
        assertEquals(here.lat, r.groundCenter!!.lat, 1e-7)
        assertEquals(here.lon, r.groundCenter!!.lon, 1e-7)
        assertEquals(0.0, r.groundCenterDistanceM!!, 0.05)
        assertEquals(100.0, r.heightAboveGroundM!!, 1e-9)
        assertFalse(r.flags.contains(SurveyRecords.FLAG_AGL_UNKNOWN))
    }

    @Test fun groundCentreAt45DegreesIsTheHeightAwayAlongTheHeading() {
        // 100 m above the ground, looking north 45 degrees down: the middle of the picture is 100 m north
        val r = rec(tel(pitch = -45.0, gimbalYaw = 0.0))
        val c = r.groundCenter!!
        assertEquals(100.0, Geo.distanceM(here, c), 0.5)
        assertEquals(0.0, Geo.norm180(Geo.bearingDeg(here, c)), 0.1)
        assertEquals(100.0, r.groundCenterDistanceM!!, 0.5)
        // looking east instead
        val e = rec(tel(pitch = -45.0, gimbalYaw = 90.0)).groundCenter!!
        assertEquals(90.0, Geo.bearingDeg(here, e), 0.1)
    }

    @Test fun groundCentreUsesTheSameGroundOffsetAsTheMap() {
        // take-off from a 10 m roof, ground under the drone 20 m lower than at home: 100 + 10 + 20 = 130 m above the ground
        val ground = SurveyGround(10.0, 520.0, 500.0)
        val r = rec(tel(pitch = -45.0), ground)
        assertEquals(130.0, r.heightAboveGroundM!!, 1e-9)
        assertEquals(130.0, r.groundCenterDistanceM!!, 0.5)
        val t = tel(pitch = -45.0)
        val mapPose = t.cameraPose(GroundHeight.groundOffsetM(100.0, 10.0, 520.0, 500.0))!!
        val mapCentre = FootprintCalc.compute(mapPose, CameraFov.of(DroneModel.MAVIC_AIR_2, CameraMode.PHOTO))!!.center!!
        assertEquals(mapCentre.lat, r.groundCenter!!.lat, 1e-12)
        assertEquals(mapCentre.lon, r.groundCenter!!.lon, 1e-12)
    }

    @Test fun unknownGroundGivesNullHeightAboveGroundNeverZero() {
        val r = rec(ground = SurveyGround(0.0, null, 480.0))
        assertNull(r.heightAboveGroundM)
        assertTrue(r.flags.contains(SurveyRecords.FLAG_AGL_UNKNOWN))
        // the centre is still worked out as the map draws it, on take-off ground level, and says so
        assertNotNull(r.groundCenter)
        assertTrue(r.flags.contains(SurveyRecords.FLAG_FLAT_GROUND))
        assertEquals(100.0, r.heightAboveTakeoffM!!, 1e-9)
    }

    @Test fun noTiltMeansNoFootprintAndAFlag() {
        val r = rec(tel(pitch = null))
        assertNull(r.groundCenter)
        assertTrue(r.footprint.isEmpty())
        assertNull(r.gimbalPitchDeg)
        assertNull(r.gimbalPitchSource)
        assertTrue(r.flags.contains(SurveyRecords.FLAG_PITCH_NOT_REPORTED))
    }

    @Test fun commandedTiltIsMarked() {
        val r = rec(tel(pitch = -30.0, reported = false))
        assertEquals("commanded", r.gimbalPitchSource)
        assertTrue(r.flags.contains(SurveyRecords.FLAG_PITCH_COMMANDED))
        assertEquals("reported", rec().gimbalPitchSource)
    }

    @Test fun levelCameraHasNoGroundCentre() {
        val r = rec(tel(pitch = 0.0))
        assertNull(r.groundCenter)
        assertTrue(r.flags.contains(SurveyRecords.FLAG_ABOVE_HORIZON))
    }

    @Test fun headingFallsBackToTheAircraftAndSaysSo() {
        val r = rec(tel(gimbalYaw = null, aircraftYaw = -90.0))
        assertEquals(270.0, r.cameraHeadingDeg!!, 1e-9)
        assertEquals("aircraft", r.headingSource)
        assertTrue(r.flags.contains(SurveyRecords.FLAG_HEADING_FROM_AIRCRAFT))
        val none = rec(tel(gimbalYaw = null, aircraftYaw = null))
        assertNull(none.cameraHeadingDeg)
        assertTrue(none.flags.contains(SurveyRecords.FLAG_HEADING_UNKNOWN))
    }

    @Test fun missingStateIsFlagged() {
        val r = SurveyRecords.build("x", t0, CaptureKind.VIDEO_START, Telemetry(), SurveyGround(), demo = true)
        for (f in listOf(SurveyRecords.FLAG_DEMO, SurveyRecords.FLAG_NOT_CONNECTED, SurveyRecords.FLAG_STATE_NOT_FRESH, SurveyRecords.FLAG_NO_POSITION,
            SurveyRecords.FLAG_HEIGHT_UNKNOWN, SurveyRecords.FLAG_AGL_UNKNOWN, SurveyRecords.FLAG_PITCH_NOT_REPORTED, SurveyRecords.FLAG_HEADING_UNKNOWN,
            SurveyRecords.FLAG_GPS_UNKNOWN)) assertTrue(f, r.flags.contains(f))
        assertNull(r.position); assertNull(r.heightAboveTakeoffM); assertNull(r.groundCenter)
        assertTrue(rec(tel(gps = 2)).flags.contains(SurveyRecords.FLAG_GPS_WEAK))
        assertTrue(rec().flags.isEmpty())
    }

    @Test fun timeIsUtcIsoWithMilliseconds() {
        assertEquals("2025-12-24T18:13:20.123Z", SurveyRecords.isoUtc(t0))
        assertEquals("1970-01-01T00:00:00.000Z", SurveyRecords.isoUtc(0))
    }

    @Test fun shortLineSaysHeadingTiltAndHeight() {
        assertEquals("Photo logged · heading 000° · tilt -90° · 328 ft above ground", SurveyRecords.shortLine(rec()))
        val noGround = SurveyRecords.shortLine(rec(ground = SurveyGround(), demo = true))
        assertEquals("Photo logged · heading 000° · tilt -90° · 328 ft above take-off (demo)", noGround)
    }

    // ---- digital zoom

    @Test fun aZoomedPhotoSavesTheZoomedFieldOfViewAndASmallerFootprint() {
        val one = rec()
        val two = SurveyRecords.build("z2", t0, CaptureKind.PHOTO, tel(), SurveyGround(0.0, 500.0, 500.0), false, zoomFactor = 2.0)
        assertEquals(1.0, one.zoomFactor!!, 1e-9); assertEquals(2.0, two.zoomFactor!!, 1e-9)
        val fov = CameraFov.of(DroneModel.MAVIC_AIR_2, CameraMode.PHOTO)
        assertEquals(fov.zoomed(2.0).hDeg, two.hfovDeg!!, 1e-9)
        assertTrue(two.hfovDeg!! < one.hfovDeg!!)
        fun area(pts: List<LatLon>) = pts.zipWithNext { a, b -> a.lon * b.lat - b.lon * a.lat }.sum().let { kotlin.math.abs(it) }
        assertTrue("2x footprint is smaller", area(two.footprint) < area(one.footprint))
        assertFalse(two.flags.contains(SurveyRecords.FLAG_ZOOM_UNKNOWN))
    }

    @Test fun anUnconfirmedZoomClaimsNoFieldOfViewOrFootprint() {
        val r = SurveyRecords.build("zu", t0, CaptureKind.PHOTO, tel(), SurveyGround(0.0, 500.0, 500.0), false, zoomFactor = null)
        assertNull(r.zoomFactor); assertNull(r.hfovDeg); assertNull(r.vfovDeg); assertNull(r.groundCenter)
        assertTrue(r.footprint.isEmpty())
        assertTrue(r.flags.contains(SurveyRecords.FLAG_ZOOM_UNKNOWN))
        // the rest of the reading is still there
        assertEquals(100.0, r.heightAboveGroundM!!, 1e-9); assertEquals(-90.0, r.gimbalPitchDeg!!, 1e-9)
        val back = SurveyRecords.fromJson(SurveyRecords.toJson(r))!!
        assertNull(back.zoomFactor); assertNull(back.hfovDeg)
        val csv = SurveyRecords.toCsv(listOf(r)).split("\r\n")[1].split(",")
        assertEquals("", csv[SurveyRecords.CSV_COLUMNS.indexOf("zoom_factor")])
    }

    // ---- JSON lines

    @Test fun jsonRoundTripsEveryField() {
        val r = SurveyRecords.withFile(rec(tel(pitch = -45.0)), "DJI_0001.JPG", 1).let { SurveyRecords.withFile(it, "DJI_0001.DNG", 1) }
        val line = SurveyRecords.toJson(r)
        assertFalse(line.contains('\n'))
        val back = SurveyRecords.fromJson(line)!!
        assertEquals(r.id, back.id); assertEquals(r.epochMs, back.epochMs); assertEquals(r.kind, back.kind)
        assertEquals(listOf("DJI_0001.JPG", "DJI_0001.DNG"), back.droneFiles); assertEquals(1, back.droneFileIndex)
        assertEquals(r.position!!.lat, back.position!!.lat, 1e-7); assertEquals(r.groundCenter!!.lon, back.groundCenter!!.lon, 1e-7)
        assertEquals(r.cameraHeadingDeg!!, back.cameraHeadingDeg!!, 0.01); assertEquals(-45.0, back.gimbalPitchDeg!!, 0.01)
        assertEquals(-3.0, back.aircraftPitchDeg!!, 0.01); assertEquals(1.5, back.aircraftRollDeg!!, 0.01)
        assertEquals(r.footprint.size, back.footprint.size); assertEquals(r.flags, back.flags)
        assertEquals("PHOTO_SINGLE", back.cameraSetting); assertEquals("0.2.99", back.appVersion); assertEquals(17, back.satellites)
        assertEquals(1.0, back.zoomFactor!!, 1e-9)
    }

    @Test fun jsonWritesNullsAsNullAndEscapesText() {
        val r = rec().copy(id = "q\"\\\n\u0001\u2028", droneModel = "Mini \"2\"\t", heightAboveGroundM = null, home = null)
        val line = SurveyRecords.toJson(r)
        assertTrue(line.contains("\"height_above_ground_m\":null"))
        assertTrue(line.contains("\"home_lat\":null"))
        assertTrue(line.contains("\"id\":\"q\\\"\\\\\\n\\u0001\\u2028\""))
        assertFalse(line.contains('\n'))
        val back = SurveyRecords.fromJson(line)!!
        assertEquals("q\"\\\n\u0001\u2028", back.id)
        assertEquals("Mini \"2\"\t", back.droneModel)
        assertNull(back.heightAboveGroundM)
        assertNull(back.home)
    }

    @Test fun badOrNewerLinesAreSkipped() {
        assertNull(SurveyRecords.fromJson("not json"))
        assertNull(SurveyRecords.fromJson("{\"schema_version\":99,\"id\":\"a\",\"epoch_ms\":1,\"kind\":\"photo\"}"))
        assertNull(SurveyRecords.fromJson("{\"schema_version\":1,\"id\":\"a\",\"epoch_ms\":1,\"kind\":\"timelapse\"}"))
        val min = SurveyRecords.fromJson("{\"schema_version\":1,\"id\":\"a\",\"epoch_ms\":1,\"kind\":\"photo\",\"future_key\":{\"x\":[1,2]}}")!!
        assertEquals("a", min.id); assertNull(min.position); assertTrue(min.flags.isEmpty())
    }

    @Test fun numbersAreWrittenPlain() {
        assertEquals("38.9071", SurveyRecords.fmt(38.9071, 7))
        assertEquals("-90", SurveyRecords.fmt(-90.0, 2))
        assertEquals("0", SurveyRecords.fmt(-0.0001, 2))
        assertEquals("0.00001", SurveyRecords.fmt(1e-5, 7))
        assertEquals("2.68", SurveyRecords.fmt(2.675, 2))
    }

    @Test fun miniJsonReadsWhatItShould() {
        @Suppress("UNCHECKED_CAST")
        val m = MiniJson.parse(" {\"a\": [1, -2.5e1, true, false, null], \"b\": \"\\u00e9\\/x\", \"c\": {}} ") as Map<String, Any?>
        assertEquals(listOf(1L, -25.0, true, false, null), m["a"])
        assertEquals("é/x", m["b"])
        assertEquals(emptyMap<String, Any?>(), m["c"])
    }

    // ---- CSV

    @Test fun csvQuotesOnlyWhatNeedsIt() {
        assertEquals("plain", SurveyRecords.csvCell("plain"))
        assertEquals("\"a,b\"", SurveyRecords.csvCell("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", SurveyRecords.csvCell("say \"hi\""))
        assertEquals("\"two\nlines\"", SurveyRecords.csvCell("two\nlines"))
        assertEquals("\" padded \"", SurveyRecords.csvCell(" padded "))
        assertEquals("-90", SurveyRecords.csvCell("-90"))
    }

    @Test fun csvHasOneRowPerRecordWithEmptyCellsForNulls() {
        val a = SurveyRecords.withFile(rec(), "DJI_0001.JPG", 1)
        val b = SurveyRecords.build("r2", t0 + 1000, CaptureKind.VIDEO_START, Telemetry(modelName = "=HYPERLINK(\"x\"), Mini, 2"), SurveyGround(), false)
        val csv = SurveyRecords.toCsv(listOf(a, b))
        val lines = csv.split("\r\n")
        assertEquals(4, lines.size) // header, two rows, and the empty string after the last CRLF
        assertEquals("", lines[3])
        assertEquals(SurveyRecords.CSV_COLUMNS.joinToString(","), lines[0])
        val row1 = lines[1].split(",")
        assertEquals(SurveyRecords.CSV_COLUMNS.size, row1.size)
        assertEquals("2025-12-24T18:13:20.123Z", row1[0]); assertEquals("photo", row1[1]); assertEquals("DJI_0001.JPG", row1[2])
        assertEquals("100", row1[SurveyRecords.CSV_COLUMNS.indexOf("height_above_ground_m")])
        // a formula-looking drone name is guarded and quoted (it has commas and quotes); unknown values are empty cells
        assertTrue(lines[2].contains(",\"'=HYPERLINK(\"\"x\"\"), Mini, 2\","))
        assertTrue(lines[2].startsWith("2025-12-24T18:13:21.123Z,video_start,,"))
    }

    // ---- KML

    @Test fun kmlIsValidXmlWithEscapedTextAndTheRecordInTheDescription() {
        val a = SurveyRecords.withFile(rec(tel(pitch = -45.0)), "A&B <1>.JPG", 7)
        val noPos = SurveyRecords.build("r3", t0, CaptureKind.VIDEO_STOP, Telemetry(), SurveyGround(), false)
        val kml = SurveyRecords.toKml(listOf(a, noPos), title = "Tom's \"survey\" & <stuff>\u0001")
        assertTrue(kml.contains("A&amp;B &lt;1&gt;.JPG"))
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(kml.byteInputStream())
        val name = (doc.getElementsByTagNameNS("*", "Document").item(0) as Element).getElementsByTagNameNS("*", "name").item(0).textContent
        assertEquals("Tom's \"survey\" & <stuff>", name)
        val marks = doc.getElementsByTagNameNS("*", "Placemark")
        assertEquals(2, marks.length) // one capture with a position, one footprint; the record with no position is left out
        val desc = (marks.item(0) as Element).getElementsByTagNameNS("*", "description").item(0).textContent
        assertTrue(desc.contains("drone_file: A&B <1>.JPG"))
        assertTrue(desc.contains("gimbal_pitch_deg: -45"))
        assertTrue(desc.contains("height_above_ground_m: 100"))
        // shown at its height above the ground, which is known here
        val coords = (marks.item(0) as Element).getElementsByTagNameNS("*", "coordinates").item(0).textContent
        assertEquals("-120.8388,38.9071,100", coords)
        // the parser this app reads KML with takes it too
        assertEquals(2, Kml.parseAny(kml.toByteArray()).placemarks.size)
    }

    @Test fun xmlEscapesEverySpecialCharacter() {
        assertEquals("&amp;&lt;&gt;&quot;&apos;", SurveyRecords.xml("&<>\"'"))
        assertEquals("ab\n", SurveyRecords.xml("a\u0000b\n"))
        assertEquals("é😀", SurveyRecords.xml("é😀"))
    }

    // ---- GeoJSON

    @Test fun geoJsonHasPointsWithPropertiesAndClosedCounterClockwiseFootprints() {
        val a = rec(tel(pitch = -60.0, gimbalYaw = 30.0))
        val noPos = SurveyRecords.build("r3", t0, CaptureKind.VIDEO_STOP, Telemetry(), SurveyGround(), false)
        @Suppress("UNCHECKED_CAST")
        val fc = MiniJson.parse(SurveyRecords.toGeoJson(listOf(a, noPos))) as Map<String, Any?>
        assertEquals("FeatureCollection", fc["type"])
        val features = fc["features"] as List<Map<String, Any?>>
        assertEquals(2, features.size)
        val pt = features[0]
        val g = pt["geometry"] as Map<String, Any?>
        assertEquals("Point", g["type"])
        assertEquals(listOf(-120.8388, 38.9071), g["coordinates"])
        val props = pt["properties"] as Map<String, Any?>
        assertEquals("photo", props["kind"]); assertEquals(-60L, props["gimbal_pitch_deg"]); assertEquals(null, props["drone_file_index"])
        val poly = features[1]["geometry"] as Map<String, Any?>
        assertEquals("Polygon", poly["type"])
        val ring = (poly["coordinates"] as List<List<List<Double>>>)[0]
        assertEquals(ring.first(), ring.last())
        var area = 0.0
        for (i in 0 until ring.size - 1) area += ring[i][0] * ring[i + 1][1] - ring[i + 1][0] * ring[i][1]
        assertTrue("outer ring is counter-clockwise", area > 0)
    }

    // ---- matching the drone's file names

    @Test fun photoFileGoesToTheLatestPhotoOfTheLastFiveSeconds() {
        val old = rec(id = "old", at = t0)
        val new = rec(id = "new", at = t0 + 10_000)
        val list = listOf(new, old)
        val k = SurveyRecords.FileKind.PHOTO
        assertEquals(SurveyRecords.FileMatch.Attach(listOf("new")), SurveyRecords.matchFile(list, k, 1, t0 + 11_000, false))
        assertEquals(SurveyRecords.FileMatch.Ignore, SurveyRecords.matchFile(list, k, 1, t0 + 16_000, false))
        assertEquals(SurveyRecords.FileMatch.NewIntervalPhoto, SurveyRecords.matchFile(list, k, 1, t0 + 16_000, true))
        assertEquals(SurveyRecords.FileMatch.Ignore, SurveyRecords.matchFile(list, SurveyRecords.FileKind.OTHER, 1, t0 + 11_000, false))
        // a video file never lands on a photo
        assertEquals(SurveyRecords.FileMatch.Ignore, SurveyRecords.matchFile(list, SurveyRecords.FileKind.VIDEO, 2, t0 + 11_000, false))
    }

    @Test fun aTimedSeriesMakesANewRecordForEachNewShot() {
        val k = SurveyRecords.FileKind.PHOTO
        val pressed = rec(id = "press", at = t0)
        // the first file of the series goes on the shutter press, even while the series runs
        assertEquals(SurveyRecords.FileMatch.Attach(listOf("press")), SurveyRecords.matchFile(listOf(pressed), k, 10, t0 + 800, true))
        val withFirst = SurveyRecords.withFile(pressed, "DJI_0010.JPG", 10)
        // its RAW twin (same index) joins it; the next shot, 2 s later with a new index, is a new record
        assertEquals(SurveyRecords.FileMatch.Attach(listOf("press")), SurveyRecords.matchFile(listOf(withFirst), k, 10, t0 + 900, true))
        assertEquals(SurveyRecords.FileMatch.NewIntervalPhoto, SurveyRecords.matchFile(listOf(withFirst), k, 11, t0 + 2_800, true))
        // without a series, a burst's next file stays on the same press
        assertEquals(SurveyRecords.FileMatch.Attach(listOf("press")), SurveyRecords.matchFile(listOf(withFirst), k, 11, t0 + 1_200, false))
    }

    @Test fun videoFileGoesToItsStopAndStart() {
        val start = rec(kind = CaptureKind.VIDEO_START, id = "start", at = t0)
        val photo = rec(id = "p", at = t0 + 5_000)
        val stop = rec(kind = CaptureKind.VIDEO_STOP, id = "stop", at = t0 + 60_000)
        val list = listOf(stop, photo, start)
        assertEquals(SurveyRecords.FileMatch.Attach(listOf("stop", "start")), SurveyRecords.matchFile(list, SurveyRecords.FileKind.VIDEO, 2, t0 + 61_500, false))
        // a start that already has its file isn't given another
        val list2 = listOf(stop, SurveyRecords.withFile(start, "DJI_0002.MP4", 2))
        assertEquals(SurveyRecords.FileMatch.Attach(listOf("stop")), SurveyRecords.matchFile(list2, SurveyRecords.FileKind.VIDEO, 2, t0 + 61_500, false))
        assertEquals(SurveyRecords.FileMatch.Ignore, SurveyRecords.matchFile(list, SurveyRecords.FileKind.VIDEO, 2, t0 + 70_000, false))
    }

    @Test fun fileKindsAndAddingAFileOnce() {
        assertEquals(SurveyRecords.FileKind.PHOTO, SurveyRecords.fileKind("JPEG"))
        assertEquals(SurveyRecords.FileKind.PHOTO, SurveyRecords.fileKind("RAW_DNG"))
        assertEquals(SurveyRecords.FileKind.VIDEO, SurveyRecords.fileKind("MP4"))
        assertEquals(SurveyRecords.FileKind.OTHER, SurveyRecords.fileKind(null))
        val r = SurveyRecords.withFile(SurveyRecords.withFile(rec(), "DJI_0005.JPG", 5), "DJI_0005.JPG", 5)
        assertEquals(listOf("DJI_0005.JPG"), r.droneFiles)
        assertEquals(5, r.droneFileIndex)
    }
}
