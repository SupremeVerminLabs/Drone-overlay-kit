package com.dronesurvey.core

/** Where a banner warning comes from, worked out from its key. Shown on each row of the flagship warning list. */
enum class WarningSource(val label: String) {
    DRONE("Drone"),
    DJI_ZONES("DJI fly zones"),
    AIR("Air traffic and airspace"),
    WIND("Wind estimate"),
    SENSORS("Sensor check"),
    APP("This app"),
}

/** One warning in the queue: when it first showed in this stretch and where it comes from. */
data class QueuedWarning(val warning: Warning, val sinceMs: Long, val source: WarningSource)

/**
 * What the queue remembers between frames: for each warning key, when it first showed, the most serious level it has shown
 * at, and when it was last on screen. Nothing else; hidden (accepted) warnings are not in it.
 */
data class WarningQueueState(val seen: Map<String, Seen> = emptyMap()) {
    data class Seen(val sinceMs: Long, val peak: Severity, val lastMs: Long)
}

/** One frame of the queue: the rows in order, and the one warning to announce now (at most once per rise). */
data class WarningQueueStep(val state: WarningQueueState, val items: List<QueuedWarning>, val announce: Warning?)

/**
 * The warning queue (Astra pack 13, r1 section 4): the most serious first, each with its source and how long it has been
 * showing, and a single announcement when a warning appears at caution or danger or turns more serious. It only orders and
 * labels what FlightSafety, FlyZones, Traffic and the rest already decided; it adds or softens no warning and drops only an
 * old copy from before a remote switch that a current one at least as serious replaces. Nothing here touches the drone.
 */
object WarningQueue {
    /** A warning gone for less than this is the same stretch when it comes back: no new announcement, same "since". */
    const val GONE_MS = 10_000L
    /** How often a still-showing warning's last-seen time is moved on, so the state isn't new on every frame. */
    const val SEEN_STEP_MS = 1_000L

    private fun rank(s: Severity) = when (s) { Severity.DANGER -> 0; Severity.CAUTION -> 1; Severity.INFO -> 2 }

    /**
     * Most serious first; within a level, in the order given (exactly the old stable sort). [isStale] marks copies kept from
     * before a remote switch ("... (before switching)"): such a copy is dropped only when a current warning with the same key
     * is at least as serious, so an old copy never hides a current one and a more serious old one stays beside the current
     * one. Current warnings are never dropped.
     */
    fun order(ws: List<Warning>, isStale: (Warning) -> Boolean = { false }): List<Warning> {
        val liveLevel = HashMap<String, Int>()
        for (w in ws) if (!isStale(w)) liveLevel[w.key] = maxOf(liveLevel[w.key] ?: -1, w.severity.ordinal)
        return ws.filter { !isStale(it) || (liveLevel[it.key] ?: -1) < it.severity.ordinal }.sortedBy { rank(it.severity) }
    }

    fun source(key: String): WarningSource = when {
        key.startsWith("zone:") -> WarningSource.DJI_ZONES
        key in setOf("traffic", "tfr", "remoteid", "airsense") -> WarningSource.AIR
        key.startsWith("wind") -> WarningSource.WIND
        key.startsWith("sensor-") || key.startsWith("dji-diag:") -> WarningSource.SENSORS
        key in setOf("battery", "home", "gps", "link", "height", "far", "landconfirm", "sim") -> WarningSource.DRONE
        else -> WarningSource.APP
    }

    /**
     * Moves the queue on by one frame. [visible] is what the band shows (already ordered, accepted warnings left out).
     * A warning is announced when it shows at caution or danger for the first time in a stretch, or rises above the most
     * serious level it has shown at in that stretch; a drop and a rise back inside the stretch stays quiet (no flashing
     * between 20 and 21 %). When several rise at once, the most serious is announced.
     */
    fun step(state: WarningQueueState, visible: List<Warning>, nowMs: Long): WarningQueueStep {
        val out = HashMap<String, WarningQueueState.Seen>()
        val items = ArrayList<QueuedWarning>(visible.size)
        var announce: Warning? = null
        for (w in visible) {
            val prev = state.seen[w.key]?.takeIf { nowMs - it.lastMs <= GONE_MS }
            val rose = w.severity != Severity.INFO && (prev == null || w.severity.ordinal > prev.peak.ordinal)
            if (rose && (announce == null || w.severity.ordinal > announce.severity.ordinal)) announce = w
            val since = prev?.sinceMs ?: nowMs
            val peak = if (prev == null || w.severity.ordinal > prev.peak.ordinal) w.severity else prev.peak
            out[w.key] = if (prev != null && peak == prev.peak && nowMs - prev.lastMs < SEEN_STEP_MS) prev else WarningQueueState.Seen(since, peak, nowMs)
            items += QueuedWarning(w, since, source(w.key))
        }
        // gone a short while: kept, so a quick return is the same stretch
        for ((k, s) in state.seen) if (k !in out && nowMs - s.lastMs <= GONE_MS) out[k] = s
        val next = if (out == state.seen) state else WarningQueueState(out)
        return WarningQueueStep(next, items, announce)
    }

    /** "Just now", "For 3 min", "For 1 h 5 min". */
    fun age(sinceMs: Long, nowMs: Long): String {
        val min = ((nowMs - sinceMs).coerceAtLeast(0) / 60_000).toInt()
        return when {
            min < 1 -> "Just now"
            min < 60 -> "For $min min"
            else -> "For ${min / 60} h" + if (min % 60 != 0) " ${min % 60} min" else ""
        }
    }

    /** The words read out once when [w] appears or gets worse. */
    fun announcement(w: Warning): String = "${w.severity.name.lowercase().replaceFirstChar { it.uppercase() }}: ${w.text}"
}
