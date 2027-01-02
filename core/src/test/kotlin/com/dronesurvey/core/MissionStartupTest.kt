package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one startup state (core/MissionStartup.kt) driven by mocked SDK sequences: what the runner requested, what DJI answered
 * and what telemetry showed, tick by tick on a fake clock. Evidence for the app's bookkeeping only; a real drone or DJI's
 * simulator is still needed to see what DJI itself does.
 */
class MissionStartupTest {
    private var now = 1_000L
    private var rec = StartRecorder()

    private fun obs(phase: RunPhase, auth: Authority = Authority.DISARMED, flying: Boolean = false, hovering: Boolean = false, armBlock: String? = null,
                    countdown: Int? = null, approach: Boolean = false, reason: String? = null, message: String? = null, offAt: Long? = null, line: String? = null) =
        StartObservation(phase, auth, countdown, approach, flying, hovering, connected = true, armBlock = armBlock, reason = reason, message = message,
            offVerifiedAtMs = offAt, line = line)

    private fun tick(o: StartObservation, ms: Long = 200) { now += ms; rec.observe(now, now, o) }
    private fun facts(card: Boolean = false, blocker: String? = null, route: Boolean = false) =
        StartupFacts(missionOpen = true, routeRunning = route, cardOpen = card, cardBlocker = blocker, observation = rec.lastObservation, attempt = rec.attempt, lastHold = rec.lastHold)
    private fun state(route: Boolean = false) = MissionStartup.derive(facts(route = route))!!.state
    private fun holdAndRequest() { rec.hold(now, now, HoldEvent.Started); now += 1000; rec.hold(now, now, HoldEvent.Completed); rec.request(now, now) }

    /** A ground start up to the automated run's countdown, with DJI answering and telemetry arriving. */
    private fun groundStartToCountdown() {
        holdAndRequest()
        rec.takeoffSent(now, now)
        tick(obs(RunPhase.TAKING_OFF))
        rec.takeoffAnswer(now, now, null)
        tick(obs(RunPhase.TAKING_OFF, flying = true))
        tick(obs(RunPhase.GETTING_READY, flying = true, hovering = true, armBlock = "Reading the drone's signal-loss setting again…"))
        tick(obs(RunPhase.GETTING_READY, flying = true, hovering = true))
        tick(obs(RunPhase.FLYING, Authority.WARN, flying = true, hovering = true, countdown = 5, approach = true))
    }

    @Test fun noMissionNoState() {
        assertNull(MissionStartup.derive(StartupFacts(missionOpen = false)))
    }

    @Test fun beforeAnyStartTheCardDecides() {
        assertEquals(StartupState.MISSION_LOADED, MissionStartup.derive(facts())!!.state)
        assertEquals(StartupState.READY, MissionStartup.derive(facts(card = true))!!.state)
        val b = MissionStartup.derive(facts(card = true, blocker = "Connect the drone."))!!
        assertEquals(StartupState.BLOCKED, b.state)
        assertEquals("Connect the drone.", b.detail)
    }

    @Test fun aRouteSessionAloneIsManualGuidanceNeverExecuting() {
        assertEquals(StartupState.MANUAL_GUIDANCE, MissionStartup.derive(facts(route = true))!!.state)
        // an attempt that ended, route still running: still the pilot's
        holdAndRequest(); rec.refused(now, now, "Let go of the sticks.")
        assertEquals(StartupState.MANUAL_GUIDANCE, state(route = true))
    }

    @Test fun missingTakeoffCallbackSaysSoAndNeverClaimsFlight() {
        holdAndRequest()
        rec.takeoffSent(now, now)
        tick(obs(RunPhase.TAKING_OFF))
        assertEquals(StartupState.TAKING_OFF, state())
        assertTrue(MissionStartup.derive(facts())!!.detail.contains("Waiting for DJI's answer"))
        // 5 s, no callback
        repeat(25) { tick(obs(RunPhase.TAKING_OFF)) }
        rec.takeoffNoAnswer(now, now, 5_000)
        assertEquals(TakeoffAnswer.NO_ANSWER, rec.attempt!!.takeoff)
        assertTrue(MissionStartup.derive(facts())!!.detail.contains("hasn't answered"))
        // 20 s later the runner gives up: the drone never lifted off
        rec.ended(now, now, false, "The drone didn't take off.", byPilot = false)
        tick(obs(RunPhase.STOPPED, line = "The drone didn't take off."))
        val s = MissionStartup.derive(facts())!!
        assertEquals(StartupState.FAILED, s.state)
        assertEquals(true, s.pilotHasSticks)
        val d = MissionStartup.diagnostic(facts()) { "t$it" }
        assertEquals("DJI didn't answer the take-off", d.sdk)
        assertEquals("DJI didn't answer the take-off and the drone didn't lift off. Virtual sticks were never turned on, so you have the sticks.", d.explanation)
        // a late answer after giving up changes nothing
        rec.takeoffNoAnswer(now, now, 5_000)
        assertTrue(rec.entries.count { it.text.startsWith("No answer from DJI") } == 1)
    }

