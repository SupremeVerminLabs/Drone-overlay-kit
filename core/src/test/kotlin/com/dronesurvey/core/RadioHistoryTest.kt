package com.dronesurvey.core

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioHistoryTest {
    private val spot = LatLon(34.0, -118.0)
    private val day = 24 * 60 * 60_000L
    private val now = 400 * day
    private val place = ControllerPlace(spot, 8f, now - 10_000)

    /** [n] seconds flown [from] to [from]+n metres out to the east-north-east (bearing 75) at [pct] percent. */
    private fun past(n: Int, pct: Int, from: Double = 300.0, flight: Long = now - 12 * day, pilot: LatLon = spot, model: String = "M", band: String? = null) =
        List(n) { PastLink(flight, flight + it * 1_000L, pilot, Geo.destination(pilot, 75.0, from + it), pct, model, band) }

    private fun history(p: List<PastLink>, at: ControllerPlace? = place, model: String? = "M", mode: String? = "GPS", band: String? = null) =
        WeakLink.history(p, at, model, mode, band, now)

    @Test fun weakSecondsFromThisSpotMakeASectorOnlyAsFarAsTheyWereRecorded() {
        val h = history(past(200, 80, from = 60.0) + past(40, 20))
        val s = h.sectors.single()
        assertEquals(60.0, s.fromDeg, 0.0); assertEquals(90.0, s.toDeg, 0.0)
        assertEquals(40, s.samples); assertEquals(1, s.flights)
        assertEquals(304.0, s.nearM, 3.0); assertEquals(339.0, s.farM, 3.0)
        assertTrue(s.outline(spot).all { Geo.distanceM(spot, it) in s.nearM - 1..s.farM + 1 })
        assertEquals("40 samples, 1 flight, newest 11 days ago", WeakLink.words(s.copy(newestMs = now - 11 * day), now))
        assertTrue(h.line, "east" in h.line && "not a range" in h.line)
    }

    @Test fun hiddenWheneverPlaceModeOrAgeIsMissing() {
        val p = past(40, 20)
        for ((h, word) in listOf(
            history(p, at = null) to "isn't known",
            history(p, at = place.copy(timeMs = now - 6 * 60_000)) to "is old",
            history(p, at = place.copy(timeMs = now + 60_000)) to "is old",
            history(p, at = place.copy(accuracyM = null)) to "too rough",
            history(p, at = place.copy(accuracyM = 80f)) to "too rough",
            history(p, mode = null) to "type and mode",
            history(p, model = null) to "type and mode",
        )) { assertTrue(h.line, h.sectors.isEmpty() && h.line.startsWith("Hidden") && word in h.line) }
    }

    @Test fun noHistoryAndNoWeakHistoryAreToldApartAndNeitherPromisesARange() {
        assertEquals("No earlier link records from this spot.", history(emptyList()).line)
        // another spot, another kind of drone, another band, or too long ago: not this history
        for (p in listOf(past(40, 20, pilot = Geo.fromEastNorth(spot, 200.0, 0.0)), past(40, 20, model = "OTHER"), past(40, 20, flight = now - 300 * day)))
            assertEquals("No earlier link records from this spot.", history(p).line)
        assertTrue(history(past(40, 20, band = "5.8 GHz"), band = "2.4 GHz").sectors.isEmpty())
        val fine = history(past(100, 90))
        assertTrue(fine.line, fine.sectors.isEmpty() && "isn't a range" in fine.line)
        // a few weak seconds, or a few among many good ones, aren't enough
        assertTrue(history(past(9, 20)).sectors.isEmpty())
        assertTrue(history(past(100, 90) + past(12, 20)).sectors.isEmpty())
    }

    @Test fun trendNeedsBothStretches() {
        fun run(from: Int, to: Int) = (0..40).map { LinkPoint(now - 40_000 + it * 1_000L, from + (to - from) * it / 40) }
        assertEquals(RadioLive.Trend.WEAKER, RadioLive.trend(run(80, 40), now))
        assertEquals(RadioLive.Trend.STRONGER, RadioLive.trend(run(40, 80), now))
        assertEquals(RadioLive.Trend.STEADY, RadioLive.trend(run(80, 78), now))
        assertNull(RadioLive.trend(run(80, 40).takeLast(12), now))
        assertNull("old points aren't now", RadioLive.trend(run(80, 40), now + 30_000))
        val t = Telemetry(connected = true, stateFresh = true, uplinkPct = 90, downlinkPct = 81)
        assertEquals("Live link 81%, no trend yet", RadioLive.line(t, emptyList(), now))
        assertEquals("Live link: no reading", RadioLive.line(t.copy(stateFresh = false), run(80, 80), now))
        assertEquals("Live link: no reading", RadioLive.line(t.copy(uplinkPct = null, downlinkPct = null), run(80, 80), now))
    }

    @Test fun aSavedTrackReadsBackAsOneRecordASecond() {
        fun sample(i: Int, pilot: LatLon? = spot, up: Int? = 25) = TrackSample(now + i * 200L, Geo.fromEastNorth(spot, 300.0, 0.0).lat, Geo.fromEastNorth(spot, 300.0, 0.0).lon, 40.0, null,
            0.0, 0.0, 0.0, null, null, null, null, 80, null, null, null, emptyList(), 17, 5, up, 60, "GPS, \"S\"", true, false, spot, "DJI Mini 2", "=Mine, all", pilot, LinkInfo(band = "2.4 GHz"))
        fun read(near: LatLon = spot, f: (Int) -> TrackSample) =
            FlightTrackCsv.links(sequenceOf(FlightTrackCsv.headerLine()) + (0 until 50).asSequence().map { FlightTrackCsv.line(f(it), now, ZoneId.of("UTC")) }, now, near)
        val got = read { sample(it) }
        assertEquals(10, got.size)
        val p = got[1]
        assertEquals(now + 1_000, p.atMs); assertEquals(25, p.pct); assertEquals("DJI Mini 2", p.model); assertEquals("2.4 GHz", p.band)
        assertEquals(300.0, Geo.distanceM(p.pilot, p.drone), 1.0)
        // no pilot position, a pilot position the home point doesn't back up, or a flight from somewhere else: no records
        assertTrue(read { sample(it, pilot = null) }.isEmpty())
        assertTrue(read { sample(it, pilot = Geo.fromEastNorth(spot, 0.0, 400.0)) }.isEmpty())
        assertTrue(read(near = Geo.fromEastNorth(spot, 9_000.0, 0.0)) { sample(it) }.isEmpty())
        assertTrue(FlightTrackCsv.links(emptySequence(), now, spot).isEmpty())
    }
}
