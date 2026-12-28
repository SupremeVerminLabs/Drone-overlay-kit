package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotogrammetryExportTest {
    private val here = LatLon(38.9071, -120.8388)

    private fun tel(heightM: Double? = 100.0, pitch: Double? = -90.0) = Telemetry(
        connected = true, stateFresh = true, model = DroneModel.MAVIC_AIR_2, modelName = "MAVIC_AIR_2", position = here, heightM = heightM,
        home = here, homeSet = true, aircraftYawDeg = 0.0, aircraftPitchDeg = 0.0, aircraftRollDeg = 0.0, gpsLevel = 5, satellites = 17,
        gimbalPitchDeg = pitch, gimbalPitchReported = true, gimbalYawDeg = 0.0, cameraMode = CameraMode.PHOTO,
    )

    private fun photo(id: String, files: List<String>, ground: SurveyGround = SurveyGround(1.5, 500.0, 500.0), demo: Boolean = false,
                      kind: CaptureKind = CaptureKind.PHOTO, t: Telemetry = tel()) =
        SurveyRecords.build(id, 1_766_600_000_000L, kind, t, ground, demo, cameraSetting = "PHOTO_SINGLE", appVersion = "test")
            .copy(droneFiles = files)

    @Test fun altitudeIsGroundPlusDeckPlusHeight() {
        val poses = SurveyExport.photoPoses(listOf(photo("a", listOf("DCIM/100MEDIA/DJI_0001.JPG"))))
        assertEquals(1, poses.size)
        assertEquals("DJI_0001.JPG", poses[0].file)
        assertEquals(601.5, poses[0].altitudeM!!, 1e-9)
    }

    @Test fun rawPlusJpegGivesTwoLinesAndOthersAreSkipped() {
        val recs = listOf(
            photo("a", listOf("DJI_0002.JPG", "DJI_0002.DNG")),
            photo("demo", listOf("DJI_0003.JPG"), demo = true),
            photo("nofile", emptyList()),
            photo("video", listOf("DJI_0004.MP4"), kind = CaptureKind.VIDEO_START),
        )
        assertEquals(listOf("DJI_0002.JPG", "DJI_0002.DNG"), SurveyExport.photoPoses(recs).map { it.file })
    }

    @Test fun unknownGroundLeavesAltitudeOut() {
        val r = photo("a", listOf("DJI_0005.JPG"), ground = SurveyGround(0.0, null, null))
        assertNull(SurveyExport.photoPoses(listOf(r))[0].altitudeM)
        assertEquals("EPSG:4326\nDJI_0005.JPG -120.8388 38.9071\n", SurveyExport.odmGeo(listOf(r)))
    }

    @Test fun odmGeoFormat() {
        val geo = SurveyExport.odmGeo(listOf(photo("a", listOf("DJI_0001.JPG"))))
        assertEquals("EPSG:4326\nDJI_0001.JPG -120.8388 38.9071 601.5\n", geo)
    }

    @Test fun metashapePitchIsZeroStraightDown() {
        val csv = SurveyExport.metashapeCsv(listOf(photo("a", listOf("DJI_0001.JPG"), t = tel(pitch = -60.0))))
        val lines = csv.split("\r\n")
        assertEquals("label,longitude,latitude,altitude,yaw,pitch,roll", lines[0])
        val cells = lines[1].split(",")
        assertEquals(listOf("DJI_0001.JPG", "-120.8388", "38.9071", "601.5"), cells.take(4))
        assertEquals("30", cells[5])
        assertEquals("0", cells[6])
    }
}