    @Test fun takeoffRefusedIsAFailureWithDjisWords() {
        holdAndRequest(); rec.takeoffSent(now, now); tick(obs(RunPhase.TAKING_OFF))
        rec.takeoffAnswer(now, now, "Motors can't start: compass error")
        assertEquals(StartupState.FAILED, state())
        rec.ended(now, now, false, "Take-off refused: Motors can't start: compass error", byPilot = false)
        tick(obs(RunPhase.STOPPED))
        val d = MissionStartup.diagnostic(facts()) { "" }
        assertEquals("DJI refused the take-off: Motors can't start: compass error", d.sdk)
        assertTrue(d.explanation!!.startsWith("DJI refused the take-off: Motors can't start: compass error."))
        assertTrue(d.explanation!!.endsWith("you have the sticks."))
    }

    @Test fun delayedTelemetryStaysTakingOffThenStabilizing() {
        holdAndRequest(); rec.takeoffSent(now, now); rec.takeoffAnswer(now, now, null)
        // accepted, but telemetry still says on the ground for 3 s
        repeat(15) { tick(obs(RunPhase.TAKING_OFF)); assertEquals(StartupState.TAKING_OFF, state()) }
        tick(obs(RunPhase.TAKING_OFF, flying = true))
        assertEquals(StartupState.STABILIZING, state())
        tick(obs(RunPhase.GETTING_READY, flying = true, hovering = false))
        assertEquals(StartupState.STABILIZING, state())
        tick(obs(RunPhase.GETTING_READY, flying = true, hovering = true, armBlock = "No home point recorded yet."))
        val s = MissionStartup.derive(facts())!!
        assertEquals(StartupState.CHECKING_READINESS, s.state)
        assertEquals("No home point recorded yet.", s.detail)
        assertEquals("No home point recorded yet.", MissionStartup.diagnostic(facts()) { "" }.blocker)
        assertTrue(rec.entries.any { it.text == "Lift-off seen in telemetry" })
        assertTrue(rec.entries.any { it.text == "Waiting for: No home point recorded yet." })
    }

    @Test fun missingControllerReportsRefuseVisiblyWithNothingSent() {
        holdAndRequest()
        rec.refused(now, now, AutoStickGuard.MOVE_A_STICK)
        val s = MissionStartup.derive(facts(card = true))!!
        assertEquals(StartupState.BLOCKED, s.state)
        assertEquals(AutoStickGuard.MOVE_A_STICK, s.detail)
        val d = MissionStartup.diagnostic(facts(card = true)) { "12:00" }
        assertEquals("It didn't start: ${AutoStickGuard.MOVE_A_STICK} ${MissionStartup.NOTHING_SENT}", d.explanation)
        assertEquals("No command sent", d.sdk)
        assertEquals("Not started", d.countdown)
        assertEquals(AutoStickGuard.MOVE_A_STICK, d.blocker)
        assertTrue(d.request.endsWith("refused"))
        // observations after a refusal add nothing
        val n = rec.entries.size
        tick(obs(RunPhase.IDLE))
        assertEquals(n, rec.entries.size)
    }

    @Test fun theLinkGoingQuietWhileGettingReadyIsAFailureNotPilotControl() {
        groundStartToCountdownOnlyTakeoff()
        rec.ended(now, now, false, "The link to the remote and drone went quiet, so the app can't tell if you took over. You're flying.", byPilot = false)
        tick(obs(RunPhase.STOPPED, flying = true, hovering = true))
        assertEquals(StartupState.FAILED, state())
    }

    private fun groundStartToCountdownOnlyTakeoff() {
        holdAndRequest(); rec.takeoffSent(now, now); rec.takeoffAnswer(now, now, null)
        tick(obs(RunPhase.TAKING_OFF, flying = true))
        tick(obs(RunPhase.GETTING_READY, flying = true, hovering = true, armBlock = "Waiting for the drone to confirm virtual sticks are off."))
    }

