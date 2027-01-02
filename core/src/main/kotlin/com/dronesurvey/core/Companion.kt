package com.dronesurvey.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/*
 * Second phone (companion mode), docs/COMPANION.md. Pure Kotlin: the wire format, pairing, the camera hand-off rules and
 * the requested-path checks. The Android side (sockets, video, screens) is in app/.../companion.
 *
 * Nothing in this file can produce a flight command. The second phone can only ask for camera moves (applied on the main
 * phone, and only while [CameraHandoff] says it holds the camera), drop pins, and send a path that the main pilot reviews.
 */

/** What the pilot lets the second phone do. */
enum class CompanionMode(val wire: String, val label: String, val camera: Boolean, val shutter: Boolean, val sub: String) {
    VIEW("view", "View only", false, false, "Watch, drop pins, suggest paths"),
    SHARED("shared", "Shared camera", true, false, "Also gimbal tilt and zoom"),
    FULL("full", "Full remote camera", true, true, "Also photo, video and photo/video switch");

    companion object { fun of(s: String?): CompanionMode? = entries.firstOrNull { it.wire == s } }
}

/** One message on the link: a JSON control message or a JPEG video frame. */
sealed class CompanionFrame {
    data class Json(val msg: Map<String, Any?>) : CompanionFrame() { val type: String? get() = msg["t"] as? String }
    class Video(val jpeg: ByteArray) : CompanionFrame()
    /** Live stream: raw video bytes as DJI's feed delivered them, and when the main phone got them (its wall clock, ms). */
    class Live(val atMs: Long, val data: ByteArray) : CompanionFrame()
}

/**
 * The frame format: 1 byte type ('J', 'V' or 'H'), 4 bytes big-endian length, then the payload. 'H' (live stream) is
 * 8 bytes of time then the video bytes; the main phone only sends it to a second phone whose hello says "live": 1, so an
 * older second phone never sees a type it doesn't know.
 */
object CompanionWire {
    /** 2: the link is TLS, pinned to the main phone's key (docs/COMPANION.md, "Pairing"). */
    const val PROTOCOL = 2
    const val DEFAULT_PORT = 47470
    const val LAST_PORT = 47479
    const val MAX_PAYLOAD = 512 * 1024
    private const val J = 'J'.code
    private const val V = 'V'.code
    private const val H = 'H'.code

    fun write(out: DataOutputStream, f: CompanionFrame) {
        val (type, bytes) = when (f) {
            is CompanionFrame.Json -> J to CompanionJson.write(f.msg).toByteArray(Charsets.UTF_8)
            is CompanionFrame.Video -> V to f.jpeg
            is CompanionFrame.Live -> H to java.nio.ByteBuffer.allocate(8 + f.data.size).putLong(f.atMs).put(f.data).array()
        }
        require(bytes.size <= MAX_PAYLOAD) { "frame too big" }
        synchronized(out) {
            out.writeByte(type); out.writeInt(bytes.size); out.write(bytes); out.flush()
        }
    }

    /** Reads one frame. Null at a clean end of the stream; throws [IOException] for a broken or hostile one. */
    fun read(input: DataInputStream): CompanionFrame? {
        val type = input.read()
        if (type < 0) return null
        val n = try { input.readInt() } catch (e: EOFException) { return null }
        if (n < 0 || n > MAX_PAYLOAD) throw IOException("bad frame length $n")
        val b = ByteArray(n); input.readFully(b)
        return when (type) {
            J -> {
                val v = try { MissionJson.parse(String(b, Charsets.UTF_8)) } catch (e: MissionJson.JsonError) { throw IOException("bad message: ${e.message}") }
                @Suppress("UNCHECKED_CAST")
                CompanionFrame.Json((v as? Map<String, Any?>) ?: throw IOException("message isn't an object"))
            }
            V -> CompanionFrame.Video(b)
            H -> {
                if (n < 8) throw IOException("short live frame")
                CompanionFrame.Live(java.nio.ByteBuffer.wrap(b, 0, 8).long, b.copyOfRange(8, n))
            }
            else -> throw IOException("unknown frame type $type")
        }
    }

    fun msg(type: String, vararg fields: Pair<String, Any?>): CompanionFrame.Json = CompanionFrame.Json(linkedMapOf<String, Any?>("t" to type).apply { putAll(fields) })
}

/** Compact JSON for the link (the mission writer indents, which wastes bytes 5 times a second). */
object CompanionJson {
    fun write(v: Any?): String = StringBuilder().also { w(v, it) }.toString()
    private fun w(v: Any?, b: StringBuilder) {
        when (v) {
            null -> b.append("null")
            is String -> b.append(SurveyRecords.jsonString(v))
            is Boolean -> b.append(v)
            is Int, is Long -> b.append(v)
            is Number -> { val d = v.toDouble(); if (!d.isFinite()) b.append("null") else b.append(SurveyRecords.fmt(d, 7)) }
            is Map<*, *> -> { b.append('{'); var first = true; for ((k, x) in v) { if (!first) b.append(','); first = false; b.append(SurveyRecords.jsonString(k.toString())).append(':'); w(x, b) }; b.append('}') }
            is List<*> -> { b.append('['); v.forEachIndexed { i, x -> if (i > 0) b.append(','); w(x, b) }; b.append(']') }
            is DoubleArray -> w(v.toList(), b)
            else -> b.append(SurveyRecords.jsonString(v.toString()))
        }
    }
}

/** Typed reads from a message map. */
object Msg {
    fun str(m: Map<String, Any?>, k: String): String? = m[k] as? String
    fun num(m: Map<String, Any?>, k: String): Double? = (m[k] as? Number)?.toDouble()?.takeIf { it.isFinite() }
    fun int(m: Map<String, Any?>, k: String): Int? = num(m, k)?.roundToInt()
    fun bool(m: Map<String, Any?>, k: String): Boolean? = m[k] as? Boolean
    fun latLon(m: Map<String, Any?>, lat: String, lon: String): LatLon? {
        val a = num(m, lat) ?: return null; val o = num(m, lon) ?: return null
        return LatLon(a, o).takeIf { it.valid }
    }
}

