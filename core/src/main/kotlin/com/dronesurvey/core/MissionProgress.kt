package com.dronesurvey.core

import java.security.MessageDigest
import java.util.Locale

/*
 * Mission progress kept on the phone (feature fork): which spots of a mission file are done, keyed by the file's SHA-256 and
 * its name, so it survives app restarts, battery swaps and closing the mission. Progress only ever chooses which spot the next
 * reviewed leg goes to. It never skips a check: a resumed or started-from route goes through the takeoff check, the safe
 * start climb and every automated-sticks lock exactly like a fresh start.
 */

data class MissionProgress(
    /** [MissionProgressBook.key] of the mission file. */
    val key: String,
    val name: String,
    val total: Int,
    /** Spot index (0-based) to the time it was done. */
    val done: Map<Int, Long> = emptyMap(),
    val updatedMs: Long = 0L,
) {
    val doneCount: Int get() = done.size
    val finished: Boolean get() = total > 0 && done.keys.count { it in 0 until total } >= total
    /** "Done: spots 1–37 of 120", or null when nothing is done. */
    val words: String? get() = MissionProgressBook.doneWords(done.keys, total)
    /** Where to carry on (0-based), or null when nothing or everything is done. */
    val resumeIndex: Int? get() = MissionProgressBook.resumeIndex(done.keys, total)
}

object MissionProgressBook {
    private const val HEAD = "# DroneSurvey mission progress v1"

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { String.format(Locale.ROOT, "%02x", it) }

    /** The progress key: the file's SHA-256 (hex) and its name. A changed file starts its own progress. */
    fun key(sha256Hex: String, name: String): String = sha256Hex.lowercase(Locale.ROOT) + ":" + name

    /** A file name for [key] that is safe on any file system. */
    fun fileName(key: String): String = sha256(key.toByteArray(Charsets.UTF_8)).take(32) + ".progress"

    /** Runs of done spots, 0-based, in order. */
    fun ranges(done: Set<Int>): List<IntRange> {
        val s = done.filter { it >= 0 }.sorted()
        if (s.isEmpty()) return emptyList()
        val out = ArrayList<IntRange>()
        var a = s[0]; var b = s[0]
        for (i in s.drop(1)) { if (i == b + 1) b = i else { out += a..b; a = i; b = i } }
        out += a..b
        return out
    }

    /** "Done: spots 1–37 of 120", "Done: spot 5 of 9", "Done: spots 1–37, 50–60 of 120"; null when nothing is done. */
    fun doneWords(done: Set<Int>, total: Int): String? {
        val r = ranges(done.filter { it < total }.toSet())
        if (r.isEmpty()) return null
        fun one(x: IntRange) = if (x.first == x.last) "${x.first + 1}" else "${x.first + 1}–${x.last + 1}"
        val shown = r.take(3).joinToString(", ") { one(it) } + if (r.size > 3) " and ${r.size - 3} more" else ""
        val single = r.size == 1 && r[0].first == r[0].last
        return "Done: ${if (single) "spot" else "spots"} $shown of $total"
    }

    /**
     * Where to carry on: the first spot not done after the highest one done (so a route started from spot 50 carries on past
     * it), else the first spot not done. Null when nothing is done (start at the beginning) or everything is.
     */
    fun resumeIndex(done: Set<Int>, total: Int): Int? {
        val d = done.filter { it in 0 until total }.toSet()
        if (d.isEmpty() || d.size >= total) return null
        val after = ((d.max() + 1) until total).firstOrNull { it !in d }
        return after ?: (0 until total).first { it !in d }
    }

    fun encode(p: MissionProgress): String = buildString {
        append(HEAD).append('\n')
        append("key,").append(p.key.replace('\n', ' ')).append('\n')
        append("name,").append(p.name.replace('\n', ' ')).append('\n')
        append("total,").append(p.total).append('\n')
        append("updated,").append(p.updatedMs).append('\n')
        for ((i, t) in p.done.entries.sortedBy { it.key }) append("done,").append(i).append(',').append(t).append('\n')
    }

    /** Reads what [encode] wrote; null when it isn't a progress file. Lines it can't read are skipped. */
    fun decode(text: String): MissionProgress? {
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.firstOrNull() != HEAD) return null
        var key: String? = null; var name = ""; var total = 0; var updated = 0L
        val done = LinkedHashMap<Int, Long>()
        for (l in lines.drop(1)) runCatching {
            when {
                l.startsWith("key,") -> key = l.removePrefix("key,")
                l.startsWith("name,") -> name = l.removePrefix("name,")
                l.startsWith("total,") -> total = l.removePrefix("total,").toInt()
                l.startsWith("updated,") -> updated = l.removePrefix("updated,").toLong()
                l.startsWith("done,") -> { val c = l.split(','); done[c[1].toInt()] = c[2].toLong() }
            }
        }
        val k = key ?: return null
        if (total <= 0) return null
        return MissionProgress(k, name, total, done.filterKeys { it in 0 until total }, updated)
    }

    /** [p] with spots [indexes] marked done at [nowMs] (spots already done keep their time). */
    fun merge(p: MissionProgress, indexes: Map<Int, Long>, nowMs: Long): MissionProgress {
        val add = indexes.filterKeys { it in 0 until p.total && it !in p.done }
        return if (add.isEmpty()) p else p.copy(done = p.done + add, updatedMs = nowMs)
    }
}
