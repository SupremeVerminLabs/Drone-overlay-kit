package com.dronesurvey.core

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class ViewConeTest {
    private val o = LatLon(38.9, -120.8)

    @Test fun wedgeStartsAndEndsAtTheDroneAndSpansTheFov() {
        val w = ViewCone.wedge(o, 90.0, 80.0, 100.0, steps = 4)
        assertEquals(7, w.size.toLong())
        assertEquals(o, w.first()); assertEquals(o, w.last())
        for (p in w.subList(1, w.size - 1)) assertEquals(100.0, Geo.distanceM(o, p), 0.5)
        assertEquals(50.0, Geo.bearingDeg(o, w[1]), 0.5)
        assertEquals(130.0, Geo.bearingDeg(o, w[5]), 0.5)
    }

    @Test fun wedgeAcrossNorthWrapsCleanly() {
        val w = ViewCone.wedge(o, 0.0, 60.0, 100.0, steps = 2)
        assertEquals(330.0, Geo.bearingDeg(o, w[1]), 0.5)
        assertEquals(30.0, Geo.bearingDeg(o, w[3]), 0.5)
    }

    @Test fun noWedgeWithoutAUsablePositionOrHeading() {
        assertTrue(ViewCone.wedge(o, Double.NaN, 80.0).isEmpty())
        assertTrue(ViewCone.wedge(o, 0.0, 0.0).isEmpty())
    }
}