/**
 * How to reach a main phone: what its QR holds, and what it hands out over Bluetooth and the local network.
 * [code] is the one-time code (QR and typed only; empty when the phone was found nearby, so the pilot is asked instead).
 * [fp] is the SHA-256 of the main phone's TLS certificate, [ssid]/[pass] the Wi-Fi it opened itself when it had none.
 */
data class PairInfo(val addresses: List<String>, val port: Int, val code: String, val name: String,
                    val fp: String? = null, val ssid: String? = null, val pass: String? = null, val wpa3: Boolean = false) {
    fun toQr(): String = "dscompanion:${CompanionWire.PROTOCOL}?a=${addresses.joinToString(",")}&p=$port&c=$code&n=${enc(name)}" +
        (fp?.let { "&f=$it" } ?: "") + (if (ssid != null && pass != null) "&s=${enc(ssid)}&w=${enc(pass)}" + (if (wpa3) "&k=3" else "") else "")

    /** The same without the one-time code: what the main phone tells phones nearby. */
    fun nearby(): PairInfo = copy(code = "")

    companion object {
        /** Reads a scanned QR (or what a main phone nearby handed out). Null for anything that isn't a DroneSurvey pairing code
         *  this version understands, with at least one private address or its own Wi-Fi. */
        fun fromQr(text: String): PairInfo? {
            val t = text.trim()
            if (!t.startsWith("dscompanion:")) return null
            val rest = t.removePrefix("dscompanion:")
            val version = rest.substringBefore('?').toIntOrNull() ?: return null
            if (version != CompanionWire.PROTOCOL) return null
            val q = rest.substringAfter('?', "").split('&').mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            val addrs = q["a"]?.split(',')?.map { it.trim() }?.filter { Pairing.isPrivateIpv4(it) }?.take(4).orEmpty()
            val port = q["p"]?.toIntOrNull()?.takeIf { it in CompanionWire.DEFAULT_PORT..CompanionWire.LAST_PORT } ?: return null
            val code = q["c"].orEmpty().takeIf { it.isEmpty() || Pairing.isCode(it) } ?: return null
            val fp = q["f"]?.lowercase()?.takeIf { f -> f.length == 64 && f.all { it in '0'..'9' || it in 'a'..'f' } }
            val ssid = q["s"]?.let { dec(it) }?.takeIf { it.length in 1..32 }
            val pass = q["w"]?.let { dec(it) }?.takeIf { it.length in 8..63 }
            if (addrs.isEmpty() && (ssid == null || pass == null)) return null
            return PairInfo(addrs, port, code, dec(q["n"] ?: "").take(40), fp, ssid?.takeIf { pass != null }, pass?.takeIf { ssid != null }, q["k"] == "3")
        }

        /** An older main phone's QR: the app on one of the two phones needs updating. */
        fun olderVersion(text: String): Boolean = text.trim().removePrefix("dscompanion:").substringBefore('?').toIntOrNull()?.let { it < CompanionWire.PROTOCOL } == true &&
            text.trim().startsWith("dscompanion:")

        /** Typed in by hand: "192.168.43.1" or "192.168.43.1:47471", and the code. */
        fun typed(address: String, code: String): PairInfo? {
            val a = address.trim()
            val host = a.substringBefore(':')
            val port = if (a.contains(':')) a.substringAfter(':').toIntOrNull() ?: return null else CompanionWire.DEFAULT_PORT
            if (!Pairing.isPrivateIpv4(host) || port !in CompanionWire.DEFAULT_PORT..CompanionWire.LAST_PORT) return null
            val c = code.trim().replace(" ", "")
            if (!Pairing.isCode(c)) return null
            return PairInfo(listOf(host), port, c, "")
        }

        private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String): String = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault("")
    }
}

object Pairing {
    private val rnd = SecureRandom()
    /** A fresh 6-digit code (leading zeros kept). */
    fun newCode(): String = String.format(Locale.ROOT, "%06d", rnd.nextInt(1_000_000))
    fun isCode(s: String): Boolean = s.length == 6 && s.all { it in '0'..'9' }
    /** A random key the main phone gives a second phone the pilot allowed, so it joins again without asking. */
    fun newKey(): String = ByteArray(16).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
    /** Compares two keys in constant time; a missing key never matches. */
    fun sameKey(a: String?, b: String?): Boolean = a != null && b != null && a.isNotEmpty() &&
        java.security.MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    /** Wrong codes before sharing stops and a new code is needed. */
    const val MAX_WRONG_CODES = 5

    /** 10.x, 172.16-31.x and 192.168.x only: the link is for the local network, never the internet. */
    fun isPrivateIpv4(s: String): Boolean {
        val p = s.split('.')
        if (p.size != 4) return false
        val n = p.map { it.toIntOrNull()?.takeIf { v -> v in 0..255 && it == v.toString() } ?: return false }
        return n[0] == 10 || (n[0] == 172 && n[1] in 16..31) || (n[0] == 192 && n[1] == 168)
    }
}

/** Who may move the camera right now. */
enum class CameraHolder { MAIN, SECOND }

/** What the second phone asked the camera to do. */
enum class CameraAsk(val wire: String, val needsShutter: Boolean) {
    TILT("tilt", false), ZOOM("zoom", false), PHOTO("shoot", true), RECORD("rec", true), MODE("cammode", true);
    companion object { fun of(s: String?): CameraAsk? = entries.firstOrNull { it.wire == s } }
}

/**
 * The camera hand-off rules (docs/COMPANION.md, safety rules 2, 3 and 6). Runs on the main phone; the second phone's own
 * idea of who holds the camera is only for its screen. Times are the main phone's clock in milliseconds.
 *
 * The second phone never takes the camera itself. Until the pilot taps Give camera control, its asks are only suggestions
 * the pilot sees. The pilot can give it only while the camera is still (no camera command from the main phone and no
 * gimbal movement from the remote for [BUSY_MS]). After that the second phone's asks go straight to the drone, except
 * while the pilot is moving the camera, when they are dropped (the second phone keeps the camera). The pilot can take it
 * back at any time; View only, link loss and the main app leaving the screen take it back too.
 */
