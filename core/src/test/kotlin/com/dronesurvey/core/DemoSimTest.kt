package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoSimTest {
    private val home = LatLon(38.9071, -120.8388)

    private fun DemoSim.run(sec: Double, until: (DemoSim) -> Boolean = { false }): Double {
        var t = 0.0
        while (t < sec) { step(0.1); t += 0.1; if (until(this)) break }
        return t
    }

    @Test fun startsCirclingAndStaysOnTheCircle() {
        val d = DemoSim(home)
        d.run(200.0)
        val t = d.telemetry()
        assertTrue(t.flying)
        assertEquals(120.0, t.distanceFromHomeM!!, 3.0)
        assertEquals(60.0, t.heightM!!, 0.5)
        assertEquals(8.0, t.horizontalSpeedMs, 0.1)
    }

    @Test fun takeoffFromTheGroundHoversThenClimbsOut() {
        val d = DemoSim(home, startFlying = false)
        assertFalse(d.telemetry().flying)
        assertNull(d.perform(FlightAction.TAKEOFF))
        d.run(10.0) { it.phase == DemoSim.Phase.HOVER }
        assertEquals(DemoSim.Phase.HOVER, d.phase)
        assertEquals(1.2, d.telemetry().heightM!!, 0.01)
        d.run(60.0) { it.phase == DemoSim.Phase.CIRCLE }
        assertEquals(DemoSim.Phase.CIRCLE, d.phase)
        assertNotNull(d.perform(FlightAction.TAKEOFF))   // already flying
    }

    @Test fun landingWaitsForTheConfirmThenTouchesDown() {
        val d = DemoSim(home)
        assertNull(d.perform(FlightAction.LAND))
        assertTrue(d.telemetry().landing)
        d.run(120.0) { it.phase == DemoSim.Phase.WAIT_CONFIRM }
        val t = d.telemetry()
        assertTrue(t.landingConfirmationNeeded)
        assertEquals(0.6, t.heightM!!, 0.01)
        assertTrue(FlightSafety.check(FlightAction.CONFIRM_LANDING, t).allowed)
        assertNull(d.perform(FlightAction.CONFIRM_LANDING))
        d.run(10.0) { it.phase == DemoSim.Phase.GROUND }
        assertFalse(d.telemetry().flying)
        assertFalse(d.telemetry().motorsOn)
        assertEquals(0.0, d.telemetry().heightM!!, 1e-9)
    }

    @Test fun returnHomeClimbsFliesBackAndLands() {
        val d = DemoSim(home)
        d.run(5.0)
        assertNull(d.perform(FlightAction.RETURN_HOME))
        assertTrue(d.telemetry().goingHome)
        var maxH = 0.0
        d.run(200.0) { maxH = maxOf(maxH, it.telemetry().heightM!!); it.phase == DemoSim.Phase.GROUND }
        val t = d.telemetry()
        assertFalse(t.flying)
        assertEquals(0.0, t.distanceFromHomeM!!, 0.6)
        assertTrue(maxH >= 59.0)   // it was already above the 40 m return height, so it kept its height
    }

    @Test fun stopReturnHomeHoversThenRejoinsTheCircle() {
        val d = DemoSim(home)
        d.perform(FlightAction.RETURN_HOME)
        d.run(8.0)
        assertNull(d.perform(FlightAction.CANCEL_RETURN_HOME))
        assertEquals(DemoSim.Phase.HOVER, d.phase)
        assertFalse(d.telemetry().goingHome)
        d.run(1.0)
        assertEquals(0.0, d.telemetry().horizontalSpeedMs, 1e-9)
        d.run(120.0) { it.phase == DemoSim.Phase.CIRCLE }
        assertEquals(DemoSim.Phase.CIRCLE, d.phase)
    }

    @Test fun recordingClockCounts() {
        val d = DemoSim(home)
        d.recording = true
        d.run(12.0)
        assertTrue(d.telemetry().recordingSec in 11..12)
        d.recording = false; d.recording = true
        assertEquals(0, d.telemetry().recordingSec)
    }

    @Test fun simulatorIsRefused() {
        assertNotNull(DemoSim(home).perform(FlightAction.START_SIMULATOR))
    }
}
