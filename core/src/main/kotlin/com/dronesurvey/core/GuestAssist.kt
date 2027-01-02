package com.dronesurvey.core

/*
 * The second phone as its guest and the pilot see it (docs/COMPANION.md, "What the second phone shows"): who flies, what a
 * control is off for, and where one asked-for move stands. Pure rules and words, no Android. Nothing here can start, approve or
 * change a move: that stays with the pilot's hold and [AutoStickGuard].
 */

/**
 * Where one asked-for move stands. [wire] rides along on the main phone's `move_state` message as `step`; its older `state`
 * field is unchanged, so an older second phone reads what it always did. [open]: not ended yet, so no other move can be asked for.
 */
enum class MoveStep(val wire: String, val title: String, val open: Boolean) {
    REQUESTED("requested", "Requested", true),
    SHOWN("shown", "Shown to the pilot", true),
    APPROVED("approved", "Approved by the pilot", true),
    MOVING("moving", "Moving", true),
    DONE("done", "Done", false),
    REFUSED("refused", "Refused", false),
    EXPIRED("expired", "Expired", false),
    /** The pilot turned moves off, or took everything back, while it waited. */
    REVOKED("revoked", "Revoked", false),
    /** The second phone took its own request back before the pilot answered. */
    WITHDRAWN("withdrawn", "Canceled", false),
    /** It was approved, then ended early: STOP, the pilot's sticks, or a check. */
    STOPPED("stopped", "Stopped early", false),
    /** Nobody told this phone how it ended. Never shown as done and never as "nothing happened". */
    UNCONFIRMED("unconfirmed", "Not confirmed", false);

    /** Still only a question: the pilot hasn't answered, nothing moves, and it can be taken back. */
    val waiting: Boolean get() = this == REQUESTED || this == SHOWN

    /** One plain line under the title. [why] is the main phone's reason, when it gave one. */
    fun says(move: String, why: String? = null): String {
        val end = why?.trim()?.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""
        return when (this) {
            REQUESTED -> "$move. Nothing moves unless the pilot approves it."
            SHOWN -> "$move. Nothing moves unless the pilot holds to approve it."
            APPROVED -> "$move. It starts after a 5 second warning. STOP ends it."
            MOVING -> "$move. STOP ends it."
            DONE -> "$move. The pilot's app says it finished."
            REFUSED, EXPIRED, REVOKED, WITHDRAWN -> "$move didn't fly.$end"
            STOPPED -> "$move ended before it was finished.$end"
            UNCONFIRMED -> "$move: this phone doesn't know how it ended. Ask the pilot.$end"
        }
    }

    companion object {
        /** From the main phone's message; an older main phone sends only [state] (received, flying, declined). */
        fun of(step: String?, state: String?): MoveStep? = entries.firstOrNull { it.wire == step } ?: when (state) {
            "received" -> SHOWN
            "flying" -> APPROVED
            "declined" -> REFUSED
            else -> null
        }

        /** No answer to a request, or no word after its time ran out or its move ended, for this long: [UNCONFIRMED]. */
        const val ANSWER_MS = 3_000L

        /**
         * What the second phone may still claim about a move whose last word was [step]. [sinceMs]: since that word, or since the
         * main phone's automated move ended if that was later. [leftMs]: how long the request stays valid from now (negative once
         * it's over). [running]: the main phone says an automated move is on.
         */
        fun now(step: MoveStep, sinceMs: Long, leftMs: Long, running: Boolean): MoveStep = when (step) {
            REQUESTED -> if (sinceMs > ANSWER_MS) UNCONFIRMED else step
            SHOWN -> if (leftMs < -ANSWER_MS) UNCONFIRMED else step
            APPROVED, MOVING -> if (!running && sinceMs > ANSWER_MS) UNCONFIRMED else step
            else -> step
        }
    }
}

