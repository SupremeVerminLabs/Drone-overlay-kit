package com.dronesurvey.core

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightTrackTest {
    private val home = LatLon(38.9071, -120.8388)
    private val t0 = 1_766_960_000_000L
    private val ground = SurveyGround(0.0, 830.0, null)
    private val zone = ZoneId.of("America/Los_Angeles")

    private fun tel(motors: Boolean, connected: Boolean = true, fresh: Boolean = true, east: Double = 0.0, h: Double = 40.0) = Telemetry(
        connected = connected, stateFresh = fresh, model = DroneModel.MINI_2, modelName = "DJI Mini 2", position = Geo.fromEastNorth(home, east, 0.0),
        heightM = h, home = home, homeSet = true, aircraftYawDeg = 90.0, velE = 5.0, flying = motors, motorsOn = motors, gpsLevel = 5, satellites = 17,
        batteryPct = 80, batteryVoltageMv = 7900, batteryCurrentMa = -9000, batteryTempC = 31.5, batteryCellsMv = listOf(3950, 3948), uplinkPct = 95, downlinkPct = 90,
        flightMode = "GPS", recording = true,
    )

    private var n = 0
    private fun run(r: TrackRecorder, from: Long, to: Long, step: Long = 100, age: Long? = 50, t: (Long) -> Telemetry): List<TrackEvent> {
        val out = ArrayList<TrackEvent>(); var at = from
        while (at <= to) { out += r.observe(t0 + at, t(at), age, ground); at += step }
        return out
    }

    @Test fun aFlightStartsWithTheMotorsAndTakesFivePointsASecond() {
        val r = TrackRecorder({ "f${++n}" })
        val ev = run(r, 0, 2_000) { tel(motors = it >= 1_000) }
        assertEquals(1, ev.count { it is TrackEvent.Started })
        assertEquals(6, ev.count { it is TrackEvent.Point })
        assertEquals("f1", r.currentId)
    }

    @Test fun itEndsTenSecondsAfterTheMotorsStopNotBefore() {
        val r = TrackRecorder({ "f${++n}" })
        run(r, 0, 1_000) { tel(true) }
        val ev = run(r, 1_100, 10_900) { tel(false) }
        assertTrue(ev.none { it is TrackEvent.Ended })
        val end = run(r, 11_000, 11_200) { tel(false) }
        assertEquals(listOf(TrackEvent.Ended("f1")), end.filterIsInstance<TrackEvent.Ended>())
        assertNull(r.currentId)
    }

    @Test fun aLostLinkKeepsTheSameFlightAndLeavesAGap() {
        val r = TrackRecorder({ "f${++n}" })
        run(r, 0, 1_000) { tel(true) }
        val lost = run(r, 1_100, 60_000, step = 1_000) { tel(true, connected = false) }
        assertTrue(lost.isEmpty())
        val back = run(r, 61_000, 61_000) { tel(true) }
        assertEquals("f1", (back.single() as TrackEvent.Point).id)
    }

    @Test fun staleTelemetryIsSkipped() {
        val r = TrackRecorder({ "f${++n}" })
        val ev = run(r, 0, 1_000, age = 5_000) { tel(true) }
        assertEquals(0, ev.count { it is TrackEvent.Point })
    }

    @Test fun theCsvIsLitchiShapedAndReadsBack() {
        val r = TrackRecorder({ "f${++n}" })
        val pts = run(r, 0, 2_000) { tel(true, east = it / 100.0) }.filterIsInstance<TrackEvent.Point>().map { it.point }
        val text = FlightTrackCsv.headerLine() + pts.joinToString("") { FlightTrackCsv.line(it, t0, zone) }
        val head = text.lineSequence().first().lowercase()
        // what Open DroneLog checks to call a file a Litchi log
        assertTrue("latitude" in head && "longitude" in head && "datetime(utc)" in head && "isflying" in head)
        val back = FlightTrackCsv.parse(text)
        assertEquals(pts.size, back.size)
        val p = back.last()
        assertEquals(pts.last().lat, p.lat, 1e-7)
        assertEquals(870.0, p.altitudeMslM!!, 1e-6)
        assertEquals(listOf(3950, 3948), p.cellsMv)
        assertEquals(7900, p.voltageMv)
        assertEquals(t0 + 2_000, p.epochMs)
        assertTrue(text.lines()[1].contains("2025-12-28 22:13:2"))
    }

    @Test fun aHalfWrittenLastLineIsSkipped() {
        val p = (run(TrackRecorder({ "x" }), 0, 0) { tel(true) }[1] as TrackEvent.Point).point
        val text = FlightTrackCsv.headerLine() + FlightTrackCsv.line(p, t0, zone) + "38.9,-120.8,4"
        assertEquals(1, FlightTrackCsv.parse(text).size)
    }

    @Test fun gpxAndKmlUseSeaLevelHeightsOnlyWhenKnown() {
        val r = TrackRecorder({ "f" })
        val pts = run(r, 0, 400) { tel(true) }.filterIsInstance<TrackEvent.Point>().map { it.point }
        assertTrue(FlightTrackCsv.gpx(pts, "a & b").contains("<ele>870</ele>"))
        assertTrue(FlightTrackCsv.kml(pts, "x").contains("absolute"))
        val noGround = pts.map { it.copy(altitudeMslM = null) }
        assertTrue(!FlightTrackCsv.gpx(noGround, "x").contains("<ele>"))
        assertTrue(FlightTrackCsv.kml(noGround, "x").contains("clampToGround"))
    }

    @Test fun exportNameCarriesV2ForAirdata() {
        assertEquals("DroneSurvey-2025-12-28_14-13-20_v2.csv", FlightTrackCsv.exportName(t0, zone, "csv"))
        assertEquals("DroneSurvey-2025-12-28_14-13-20.gpx", FlightTrackCsv.exportName(t0, zone, "gpx"))
    }

    @Test fun quotedCellsSplit() {
        assertEquals(listOf("a", "b,c", "d\"e", ""), FlightTrackCsv.split("a,\"b,c\",\"d\"\"e\","))
    }
}
