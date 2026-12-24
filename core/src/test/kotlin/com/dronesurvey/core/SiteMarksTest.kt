package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteMarksTest {
    private val o = LatLon(38.9071, -120.8388)

    @Test fun siteTypeSurvivesAKmlRoundTrip() {
        val spots = listOf(Spot("Spot 1", o, "drone position"), Spot("Shaft 1", Geo.destination(o, 90.0, 50.0), "camera centre", SiteType.SHAFT.id))
        val kml = Spots.toKml(spots)
        assertTrue(kml.contains("<Data name=\"siteType\"><value>shaft</value></Data>"))
        val back = Spots.fromDocument(Kml.parseAny(kml.toByteArray()))
        assertEquals(2, back.size)
        assertNull(back[0].type)
        assertEquals("shaft", back[1].type)
        assertEquals(SiteType.SHAFT, SiteType.of(back[1].type))
    }

    @Test fun namesCountOnlyTheSameType() {
        val spots = listOf(Spot("Spot 1", o, ""), Spot("Shaft 1", o, "", "shaft"), Spot("Portal / adit 1", o, "", "portal"))
        assertEquals("Shaft 2", SiteMarks.nextName(spots, SiteType.SHAFT))
        assertEquals("Hazard 1", SiteMarks.nextName(spots, SiteType.HAZARD))
    }

    @Test fun measureLegsLengthAndArea() {
        val a = o
        val b = Geo.destination(o, 90.0, 100.0)
        val c = Geo.destination(b, 0.0, 100.0)
        val d = Geo.destination(o, 0.0, 100.0)
        val legs = Measure.legs(listOf(a, b, c))
        assertEquals(2, legs.size)
        assertEquals(100.0, legs[0].distanceM, 0.5)
        assertEquals(90.0, legs[0].bearingDeg, 0.5)
        assertEquals(0.0, legs[1].bearingDeg, 0.5)
        assertEquals(400.0, Measure.lengthM(listOf(a, b, c, d), closed = true), 1.0)
        assertEquals(10_000.0, Measure.areaM2(listOf(a, b, c, d)), 50.0)
        assertEquals(0.0, Measure.areaM2(listOf(a, b)), 0.0)
        assertEquals("2.47 acres", Measure.areaText(10_000.0))
        assertEquals("1076 sq ft", Measure.areaText(100.0))
    }
}
