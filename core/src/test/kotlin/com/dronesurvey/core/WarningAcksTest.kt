package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WarningAcksTest {
    private val t0 = 1_000_000L
    private fun w(key: String, s: Severity, vararg marks: String) = Warning(key, s, "$key text", marks.toSet())

    @Test fun acceptedWarningHidesUntilItGetsWorse() {
        val battery = w("battery", Severity.CAUTION)
        val acks = WarningAcks.accept(emptyMap(), battery, t0)
        assertEquals(emptyList<Warning>(), WarningAcks.visible(listOf(battery.copy(text = "Battery 27%")), acks))
        val danger = w("battery", Severity.DANGER)
        assertEquals(listOf(danger), WarningAcks.visible(listOf(danger), acks))
        // other warnings are untouched
        val gps = w("gps", Severity.CAUTION)
        assertEquals(listOf(gps), WarningAcks.visible(listOf(battery, gps), acks))
    }

    @Test fun newTfrOrPlaneShowsAgain() {
        val acks = WarningAcks.accept(emptyMap(), w("traffic", Severity.CAUTION, "plane:a1"), t0)
        assertTrue(WarningAcks.hidden(w("traffic", Severity.CAUTION, "plane:a1"), acks))
        assertTrue(!WarningAcks.hidden(w("traffic", Severity.CAUTION, "plane:b2"), acks))
    }

    @Test fun windShowsAgainOnlyWhenItRisesAStep() {
        val acks = WarningAcks.accept(emptyMap(), w("wind-aloft", Severity.CAUTION, *WarningAcks.steps("wind", 3).toTypedArray()), t0)
        assertTrue(WarningAcks.hidden(w("wind-aloft", Severity.CAUTION, *WarningAcks.steps("wind", 2).toTypedArray()), acks))
        assertTrue(!WarningAcks.hidden(w("wind-aloft", Severity.CAUTION, *WarningAcks.steps("wind", 4).toTypedArray()), acks))
    }

    @Test fun forgottenOnceGoneForAMinute() {
        val battery = w("battery", Severity.CAUTION)
        var acks = WarningAcks.accept(emptyMap(), battery, t0)
        assertSame(acks, WarningAcks.refresh(acks, listOf(battery), t0 + 1_000))
        acks = WarningAcks.refresh(acks, listOf(battery), t0 + 30_000)
        assertEquals(t0 + 30_000, acks.getValue("battery").lastSeenMs)
        // a short gap keeps it
        acks = WarningAcks.refresh(acks, emptyList(), t0 + 60_000)
        assertTrue(WarningAcks.hidden(battery, acks))
        acks = WarningAcks.refresh(acks, emptyList(), t0 + 30_000 + WarningAcks.FORGET_MS + 1)
        assertTrue(acks.isEmpty())
    }

    @Test fun windAndTrafficWarningsCarryMarks() {
        val ws = WindAloft.warnings(WindReading(7.5, 270.0, 30.0, 20.0, t0, false), Telemetry(connected = true, flying = true, model = DroneModel.MAVIC_AIR_2), null, t0)
        assertEquals(WarningAcks.steps("wind", 3), ws.single().marks)
    }

    @Test fun checklistRowAcceptedUntilItsAnswerChanges() {
        val t = Telemetry(connected = true, stateFresh = true, batteryPct = 90, gpsLevel = 5, homeSet = true)
        val noGo = WeatherCall(Verdict.NO_GO, listOf("Wind 25 mph."))
        val row = Preflight.items(t, emptySet(), noGo, "In a grid").first { it.key == "weather" }
        val accepted = mapOf("weather" to Preflight.ackMark(row))
        assertEquals(CheckState.ACCEPTED, Preflight.items(t, emptySet(), noGo, "In a grid", accepted = accepted).first { it.key == "weather" }.state)
        val worse = noGo.copy(reasons = listOf("Wind 31 mph."))
        assertEquals(CheckState.LOOK, Preflight.items(t, emptySet(), worse, "In a grid", accepted = accepted).first { it.key == "weather" }.state)
    }

    @Test fun acceptedOldAnswerStaysAcceptedAsItAges() {
        val t = Telemetry(connected = true, stateFresh = true, batteryPct = 90, gpsLevel = 5, homeSet = true)
        val at = LatLon(34.0, -118.0)
        val old = Saved(listOf<Plane>(), at, 0L)
        val go = WeatherCall(Verdict.GO, emptyList())
        fun traffic(now: Long) = Preflight.items(t, emptySet(), go, "In a grid", traffic = Traffic.lines(old, at, null, now)[0]).first { it.key == "traffic" }
        val first = traffic(2 * 60_000L)
        assertEquals(CheckState.UNKNOWN, first.state)
        val accepted = mapOf("traffic" to Preflight.ackMark(first))
        // a minute later the same old answer reads "3 min ago" instead of "2 min ago": still the same answer, still accepted
        val later = Traffic.lines(old, at, null, 3 * 60_000L)[0]
        assertTrue(later != first.detail)
        assertEquals(CheckState.ACCEPTED, Preflight.items(t, emptySet(), go, "In a grid", traffic = later, accepted = accepted).first { it.key == "traffic" }.state)
    }

    @Test fun acceptedNotesGoOnTheNextFlight() {
        val r = FlightRecorder()
        val ground = Telemetry(connected = true, stateFresh = true, flying = false, batteryPct = 80)
        r.observe(ground, t0, demo = false)
        assertTrue(!r.note("10:00:00 Accepted: Weather No-go"))
        r.observe(ground.copy(flying = true), t0 + 1_000, demo = false)
        assertEquals(listOf("10:00:00 Accepted: Weather No-go"), r.current!!.notes)
        assertTrue(r.note("10:01:00 Accepted: Battery 28%"))
        val back = FlightLogFormat.fromJson(FlightLogFormat.toJson(r.current!!))!!
        assertEquals(2, back.notes.size)
    }
}
