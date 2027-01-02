package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReturnGaugeTest {
    private val home = LatLon(37.0, -122.0)
    private fun flying(bat: Int? = 68, dji: Int? = null, distM: Double = 420.0) = Telemetry(
        connected = true, stateFresh = true, model = DroneModel.MINI_2, flying = true, motorsOn = true, homeSet = true, home = home,
        position = Geo.fromEastNorth(home, 0.0, distM), heightM = 55.0, batteryPct = bat, rthBatteryNeededPct = dji)
    private fun gauge(t: Telemetry) = ReturnGaugeModel.of(t, HomeBatteryGauge.of(t))

    @Test fun hiddenOnTheGroundOrUnlinked() {
        assertNull(gauge(flying().copy(flying = false)))
        assertNull(gauge(flying().copy(connected = false)))
    }

    @Test fun drawsHomeBatteryGaugeFiguresAndNothingElse() {
        val t = flying(bat = 68, dji = 22)
        val h = HomeBatteryGauge.of(t)!!
        val g = gauge(t)!!
        assertEquals(ReturnState.OK, g.state)
        assertEquals(22 + HomeBatteryGauge.SPARE_DJI_PCT, g.thresholdPct)
        assertEquals(h.marginPct, g.sparePct)
        assertEquals(68 - 32, g.sparePct)
        assertEquals(true, g.fromDji)
        assertEquals("DJI figure", g.sourceText)
        assertEquals(0.68f, g.chargeAt!!, 1e-6f)
        assertEquals(0.32f, g.thresholdAt!!, 1e-6f)
        assertEquals("36% spare", g.headline)
    }

    @Test fun levelsFollowTheGauge() {
        assertEquals(ReturnState.TIGHT, gauge(flying(bat = 40, dji = 22))!!.state)       // 8 points spare
        val now = gauge(flying(bat = 31, dji = 22))!!                                      // under 22 + 10
        assertEquals(ReturnState.RETURN_NOW, now.state)
        assertEquals("RETURN NOW · 31% left", now.headline)
        assertTrue(now.sparePct!! < 0)
        val est = gauge(flying(bat = 90))!!
        assertEquals(false, est.fromDji)
        assertEquals("Estimate", est.sourceText)
    }

    @Test fun unknownStaysOnScreenEmptyWithItsReason() {
        val noBattery = gauge(flying(bat = null))!!
        assertEquals(ReturnState.UNKNOWN, noBattery.state)
        assertEquals("No battery reading", noBattery.reason)
        assertNull(noBattery.thresholdAt)
        assertEquals("Estimate unavailable · Check battery", noBattery.headline)
        assertEquals("No home point", gauge(flying().copy(homeSet = false))!!.reason)
        assertEquals("No distance to home", gauge(flying().copy(position = null))!!.reason)
        val stale = ReturnGaugeModel.of(flying().copy(stateFresh = false), HomeBatteryGauge.of(flying()))!!
        assertEquals(ReturnState.UNKNOWN, stale.state)
        assertEquals("Flight data stale", stale.reason)
        assertNull("a stale battery reading isn't shown as the charge", stale.batteryPct)
        assertNull(stale.sparePct)
    }

    @Test fun saidReadsTheWholeStrip() {
        assertTrue(gauge(flying(bat = 31, dji = 22))!!.said.contains("return now"))
        assertTrue(gauge(flying(bat = null))!!.said.contains("No battery reading"))
    }
}
