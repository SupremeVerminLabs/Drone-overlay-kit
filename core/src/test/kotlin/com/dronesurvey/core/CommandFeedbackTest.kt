package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandFeedbackTest {
    private val t0 = 9_000_000L
    private val air = Telemetry(connected = true, stateFresh = true, flying = true, motorsOn = true, homeSet = true, batteryPct = 70)

    @Test fun acceptedThenConfirmedByTheDronesStateThenGone() {
        var fb: CommandFeedback? = CommandFeedbacks.sent(FlightAction.RETURN_HOME, air, t0)
        assertEquals("Sent", CommandFeedbacks.line(fb, FlightAction.RETURN_HOME))
        assertNull(CommandFeedbacks.line(fb, FlightAction.LAND))
        fb = CommandFeedbacks.result(fb, FlightAction.RETURN_HOME, null, t0 + 300)
        assertEquals(FeedbackPhase.ACCEPTED, fb!!.phase)
        assertEquals("Accepted", CommandFeedbacks.line(fb, FlightAction.RETURN_HOME))
        fb = CommandFeedbacks.update(fb, air, t0 + 500)
        assertEquals(FeedbackPhase.ACCEPTED, fb!!.phase)
        fb = CommandFeedbacks.update(fb, air.copy(goingHome = true), t0 + 900)
        assertEquals(FeedbackPhase.CONFIRMED, fb!!.phase)
        // the button is Stop return home now: nothing under it about the return
        assertNull(CommandFeedbacks.line(fb, FlightAction.CANCEL_RETURN_HOME))
        assertNull(CommandFeedbacks.update(fb, air.copy(goingHome = true), t0 + 900 + CommandFeedbacks.SHOW_CONFIRMED_MS))
    }

    @Test fun refusalKeepsItsReason() {
        var fb: CommandFeedback? = CommandFeedbacks.sent(FlightAction.TAKEOFF, air.copy(flying = false), t0)
        fb = CommandFeedbacks.result(fb, FlightAction.TAKEOFF, "In a no-fly zone", t0 + 200)
        assertEquals(FeedbackPhase.REFUSED, fb!!.phase)
        assertEquals("Refused", CommandFeedbacks.line(fb, FlightAction.TAKEOFF))
        assertTrue(CommandFeedbacks.said(fb).contains("In a no-fly zone"))
        assertTrue(CommandFeedbacks.problem(fb))
        // stays a while, then goes; never turns into anything else by itself
        assertSame(fb, CommandFeedbacks.update(fb, air, t0 + 10_000))
        assertNull(CommandFeedbacks.update(fb, air, t0 + 200 + CommandFeedbacks.SHOW_PROBLEM_MS))
    }

    @Test fun theDjiTimeoutIsNoAnswerNotARefusal() {
        val fb = CommandFeedbacks.result(CommandFeedbacks.sent(FlightAction.LAND, air, t0), FlightAction.LAND,
            "No answer from the drone. Check it before trying again.", t0 + 10_000)
        assertEquals(FeedbackPhase.NO_ANSWER, fb!!.phase)
        assertEquals("No answer", CommandFeedbacks.line(fb, FlightAction.LAND))
    }

    @Test fun noCallbackAtAllIsNoAnswer() {
        val fb = CommandFeedbacks.sent(FlightAction.LAND, air, t0)
        assertSame(fb, CommandFeedbacks.update(fb, air, t0 + CommandFeedbacks.NO_ANSWER_MS - 1))
        assertEquals(FeedbackPhase.NO_ANSWER, CommandFeedbacks.update(fb, air, t0 + CommandFeedbacks.NO_ANSWER_MS)!!.phase)
    }

    @Test fun acceptedButNeverSeenIsUnknown() {
        val fb = CommandFeedbacks.result(CommandFeedbacks.sent(FlightAction.LAND, air, t0), FlightAction.LAND, null, t0 + 100)
        val later = CommandFeedbacks.update(fb, air, t0 + 100 + CommandFeedbacks.CONFIRM_WAIT_MS)
        assertEquals(FeedbackPhase.NOT_SEEN, later!!.phase)
        assertEquals("Not seen", CommandFeedbacks.line(later, FlightAction.LAND))
    }

    @Test fun aStateThatAlreadyShowedItConfirmsNothing() {
        // stop return home sent when the state already says not going home (a race): never "confirmed"
        val fb = CommandFeedbacks.result(CommandFeedbacks.sent(FlightAction.CANCEL_RETURN_HOME, air, t0), FlightAction.CANCEL_RETURN_HOME, null, t0 + 50)
        assertEquals(FeedbackPhase.ACCEPTED, CommandFeedbacks.update(fb, air, t0 + 100)!!.phase)
    }

    @Test fun staleStateConfirmsNothing() {
        val fb = CommandFeedbacks.result(CommandFeedbacks.sent(FlightAction.RETURN_HOME, air, t0), FlightAction.RETURN_HOME, null, t0 + 50)
        assertEquals(FeedbackPhase.ACCEPTED, CommandFeedbacks.update(fb, air.copy(goingHome = true, stateFresh = false), t0 + 100)!!.phase)
    }

    @Test fun resultForAnotherCommandOrALateOneIsIgnored() {
        val fb = CommandFeedbacks.sent(FlightAction.LAND, air, t0)
        assertSame(fb, CommandFeedbacks.result(fb, FlightAction.RETURN_HOME, null, t0 + 10))
        val noAnswer = CommandFeedbacks.update(fb, air, t0 + CommandFeedbacks.NO_ANSWER_MS)
        assertSame(noAnswer, CommandFeedbacks.result(noAnswer, FlightAction.LAND, null, t0 + 20_000))
        assertNull(CommandFeedbacks.result(null, FlightAction.LAND, null, t0))
    }

    @Test fun aLineOnlyEverSitsUnderTheCommandsOwnButton() {
        val ret = CommandFeedbacks.result(CommandFeedbacks.sent(FlightAction.RETURN_HOME, air, t0), FlightAction.RETURN_HOME, null, t0 + 10)
        for (b in FlightAction.entries) if (b != FlightAction.RETURN_HOME) assertNull("a Return home line under $b", CommandFeedbacks.line(ret, b))
        // after a take-off the first button is Land: no take-off line under it
        val up = CommandFeedbacks.result(CommandFeedbacks.sent(FlightAction.TAKEOFF, air.copy(flying = false), t0), FlightAction.TAKEOFF, null, t0 + 10)
        assertNull(CommandFeedbacks.line(CommandFeedbacks.update(up, air, t0 + 20), FlightAction.LAND))
        // after Stop return home the button is Return home again: no stop line under it
        val stop = CommandFeedbacks.result(CommandFeedbacks.sent(FlightAction.CANCEL_RETURN_HOME, air.copy(goingHome = true), t0), FlightAction.CANCEL_RETURN_HOME, null, t0 + 10)
        assertEquals("Accepted", CommandFeedbacks.line(stop, FlightAction.CANCEL_RETURN_HOME))
        assertNull(CommandFeedbacks.line(CommandFeedbacks.update(stop, air, t0 + 20), FlightAction.RETURN_HOME))
    }

    @Test fun everyLineFitsTheFlightButtonAtLargeFont() {
        // 136 dp button, 95 dp for text: about 11 bold characters at 11.5 sp x 1.3
        for (ph in FeedbackPhase.entries) {
            val l = CommandFeedbacks.line(CommandFeedback(FlightAction.LAND, ph, t0, t0, false), FlightAction.LAND)!!
            assertTrue("'$l' is too long for the button", l.length <= 10)
        }
    }

    @Test fun simulatorCommandsHaveNoFlightButtonLine() {
        val sim = CommandFeedbacks.sent(FlightAction.START_SIMULATOR, air, t0)
        for (b in listOf(FlightAction.TAKEOFF, FlightAction.LAND, FlightAction.RETURN_HOME)) assertNull(CommandFeedbacks.line(sim, b))
    }

    @Test fun landConfirmedByLandingOrTheLandingCheck() {
        val fb = CommandFeedbacks.result(CommandFeedbacks.sent(FlightAction.LAND, air, t0), FlightAction.LAND, null, t0 + 50)
        assertEquals(FeedbackPhase.CONFIRMED, CommandFeedbacks.update(fb, air.copy(landing = true), t0 + 100)!!.phase)
        // waiting for the landing check, the first button is still Land: "Confirmed" under Land is right
        val waiting = CommandFeedbacks.update(fb, air.copy(landingConfirmationNeeded = true), t0 + 100)
        assertEquals(FeedbackPhase.CONFIRMED, waiting!!.phase)
        assertEquals("Confirmed", CommandFeedbacks.line(waiting, FlightAction.LAND))
    }
}
