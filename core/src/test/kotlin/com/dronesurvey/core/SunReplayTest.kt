package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

class SunReplayTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun utcMs(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0) =
        Calendar.getInstance(utc).apply { clear(); set(y, mo - 1, d, h, mi, 0) }.timeInMillis
    private fun assertNear(expectedMs: Long, actualMs: Long?, minutes: Int = 3) {
        assertNotNull(actualMs)
        assertTrue("off by ${(actualMs!! - expectedMs) / 60000} min", abs(actualMs - expectedMs) <= minutes * 60_000L)
    }

    @Test fun greenwichSolsticeSunriseAndSunset() {
        // published: sunrise 04:43 BST, sunset 21:21 BST on 21 June 2024
        val day = Sun.day(utcMs(2024, 6, 21, 12), LatLon(51.4769, 0.0), utc)
        assertNear(utcMs(2024, 6, 21, 3, 43), day.sunriseMs)
        assertNear(utcMs(2024, 6, 21, 20, 21), day.sunsetMs)
        assertTrue(day.eveningGoldenStartMs!! < day.sunsetMs!!)
        assertTrue(day.morningGoldenEndMs!! > day.sunriseMs!!)
    }

    @Test fun sunIsDueSouthAtSolarNoon() {
        val p = Sun.position(utcMs(2024, 6, 21, 12, 2), LatLon(51.4769, 0.0))
        assertEquals(180.0, p.azimuthDeg, 1.0)
        assertEquals(90 - 51.4769 + 23.44, p.elevationDeg, 0.5)
    }

    @Test fun georgetownChristmasEveInLocalTime() {
        val pacific = TimeZone.getTimeZone("America/Los_Angeles")
        val day = Sun.day(utcMs(2026, 12, 24, 20), LatLon(38.9071, -120.8388), pacific)
        assertNear(utcMs(2026, 12, 24, 15, 20), day.sunriseMs) // 7:20 AM PST
        assertNear(utcMs(2026, 12, 25, 0, 46), day.sunsetMs) // 4:46 PM PST, same local day
        val afternoon = Sun.position(utcMs(2026, 12, 24, 23), LatLon(38.9071, -120.8388))
        assertTrue(afternoon.azimuthDeg in 200.0..250.0)
    }

    @Test fun phoneInAnotherZoneStillGetsTheSitesOwnDay() {
        // an emulator or phone left on UTC: the times are shown in UTC, but sunset still comes after that day's sunrise
        val day = Sun.day(utcMs(2026, 12, 24, 12), LatLon(38.9071, -120.8388), utc)
        assertNear(utcMs(2026, 12, 24, 15, 20), day.sunriseMs)
        assertNear(utcMs(2026, 12, 25, 0, 46), day.sunsetMs)
        assertTrue(day.sunsetMs!! > day.sunriseMs!!)
    }

    @Test fun polarNightAndMidnightSun() {
        val tromso = LatLon(69.65, 18.96)
        val winter = Sun.day(utcMs(2024, 12, 21, 12), tromso, utc)
        assertTrue(winter.alwaysDown); assertNull(winter.sunriseMs)
        val summer = Sun.day(utcMs(2024, 6, 21, 12), tromso, utc)
        assertTrue(summer.alwaysUp); assertNull(summer.sunsetMs); assertFalse(summer.alwaysDown)
    }

    @Test fun bearingTextNamesTheCompassPoint() {
        assertEquals("238° SW", Sun.bearingText(238.2))
        assertEquals("0° N", Sun.bearingText(359.8))
        assertEquals("90° E", Sun.bearingText(90.0))
    }

    private val o = LatLon(38.9071, -120.8388)
    private fun pt(t: Long, east: Double, h: Double = 30.0, batt: Int = 90) =
        LogPoint(t, Geo.fromEastNorth(o, east, 0.0), h, 5.0, 0.0, batt, 90.0, -30.0, east)

    @Test fun replayInterpolatesWithinASegmentAndHoldsInAGap() {
        // 0-10 s flying east, then a 40 s hole (lost link), then 2 more points
        val log = FlightLog("t", 0, listOf(pt(0, 0.0), pt(5_000, 50.0), pt(10_000, 100.0, batt = 80), pt(50_000, 300.0, batt = 60), pt(55_000, 350.0)), emptyList())
        val r = ReplayTrack(log)
        assertTrue(r.playable)
        assertEquals(55_000L, r.durationMs)
        assertEquals(listOf(10_000L..50_000L), r.gaps)

        val mid = r.at(2_500)!!
        assertFalse(mid.inGap)
        assertEquals(25.0, Geo.distanceM(o, mid.position), 0.5)

        val hole = r.at(30_000)!!
        assertTrue(hole.inGap)
        assertEquals(100.0, Geo.distanceM(o, hole.position), 0.5) // held at the last real point
        assertEquals(80, hole.point.batteryPct) // numbers from the last real point, not made up

        val after = r.at(52_500)!!
        assertEquals(2, after.flown.size) // the path is split at the hole, no line across it
        assertFalse(after.inGap)
    }

    @Test fun replayClampsAndFormatsTheClock() {
        val r = ReplayTrack(FlightLog("t", 0, listOf(pt(0, 0.0), pt(5_000, 50.0)), emptyList()))
        assertEquals(5_000L, r.at(99_999)!!.offsetMs)
        assertEquals(0L, r.at(-5)!!.offsetMs)
        assertEquals("04:20", ReplayTrack.clock(260_000))
        assertEquals("1:04:20", ReplayTrack.clock(3_860_000))
        assertFalse(ReplayTrack(FlightLog("e", 0, listOf(pt(0, 0.0)), emptyList())).playable)
    }
}
