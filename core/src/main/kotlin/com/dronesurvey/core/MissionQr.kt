package com.dronesurvey.core

import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Scan from planner without Wi-Fi (docs/MISSION_TRANSFER.md, "Without Wi-Fi: the mission in the QR code itself", format DSQ1):
 * the planner shows the mission itself in one QR code, or in a numbered series of codes. Each code's text is
 * `DSQ1:<part>/<total>:<sha256>:<size>:<name>:<chunk>`; the chunks joined in order are the mission compressed with raw
 * DEFLATE and written in base64url without padding. The result is only text: the caller opens it with the same reader and
 * review as a file from storage, so nothing here can fly anything.
 */
object MissionQr {
    const val VERSION = 1
    /** The most the phone takes once unpacked (contract: 5 MB cap). */
    const val MAX_BYTES = 5 * 1024 * 1024
    /** A sanity limit on the number of codes in one series (the planner offers at most 120). */
    const val MAX_PARTS = 999

    const val NOT_OURS = "That QR code isn't a DroneSurvey mission code."
    const val NEWER = "That code is from a newer planner. Update the app to read it."
    const val TOO_BIG = "That mission is too big for the phone (over 5 MB)."
    const val FAILED_CHECK = "The mission didn't pass its check after scanning, so it wasn't opened. Scan the codes again."

    /** One code, read. [index] counts from 1. */
    data class Part(val index: Int, val total: Int, val sha256: String, val size: Int, val name: String, val chunk: String) {
        /** The file name shown and kept: the URL-safe name with the mission extension. */
        val fileName: String get() = "$name.${MissionFormat.EXTENSION}"
    }

    sealed interface Read {
        data class Ok(val part: Part) : Read
        /** A code that isn't ours, from a newer planner, or too big: worth telling the pilot. */
        data class Refused(val message: String) : Read
        /** Looks like ours but doesn't read cleanly: skipped without a word, never guessed. */
        data object Damaged : Read
    }

    private val CODE = Regex("""^DSQ1:([1-9][0-9]{0,2})/([1-9][0-9]{0,2}):([0-9a-f]{64}):([1-9][0-9]{0,9}):([A-Za-z0-9_-]{1,64}):([A-Za-z0-9_-]+)$""")
    private val NEWER_CODE = Regex("""^DSQ([0-9]{1,4}):""")

    /** True for any text that claims to be a DSQ code (of any version). */
    fun looksLikeOurs(text: String): Boolean = text.trim().startsWith("DSQ")

    /** Reads one scanned text. */
    fun read(raw: String): Read {
        val text = raw.trim()
        if (!text.startsWith("DSQ")) return Read.Refused(NOT_OURS)
        val m = CODE.matchEntire(text)
        if (m == null) {
            val v = NEWER_CODE.find(text)?.groupValues?.get(1)?.toIntOrNull()
            return if (v != null && v > VERSION) Read.Refused(NEWER) else Read.Damaged
        }
        val (p, t, sha, sizeText, name, chunk) = m.destructured
        val index = p.toInt()
        val total = t.toInt()
        if (index > total || total > MAX_PARTS) return Read.Damaged
        val size = sizeText.toLong()
        if (size > MAX_BYTES) return Read.Refused(TOO_BIG)
        return Read.Ok(Part(index, total, sha, size.toInt(), name, chunk))
    }

    /** The parts still to come for the scanner screen: "1-3, 5, 9-12", at most [max] groups, then "and more". */
    fun missingText(missing: List<Int>, max: Int = 6): String {
        if (missing.isEmpty()) return ""
        val groups = mutableListOf<String>()
        var start = missing[0]
        var prev = start
        fun flush() { groups += if (start == prev) "$start" else "$start-$prev" }
        for (n in missing.drop(1)) { if (n == prev + 1) prev = n else { flush(); start = n; prev = n } }
        flush()
        return if (groups.size <= max) groups.joinToString(", ") else groups.take(max).joinToString(", ") + " and more"
    }

    sealed interface Unpacked {
        data class Ok(val text: String, val fileName: String) : Unpacked
        data class Failed(val message: String) : Unpacked
    }

    /**
     * Joins the slices in order, decodes base64url, inflates (refusing more than [MAX_BYTES] or more than the size the codes
     * promise), and checks the size and SHA-256 against what every code says.
     */
    fun unpack(parts: List<Part>): Unpacked {
        if (parts.isEmpty()) return Unpacked.Failed(FAILED_CHECK)
        val first = parts[0]
        val sorted = parts.sortedBy { it.index }
        if (sorted.size != first.total || sorted.withIndex().any { (i, q) -> q.index != i + 1 || q.total != first.total ||
                q.sha256 != first.sha256 || q.size != first.size || q.name != first.name }) return Unpacked.Failed(FAILED_CHECK)
        val len = sorted[0].chunk.length
        if (sorted.dropLast(1).any { it.chunk.length != len } || sorted.last().chunk.length > len) return Unpacked.Failed(FAILED_CHECK)
        val blob = sorted.joinToString("") { it.chunk }
        val deflated = try { Base64.getUrlDecoder().decode(blob) } catch (e: IllegalArgumentException) { return Unpacked.Failed(FAILED_CHECK) }
        val bytes = when (val r = inflateRaw(deflated, minOf(first.size, MAX_BYTES))) {
            is Inflated.Ok -> r.bytes
            Inflated.TooBig -> return Unpacked.Failed(if (first.size >= MAX_BYTES) TOO_BIG else FAILED_CHECK)
            Inflated.Bad -> return Unpacked.Failed(FAILED_CHECK)
        }
        if (bytes.size != first.size || MissionTransfer.sha256Hex(bytes) != first.sha256) return Unpacked.Failed(FAILED_CHECK)
        return Unpacked.Ok(String(bytes, Charsets.UTF_8), first.fileName)
    }

