package com.dronesurvey.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * The phone's mission library (feature fork): missions received from the planner (QR / Wi-Fi), made with the field builder or
 * opened from a file, kept in the app's own storage. Recent ones are kept automatically (the newest [MissionLibraryIndex.MAX_RECENT]),
 * saved ones until the pilot deletes them. Opening one goes through exactly the same reader and review as the original file.
 */

enum class MissionSource(val label: String) {
    PLANNER("Received from planner"),
    FIELD("Made in the field"),
    FILE("Opened from a file"),
    SAMPLE("Demo sample"),
}

data class LibraryEntry(
    /** Also the stored file's name (without its extension): letters and digits only. */
    val id: String,
    /** The pilot's name for it (the mission's own name until renamed). */
    val name: String,
    /** The name of the file it came from. */
    val fileName: String,
    val source: MissionSource,
    val receivedMs: Long,
    val sizeBytes: Long,
    /** The drone the plan was made for, as the file names it ("MAVIC_AIR_2"). */
    val drone: String,
    val spots: Int,
    val sha256: String,
    /** Saved by the pilot: never dropped to make room. */
    val saved: Boolean = false,
    /** The planner's QR transfer checked its size and SHA-256 when it arrived. */
    val checked: Boolean = false,
) {
    /** "Received from planner · checked". */
    val sourceWords: String get() = source.label + if (checked) " · checked" else ""
}

object MissionLibraryIndex {
    private const val HEAD = "# DroneSurvey mission library v1"
    /** Unsaved missions kept; older ones are dropped as new ones arrive. */
    const val MAX_RECENT = 15
    const val MAX_SAVED = 200

    private fun clean(s: String, max: Int = 120) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim().take(max)

    fun encode(list: List<LibraryEntry>): String = buildString {
        append(HEAD).append('\n')
        for (e in list) append(listOf(e.id, clean(e.name), clean(e.fileName), e.source.name, e.receivedMs.toString(), e.sizeBytes.toString(), clean(e.drone, 30),
            e.spots.toString(), e.sha256, if (e.saved) "1" else "0", if (e.checked) "1" else "0").joinToString("\t")).append('\n')
    }

    fun decode(text: String): List<LibraryEntry> {
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.firstOrNull() != HEAD) return emptyList()
        return lines.drop(1).mapNotNull { l ->
            runCatching {
                val c = l.split('\t')
                LibraryEntry(c[0].takeIf { validId(it) }!!, c[1], c[2], MissionSource.valueOf(c[3]), c[4].toLong(), c[5].toLong(), c[6], c[7].toInt(), c[8], c[9] == "1", c[10] == "1")
            }.getOrNull()
        }
    }

    /** Ids are made by [newId]; anything else (a path, dots) is refused when reading the index. */
    fun validId(id: String): Boolean = id.length in 8..64 && id.all { it.isLetterOrDigit() }

    fun newId(sha256: String, nowMs: Long): String = sha256.take(16) + nowMs.toString(36)

    /**
     * Adds a mission that was just opened. The same file again (same SHA-256) moves its entry to the top with the new date and
     * source, keeping the pilot's name and saved mark. Unsaved entries past [MAX_RECENT] are dropped (returned second, so their
     * files can be deleted).
     */
    fun add(list: List<LibraryEntry>, e: LibraryEntry): Pair<List<LibraryEntry>, List<LibraryEntry>> {
        val same = list.firstOrNull { it.sha256 == e.sha256 }
        val merged = if (same == null) e else same.copy(receivedMs = e.receivedMs, source = e.source, checked = e.checked, fileName = e.fileName)
        val rest = list.filter { it.id != same?.id }
        val all = listOf(merged) + rest
        val keep = ArrayList<LibraryEntry>(); val drop = ArrayList<LibraryEntry>()
        var recent = 0; var saved = 0
        for (x in all) {
            val ok = if (x.saved) ++saved <= MAX_SAVED else ++recent <= MAX_RECENT
            if (ok) keep += x else drop += x
        }
        return keep to drop
    }

    fun rename(list: List<LibraryEntry>, id: String, name: String): List<LibraryEntry> {
        val n = clean(name, 80).ifEmpty { return list }
        return list.map { if (it.id == id) it.copy(name = n) else it }
    }

    fun setSaved(list: List<LibraryEntry>, id: String, saved: Boolean): List<LibraryEntry> = list.map { if (it.id == id) it.copy(saved = saved) else it }

    /** Saved first, then newest first. */
    fun sorted(list: List<LibraryEntry>): List<LibraryEntry> = list.sortedWith(compareByDescending<LibraryEntry> { it.saved }.thenByDescending { it.receivedMs })

    /** "Dec 26, 3:41 PM · 12 KB · Air 2 · 120 spots". */
    fun details(e: LibraryEntry, locale: Locale = Locale.US): String {
        val date = SimpleDateFormat("MMM d, h:mm a", locale).format(Date(e.receivedMs))
        val size = if (e.sizeBytes < 1024) "${e.sizeBytes} B" else if (e.sizeBytes < 1024 * 1024) "${(e.sizeBytes + 512) / 1024} KB" else String.format(locale, "%.1f MB", e.sizeBytes / 1048576.0)
        val drone = when (e.drone) { "MAVIC_AIR_2" -> "Air 2"; "MINI_2" -> "Mini 2"; else -> "Unknown drone" }
        return "$date · $size · $drone · ${e.spots} spot${if (e.spots == 1) "" else "s"}"
    }
}
