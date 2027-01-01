package com.dronesurvey.core

/**
 * What happened to the last flight command the screen sent (Astra pack 13, r2a component 41 and r2d "Commands"): sent and
 * waiting, accepted by the drone, confirmed by the drone's own state, refused with a reason, no answer, or accepted but never
 * seen in the drone's state. It only describes a command already sent by the existing buttons: it sends nothing, retries
 * nothing and changes no timing (Stop landing and Stop return home stay one tap; the rest keep their 1-second hold).
 */
enum class FeedbackPhase { SENT, ACCEPTED, CONFIRMED, REFUSED, NO_ANSWER, NOT_SEEN }

data class CommandFeedback(
    val action: FlightAction,
    val phase: FeedbackPhase,
    /** When the command went out. */
    val sentMs: Long,
    /** When [phase] started. */
    val phaseMs: Long,
    /** Whether the drone's state already showed the result when it was sent (then it can't confirm anything). */
    val seenAtSend: Boolean,
    /** The drone's or the app's reason, for REFUSED. */
    val reason: String? = null,
)

/** Which place in the flight column a command's feedback shows in: the first button (Take off / Land) or the second (Return home). */
enum class FeedbackSlot { FIRST, SECOND }

object CommandFeedbacks {
    /** No callback by then: no answer. A little over the DJI link's own 10 s timeout, which normally answers first. */
    const val NO_ANSWER_MS = 12_000L
    /** Accepted but the drone's state hasn't shown it by then: not seen. */
    const val CONFIRM_WAIT_MS = 10_000L
    /** How long "Drone confirmed" stays before the button goes back to its usual line. */
    const val SHOW_CONFIRMED_MS = 4_000L
    /** How long a refusal, no answer or not seen stays. */
    const val SHOW_PROBLEM_MS = 30_000L
    /** The start of the DJI link's timeout message (drone/DjiDrone.kt NO_ANSWER): that result is "no answer", not a refusal. */
    const val NO_ANSWER_TEXT = "No answer from the drone"

    fun slot(a: FlightAction): FeedbackSlot? = when (a) {
        FlightAction.TAKEOFF, FlightAction.LAND, FlightAction.CANCEL_LANDING, FlightAction.CONFIRM_LANDING -> FeedbackSlot.FIRST
        FlightAction.RETURN_HOME, FlightAction.CANCEL_RETURN_HOME -> FeedbackSlot.SECOND
        FlightAction.START_SIMULATOR, FlightAction.STOP_SIMULATOR -> null
    }

    /** Whether the drone's own state shows [a] took effect; null when there is no current state to tell. */
    fun seen(a: FlightAction, t: Telemetry): Boolean? {
        if (!t.connected || !t.stateFresh) return null
        return when (a) {
            FlightAction.TAKEOFF -> t.flying
            FlightAction.LAND -> t.landing || t.landingConfirmationNeeded || !t.flying
            FlightAction.CONFIRM_LANDING -> !t.flying
            FlightAction.CANCEL_LANDING -> !t.landing
            // a return ends in DJI's own landing, which still counts
            FlightAction.RETURN_HOME -> t.goingHome || t.landing
            FlightAction.CANCEL_RETURN_HOME -> !t.goingHome
            FlightAction.START_SIMULATOR -> t.simulatorActive
            FlightAction.STOP_SIMULATOR -> !t.simulatorActive
        }
    }

    fun sent(a: FlightAction, t: Telemetry, nowMs: Long) = CommandFeedback(a, FeedbackPhase.SENT, nowMs, nowMs, seen(a, t) == true)

    /** The command's callback: null error is the drone accepting it. A result for another command, or a late one, is ignored. */
    fun result(fb: CommandFeedback?, a: FlightAction, err: String?, nowMs: Long): CommandFeedback? {
        if (fb == null || fb.action != a || fb.phase != FeedbackPhase.SENT) return fb
        return when {
            err == null -> fb.copy(phase = FeedbackPhase.ACCEPTED, phaseMs = nowMs)
            err.startsWith(NO_ANSWER_TEXT) -> fb.copy(phase = FeedbackPhase.NO_ANSWER, phaseMs = nowMs)
            else -> fb.copy(phase = FeedbackPhase.REFUSED, phaseMs = nowMs, reason = err)
        }
    }

