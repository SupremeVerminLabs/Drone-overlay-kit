package com.dronesurvey.core

/** A warning the pilot accepted: at what level, with which marks, and when it was last on screen. */
data class WarningAck(val severity: Severity, val marks: Set<String>, val lastSeenMs: Long)

/**
 * Accepted warnings. An accepted warning stays hidden until it clearly changes: it turns more serious, or a mark appears that
 * it didn't have (a new TFR, a new plane, the wind another step up). Once it has been gone for [FORGET_MS] its acceptance is
 * forgotten, so the same warning on a later flight shows again. Hiding is all this does: nothing here touches the drone.
 */
object WarningAcks {
    const val FORGET_MS = 60_000L
    /** How often a still-showing acceptance's last-seen time is moved on (so the map isn't rewritten every frame). */
    private const val SEEN_STEP_MS = 5_000L

    fun hidden(w: Warning, acks: Map<String, WarningAck>): Boolean {
        val a = acks[w.key] ?: return false
        return w.severity.ordinal <= a.severity.ordinal && a.marks.containsAll(w.marks)
    }

    fun visible(ws: List<Warning>, acks: Map<String, WarningAck>): List<Warning> = ws.filterNot { hidden(it, acks) }

    fun accept(acks: Map<String, WarningAck>, w: Warning, nowMs: Long): Map<String, WarningAck> = acks + (w.key to WarningAck(w.severity, w.marks, nowMs))

    /**
     * Moves on the last-seen time of acceptances whose warning is still current, and drops those gone for [FORGET_MS].
     * Returns the same map when nothing changed.
     */
    fun refresh(acks: Map<String, WarningAck>, current: List<Warning>, nowMs: Long): Map<String, WarningAck> {
        if (acks.isEmpty()) return acks
        val keys = current.mapTo(HashSet()) { it.key }
        var changed = false
        val out = HashMap<String, WarningAck>()
        for ((k, a) in acks) when {
            k in keys -> if (nowMs - a.lastSeenMs >= SEEN_STEP_MS) { out[k] = a.copy(lastSeenMs = nowMs); changed = true } else out[k] = a
            nowMs - a.lastSeenMs > FORGET_MS -> changed = true
            else -> out[k] = a
        }
        return if (changed) out else acks
    }

    /** Marks for a level that can rise: "wind:1".."wind:3" for 3, so a drop stays hidden and a rise shows again. */
    fun steps(name: String, level: Int): Set<String> = (1..maxOf(0, level)).mapTo(LinkedHashSet()) { "$name:$it" }
}