class CameraHandoff {
    data class View(val holder: CameraHolder = CameraHolder.MAIN, val why: String? = null, val asked: Boolean = false)

    var mode: CompanionMode = CompanionMode.VIEW
        private set
    var holder: CameraHolder = CameraHolder.MAIN
        private set
    var why: String? = null
        private set
    /** The second phone asked for the camera and the pilot hasn't answered: shown on the main phone, never a grant. */
    var asked: Boolean = false
        private set
    private var lastMainMs = Long.MIN_VALUE / 2
    private val lastAskMs = HashMap<CameraAsk, Long>()
    /** The last tilt the second phone set, and when, to tell the remote's gimbal wheel apart from its own moves. */
    private var secondTiltDeg: Double? = null
    private var secondTiltMs = Long.MIN_VALUE / 2
    private var lastPitchDeg: Double? = null

    val view: View get() = View(holder, why, asked)

    /** The pilot picked a mode. Dropping to a mode without camera control takes the camera back. */
    fun setMode(m: CompanionMode): Boolean {
        mode = m
        if (!m.camera) asked = false
        return if (!m.camera && holder == CameraHolder.SECOND) { back("Main pilot switched to View only."); true } else false
    }

    /** Any camera or flight command from the main phone: the second phone's asks are dropped for [BUSY_MS]. */
    fun mainActed(nowMs: Long) { lastMainMs = nowMs }

    /** The pilot is moving the camera (or just did). */
    fun mainBusy(nowMs: Long): Boolean = nowMs - lastMainMs < BUSY_MS

    /** The second phone asked for the camera. Only marks the ask for the pilot; returns the line for the second phone. */
    fun ask(): String {
        if (!mode.camera) return "The main pilot has the link on View only."
        if (holder == CameraHolder.SECOND) return "You have the camera."
        asked = true
        return "Asked the pilot for the camera."
    }

    /** The pilot tapped Give camera control. Null when given, else why not. */
    fun give(nowMs: Long): String? {
        if (!mode.camera) return "Pick Shared camera or Full remote camera first."
        if (holder == CameraHolder.SECOND) return null
        if (mainBusy(nowMs)) return "The camera is moving from this phone or the remote. Give it once the camera is still."
        holder = CameraHolder.SECOND; why = null; asked = false
        return null
    }

    /** The pilot took the camera back (or the main app left the screen). True when the second phone had it. */
    fun takeBack(why: String = "Main pilot took the camera back."): Boolean {
        asked = false
        return if (holder == CameraHolder.SECOND) { back(why); true } else false
    }

    /** The second phone gave the camera back. */
    fun release() { asked = false; if (holder == CameraHolder.SECOND) back("Second phone gave the camera back.") }

    /** The link dropped or sharing stopped: all control is back on the main phone at once. */
    fun linkLost(why: String = "Second phone disconnected. All control is back on this phone.") {
        holder = CameraHolder.MAIN; this.why = why; secondTiltDeg = null; asked = false
    }

    /**
     * May the second phone's [ask] go to the drone now? [sentAgeMs]: how old the message was when it arrived (null when
     * unknown, e.g. clocks far apart). Null when allowed, else why not ([NOT_GIVEN] while the pilot hasn't given the
     * camera, [BUSY] while the pilot is moving it). An allowed tilt is remembered for [gimbalReport].
     */
    fun allow(ask: CameraAsk, nowMs: Long, sentAgeMs: Long?, tiltDeg: Double? = null): String? {
        if (!mode.camera) return "The main pilot has the link on View only."
        if (ask.needsShutter && !mode.shutter) return "Photo and video need Full remote camera."
        if (holder != CameraHolder.SECOND) return NOT_GIVEN
        if (sentAgeMs != null && sentAgeMs > STALE_MS) return "Dropped a late command."
        if (mainBusy(nowMs)) return BUSY
        val last = lastAskMs[ask]
        val gap = if (ask.needsShutter) SHUTTER_GAP_MS else MOVE_GAP_MS
        if (last != null && nowMs - last < gap) return TOO_FAST
        lastAskMs[ask] = nowMs
        if (ask == CameraAsk.TILT && tiltDeg != null) { secondTiltDeg = tiltDeg; secondTiltMs = nowMs }
        return null
    }

    /**
     * The gimbal reported a tilt. While the main phone holds the camera any change is the pilot's. While the second phone
     * holds it, a tilt well away from what it last asked for, once the gimbal has had time to get there, is the remote's
     * gimbal wheel. Either way the pilot counts as moving the camera ([mainBusy]); the second phone keeps the camera.
     * True when this report was the pilot moving it with the second phone holding the camera.
     */
    fun gimbalReport(pitchDeg: Double?, reported: Boolean, nowMs: Long): Boolean {
        if (!reported || pitchDeg == null) return false
        val prev = lastPitchDeg; lastPitchDeg = pitchDeg
        if (holder != CameraHolder.SECOND) {
            if (prev != null && abs(pitchDeg - prev) > STILL_DEG) mainActed(nowMs)
            return false
        }
        val asked = secondTiltDeg
        if (asked == null) {
            // the second phone hasn't tilted yet: the first report is the starting point
            secondTiltDeg = pitchDeg; secondTiltMs = nowMs; return false
        }
        if (nowMs - secondTiltMs < SETTLE_MS) return false
        if (abs(pitchDeg - asked) <= WHEEL_DEG) return false
        // the wheel: start counting from here so a wheel held still stops counting as moving
        mainActed(nowMs); secondTiltDeg = pitchDeg; secondTiltMs = nowMs
        return true
    }

    private fun back(w: String) { holder = CameraHolder.MAIN; why = w; secondTiltDeg = null }