    /** Moves on with time and the drone's state; null once there is nothing left to show. */
    fun update(fb: CommandFeedback?, t: Telemetry, nowMs: Long): CommandFeedback? {
        fb ?: return null
        val age = nowMs - fb.phaseMs
        return when (fb.phase) {
            FeedbackPhase.SENT -> if (nowMs - fb.sentMs >= NO_ANSWER_MS) fb.copy(phase = FeedbackPhase.NO_ANSWER, phaseMs = nowMs) else fb
            FeedbackPhase.ACCEPTED -> when {
                !fb.seenAtSend && seen(fb.action, t) == true -> fb.copy(phase = FeedbackPhase.CONFIRMED, phaseMs = nowMs)
                age >= CONFIRM_WAIT_MS -> fb.copy(phase = FeedbackPhase.NOT_SEEN, phaseMs = nowMs)
                else -> fb
            }
            FeedbackPhase.CONFIRMED -> if (age >= SHOW_CONFIRMED_MS) null else fb
            FeedbackPhase.REFUSED, FeedbackPhase.NO_ANSWER, FeedbackPhase.NOT_SEEN -> if (age >= SHOW_PROBLEM_MS) null else fb
        }
    }

    /**
     * The short line under a flight button in [slot], or null to keep its usual line ("Hold 1 s", "Tap to stop"). It names
     * the command, because the button in that place changes with the flight (after a take-off the first button is Land, after
     * a stop the second is Return home again), so a bare "confirmed" could be read as the wrong command.
     */
    fun line(fb: CommandFeedback?, slot: FeedbackSlot): String? {
        if (fb == null || slot(fb.action) != slot) return null
        val name = shortName(fb.action)
        return when (fb.phase) {
            FeedbackPhase.SENT -> "$name sent"
            FeedbackPhase.ACCEPTED -> "$name accepted"
            FeedbackPhase.CONFIRMED -> "$name confirmed"
            FeedbackPhase.REFUSED -> "$name refused"
            FeedbackPhase.NO_ANSWER -> "$name: no answer"
            FeedbackPhase.NOT_SEEN -> "$name not seen"
        }
    }

    fun shortName(a: FlightAction): String = when (a) {
        FlightAction.TAKEOFF -> "Take-off"
        FlightAction.LAND, FlightAction.CONFIRM_LANDING -> "Landing"
        FlightAction.CANCEL_LANDING, FlightAction.CANCEL_RETURN_HOME -> "Stop"
        FlightAction.RETURN_HOME -> "Return"
        FlightAction.START_SIMULATOR, FlightAction.STOP_SIMULATOR -> "Simulator"
    }

    /** The whole state for TalkBack and the flight log style: "Return home: refused, <reason>". */
    fun said(fb: CommandFeedback): String = fb.action.label + ": " + when (fb.phase) {
        FeedbackPhase.SENT -> "sent, waiting for the drone"
        FeedbackPhase.ACCEPTED -> "accepted, waiting for the drone's state"
        FeedbackPhase.CONFIRMED -> "the drone's state confirms it"
        FeedbackPhase.REFUSED -> "refused" + (fb.reason?.let { ", $it" } ?: "")
        FeedbackPhase.NO_ANSWER -> "no answer from the drone. Check it before trying again"
        FeedbackPhase.NOT_SEEN -> "accepted, but the drone's state hasn't shown it. Check the drone"
    }

    /** True for the states that say something went wrong or is unknown (drawn in the caution colour). */
    fun problem(fb: CommandFeedback): Boolean = fb.phase == FeedbackPhase.REFUSED || fb.phase == FeedbackPhase.NO_ANSWER || fb.phase == FeedbackPhase.NOT_SEEN
}
