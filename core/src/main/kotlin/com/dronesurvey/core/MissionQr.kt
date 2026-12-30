package com.dronesurvey.core

import java.util.Base64
import kotlin.math.abs
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Scan from planner without Wi-Fi (docs/MISSION_TRANSFER.md, "Without Wi-Fi: the mission in the QR code itself"): the
 * planner shows the mission itself in one QR code, or in a numbered series of codes read in any order.
 *
 * DSQ2 (planner 0.11.9 on): `DSQ2<base45>.`, all in the QR alphanumeric set. The base45 is part, total (varints), a 4-byte
 * mission id and a slice; the slices joined in order are: body kind (0 the file's text, 1 packed JSON), body size, name,
 * the body's SHA-256, then the body compressed with raw DEFLATE. A packed body lists its like objects as columns
 * ({"~t": keys, "c": columns}) and number columns as whole-number steps ({"~d": [decimals, first, steps...]}); it is
 * unpacked here and written out as ordinary mission JSON.
 *
 * DSQ1 (older planners), still read: `DSQ1:<part>/<total>:<sha256>:<size>:<name>:<chunk>`; the chunks joined in order are
 * the mission compressed with raw DEFLATE and written in base64url without padding.
 *
 * The result is only text: the caller opens it with the same reader and review as a file from storage, so nothing here
 * can fly anything.
 */
object MissionQr {
    const val VERSION = 2
    /** The most the phone takes once unpacked (contract: 5 MB cap). */
    const val MAX_BYTES = 5 * 1024 * 1024
    /** A sanity limit on the number of codes in one series (the planner offers at most 120). */
    const val MAX_PARTS = 999

    const val NOT_OURS = "That QR code isn't a DroneSurvey mission code."
    const val NEWER = "That code is from a newer planner. Update the app to read it."
    const val TOO_BIG = "That mission is too big for the phone (over 5 MB)."
    const val FAILED_CHECK = "The mission didn't pass its check after scanning, so it wasn't opened. Scan the codes again."

    /**
     * One code, read. [index] counts from 1. [key] keeps one mission's parts together: the SHA-256 (DSQ1) or the 4-byte id
     * in hex (DSQ2). A DSQ2 part carries no size ([size] 0), and only part 1 shows the [name]. A DSQ1 [chunk] is base64url
     * text; a DSQ2 chunk is the slice's bytes, one character per byte (ISO-8859-1).
     */
    data class Part(val index: Int, val total: Int, val key: String, val size: Int, val name: String?, val chunk: String, val version: Int = 1) {
        /** The file name shown and kept: the URL-safe name with the mission extension. */
        val fileName: String? get() = name?.let { "$it.${MissionFormat.EXTENSION}" }
    }

    sealed interface Read {
        data class Ok(val part: Part) : Read
        /** A code that isn't ours, from a newer planner, or too big: worth telling the pilot. */
        data class Refused(val message: String) : Read
        /** Looks like ours but doesn't read cleanly: skipped without a word, never guessed. */
        data object Damaged : Read
    }

    private val CODE = Regex("""^DSQ1:([1-9][0-9]{0,2})/([1-9][0-9]{0,2}):([0-9a-f]{64}):([1-9][0-9]{0,9}):([A-Za-z0-9_-]{1,64}):([A-Za-z0-9_-]+)$""")
    private val NEWER_CODE = Regex("""^DSQ([0-9]{1,4}):|^DSQ([3-9])""")
    private val NAME = Regex("""[A-Za-z0-9_-]{1,64}""")
    private const val B45 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ ${'$'}%*+-./:"

    /** True for any text that claims to be a DSQ code (of any version). */
    fun looksLikeOurs(text: String): Boolean = text.trim().startsWith("DSQ")

    /** Reads one scanned text. */
    fun read(raw: String): Read {
        val text = raw.trim() // a DSQ2 code ends with "." so base45's space is never at the end
        if (!text.startsWith("DSQ")) return Read.Refused(NOT_OURS)
        if (text.startsWith("DSQ2")) return readV2(text)
        val m = CODE.matchEntire(text)
        if (m == null) {
            val g = NEWER_CODE.find(text)?.groupValues
            val v = (g?.get(1)?.ifEmpty { g[2] })?.toIntOrNull()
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

    private fun readV2(text: String): Read {
        if (text.length < 6 || !text.endsWith(".")) return Read.Damaged
        val f = fromBase45(text.substring(4, text.length - 1)) ?: return Read.Damaged
        val (index, a) = varint(f, 0) ?: return Read.Damaged
        val (total, b) = varint(f, a) ?: return Read.Damaged
        if (index < 1 || index > total || total > MAX_PARTS || f.size <= b + 4) return Read.Damaged
        val key = f.copyOfRange(b, b + 4).toHex()
        val slice = f.copyOfRange(b + 4, f.size)
        if (index == 1 && slice.isNotEmpty() && (slice[0].toInt() and 0xFF) > 1) return Read.Refused(NEWER)
        val name = if (index == 1) header(slice)?.name else null
        return Read.Ok(Part(index, total, key, 0, name, String(slice, Charsets.ISO_8859_1), 2))
    }

    /** base45 (RFC 9285) back to bytes, or null for any other character, an impossible length or a group over range. */
    fun fromBase45(s: String): ByteArray? {
        if (s.length % 3 == 1) return null
        val out = java.io.ByteArrayOutputStream(s.length * 2 / 3)
        var i = 0
        while (i < s.length) {
            val c0 = B45.indexOf(s[i]); val c1 = B45.indexOf(s[i + 1])
            if (c0 < 0 || c1 < 0) return null
            if (i + 2 < s.length) {
                val c2 = B45.indexOf(s[i + 2]); if (c2 < 0) return null
                val n = c0 + c1 * 45 + c2 * 2025
                if (n > 0xffff) return null
                out.write(n shr 8); out.write(n and 0xff)
            } else {
                val n = c0 + c1 * 45
                if (n > 0xff) return null
                out.write(n)
            }
            i += 3
        }
        return out.toByteArray()
    }

    /** A little-endian base-128 number at [at] and the index after it, or null. */
    private fun varint(b: ByteArray, at: Int): Pair<Int, Int>? {
        var n = 0L; var shift = 0
        for (i in at until minOf(b.size, at + 5)) {
            n = n or ((b[i].toLong() and 0x7f) shl shift)
            if (b[i].toInt() and 0x80 == 0) return if (n <= Int.MAX_VALUE) n.toInt() to i + 1 else null
            shift += 7
        }
        return null
    }

    /** The head of a DSQ2 stream: body kind, body size, name, SHA-256 (hex), and where the compressed body starts. */
    private class Head(val kind: Int, val size: Int, val name: String, val sha256: String, val bodyAt: Int)

    private fun header(s: ByteArray): Head? {
        if (s.isEmpty() || s[0] > 1 || s[0] < 0) return null
        val (size, a) = varint(s, 1) ?: return null
        val (len, b) = varint(s, a) ?: return null
        if (len > 64 || s.size < b + len + 32) return null
        val name = String(s, b, len, Charsets.US_ASCII)
        if (!NAME.matches(name)) return null
        val sha = s.copyOfRange(b + len, b + len + 32).toHex()
        return Head(s[0].toInt(), size, name, sha, b + len + 32)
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
                q.key != first.key || q.size != first.size || q.version != first.version || (q.version == 1 && q.name != first.name) }) return Unpacked.Failed(FAILED_CHECK)
        val len = sorted[0].chunk.length
        if (sorted.dropLast(1).any { it.chunk.length != len } || sorted.last().chunk.length > len) return Unpacked.Failed(FAILED_CHECK)
        if (first.version == 2) return unpackV2(sorted.joinToString("") { it.chunk }.toByteArray(Charsets.ISO_8859_1), first.key)
        val blob = sorted.joinToString("") { it.chunk }
        val deflated = try { Base64.getUrlDecoder().decode(blob) } catch (e: IllegalArgumentException) { return Unpacked.Failed(FAILED_CHECK) }
        val bytes = when (val r = inflateRaw(deflated, minOf(first.size, MAX_BYTES))) {
            is Inflated.Ok -> r.bytes
            Inflated.TooBig -> return Unpacked.Failed(if (first.size >= MAX_BYTES) TOO_BIG else FAILED_CHECK)
            Inflated.Bad -> return Unpacked.Failed(FAILED_CHECK)
        }
        if (bytes.size != first.size || MissionTransfer.sha256Hex(bytes) != first.key) return Unpacked.Failed(FAILED_CHECK)
        return Unpacked.Ok(String(bytes, Charsets.UTF_8), first.fileName!!)
    }

    private fun unpackV2(stream: ByteArray, key: String): Unpacked {
        // a body kind this app doesn't know comes from a newer planner: say so, never "scan again" forever
        if (stream.isNotEmpty() && (stream[0].toInt() and 0xFF) > 1) return Unpacked.Failed(NEWER)
        val h = header(stream) ?: return Unpacked.Failed(FAILED_CHECK)
        if (h.size > MAX_BYTES) return Unpacked.Failed(TOO_BIG)
        if (!h.sha256.startsWith(key)) return Unpacked.Failed(FAILED_CHECK)
        val body = when (val r = inflateRaw(stream.copyOfRange(h.bodyAt, stream.size), h.size)) {
            is Inflated.Ok -> r.bytes
            Inflated.TooBig, Inflated.Bad -> return Unpacked.Failed(FAILED_CHECK)
        }
        if (body.size != h.size || MissionTransfer.sha256Hex(body) != h.sha256) return Unpacked.Failed(FAILED_CHECK)
        val text = String(body, Charsets.UTF_8)
        val fileName = "${h.name}.${MissionFormat.EXTENSION}"
        if (h.kind == 0) return Unpacked.Ok(text, fileName)
        val out = try {
            MissionJson.write(unpackJson(MissionJson.parse(text), longArrayOf(MAX_BYTES.toLong())))
        } catch (e: TooBigError) {
            return Unpacked.Failed(TOO_BIG)
        } catch (e: Exception) {
            return Unpacked.Failed(FAILED_CHECK)
        }
        if (out.length > MAX_BYTES) return Unpacked.Failed(TOO_BIG)
        return Unpacked.Ok(out, fileName)
    }

    private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private class TooBigError : Exception()
    /** Powers of ten written out, as the planner divides by exactly the same numbers. */
    private val DEC = doubleArrayOf(1.0, 10.0, 100.0, 1e3, 1e4, 1e5, 1e6, 1e7)
    private const val SAFE = 9007199254740991L // 2^53 - 1

    /**
     * Undoes the planner's packJson (planner/src/core/qrSeries.ts). [budget] counts down the characters the result could
     * take, so a small packed body can't blow up into something huge.
     */
    private fun unpackJson(v: Any?, budget: LongArray): Any? {
        fun spend(n: Int) { budget[0] -= n; if (budget[0] < 0) throw TooBigError() }
        spend(1)
        if (v is List<*>) return v.map { unpackJson(it, budget) }
        if (v !is Map<*, *>) return v
        val keys = v.keys.toList()
        if (keys == listOf("~d")) {
            val d = v["~d"] as? List<*> ?: error("bad column")
            if (d.size < 2 || d.any { it !is Long || it !in -SAFE..SAFE }) error("bad column")
            val k = (d[0] as Long).toInt()
            if (k !in DEC.indices) error("bad column")
            spend(d.size)
            var n = 0L
            return d.drop(1).map {
                n += it as Long
                if (n !in -SAFE..SAFE) error("bad column")
                if (k == 0) n else (n / DEC[k]).let { x -> if (x == Math.floor(x) && abs(x) < 1e15) x.toLong() else x }
            }
        }
        if (keys == listOf("~t", "c")) {
            val names = (v["~t"] as? List<*>)?.map { it as? String ?: error("bad table") } ?: error("bad table")
            val cols = v["c"] as? List<*> ?: error("bad table")
            if (cols.size != names.size || names.isEmpty()) error("bad table")
            val lists = cols.map { unpackJson(it, budget) as? List<*> ?: error("bad table") }
            val rows = lists[0].size
            if (lists.any { it.size != rows }) error("bad table")
            val rowCost = names.sumOf { it.length + 4 }
            return List(rows) { i -> spend(rowCost); LinkedHashMap<String, Any?>().apply { names.forEachIndexed { j, name -> put(name, lists[j][i]) } } }
        }
        return LinkedHashMap<String, Any?>().apply { for ((k, x) in v) { spend((k as String).length + 4); put(k, unpackJson(x, budget)) } }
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

    /** The mission's key (DSQ1 SHA-256, DSQ2 id) once its first code is in. */
    val key: String? get() = first?.key
    /** The mission's name: from any code (DSQ1), or once part 1 is in (DSQ2). */
    val name: String? get() = first?.name ?: parts[1]?.name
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
        if (f != null && p.key != f.key) {
            if (parts.size > 1 && !done) return Event.OtherMission(p, parts.size, f.total)
            return startOver(p)
        }
        if (f != null && (p.total != f.total || p.size != f.size || p.version != f.version || (p.version == 1 && p.name != f.name))) return Event.Skipped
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