    companion object {
        /** After a camera command from the main phone or the remote, the camera counts as in use this long. */
        const val BUSY_MS = 2_000L
        /** A camera command older than this when it arrives is dropped (never replayed late). */
        const val STALE_MS = 1_500L
        /** Tilt and zoom at most 10 a second; photo, video and mode once a second. */
        const val MOVE_GAP_MS = 100L
        const val SHUTTER_GAP_MS = 1_000L
        /** No message from the second phone this long: the link counts as lost. */
        const val LINK_TIMEOUT_MS = 3_000L
        const val SETTLE_MS = 1_500L
        const val WHEEL_DEG = 4.0
        /** A gimbal change bigger than this between two reports, with the main phone holding the camera, is the pilot's. */
        const val STILL_DEG = 0.5
        const val NOT_GIVEN = "The pilot hasn't given you the camera. Sent as a suggestion."
        const val BUSY = "The pilot is moving the camera. Try again in a moment."
        const val TOO_FAST = "Too fast."
    }
}

/** Telemetry for the second phone: what its screen shows, 5 times a second. */
object TelemetryWire {
    /**
     * [auto]: the automated move running on the main phone (its label), or null; the second phone's Stop can end it.
     * [moves]: the pilot lets this second phone ask for short moves.
     */
    fun encode(t: Telemetry, zoom: String?, zoomSteps: List<String>, nowMs: Long, crop: Double = 1.0, auto: String? = null, moves: Boolean = false): CompanionFrame.Json = CompanionWire.msg("tel",
        "ms" to nowMs, "c" to t.connected, "m" to t.model.name, "mn" to t.modelName,
        "la" to t.position?.lat, "lo" to t.position?.lon, "h" to t.heightM?.let { r1(it) },
        "hla" to t.home?.lat, "hlo" to t.home?.lon, "y" to t.aircraftYawDeg?.let { r1(it) },
        "gp" to t.gimbalPitchDeg?.let { r1(it) }, "gr" to t.gimbalPitchReported, "gu" to t.gimbalUpLimitDeg, "gy" to t.gimbalYawDeg?.let { r1(it) },
        "vn" to r1(t.velN), "ve" to r1(t.velE), "vd" to r1(t.velD),
        "f" to t.flying, "mo" to t.motorsOn, "gps" to t.gpsLevel, "sat" to t.satellites, "b" to t.batteryPct,
        "ul" to t.uplinkPct, "dl" to t.downlinkPct, "gh" to t.goingHome, "ld" to t.landing,
        "cm" to t.cameraMode.name, "rec" to t.recording, "rs" to t.recordingSec, "ft" to t.flightTimeSec,
        "w" to t.windWarning, "tl" to t.flightTimeLeftSec,
        "z" to zoom, "zs" to zoomSteps, "zc" to crop, "au" to auto, "mv" to moves,
    )

    fun decode(m: Map<String, Any?>): Telemetry {
        val pos = Msg.latLon(m, "la", "lo"); val home = Msg.latLon(m, "hla", "hlo")
        return Telemetry(
            connected = Msg.bool(m, "c") == true, stateFresh = Msg.bool(m, "c") == true,
            model = runCatching { DroneModel.valueOf(Msg.str(m, "m") ?: "") }.getOrDefault(DroneModel.OTHER), modelName = Msg.str(m, "mn"),
            position = pos, heightM = Msg.num(m, "h"), home = home, homeSet = home != null, aircraftYawDeg = Msg.num(m, "y"),
            gimbalPitchDeg = Msg.num(m, "gp"), gimbalPitchReported = Msg.bool(m, "gr") == true, gimbalUpLimitDeg = Msg.num(m, "gu") ?: 0.0,
            gimbalYawDeg = Msg.num(m, "gy"),
            velN = Msg.num(m, "vn") ?: 0.0, velE = Msg.num(m, "ve") ?: 0.0, velD = Msg.num(m, "vd") ?: 0.0,
            flying = Msg.bool(m, "f") == true, motorsOn = Msg.bool(m, "mo") == true, gpsLevel = Msg.int(m, "gps"), satellites = Msg.int(m, "sat"),
            batteryPct = Msg.int(m, "b"), uplinkPct = Msg.int(m, "ul"), downlinkPct = Msg.int(m, "dl"),
            goingHome = Msg.bool(m, "gh") == true, landing = Msg.bool(m, "ld") == true,
            cameraMode = runCatching { CameraMode.valueOf(Msg.str(m, "cm") ?: "") }.getOrDefault(CameraMode.VIDEO),
            recording = Msg.bool(m, "rec") == true, recordingSec = Msg.int(m, "rs") ?: 0, flightTimeSec = Msg.int(m, "ft") ?: 0,
            windWarning = Msg.int(m, "w"), flightTimeLeftSec = Msg.int(m, "tl"),
            timestampMs = (Msg.num(m, "ms") ?: 0.0).toLong(),
        )
    }

    fun zoom(m: Map<String, Any?>): String? = Msg.str(m, "z")
    fun auto(m: Map<String, Any?>): String? = Msg.str(m, "au")?.take(80)
    fun moves(m: Map<String, Any?>): Boolean = Msg.bool(m, "mv") == true
    /** The main phone's view crop (1 = none): the copied video is the uncropped picture, so the second phone crops it the same way. */
    fun crop(m: Map<String, Any?>): Double = (Msg.num(m, "zc") ?: 1.0).coerceIn(1.0, 8.0)
    fun zoomSteps(m: Map<String, Any?>): List<String> = (m["zs"] as? List<*>)?.mapNotNull { it as? String }?.take(20).orEmpty()

    private fun r1(d: Double) = (d * 10).roundToLong() / 10.0
}

/** A flight path the second phone suggests. Only a suggestion: it moves nothing until the main pilot reviews it. */
data class PathRequest(val id: String, val points: List<LatLon>, val aglM: Double, val from: String, val note: String = "") {
    val lengthM: Double get() = points.zipWithNext().sumOf { (a, b) -> Geo.distanceM(a, b) }

    fun toMsg(): CompanionFrame.Json = CompanionWire.msg("path", "id" to id, "points" to points.map { listOf(it.lat, it.lon) }, "aglM" to aglM, "note" to note)

