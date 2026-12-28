package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixes from the Dec 28 code review (Grok): no GPS, unplanned crossings, damaged power line data, path check summary. */
class ReviewFixesTest {
    private val flying = Telemetry(connected = true, stateFresh = true, flying = true, motorsOn = true, homeSet = true, batteryPct = 80, gpsLevel = 0)

    @Test fun noGpsIsADangerInTheAirAndNamedOnTakeoff() {
        val w = FlightSafety.warnings(flying).single { it.key == "gps" }
        assertEquals(Severity.DANGER, w.severity)
        assertTrue(w.text, w.text.startsWith("No GPS"))
        val ground = flying.copy(flying = false, motorsOn = false)
        val c = FlightSafety.check(FlightAction.TAKEOFF, ground)
        assertTrue(c.allowed)
        assertTrue(c.confirmText, c.confirmText.contains("NO GPS"))
    }

    @Test fun anUnplannedCrossingAlwaysSaysNotPlanned() {
        val l = MissionPowerLine("x", "Line", listOf(LatLon(38.9, -120.8), LatLon(38.91, -120.8)), 25.0, "osm-default", null, null, emptyList())
        val c = PowerLineCrossing(LatLon(38.905, -120.8), 0, 1, 800.0, 825.0, null, PowerLinePlan.WARN, 860.0, 35.0, true)
        val s = PowerLineReview.crossingLine(l, c)
        assertTrue(s.text, s.text.contains("crossing not planned"))
        assertEquals(SurfaceTone.CAUTION, s.tone)
    }

    @Test fun damagedPowerLineDataIsNoted() {
        assertEquals(MissionPowerLines.DAMAGED, MissionPowerLines.readChecked("not a list").second)
        assertEquals(MissionPowerLines.DAMAGED, MissionPowerLines.readChecked(listOf("not a line")).second)
        assertEquals(null, MissionPowerLines.readChecked(null).second)
    }

    @Test fun anUnknownCheckIsNeverSummedUpAsOk() {
        val ok = CheckLine("a", CheckStatus.OK, "", ""); val unk = CheckLine("b", CheckStatus.UNKNOWN, "", "")
        assertEquals(CheckStatus.UNKNOWN, PathCheck.worst(listOf(ok, unk)))
    }
}
