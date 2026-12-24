package com.dronesurvey.core

/**
 * The 1-second hold in front of every flight command. A UI gate only: it decides when the screen may send a command, not
 * whether the drone did anything (that comes from the command's own callback).
 *
 * Rules (Astra pack 02, tests H01 to H05):
 * - the press must be held continuously for [holdMs] on a monotonic clock; releasing earlier sends nothing;
 * - it fires at most once per press, and then waits for the command's result before another press can start;
 * - it cancels when the eligibility key changes mid-hold (different flight state, a new connection, the action no longer
 *   allowed), on cancel() (finger left the button, app went to the background, link lost), and needs a fresh press after;
 * - an error result is shown and never retried by itself.
 */
class HoldGate(val holdMs: Long = 1000L) {
    enum class Phase { IDLE, HOLDING, PENDING, DONE, FAILED }

    var phase = Phase.IDLE; private set
    private var startMs = 0L
    private var key: Any? = null
    /** The command's error, after a failed result. */
    var error: String? = null; private set

    /** Starts a hold. Ignored while a command is waiting for its result. */
    fun press(nowMs: Long, eligibilityKey: Any?) {
        if (phase == Phase.PENDING) return
        phase = Phase.HOLDING; startMs = nowMs; key = eligibilityKey; error = null
    }

    /** 0..1 while holding, for the fill. */
    fun progress(nowMs: Long): Float = if (phase == Phase.HOLDING) ((nowMs - startMs).toFloat() / holdMs).coerceIn(0f, 1f) else if (phase == Phase.PENDING || phase == Phase.DONE) 1f else 0f

    /**
     * Call every frame while the finger is down. Returns true exactly once, at the moment the command should be sent.
     * [eligibilityKey] must be recomputed just before this call; a change cancels the hold.
     */
    fun tick(nowMs: Long, eligibilityKey: Any?): Boolean {
        if (phase != Phase.HOLDING) return false
        if (eligibilityKey != key) { cancel(); return false }
        if (nowMs - startMs < holdMs) return false
        phase = Phase.PENDING
        return true
    }

    /** The finger came up. Before the full hold that is a cancel; after it, nothing changes. */
    fun release() { if (phase == Phase.HOLDING) cancel() }

    /** Finger left the button, app paused, link lost, eligibility changed. Has no effect on a command already sent. */
    fun cancel() { if (phase == Phase.HOLDING) { phase = Phase.IDLE; key = null } }

    /** The command's callback. Null error means the drone accepted it. */
    fun result(err: String?) {
        if (phase != Phase.PENDING) return
        error = err
        phase = if (err == null) Phase.DONE else Phase.FAILED
    }
}
