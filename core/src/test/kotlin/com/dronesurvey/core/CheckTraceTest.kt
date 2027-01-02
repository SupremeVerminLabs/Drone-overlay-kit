package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a recording measures, the replay, and the recorder for a stretch flown by hand (CheckTrace.kt). */
class CheckTraceTest {
    private fun s(at: Long, e: Double?, n: Double?, u: Double?, own: Long? = at, src: Int = 0) = TraceSample(at, e, n, u, own, src)
    private val run = listOf(s(0, 1.0, 1.0, 2.0), s(200, 5.0, 1.0, 3.5), s(400, 9.0, 4.0, 1.2), s(1_000, 4.0, 5.0, 2.5))

    @Test fun endOffsetPeakHeightAndLargestGap() {
        val m = TraceMeasures.of(run, 1_000, complete = true)
        assertEquals(5.0, m.endOffsetM!!, 1e-9)          // 3 east, 4 north
        assertEquals(1.5, m.peakHeightM!!, 1e-9)         // up 1.5 from the first, down only 0.8
        assertEquals(600L, m.largestGapMs)
        assertEquals(4, m.readings); assertEquals(0, m.repeats); assertEquals(0, m.outOfOrder); assertEquals(0, m.restarts)
    }

    @Test fun anInterruptedRunHasNoEndOffsetButKeepsTheRest() {
        val m = TraceMeasures.of(run, 1_000, complete = false)
        assertNull(m.endOffsetM); assertEquals("The run was interrupted.", m.endWhy)
        assertEquals(1.5, m.peakHeightM!!, 1e-9); assertEquals(600L, m.largestGapMs)
    }

    @Test fun theQuietTailIsAGapAndAnOldLastReadingIsNotTheEnd() {
        val m = TraceMeasures.of(run, 9_000, complete = true)
        assertEquals(8_000L, m.largestGapMs)
        assertNull(m.endOffsetM); assertEquals("The last reading was old.", m.endWhy)
        assertNotNull(TraceMeasures.of(run, 1_000 + TraceMeasures.END_FRESH_MS, complete = true).endOffsetM)
    }

    @Test fun repeatsAndLateReadingsAreCountedAndLeftOut() {
        val l = listOf(s(0, 0.0, 0.0, 0.0), s(200, 1.0, 0.0, 0.0), s(210, 1.0, 0.0, 99.0, own = 200), s(400, 2.0, 0.0, 0.0), s(410, 50.0, 50.0, 50.0, own = 100), s(600, 3.0, 0.0, 0.0))
        val m = TraceMeasures.of(l, 600, complete = true)
        assertEquals(1, m.repeats); assertEquals(1, m.outOfOrder); assertEquals(4, m.readings)
        assertEquals(3.0, m.endOffsetM!!, 1e-9); assertEquals(0.0, m.peakHeightM!!, 1e-9); assertEquals(200L, m.largestGapMs)
    }

    @Test fun readingsWithoutTheirOwnTimeCantShowRepeats() {
        val m = TraceMeasures.of(run.map { it.copy(sampleMs = null) }, 1_000, complete = true)
        assertNull(m.repeats); assertNull(m.outOfOrder)
        assertEquals(5.0, m.endOffsetM!!, 1e-9)
        assertNull("one reading without a time is enough", TraceMeasures.of(run.mapIndexed { i, r -> if (i == 2) r.copy(sampleMs = null) else r }, 1_000, true).repeats)
    }

    @Test fun aRestartedSourceLeavesDistancesUnknown() {
        // the source comes back with its own clock started again: not a late reading
        val l = listOf(s(0, 0.0, 0.0, 0.0, own = 5_000), s(200, 1.0, 0.0, 1.0, own = 5_200), s(900, 1.0, 0.0, 0.0, own = 10, src = 1), s(1_000, 2.0, 0.0, 0.0, own = 110, src = 1))
        val m = TraceMeasures.of(l, 1_000, complete = true)
        assertEquals(1, m.restarts); assertEquals(0, m.outOfOrder); assertEquals(4, m.readings)
        assertNull(m.endOffsetM); assertNull(m.peakHeightM); assertEquals("The source restarted.", m.heightWhy)
        assertEquals(700L, m.largestGapMs)
    }

