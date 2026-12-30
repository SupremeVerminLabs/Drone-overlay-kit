package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TapLocateTest {
    private val home = LatLon(38.9, -120.8)
    private val fov = CameraFov.of(DroneModel.MINI_2, CameraMode.VIDEO)

    @Test fun pictureCentreMatchesTheFootprintCentre() {
        val pose = CameraPose(home, 60.0, 30.0, -35.0)
        val fix = TapLocate.locate(pose, fov, 0.5, 0.5, tiltReported = true)!!
        val centre = FootprintCalc.compute(pose, fov)!!.center!!
        assertTrue(Geo.distanceM(fix.position, centre) < 0.5)
        assertEquals(TapGround.FLAT, fix.ground)
        assertEquals(60.0 / kotlin.math.tan(Geo.rad(35.0)), fix.groundRangeM, 0.5)
    }

    @Test fun lowerInThePictureIsNearerAndRightIsClockwise() {
        val pose = CameraPose(home, 60.0, 0.0, -30.0)
        val mid = TapLocate.locate(pose, fov, 0.5, 0.5, true)!!
        val low = TapLocate.locate(pose, fov, 0.5, 0.9, true)!!
        val right = TapLocate.locate(pose, fov, 0.9, 0.5, true)!!
        assertTrue(low.groundRangeM < mid.groundRangeM)
        assertTrue(Geo.toEastNorth(home, right.position).first > 1.0)   // camera faces north: right is east
    }

    @Test fun straightDownLandsUnderTheDrone() {
        val fix = TapLocate.locate(CameraPose(home, 50.0, 0.0, -90.0), fov, 0.5, 0.5, true)!!
        assertTrue(Geo.distanceM(fix.position, home) < 0.5)
        assertTrue(fix.likelyErrorM <= 5.0)
    }

    @Test fun skyAndNearHorizonGiveNothingOnLevelGround() {
        val level = CameraPose(home, 60.0, 0.0, 0.0)
        assertNull(TapLocate.locate(level, fov, 0.5, 0.2, true))              // above the horizon
        assertNull(TapLocate.locate(level, fov, 0.5, 0.55, true))             // a few degrees below: too flat to trust
        assertNull(TapLocate.locate(level, fov, 1.5, 0.5, true))              // outside the picture
    }

    @Test fun followsRisingGroundAndStopsShortOfTheLevelGuess() {
        // a hill rising 1 m per 10 m north of home; camera 300 m above sea level, ground at home 200 m
        val ground: (LatLon) -> Double? = { p -> 200.0 + maxOf(0.0, Geo.toEastNorth(home, p).second) * 0.1 }
        val pose = CameraPose(home, 100.0, 0.0, -20.0)
        val flat = TapLocate.locate(pose, fov, 0.5, 0.5, true)!!
        val hill = TapLocate.locate(pose, fov, 0.5, 0.5, true, cameraMslM = 300.0, groundMsl = ground)!!
        assertEquals(TapGround.LIDAR, hill.ground)
        assertTrue(hill.groundRangeM < flat.groundRangeM)
        // the hit really is on the ground: ray height there equals the hill height
        val r = hill.groundRangeM
        assertEquals(200.0 + r * 0.1, 300.0 - r * kotlin.math.tan(Geo.rad(20.0)), 0.3)
    }

    @Test fun missingHeightsFallBackToLevelGround() {
        val pose = CameraPose(home, 100.0, 0.0, -30.0)
        val fix = TapLocate.locate(pose, fov, 0.5, 0.5, true, cameraMslM = 300.0, groundMsl = { null })!!
        assertEquals(TapGround.FLAT, fix.ground)
        assertTrue(fix.note().contains("assumes level ground"))
    }

    @Test fun errorGrowsWithDistanceAndAGuessedTilt() {
        val pose = CameraPose(home, 60.0, 0.0, -45.0)
        val steep = TapLocate.locate(pose, fov, 0.5, 0.5, true)!!
        val shallow = TapLocate.locate(pose.copy(pitchDeg = -15.0), fov, 0.5, 0.5, true)!!
        val guessed = TapLocate.locate(pose, fov, 0.5, 0.5, false)!!
        assertTrue(shallow.likelyErrorM > steep.likelyErrorM)
        assertTrue(guessed.likelyErrorM > steep.likelyErrorM)
        assertTrue(steep.likelyErrorM >= TapLocate.GPS_ERROR_M)
    }

    @Test fun pinLabelFitsTheSecondPhoneLimit() {
        val fix = TapLocate.locate(CameraPose(home, 120.0, 0.0, -12.0), fov, 0.5, 0.5, false)
        assertNotNull(fix)
        assertTrue(fix!!.pinLabel.length <= 40)
    }

    @Test fun roundsUpWithoutClaimingPrecision() {
        assertEquals(4.0, TapLocate.roundUp(3.2), 0.0)
        assertEquals(15.0, TapLocate.roundUp(11.0), 0.0)
        assertEquals(60.0, TapLocate.roundUp(51.0), 0.0)
    }

    @Test fun rangefinderReadsStraightLineDistanceAndSpotHeight() {
        // level ground: 60 m up looking 30° down, the slant range is 60 / sin 30° = 120 m
        val flat = TapLocate.locate(CameraPose(home, 60.0, 0.0, -30.0), fov, 0.5, 0.5, true, cameraMslM = 260.0, groundMsl = { null })!!
        assertEquals(120.0, flat.slantRangeM, 0.5)
        assertEquals(200.0, flat.spotMslM!!, 0.01)
        // on the hill the spot's ground height is the hill's there
        val ground: (LatLon) -> Double? = { p -> 200.0 + maxOf(0.0, Geo.toEastNorth(home, p).second) * 0.1 }
        val hill = TapLocate.locate(CameraPose(home, 100.0, 0.0, -20.0), fov, 0.5, 0.5, true, cameraMslM = 300.0, groundMsl = ground)!!
        assertEquals(200.0 + hill.groundRangeM * 0.1, hill.spotMslM!!, 0.3)
        assertEquals(kotlin.math.hypot(hill.groundRangeM, 300.0 - hill.spotMslM!!), hill.slantRangeM, 0.01)
        // straight down: the range is the height
        assertEquals(50.0, TapLocate.locate(CameraPose(home, 50.0, 0.0, -90.0), fov, 0.5, 0.5, true)!!.slantRangeM, 0.01)
    }

    @Test fun homePinOnlyWhileFlyingWithAHomePoint() {
        val t = Telemetry(home = home, homeSet = true, flying = true)
        assertEquals(home, ArPins.homePin(t)!!.position)
        assertNull(ArPins.homePin(t.copy(flying = false)))
        assertNull(ArPins.homePin(t.copy(homeSet = false)))
    }
}