    companion object {
        const val MIN_POINTS = 2
        const val MAX_POINTS = 20
        const val MIN_AGL_M = 20.0
        const val MAX_AGL_M = 120.0
        const val DEFAULT_AGL_M = 40.0
        /** Every point within this of the drone's home point. */
        const val MAX_FROM_HOME_M = 2_000.0
        const val MAX_LENGTH_M = 3_000.0

        /** Reads a request off the link. Null when it isn't one. Checking it against home is [problem]'s job. */
        fun fromMsg(m: Map<String, Any?>, from: String): PathRequest? {
            val id = Msg.str(m, "id")?.take(40)?.takeIf { it.isNotBlank() } ?: return null
            val pts = (m["points"] as? List<*>)?.take(MAX_POINTS + 1)?.mapNotNull { p ->
                val l = p as? List<*> ?: return@mapNotNull null
                val a = (l.getOrNull(0) as? Number)?.toDouble(); val o = (l.getOrNull(1) as? Number)?.toDouble()
                if (a == null || o == null) null else LatLon(a, o).takeIf { it.valid }
            } ?: return null
            val agl = Msg.num(m, "aglM") ?: DEFAULT_AGL_M
            return PathRequest(id, pts, agl, from.take(40), Msg.str(m, "note")?.take(120) ?: "")
        }

        /** Why this request can't be reviewed, or null. */
        fun problem(r: PathRequest, home: LatLon?): String? = when {
            r.points.size < MIN_POINTS -> "A path needs at least $MIN_POINTS points."
            r.points.size > MAX_POINTS -> "A path can have at most $MAX_POINTS points."
            r.aglM < MIN_AGL_M || r.aglM > MAX_AGL_M -> "The height must be ${Units.ft(MIN_AGL_M)} to ${Units.ft(MAX_AGL_M)} above the ground."
            r.lengthM > MAX_LENGTH_M -> "The path is ${Units.distance(r.lengthM)} long; ${Units.distance(MAX_LENGTH_M)} at most."
            home == null || !home.valid -> "The drone has no home point yet, so the path can't be checked."
            r.points.any { Geo.distanceM(home, it) > MAX_FROM_HOME_M } -> "Part of the path is more than ${Units.distance(MAX_FROM_HOME_M)} from the home point."
            else -> null
        }
    }
}

/** How a check came out. UNKNOWN means the app has no data for it: never treat it as fine. */
enum class CheckStatus(val label: String) { OK("OK"), CAUTION("Caution"), PROBLEM("Problem"), UNKNOWN("Unknown") }

/** One line of the path review: what it says, how sure, and where the figure came from. */
data class CheckLine(val title: String, val status: CheckStatus, val text: String, val source: String)

/**
 * The requested-path checks (docs/COMPANION.md, "Path checks"). Every figure is an estimate with its source; anything the
 * app has no data for is [CheckStatus.UNKNOWN]. Ground heights come from a lookup the app fills in first ([lookups]).
 */
object PathCheck {
    /** Ground lookups are shared per grid cell this size, so a path needs at most a couple of hundred. */
    const val CELL_M = 25.0
    const val PATH_SAMPLE_M = 20.0
    const val MAX_PATH_SAMPLES = 60
    const val LOS_POINTS = 10
    const val LOS_STEPS = 8
    const val EYE_M = 1.5
    /** Assumed return speed for the battery estimate (slower than DJI's usual return, so the estimate leans safe). */
    const val RETURN_MS = 5.0
    const val RESERVE_S = 180
    const val MIN_CLEARANCE_M = 15.0
    private const val GROUND = "Ground clearance"

    data class Input(
        val request: PathRequest,
        val home: LatLon?,
        val drone: LatLon?,
        val pilot: LatLon?,
        val flightTimeLeftSec: Int?,
        val batteryPct: Int?,
        val windWarning: Int?,
    )

    fun cellKey(p: LatLon): String {
        val d = CELL_M / 111_320.0
        return "${(p.lat / d).roundToLong()},${(p.lon / d).roundToLong()}"
    }

    /** Points along the path, about every [PATH_SAMPLE_M], with each requested point included. */
    fun samples(points: List<LatLon>): List<Pair<LatLon, Int>> {
        if (points.size < 2) return points.mapIndexed { i, p -> p to i }
        val total = points.zipWithNext().sumOf { (a, b) -> Geo.distanceM(a, b) }
        val step = max(PATH_SAMPLE_M, total / MAX_PATH_SAMPLES)
        val out = ArrayList<Pair<LatLon, Int>>()
        for (i in 0 until points.size - 1) {
            val a = points[i]; val b = points[i + 1]
            val d = Geo.distanceM(a, b)
            val n = max(1, ceil(d / step).toInt())
            for (k in 0 until n) out += lerp(a, b, k.toDouble() / n) to i
        }
        out += points.last() to points.size - 2
        return out
    }

    /** Every place whose ground height the checks need (the app looks these up, then calls [run]). */
    fun lookups(input: Input): List<LatLon> {
        val pts = ArrayList<LatLon>()
        pts += input.request.points
        pts += samples(input.request.points).map { it.first }
        val pilot = input.pilot
        if (pilot != null) {
            pts += pilot
            for (t in losTargets(input.request.points)) for (k in 1 until LOS_STEPS) pts += lerp(pilot, t, k.toDouble() / LOS_STEPS)
        }
        input.home?.let { pts += it }
        return pts.distinctBy { cellKey(it) }
    }

    private fun losTargets(points: List<LatLon>): List<LatLon> {
        val s = samples(points).map { it.first }
        if (s.size <= LOS_POINTS) return s
        return (0 until LOS_POINTS).map { s[(it * (s.size - 1)) / (LOS_POINTS - 1)] }
    }

    /**
     * Height above sea level the drone would fly at [p] on leg [leg]: [PathRequest.aglM] over the ground at each requested
     * point, straight lines between them (the field builder follows the terrain more closely, so this leans low). Null when
     * a point's ground is unknown.
     */
    private fun flyAt(p: LatLon, leg: Int, pts: List<LatLon>, agl: Double, ground: (LatLon) -> Double?): Double? {
        val a = pts[leg]; val b = pts[min(leg + 1, pts.size - 1)]
        val ga = ground(a) ?: return null; val gb = ground(b) ?: return null
        val d = Geo.distanceM(a, b)
        val f = if (d < 0.01) 0.0 else (Geo.distanceM(a, p) / d).coerceIn(0.0, 1.0)
        return ga + agl + (gb - ga) * f
    }

