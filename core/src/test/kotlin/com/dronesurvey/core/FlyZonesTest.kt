package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlyZonesTest {
    private val home = LatLon(38.9071, -120.8388)
    private val zones = FlyZones.demoZones(home)
    private val airfield = zones.first { it.category == ZoneCategory.AUTHORIZATION }
    private val prison = zones.first { it.category == ZoneCategory.RESTRICTED }
    private val heliport = zones.first { it.category == ZoneCategory.ENHANCED_WARNING }

    @Test fun circleAndPolygonContainment() {
        assertTrue(airfield.contains(airfield.center!!))
        assertFalse(airfield.contains(home))
        val inHeli = Geo.fromEastNorth(home, 400.0, -400.0)
        assertTrue(heliport.contains(inHeli))
        assertFalse(heliport.contains(home))
        assertEquals(60, heliport.lowestHeightLimitM)
        assertEquals(0.0, airfield.distanceM(airfield.center!!)!!, 0.0)
        assertTrue(airfield.distanceM(home)!! in 300.0..500.0)
    }

    // ---- edge distance (pack 06 audit: no made-up distance for polygon zones)

    @Test fun polygonEdgeDistanceIsToTheNearestSideNotTheCentre() {
        // heliport: square 250..550 m east, -500..-250 m north of home
        val north = Geo.fromEastNorth(home, 400.0, 0.0)
        assertEquals(250.0, heliport.distanceM(north)!!, 1.0)          // straight above the north side; the centre is 375 m away
        val corner = Geo.fromEastNorth(home, 600.0, -200.0)
        assertEquals(70.7, heliport.distanceM(corner)!!, 1.0)          // nearest is the north-east corner
        assertEquals(0.0, heliport.distanceM(Geo.fromEastNorth(home, 400.0, -400.0))!!, 0.0)
        // the same from the part itself
        assertEquals(250.0, heliport.parts.single().distanceM(north)!!, 1.0)
    }

    @Test fun circleEdgeDistanceAndMixedPartsTakeTheNearestEdge() {
        val c = Geo.fromEastNorth(home, 1000.0, 0.0)
        val poly = listOf(Geo.fromEastNorth(home, -300.0, -100.0), Geo.fromEastNorth(home, -200.0, -100.0),
            Geo.fromEastNorth(home, -200.0, 100.0), Geo.fromEastNorth(home, -300.0, 100.0))
        val z = FlyZone(1, "Mixed", ZoneCategory.WARNING, parts = listOf(ZonePart(center = c, radiusM = 300.0, maxHeightM = 120), ZonePart(polygon = poly)))
        assertEquals(200.0, z.distanceM(home)!!, 1.0)                  // polygon side at 200 m west beats the circle edge at 700 m east
        assertEquals(700.0, z.parts[0].distanceM(home)!!, 1.0)
        assertEquals(200.0, z.parts[1].distanceM(home)!!, 1.0)
        // a big part that the old code would have used as "the" radius doesn't shrink the distance to the polygon
        assertTrue(z.distanceM(Geo.fromEastNorth(home, -250.0, 0.0)) == 0.0)
    }

    @Test fun noShapeMeansNoDistanceNotAMadeUpOne() {
        assertNull(FlyZone(2, "No shape", ZoneCategory.UNKNOWN).distanceM(home))
        assertNull(FlyZone(3, "Empty part", ZoneCategory.WARNING, parts = listOf(ZonePart(maxHeightM = 60))).distanceM(home))
        assertNull(ZonePart(polygon = listOf(home, Geo.fromEastNorth(home, 10.0, 0.0))).distanceM(home))   // two points is no polygon
        // a missing height limit stays missing
        assertNull(FlyZone(4, "Circle", ZoneCategory.WARNING, center = home, radiusM = 100.0).lowestHeightLimitM)
    }

    @Test fun onlyAuthorizationAndEnhancedWarningAreSelfUnlockable() {
        assertTrue(airfield.selfUnlockable)
        assertTrue(heliport.selfUnlockable)
        assertFalse(prison.selfUnlockable)
        assertFalse(zones.first { it.category == ZoneCategory.WARNING }.selfUnlockable)
    }

    @Test fun takeoffNoteExplainsBlocksBeforeTheDroneRefuses() {
        val v = FlyZoneView(supported = true, zones = zones)
        assertNull(FlyZones.takeoffNote(v, home))
        assertTrue(FlyZones.takeoffNote(v, airfield.center)!!.contains("authorization zone that isn't unlocked"))
        assertTrue(FlyZones.takeoffNote(v, prison.center)!!.contains("restricted"))
        val unlocked = v.copy(zones = zones.map { if (it.id == airfield.id) it.copy(unlockedUntil = "2026-12-25") else it })
        assertNull(FlyZones.takeoffNote(unlocked, airfield.center))
        assertTrue(FlyZones.takeoffNote(v, Geo.fromEastNorth(home, 400.0, -400.0))!!.contains("197 ft"))
    }

    @Test fun seriousAndWarningNoticesNeedAcknowledgementTipsMostlyDont() {
        val serious = ZoneNotice(NoticeKind.SERIOUS, "IN_NO_FLY_ZONE", "x", countdownSec = 30, zoneIds = listOf(prison.id))
        val warn = ZoneNotice(NoticeKind.WARNING, "TAKE_OFF_FAILED_IN_AUTHORIZED_ZONE_WITHOUT_UNLOCKING", "", zoneIds = listOf(airfield.id))
        val tip = ZoneNotice(NoticeKind.TIP, "TAKE_OFF_IN_WARNING_AREA", "")
        val edge = ZoneNotice(NoticeKind.TIP, "TOUCH_AUTHORIZATION_ZONE", "")
        assertTrue(FlyZones.needsAcknowledgement(serious))
        assertTrue(FlyZones.needsAcknowledgement(warn))
        assertFalse(FlyZones.needsAcknowledgement(tip))
        assertTrue(FlyZones.needsAcknowledgement(edge))
        val v = FlyZoneView(supported = true, zones = zones, notices = listOf(tip, warn, serious))
        assertEquals(serious, FlyZones.nextToAcknowledge(v, emptySet()))
        assertEquals(warn, FlyZones.nextToAcknowledge(v, setOf(serious.key)))
        assertNull(FlyZones.nextToAcknowledge(v, setOf(serious.key, warn.key)))
        // an acknowledged notice stays in the banner while DJI still sends it
        assertEquals(3, FlyZones.warnings(v).size)
        assertEquals(Severity.DANGER, FlyZones.severity(serious))
        assertEquals(Severity.DANGER, FlyZones.severity(warn))
    }

    @Test fun headlinesAndAdviceNeverSayToGetRoundALimit() {
        val v = FlyZoneView(supported = true, zones = zones)
        val events = listOf("IN_NO_FLY_ZONE", "TAKE_OFF_FAILED_IN_NO_FLY_ZONE", "TAKE_OFF_FAILED_IN_AUTHORIZED_ZONE_WITHOUT_UNLOCKING", "TOUCH_NO_FLY_ZONE",
            "CROSS_NO_FLY_ZONE", "REACH_MAXIMUM_FLIGHT_HEIGHT", "SOMETHING_NEW")
        for (e in events) {
            val n = ZoneNotice(NoticeKind.WARNING, e, "", heightLimitM = 120, zoneIds = listOf(airfield.id))
            val text = (FlyZones.headline(n) + " " + FlyZones.advice(n, v.zones)).lowercase()
            assertTrue(text.isNotBlank())
            for (bad in listOf("bypass", "disable", "turn off", "ignore")) assertFalse("$e: $text", text.contains(bad))
        }
        val authorized = ZoneNotice(NoticeKind.WARNING, "TAKE_OFF_FAILED_IN_AUTHORIZED_ZONE_WITHOUT_UNLOCKING", "", zoneIds = listOf(airfield.id))
        assertTrue(FlyZones.advice(authorized, zones).contains("unlock"))
        assertTrue(FlyZones.advice(ZoneNotice(NoticeKind.WARNING, "TAKE_OFF_FAILED_IN_NO_FLY_ZONE", ""), zones).contains("can't be unlocked"))
    }

    @Test fun refusalIsExplainedFromTheNoticeFirst() {
        val warn = ZoneNotice(NoticeKind.WARNING, "TAKE_OFF_FAILED_IN_AUTHORIZED_ZONE_WITHOUT_UNLOCKING", "", zoneIds = listOf(airfield.id))
        val v = FlyZoneView(supported = true, zones = zones, notices = listOf(warn))
        assertTrue(FlyZones.explainRefusal(v, home)!!.startsWith("Take-off blocked"))
        assertNull(FlyZones.explainRefusal(FlyZoneView(supported = true, zones = zones), home))
        assertNotNull(FlyZones.explainRefusal(FlyZoneView(supported = true, zones = zones), airfield.center))
    }

    @Test fun reloadWhenFarOrOld() {
        val v = FlyZoneView(supported = true, zones = zones, loadedAt = home, loadedMs = 1_000)
        assertFalse(FlyZones.needsReload(v, home, 2_000))
        assertTrue(FlyZones.needsReload(v, Geo.fromEastNorth(home, 6_000.0, 0.0), 2_000))
        assertTrue(FlyZones.needsReload(v, home, 1_000 + FlyZones.RELOAD_EVERY_MS + 1))
        assertTrue(FlyZones.needsReload(v.copy(loadedAt = null), home, 2_000))
        assertFalse(FlyZones.needsReload(v.copy(supported = false, loadedAt = null), home, 2_000))
        assertFalse(FlyZones.needsReload(v.copy(loading = true, loadedAt = null), home, 2_000))
    }

    @Test fun noticesRefreshAndExpire() {
        val a = ZoneNotice(NoticeKind.SERIOUS, "IN_NO_FLY_ZONE", "")
        val b = ZoneNotice(NoticeKind.TIP, "TAKE_OFF_IN_WARNING_AREA", "")
        var l = FlyZones.merge(emptyList(), a, 0)
        l = FlyZones.merge(l, b, 1_000)
        l = FlyZones.merge(l, a, 2_000)
        assertEquals(2, l.size)
        assertEquals(a.key, l.first().key)
        assertEquals(1, FlyZones.merge(l, null, 20_000).size)   // the serious one stopped repeating
        assertEquals(0, FlyZones.merge(l, null, 70_000).size)
    }

    @Test fun stateAndReasonWords() {
        assertNull(FlyZones.stateText("CLEAR"))
        assertEquals("In an authorization zone", FlyZones.stateText("IN_AUTHORIZED_ZONE"))
        assertEquals("Airport", FlyZones.reasonText("COMMERCIAL_AIRPORTS"))
        assertEquals("Class B airspace", FlyZones.reasonText("CLASS_B_AIR_SPACE"))
        assertTrue(FlyZones.unlockStatement(airfield).contains("DJI account"))
        assertEquals(48, FlyZones.circle(home, 100.0).size)
    }
}
