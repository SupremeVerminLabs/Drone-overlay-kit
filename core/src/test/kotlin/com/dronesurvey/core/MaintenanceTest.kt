package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaintenanceTest {
    private val t0 = 1_800_000_000_000L
    private val hour = 3_600_000L
    private fun flight(startH: Int, minutes: Int, drone: String = "Mavic Air 2", demo: Boolean = false, flownM: Double? = 1000.0) =
        Flight(t0 + startH * hour, t0 + startH * hour + minutes * 60_000L, demo, drone, null, landed = true, flownM = flownM)

    @Test fun groupsByDroneAndLeavesOutDemoFlights() {
        val a = AircraftRecord.of(listOf(flight(0, 30), flight(1, 30, "Mini 2"), flight(2, 30, demo = true), flight(3, 15, flownM = null)))
        assertEquals(listOf("Mavic Air 2", "Mini 2"), a.map { it.drone })
        val air2 = a.first()
        assertEquals(2, air2.flights.size)
        assertEquals(45 * 60, air2.totalSec)
        assertEquals("a flight with no distance adds none", 1000.0, air2.flownM, 0.01)
    }

    @Test fun hoursCountOnlyFlightsSinceTheMark() {
        val r = AircraftRecord.of(List(24) { flight(it, 30) }).single()
        assertEquals("never marked counts every flight", 12.0, r.hoursSince(null), 1e-9)
        assertTrue(r.due(ServicePart.PROPELLERS, null))
        assertFalse(r.due(ServicePart.GENERAL, null))
        // marked just before the 5th-from-last flight
        val mark = t0 + 19 * hour
        assertEquals(2.5, r.hoursSince(mark), 1e-9)
        assertFalse(r.due(ServicePart.PROPELLERS, mark))
    }

    @Test fun keysAreKeptPerDrone() {
        assertTrue(ServicePart.MOTORS.key("Mini 2") != ServicePart.MOTORS.key("Mavic Air 2"))
    }
}
