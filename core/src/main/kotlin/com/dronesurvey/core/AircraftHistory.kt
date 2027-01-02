package com.dronesurvey.core

import java.util.Locale

/*
 * Each aircraft's own history (docs/AIRCRAFT_HISTORY.md), worked out from the flight log and the saved hand-flown checks on this
 * phone. It is for reading only: nothing in the app or the planner uses a figure from here to change a limit, a warning, a speed,
 * a reserve or a mission.
 */

/** One figure from one flight or check. */
data class HistorySample(val atMs: Long, val value: Double)

enum class Evidence(val label: String) {
    ENOUGH("Enough to compare"), FEW("Not enough evidence"), OLD("Not enough evidence: too old"), SPREAD("Not enough evidence: varies too much")
}

/** One figure over several flights. The median is only for showing when [evidence] is [Evidence.ENOUGH]. [samples] oldest first. */
data class HistoryFigure(val label: String, val unit: String, val decimals: Int, val samples: List<HistorySample>, val nowMs: Long) {
    private val sorted = samples.map { it.value }.sorted()
    val count: Int get() = samples.size
    val low: Double? get() = sorted.firstOrNull()
    val high: Double? get() = sorted.lastOrNull()
    val median: Double? get() = quantile(0.5)
    val newestMs: Long? get() = samples.maxOfOrNull { it.atMs }

    private fun quantile(q: Double): Double? {
        if (sorted.isEmpty()) return null
        val at = q * (sorted.size - 1)
        val i = at.toInt()
        return sorted[i] + (sorted[minOf(i + 1, sorted.size - 1)] - sorted[i]) * (at - i)
    }

    val evidence: Evidence get() {
        // only recent ones count: a battery or a motor from long ago says little about today's
        val recent = samples.count { nowMs - it.atMs <= AircraftHistory.OLD_MS }
        val mid = median ?: return Evidence.FEW
        return when {
            count < AircraftHistory.MIN_SAMPLES -> Evidence.FEW
            recent < AircraftHistory.MIN_SAMPLES -> Evidence.OLD
            quantile(0.75)!! - quantile(0.25)!! > mid * AircraftHistory.MAX_SPREAD -> Evidence.SPREAD
            else -> Evidence.ENOUGH
        }
    }

    private fun n(v: Double) = String.format(Locale.US, "%.${decimals}f", v)

    /** "Typically 62 W", or why it can't say. */
    val headline: String get() = if (evidence == Evidence.ENOUGH) "Typically ${n(median!!)} $unit" else evidence.label

    /** "7 flights, 55 to 71 W, newest 3 days ago". The lowest and highest are always shown, also when there are too few. */
    fun basis(what: String): String {
        if (count == 0) return "No ${what}s with this figure yet."
        val age = ((nowMs - newestMs!!).coerceAtLeast(0) / DAY_MS).toInt()
        return "$count $what${if (count == 1) "" else "s"}, " + (if (n(low!!) == n(high!!)) n(low!!) else "${n(low!!)} to ${n(high!!)}") + " $unit, newest " +
            when (age) { 0 -> "today"; 1 -> "1 day ago"; else -> "$age days ago" }
    }

    private companion object { const val DAY_MS = 86_400_000L }
}

/** The battery use of one battery in this aircraft. [serial] null: flights whose battery gave no number, maybe several batteries. */
data class PackHistory(val serial: String?, val figure: HistoryFigure)

/** One aircraft model on one firmware. [firmware] null: those flights didn't record it, so they are kept apart. */
data class AircraftProfile(
    val drone: String, val firmware: String?, val flights: Int, val leftOut: Int,
    val power: HistoryFigure, val perKm: HistoryFigure, val packs: List<PackHistory>, val reportGap: HistoryFigure,
) {
    val title: String get() = "$drone · " + (firmware?.let { "firmware $it" } ?: "firmware not recorded")
}

object AircraftHistory {
    const val MIN_SAMPLES = 5
    /** Older than this doesn't count as evidence of how the aircraft is now. */
    const val OLD_MS = 180L * 86_400_000L
    /** The middle half of the samples may be this wide, as a share of the median. */
    const val MAX_SPREAD = 0.5
    /** A shorter flight is mostly take-off and landing. */
    const val MIN_FLIGHT_SEC = 120
    /** Battery percent comes in whole steps: a smaller drop says little per minute. */
    const val MIN_DROP_PCT = 5
    const val MIN_DISTANCE_M = 500.0
    /** How much of the flight must have power readings. */
    private const val MIN_POWERED = 0.8

    const val MIXED = "Wind, speed, flight mode and load aren't recorded, so flights in all of them are mixed."
    const val NOT_LIMITS = "For reading only. It isn't a tested limit, and it changes nothing in the app, the planner or the drone."

    private fun whole(f: Flight) = f.landed && f.takeoff != null && f.durationSec >= MIN_FLIGHT_SEC

    /** Most recently flown first. Demo and simulator flights and checks are never in it. */
    fun of(flights: List<Flight>, checks: List<CheckSession>, nowMs: Long): List<AircraftProfile> {
        val real = flights.filter { !it.demo }.sortedBy { it.startMs }
        return real.groupBy { it.drone to it.firmware }.map { (key, all) ->
            val used = all.filter(::whole)
            fun figure(label: String, unit: String, decimals: Int, from: List<Flight> = used, value: (Flight) -> Double?) =
                HistoryFigure(label, unit, decimals, from.mapNotNull { f -> value(f)?.takeIf { it.isFinite() && it > 0 }?.let { HistorySample(f.startMs, it) } }, nowMs)
            fun powered(f: Flight) = PowerSummary.of(f)?.takeIf { f.poweredSecExact >= f.durationSec * MIN_POWERED }
            val gaps = checks.filter { c -> c.kind == CheckKind.FLOWN && c.from.real && c.complete && all.any { f -> c.id in f.startMs..f.endMs } }.sortedBy { it.id }
                .mapNotNull { c -> c.measures.largestGapMs?.let { HistorySample(c.id, it.toDouble()) } }
            AircraftProfile(key.first, key.second, all.size, all.size - used.size,
                power = figure("Average power", "W", 0) { powered(it)?.avgW },
                perKm = figure("Energy per mile flown", "Wh", 1) { f -> if ((f.flownM ?: 0.0) >= MIN_DISTANCE_M) powered(f)?.whPerKm?.times(KM_PER_MILE) else null },
                packs = used.groupBy { it.batterySerial }.map { (serial, l) ->
                    PackHistory(serial, figure("Battery used per minute", "%", 1, l) { f ->
                        val drop = (f.startBatteryPct ?: return@figure null) - (f.endBatteryPct ?: return@figure null)
                        if (drop >= MIN_DROP_PCT) drop * 60.0 / f.durationSec else null
                    })
                }.sortedByDescending { it.figure.newestMs ?: 0L },
                reportGap = HistoryFigure("Longest gap between reports", "ms", 0, gaps, nowMs)) to all.last().startMs
        }.sortedByDescending { it.second }.map { it.first }
    }

    private const val KM_PER_MILE = 1.609344
}
