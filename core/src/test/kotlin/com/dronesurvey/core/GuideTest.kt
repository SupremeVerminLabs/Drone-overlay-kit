package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTest {
    private val here = LatLon(38.9071, -120.8388)

    @Test fun guidesToASpotWithATurn() {
        val spot = GuideTarget("Gate", Geo.fromEastNorth(here, 100.0, 0.0))
        val r = Guide.read(spot, here, 40.0, 0.0, -30.0)!!
        assertEquals(100.0, r.distanceM, 0.5); assertEquals(90.0, r.turnDeg!!, 0.5)
        assertNull(r.climbM); assertNull(r.headingOffDeg); assertFalse(r.inPlace)
        assertEquals("Gate: 328 ft, turn right 90°", Guide.line(spot, r))
        val ahead = Guide.read(spot, here, 40.0, 92.0, -30.0)!!
        assertEquals("Gate: 328 ft ahead", Guide.line(spot, ahead))
        val left = Guide.read(spot, here, 40.0, 180.0, null)!!
        assertTrue(Guide.line(spot, left), Guide.line(spot, left).contains("turn left 90°"))
    }

    @Test fun insideTheSpotsCircleSaysSo() {
        val spot = Guide.forSpot(Spot("Problem 1", Geo.fromEastNorth(here, 0.0, 5.0), "tapped on the video, 200 ft from the drone, likely within 23 ft"))
        assertEquals(23 * 0.3048, spot.radiusM, 1e-6)
        val r = Guide.read(spot, here, null, 0.0, null)!!
        assertTrue(r.insideRadius)
        assertTrue(Guide.line(spot, r).contains("inside its circle"))
        assertEquals(0.4 * 1609.344, Guide.likelyErrorFromNote("95% within 0.4 mi")!!, 1e-6)
        assertNull(Guide.likelyErrorFromNote("no figure"))
    }

    @Test fun repeatNeedsPlaceHeightHeadingAndTilt() {
        val tel = Telemetry(connected = true, stateFresh = true, model = DroneModel.MAVIC_AIR_2, position = here, heightM = 60.0, home = here,
            homeSet = true, aircraftYawDeg = 30.0, gimbalYawDeg = 30.0, gimbalPitchDeg = -45.0, gimbalPitchReported = true, gpsLevel = 5, cameraMode = CameraMode.PHOTO)
        val rec = SurveyRecords.build("r", 0, CaptureKind.PHOTO, tel, SurveyGround(), false).copy(photoNumber = 12)
        val t = Guide.forRecord(rec)!!
        assertEquals("P-012", t.name); assertTrue(t.repeat)
        val away = Geo.fromEastNorth(here, -8.0, 0.0)
        val r = Guide.read(t, away, 50.0, 10.0, -35.0)!!
        assertEquals(10.0, r.climbM!!, 1e-6); assertEquals(20.0, r.headingOffDeg!!, 1e-6); assertEquals(-10.0, r.tiltOffDeg!!, 1e-6)
        assertFalse(r.inPlace)
        assertEquals("P-012: 26 ft, turn right 80° · climb 33 ft · yaw 20° right · tilt 10° down", Guide.line(t, r))
        val there = Guide.read(t, Geo.fromEastNorth(here, 1.0, 1.0), 61.0, 33.0, -43.0)!!
        assertTrue(there.inPlace)
        assertEquals("P-012: in place, take the photo", Guide.line(t, there))
        // no position, no repeat
        assertNull(Guide.forRecord(rec.copy(position = null)))
    }

    @Test fun aLostLinkNeverReadsAsInPlace() {
        val spot = GuideTarget("P-003", here, heightAboveTakeoffM = 40.0, headingDeg = 90.0, tiltDeg = -30.0, recordId = "r1")
        val live = Telemetry(connected = true, stateFresh = true, position = here, heightM = 40.0, gimbalYawDeg = 90.0, gimbalPitchDeg = -30.0, gimbalPitchReported = true)
        assertTrue(Guide.live(spot, live)!!.inPlace)
        assertEquals("P-003: in place, take the photo", Guide.cardLine(spot, live))
        // the link drops: telemetry keeps the last position, but there is no reading and no green line
        val lost = live.copy(stateFresh = false)
        assertNull(Guide.live(spot, lost))
        assertEquals("P-003: link lost, no fresh drone position", Guide.cardLine(spot, lost))
        assertEquals("P-003: no drone position", Guide.cardLine(spot, live.copy(connected = false)))
    }

    @Test fun aRepeatFailsClosedOnMissingValues() {
        val spot = GuideTarget("P-004", here, heightAboveTakeoffM = 40.0, headingDeg = 90.0, tiltDeg = -30.0, recordId = "r1")
        assertTrue(Guide.read(spot, here, 40.0, 90.0, -30.0)!!.inPlace)
        assertFalse("no live height", Guide.read(spot, here, null, 90.0, -30.0)!!.inPlace)
        assertFalse("no live heading", Guide.read(spot, here, 40.0, null, -30.0)!!.inPlace)
        assertFalse("no live tilt", Guide.read(spot, here, 40.0, 90.0, null)!!.inPlace)
        // a tilt the gimbal didn't report doesn't count
        val t = Telemetry(connected = true, stateFresh = true, position = here, heightM = 40.0, gimbalYawDeg = 90.0, gimbalPitchDeg = -30.0)
        assertFalse(Guide.live(spot, t)!!.inPlace)
    }

    @Test fun heightsFromAnotherTakeoffAreCorrectedOrFlagged() {
        val oldHome = Geo.fromEastNorth(here, -200.0, 0.0)
        val spot = GuideTarget("P-005", here, heightAboveTakeoffM = 40.0, recordId = "r1", takeoffHome = oldHome, takeoffSeaLevelM = 508.0)
        // this take-off is 8 m lower, so the same spot is 48 m above it
        val fixed = Guide.read(spot, here, 48.0, null, null, takeoffSeaLevelM = 500.0, home = here)!!
        assertEquals(0.0, fixed.climbM!!, 0.01); assertTrue(fixed.inPlace); assertFalse(fixed.heightUnsure)
        // this take-off's height unknown and 200 m away: the climb can't be trusted, never in place
        val unsure = Guide.read(spot, here, 40.0, null, null, home = here)!!
        assertTrue(unsure.heightUnsure); assertFalse(unsure.inPlace)
        assertTrue(Guide.line(spot, unsure).contains("height unsure"))
        // same take-off spot: heights compare as they are
        assertTrue(Guide.read(spot, here, 40.0, null, null, home = oldHome)!!.inPlace)
    }
}
