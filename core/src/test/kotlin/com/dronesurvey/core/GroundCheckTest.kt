package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ground check (GroundCheck.kt): what counts as seen, and that the five ways of not being seen stay apart. */
class GroundCheckTest {
    private val parked = Telemetry(connected = true, stateFresh = true, model = DroneModel.MAVIC_AIR_2, position = LatLon(1.0, 1.0), gpsLevel = 5, satellites = 16,
        uplinkPct = 92, downlinkPct = 88, gimbalPitchDeg = -12.0, gimbalPitchReported = true)
    private val good = GroundReading(parked, sticks = StickPositions.CENTRE)

    /** Feeds [r] every 100 ms for [ms] with fresh reports and, with [video], a picture every 33 ms. */
    private fun watch(ms: Long = 6_000, video: Boolean = true, start: Long = 50_000, r: (Long) -> GroundReading = { now -> good.copy(stateAtMs = now, sticksAtMs = now, photo = PhotoProof(now - 1_000, now - 500)) }): GroundWatch {
        val w = GroundWatch(start)
        var pic = start
        for (now in start..start + ms step 100) {
            if (video) while (pic <= now) { w.video.note(pic); pic += 33 }
            w.feed(r(now), now)
        }
        return w
    }

    private fun GroundWatch.state(i: GroundItem) = findings().getValue(i).state
    private fun GroundWatch.detail(i: GroundItem) = findings().getValue(i).detail

    @Test fun everythingReportingIsSeenButNeverCalledAPass() {
        val w = watch()
        for (i in GroundItem.entries) assertEquals("$i: ${w.detail(i)}", GroundState.SEEN, w.state(i))
        assertTrue(GroundWatch.allSeen(w.findings()))
        val s = GroundWatch.summary(w.findings())
        assertEquals("6 of 6 seen", s)
        for (i in GroundItem.entries) assertFalse(w.detail(i).contains("pass", ignoreCase = true))
        assertTrue(w.worthKeeping)
    }

    @Test fun oneMissingItemIsNeverAnOverallPass() {
        val f = watch().findings()
        for (i in GroundItem.entries) for (s in GroundState.entries - GroundState.SEEN) {
            val one = f + (i to GroundFinding(s, ""))
            assertFalse("$i $s", GroundWatch.allSeen(one))
            assertEquals("5 of 6 seen, 1 ${s.word.lowercase()}", GroundWatch.summary(one))
        }
        assertFalse("an item that isn't there is unknown", GroundWatch.allSeen(f - GroundItem.PHOTO))
        assertEquals("0 of 6 seen, 6 unknown", GroundWatch.summary(emptyMap()))
    }

    @Test fun theFiveOtherStatesAreFiveDifferentWords() {
        assertEquals(GroundState.entries.size, GroundState.entries.map { it.word }.toSet().size)
        val unsupported = watch { now -> good.copy(stateAtMs = now, sticksAtMs = now, videoSupported = false) }
        assertEquals(GroundState.UNSUPPORTED, unsupported.state(GroundItem.VIDEO))
        val refused = watch { GroundReading(Telemetry(), needsPermission = true) }
        assertEquals(GroundState.NO_PERMISSION, refused.state(GroundItem.CONTROLLER))
        assertEquals(GroundState.NO_PERMISSION, refused.state(GroundItem.LINK))
        assertEquals(GroundState.UNKNOWN, refused.state(GroundItem.POSITION))
        assertEquals(GroundState.SKIPPED, watch().findings(setOf(GroundItem.GIMBAL)).getValue(GroundItem.GIMBAL).state)
    }

    @Test fun noDroneIsUnknownNotFailedAndNothingIsKept() {
        val w = watch(video = false) { GroundReading(Telemetry()) }
        for (i in GroundItem.entries) assertEquals("$i", GroundState.UNKNOWN, w.state(i))
        assertFalse(w.worthKeeping)
        assertEquals(GroundState.UNKNOWN, watch { GroundReading(Telemetry(), remoteBusy = true) }.state(GroundItem.LINK))
    }

    @Test fun aLinkThatDropsOrGoesQuietFailsAndOldReadingsStopCounting() {
        val start = 50_000L
        val dropped = watch(start = start) { now -> if (now < start + 3_000) good.copy(stateAtMs = now, sticksAtMs = now) else GroundReading(Telemetry()) }
        assertEquals(GroundState.FAILED, dropped.state(GroundItem.LINK))
        assertEquals(GroundState.FAILED, dropped.state(GroundItem.POSITION))
        // still linked, but the last report is 3 s old
        val quiet = watch(start = start) { now -> good.copy(stateAtMs = minOf(now, start + 3_000), sticksAtMs = minOf(now, start + 3_000)) }
        assertEquals(GroundState.FAILED, quiet.state(GroundItem.LINK))
        assertEquals(GroundState.FAILED, quiet.state(GroundItem.POSITION))
        assertEquals(GroundState.FAILED, quiet.state(GroundItem.CONTROLLER))
        assertEquals("an old tilt isn't feedback", GroundState.UNKNOWN, quiet.state(GroundItem.GIMBAL))
    }

