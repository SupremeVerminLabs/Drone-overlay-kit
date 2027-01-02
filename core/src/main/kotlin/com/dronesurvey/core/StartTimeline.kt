package com.dronesurvey.core

/**
 * The Start mission timeline (Q23 PR 1, Q24): what the hold, the app and the drone actually did during each start attempt,
 * time-stamped, kept on the phone. It records; it never decides anything about flying. [MissionStartup] reads it to say
 * where the start stands, and the Start mission card shows it, so a start that doesn't happen always says why.
 *
 * Why it exists: on Vermin's real Mavic Air 2 (Jan 2 2027) the hold filled and reset with no countdown, command or message.
 * The cause was a refusal shown only as a short pop-up (PR 301). This keeps every step visible instead.
 */

/** Why a hold on Start ended before it fired. */
enum class HoldCancel(val text: String) {
    RELEASED_EARLY("Finger lifted before 1 s"),
    SLID_OFF("Finger slid off the bar"),
    TOUCH_LOST("The touch was lost"),
    NOT_ALLOWED("A check changed during the hold, so Start turned off"),
    APP_PAUSED("The app left the screen"),
    CLOSED("The card closed"),
}

/** What a hold bar reports, for the timeline. */
sealed class HoldEvent {
    data object Started : HoldEvent()
    /** Held for the full time: the start request follows at once. */
    data object Completed : HoldEvent()
    data class Cancelled(val why: HoldCancel) : HoldEvent()
}

/** The one-tap run's phase, as the runner has it (app QuickView.Phase, mirrored here so core can reason about it). */
enum class RunPhase { IDLE, TAKING_OFF, GETTING_READY, FLYING, DONE, STOPPED }

/** DJI's answer to the take-off command of one attempt. */
enum class TakeoffAnswer { NOT_SENT, WAITING, ACCEPTED, REFUSED, NO_ANSWER }

/** One line of the timeline. [atMs] is the monotonic clock, [wallMs] the wall clock (shown as a time of day, never exported). */
data class StartEntry(val atMs: Long, val wallMs: Long, val attempt: Int, val text: String)

/** What the app state showed at one moment: only things the app observed, never what it hoped. */
data class StartObservation(
    val phase: RunPhase,
    val auth: Authority,
    /** Seconds left in the automated sticks' warning, or null outside it. */
    val countdownSec: Int? = null,
    /** The automated run under way is the one-tap mission's approach to the first point. */
    val approach: Boolean = false,
    val flying: Boolean = false,
    val hovering: Boolean = false,
    val connected: Boolean = false,
    /** Why arming can't happen now (the runner waits for this to clear after take-off). */
    val armBlock: String? = null,
    /** Why the automated sticks locked or faulted. */
    val reason: String? = null,
    /** The last error the drone or the app reported for automated sticks (the virtual-stick answers among them). */
    val message: String? = null,
    /** When a read-back last showed virtual sticks off, same clock as the observation, or null. */
    val offVerifiedAtMs: Long? = null,
    /** The runner's line (why it stopped). */
    val line: String? = null,
)

/** One press of Start mission that reached the runner, and what came of it. */
data class StartAttempt(
    val number: Int,
    val requestAtMs: Long,
    val requestWallMs: Long,
    /** Refused before anything was sent to the drone: why. */
    val refused: String? = null,
    val takeoff: TakeoffAnswer = TakeoffAnswer.NOT_SENT,
    val takeoffSentAtMs: Long? = null,
    val takeoffError: String? = null,
    /** The automated sticks' 5-second warning was seen, and the seconds left at the last look. */
    val countdownSeen: Boolean = false,
    val countdownLeft: Int? = null,
    /** Virtual sticks were asked on (the guard went to Enabling). A request, never proof. */
    val controlRequestedAtMs: Long? = null,
    /** The drone confirmed virtual sticks on: its answer plus a read-back (the guard reached Neutral or later). */
    val controlConfirmedAtMs: Long? = null,
    /** The last error the drone or app gave for automated sticks during this attempt. */
    val sdkError: String? = null,
    /** What held the start after take-off (the arming checks), while it held. */
    val waitingFor: String? = null,
    val endedAtMs: Long? = null,
    val endedDone: Boolean = false,
    val endWhy: String? = null,
    /** Ended by the pilot's own action (STOP, a stick, pause, return home), not a fault. */
    val endByPilot: Boolean = false,
    /** A read-back showed virtual sticks off at or after the end. */
    val offConfirmedAtMs: Long? = null,
) {
    val ended: Boolean get() = refused != null || endedAtMs != null
}

