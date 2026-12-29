package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val home = LatLon(38.9071, -120.8388)
    private val ground = Telemetry(connected = true, stateFresh = true, model = DroneModel.MINI_2, position = home, heightM = 0.0, home = home, homeSet = true,
        batteryPct = 90, gpsLevel = 5)

    @Test fun takeoffNeedsGroundAndWarnsOnBattery() {
        assertTrue(FlightSafety.check(FlightAction.TAKEOFF, ground).allowed)
        // a low or unread battery is a warning to accept on the hold, not a refusal
        val low = FlightSafety.check(FlightAction.TAKEOFF, ground.copy(batteryPct = 15))
        assertTrue(low.allowed)
        assertEquals(listOf("Battery 15%, under 20%."), low.accepting)
        assertTrue(low.confirmText.startsWith("BATTERY 15%"))
        assertEquals(listOf("Battery not read yet."), FlightSafety.check(FlightAction.TAKEOFF, ground.copy(batteryPct = null)).accepting)
        assertTrue(FlightSafety.check(FlightAction.TAKEOFF, ground).accepting.isEmpty())
        assertFalse(FlightSafety.check(FlightAction.TAKEOFF, ground.copy(flying = true)).allowed)
        assertFalse(FlightSafety.check(FlightAction.TAKEOFF, Telemetry()).allowed)
        assertTrue(FlightSafety.check(FlightAction.TAKEOFF, ground.copy(homeSet = false)).confirmText.contains("Return home"))
    }

    @Test fun returnHomeAlwaysOfferedWhileFlying() {
        val air = ground.copy(flying = true, motorsOn = true, heightM = 40.0, position = Geo.destination(home, 90.0, 300.0))
        assertTrue(FlightSafety.check(FlightAction.RETURN_HOME, air).allowed)
        assertTrue(FlightSafety.check(FlightAction.RETURN_HOME, air.copy(homeSet = false)).allowed)
        assertFalse(FlightSafety.check(FlightAction.RETURN_HOME, ground).allowed)
        assertTrue(FlightSafety.check(FlightAction.RETURN_HOME, air).confirmText.contains("984 ft"))
    }

    @Test fun simulatorOnlyOnTheGround() {
        assertTrue(FlightSafety.check(FlightAction.START_SIMULATOR, ground).allowed)
        assertFalse(FlightSafety.check(FlightAction.START_SIMULATOR, ground.copy(motorsOn = true)).allowed)
        assertFalse(FlightSafety.check(FlightAction.START_SIMULATOR, ground.copy(model = DroneModel.DEMO)).allowed)
    }

    @Test fun warningsOrderedByDanger() {
        val w = FlightSafety.warnings(ground.copy(flying = true, batteryPct = 18, gpsLevel = 2, heightM = 130.0, landingConfirmationNeeded = true))
        assertEquals(Severity.DANGER, w.first().severity)
        assertTrue(w.any { it.key == "height" })
        assertTrue(w.zipWithNext().all { (a, b) -> a.severity.ordinal >= b.severity.ordinal })
        assertTrue(FlightSafety.warnings(Telemetry()).isEmpty())
    }

    @Test fun pinHeights() {
        assertEquals(30.0 to true, ArPins.heightAboveHome(AltitudeMode.CLAMP_TO_GROUND, 0.0, 830.0, 800.0))
        assertEquals(42.0 to true, ArPins.heightAboveHome(AltitudeMode.RELATIVE_TO_GROUND, 12.0, 830.0, 800.0))
        assertEquals(50.0 to true, ArPins.heightAboveHome(AltitudeMode.ABSOLUTE, 850.0, null, 800.0))
        assertEquals(0.0 to false, ArPins.heightAboveHome(AltitudeMode.CLAMP_TO_GROUND, null, null, null))
    }

    @Test fun lidarTileAddressesKeepMapLibreToken() {
        val l = MapLayers.byId("lidar:multi")!!
        assertTrue(l.tiles.contains("bbox={bbox-epsg-3857}"))
        assertFalse(l.tiles.substringAfter("renderingRule=").contains("{"))
        assertTrue(MapLayers.all.map { it.id }.toSet().size == MapLayers.all.size)
    }

    @Test fun pointQueryParsing() {
        assertEquals(812.34, Usgs3dep.parsePointQuery("""{"location":{"x":-120.8},"value":812.34,"rasterId":1}""")!!, 1e-9)
        assertEquals(812.0, Usgs3dep.parsePointQuery("""{"value":"812"}""")!!, 1e-9)
        assertNull(Usgs3dep.parsePointQuery("""{"value":-1000000}"""))
        assertNull(Usgs3dep.parsePointQuery("<html>error</html>"))
    }

    @Test fun demoFlightCircles() {
        val d = DemoFlight(home, radiusM = 100.0)
        val t0 = d.at(0.0); val t1 = d.at(22.5)
        assertEquals(100.0, t0.distanceFromHomeM!!, 0.1)
        assertEquals(90.0, t0.aircraftYawDeg!!, 1e-6)
        assertEquals(180.0, t1.aircraftYawDeg!!, 1e-6)
        val pose = t0.cameraPose()!!
        assertEquals(60.0, pose.heightM, 1e-9)
    }
}
