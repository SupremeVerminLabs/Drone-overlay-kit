package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ViewCoverTest {
    private val area = ArLabels.Box(0f, 0f, 100f, 100f)
    private fun box(l: Float, t: Float, r: Float, b: Float) = ArLabels.Box(l, t, r, b)

    @Test fun overlapsCountOnce() =
        assertEquals(0.75, ViewCover.fraction(area, listOf(box(0f, 0f, 50f, 100f), box(0f, 0f, 100f, 50f))), 1e-9)

    @Test fun onlyTheAreaCounts() =
        assertEquals(0.25, ViewCover.fraction(area, listOf(box(-50f, -50f, 50f, 50f), box(200f, 0f, 300f, 100f))), 1e-9)

    @Test fun nothingCoversNothing() = assertEquals(0.0, ViewCover.fraction(area, emptyList()), 1e-9)

    @Test fun separateSpansInOneSlabAdd() =
        assertEquals(0.4, ViewCover.fraction(area, listOf(box(0f, 0f, 100f, 20f), box(0f, 80f, 100f, 100f))), 1e-9)

    @Test fun optionalCardsStopAtTheFirstThatDoesNotFit() {
        val fixed = listOf(box(0f, 0f, 100f, 30f))                                // 30 %
        val cards = listOf(box(0f, 30f, 50f, 50f), box(0f, 50f, 50f, 70f), box(0f, 70f, 50f, 90f), box(90f, 90f, 100f, 100f))
        // 30 + 10 + 10 = 50 % fits; the third card would make 60 %; the small fourth one waits behind it
        assertEquals(2, ViewCover.admit(area, fixed, cards))
    }

    @Test fun allFitWhenThereIsRoom() = assertEquals(2, ViewCover.admit(area, emptyList(), listOf(box(0f, 0f, 10f, 10f), box(0f, 0f, 10f, 10f))))

    @Test fun noneWhenFixedAloneIsOver() = assertEquals(0, ViewCover.admit(area, listOf(box(0f, 0f, 100f, 60f)), listOf(box(0f, 60f, 1f, 61f))))
}
