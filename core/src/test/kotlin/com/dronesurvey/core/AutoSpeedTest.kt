package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSpeedTest {
    private val now = 1_000_000L
    private fun scan(front: Double? = null, at: Long = now, sensors: Map<SensorDir, Long> = mapOf(SensorDir.FRONT to at, SensorDir.BACK to at)) =
        ObstacleScan(List(360) { b -> if (b <= 35 || b >= 325) front else null }, 1.0, ObstacleSource.PERCEPTION, at, sensors)

    @Test fun theMostIsTheDronesOwnFastestModeOrDjisVirtualStickLimit() {
        for (m in DroneModel.entries) {
            val spec = DroneSpecs.of(m) ?: continue
            assertEquals(m.name, kotlin.math.min(spec.fastMs, StickCommand.CEILING_MS), AutoSpeed.maxMs(m), AutoSpeed.STEP_MS)
        }
        assertEquals(15.0, AutoSpeed.maxMs(DroneModel.MAVIC_AIR_2), 0.0)
        assertEquals(13.0, AutoSpeed.maxMs(DroneModel.MINI_SE), 0.0)
        assertEquals(15.0, AutoSpeed.topMs(DroneModel.MAVIC_AIR_2, 99.0), 0.0)
        assertEquals(AutoSpeed.DEFAULT_MS, AutoSpeed.topMs(DroneModel.MINI_2, AutoSpeed.DEFAULT_MS), 0.0)
        assertEquals(AutoSpeed.MIN_MS, AutoSpeed.topMs(DroneModel.MAVIC_AIR_2, 0.0), 0.0)
        // the warning: what still stops inside the front sensors' range
        assertEquals(7.5, AutoSpeed.sensorStopMs(DroneModel.MAVIC_AIR_2)!!, 0.0)
        assertTrue(AutoSpeed.stopM(AutoSpeed.sensorStopMs(DroneModel.AIR_2S)!!) <= 23.8)
        assertEquals(null, AutoSpeed.sensorStopMs(DroneModel.MINI_2))
        assertEquals("Flies by itself at up to 34 mph (DJI's 15 m/s stick limit), 27 mph in Normal mode. Front sensors can stop in time up to 17 mph. " +
            "Wind limit 18 mph. DJI rates 34 min per battery; the app plans on 22.", DroneSpecs.limits(DroneModel.MAVIC_AIR_2))
        assertEquals(null, DroneSpecs.limits(DroneModel.OTHER))
    }

    @Test fun aMissionLegFliesAtItsPlannedSpeedOrTheTopSpeedWhicheverIsLower() {
        val home = LatLon(38.9, -120.84)
        fun spot(v: Double?) = ScanSpot(0, ScanPass.WAYPOINT, 0, Geo.fromEastNorth(home, 0.0, 40.0), 30.0, 30.0, 0.0, -90.0, true, speedMs = v)
        fun cap(v: Double?, top: Double) = LegSupervisor.specFor(spot(v), null, home, 30.0, 1, top).speedCapMs
        assertEquals(3.0, cap(3.0, 5.0), 0.0)
        assertEquals(5.0, cap(12.0, 5.0), 0.0)
        assertEquals(12.0, cap(12.0, 15.0), 0.0)
        assertEquals(5.0, cap(null, 5.0), 0.0) // the app's own scans have no planned speed
        assertEquals(AutoSpeed.MIN_MS, cap(0.5, 5.0), 0.0)
    }

    @Test fun stopDistanceAndItsInverseAgree() {
        for (v in listOf(1.0, 3.0, 5.0, 7.5)) assertEquals(v, AutoSpeed.speedToStopWithin(AutoSpeed.stopM(v)), 1e-9)
        assertEquals(0.0, AutoSpeed.speedToStopWithin(AutoSpeed.MARGIN_M), 0.0)
    }

    @Test fun fasterThanTheOldCapOnlyWhereFreshReadingsCoverTheWay() {
        val air2 = DroneModel.MAVIC_AIR_2
        val fwd = StickCommand(forwardMs = 7.0)
        val base = StickCommand.MAX_HORIZONTAL_MS
        assertTrue("clear ahead", AutoSpeed.allowedMs(fwd, air2, scan(), now) >= 7.5)
        assertEquals("no readings", base, AutoSpeed.allowedMs(fwd, air2, null, now), 0.0)
        assertEquals("no clock", base, AutoSpeed.allowedMs(fwd, air2, scan(), null), 0.0)
        assertEquals("stale", base, AutoSpeed.allowedMs(fwd, air2, scan(at = now - Obstacles.STALE_MS - 1), now), 0.0)
        assertEquals("front sensor never reported", base, AutoSpeed.allowedMs(fwd, air2, scan(sensors = emptyMap()), now), 0.0)
        assertEquals("sideways: no side sensor", base, AutoSpeed.allowedMs(StickCommand(rightMs = 7.0), air2, scan(), now), 0.0)
        assertEquals("no front sensor", base, AutoSpeed.allowedMs(fwd, DroneModel.MINI_2, scan(), now), 0.0)
        val near = AutoSpeed.allowedMs(fwd, air2, scan(front = 12.0), now)
        assertTrue("slower near a tree: $near", near > base && near < 7.0 && AutoSpeed.stopM(near) <= 12.0 + 1e-9)
        assertEquals("close: never below the old cap", base, AutoSpeed.allowedMs(fwd, air2, scan(front = 4.0), now), 0.0)
        assertEquals("slow moves aren't limited", base, AutoSpeed.allowedMs(StickCommand(forwardMs = 2.0), air2, null, now), 0.0)
    }
}
