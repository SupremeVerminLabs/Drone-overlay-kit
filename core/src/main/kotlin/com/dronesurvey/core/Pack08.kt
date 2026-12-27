package com.dronesurvey.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Words and small choices for Astra's pack 08 phone screens (QR scanner, mission library, resume, battery parts). Display
 * helpers only: none of this starts, skips or unlocks anything. Where a run starts is still MissionResume.plan, and every
 * check and lock stays as it is.
 */

/** Where a battery part stands against the saved progress (pack 08 frame 26). */
enum class PartState(val label: String) { DONE("Done"), NEXT("Review"), PARTLY("Part done"), LATER("Later") }

object Pack08 {
    /** "2, 6, 7, 12, 16 + 9": the first [show] missing part numbers, then how many more (frame 05). Empty when none. */
    fun missingPreview(missing: List<Int>, show: Int = 5): String {
        if (missing.isEmpty()) return ""
        val s = missing.sorted()
        val head = s.take(show).joinToString(", ")
        return if (s.size > show) "$head + ${s.size - show}" else head
    }

    /** "Planner", "Field", "File" or "Demo": the short source in a library row (frame 18). */
    fun sourceShort(s: MissionSource): String = when (s) {
        MissionSource.PLANNER -> "Planner"; MissionSource.FIELD -> "Field"; MissionSource.FILE -> "File"; MissionSource.SAMPLE -> "Demo"
    }

    /** "Planner · Received Dec 26", "Field · Created Dec 22". */
    fun sourceLine(e: LibraryEntry, locale: Locale = Locale.US): String {
        val date = SimpleDateFormat("MMM d", locale).format(Date(e.receivedMs))
        val verb = when (e.source) { MissionSource.FIELD -> "Created"; MissionSource.SAMPLE -> "Opened"; else -> "Received" }
        return "${sourceShort(e.source)} · $verb $date"
    }

    /** "6.4 KB", "1.8 MB", "900 B". */
    fun sizeWords(bytes: Long, locale: Locale = Locale.US): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024L * 1024 -> String.format(locale, "%.1f KB", bytes / 1024.0)
        else -> String.format(locale, "%.1f MB", bytes / 1048576.0)
    }

    /** "Mavic Air 2", "Mini 2", or "Unknown drone" for the drone name a file gives. */
    fun droneWords(drone: String): String = when (drone) { "MAVIC_AIR_2" -> "Mavic Air 2"; "MINI_2" -> "Mini 2"; else -> "Unknown drone" }

    /** "5 spots", "1 spot". */
    fun spotsWords(n: Int): String = "$n spot${if (n == 1) "" else "s"}"

    /**
     * The library rows shown on a tab: Recent is every entry (newest first), Saved only the saved ones; [query] keeps the
     * entries whose name or file name holds it (any case).
     */
    fun filter(list: List<LibraryEntry>, savedOnly: Boolean, query: String = ""): List<LibraryEntry> {
        val q = query.trim()
        return list.filter { (!savedOnly || it.saved) && (q.isEmpty() || it.name.contains(q, true) || it.fileName.contains(q, true)) }
            .sortedByDescending { it.receivedMs }
    }

    /**
     * Where [part] stands: Done when every spot in it is done, Review when the run would carry on inside it (the saved
     * progress's next spot, or spot 1 with no progress), Part done when some of it is done, otherwise Later.
     */
    fun partState(part: MissionPart, progress: MissionProgress?): PartState {
        val done = progress?.done?.keys.orEmpty()
        if ((part.from..part.to).all { it in done }) return PartState.DONE
        if (MissionResume.resumeFrom(progress) in part) return PartState.NEXT
        return if ((part.from..part.to).any { it in done }) PartState.PARTLY else PartState.LATER
    }

    /** The spot numbers (1-based) in a row of [count] chips round [spot] (1-based), kept inside 1..[total] (frame 25). */
    fun nearby(spot: Int, total: Int, count: Int = 8): IntRange {
        if (total <= 0) return IntRange.EMPTY
        val c = count.coerceAtLeast(1).coerceAtMost(total)
        val s = spot.coerceIn(1, total)
        val first = (s - (c - 1) / 2).coerceIn(1, total - c + 1)
        return first until first + c
    }

    /**
     * "Spots 38–40 stay incomplete.": the spots before [from] (0-based) that the progress doesn't have as done. Starting
     * later never marks them done. Null when there are none.
     */
    fun skippedWords(from: Int, progress: MissionProgress?): String? {
        if (from <= 0) return null
        val done = progress?.done?.keys.orEmpty()
        val open = (0 until from).filter { it !in done }.toSet()
        val r = MissionProgressBook.ranges(open)
        if (r.isEmpty()) return null
        fun one(x: IntRange) = if (x.first == x.last) "${x.first + 1}" else "${x.first + 1}–${x.last + 1}"
        val shown = r.take(3).joinToString(", ") { one(it) } + if (r.size > 3) " and ${r.size - 3} more" else ""
        val single = r.size == 1 && r[0].first == r[0].last
        return "${if (single) "Spot" else "Spots"} $shown ${if (single) "stays" else "stay"} incomplete."
    }

    /** The share of a countdown ring still to run: [seconds] of the longest countdown seen, clamped to 0..1. */
    fun countdownFraction(seconds: Int?, longest: Int?): Float {
        if (seconds == null || longest == null || longest <= 0) return 1f
        return (seconds.toFloat() / longest).coerceIn(0f, 1f)
    }

    /**
     * The route's legs (leg i joins spot i to spot i+1, 0-based) in runs of the same kind: true where both ends are done
     * (drawn dashed), false where the leg is still to fly (solid). Empty for fewer than two spots.
     */
    fun routeRuns(spots: Int, done: Set<Int>): List<Pair<IntRange, Boolean>> {
        if (spots < 2) return emptyList()
        val out = ArrayList<Pair<IntRange, Boolean>>()
        var start = 0
        fun legDone(i: Int) = i in done && i + 1 in done
        for (i in 1 until spots - 1) if (legDone(i) != legDone(start)) { out += (start until i) to legDone(start); start = i }
        out += (start until spots - 1) to legDone(start)
        return out
    }

    /** A file name for sharing a library copy: the pilot's name made safe, with the mission extension. */
    fun shareFileName(name: String): String {
        val base = name.map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_') it else '_' }.joinToString("").trim().take(60).ifEmpty { "mission" }
        return "$base.${MissionFormat.EXTENSION}"
    }
}
