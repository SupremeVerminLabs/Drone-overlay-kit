package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.dronesurvey.core.AuthEvent as E

/** Astra pack 05's 20 state traces (design/state-traces.json) and its graph checks (design/model-check.json), in Kotlin. */
class StickAuthorityTest {
    private data class T(val start: Authority, val events: List<E>, val expected: Authority)

    private val traces = listOf(
        T(Authority.OFF, listOf(E.onHold, E.armHoldReady, E.startHoldValid, E.fiveSecondsAndValid, E.enableVerified, E.freshNeutralObserved, E.arrive, E.settled, E.offVerified, E.shotMatchedAndSaved), Authority.CAPTURED),
        T(Authority.WARN, listOf(E.stop, E.fiveSecondsAndValid, E.enableVerified), Authority.DISARMED),
        T(Authority.ENABLING, listOf(E.stop, E.enableVerified, E.unexpectedOn, E.offVerified), Authority.LOCKED),
        T(Authority.TRACK, listOf(E.stop, E.arrive, E.settled, E.offVerified, E.shotMatchedAndSaved), Authority.LOCKED),
        T(Authority.TRACK, listOf(E.fault, E.offVerified, E.armHoldReady), Authority.LOCKED),
        T(Authority.TRACK, listOf(E.arrive, E.settled, E.unresolved, E.offVerified), Authority.LOCKED),
        T(Authority.TRACK, listOf(E.arrive, E.settled, E.offVerified, E.fault, E.shotMatchedAndSaved), Authority.LOCKED),
        T(Authority.ARMED, listOf(E.lostOrRepeat, E.off, E.onHold, E.clearHoldVerified, E.armHoldReady), Authority.LAND_FIRST),
        T(Authority.LAND_FIRST, listOf(E.groundVerifiedAndOff, E.clearHoldVerified), Authority.DISARMED),
        T(Authority.UNKNOWN, listOf(E.clearHoldVerified, E.armHoldReady), Authority.UNKNOWN),
        T(Authority.WARN, listOf(E.fault, E.fiveSecondsAndValid), Authority.LOCKED),
        T(Authority.CAPTURED, listOf(E.startHoldValid, E.fiveSecondsAndValid), Authority.CAPTURED),
        T(Authority.OFF, listOf(E.unexpectedOn, E.armHoldReady), Authority.UNKNOWN),
        T(Authority.RELEASE, listOf(E.stop, E.offVerified), Authority.LOCKED),
        T(Authority.TRACK, listOf(E.off, E.onHold, E.offVerified), Authority.LOCKED),
        T(Authority.ENABLING, listOf(E.unresolved, E.enableVerified, E.freshNeutralObserved), Authority.UNKNOWN),
        T(Authority.TRACK, listOf(E.uncertainRestart, E.off, E.onHold), Authority.LAND_FIRST),
        T(Authority.LOCKED, listOf(E.off, E.onHold, E.armHoldReady), Authority.LOCKED),
        T(Authority.LAND_FIRST, listOf(E.offVerified, E.clearHoldVerified), Authority.LAND_FIRST),
        T(Authority.ARRIVED, listOf(E.shotMatchedAndSaved, E.shotMatchedAndSaved), Authority.CAPTURED),
    )

    @Test fun all20AstraTracesPass() {
        assertEquals(20, traces.size)
        traces.forEachIndexed { i, t -> assertEquals("trace ${i + 1}", t.expected, AuthorityContract.run(t.start, t.events)) }
    }

    @Test fun everyStateReachableFromOff() {
        val seen = mutableSetOf(Authority.OFF)
        var frontier = listOf(Authority.OFF)
        while (frontier.isNotEmpty()) {
            frontier = frontier.flatMap { s -> AuthorityContract.transitions.getValue(s).values }.filter { seen.add(it) }
        }
        assertEquals(Authority.entries.toSet(), seen)
    }

    @Test fun onlyVerifiedNeutralEntersTrack() {
        for ((s, m) in AuthorityContract.transitions) for ((e, n) in m) if (n == Authority.TRACK) {
            assertEquals(Authority.NEUTRAL, s); assertEquals(E.freshNeutralObserved, e)
        }
    }

    @Test fun noReturnToTrackAfterAnInterruptionWithoutANewStartHold() {
        val interruptions = listOf(E.stop, E.fault, E.off, E.unresolved, E.lostOrRepeat, E.uncertainRestart, E.unexpectedOn)
        val confirmations = E.entries - E.startHoldValid - E.armHoldReady - E.onHold - E.clearHoldVerified
        for (s in Authority.entries) for (i in interruptions) {
            var x = AuthorityContract.next(s, i)
            if (x == s) continue
            // any sequence of confirmations alone can't reach TRACK again
            repeat(4) { for (c in confirmations) { val y = AuthorityContract.next(x, c); if (y == Authority.TRACK) error("$s --$i--> ... --$c--> TRACK") }; x = confirmations.fold(x) { a, c -> AuthorityContract.next(a, c) } }
        }
    }

    @Test fun landFirstOnlyLeavesOnGroundEvidence() {
        val out = AuthorityContract.transitions.getValue(Authority.LAND_FIRST).filterValues { it != Authority.LAND_FIRST }
        assertEquals(mapOf(E.groundVerifiedAndOff to Authority.LOCKED), out)
    }

    @Test fun offNeverClearsALatch() {
        for (s in listOf(Authority.LOCKED, Authority.UNKNOWN, Authority.LAND_FIRST)) assertEquals(s, AuthorityContract.next(s, E.off))
        assertTrue(Authority.LAND_FIRST.latched); assertFalse(Authority.ARMED.latched)
    }
}
