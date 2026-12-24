package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepeaterTest {
    @Test fun horizonAddsBothAntennas() {
        // 60 m up: about 31.9 km; a 2 m site antenna: about 5.8 km
        assertEquals(37_760.0, Repeater.horizonM(60.0)!!, 100.0)
        assertNull(Repeater.horizonM(null))
        assertNull(Repeater.horizonM(0.0))
    }

    @Test fun nearestSitesKeepsTheCloseOnesInOrder() {
        val o = LatLon(38.9071, -120.8388)
        val pts = listOf("Far" to Geo.destination(o, 0.0, 20_000.0), "Mill" to Geo.destination(o, 90.0, 800.0),
            "Ridge" to Geo.destination(o, 180.0, 300.0), "Mill" to Geo.destination(o, 90.0, 800.0))
        assertEquals(listOf("Ridge", "Mill"), Repeater.nearestSites(pts, o).map { it.first })
        assertEquals(listOf("Far", "Mill", "Ridge"), Repeater.nearestSites(pts, null).map { it.first })
    }
}