    fun run(input: Input, ground: (LatLon) -> Double?): List<CheckLine> {
        val r = input.request
        val pts = r.points
        val out = ArrayList<CheckLine>()
        val lidar = "USGS 3DEP lidar ground heights (bare earth)"

        // ---- ground clearance ----
        val smp = samples(pts)
        var minClear: Double? = null; var unknown = 0
        for ((p, leg) in smp) {
            val g = ground(p); val fly = flyAt(p, leg, pts, r.aglM, ground)
            if (g == null || fly == null) { unknown++; continue }
            val c = fly - g
            minClear = minClear?.let { min(it, c) } ?: c
        }
        out += when {
            minClear == null -> CheckLine(GROUND, CheckStatus.UNKNOWN, "No ground heights for this path (no signal, outside the US, or no offline heights here).", lidar)
            else -> {
                val partial = if (unknown > 0) " $unknown of ${smp.size} spots along it had no ground height." else ""
                val st = when { minClear < MIN_CLEARANCE_M -> CheckStatus.PROBLEM; unknown > 0 -> CheckStatus.CAUTION; else -> CheckStatus.OK }
                CheckLine(GROUND, st, "${if (minClear < 0) "Goes about ${Units.ft(-minClear)} below the ground" else "Lowest about ${Units.ft(minClear)} above the ground"}, checked every ${Units.ft(max(PATH_SAMPLE_M, r.lengthM / MAX_PATH_SAMPLES))} (estimate).$partial", lidar)
            }
        }

        // ---- heights above takeoff (the mission review refuses anything over 400 ft) ----
        val gHome = input.home?.let(ground)
        if (gHome != null) {
            val alts = pts.mapNotNull { p -> ground(p)?.let { it + r.aglM - gHome } }
            if (alts.size == pts.size) {
                val lo = alts.min(); val hi = alts.max()
                val st = if (hi > MissionCheck.MAX_ALT_M) CheckStatus.PROBLEM else CheckStatus.OK
                out += CheckLine("Height above takeoff", st, "From ${Units.ft(lo)} to ${Units.ft(hi)} (the app allows up to 400 ft; legs above are refused).", lidar)
            }
        }

        // ---- trees, buildings, other obstacles: no data ----
        out += CheckLine("Trees and buildings", CheckStatus.UNKNOWN, "Not checked. The app has no tree or building heights, so clearance above them is unknown.", "None: lidar ground is bare earth")
        out += CheckLine("Obstacles on the path", CheckStatus.UNKNOWN, "Not estimated. There is no obstacle data to give a chance from.", "None")

        // ---- wind ----
        out += when (input.windWarning) {
            0 -> CheckLine("Wind", CheckStatus.OK, "No wind warning at the drone now. Wind along the path isn't known.", "DJI flight controller wind warning")
            1 -> CheckLine("Wind", CheckStatus.CAUTION, "DJI warns of strong wind at the drone now. The return may take longer than estimated.", "DJI flight controller wind warning")
            2 -> CheckLine("Wind", CheckStatus.PROBLEM, "DJI warns of very strong wind at the drone now.", "DJI flight controller wind warning")
            else -> CheckLine("Wind", CheckStatus.UNKNOWN, "The drone hasn't reported wind.", "DJI flight controller wind warning")
        }

        // ---- battery ----
        val legs = pts.zipWithNext().sumOf { (a, b) -> max(1, ceil(Geo.distanceM(a, b) / LegSupervisor.MAX_LEG_M).toInt()) }
        val approach = input.drone?.let { Geo.distanceM(it, pts.first()) } ?: 0.0
        val back = input.home?.let { Geo.distanceM(pts.last(), it) } ?: 0.0
        // the slow cap, so the battery estimate stays on the safe side whatever top speed is picked
        val pathS = (r.lengthM + approach) / StickCommand.MAX_HORIZONTAL_MS + (legs + 1) * MissionCheck.SECONDS_PER_LEG
        val needS = (pathS + back / RETURN_MS).roundToInt()
        val left = input.flightTimeLeftSec
        val battSrc = "DJI's flight time left, and the app's estimate (3 m/s legs, 15 s a leg, return at an assumed 5 m/s)"
        out += if (left == null || left <= 0) {
            val pct = input.batteryPct?.let { " Battery is at $it%." } ?: ""
            CheckLine("Battery", CheckStatus.UNKNOWN, "About ${Units.clock(needS)} to fly it and come back (estimate), but the drone hasn't reported its flight time left.$pct", battSrc)
        } else {
            val margin = left - needS
            val st = when { margin < 0 -> CheckStatus.PROBLEM; margin < RESERVE_S -> CheckStatus.CAUTION; else -> CheckStatus.OK }
            val tail = if (margin < 0) "That's ${Units.clock(-margin)} more than DJI says is left." else "Leaves about ${Units.clock(margin)} spare."
            CheckLine("Battery", st, "About ${Units.clock(needS)} to fly it and come back (estimate); DJI says ${Units.clock(left)} of flight left. $tail", battSrc)
        }

        // ---- line of sight from the pilot, terrain only ----
        val pilot = input.pilot
        val gp = pilot?.let(ground)
        out += if (pilot == null || gp == null) {
            CheckLine("Line of sight", CheckStatus.UNKNOWN, if (pilot == null) "The phone's position isn't known." else "No ground height where you stand.", "USGS lidar bare earth; phone GPS")
        } else {
            val eye = gp + EYE_M
            var clear = 0; var blocked = 0; var unk = 0
            val targets = losTargets(pts)
            val legOf = smp.associate { cellKey(it.first) to it.second }
            for (t in targets) {
                val fly = flyAt(t, legOf[cellKey(t)] ?: 0, pts, r.aglM, ground)
                if (fly == null) { unk++; continue }
                var hidden = false; var gap = false
                for (k in 1 until LOS_STEPS) {
                    val f = k.toDouble() / LOS_STEPS
                    val g = ground(lerp(pilot, t, f))
                    if (g == null) { gap = true; continue }
                    if (g > eye + (fly - eye) * f) { hidden = true; break }
                }
                when { hidden -> blocked++; gap -> unk++; else -> clear++ }
            }
            val n = targets.size
            val st = when { blocked > 0 -> CheckStatus.CAUTION; unk > 0 -> CheckStatus.UNKNOWN; else -> CheckStatus.OK }
            val more = if (unk > 0) " $unk couldn't be checked." else ""
            CheckLine("Line of sight", st, "Terrain is clear between you and the drone at $clear of $n spots along the path${if (blocked > 0) "; hills block $blocked" else ""}.$more Trees and buildings aren't counted, so the real view can only be worse.",
                "USGS lidar bare earth; phone GPS, eye height 1.5 m")
        }
        return out
    }

