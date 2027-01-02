package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The start timeline (core/StartTimeline.kt): lines only on change, bounded, and a redacted export. Fake time. */
class StartTimelineTest {
    private val o = StartObservation(RunPhase.TAKING_OFF, Authority.DISARMED, connected = true)

    @Test fun repeatedObservationsAddNoLines() {
        val r = StartRecorder()
        r.request(0, 0)
        r.observe(100, 100, o)
        val n = r.entries.size
        // 10 Hz telemetry for a minute, nothing changing
        for (i in 1..600) r.observe(100L + i * 100, 100L + i * 100, o)
        assertEquals(n, r.entries.size)
    }

    @Test fun nothingIsRecordedWithoutAnAttemptExceptHolds() {
        val r = StartRecorder()
        r.observe(0, 0, o); r.takeoffSent(0, 0); r.refused(0, 0, "x"); r.ended(0, 0, false, "x", false)
        assertTrue(r.entries.isEmpty())
        r.hold(0, 0, HoldEvent.Cancelled(HoldCancel.SLID_OFF))
        assertEquals("Hold cancelled: Finger slid off the bar. Nothing sent.", r.entries.single().text)
        assertEquals(0, r.entries.single().attempt)
    }

    @Test fun boundedToTheNewestLines() {
        val r = StartRecorder(maxEntries = 10)
        repeat(50) { r.hold(it.toLong(), 0, HoldEvent.Started) }
        assertEquals(10, r.entries.size)
        assertEquals(40L, r.entries.first().atMs)
    }

    @Test fun watchingStopsAMinuteAfterTheEnd() {
        val r = StartRecorder()
        r.request(0, 0); r.observe(0, 0, o)
        r.ended(1_000, 1_000, false, "Stopped.", true)
        r.observe(1_100, 0, o.copy(phase = RunPhase.STOPPED))
        val n = r.entries.size
        r.observe(1_000 + StartRecorder.WATCH_AFTER_END_MS + 1, 0, o.copy(phase = RunPhase.IDLE))
        assertEquals(n, r.entries.size)
    }

    @Test fun exportIsRelativeAndDropsCoordinates() {
        val r = StartRecorder()
        r.hold(500, 1_767_300_000_000, HoldEvent.Completed)
        r.request(1_000, 1_767_300_000_500)
        r.note(1_250, 1_767_300_000_750, "Drone at 38.907100, -120.838800")
        r.refused(2_000, 1_767_300_001_500, "Let go of the sticks.")
        val text = r.export()
        assertTrue(text.startsWith("DroneSurvey start timeline (redacted)"))
        assertTrue(text.contains("-- before any start request"))
        assertTrue(text.contains("-- attempt 1\nt+0.0 s  Start request received (attempt 1)"))
        assertTrue(text.contains("t+0.2 s  Drone at [redacted], [redacted]"))
        assertTrue(text.contains("t+1.0 s  Refused before anything was sent: Let go of the sticks."))
        assertFalse("no coordinates", text.contains("38.9071") || text.contains("120.8388"))
        assertFalse("no wall clock", text.contains("1767300"))
        assertTrue(r.export(redact = false).contains("38.907100"))
    }

    @Test fun onlyDecimalsWithFourPlacesAreRedacted() {
        assertEquals("Battery 35%, 1.5 s, up 90%", StartRecorder.redactText("Battery 35%, 1.5 s, up 90%"))
        assertEquals("at [redacted]", StartRecorder.redactText("at -120.83880"))
    }

    @Test fun takeoffNoAnswerOnlyWhileWaiting() {
        val r = StartRecorder()
        r.request(0, 0); r.takeoffSent(0, 0); r.takeoffAnswer(100, 0, null)
        r.takeoffNoAnswer(5_000, 0, 5_000)
        assertEquals(TakeoffAnswer.ACCEPTED, r.attempt!!.takeoff)
    }

    @Test fun endedOnlyOnce() {
        val r = StartRecorder()
        r.request(0, 0)
        r.ended(10, 0, false, "first", true)
        r.ended(20, 0, false, "second", false)
        assertEquals("first", r.attempt!!.endWhy)
        assertTrue(r.attempt!!.endByPilot)
    }
}

class StartEndKindTest {
    @Test fun pilotEndsAreThePilotsOwnActionsOnly() {
        listOf("You moved the sticks. You're flying.", "You pressed pause on the remote. You're flying.", "Stopped. You're flying.",
            "You moved the flight mode switch.", "Automated sticks were turned off.").forEach { assertTrue(it, MissionStartup.byPilot(it)) }
        listOf("The link to the remote and drone went quiet, so the app can't tell if you took over. You're flying.", AutoStickGuard.MOVE_A_STICK,
            "Take-off refused: x", "The drone didn't take off.", "Switched between demo and the real drone.", null).forEach { assertFalse("$it", MissionStartup.byPilot(it)) }
    }
}
