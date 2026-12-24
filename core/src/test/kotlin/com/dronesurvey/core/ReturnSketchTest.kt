package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReturnSketchTest {
    private fun profile(vararg g: Double?) = g.mapIndexed { i, v -> i.toDouble() / (g.size - 1) to v }

    @Test fun ridgeAboveTheReturnHeightIsBelow() {
        // home ground 500 m, return setting 60 m (line at 560 m), ridge at 575 m
        val c = ReturnSketch.check(60, 40.0, 500.0, profile(500.0, 510.0, 575.0, 530.0, 520.0))
        assertEquals(ReturnState.BELOW, c.state)
        assertEquals(-15.0, c.minClearanceM!!, 1e-9)
        assertEquals(0.5, c.worstAt!!, 1e-9)
        assertEquals(60.0, c.nominalAboveHomeM!!, 1e-9)
    }

    @Test fun droneAlreadyHigherThanTheSettingUsesItsOwnHeight() {
        val c = ReturnSketch.check(60, 100.0, 500.0, profile(500.0, 510.0, 575.0, 530.0, 520.0))
        assertEquals(100.0, c.nominalAboveHomeM!!, 1e-9)
        assertEquals(ReturnState.CLEAR, c.state)
        assertEquals(25.0, c.minClearanceM!!, 1e-9)
    }

    @Test fun smallMarginIsClose() {
        val c = ReturnSketch.check(60, 30.0, 500.0, profile(500.0, 520.0, 550.0, 530.0, 520.0))
        assertEquals(ReturnState.CLOSE, c.state)
    }

    @Test fun missingSettingOrMostlyMissingGroundIsUnknown() {
        val noSetting = ReturnSketch.check(null, 40.0, 500.0, profile(500.0, 510.0, 575.0, 530.0, 520.0))
        assertEquals(ReturnState.UNKNOWN, noSetting.state)
        assertNull(noSetting.nominalAboveHomeM)
        assertNull(noSetting.minClearanceM)

        val holes = ReturnSketch.check(60, 40.0, 500.0, profile(500.0, null, null, null, 520.0))
        assertEquals(ReturnState.UNKNOWN, holes.state)
        assertTrue(holes.partial)

        val noHome = ReturnSketch.check(60, 40.0, null, profile(500.0, 510.0, 520.0))
        assertEquals(ReturnState.UNKNOWN, noHome.state)
    }

    @Test fun aFewHolesStillAnswerButSaySo() {
        val c = ReturnSketch.check(60, 40.0, 500.0, profile(500.0, 505.0, null, 510.0, 515.0))
        assertEquals(ReturnState.CLEAR, c.state)
        assertTrue(c.partial)
        val full = ReturnSketch.check(60, 40.0, 500.0, profile(500.0, 505.0, 510.0, 515.0))
        assertFalse(full.partial)
    }
}
