package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun mapPaddingClearsGaugesNoteAndTopLabelButNotPanels() {
        val gauges = ArLabels.Box(100f, 80f, 260f, 260f)      // left column across the middle
        val note = ArLabels.Box(540f, 150f, 600f, 200f)       // right edge, mid height
        val label = ArLabels.Box(420f, 52f, 600f, 70f)        // demo label at the top
        val panel = ArLabels.Box(100f, 50f, 600f, 300f)       // an open panel, full width
        val p = ArLabels.sidePadding(800f, 360f, area, listOf(gauges, note, label, panel))
        assertEquals(260f, p[0], 0.01f); assertEquals(70f, p[1], 0.01f); assertEquals(260f, p[2], 0.01f); assertEquals(60f, p[3], 0.01f)
    }
}

