package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerDrawTest {
    private val home = LatLon(38.9071, -120.8388)
    private val t0 = 1_800_000_000_000L
    private fun ground() = Telemetry(connected = true, stateFresh = true, model = DroneModel.MAVIC_AIR_2, position = home, home = home, homeSet = true,
        heightM = 0.0, batteryPct = 95, batteryVoltageMv = 11_000, batteryCurrentMa = -500)
    // 11 V x 6 A = 66 W, flying east at 5 m/s
    private fun air(sec: Int, ma: Int? = -6_000) = ground().copy(flying = true, position = Geo.fromEastNorth(home, sec * 5.0, 0.0), velE = 5.0, batteryCurrentMa = ma)

    @Test fun wattsFromVoltageAndCurrent() {
        assertEquals(66.0, PowerDraw.watts(air(0))!!, 1e-9)
        assertEquals(6.0, PowerDraw.amps(air(0))!!, 1e-9)
        assertNull("no current reported", PowerDraw.watts(air(0, null)))
        assertNull("DJI's 0 is not reported", PowerDraw.watts(air(0, 0)))
        assertNull(PowerDraw.watts(air(0).copy(batteryVoltageMv = null)))
    }

    @Test fun flightAddsUpEnergyAndDistance() {
        val r = FlightRecorder()
        r.observe(ground(), t0, false)
        for (s in 0..60) r.observe(air(s), t0 + s * 1000L, false)
        val f = r.observe(ground(), t0 + 61_000, false)!!
        val p = PowerSummary.of(f)!!
        // 60 s at 66 W = 1.1 Wh
        assertEquals(1.1, p.energyWh, 1e-6); assertEquals(60, p.poweredSec)
        assertEquals(66.0, p.avgW, 1e-6); assertEquals(1.1, p.whPerMin, 1e-6); assertEquals(66.0, p.peakW, 1e-9)
        assertEquals(300.0, f.flownM!!, 1e-6); assertEquals(1.1 / 0.3, p.whPerKm!!, 1e-6)
        assertEquals(31, f.power.size)   // a point every 2 s
        // kept through the saved file and the CSV
        val back = FlightLogFormat.fromJson(FlightLogFormat.toJson(f))!!
        assertEquals(f.power, back.power); assertEquals(1.1, back.energyWh!!, 1e-3); assertEquals(300.0, back.flownM!!, 0.1)
        val row = FlightLogFormat.csv(listOf(f)).split("\r\n")
        assertTrue(row[0].endsWith("energy_wh,avg_w,peak_w,wh_per_min,flown_m,wh_per_km"))
        assertTrue(row[1], row[1].endsWith(",1.1,66,66,1.1,300,3.67"))
    }

    @Test fun noCurrentMeansNoPowerFigures() {
        val r = FlightRecorder()
        r.observe(ground(), t0, false)
        for (s in 0..20) r.observe(air(s, null), t0 + s * 1000L, false)
        val f = r.observe(ground(), t0 + 21_000, false)!!
        assertNull(PowerSummary.of(f)); assertTrue(f.power.isEmpty())
        assertTrue(FlightLogFormat.csv(listOf(f)).split("\r\n")[1].endsWith(",,,,,100,"))
    }

    @Test fun gapsAreLeftOut() {
        val r = FlightRecorder()
        r.observe(ground(), t0, false)
        r.observe(air(0), t0, false); r.observe(air(1), t0 + 1000, false)
        r.observe(air(30), t0 + 30_000, false); r.observe(air(31), t0 + 31_000, false)
        val p = PowerSummary.of(r.current!!)!!
        assertEquals(2, p.poweredSec); assertEquals(10.0, r.current!!.flownM!!, 1e-6)
    }

    @Test fun olderFilesWithoutPowerStillLoad() {
        val f = FlightLogFormat.fromJson("""{"start":1,"end":2,"demo":false,"drone":"x","landed":true,"track":[]}""")!!
        assertTrue(f.power.isEmpty()); assertNull(f.energyWh)
    }

    @Test fun demoDroneDrawsAboutThirtyWattsHovering() {
        val sim = DemoSim(home); sim.windMs = 0.0; sim.holdHere(); repeat(20) { sim.step(0.1) }
        val w = PowerDraw.watts(sim.telemetry())!!
        assertTrue("$w", w in 28.0..35.0)
    }
}
