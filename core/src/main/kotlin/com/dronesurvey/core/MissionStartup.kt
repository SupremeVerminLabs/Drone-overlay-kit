package com.dronesurvey.core

/**
 * One authoritative startup state for a mission start (Q23 PR 1), shared by every screen that shows where a start stands.
 *
 * It is worked out only from what the app actually requested ([StartAttempt]), what DJI answered (take-off answer, the
 * virtual-stick answer and read-back, seen as the guard's state) and what telemetry shows ([StartObservation]). Two rules:
 * - a route session existing is never "executing": with nothing automated on, the pilot is flying it by the guide;
 * - a request for virtual sticks is never "control confirmed": that needs the drone's answer plus a read-back (the guard only
 *   reaches Neutral after both).
 * "You have the sticks" is said only when the evidence supports it: virtual sticks were never asked on in this attempt, or a
 * read-back showed them off after it ended.
 */
enum class StartupState(val label: String) {
    MISSION_LOADED("Mission loaded"),
    MANUAL_GUIDANCE("Manual guidance"),
    CHECKING_READINESS("Checking readiness"),
    BLOCKED("Blocked"),
    READY("Ready"),
    TAKING_OFF("Taking off"),
    STABILIZING("Stabilizing"),
    REQUESTING_CONTROL("Requesting control"),
    CONTROL_CONFIRMED("Control confirmed"),
    APPROACHING_FIRST_POINT("Approaching first point"),
    EXECUTING_MISSION("Executing mission"),
    STOPPING("Stopping"),
    PILOT_CONTROL("Pilot control"),
    COMPLETED("Completed"),
    FAILED("Failed"),
}

/** Everything the state is worked out from. */
data class StartupFacts(
    val missionOpen: Boolean,
    /** The mission's route session exists (a guided route). Never enough on its own to say anything automated is flying. */
    val routeRunning: Boolean = false,
    /** The Start mission card is open. */
    val cardOpen: Boolean = false,
    /** The first reason the card's Start is off, or null. */
    val cardBlocker: String? = null,
    val observation: StartObservation? = null,
    val attempt: StartAttempt? = null,
    /** The last hold on Start, if it was cancelled after the last attempt began. */
    val lastHold: HoldRecord? = null,
)

/**
 * Where the start stands. [pilotHasSticks]: true only with evidence that nothing automated holds the sticks, false while the
 * drone confirmed virtual sticks on, null when it isn't known (asked on, not yet confirmed off).
 */
data class StartupStatus(val state: StartupState, val detail: String, val pilotHasSticks: Boolean?)

/** The persistent start diagnostic (Vermin, Jan 2 2027): seven lines and a short explanation. */
data class StartDiagnostic(
    val status: StartupStatus?,
    val hold: String,
    val blocker: String?,
    val request: String,
    val countdown: String,
    val sdk: String,
    val authority: String,
    val execution: String,
    /** A short explanation when the last attempt didn't start or ended without finishing; null otherwise. */
    val explanation: String?,
)

object MissionStartup {
    const val NOTHING_SENT = "Nothing was sent to the drone."
    const val SEE_PAUSE = "If the sticks don't respond, press the remote's pause button."

    /**
     * Whether a run's end [why] was the pilot's own doing (STOP, a stick, pause, return home, the mode switch, arming or turning
     * automation off themselves), as opposed to a fault or a check. A quiet link is never counted as the pilot's.
     */
    fun byPilot(why: String?): Boolean = why != null && PILOT_ENDS.any { why.startsWith(it) }

    private val PILOT_ENDS = listOf("You pressed ", "You moved ", "Stopped. You're flying.", "You armed automated sticks yourself.", "Automated sticks were turned off.")

