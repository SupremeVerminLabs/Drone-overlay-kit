package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArLabelsTest {
    private val area = ArLabels.Box(100f, 50f, 600f, 300f)

    @Test fun aboveWhenClear() =
        assertEquals(ArLabels.Box(300f, 150f, 400f, 180f), ArLabels.place(350f, 200f, 100f, 30f, 20f, area, emptyList()))

    @Test fun slidesIntoTheCentre() =
        assertEquals(100f, ArLabels.place(110f, 200f, 100f, 30f, 20f, area, emptyList())!!.left, 0.01f)

    @Test fun belowWhenAGaugeIsAbove() {
        val gauge = ArLabels.Box(280f, 140f, 420f, 185f)
        assertEquals(220f, ArLabels.place(350f, 200f, 100f, 30f, 20f, area, listOf(gauge))!!.top, 0.01f)
    }

    @Test fun noLabelWhenBothSidesAreCovered() {
        val panel = ArLabels.Box(100f, 50f, 600f, 300f)
        assertNull(ArLabels.place(350f, 200f, 100f, 30f, 20f, area, listOf(panel)))
    }

    @Test fun noLabelAboveTheCentreTop() =
        assertEquals(80f, ArLabels.place(350f, 60f, 100f, 30f, 20f, area, emptyList())!!.top, 0.01f)

    // a map marker under the right-side rail (x 650, right of the centre) gets a stand-in at the centre's right edge
    @Test fun noStandInWhenTheMarkerShows() = assertNull(ArLabels.edgeSpot(350f, 200f, 20f, area, emptyList()))

    @Test fun standInAtTheEdgeNearestTheHiddenMarker() =
        assertEquals(ArLabels.Box(580f, 110f, 600f, 130f), ArLabels.edgeSpot(650f, 120f, 20f, area, emptyList()))

    @Test fun standInSlidesOffAGauge() {
        val gauge = ArLabels.Box(500f, 50f, 600f, 160f)
        val b = ArLabels.edgeSpot(650f, 120f, 20f, area, listOf(gauge))!!
        assertEquals(600f, b.right, 0.01f)
        assertTrue("the stand-in sits on the gauge: $b", !b.overlaps(gauge))
        assertTrue(b.inside(area))
    }

    @Test fun standInForAMarkerUnderAGaugeInsideTheCentre() {
        val gauge = ArLabels.Box(300f, 100f, 400f, 200f)
        val b = ArLabels.edgeSpot(350f, 150f, 20f, area, listOf(gauge))!!
        assertTrue("$b", !b.overlaps(gauge) && b.inside(area))
    }

    @Test fun standInAboveTheTopClampsSideways() =
        assertEquals(ArLabels.Box(340f, 50f, 360f, 70f), ArLabels.edgeSpot(350f, 10f, 20f, area, emptyList()))
}