    fun lerp(a: LatLon, b: LatLon, f: Double): LatLon = LatLon(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f)

    /**
     * The lines mission [m], made from a suggested path, keeps for its review ([Mission.pathChecks]). First, ground heights [m]
     * was built without: those spots' heights are only above the takeoff, which the clearance check can't see. Then every problem
     * and caution and an unknown ground clearance, worst first. [lines] null: the checks never finished.
     */
    fun forReview(lines: List<CheckLine>?, m: Mission): List<String> {
        val all = lines.orEmpty()
        val missing = m.route.count { it.groundM == null }
        val heights = when {
            m.takeoff.groundM == null -> listOf("Unknown · Takeoff ground height: Not known, so every height in this mission is above the takeoff point, not above the ground. Where the ground rises, the route can be too low or under it.")
            missing > 0 -> listOf("Unknown · Ground height under the route: Missing at $missing of ${m.route.size} spots, so their heights are above the takeoff point, not above the ground. Where the ground rises, the route can be too low or under it.")
            else -> emptyList()
        }
        val ground = if (all.none { it.title == GROUND }) listOf(CheckLine(GROUND, CheckStatus.UNKNOWN, "The ground under this path wasn't checked.", "None")) else emptyList()
        return heights + (ground + all).filter { it.status == CheckStatus.PROBLEM || it.status == CheckStatus.CAUTION || (it.status == CheckStatus.UNKNOWN && it.title == GROUND) }
            .sortedBy { when (it.status) { CheckStatus.PROBLEM -> 0; CheckStatus.UNKNOWN -> 1; else -> 2 } }
            .map { "${it.status.label} · ${it.title}: ${it.text}" }
    }

    /** A short summary for the card's title line: the worst status. */
    fun worst(lines: List<CheckLine>): CheckStatus = when {
        lines.any { it.status == CheckStatus.PROBLEM } -> CheckStatus.PROBLEM
        lines.any { it.status == CheckStatus.CAUTION } -> CheckStatus.CAUTION
        lines.any { it.status == CheckStatus.UNKNOWN } -> CheckStatus.UNKNOWN
        else -> CheckStatus.OK
    }
}


/** Which picture the second phone gets (docs/COMPANION.md, "Picture options"). The pilot picks it on the main phone. */
enum class PictureMode(val wire: String, val label: String) {
    /** The drone's own video stream, passed through and decoded on the second phone. */
    LIVE("live", "Live stream"),
    /** A 640 px JPEG copy of the main phone's screen, about 4 a second. */
    LIGHT("light", "Light picture");
    companion object { fun of(s: String?) = entries.firstOrNull { it.wire == s } }
}

/**
 * Cuts an H.264 Annex-B byte stream into NAL units (each with its start code), however the bytes were chunked. The
 * last unit is held back until the next start code shows it is complete.
 */
class AnnexBSplitter(private val maxHeld: Int = CompanionWire.MAX_PAYLOAD) {
    private var buf = ByteArray(0)

    /** Adds bytes and returns the units that are now complete. Drops what it holds if it grows past [maxHeld]. */
    fun push(b: ByteArray): List<ByteArray> {
        buf = if (buf.isEmpty()) b.copyOf() else buf + b
        val starts = H264.startCodes(buf)
        if (starts.isEmpty()) { if (buf.size > maxHeld) buf = ByteArray(0); return emptyList() }
        val out = ArrayList<ByteArray>()
        for (i in 0 until starts.size - 1) out += buf.copyOfRange(starts[i], starts[i + 1])
        buf = buf.copyOfRange(starts.last(), buf.size)
        if (buf.size > maxHeld) buf = ByteArray(0)
        return out
    }

    fun reset() { buf = ByteArray(0) }
}

/** Small H.264 helpers that need no decoder. */
object H264 {
    const val IDR = 5
    const val SPS = 7
    const val PPS = 8

    /** Offsets of each start code (00 00 01, or 00 00 00 01 counted from its first zero). */
    fun startCodes(b: ByteArray): List<Int> {
        val out = ArrayList<Int>()
        var i = 0
        while (i + 2 < b.size) {
            if (b[i].toInt() == 0 && b[i + 1].toInt() == 0 && b[i + 2].toInt() == 1) {
                out += if (i > 0 && b[i - 1].toInt() == 0 && (out.isEmpty() || out.last() != i - 1)) i - 1 else i
                i += 3
            } else i++
        }
        return out
    }

    /** The NAL unit types in [b], in order. */
    fun nalTypes(b: ByteArray): List<Int> = startCodes(b).mapNotNull { s ->
        var h = s
        while (h < b.size && b[h].toInt() == 0) h++
        h++ // the 01
        if (h < b.size) b[h].toInt() and 0x1f else null
    }

    /** A slice NAL whose first_mb_in_slice is 0 (its exp-Golomb code starts with a 1 bit): a new picture starts. */
    fun firstSliceOfPicture(nal: ByteArray): Boolean {
        var h = 0
        while (h < nal.size && nal[h].toInt() == 0) h++
        h += 2 // the 01 and the NAL header
        return h < nal.size && (nal[h].toInt() and 0x80) != 0
    }