    fun derive(f: StartupFacts): StartupStatus? {
        val a = f.attempt
        val o = f.observation
        val phase = o?.phase ?: RunPhase.IDLE
        // a hold cancelled after the last attempt: that's the latest thing the pilot did
        val cancel = cancelledSince(f)
        if (a == null || a.refused != null || phase == RunPhase.IDLE || cancel != null) {
            if (!f.missionOpen) return null
            val autoOn = o?.auth?.motionCapable == true
            return when {
                f.routeRunning && !autoOn -> StartupStatus(StartupState.MANUAL_GUIDANCE, "The route is running and nothing automated is on: you fly it by the guide.", true)
                f.cardBlocker != null -> StartupStatus(StartupState.BLOCKED, f.cardBlocker, true)
                a?.refused != null && cancel == null -> StartupStatus(StartupState.BLOCKED, a.refused, true)
                f.cardOpen -> StartupStatus(StartupState.READY, "Every check on the card passes. Hold Start to begin.", true)
                else -> StartupStatus(StartupState.MISSION_LOADED, "Open Start mission to check it.", true)
            }
        }
        val o2 = o ?: StartObservation(RunPhase.IDLE, Authority.OFF)
        val confirmedNow = o2.auth in CONFIRMED_NOW
        return when (phase) {
            RunPhase.TAKING_OFF -> when {
                a.takeoff == TakeoffAnswer.REFUSED -> StartupStatus(StartupState.FAILED, "DJI refused the take-off: ${a.takeoffError}", sticks(a))
                o2.flying -> StartupStatus(StartupState.STABILIZING, "Lifted off. Waiting for a steady hover.", sticks(a))
                a.takeoff == TakeoffAnswer.ACCEPTED -> StartupStatus(StartupState.TAKING_OFF, "DJI accepted the take-off. Waiting for lift-off.", sticks(a))
                a.takeoff == TakeoffAnswer.NO_ANSWER -> StartupStatus(StartupState.TAKING_OFF, "DJI hasn't answered the take-off. Watching for lift-off.", sticks(a))
                else -> StartupStatus(StartupState.TAKING_OFF, "Take-off sent. Waiting for DJI's answer.", sticks(a))
            }
            RunPhase.GETTING_READY -> when {
                !o2.hovering -> StartupStatus(StartupState.STABILIZING, "Waiting for a steady hover.", sticks(a))
                o2.armBlock != null -> StartupStatus(StartupState.CHECKING_READINESS, o2.armBlock, sticks(a))
                else -> StartupStatus(StartupState.READY, "Checks passed. Starting.", sticks(a))
            }
            RunPhase.FLYING -> when (o2.auth) {
                Authority.ARMED -> StartupStatus(StartupState.READY, "Armed. Nothing sent yet.", true.takeIf { a.controlRequestedAtMs == null })
                Authority.WARN -> StartupStatus(StartupState.READY, "Countdown: ${o2.countdownSec ?: 0} s. Nothing sent yet.", sticks(a))
                Authority.ENABLING -> StartupStatus(StartupState.REQUESTING_CONTROL, "Virtual sticks asked on. Waiting for the drone's answer and a read-back.", null)
                Authority.NEUTRAL -> StartupStatus(StartupState.CONTROL_CONFIRMED, "The drone confirmed virtual sticks on. STOP or any stick hands back.", false)
                Authority.TRACK, Authority.BRAKE ->
                    if (o2.approach) StartupStatus(StartupState.APPROACHING_FIRST_POINT, "Flying to the first point.", false)
                    else StartupStatus(StartupState.EXECUTING_MISSION, "Flying the mission.", false)
                Authority.ARRIVED, Authority.CAPTURED ->
                    StartupStatus(StartupState.EXECUTING_MISSION, if (o2.approach) "At the first point." else "At a spot. The next leg follows by itself.", sticks(a))
                else -> StartupStatus(StartupState.STOPPING, o2.reason ?: "The automated run is ending.", sticks(a))
            }
            RunPhase.DONE -> StartupStatus(StartupState.COMPLETED, a.endWhy ?: "Every spot is done.", sticks(a))
            RunPhase.STOPPED, RunPhase.IDLE -> {
                val why = a.endWhy ?: o2.line ?: "Stopped."
                val has = sticks(a)
                when {
                    a.endedDone -> StartupStatus(StartupState.COMPLETED, why, has)
                    // asked on and not yet shown off: the stop isn't finished as far as the app can tell
                    has == null || confirmedNow -> StartupStatus(StartupState.STOPPING, "$why Virtual sticks aren't confirmed off yet.", null)
                    a.endByPilot -> StartupStatus(StartupState.PILOT_CONTROL, why, true)
                    else -> StartupStatus(StartupState.FAILED, why, true)
                }
            }
        }
    }

    /**
     * Whether the pilot has the sticks for this attempt, from evidence: true if virtual sticks were never asked on, or a read-back
     * showed them off after it ended; false while the drone confirmed them on and nothing ended; null when unknown.
     */
    fun sticks(a: StartAttempt?): Boolean? = when {
        a == null || a.controlRequestedAtMs == null -> true
        a.offConfirmedAtMs != null -> true
        a.endedAtMs == null && a.controlConfirmedAtMs != null -> false
        else -> null
    }

