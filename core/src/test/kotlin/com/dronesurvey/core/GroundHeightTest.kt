package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GroundHeightTest {
    @Test fun onASecondFloorDeckTheDroneIsAboveGroundBeforeTakeOff() {
        assertEquals(4.0, GroundHeight.aboveGroundM(0.0, 4.0, null, null), 1e-9)
    }

    @Test fun groundFallingAwayUnderTheDroneAddsHeight() {
        // took off from ground at 600 m; the drone is 40 m up over a valley floor at 580 m
        assertEquals(60.0, GroundHeight.aboveGroundM(40.0, 0.0, 600.0, 580.0), 1e-9)
        assertEquals(30.0, GroundHeight.aboveGroundM(40.0, 0.0, 600.0, 610.0), 1e-9)
    }

    @Test fun unknownGroundHeightsFallBackToHeightAboveTakeOff() {
        assertEquals(40.0, GroundHeight.aboveGroundM(40.0, 0.0, 600.0, null), 1e-9)
    }

    @Test fun footprintDrawsOnTheDeckWithTheOffset() {
        val pos = LatLon(38.9, -120.8)
        val t = Telemetry(connected = true, position = pos, heightM = 0.0, aircraftYawDeg = 90.0, gimbalPitchDeg = -45.0)
        assertNull(t.cameraPose()?.let { FootprintCalc.compute(it, Fov(80.0, 60.0)) })
        val pose = t.cameraPose(GroundHeight.groundOffsetM(0.0, 5.0, null, null))
        assertEquals(5.0, pose!!.heightM, 1e-9)
        assertNotNull(FootprintCalc.compute(pose, Fov(80.0, 60.0)))
    }

    @Test fun stepsInWholeMetresWithinLimits() {
        assertEquals(1.0, GroundHeight.step(0.0, 1), 0.0)
        assertEquals(0.0, GroundHeight.step(0.0, -1), 0.0)
        assertEquals(GroundHeight.MAX_TAKEOFF_AGL_M, GroundHeight.step(GroundHeight.MAX_TAKEOFF_AGL_M, 1), 0.0)
    }
}
