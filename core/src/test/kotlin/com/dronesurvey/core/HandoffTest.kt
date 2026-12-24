package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffTest {
    private var clock = 0L
    private val h = Handoff { clock }

    @Test fun leavingWhileConnectedLetsGoAndComingBackReconnects() {
        assertTrue(h.leave(connected = true, flying = true))
        assertEquals(LinkState.HANDED_OFF, h.state)
        assertTrue(h.wasFlying)
        assertTrue(h.back())
        assertEquals(LinkState.RECONNECTING, h.state)
        assertTrue(h.message()!!.contains("keeps flying"))
        h.connected()
        assertEquals(LinkState.HELD, h.state)
        assertNull(h.message())
        assertFalse(h.wasFlying)
    }

    @Test fun nothingToLetGoWhenNotConnected() {
        assertFalse(h.leave(connected = false, flying = false))
        assertEquals(LinkState.HELD, h.state)
        assertFalse(h.back())
    }

    @Test fun leavingTwiceOnlyLetsGoOnce() {
        assertTrue(h.leave(true, false))
        assertFalse(h.leave(true, false))
        assertTrue(h.back())
        assertFalse(h.back())
    }

    @Test fun slowReconnectSuggestsClosingDjiFly() {
        h.leave(true, true); h.back()
        clock += Handoff.SLOW_MS - 1
        assertTrue(h.message()!!.startsWith("Reconnecting"))
        clock += 2
        assertTrue(h.message()!!.contains("Recents"))
    }

    @Test fun onTheGroundNoFlyingNote() {
        h.leave(true, false); h.back()
        assertFalse(h.message()!!.contains("keeps flying"))
    }

    @Test fun leavingFromManyThreadsLetsGoExactlyOnce() {
        val wins = java.util.concurrent.atomic.AtomicInteger()
        val start = java.util.concurrent.CountDownLatch(1)
        val threads = List(16) { Thread { start.await(); if (h.leave(true, true)) wins.incrementAndGet() } }
        threads.forEach { it.start() }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(1, wins.get())
        assertEquals(LinkState.HANDED_OFF, h.state)
    }

    @Test fun stateIsHandedOffUntilBackSoALateBindCanBeIgnored() {
        h.leave(true, false)
        // the app ignores drone callbacks while HANDED_OFF; back() must leave that state before any reconnect
        assertEquals(LinkState.HANDED_OFF, h.state)
        assertTrue(h.back())
        assertEquals(LinkState.RECONNECTING, h.state)
        h.connected()
        assertEquals(LinkState.HELD, h.state)
    }
}