    @Test fun sticksOffCentreFailAndMissingSticksAreUnknown() {
        val pushed = watch { now -> good.copy(stateAtMs = now, sticksAtMs = now, sticks = StickPositions(leftX = -0.4)) }
        assertEquals(GroundState.FAILED, pushed.state(GroundItem.CONTROLLER))
        assertTrue(pushed.detail(GroundItem.CONTROLLER).contains("40%"))
        // a push a moment ago still counts, one from before the window doesn't
        val start = 50_000L
        fun until(ms: Long) = watch(start = start) { now -> good.copy(stateAtMs = now, sticksAtMs = now, sticks = if (now <= start + ms) StickPositions(rightY = 0.3) else StickPositions.CENTRE) }
        assertEquals(GroundState.FAILED, until(5_000).state(GroundItem.CONTROLLER))
        assertEquals(GroundState.SEEN, until(3_000).state(GroundItem.CONTROLLER))
        assertEquals(GroundState.UNKNOWN, watch { now -> good.copy(stateAtMs = now, sticks = null) }.state(GroundItem.CONTROLLER))
        assertEquals(GroundState.UNSUPPORTED, watch { now -> good.copy(stateAtMs = now, sticksSupported = false, sticks = null) }.state(GroundItem.CONTROLLER))
    }

    @Test fun frameGapsAreReportedApartFromLatencyWhichStaysUnavailable() {
        val seen = watch()
        assertTrue(seen.detail(GroundItem.VIDEO).startsWith("Largest gap 33 ms"))
        val none = watch(video = false) { now -> good.copy(stateAtMs = now, sticksAtMs = now) }
        assertEquals(GroundState.FAILED, none.state(GroundItem.VIDEO))
        val hidden = watch(video = false) { now -> good.copy(stateAtMs = now, sticksAtMs = now, videoShown = false) }
        assertEquals(GroundState.UNKNOWN, hidden.state(GroundItem.VIDEO))
        for (w in listOf(seen, none, hidden)) assertTrue(w.detail(GroundItem.VIDEO).contains(GroundWatch.NO_LATENCY))
        // pictures that stopped
        val stopped = GroundWatch(0); stopped.video.note(10); stopped.video.note(40)
        for (now in 0L..5_000L step 100) stopped.feed(good.copy(stateAtMs = now, sticksAtMs = now), now)
        assertEquals(GroundState.FAILED, stopped.state(GroundItem.VIDEO))
    }

    @Test fun aTiltTheGimbalNeverReportedIsNotFeedback() {
        val asked = watch { now -> good.copy(t = parked.copy(gimbalPitchReported = false), stateAtMs = now, sticksAtMs = now) }
        assertEquals(GroundState.UNKNOWN, asked.state(GroundItem.GIMBAL))
        assertEquals(GroundState.FAILED, watch { now -> good.copy(stateAtMs = now, sticksAtMs = now, gimbalOverloaded = true) }.state(GroundItem.GIMBAL))
    }

    @Test fun onlyAReportedFileConfirmsAPhoto() {
        fun photo(proof: (Long) -> PhotoProof) = watch { now -> good.copy(stateAtMs = now, sticksAtMs = now, photo = proof(now)) }.findings().getValue(GroundItem.PHOTO)
        assertEquals(GroundState.UNKNOWN, photo { PhotoProof() }.state)
        val waiting = photo { now -> PhotoProof(now - 3_000) }; val silent = photo { now -> PhotoProof(now - 30_000) }
        assertEquals(GroundState.UNKNOWN, waiting.state)
        assertEquals(GroundState.UNKNOWN, silent.state)
        assertFalse(waiting.detail == silent.detail)
        assertEquals(GroundState.SEEN, photo { now -> PhotoProof(now - 3_000, now - 2_000) }.state)
        // taken with the remote's own button: no shutter answer, but the file is there
        assertEquals(GroundState.SEEN, photo { now -> PhotoProof(null, now - 2_000) }.state)
        assertEquals(GroundState.UNKNOWN, photo { now -> PhotoProof(now - 700_000, now - 699_000) }.state)
    }

    @Test fun aNewShutterAnswerWaitsForItsOwnFile() {
        val first = PhotoProof().shutter(1_000).file(1_800)
        assertEquals(PhotoProof(1_000, 1_800), first)
        assertEquals("the old file isn't the new photo's", PhotoProof(9_000, null), first.shutter(9_000))
        assertEquals("a file just before the answer is the same photo", PhotoProof(2_000, 1_800), PhotoProof().file(1_800).shutter(2_000))
    }

    @Test fun onlyForADroneOnTheGroundWithItsMotorsOff() {
        assertNull(GroundWatch.blocked(parked))
        assertNotNull(GroundWatch.blocked(parked.copy(motorsOn = true)))
        assertNotNull(GroundWatch.blocked(parked.copy(flying = true, motorsOn = true)))
    }

    @Test fun arrivalsIgnoreTheSameOneTwiceAndTheWaitNowIsAGap() {
        val a = Arrivals()
        assertNull(a.largestGapMs(0))
        a.note(100); a.note(100); a.note(90)
        assertEquals(1, a.count)
        assertNull("one arrival has no gap", a.largestGapMs(5_000))
        a.note(150)
        assertEquals(50L, a.largestGapMs(160))
        assertEquals(850L, a.largestGapMs(1_000))
    }

    /** The Air 2's remote reports only a change: hands off is centred sticks, not a fault, while the drone keeps reporting. */
    @Test fun quietSticksAreFineWhileTheDroneReports() {
        val start = 50_000L
        assertEquals(GroundState.SEEN, watch(ms = 20_000, start = start) { now -> good.copy(stateAtMs = now, sticksAtMs = start) }.state(GroundItem.CONTROLLER))
    }
}