    /** The NAL unit (start code included) of the given type, the first one found, or null. */
    fun unit(b: ByteArray, type: Int): ByteArray? {
        val st = startCodes(b)
        for ((k, s) in st.withIndex()) {
            val end = if (k + 1 < st.size) st[k + 1] else b.size
            if (H264.nalTypes(b.copyOfRange(s, end)).firstOrNull() == type) return b.copyOfRange(s, end)
        }
        return null
    }

    /** True when a decoder could start from these bytes: parameter sets and a keyframe. */
    fun startable(types: Collection<Int>) = SPS in types && PPS in types && IDR in types
}

/**
 * Groups NAL units into access units (one picture each), which is what Android's decoder wants per input buffer. A
 * picture is complete when the next one starts: an access unit delimiter, SEI or parameter set after a slice, or a
 * slice whose first_mb_in_slice is 0.
 */
class AccessUnits {
    private val parts = ArrayList<ByteArray>()
    private var hasSlice = false

    /** Adds one NAL unit; returns the access unit it completed, if any. */
    fun push(nal: ByteArray): ByteArray? {
        val type = H264.nalTypes(nal).firstOrNull() ?: return null
        val slice = type == 1 || type == H264.IDR
        val starts = hasSlice && (type == 9 || type == 6 || type == H264.SPS || type == H264.PPS || (slice && H264.firstSliceOfPicture(nal)))
        val done = if (starts) flush() else null
        parts += nal
        if (slice) hasSlice = true
        return done
    }

    private fun flush(): ByteArray {
        val out = ByteArray(parts.sumOf { it.size })
        var at = 0
        for (p in parts) { p.copyInto(out, at); at += p.size }
        parts.clear(); hasSlice = false
        return out
    }

    fun reset() { parts.clear(); hasSlice = false }
}

/**
 * The stream's newest parameter sets (SPS, PPS). DJI's feed may send them only now and then, or only when the feed
 * starts, so they are kept for whoever starts a decoder later. Shared by the main phone's tap and its sender.
 */
class ParamSets {
    @Volatile var sps: ByteArray? = null; private set
    @Volatile var pps: ByteArray? = null; private set
    val ready: Boolean get() = sps != null && pps != null

    /** Keeps any SPS or PPS in the first [size] bytes of [b] (at most [LOOK] bytes are read, so it is cheap per frame). */
    fun learn(b: ByteArray, size: Int = b.size) {
        // shortcut: only the start of each buffer is read, where DJI and encoders put parameter sets; read it all if a stream ever hides them deeper
        val n = minOf(size, b.size, LOOK)
        val head = if (n == b.size) b else b.copyOf(n)
        val st = H264.startCodes(head)
        for ((k, s) in st.withIndex()) {
            if (k + 1 >= st.size && n < size) break // the last unit may run past what was read
            val end = if (k + 1 < st.size) st[k + 1] else n
            val unit = head.copyOfRange(s, end)
            when (H264.nalTypes(unit).firstOrNull()) { H264.SPS -> sps = unit; H264.PPS -> pps = unit }
        }
    }

    fun clear() { sps = null; pps = null }

    companion object { const val LOOK = 512 }
}

/**
 * Lets video bytes through only from a point a decoder can start at. It opens at a keyframe with its parameter sets
 * (seen with it or kept from earlier in [params]). A stream that sends no keyframes (DJI's feeds refresh the picture bit
 * by bit instead) opens at the next picture once it has waited [recoverAfterMs] with parameter sets in hand: the first
 * second looks smeared and then clears. It closes again on [skip], when bytes had to be dropped. Nothing waits in a
 * queue, so a busy link costs a few frames rather than adding delay.
 */
class KeyframeGate(private val params: ParamSets = ParamSets(), private val recoverAfterMs: Long = RECOVER_MS) {
    var open = false; private set
    private var spsHeld = false
    private var ppsHeld = false
    private val held = ArrayList<ByteArray>()
    private var closedAt = -1L

    /** Feeds one chunk; returns the chunks to pass on now (none while closed). The first one out starts a decoder. */
    fun feed(chunk: ByteArray, nowMs: Long = System.nanoTime() / 1_000_000): List<ByteArray> {
        if (open) { params.learn(chunk); return listOf(chunk) }
        if (closedAt < 0) closedAt = nowMs
        params.learn(chunk)
        val types = H264.nalTypes(chunk)
        if (H264.SPS in types) { spsHeld = true; held.clear() }
        if (H264.PPS in types) ppsHeld = true
        if (spsHeld) held += chunk
        val s = params.sps; val p = params.pps
        val slice = H264.IDR in types || 1 in types
        if (s != null && p != null && (H264.IDR in types || (slice && nowMs - closedAt >= recoverAfterMs))) {
            open = true; closedAt = -1
            val out = if (spsHeld && ppsHeld) held.toList() else {
                // kept parameter sets go in front of the first picture, in one chunk, so a decoder starts from it
                val rest = if (spsHeld) held else listOf(chunk)
                listOf(s + p + rest.first()) + rest.drop(1)
            }
            held.clear(); spsHeld = false; ppsHeld = false
            return out
        }
        if (held.size > 8) { held.clear(); spsHeld = false; ppsHeld = false }
        return emptyList()
    }

    /** Parameter sets seen while nothing is being passed on (the second phone's screen isn't up yet). */
    fun learn(chunk: ByteArray) = params.learn(chunk)

    /** Bytes were dropped: wait for the next start point. The kept parameter sets stay. */
    fun skip() { open = false; spsHeld = false; ppsHeld = false; held.clear(); closedAt = -1 }

    companion object {
        /** How long to wait for a real keyframe before starting on an ordinary picture. */
        const val RECOVER_MS = 1_500L
    }
}

/** When the main phone tries the live stream again after it failed or the link was weak: 15 s, 30, 60, 120, then 240. */
object LiveRetry {
    fun delayMs(fails: Int): Long = 15_000L shl (fails - 1).coerceIn(0, 4)
}
