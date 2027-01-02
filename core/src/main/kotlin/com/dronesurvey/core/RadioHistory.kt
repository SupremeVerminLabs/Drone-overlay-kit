package com.dronesurvey.core

/** The link at one recorded moment: the weaker of the two directions, percent. */
data class LinkPoint(val atMs: Long, val pct: Int)

/** The live link and which way it is going, from what the flight track has recorded. Shown only; nothing acts on it. */
object RadioLive {
    enum class Trend(val words: String) { STRONGER("getting stronger"), STEADY("steady"), WEAKER("getting weaker") }

    /** How long the two stretches compared are, and how far apart they start. */
    private const val SPAN_MS = 10_000L
    private const val APART_MS = 30_000L
    const val KEEP_MS = APART_MS + SPAN_MS
    private const val CHANGE_PCT = 8.0

    fun pct(up: Int?, down: Int?): Int? = listOfNotNull(up, down).filter { it in 0..100 }.minOrNull()

    /** The last 10 s against the 10 s half a minute earlier. Null when either has under 5 points. */
    fun trend(points: List<LinkPoint>, nowMs: Long): Trend? {
        fun mean(from: Long) = points.filter { it.atMs in from..(from + SPAN_MS) }.takeIf { it.size >= 5 }?.map { it.pct }?.average()
        val now = mean(nowMs - SPAN_MS) ?: return null
        val then = mean(nowMs - KEEP_MS) ?: return null
        return when { now - then >= CHANGE_PCT -> Trend.STRONGER; then - now >= CHANGE_PCT -> Trend.WEAKER; else -> Trend.STEADY }
    }

    fun line(t: Telemetry, points: List<LinkPoint>, nowMs: Long): String {
        val p = pct(t.uplinkPct, t.downlinkPct)?.takeIf { t.connected && t.stateFresh } ?: return "Live link: no reading"
        return "Live link $p%, " + (trend(points, nowMs)?.let { it.words + " over the last 40 s" } ?: "no trend yet")
    }
}

/** One second of an earlier flight's track: where the pilot and the drone were, and the weaker direction of the link. */
data class PastLink(val flight: Long, val atMs: Long, val pilot: LatLon, val drone: LatLon, val pct: Int, val model: String, val band: String?)

/** Where the link was weak before, seen from the controller: a direction, and only the distances it was recorded at. */
data class WeakSector(val fromDeg: Double, val toDeg: Double, val nearM: Double, val farM: Double, val samples: Int, val flights: Int, val newestMs: Long) {
    val midDeg: Double get() = (fromDeg + toDeg) / 2

    /** Its outline on the map round the controller at [at], closed. */
    fun outline(at: LatLon): List<LatLon> {
        val steps = (0..6).map { fromDeg + (toDeg - fromDeg) * it / 6 }
        val ring = steps.map { Geo.destination(at, it, farM) } + steps.reversed().map { Geo.destination(at, it, nearM) }
        return ring + ring.first()
    }
}

/** [sectors] is empty whenever anything needed is missing, and [line] says which. */
data class WeakHistory(val sectors: List<WeakSector>, val line: String)

/** Where the controller is now, as the phone it is plugged into reports it. */
data class ControllerPlace(val at: LatLon, val accuracyM: Float?, val timeMs: Long)

/**
 * "Weak here before": earlier flights from this same spot with this same kind of drone. A record of what happened, never a
 * range: trees, weather and interference change, and a direction nobody flew says nothing.
 */
object WeakLink {
    const val WEAK_PCT = FlightSafety.WEAK_LINK_PCT
    /** Flown from within this far of where the controller is now. */
    const val SAME_SPOT_M = 60.0
    const val MAX_AGE_MS = 180L * 24 * 60 * 60_000
    const val MAX_ACCURACY_M = 30f
    /** The phone reports no new position while it stands still, so a few minutes is normal. */
    const val MAX_PLACE_AGE_MS = 5 * 60_000L
    /** Weak seconds needed in a direction, and their share of all the seconds recorded at least that far out. */
    const val MIN_SAMPLES = 10
    private const val MIN_SHARE = 0.25
    private const val BIN_DEG = 30.0

    /** [model] and [flightMode] as the drone reports them now; [band] is compared only when both sides know it. */
    fun history(past: List<PastLink>, place: ControllerPlace?, model: String?, flightMode: String?, band: String?, nowMs: Long): WeakHistory {
        fun hidden(why: String) = WeakHistory(emptyList(), why)
        if (place == null || !place.at.valid) return hidden("Hidden: the controller's position isn't known.")
        if (nowMs - place.timeMs !in 0..MAX_PLACE_AGE_MS) return hidden("Hidden: the controller's position is old.")
        if (place.accuracyM == null || place.accuracyM > MAX_ACCURACY_M) return hidden("Hidden: the controller's position is too rough.")
        if (model == null || flightMode == null) return hidden("Hidden: the drone hasn't reported its type and mode.")
        val here = past.filter {
            it.model == model && nowMs - it.atMs in 0..MAX_AGE_MS && Geo.distanceM(it.pilot, place.at) <= SAME_SPOT_M && (band == null || it.band == null || it.band == band)
        }
        if (here.isEmpty()) return hidden("No earlier link records from this spot.")
        val sectors = here.groupBy { (Geo.bearingDeg(place.at, it.drone) / BIN_DEG).toInt() % 12 }.toSortedMap().mapNotNull { (bin, all) ->
            val far = all.map { it to Geo.distanceM(place.at, it.drone) }
            val weak = far.filter { it.first.pct < WEAK_PCT }.sortedBy { it.second }
            if (weak.size < MIN_SAMPLES) return@mapNotNull null
            val near = weak[weak.size / 10].second
            if (weak.size < MIN_SHARE * far.count { it.second >= near }) return@mapNotNull null
            WeakSector(bin * BIN_DEG, (bin + 1) * BIN_DEG, near, maxOf(weak.last().second, near + 10.0), weak.size, weak.map { it.first.flight }.distinct().size, weak.maxOf { it.first.atMs })
        }
        val flights = here.map { it.flight }.distinct().size
        fun n(k: Int, what: String) = "$k $what" + if (k == 1) "" else "s"
        if (sectors.isEmpty()) return hidden("No weak stretch in ${n(here.size, "sample")} from this spot, ${n(flights, "flight")}. That isn't a range.")
        return WeakHistory(sectors, sectors.joinToString("; ", "Weak before: ") { "${Traffic.compass(it.midDeg)}, ${words(it, nowMs)}" } + ". A record, not a range.")
    }

    /** "45 samples, 3 flights, newest 12 days ago". */
    fun words(s: WeakSector, nowMs: Long): String {
        val d = (nowMs - s.newestMs) / (24 * 60 * 60_000L)
        return "${s.samples} samples, ${s.flights} ${if (s.flights == 1) "flight" else "flights"}, newest " + when (d) { 0L -> "today"; 1L -> "yesterday"; else -> "$d days ago" }
    }
}
