package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Acceptance C02 (Astra pack 02), the rules half: after a reconnect, whether a flight action is offered comes from the link
 * (connected), a fresh flight-controller report (stateFresh) and the drone's state, and never from video. What the screen
 * shows when telemetry is back but no frames arrive needs a real drone and is not covered here.
 */
class ConnectionRulesTest {
    private val flying = Telemetry(connected = true, stateFresh = true, flying = true, motorsOn = true, homeSet = true, batteryPct = 80,
        position = LatLon(38.9071, -120.8388), home = LatLon(38.9071, -120.8388), heightM = 30.0, gpsLevel = 5, uplinkPct = 90, downlinkPct = 90)
    private val ground = Telemetry(connected = true, stateFresh = true, homeSet = true, batteryPct = 80, gpsLevel = 5, uplinkPct = 90, downlinkPct = 90)

    @Test fun c02_telemetryHasNoVideoInput() {
        val names = Telemetry::class.java.declaredFields.map { it.name }
        val video = names.filter { it.contains("video", ignoreCase = true) || it.contains("frame", ignoreCase = true) || it.contains("feed", ignoreCase = true) }
        assertTrue("Telemetry carries video state, so eligibility might depend on it: $video", video.isEmpty())
    }

    @Test fun c02_eligibilityIgnoresTheVideoLinkAndCamera() {
        for (base in listOf(flying, ground, flying.copy(landing = true), flying.copy(goingHome = true), flying.copy(landingConfirmationNeeded = true))) {
            val noVideoVariants = listOf(
                base.copy(downlinkPct = 0),          // drone-to-remote link (the video downlink) at zero
                base.copy(downlinkPct = null),       // downlink not reported at all
                base.copy(cameraMode = CameraMode.PHOTO),
                base.copy(recording = true, recordingSec = 12),
            )
            for (a in FlightAction.values()) {
                val ref = FlightSafety.check(a, base)
                for (v in noVideoVariants) {
                    val c = FlightSafety.check(a, v)
                    assertEquals("$a: allowed changed with $v", ref.allowed, c.allowed)
                    assertEquals("$a: reason changed with $v", ref.reason, c.reason)
                }
            }
        }
    }

    @Test fun c02_noLinkOrNoFreshStateRefusesEveryAction() {
        for (a in FlightAction.values()) {
            for (t in listOf(flying, ground, flying.copy(landingConfirmationNeeded = true, goingHome = true, landing = true, simulatorActive = true))) {
                val off = FlightSafety.check(a, t.copy(connected = false))
                assertFalse("$a offered with no link", off.allowed)
                assertEquals("No drone connected.", off.reason)
                val stale = FlightSafety.check(a, t.copy(stateFresh = false))
                assertFalse("$a offered before the drone reported its state on this link", stale.allowed)
                assertEquals("Waiting for the drone to report its state.", stale.reason)
            }
        }
    }

    @Test fun c02_afterReconnectStateDecides() {
        assertTrue(FlightSafety.check(FlightAction.LAND, flying).allowed)
        assertTrue(FlightSafety.check(FlightAction.RETURN_HOME, flying).allowed)
        assertFalse(FlightSafety.check(FlightAction.TAKEOFF, flying).allowed)
        assertTrue(FlightSafety.check(FlightAction.TAKEOFF, ground).allowed)
        assertFalse(FlightSafety.check(FlightAction.LAND, ground).allowed)
        assertFalse(FlightSafety.check(FlightAction.RETURN_HOME, ground).allowed)
    }
}
