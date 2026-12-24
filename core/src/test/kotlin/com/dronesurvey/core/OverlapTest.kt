package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlapTest {
    private val o = LatLon(38.9071, -120.8388)
    /** A 100 m square whose south-west corner is [east] m east of o. */
    private fun square(east: Double, cw: Boolean = false): List<LatLon> {
        val pts = listOf(0.0 to 0.0, 100.0 to 0.0, 100.0 to 100.0, 0.0 to 100.0).map { (e, n) -> Geo.fromEastNorth(o, east + e, n) }
        return if (cw) pts.reversed() else pts
    }

    @Test fun sameSpotIsFullOverlap() = assertEquals(1.0, Overlap.fraction(square(0.0), square(0.0))!!, 0.01)

    @Test fun movedAThirdLeavesTwoThirds() {
        assertEquals(0.70, Overlap.fraction(square(30.0), square(0.0))!!, 0.01)
        // winding doesn't matter
        assertEquals(0.70, Overlap.fraction(square(30.0, cw = true), square(0.0))!!, 0.01)
    }

    @Test fun movedClearOffIsZero() = assertEquals(0.0, Overlap.fraction(square(150.0), square(0.0))!!, 1e-9)

    @Test fun noPatchNoAnswer() {
        assertNull(Overlap.fraction(emptyList(), square(0.0)))
        assertNull(Overlap.fraction(square(0.0), listOf(o, o, o)))
    }
}
