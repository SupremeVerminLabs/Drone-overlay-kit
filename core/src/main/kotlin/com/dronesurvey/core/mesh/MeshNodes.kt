package com.dronesurvey.core.mesh

import com.dronesurvey.core.LatLon

/** One node with a position, for the map and the list. [fixAtMs] is when the fix was taken (or heard), phone clock. */
data class MeshNode(val num: Long, val name: String, val position: LatLon, val fixAtMs: Long) {
    fun ageMs(nowMs: Long): Long = (nowMs - fixAtMs).coerceAtLeast(0)
    /** Old fixes stay on the map, muted, with their age (pack 03 O). */
    fun stale(nowMs: Long): Boolean = ageMs(nowMs) > MeshBook.STALE_MS
}

/**
 * The nodes this radio has told us about, kept by node number. Fix age goes by the fix's own time when the radio gives one,
 * else by when the phone heard it; Bluetooth dropping doesn't reset or refresh it (pack 03 O).
 */
class MeshBook {
    companion object {
        const val STALE_MS = 15 * 60_000L
        /** A fix time further ahead than this is a wrong clock on the node: use when it was heard instead. */
        private const val FUTURE_SLACK_MS = 2 * 60_000L

        fun ageText(ms: Long): String = when {
            ms < 60_000 -> "now"
            ms < 3_600_000 -> "${ms / 60_000} min"
            ms < 86_400_000 -> "${ms / 3_600_000} h"
            else -> "${ms / 86_400_000} d"
        }
    }

    private val names = HashMap<Long, String>()
    private val nodes = HashMap<Long, MeshNode>()
    var myNodeNum: Long? = null

    fun all(): List<MeshNode> = nodes.values.filter { it.num != myNodeNum }.sortedByDescending { it.fixAtMs }

    private fun fixTime(timeS: Long?, fallbackMs: Long, nowMs: Long): Long {
        val t = timeS?.times(1000) ?: return fallbackMs
        return if (t > nowMs + FUTURE_SLACK_MS) fallbackMs else t
    }

    private fun label(num: Long) = names[num] ?: "!" + num.toString(16).padStart(8, '0')

    /** From the radio's node list on connect. */
    fun onNodeInfo(n: MeshNodeInfo, nowMs: Long) {
        (n.shortName ?: n.longName)?.takeIf { it.isNotBlank() }?.let { names[n.num] = it }
        val p = n.position ?: run { nodes[n.num]?.let { nodes[n.num] = it.copy(name = label(n.num)) }; return }
        val heard = n.lastHeardS?.times(1000) ?: nowMs
        val at = fixTime(p.timeS, minOf(heard, nowMs), nowMs)
        val old = nodes[n.num]
        if (old == null || at >= old.fixAtMs) nodes[n.num] = MeshNode(n.num, label(n.num), LatLon(p.lat, p.lon), at)
    }

    /** From a live packet: positions and names. Encrypted packets are skipped. */
    fun onPacket(p: MeshPacketIn, nowMs: Long) {
        val payload = p.payload ?: return
        when (p.portnum) {
            MeshPort.POSITION -> {
                val pos = MeshMsgs.decodePosition(payload) ?: return
                val at = fixTime(pos.timeS, p.rxTimeS?.times(1000)?.takeIf { it <= nowMs + FUTURE_SLACK_MS } ?: nowMs, nowMs)
                val old = nodes[p.from]
                if (old == null || at >= old.fixAtMs) nodes[p.from] = MeshNode(p.from, label(p.from), LatLon(pos.lat, pos.lon), at)
            }
            MeshPort.NODEINFO -> {
                val (long, short) = MeshMsgs.decodeUser(payload)
                (short ?: long)?.takeIf { it.isNotBlank() }?.let { names[p.from] = it; nodes[p.from]?.let { n -> nodes[p.from] = n.copy(name = it) } }
            }
        }
    }
}

/** Why Send can't go now, or null when it can (pack 03 P: fresh drone fix, live node link, nothing already sending). */
object MeshShare {
    /** A drone fix older than this isn't fresh enough to share. */
    const val FRESH_MS = 5_000L

    fun blocker(linkLive: Boolean, fixAgeMs: Long?, sending: Boolean): String? = when {
        !linkLive -> "Connect to your radio first"
        fixAgeMs == null -> "No drone position to share"
        fixAgeMs > FRESH_MS -> "The drone's position isn't fresh"
        sending -> "Already sending"
        else -> null
    }
}