/** The last hold, for the diagnostic's first line. */
data class HoldRecord(val atMs: Long, val wallMs: Long, val event: HoldEvent)

/**
 * Keeps the timeline. Called on one thread (the app's main thread). Bounded: the newest [maxEntries] lines; attempts are
 * numbered from 1 for the life of the app.
 */
class StartRecorder(private val maxEntries: Int = 400) {
    private val lines = ArrayDeque<StartEntry>()
    val entries: List<StartEntry> get() = lines.toList()
    var attempt: StartAttempt? = null; private set
    var lastHold: HoldRecord? = null; private set
    var lastObservation: StartObservation? = null; private set
    private var count = 0
    /** Goes up with every line added, so a screen can tell the timeline changed without comparing it. */
    var version = 0; private set

    private fun add(atMs: Long, wallMs: Long, text: String) {
        version++
        lines.addLast(StartEntry(atMs, wallMs, attempt?.number ?: 0, text))
        while (lines.size > maxEntries) lines.removeFirst()
    }

    fun hold(atMs: Long, wallMs: Long, e: HoldEvent) {
        lastHold = HoldRecord(atMs, wallMs, e)
        add(atMs, wallMs, when (e) {
            HoldEvent.Started -> "Hold started"
            HoldEvent.Completed -> "Hold accepted (held 1 s)"
            is HoldEvent.Cancelled -> "Hold cancelled: ${e.why.text}. Nothing sent."
        })
    }

    /** The runner received a start request: a new attempt begins. */
    fun request(atMs: Long, wallMs: Long) {
        count++
        attempt = StartAttempt(count, atMs, wallMs)
        lastObservation = null
        add(atMs, wallMs, "Start request received (attempt $count)")
    }

    /** Refused before anything was sent to the drone. */
    fun refused(atMs: Long, wallMs: Long, why: String) {
        val a = attempt ?: return
        attempt = a.copy(refused = why)
        add(atMs, wallMs, "Refused before anything was sent: $why")
    }

    fun note(atMs: Long, wallMs: Long, text: String) = add(atMs, wallMs, text)

    fun takeoffSent(atMs: Long, wallMs: Long) {
        val a = attempt ?: return
        attempt = a.copy(takeoff = TakeoffAnswer.WAITING, takeoffSentAtMs = atMs)
        add(atMs, wallMs, "Take-off sent to DJI")
    }

    fun takeoffAnswer(atMs: Long, wallMs: Long, error: String?) {
        val a = attempt ?: return
        attempt = a.copy(takeoff = if (error == null) TakeoffAnswer.ACCEPTED else TakeoffAnswer.REFUSED, takeoffError = error)
        add(atMs, wallMs, if (error == null) "DJI accepted the take-off" else "DJI refused the take-off: $error")
    }

    fun takeoffNoAnswer(atMs: Long, wallMs: Long, waitedMs: Long) {
        val a = attempt ?: return
        if (a.takeoff != TakeoffAnswer.WAITING) return
        attempt = a.copy(takeoff = TakeoffAnswer.NO_ANSWER)
        add(atMs, wallMs, "No answer from DJI to the take-off in ${waitedMs / 1000} s; watching whether the drone lifts off")
    }

    /** The run ended: [done] all spots flown, else why it stopped, and whether the pilot's own action ended it. */
    fun ended(atMs: Long, wallMs: Long, done: Boolean, why: String?, byPilot: Boolean) {
        val a = attempt ?: return
        if (a.ended) return
        attempt = a.copy(endedAtMs = atMs, endedDone = done, endWhy = why, endByPilot = byPilot)
        add(atMs, wallMs, if (done) "Mission completed${why?.let { ": $it" } ?: ""}" else "Stopped${if (byPilot) " by the pilot" else ""}: ${why ?: "no reason given"}")
    }

