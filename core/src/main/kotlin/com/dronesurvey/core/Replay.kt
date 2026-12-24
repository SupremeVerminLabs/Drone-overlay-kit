package com.dronesurvey.core

/**
 * Playing back a saved flight (pack 03 S). Scrubbing only reads the log: nothing here talks to a drone.
 * Where the log has a hole longer than [gapMs] (lost link, no GPS), the hole is shown as a gap: the drone is
 * never drawn sliding across it and the numbers are not made up for it.
 */
class ReplayTrack(val log: FlightLog, val gapMs: Long = 15_000) {
    private val pts = log.points.sortedBy { it.tMs }
    val startMs: Long = pts.firstOrNull()?.tMs ?: log.startMs
    val endMs: Long = pts.lastOrNull()?.tMs ?: log.startMs
    val durationMs: Long get() = endMs - startMs
    val playable: Boolean get() = pts.size >= 2

    /** Holes in the log, as offsets from the start. */
    val gaps: List<LongRange> = pts.zipWithNext().filter { (a, b) -> b.tMs - a.tMs > gapMs }.map { (a, b) -> (a.tMs - startMs)..(b.tMs - startMs) }

    data class Frame(
        val offsetMs: Long,
        /** The drone's place: interpolated between two close points, held at the last point inside a gap. */
        val position: LatLon,
        /** Numbers from the last real point at or before the playhead. */
        val point: LogPoint,
        val inGap: Boolean,
        /** The path flown so far, split at gaps so no line crosses a hole. */
        val flown: List<List<LatLon>>,
        val photosSoFar: Int,
    )

    fun at(offsetMs: Long): Frame? {
        if (pts.isEmpty()) return null
        val t = startMs + offsetMs.coerceIn(0, durationMs)
        var i = pts.indexOfLast { it.tMs <= t }.coerceAtLeast(0)
        val a = pts[i]
        val b = pts.getOrNull(i + 1)
        val inGap = b != null && b.tMs - a.tMs > gapMs && t > a.tMs
        val pos = if (b != null && !inGap && b.tMs > a.tMs) {
            val f = (t - a.tMs).toDouble() / (b.tMs - a.tMs)
            LatLon(a.position.lat + (b.position.lat - a.position.lat) * f, a.position.lon + (b.position.lon - a.position.lon) * f)
        } else a.position
        val flown = ArrayList<List<LatLon>>()
        var seg = ArrayList<LatLon>()
        for (k in 0..i) {
            if (k > 0 && pts[k].tMs - pts[k - 1].tMs > gapMs) { if (seg.size >= 2) flown += seg; seg = ArrayList() }
            seg += pts[k].position
        }
        if (!inGap) seg += pos
        if (seg.size >= 2) flown += seg
        return Frame(t - startMs, pos, a, inGap, flown, log.photos.count { it.tMs <= t })
    }

    companion object {
        /** "04:20" (or "1:04:20" past an hour). */
        fun clock(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }
    }
}