    @Test fun requestingControlIsNeverControlConfirmed() {
        groundStartToCountdown()
        assertEquals(StartupState.READY, state())
        assertTrue(MissionStartup.derive(facts())!!.detail.contains("Nothing sent yet"))
        assertEquals("5 s left, nothing sent during it", MissionStartup.diagnostic(facts()) { "" }.countdown)
        tick(obs(RunPhase.FLYING, Authority.ENABLING, flying = true, hovering = true, approach = true))
        val s = MissionStartup.derive(facts())!!
        assertEquals(StartupState.REQUESTING_CONTROL, s.state)
        assertNull("asked on, not confirmed: who has the sticks isn't known", s.pilotHasSticks)
        assertNull(rec.attempt!!.controlConfirmedAtMs)
        assertNotNull(rec.attempt!!.controlRequestedAtMs)
        assertEquals("Finished", MissionStartup.diagnostic(facts()) { "" }.countdown)
        // the guard reaches Neutral only after the drone's answer and a read-back
        tick(obs(RunPhase.FLYING, Authority.NEUTRAL, flying = true, hovering = true, approach = true))
        assertEquals(StartupState.CONTROL_CONFIRMED, state())
        assertEquals(false, MissionStartup.derive(facts())!!.pilotHasSticks)
        tick(obs(RunPhase.FLYING, Authority.TRACK, flying = true, approach = true))
        assertEquals(StartupState.APPROACHING_FIRST_POINT, state())
        tick(obs(RunPhase.FLYING, Authority.ARRIVED, flying = true, hovering = true, approach = true))
        assertEquals(StartupState.EXECUTING_MISSION, state())
        tick(obs(RunPhase.FLYING, Authority.TRACK, flying = true, approach = false))
        assertEquals(StartupState.EXECUTING_MISSION, state())
        rec.ended(now, now, true, "Every spot is done. Hovering at the last one.", byPilot = false)
        tick(obs(RunPhase.DONE, Authority.CAPTURED, flying = true, hovering = true))
        assertEquals(StartupState.COMPLETED, state())
        assertNull(MissionStartup.diagnostic(facts()) { "" }.explanation)
    }

    @Test fun rejectedAuthorityStopsWithTheDronesAnswerAndWaitsForTheReadBack() {
        groundStartToCountdown()
        tick(obs(RunPhase.FLYING, Authority.ENABLING, flying = true, hovering = true, approach = true))
        tick(obs(RunPhase.FLYING, Authority.LOCKED, flying = true, hovering = true, reason = "The drone refused virtual sticks: not in P mode", message = "Virtual sticks: not in P mode"))
        assertEquals(StartupState.STOPPING, state())
        rec.ended(now, now, false, "The drone refused virtual sticks: not in P mode", byPilot = false)
        tick(obs(RunPhase.STOPPED, Authority.LOCKED, flying = true, hovering = true, reason = "The drone refused virtual sticks: not in P mode", message = "Virtual sticks: not in P mode"))
        var d = MissionStartup.diagnostic(facts()) { "" }
        assertEquals(StartupState.STOPPING, d.status!!.state)
        assertTrue(d.sdk.contains("Virtual sticks: not in P mode"))
        assertTrue(d.explanation!!.contains(MissionStartup.SEE_PAUSE))
        assertTrue(d.authority.contains("asked on, not confirmed off"))
        // the release's read-back shows them off
        val off = now + 300
        tick(obs(RunPhase.STOPPED, Authority.LOCKED, flying = true, hovering = true, reason = "The drone refused virtual sticks: not in P mode", offAt = off), 400)
        d = MissionStartup.diagnostic(facts()) { "" }
        assertEquals(StartupState.FAILED, d.status!!.state)
        assertEquals(true, d.status!!.pilotHasSticks)
        assertEquals("The drone refused virtual sticks: not in P mode Virtual sticks read back off, so you have the sticks.", d.explanation)
        assertTrue(d.authority.contains("read back off"))
    }

    @Test fun aStaleVirtualStickReadBackNeverCountsAsOff() {
        groundStartToCountdown()
        val oldOff = now - 5_000   // a read-back from before the run
        tick(obs(RunPhase.FLYING, Authority.ENABLING, flying = true, hovering = true, approach = true, offAt = oldOff))
        tick(obs(RunPhase.FLYING, Authority.LOCKED, flying = true, hovering = true, reason = "Couldn't read virtual sticks back: no answer", offAt = oldOff))
        rec.ended(now, now, false, "Couldn't read virtual sticks back: no answer", byPilot = false)
        repeat(10) { tick(obs(RunPhase.STOPPED, Authority.LOCKED, flying = true, hovering = true, offAt = oldOff)) }
        assertNull(rec.attempt!!.controlConfirmedAtMs)
        assertNull(rec.attempt!!.offConfirmedAtMs)
        val s = MissionStartup.derive(facts())!!
        assertEquals(StartupState.STOPPING, s.state)
        assertNull(s.pilotHasSticks)
        assertFalse(MissionStartup.diagnostic(facts()) { "" }.explanation!!.contains("you have the sticks"))
    }