    /**
     * One look at the app's state. Adds a line only when something changed, so calling it every tick is fine. Lines are kept
     * while an attempt is open and for a minute after it ends (to catch the virtual sticks' read-back off).
     */
    fun observe(atMs: Long, wallMs: Long, o: StartObservation) {
        val a0 = attempt ?: return
        if (a0.refused != null) return
        if (a0.endedAtMs != null && atMs - a0.endedAtMs > WATCH_AFTER_END_MS) return
        val p = lastObservation
        var a = a0
        if (p == null || p.phase != o.phase) add(atMs, wallMs, "Phase: ${phaseText(o.phase)}")
        if (p == null || p.connected != o.connected) if (!o.connected || p != null) add(atMs, wallMs, if (o.connected) "Drone connected" else "Drone disconnected")
        if (p != null && p.flying != o.flying) add(atMs, wallMs, if (o.flying) "Lift-off seen in telemetry" else "Drone on the ground (telemetry)")
        if (p != null && !p.hovering && o.hovering && (o.phase == RunPhase.TAKING_OFF || o.phase == RunPhase.GETTING_READY)) add(atMs, wallMs, "Hover seen in telemetry")
        if (p == null || p.auth != o.auth) {
            add(atMs, wallMs, "Automated sticks: ${o.auth.label}" + (o.reason?.takeIf { o.auth.latched || o.auth == Authority.OFF }?.let { " ($it)" } ?: ""))
            if (o.auth == Authority.ENABLING && a.controlRequestedAtMs == null) a = a.copy(controlRequestedAtMs = atMs)
            if (o.auth in CONFIRMED && a.controlConfirmedAtMs == null) {
                a = a.copy(controlConfirmedAtMs = atMs, controlRequestedAtMs = a.controlRequestedAtMs ?: atMs)
                add(atMs, wallMs, "Virtual sticks confirmed on by the drone's answer and a read-back")
            }
        }
        if (o.countdownSec != null) {
            if (!a.countdownSeen) add(atMs, wallMs, "Countdown started: ${o.countdownSec} s, nothing sent during it")
            a = a.copy(countdownSeen = true, countdownLeft = o.countdownSec)
        } else if (a.countdownLeft != null) a = a.copy(countdownLeft = null)
        if (o.phase == RunPhase.GETTING_READY && o.armBlock != p?.armBlock) {
            if (o.armBlock != null) add(atMs, wallMs, "Waiting for: ${o.armBlock}") else if (p?.armBlock != null) add(atMs, wallMs, "Arming checks passed")
        }
        a = a.copy(waitingFor = o.armBlock.takeIf { o.phase == RunPhase.GETTING_READY })
        if (o.message != null && o.message != p?.message) { add(atMs, wallMs, "Drone or app said: ${o.message}"); a = a.copy(sdkError = o.message) }
        if (o.reason != null && o.reason != p?.reason && o.auth.latched) a = a.copy(sdkError = a.sdkError ?: o.reason)
        val end = a.endedAtMs
        if (end != null && a.offConfirmedAtMs == null && a.controlRequestedAtMs != null && o.offVerifiedAtMs != null && o.offVerifiedAtMs >= end) {
            a = a.copy(offConfirmedAtMs = o.offVerifiedAtMs)
            add(atMs, wallMs, "Read-back: virtual sticks off")
        }
        attempt = a
        lastObservation = o
    }

    /**
     * The timeline as text to copy or send. Redacted: times are seconds since each attempt's request (no date or time of day),
     * and anything shaped like a coordinate is removed. Nothing in it goes online by itself: it is only handed to the pilot.
     */
    fun export(redact: Boolean = true): String {
        val sb = StringBuilder(if (redact) "DroneSurvey start timeline (redacted)\n" else "DroneSurvey start timeline\n")
        var base = lines.firstOrNull()?.atMs ?: 0L
        var at = -1
        for (e in lines) {
            if (e.attempt != at) { at = e.attempt; base = e.atMs; sb.append(if (at == 0) "-- before any start request\n" else "-- attempt $at\n") }
            val rel = (e.atMs - base) / 100 / 10.0
            sb.append("t+").append(rel).append(" s  ").append(if (redact) redactText(e.text) else e.text).append('\n')
        }
        return sb.toString()
    }

    companion object {
        const val WATCH_AFTER_END_MS = 60_000L
        private val CONFIRMED = setOf(Authority.NEUTRAL, Authority.TRACK, Authority.BRAKE, Authority.ARRIVED, Authority.CAPTURED)
        private val COORD = Regex("""-?\d{1,3}\.\d{4,}""")

        /** Drops coordinates (a decimal with four or more places) from a line. */
        fun redactText(s: String): String = COORD.replace(s, "[redacted]")

        fun phaseText(p: RunPhase): String = when (p) {
            RunPhase.IDLE -> "idle"
            RunPhase.TAKING_OFF -> "taking off"
            RunPhase.GETTING_READY -> "getting ready"
            RunPhase.FLYING -> "automated run"
            RunPhase.DONE -> "done"
            RunPhase.STOPPED -> "stopped"
        }
    }
}