    /** What the card's diagnostic shows. [clock] writes a time of day for the monotonic/wall pair of an entry. */
    fun diagnostic(f: StartupFacts, clock: (wallMs: Long) -> String): StartDiagnostic {
        val status = derive(f)
        val a = f.attempt
        val o = f.observation
        val h = f.lastHold
        val hold = when (val e = h?.event) {
            null -> "No hold yet"
            HoldEvent.Started -> "Holding (${clock(h.wallMs)})"
            HoldEvent.Completed -> "Accepted at ${clock(h.wallMs)}"
            is HoldEvent.Cancelled -> "Cancelled at ${clock(h.wallMs)}: ${e.why.text}"
        }
        val blocker = f.cardBlocker ?: a?.refused ?: a?.waitingFor?.takeIf { !a.ended }
        val request = if (a == null) "None yet" else "Received at ${clock(a.requestWallMs)} (attempt ${a.number})" + (a.refused?.let { ", refused" } ?: "")
        val countdown = when {
            a == null || a.refused != null -> "Not started"
            a.countdownLeft != null -> "${a.countdownLeft} s left, nothing sent during it"
            a.countdownSeen -> "Finished"
            a.ended -> "Didn't run"
            else -> "Not started yet"
        }
        val takeoff = when (a?.takeoff) {
            null, TakeoffAnswer.NOT_SENT -> if (a == null || a.refused != null) "No command sent" else "No take-off sent (the drone was flying)"
            TakeoffAnswer.WAITING -> "Take-off sent, waiting for DJI's answer"
            TakeoffAnswer.ACCEPTED -> "DJI accepted the take-off"
            TakeoffAnswer.REFUSED -> "DJI refused the take-off: ${a.takeoffError}"
            TakeoffAnswer.NO_ANSWER -> "DJI didn't answer the take-off"
        }
        val sdk = takeoff + (a?.sdkError?.let { ". Sticks: $it" } ?: "")
        val authority = when {
            o == null -> "Automated sticks: not watched yet"
            a?.controlConfirmedAtMs != null && a.endedAtMs == null -> "Automated sticks: ${o.auth.label}, confirmed on by the drone"
            a?.controlRequestedAtMs != null && a.offConfirmedAtMs != null -> "Automated sticks: ${o.auth.label}, read back off"
            a?.controlRequestedAtMs != null -> "Automated sticks: ${o.auth.label}, asked on, not confirmed off"
            else -> "Automated sticks: ${o.auth.label}, never asked on"
        }
        val execution = status?.let { "${it.state.label}: ${it.detail}" } ?: "No mission open"
        return StartDiagnostic(status, hold, blocker, request, countdown, sdk, authority, execution, explain(f, status))
    }

    /** A short explanation for an unsuccessful attempt or a cancelled hold; null while it's going or it went fine. */
    fun explain(f: StartupFacts, status: StartupStatus? = derive(f)): String? {
        val a = f.attempt
        cancelledSince(f)?.let { return "The hold was cancelled: ${it.why.text}. $NOTHING_SENT" }
        if (a == null) return null
        a.refused?.let { return "It didn't start: $it $NOTHING_SENT".replace("  ", " ") }
        if (status == null) return null
        val control = when (sticks(a)) {
            true -> if (a.controlRequestedAtMs == null) "Virtual sticks were never turned on, so you have the sticks." else "Virtual sticks read back off, so you have the sticks."
            false -> "Virtual sticks are on."
            null -> "Virtual sticks were asked on and aren't confirmed off yet. $SEE_PAUSE"
        }
        return when (status.state) {
            StartupState.FAILED, StartupState.PILOT_CONTROL, StartupState.STOPPING -> {
                val why = when {
                    a.takeoff == TakeoffAnswer.REFUSED -> "DJI refused the take-off: ${a.takeoffError}."
                    a.takeoff == TakeoffAnswer.NO_ANSWER && a.endedAtMs != null && f.observation?.flying != true -> "DJI didn't answer the take-off and the drone didn't lift off."
                    else -> a.endWhy ?: status.detail
                }
                "$why $control".replace("..", ".")
            }
            else -> null
        }
    }

    /** A hold cancelled after the last attempt ended (or with none yet): the latest thing the pilot did on the card. */
    private fun cancelledSince(f: StartupFacts): HoldEvent.Cancelled? {
        val h = f.lastHold ?: return null
        val e = h.event as? HoldEvent.Cancelled ?: return null
        val a = f.attempt ?: return e
        return e.takeIf { a.ended && h.atMs >= a.requestAtMs }
    }

    private val CONFIRMED_NOW = setOf(Authority.ENABLING, Authority.NEUTRAL, Authority.TRACK, Authority.BRAKE, Authority.RELEASE, Authority.CANCELING)
}