    @Test fun unknownStaysUnknown() {
        val none = TraceMeasures.of(emptyList(), 30_000, complete = true)
        assertNull(none.endOffsetM); assertNull(none.peakHeightM); assertNull(none.largestGapMs); assertNull(none.repeats)
        assertNull(TraceMeasures.of(run.take(1), 0, complete = true).endOffsetM)
        val noStart = TraceMeasures.of(listOf(run[0].copy(eastM = null, upM = null)) + run.drop(1), 1_000, true)
        assertEquals("No position at the start.", noStart.endWhy); assertEquals("No height at the start.", noStart.heightWhy)
        val noEnd = TraceMeasures.of(run.dropLast(1) + run.last().copy(northM = Double.NaN), 1_000, true)
        assertNull(noEnd.endOffsetM); assertEquals("No position at the end.", noEnd.endWhy)
        // an unknown height in the middle is passed over, not read as zero
        assertEquals(1.5, TraceMeasures.of(run.mapIndexed { i, r -> if (i == 2) r.copy(upM = null) else r }, 1_000, true).peakHeightM!!, 1e-9)
    }

    // ---------------------------------------------------------------- the replay

    private fun CheckReplay.playTo(ms: Long) { var t = elapsedMs; while (elapsedMs < ms && !over) { t += 16; tick(t) } }

    @Test fun theWholeReplayRunsThirtySecondsAndShowsEachKindOfFault() {
        val r = CheckReplay(0)
        r.playTo(CheckReplay.TOTAL_MS)
        assertTrue(r.complete); assertNull(r.cause); assertEquals(30_000L, r.elapsedMs); assertEquals(PhotoSeen.FILE, r.photo)
        val m = TraceMeasures.of(r.samples, r.elapsedMs, r.complete)
        assertEquals(1, m.repeats); assertEquals(1, m.outOfOrder); assertEquals(0, m.restarts); assertEquals(800L, m.largestGapMs)
        assertEquals(0.376, m.endOffsetM!!, 0.01); assertEquals(0.2, m.peakHeightM!!, 0.01)
    }

    @Test fun itCanBeEndedInEveryChapterAndKeepsWhatItHad() {
        for ((i, c) in ReplayChapter.entries.withIndex()) {
            val r = CheckReplay(0)
            r.playTo(c.fromMs + 1_000)
            assertEquals(c, r.chapter)
            val had = r.samples.size
            r.stop(StopCause.PILOT)
            r.tick(900_000); r.tick(900_100)
            assertEquals("nothing is added after the end", had, r.samples.size)
            assertTrue(r.over); assertFalse(r.complete); assertEquals(StopCause.PILOT, r.cause)
            r.stop(StopCause.CLOSED)
            assertEquals("the first cause stands", StopCause.PILOT, r.cause)
            val m = TraceMeasures.of(r.samples, r.elapsedMs, r.complete)
            assertNull(m.endOffsetM); assertNotNull(m.peakHeightM); assertTrue(m.readings >= 5 * i)
        }
    }

    @Test fun theShutterAloneIsNotAPhotoInTheReplayEither() {
        val r = CheckReplay(0)
        r.playTo(20_000); assertEquals(PhotoSeen.NONE, r.photo)
        r.playTo(21_500); assertEquals(PhotoSeen.SHUTTER, r.photo)
        r.playTo(23_000); assertEquals(PhotoSeen.FILE, r.photo)
    }

    @Test fun replayTimeWaitsWhileTheAppIsAway() {
        val r = CheckReplay(0)
        r.tick(16); r.tick(60_000)
        assertEquals(16L + Practice.MAX_STEP_MS, r.elapsedMs)
        r.tick(50_000)
        assertEquals("a clock that goes back adds nothing", 16L + Practice.MAX_STEP_MS, r.elapsedMs)
    }

    // ---------------------------------------------------------------- flown by hand

