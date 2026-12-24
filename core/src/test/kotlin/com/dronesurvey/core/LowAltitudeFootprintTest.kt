package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The footprint low down: it must not claim ground the camera can't usefully see. */
class LowAltitudeFootprintTest {
    private val home = LatLon(38.9, -120.8)
    private val air2Video = CameraFov.of(DroneModel.MAVIC_AIR_2, CameraMode.VIDEO)
    private fun farthest(f: Footprint) = f.outline.maxOf { Geo.distanceM(home, it) }

    @Test fun usefulRangeGrowsWithHeight() {
        assertEquals(56.7, FootprintCalc.usefulRangeM(10.0), 0.1)
        assertEquals(680.6, FootprintCalc.usefulRangeM(120.0), 0.2)
        assertEquals(1500.0, FootprintCalc.usefulRangeM(500.0), 1e-9)
        assertEquals(0.0, FootprintCalc.usefulRangeM(0.0), 1e-9)
    }

    @Test fun levelCameraAtTenMetresStopsAtFiftySevenMetres() {
        val f = FootprintCalc.compute(CameraPose(home, 10.0, 0.0, 0.0), air2Video)!!
        assertTrue(f.clipped)
        assertTrue("far edge ${farthest(f)}", farthest(f) <= 56.8)       // was 1500 m before
        assertNull(f.center)                                               // the middle of the picture is the horizon
    }

    @Test fun shallowTiltAtFiveMetres() {
        val f = FootprintCalc.compute(CameraPose(home, 5.0, 0.0, -15.0), air2Video)!!
        assertTrue(farthest(f) <= 28.4)
        // the near edge is unchanged: bottom of the picture, 15 + half the vertical view below the horizon
        val nearDeg = 15.0 + air2Video.vDeg / 2
        val near = f.outline.minOf { Geo.distanceM(home, it) }
        assertEquals(5.0 / Math.tan(Math.toRadians(nearDeg)), near, 0.3)
    }

    @Test fun straightDownLowIsUnchanged() {
        val f = FootprintCalc.compute(CameraPose(home, 10.0, 0.0, -90.0), Fov(60.0, 45.0))!!
        assertFalse(f.clipped)
        val es = f.outline.map { Geo.toEastNorth(home, it) }
        assertEquals(5.77, es.maxOf { it.first }, 0.05)                  // 10 m x tan(30)
    }

    @Test fun steepTiltHighUpIsNotCut() {
        val f = FootprintCalc.compute(CameraPose(home, 100.0, 0.0, -60.0), air2Video)!!
        assertFalse(f.clipped)
    }
}
