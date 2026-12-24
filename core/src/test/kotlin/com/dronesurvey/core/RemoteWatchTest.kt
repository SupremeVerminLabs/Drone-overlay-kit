package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteWatchTest {
    private var clock = 0L
    private val w = RemoteWatch { clock }

    /** Ticks once a second for [seconds] and counts the asks. */
    private fun run(seconds: Int, onScreen: Boolean = true, linked: Boolean = false, handedOff: Boolean = false): Int {
        var asks = 0
        repeat(seconds) { if (w.shouldAsk(onScreen, linked, handedOff)) asks++; clock += 1_000 }
        return asks
    }

    @Test fun asksEveryThreeSecondsAtFirstThenEveryTen() {
        assertEquals(19, run(60))          // the first tick only starts the clock, then one ask every 3 s
        assertEquals(6, run(60))           // after a minute, one every 10 s
    }

    @Test fun neverAsksOffScreenLinkedOrHandedOff() {
        assertEquals(0, run(30, onScreen = false))
        assertEquals(0, run(30, linked = true))
        assertEquals(0, run(30, handedOff = true))
    }

    @Test fun leavingTheScreenStartsTheFastAsksAgain() {
        run(120)
        run(1, onScreen = false)
        assertEquals(19, run(60))
    }

    @Test fun busyOnlyWhenPluggedInAndStillUnlinkedAfterTenSeconds() {
        w.shouldAsk(onScreen = true, linked = false, handedOff = false)
        clock += 9_000
        assertFalse(w.busy(onScreen = true, linked = false, handedOff = false, plugged = true))
        clock += 1_000
        assertTrue(w.busy(onScreen = true, linked = false, handedOff = false, plugged = true))
        assertFalse(w.busy(onScreen = true, linked = false, handedOff = false, plugged = false))
        assertFalse(w.busy(onScreen = true, linked = true, handedOff = false, plugged = true))
        assertFalse(w.busy(onScreen = false, linked = false, handedOff = false, plugged = true))
        w.shouldAsk(onScreen = true, linked = true, handedOff = false)   // linked: starts over
        assertFalse(w.busy(onScreen = true, linked = false, handedOff = false, plugged = true))
    }
}
