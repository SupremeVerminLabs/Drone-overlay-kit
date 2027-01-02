package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WarningQueueTest {
    private val t0 = 5_000_000L
    private fun w(key: String, s: Severity, text: String = "$key text") = Warning(key, s, text)

    @Test fun orderIsAStableSortByLevelWithoutDuplicates() {
        val ws = listOf(w("far", Severity.INFO), w("link", Severity.CAUTION), w("battery", Severity.DANGER), w("gps", Severity.CAUTION), w("home", Severity.DANGER))
        val old = ws.sortedBy { when (it.severity) { Severity.DANGER -> 0; Severity.CAUTION -> 1; Severity.INFO -> 2 } }
        assertEquals(old, WarningQueue.order(ws))
    }

    @Test fun anOldCopyGivesWayOnlyToACurrentOneAtLeastAsSerious() {
        val old = w("traffic", Severity.CAUTION, "Plane 2 mi west (before switching)")
        val live = w("traffic", Severity.CAUTION, "Plane 1 mi north")
        val stale = setOf(old)
        // same level, different words: the current one stays, the old copy goes
        assertEquals(listOf(live), WarningQueue.order(listOf(old, live)) { it in stale })
        // current more serious: still only the current one
        val liveDanger = live.copy(severity = Severity.DANGER)
        assertEquals(listOf(liveDanger), WarningQueue.order(listOf(old, liveDanger)) { it in stale })
        // old more serious: both stay, most serious first
        val oldDanger = old.copy(severity = Severity.DANGER)
        assertEquals(listOf(oldDanger, live), WarningQueue.order(listOf(oldDanger, live)) { it in setOf(oldDanger) })
        // an old copy with no current one stays
        assertEquals(listOf(old), WarningQueue.order(listOf(old)) { it in stale })
    }

    @Test fun currentWarningsAreNeverDropped() {
        val a = w("zone:1", Severity.CAUTION, "first")
        val b = w("zone:1", Severity.CAUTION, "second")
        assertEquals(listOf(a, b), WarningQueue.order(listOf(a, b)))
    }

    @Test fun sources() {
        assertEquals(WarningSource.DJI_ZONES, WarningQueue.source("zone:1234"))
        assertEquals(WarningSource.AIR, WarningQueue.source("traffic"))
        assertEquals(WarningSource.AIR, WarningQueue.source("tfr"))
        assertEquals(WarningSource.WIND, WarningQueue.source("wind-aloft"))
        assertEquals(WarningSource.SENSORS, WarningQueue.source("sensor-imu"))
        assertEquals(WarningSource.SENSORS, WarningQueue.source("dji-diag:gimbal:3"))
        assertEquals(WarningSource.DRONE, WarningQueue.source("battery"))
        assertEquals(WarningSource.APP, WarningQueue.source("remotebusy"))
        assertEquals(WarningSource.APP, WarningQueue.source("survey-storage"))
    }

    @Test fun announcesOncePerRiseAndNeverForInfo() {
        var s = WarningQueueState()
        var st = WarningQueue.step(s, listOf(w("sim", Severity.INFO)), t0)
        assertNull(st.announce)
        s = st.state
        st = WarningQueue.step(s, listOf(w("battery", Severity.CAUTION), w("sim", Severity.INFO)), t0 + 1_000)
        assertEquals("battery", st.announce?.key)
        s = st.state
        // still there: quiet
        st = WarningQueue.step(s, listOf(w("battery", Severity.CAUTION)), t0 + 2_000)
        assertNull(st.announce)
        s = st.state
        // worse: announced again
        st = WarningQueue.step(s, listOf(w("battery", Severity.DANGER)), t0 + 3_000)
        assertEquals(Severity.DANGER, st.announce?.severity)
        s = st.state
        // drops back and rises again inside the stretch: no flashing announcements
        s = WarningQueue.step(s, listOf(w("battery", Severity.CAUTION)), t0 + 4_000).state
        assertNull(WarningQueue.step(s, listOf(w("battery", Severity.DANGER)), t0 + 5_000).announce)
    }

    @Test fun theMostSeriousRiseIsAnnounced() {
        val st = WarningQueue.step(WarningQueueState(), listOf(w("link", Severity.CAUTION), w("home", Severity.DANGER)), t0)
        assertEquals("home", st.announce?.key)
    }

    @Test fun sinceKeepsThroughAShortGapAndResetsAfterALongOne() {
        var s = WarningQueue.step(WarningQueueState(), listOf(w("gps", Severity.CAUTION)), t0).state
        s = WarningQueue.step(s, emptyList(), t0 + 5_000).state
        val back = WarningQueue.step(s, listOf(w("gps", Severity.CAUTION)), t0 + 8_000)
        assertEquals(t0, back.items.single().sinceMs)
        assertNull(back.announce)
        s = WarningQueue.step(back.state, emptyList(), t0 + 9_000).state
        val later = WarningQueue.step(s, listOf(w("gps", Severity.CAUTION)), t0 + 8_000 + WarningQueue.GONE_MS + 1)
        assertEquals(t0 + 8_000 + WarningQueue.GONE_MS + 1, later.items.single().sinceMs)
        assertEquals("gps", later.announce?.key)
    }

    @Test fun stateIsReusedWhenNothingChanges() {
        val s = WarningQueueState()
        assertSame(s, WarningQueue.step(s, emptyList(), t0).state)
        // a warning still showing doesn't make a new state on every frame (the screen would redraw for ever)
        val one = WarningQueue.step(s, listOf(w("gps", Severity.CAUTION)), t0).state
        assertSame(one, WarningQueue.step(one, listOf(w("gps", Severity.CAUTION)), t0 + 16).state)
        assertSame(one, WarningQueue.step(one, listOf(w("gps", Severity.CAUTION)), t0 + WarningQueue.SEEN_STEP_MS - 1).state)
        assertTrue(one !== WarningQueue.step(one, listOf(w("gps", Severity.CAUTION)), t0 + WarningQueue.SEEN_STEP_MS).state)
    }

    @Test fun itemsKeepTheGivenOrderAndCarrySource() {
        val st = WarningQueue.step(WarningQueueState(), listOf(w("zone:9", Severity.DANGER), w("traffic", Severity.CAUTION)), t0)
        assertEquals(listOf(WarningSource.DJI_ZONES, WarningSource.AIR), st.items.map { it.source })
    }

    @Test fun age() {
        assertEquals("Just now", WarningQueue.age(t0, t0 + 59_000))
        assertEquals("For 3 min", WarningQueue.age(t0, t0 + 3 * 60_000 + 10))
        assertEquals("For 1 h", WarningQueue.age(t0, t0 + 60 * 60_000))
        assertEquals("For 1 h 5 min", WarningQueue.age(t0, t0 + 65 * 60_000))
        assertEquals("Just now", WarningQueue.age(t0, t0 - 5_000))
        assertEquals("Danger: Battery 18%", WarningQueue.announcement(w("battery", Severity.DANGER, "Battery 18%")))
    }
}