/**
 * The main phone's one place for an asked-for move. One request at a time, never a queue: another one is refused while one
 * waits. An id counts once: a repeat of it, whenever it arrives (also after the link dropped and came back), is never put to the
 * pilot again. What waits ends on its own after [CoPilot.REQUEST_TTL_MS], counted from when it was sent.
 */
class MoveDesk {
    class Waiting(val request: MoveRequest, val atMs: Long) {
        fun leftMs(nowMs: Long): Long = CoPilot.REQUEST_TTL_MS - (nowMs - atMs)
    }

    sealed class Answer {
        data class Shown(val leftMs: Long) : Answer()
        /** Seen before: nothing new for the pilot, and nothing to say. */
        object Repeat : Answer()
        data class Refused(val step: MoveStep, val why: String) : Answer()
    }

    var waiting: Waiting? = null
        private set
    private val seen = ArrayDeque<String>()

    /** A request arrived. [ageMs]: how long it was on its way, when known. [block]: why no move can be asked for now ([GuestAssist.block]). */
    fun offer(r: MoveRequest, nowMs: Long, ageMs: Long?, block: String?): Answer {
        waiting?.let { if (it.request.id == r.id) return Answer.Shown(it.leftMs(nowMs)) }
        if (r.id in seen) return Answer.Repeat
        seen.addLast(r.id)
        while (seen.size > KEEP) seen.removeFirst()
        val w = Waiting(r, nowMs - (ageMs ?: 0L).coerceAtLeast(0L))
        val why = block ?: CoPilot.problem(r)
        return when {
            why != null -> Answer.Refused(MoveStep.REFUSED, why)
            waiting != null -> Answer.Refused(MoveStep.REFUSED, "The pilot still has your last request.")
            w.leftMs(nowMs) <= 0 -> Answer.Refused(MoveStep.EXPIRED, "It arrived too late.")
            else -> { waiting = w; Answer.Shown(w.leftMs(nowMs)) }
        }
    }

    /** The waiting request if its time is up; it no longer waits after this. */
    fun expire(nowMs: Long): MoveRequest? = waiting?.takeIf { it.leftMs(nowMs) <= 0 }?.also { waiting = null }?.request

    /** Ends the waiting request, whatever the reason (approved, declined, revoked, link lost). [id]: only if it is this one. */
    fun clear(id: String? = null): MoveRequest? = waiting?.takeIf { id == null || it.request.id == id }?.also { waiting = null }?.request

    private companion object { const val KEEP = 100 }
}

/** Follows one approved move on the main phone, from the pilot's hold to its end, for the second phone's words. Only reads the guard. */
class MoveFollow(val id: String) {
    var step = MoveStep.APPROVED
        private set
    private var engaged = false
    /** Seen being canceled: it can't be called done any more, even if the lockout was already cleared. */
    private var cut = false

    /** The new step, or null while nothing changed. [running]: the guard is still running this move. */
    fun next(auth: Authority, running: Boolean): MoveStep? {
        if (!step.open) return null
        if (auth.motionCapable) engaged = true
        if (auth == Authority.CANCELING) cut = true
        val s = when {
            auth == Authority.UNKNOWN -> MoveStep.UNCONFIRMED
            auth == Authority.LOCKED || auth == Authority.LAND_FIRST -> MoveStep.STOPPED
            running -> if (auth == Authority.TRACK || auth == Authority.BRAKE || auth == Authority.RELEASE) MoveStep.MOVING else step
            auth == Authority.ARRIVED || auth == Authority.CAPTURED -> MoveStep.DONE
            // disarmed after the sticks were on: only an arrival gets there without a lockout. Before that: canceled in the warning
            auth == Authority.DISARMED || auth == Authority.ARMED || auth == Authority.OFF -> if (engaged && !cut) MoveStep.DONE else MoveStep.STOPPED
            else -> step
        }
        if (s == step) return null
        step = s
        return s
    }
}

