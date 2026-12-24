package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlyZonesTest {
    private val c = LatLon(38.9000, -120.8000)

    private fun zone(id: Int, cat: ZoneCategory, center: LatLon = c, r: Double = 500.0, areas: List<ZoneArea> = emptyList(), until: String? = null) =
        FlyZone(id, "Zone $id", cat, center, r, areas, until)

    @Test fun insideACircleIsZeroAndOutsideIsDistanceToTheEdge() {
        val z = zone(1, ZoneCategory.RESTRICTED)
        assertEquals(0.0, FlyZones.distanceM(Geo.destination(c, 45.0, 300.0), z), 0.0)
        assertTrue(FlyZones.inside(c, z))
        assertEquals(200.0, FlyZones.distanceM(Geo.destination(c, 90.0, 700.0), z), 1.0)
    }

    @Test fun polygonInsideOutsideAndEdgeDistance() {
        val sq = listOf(Geo.fromEastNorth(c, -100.0, -100.0), Geo.fromEastNorth(c, 100.0, -100.0), Geo.fromEastNorth(c, 100.0, 100.0), Geo.fromEastNorth(c, -100.0, 100.0))
        val z = zone(2, ZoneCategory.AUTHORIZATION, areas = listOf(ZoneArea.Polygon(sq, 60)))
        assertEquals(0.0, FlyZones.distanceM(c, z), 0.0)
        assertEquals(150.0, FlyZones.distanceM(Geo.fromEastNorth(c, 250.0, 0.0), z), 1.0)
        assertEquals(60, z.heightLimitM)
    }

    @Test fun mostSeriousFirstThenNearest() {
        val far = Geo.destination(c, 0.0, 5000.0)
        val list = listOf(zone(1, ZoneCategory.WARNING), zone(2, ZoneCategory.RESTRICTED, far, 100.0), zone(3, ZoneCategory.RESTRICTED, r = 50.0))
        assertEquals(listOf(3, 2, 1), FlyZones.sorted(list, c).map { it.id })
    }

    @Test fun onlyLockedAuthorizationZonesCanBeUnlocked() {
        assertTrue(zone(1, ZoneCategory.AUTHORIZATION).canUnlock)
        assertFalse(zone(2, ZoneCategory.AUTHORIZATION, until = "2026-12-25 10:00").canUnlock)
        assertFalse(zone(3, ZoneCategory.RESTRICTED).canUnlock)
        assertFalse(zone(4, ZoneCategory.ENHANCED_WARNING).canUnlock)
        assertFalse(DjiAccount.NEEDS_AUTHORIZATION.canUnlock)
        assertTrue(DjiAccount.SIGNED_IN.canUnlock)
    }

    @Test fun anAcknowledgedNoticeDoesNotReopenAsItsCountdownTicksButStaysInTheWarnings() {
        val acks = FlySafeAcks()
        val a = FlySafeAlert(FlySafeLevel.SERIOUS, "Restricted zone ahead.", countdownS = 10, zoneNames = listOf("Airport"))
        assertEquals(a, acks.pending(a))
        acks.acknowledge(a)
        assertNull(acks.pending(a.copy(countdownS = 9)))
        val w = FlightSafety.warnings(Telemetry(connected = true, flySafe = a.copy(countdownS = 9)))
        assertTrue(w.any { it.key == "flysafe" && it.severity == Severity.DANGER && it.text.contains("Restricted zone ahead.") })
        // a different notice opens again
        assertEquals("Height limit", acks.pending(a.copy(text = "Height limit"))?.text)
    }

    @Test fun tipsNeedNoAcknowledgementAndAreOnlyCautions() {
        val tip = FlySafeAlert(FlySafeLevel.TIP, "Warning zone nearby.")
        assertNull(FlySafeAcks().pending(tip))
        assertTrue(FlightSafety.warnings(Telemetry(connected = true, flySafe = tip)).any { it.key == "flysafe" && it.severity == Severity.CAUTION })
    }

    @Test fun summaryAddsHeightLimitAndCountdown() {
        assertEquals("Height limited. Height limit 197 ft. DJI acts in 5 s.", FlySafeAlert(FlySafeLevel.WARNING, "Height limited.", 60, 5).summary())
    }

    @Test fun ringsAreClosedAndCirclesKeepTheirRadius() {
        val r = FlyZones.ring(ZoneArea.Circle(c, 400.0), 36)
        assertEquals(37, r.size)
        assertEquals(r.first(), r.last())
        assertTrue(r.all { kotlin.math.abs(Geo.distanceM(c, it) - 400.0) < 1.0 })
        val tri = listOf(Geo.fromEastNorth(c, 0.0, 0.0), Geo.fromEastNorth(c, 100.0, 0.0), Geo.fromEastNorth(c, 0.0, 100.0))
        assertEquals(4, FlyZones.ring(ZoneArea.Polygon(tri)).size)
    }

    @Test fun noticeTextUsesDjisDescriptionOrTheEventName() {
        assertEquals("Approaching airport.", flySafeText("  Approaching airport. ", "TAKE_OFF_NEAR_NO_FLY_ZONE"))
        assertEquals("Take off near no fly zone.", flySafeText(null, "TAKE_OFF_NEAR_NO_FLY_ZONE"))
        assertEquals("DJI sent a fly-zone notice without details.", flySafeText("", "UNKNOWN"))
    }
}
