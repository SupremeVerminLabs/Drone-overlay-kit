package com.dronesurvey.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The pilot's own notes on one battery. A record of what the pilot decided, never a test of the battery. */
data class PackMark(val name: String? = null, val flaggedMs: Long? = null, val retiredMs: Long? = null, val reason: String? = null) {
    val marked: Boolean get() = flaggedMs != null || retiredMs != null

    fun named(text: String) = copy(name = text.trim().take(BatteryBook.NAME_MAX).ifBlank { null })
    fun flag(why: String, nowMs: Long) = copy(flaggedMs = nowMs, reason = clean(why) ?: reason)
    fun retire(why: String, nowMs: Long) = copy(retiredMs = nowMs, reason = clean(why) ?: reason)
    // the reason goes with the last of the two marks
    fun clearFlag() = copy(flaggedMs = null, reason = reason.takeIf { retiredMs != null })
    fun backInUse() = copy(retiredMs = null, reason = reason.takeIf { flaggedMs != null })

    private fun clean(s: String) = s.trim().take(BatteryBook.REASON_MAX).ifBlank { null }
}

/** Every battery's notes, by the battery's serial number. [lost]: saved notes couldn't be read, and the pilot hasn't dealt with that yet. */
data class BatteryNotes(val packs: Map<String, PackMark> = emptyMap(), val lost: Boolean = false) {
    fun of(serial: String?): PackMark = serial?.let { packs[it] } ?: PackMark()
    fun with(serial: String, m: PackMark) = copy(packs = if (m == PackMark()) packs - serial else packs + (serial to m))
    fun nameTaken(serial: String, name: String) = packs.any { (s, m) -> s != serial && m.name.equals(name.trim(), ignoreCase = true) }
}

/** One battery as the book shows it. [flights] oldest first. With no [serial] it may be several batteries, so it can't be marked. */
data class Pack(val serial: String?, val mark: PackMark, val flights: List<Flight>, val inDrone: Boolean) {
    val title: String get() = mark.name ?: serial?.let { "Battery $it" } ?: "Battery number not reported"
    val totalSec: Int get() = flights.sumOf { it.durationSec }

    /** The newest flight's figure that was reported, with that flight's start time; null when none was. */
    fun <T : Any> newest(figure: (Flight) -> T?): Pair<T, Long>? = flights.asReversed().firstNotNullOfOrNull { f -> figure(f)?.let { it to f.startMs } }
}

/** The battery book: the flight log's batteries with the pilot's names and marks. Nothing here allows, blocks or commands anything. */
object BatteryBook {
    const val NAME_MAX = 24
    const val REASON_MAX = 80
    const val LABEL = "Your note on this battery"
    const val OWN_NOTE = "Your own note: the app hasn't tested this battery."
    private val WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.US)

    fun time(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = WHEN.withZone(zone).format(Instant.ofEpochMilli(ms))

    private fun live(t: Telemetry) = t.connected && t.stateFresh && t.model != DroneModel.DEMO

    /** The serial number of the battery in the real drone right now; null when not known. */
    fun connected(t: Telemetry): String? = t.batterySerial.takeIf { live(t) }

    /** A real drone is linked and hasn't said which battery it has. */
    fun unreported(t: Telemetry): Boolean = live(t) && t.batterySerial == null

    /** The battery in the drone first, then the most recently flown, then marked ones with no flight in the log. */
    fun packs(flights: List<Flight>, notes: BatteryNotes, connected: String?): List<Pack> {
        val flown = FlightLogFormat.batteries(flights)
        val serials = flown.map { it.serial }
        val others = (listOfNotNull(connected) + notes.packs.keys).distinct().filter { it !in serials }
        return (flown.map { Pack(it.serial, notes.of(it.serial), it.flights, it.serial != null && it.serial == connected) } +
            others.map { Pack(it, notes.of(it), emptyList(), it == connected) }).sortedByDescending { it.inDrone }
    }

    /** "You flagged B02 on 29 Dec 2026, 14:02: swollen."; null when it isn't marked. */
    fun said(m: PackMark, zone: ZoneId = ZoneId.systemDefault()): String? {
        val (verb, at) = m.retiredMs?.let { "retired" to it } ?: m.flaggedMs?.let { "flagged" to it } ?: return null
        return "You $verb ${m.name ?: "this battery"} on ${time(at, zone)}" + (m.reason?.let { ": ${it.trimEnd('.')}." } ?: ".")
    }

    /**
     * The checklist's own row about the pilot's marks, or null to leave it out (nothing marked, or the demo drone). Only ever
     * Check or Unknown: no mark says nothing about a battery's health. [notes] null: not read from the phone yet.
     */
    fun check(t: Telemetry, notes: BatteryNotes?, zone: ZoneId = ZoneId.systemDefault()): CheckItem? {
        if (t.model == DroneModel.DEMO) return null
        fun unknown(why: String) = CheckItem(KEY, LABEL, CheckState.UNKNOWN, "Unknown. $why")
        if (notes == null) return unknown("Still reading your battery notes.")
        val serial = connected(t)
        said(notes.of(serial), zone)?.let { return CheckItem(KEY, LABEL, CheckState.LOOK, "$it $OWN_NOTE") }
        return when {
            notes.lost -> unknown("Your saved battery names and flags couldn't be read. See Flight log, Show batteries.")
            serial == null && notes.packs.values.any { it.marked } ->
                unknown("You flagged or retired a battery, and " + if (live(t)) "the drone hasn't said which one is in it." else "there is no live drone data to say which one is in it.")
            else -> null
        }
    }

    const val KEY = "pack"

    fun toJson(packs: Map<String, PackMark>): String = SurveyClips.Json().apply {
        for ((serial, m) in packs) raw(serial, SurveyClips.Json().apply {
            str("name", m.name); num("flagged", m.flaggedMs); num("retired", m.retiredMs); str("reason", m.reason)
        }.done())
    }.done()

    /** Null when any of it is damaged: a flag that can't be read must not just vanish. */
    fun fromJson(s: String): Map<String, PackMark>? = runCatching {
        (MiniJson.parse(s) as Map<*, *>).entries.associate { (k, v) ->
            val o = v as Map<*, *>
            k as String to PackMark(o["name"] as String?, (o["flagged"] as Number?)?.toLong(), (o["retired"] as Number?)?.toLong(), o["reason"] as String?)
        }
    }.getOrNull()
}