    private val home = LatLon(1.0, 1.0)
    private fun air(east: Double = 0.0, up: Double = 20.0) = Telemetry(connected = true, stateFresh = true, flying = true, motorsOn = true, position = Geo.fromEastNorth(home, east, 0.0), heightM = up)

    /** Feeds a run from 1000 s on the phone's clock, every 50 ms with a report every 100 ms, until [to] or its end. */
    private fun fly(to: Long = 31_000, r: FlownRun = FlownRun(T0), same: (Long) -> Boolean = { true }, byItself: (Long) -> Boolean = { false }, at: (Long) -> Telemetry): FlownRun {
        var ms = 0L
        while (ms <= to && !r.over) { val now = T0 + ms; r.feed(at(ms), now - now % 100, byItself(ms), same(ms), now); ms += 50 }
        return r
    }

    @Test fun thirtySecondsFlownByHand() {
        val r = fly { ms -> air(east = ms / 10_000.0, up = 20.0 + if (ms in 5_000..6_000) -2.0 else 0.0) }
        assertTrue(r.complete); assertEquals(30_000L, r.elapsedMs)
        assertEquals("the same report twice is one reading", 301, r.samples.size)
        val m = TraceMeasures.of(r.samples, r.elapsedMs, r.complete)
        assertEquals(3.0, m.endOffsetM!!, 0.02); assertEquals(2.0, m.peakHeightM!!, 1e-6); assertEquals(100L, m.largestGapMs)
        assertNull("DJI's reports carry no time of their own", m.repeats)
        assertEquals("it starts from nought, so no place is kept", 0.0, r.samples.first().eastM!!, 0.0)
        assertEquals(0.0, r.samples.first().upM!!, 0.0)
    }

    @Test fun whatIsntThePilotsFlyingEndsIt() {
        fun cause(change: (Telemetry) -> Telemetry) = fly { ms -> air().let { if (ms >= 4_000) change(it) else it } }.let { assertTrue(it.samples.size >= 39); assertFalse(it.complete); it.cause }
        assertEquals(StopCause.BY_ITSELF, cause { it.copy(goingHome = true) })
        assertEquals(StopCause.BY_ITSELF, cause { it.copy(landing = true) })
        assertEquals(StopCause.NOT_FLYING, cause { it.copy(flying = false) })
        assertEquals(StopCause.LINK_LOST, cause { it.copy(connected = false) })
        assertEquals(StopCause.BY_ITSELF, fly(byItself = { it >= 4_000 }) { air() }.cause)
        assertEquals(StopCause.DRONE_CHANGED, fly(same = { it < 4_000 }) { air() }.cause)
        val r = fly(to = 3_000) { air() }
        r.stop()
        assertEquals(StopCause.PILOT, r.cause); assertEquals(31, r.samples.size)
    }

    @Test fun aShortLossIsAGapAndARestart() {
        val r = fly { ms -> if (ms in 10_000..11_950) Telemetry(connected = true) else air() }
        assertTrue(r.complete)
        val m = TraceMeasures.of(r.samples, r.elapsedMs, r.complete)
        assertEquals(1, m.restarts); assertEquals(2_100L, m.largestGapMs); assertNull(m.endOffsetM)
        // lost at the very end: not a full run
        assertEquals(StopCause.LINK_LOST, fly { ms -> if (ms > 29_000) Telemetry(connected = true) else air() }.cause)
    }

    @Test fun missingPlacesAndHeightsStayMissing() {
        val r = fly(to = 1_000) { ms -> if (ms < 500) air().copy(position = null, heightM = null) else air() }
        assertNull(r.samples.first().eastM); assertNull(r.samples.first().upM)
        assertEquals(0.0, r.samples.last().eastM!!, 0.0)
    }

    @Test fun itWantsALiveDroneThePilotIsFlying() {
        assertNull(FlownRun.block(air(), false))
        for (t in listOf(Telemetry(), Telemetry(connected = true), air().copy(flying = false), air().copy(goingHome = true), air().copy(landing = true), air().copy(landingConfirmationNeeded = true)))
            assertNotNull(FlownRun.block(t, false))
        assertNotNull(FlownRun.block(air(), true))
    }

    private companion object { const val T0 = 1_000_000L }
}
