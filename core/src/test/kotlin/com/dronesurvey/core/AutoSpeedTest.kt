package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSpeedTest {
    private val now = 1_000_000L
    private fun scan(front: Double? = null, at: Long = now, sensors: Map<SensorDir, Long> = mapOf(SensorDir.FRONT to at, SensorDir.BACK to at)) =
        ObstacleScan(List(360) { b -> if (b <= 35 || b >= 325) front else null }, 1.0, ObstacleSource.PERCEPTION, at, sensors)

    @Test fun eachDroneStopsInsideItsFrontSensorRange() {
        for (m in DroneModel.entries) {
            val max = AutoSpeed.maxMs(m)
            val f = AutoSpeed.front(m)
            if (f == null) assertEquals(m.name, StickCommand.MAX_HORIZONTAL_MS, max, 0.0)
            else {
                assertTrue("${m.name} $max", AutoSpeed.stopM(max) <= f.maxM)
                assertTrue("${m.name} under normal mode and the ceiling", max <= DroneSpecs.of(m)!!.normalMs && max <= StickCommand.CEILING_MS)
            }
        }
        assertEquals(7.5, AutoSpeed.maxMs(DroneModel.MAVIC_AIR_2), 0.0)
        assertEquals(AutoSpeed.DEFAULT_MS, AutoSpeed.topMs(DroneModel.MAVIC_AIR_2, AutoSpeed.DEFAULT_MS), 0.0)
        assertEquals(StickCommand.MAX_HORIZONTAL_MS, AutoSpeed.topMs(DroneModel.MINI_2, 7.0), 0.0)
        assertEquals(7.5, AutoSpeed.topMs(DroneModel.MAVIC_AIR_2, 99.0), 0.0)
        assertEquals(AutoSpeed.MIN_MS, AutoSpeed.topMs(DroneModel.MAVIC_AIR_2, 0.0), 0.0)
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