    sealed interface Inflated {
        class Ok(val bytes: ByteArray) : Inflated
        data object TooBig : Inflated
        data object Bad : Inflated
    }

    /** Raw DEFLATE (RFC 1951, no header) back to bytes, stopping as soon as the output would pass [cap]. */
    fun inflateRaw(data: ByteArray, cap: Int = MAX_BYTES): Inflated {
        val inf = Inflater(true)
        try {
            // with nowrap, zlib may want one extra byte past the end of the stream
            inf.setInput(data.copyOf(data.size + 1))
            val out = java.io.ByteArrayOutputStream(minOf(cap, 64 * 1024).coerceAtLeast(16))
            val buf = ByteArray(16 * 1024)
            while (!inf.finished()) {
                val n = try { inf.inflate(buf) } catch (e: DataFormatException) { return Inflated.Bad }
                if (n == 0) {
                    if (inf.finished()) break
                    if (inf.needsInput() || inf.needsDictionary()) return Inflated.Bad
                    continue
                }
                if (out.size() + n > cap) return Inflated.TooBig
                out.write(buf, 0, n)
            }
            return Inflated.Ok(out.toByteArray())
        } finally {
            inf.end()
        }
    }
}

/**
 * Collects the codes of one mission as the camera reads them: parts in any order, repeats ignored, a damaged code skipped,
 * a code for another mission starting over (asking first once more than one part is in). Not thread-safe: feed it from one
 * thread (the scanner's callback runs on the main thread).
 */
class MissionQrCollector {
    sealed interface Event {
        /** A new part was added (or the first part of a mission). */
        data class Progress(val have: Int, val total: Int, val missing: List<Int>) : Event
        /** A part already collected; nothing changed. */
        data object Repeat : Event
        /** A code that didn't read cleanly, or doesn't agree with the others: skipped without a word. */
        data object Skipped : Event
        /** A code worth telling the pilot about (not ours, newer, too big). Nothing collected changed. */
        data class Refused(val message: String) : Event
        /** A code for a different mission while more than one part of this one is in: ask, then [startOver] or keep going. */
        data class OtherMission(val part: MissionQr.Part, val have: Int, val total: Int) : Event
        /** Every part is in and the file passed its check. */
        data class Done(val text: String, val fileName: String) : Event
        /** Every part is in but the file failed its check; everything collected was dropped. */
        data class Failed(val message: String) : Event
    }

    private val parts = HashMap<Int, MissionQr.Part>()
    private var first: MissionQr.Part? = null
    /** Length of every slice but the last, once a slice other than the last has been seen. */
    private var sliceLen = -1
    private var done = false

    val sha256: String? get() = first?.sha256
    val name: String? get() = first?.name
    val size: Int get() = first?.size ?: 0
    val total: Int get() = first?.total ?: 0
    val have: Int get() = parts.size
    val complete: Boolean get() = done

    /** Part numbers still to come, in order. */
    fun missing(): List<Int> { val f = first ?: return emptyList(); return (1..f.total).filter { it !in parts } }

    fun reset() { parts.clear(); first = null; sliceLen = -1; done = false }

    /** Feeds one scanned text. */
    fun offer(text: String): Event = when (val r = MissionQr.read(text)) {
        is MissionQr.Read.Refused -> Event.Refused(r.message)
        MissionQr.Read.Damaged -> Event.Skipped
        is MissionQr.Read.Ok -> offer(r.part)
    }

    /** Drops what was collected and starts on [part]'s mission (after the pilot said yes to OtherMission). */
    fun startOver(part: MissionQr.Part): Event { reset(); return offer(part) }

    private fun offer(p: MissionQr.Part): Event {
        val f = first
        if (f != null && p.sha256 != f.sha256) {
            if (parts.size > 1 && !done) return Event.OtherMission(p, parts.size, f.total)
            return startOver(p)
        }
        if (f != null && (p.total != f.total || p.size != f.size || p.name != f.name)) return Event.Skipped
        if (done) return Event.Repeat
        if (p.index in parts) return Event.Repeat
        // every slice but the last has the same length, and the last is no longer
        if (p.index < p.total) {
            if (sliceLen >= 0 && p.chunk.length != sliceLen) return Event.Skipped
            val last = parts[p.total]
            if (last != null && last.chunk.length > p.chunk.length) return Event.Skipped
        } else if (sliceLen >= 0 && p.chunk.length > sliceLen) return Event.Skipped
        if (p.index < p.total) sliceLen = p.chunk.length
        if (f == null) first = p
        parts[p.index] = p
        if (parts.size < p.total) return Event.Progress(parts.size, p.total, missing())
        return when (val u = MissionQr.unpack(parts.values.toList())) {
            is MissionQr.Unpacked.Ok -> { done = true; Event.Done(u.text, u.fileName) }
            is MissionQr.Unpacked.Failed -> { reset(); Event.Failed(u.message) }
        }
    }
}
