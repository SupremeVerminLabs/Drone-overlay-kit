package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AircraftHistoryTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private val home = LatLon(38.9071, -120.8388)

    /** Ten minutes at [watts], using [drop] percent, [daysAgo]. */
    private fun flight(daysAgo: Int, watts: Double = 60.0, drop: Int = 30, drone: String = "Mavic Air 2", fw: String? = "01.01.0610", serial: String? = "SN1", demo: Boolean = false) =
        (now - daysAgo * day - 600_000).let { start -> Flight(start, start + 600_000, demo, drone, home, landed = true, startBatteryPct = 95, endBatteryPct = 95 - drop, batterySerial = serial,
            energyWh = watts / 6, poweredSecExact = 600.0, flownM = 2000.0, firmware = fw) }
    private fun of(vararg f: Flight, checks: List<CheckSession> = emptyList()) = AircraftHistory.of(f.toList(), checks, now)

    @Test fun enoughFlightsGiveATypicalFigureWithWhatItRestsOn() {
        val a = of(flight(1, 58.0), flight(2, 60.0), flight(3, 62.0), flight(4, 61.0), flight(5, 59.0)).single()
        assertEquals("Mavic Air 2 · firmware 01.01.0610", a.title)
        assertEquals(Evidence.ENOUGH, a.power.evidence)
        assertEquals("Typically 60 W", a.power.headline)
        assertEquals("5 flights, 58 to 62 W, newest 1 day ago", a.power.basis("flight"))
        assertEquals("Typically 3.0 %", a.packs.single().figure.headline)
        // 10 Wh over 2 km is 5 Wh/km
        assertEquals(8.05, a.perKm.median!!, 0.01)
    }

    @Test fun tooFewTooOldOrTooSpreadOutSaysSoAndNeverATypicalFigure() {
        val few = of(flight(1), flight(2), flight(3), flight(4)).single().power
        assertEquals(Evidence.FEW, few.evidence); assertFalse(few.headline.contains("60"))
        val old = of(flight(1), flight(200), flight(201), flight(202), flight(203)).single().power
        assertEquals(Evidence.OLD, old.evidence)
        val spread = of(flight(1, 30.0), flight(2, 40.0), flight(3, 60.0), flight(4, 90.0), flight(5, 120.0)).single().power
        assertEquals(Evidence.SPREAD, spread.evidence); assertFalse(spread.headline.startsWith("Typically"))
        assertEquals("No flights with this figure yet.", of(flight(1).copy(energyWh = null)).single().power.basis("flight"))
    }

    @Test fun modelsFirmwaresAndBatteriesAreNeverMixed() {
        val l = of(flight(3), flight(2, fw = "01.01.0700"), flight(4, fw = null), flight(1, drone = "Mini 2"))
        assertEquals(listOf("Mini 2 · firmware 01.01.0610", "Mavic Air 2 · firmware 01.01.0700", "Mavic Air 2 · firmware 01.01.0610", "Mavic Air 2 · firmware not recorded"), l.map { it.title })
        val packs = of(flight(1, serial = "A"), flight(2, serial = "B"), flight(3, serial = "A"), flight(4, serial = null)).single().packs
        assertEquals(listOf("A" to 2, "B" to 1, null to 1), packs.map { it.serial to it.figure.count })
    }

    @Test fun demoFlightsAreNeverInIt() = assertTrue(of(flight(1, demo = true), flight(2, demo = true)).isEmpty())

    @Test fun flightsThatSayLittleAreLeftOutAndCounted() {
        val a = of(flight(1), flight(2).copy(landed = false), flight(3).copy(takeoff = null), flight(4).let { it.copy(endMs = it.startMs + 60_000) }).single()
        assertEquals(4, a.flights); assertEquals(3, a.leftOut); assertEquals(1, a.power.count)
        // power for part of the flight, a two percent drop and a short hop give no figure
        val thin = of(flight(1, drop = 2).copy(poweredSecExact = 100.0, flownM = 90.0)).single()
        assertEquals(0, thin.power.count); assertEquals(0, thin.perKm.count); assertEquals(0, thin.packs.single().figure.count)
    }

    @Test fun onlyRealWholeChecksInsideAFlightCount() {
        val f = flight(1)
        fun check(at: Long, from: DataFrom = DataFrom.REAL, cause: StopCause? = null) = CheckSession(at, CheckKind.FLOWN, from, f.drone, "1", 30_000, cause,
            samples = listOf(TraceSample(0, 0.0, 0.0, 0.0, null, 0), TraceSample(15_000, 0.0, 0.0, 0.0, null, 0), TraceSample(29_900, 0.0, 0.0, 0.0, null, 0)))
        val good = check(f.startMs + 1000)
        val a = of(f, checks = listOf(good, check(f.startMs + 2000, DataFrom.DEMO), check(f.startMs + 3000, cause = StopCause.LINK_LOST), check(f.endMs + 5000))).single()
        assertEquals(listOf(good.id), a.reportGap.samples.map { it.atMs })
    }

    @Test fun firmwareIsKeptWithTheFlightAndOlderFilesStillRead() {
        val f = flight(1)
        assertEquals(f, FlightLogFormat.fromJson(FlightLogFormat.toJson(f)))
        val old = FlightLogFormat.toJson(f).replace(",\"firmware\":\"01.01.0610\"", "")
        assertFalse(old.contains("firmware")); assertNull(FlightLogFormat.fromJson(old)!!.firmware)
        // said after take-off, and kept when a later report lacks it
        val r = FlightRecorder()
        val air = Telemetry(connected = true, stateFresh = true, model = DroneModel.MAVIC_AIR_2, flying = true, position = home)
        r.observe(air, now, false); r.observe(air.copy(firmware = "1.2"), now + 1000, false); r.observe(air, now + 2000, false)
        assertEquals("1.2", r.current!!.firmware)
    }

    @Test fun nothingInItReadsAsAPromise() {
        val a = of(flight(1), flight(2), flight(3), flight(4), flight(5)).single()
        val words = listOf(AircraftHistory.NOT_LIMITS, AircraftHistory.MIXED, a.title, a.power.headline, a.power.basis("flight"), a.reportGap.headline).joinToString(" ").lowercase()
        for (w in listOf("maximum", "endurance", "range", "safe", "guarantee")) assertFalse(w, words.contains(w))
    }
}
