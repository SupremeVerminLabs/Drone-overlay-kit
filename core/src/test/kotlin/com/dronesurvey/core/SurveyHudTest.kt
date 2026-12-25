package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SurveyHudTest {
    private val fov = Fov(70.0, 40.0)

    @Test fun tapeIsCentredOnTheHeadingWithLetters() {
        val t = SurveyHud.tape(90.0, 90.0)
        val e = t.first { it.bearingDeg == 90 }
        assertEquals(0.5, e.xFrac, 1e-9); assertEquals("E", e.label)
        assertEquals(0.0, t.first { it.bearingDeg == 45 }.xFrac, 1e-9)
        assertEquals("120", t.first { it.bearingDeg == 120 }.label)
        assertTrue(t.first { it.bearingDeg == 95 }.label == null)
    }

    @Test fun tapeWrapsThroughNorth() {
        val t = SurveyHud.tape(355.0, 60.0)
        val n = t.first { it.bearingDeg == 0 }
        assertEquals("N", n.label)
        assertEquals(0.5 + 5.0 / 60.0, n.xFrac, 1e-9)
        assertTrue(t.any { it.bearingDeg == 330 })
    }

    @Test fun horizonIsInTheMiddleWhenLevelAndHighWhenLookingDown() {
        assertEquals(0.5, SurveyHud.horizonY(0.0, fov), 1e-9)
        // looking 20 degrees down with a 40 degree tall picture: the horizon is at the top edge
        assertEquals(0.0, SurveyHud.horizonY(-20.0, fov), 1e-9)
        // tilted up 10 degrees: the horizon drops below the middle
        assertTrue(SurveyHud.horizonY(10.0, fov) > 0.5)
    }

    @Test fun ladderShowsOnlyRungsOnThePicture() {
        val l = SurveyHud.ladder(-35.0, fov)
        assertEquals(listOf(-50, -40, -30, -20), l.map { it.elevationDeg })
        assertTrue(l.all { it.yFrac in 0.0..1.0 })
    }

    @Test fun viewSettingFallsBackToStandard() {
        assertEquals(VideoView.CLEAN, VideoView.of("CLEAN"))
        assertEquals(VideoView.STANDARD, VideoView.of("nonsense"))
        assertEquals(VideoView.STANDARD, VideoView.of(null))
    }

    @Test fun gimbalUpLimitsFollowDjiFigures() {
        assertEquals(24.0, GimbalLimits.upLimit(DroneModel.MAVIC_AIR_2, true), 1e-9)
        assertEquals(20.0, GimbalLimits.upLimit(DroneModel.MINI_2, true), 1e-9)
        assertEquals(0.0, GimbalLimits.upLimit(DroneModel.MAVIC_AIR_2, false), 1e-9)
        assertEquals(0.0, GimbalLimits.clamp(10.0, 0.0), 1e-9)
        assertEquals(24.0, GimbalLimits.clamp(40.0, 24.0), 1e-9)
        assertEquals(-90.0, GimbalLimits.clamp(-120.0, 24.0), 1e-9)
    }
}