object GuestAssist {
    /** The newest picture older than this isn't live. */
    const val PICTURE_STALE_MS = 3_000L
    /** No flight numbers for this long: what the drone does now isn't known. */
    const val NUMBERS_STALE_MS = 3_000L

    /** Why no move can be asked for now, or null. Both phones ask this; the main phone's answer counts. [running]: its automated move. */
    fun block(allowed: Boolean, running: String?, t: Telemetry): String? = when {
        !allowed -> "The pilot hasn't turned on moves from the second phone."
        !t.connected || !t.stateFresh -> "The main phone has no live drone."
        !t.flying -> "The drone isn't flying."
        t.goingHome -> "The drone is returning home."
        t.landing -> "The drone is landing."
        running != null -> "The main phone is already flying a move: $running."
        t.position?.valid != true || t.heightM?.isFinite() != true || t.aircraftYawDeg?.isFinite() != true -> "The drone's position, height or heading isn't known."
        else -> null
    }

    /** [block] on the second phone, which also needs fresh numbers and a live picture: nobody should suggest a move from an old one. */
    fun guestBlock(allowed: Boolean, running: String?, t: Telemetry, numbersAgeMs: Long?, pictureAgeMs: Long?): String? = when {
        numbersAgeMs == null || numbersAgeMs > NUMBERS_STALE_MS -> "No fresh flight numbers from the main phone."
        else -> block(allowed, running, t) ?: when {
            pictureAgeMs == null -> "No picture from the drone yet."
            pictureAgeMs > PICTURE_STALE_MS -> "The picture is ${pictureAgeMs / 1000} s old. Wait for a live one."
            else -> null
        }
    }

    /** Who flies, in one line for the second phone. [sticksLive]: the pilot handed this phone the sticks and they're live. */
    fun whoFlies(running: String?, sticksLive: Boolean, numbersAgeMs: Long?): String = when {
        sticksLive -> "You're flying. The pilot's own sticks win."
        numbersAgeMs == null || numbersAgeMs > NUMBERS_STALE_MS -> "The pilot has control. No fresh word on what the drone is doing."
        running != null -> "The pilot's app is flying: $running"
        else -> "The pilot flies. This phone can't."
    }

    /** Why the second phone's camera controls are off, or only suggestions, or null when they work. */
    fun cameraWhy(mode: CompanionMode, holder: CameraHolder): String? = when {
        !mode.camera -> "The pilot has this phone on View only."
        holder != CameraHolder.SECOND -> "The pilot has the camera. Taps only suggest."
        !mode.shutter -> "Photo and video stay with the pilot."
        else -> null
    }

    /** What the joined phone may do now, for the pilot: the most it can do comes first. */
    fun role(mode: CompanionMode, holder: CameraHolder, moves: Boolean, sticks: Boolean, sticksLive: Boolean): String {
        if (sticksLive) return "Has the sticks"
        val can = listOfNotNull("camera".takeIf { mode.camera && holder != CameraHolder.SECOND }, "moves".takeIf { moves }, "sticks".takeIf { sticks })
        val ask = if (can.isEmpty()) null else "can ask for " + can.joinToString(", ")
        return if (holder == CameraHolder.SECOND) "Has the camera" + (ask?.let { ", $it" } ?: "") else ask?.replaceFirstChar { it.uppercase() } ?: "Watching only"
    }

    /** Which way [d] is, in the drone's own frame: never the camera's or the second phone's. */
    fun frame(d: MoveDir): String = when (d) {
        MoveDir.FORWARD -> "The way the drone's nose points"
        MoveDir.BACK -> "Straight back from the drone's nose"
        MoveDir.LEFT -> "To the drone's own left, nose stays put"
        MoveDir.RIGHT -> "To the drone's own right, nose stays put"
        MoveDir.UP -> "Straight up"
        MoveDir.DOWN -> "Straight down"
        MoveDir.TURN_LEFT -> "Turns on the spot, nose goes left"
        MoveDir.TURN_RIGHT -> "Turns on the spot, nose goes right"
    }
}