    @Test fun aFailedStartThenANewDeliberateAttempt() {
        holdAndRequest(); rec.refused(now, now, "Let go of the sticks.")
        assertEquals(1, rec.attempt!!.number)
        // a new hold is cancelled: that's the latest thing, not the old refusal
        now += 2000; rec.hold(now, now, HoldEvent.Started); now += 300; rec.hold(now, now, HoldEvent.Cancelled(HoldCancel.RELEASED_EARLY))
        assertEquals("The hold was cancelled: Finger lifted before 1 s. ${MissionStartup.NOTHING_SENT}", MissionStartup.explain(facts(card = true)))
        assertEquals(StartupState.READY, MissionStartup.derive(facts(card = true))!!.state)
        // then a full hold: attempt 2 starts clean
        now += 2000; holdAndRequest()
        assertEquals(2, rec.attempt!!.number)
        assertNull(rec.attempt!!.refused)
        assertNull(MissionStartup.explain(facts(card = true)))
        rec.takeoffSent(now, now); tick(obs(RunPhase.TAKING_OFF))
        assertEquals(StartupState.TAKING_OFF, state())
        val text = rec.export()
        assertTrue(text.contains("-- attempt 1") && text.contains("-- attempt 2"))
    }

    @Test fun aCancelledHoldDuringARunDoesNotHideIt() {
        groundStartToCountdown()
        rec.hold(now, now, HoldEvent.Cancelled(HoldCancel.CLOSED))
        assertEquals(StartupState.READY, state())
        assertTrue(MissionStartup.derive(facts())!!.detail.contains("Countdown"))
        assertNull(MissionStartup.explain(facts()))
    }

    /** STOP or a stick in each phase: pilot control only once the evidence shows nothing automated holds the sticks. */
    @Test fun pilotOverrideAndStopInEveryPhase() {
        data class Case(val name: String, val reach: () -> Unit, val askedOn: Boolean)
        val cases = listOf(
            Case("taking off", { holdAndRequest(); rec.takeoffSent(now, now); tick(obs(RunPhase.TAKING_OFF)) }, false),
            Case("stabilizing", { holdAndRequest(); rec.takeoffSent(now, now); rec.takeoffAnswer(now, now, null); tick(obs(RunPhase.TAKING_OFF, flying = true)) }, false),
            Case("checking readiness", { groundStartToCountdownOnlyTakeoff() }, false),
            Case("countdown", { groundStartToCountdown() }, false),
            Case("requesting control", { groundStartToCountdown(); tick(obs(RunPhase.FLYING, Authority.ENABLING, flying = true, approach = true)) }, true),
            Case("control confirmed", { groundStartToCountdown(); tick(obs(RunPhase.FLYING, Authority.ENABLING, flying = true)); tick(obs(RunPhase.FLYING, Authority.NEUTRAL, flying = true, approach = true)) }, true),
            Case("approaching", { groundStartToCountdown(); tick(obs(RunPhase.FLYING, Authority.ENABLING, flying = true)); tick(obs(RunPhase.FLYING, Authority.TRACK, flying = true, approach = true)) }, true),
            Case("between legs", { groundStartToCountdown(); tick(obs(RunPhase.FLYING, Authority.ENABLING, flying = true)); tick(obs(RunPhase.FLYING, Authority.TRACK, flying = true)); tick(obs(RunPhase.FLYING, Authority.CAPTURED, flying = true, hovering = true)) }, true),
        )
        for (how in listOf("Stopped. You're flying.", "You moved the sticks. You're flying.")) for (c in cases) {
            // each case on a fresh recorder
            fresh {
                c.reach()
                rec.ended(now, now, false, how, byPilot = true)
                tick(obs(RunPhase.STOPPED, if (c.askedOn) Authority.RELEASE else Authority.DISARMED, flying = true))
                val s = MissionStartup.derive(facts())!!
                if (c.askedOn) {
                    assertEquals("${c.name}: not pilot control until the read-back", StartupState.STOPPING, s.state)
                    assertNull(s.pilotHasSticks)
                    tick(obs(RunPhase.STOPPED, Authority.DISARMED, flying = true, offAt = now + 100), 300)
                }
                val after = MissionStartup.derive(facts())!!
                assertEquals("${c.name} ($how)", StartupState.PILOT_CONTROL, after.state)
                assertEquals(true, after.pilotHasSticks)
                assertNotEquals(StartupState.FAILED, after.state)
            }
        }
    }

    private fun fresh(block: () -> Unit) {
        val old = rec
        rec = StartRecorder()
        try { block() } finally { rec = old }
    }
}
