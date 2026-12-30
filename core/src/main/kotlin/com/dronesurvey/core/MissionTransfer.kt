package com.dronesurvey.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * Scan from planner (docs/MISSION_TRANSFER.md, the contract): reads the planner's Send to phone QR code, downloads the
 * `.dsmission` it points at over the local network and checks it is the exact file the code describes. The result is only
 * text: the caller opens it with the same reader and review as a file from storage, so nothing here can fly anything.
 *
 * The download is a minimal HTTP/1.0 GET over a plain socket on purpose: the app's ban on cleartext web traffic stays as it
 * is, and the only thing this code ever talks to is a private IPv4 address written in the QR code.
 */
object MissionTransfer {
    /** The most the phone downloads (contract: 5 MB cap). */
    const val MAX_BYTES = 5 * 1024 * 1024
    const val TIMEOUT_MS = 10_000
    private const val MAX_HEADER_BYTES = 16 * 1024

    const val NOT_OURS = "That QR code isn't from the planner's Send to phone window."
    const val NOT_LOCAL = "That QR code points outside your local network, so the app won't use it."
    const val NEWER = "That QR code is from a newer planner. Update the app to open it."
    const val UNREACHABLE = "The phone couldn't reach the planner. Check both are on the same Wi-Fi."
    const val GONE = "The planner isn't sending that mission any more. Open Send to phone again and scan the new code."
    const val TOO_BIG = "That mission is too big to send this way. Save it as a file and open it with Open mission."
    const val CHANGED = "The file changed on the way, so it was thrown away."
    const val CUT_SHORT = "The download stopped part-way. Try again."
    const val BAD_REPLY = "The planner's reply didn't make sense, so nothing was opened."

    /** What a valid QR code says: where the file is and what it must look like when it arrives. */
    data class Ticket(
        val host: String, val port: Int,
        /** The path exactly as written in the code (still percent-encoded), sent as is in the GET. */
        val path: String,
        /** The file's name for display, decoded. */
        val fileName: String,
        val sha256: String, val size: Int,
    ) {
        val address: ByteArray get() = host.split('.').map { it.toInt().toByte() }.toByteArray()
    }

    /** The QR check: a ticket, or why the code was refused (before anything connects). */
    sealed interface Check {
        data class Ok(val ticket: Ticket) : Check
        data class Bad(val message: String) : Check
    }

    /** The download: the mission's text and file name, or a plain reason. */
    sealed interface Result {
        data class Ok(val text: String, val fileName: String) : Result
        data class Failed(val message: String) : Result
    }

    private val URL = Regex("""^http://(\d{1,3}(?:\.\d{1,3}){3}):(\d{1,5})(/m/([0-9a-fA-F]{32})/([A-Za-z0-9._~!$&'()*+,;=:@%-]+))#(.*)$""")
    private val HEX64 = Regex("^[0-9a-fA-F]{64}$")
    private val DIGITS = Regex("^[0-9]{1,10}$")

    /** True for 10.0.0.0/8, 172.16.0.0/12 and 192.168.0.0/16. */
    fun isPrivate(a: IntArray): Boolean = a.size == 4 && when {
        a[0] == 10 -> true
        a[0] == 172 -> a[1] in 16..31
        a[0] == 192 -> a[1] == 168
        else -> false
    }

    /**
     * Checks a scanned text against the contract. [hostOk] decides which IPv4 addresses are allowed; only tests pass
     * anything but [isPrivate].
     */
    fun check(qr: String, hostOk: (IntArray) -> Boolean = ::isPrivate): Check {
        val text = qr.trim()
        val m = URL.matchEntire(text) ?: return Check.Bad(
            if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) addressProblem(text) else NOT_OURS)
        val (host, portText, path, _, rawName, fragment) = m.destructured
        val octets = host.split('.')
        if (octets.any { it.length > 1 && it.startsWith("0") }) return Check.Bad(NOT_LOCAL)
        val a = octets.map { it.toInt() }.toIntArray()
        if (a.any { it > 255 } || !hostOk(a)) return Check.Bad(NOT_LOCAL)
        val port = portText.toInt()
        if (portText.length > 1 && portText.startsWith("0") || port !in 1..65535) return Check.Bad(NOT_OURS)

        val name = try { URLDecoder.decode(rawName.replace("+", "%2B"), "UTF-8") } catch (e: IllegalArgumentException) { return Check.Bad(NOT_OURS) }
        if (!name.endsWith(".${MissionFormat.EXTENSION}") || name.length == MissionFormat.EXTENSION.length + 1 ||
            name.any { it == '/' || it == '\\' || it.isISOControl() }) return Check.Bad(NOT_OURS)

        val fields = HashMap<String, String>()
        for (part in fragment.split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            if (eq <= 0) return Check.Bad(NOT_OURS)
            fields[part.substring(0, eq)] = part.substring(eq + 1)
        }
        val v = fields["v"] ?: return Check.Bad(NOT_OURS)
        if (v != "1") return Check.Bad(if (DIGITS.matches(v) && v.toLong() > 1) NEWER else NOT_OURS)
        val sha = fields["sha256"]?.takeIf { HEX64.matches(it) } ?: return Check.Bad(NOT_OURS)
        val sizeText = fields["size"]?.takeIf { DIGITS.matches(it) } ?: return Check.Bad(NOT_OURS)
        val size = sizeText.toLong()
        if (size <= 0) return Check.Bad(NOT_OURS)
        if (size > MAX_BYTES) return Check.Bad(TOO_BIG)
        return Check.Ok(Ticket(host, port, path, name, sha.lowercase(), size.toInt()))
    }

    /** A code that is a web address but not one the app takes: say whether it's the address or the shape that's wrong. */
    private fun addressProblem(text: String): String {
        val hostPart = Regex("""^https?://([^/:#?]+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1) ?: return NOT_OURS
        val ipv4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
        if (!ipv4.matches(hostPart)) return NOT_LOCAL
        val a = hostPart.split('.').map { it.toInt() }.toIntArray()
        return if (a.all { it <= 255 } && isPrivate(a)) NOT_OURS else NOT_LOCAL
    }

    /**
     * Downloads what [t] points at and checks its size and SHA-256. Blocking: call it off the main thread. [newSocket] makes
     * the unconnected socket (Android passes one bound to the Wi-Fi network the planner is on).
     */
    fun fetch(t: Ticket, newSocket: () -> Socket = { Socket() }, connectTimeoutMs: Int = TIMEOUT_MS, readTimeoutMs: Int = TIMEOUT_MS): Result {
        val socket = try { newSocket() } catch (e: IOException) { return Result.Failed(UNREACHABLE) }
        try {
            try {
                socket.connect(InetSocketAddress(InetAddress.getByAddress(t.address), t.port), connectTimeoutMs)
            } catch (e: SocketTimeoutException) { return Result.Failed(UNREACHABLE) }
            catch (e: ConnectException) { return Result.Failed(UNREACHABLE) }
            catch (e: NoRouteToHostException) { return Result.Failed(UNREACHABLE) }
            catch (e: IOException) { return Result.Failed(UNREACHABLE) }
            socket.soTimeout = readTimeoutMs
            val out = socket.getOutputStream()
            val request = "GET ${t.path} HTTP/1.0\r\nHost: ${t.host}:${t.port}\r\nUser-Agent: DroneSurvey\r\nAccept: */*\r\nConnection: close\r\n\r\n"
            out.write(request.toByteArray(Charsets.US_ASCII)); out.flush()
            val input = socket.getInputStream().buffered()

            val head = readHead(input) ?: return Result.Failed(BAD_REPLY)
            val lines = head.split("\r\n", "\n")
            val status = Regex("""^HTTP/\d\.\d (\d{3})""").find(lines.first())?.groupValues?.get(1)?.toInt() ?: return Result.Failed(BAD_REPLY)
            when {
                status == 404 || status == 410 -> return Result.Failed(GONE)
                status != 200 -> return Result.Failed("The planner answered with an error (HTTP $status), so nothing was opened.")
            }
            val headers = lines.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
            if (headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true) return Result.Failed(BAD_REPLY)
            val length = headers["content-length"]?.let { it.toLongOrNull() ?: return Result.Failed(BAD_REPLY) }
            if (length != null && length < 0) return Result.Failed(BAD_REPLY)
            if (length != null && length > MAX_BYTES) return Result.Failed(TOO_BIG)

            val body = ByteArrayOutputStream(minOf(length ?: t.size.toLong(), MAX_BYTES.toLong()).toInt())
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (length == null || total < length) {
                val want = if (length == null) buf.size else minOf(buf.size.toLong(), length - total).toInt()
                val r = input.read(buf, 0, want)
                if (r < 0) break
                total += r
                if (total > MAX_BYTES) return Result.Failed(TOO_BIG)
                body.write(buf, 0, r)
            }
            if (length != null && total < length) return Result.Failed(CUT_SHORT)
            val bytes = body.toByteArray()
            if (bytes.size != t.size || sha256Hex(bytes) != t.sha256) return Result.Failed(CHANGED)
            return Result.Ok(String(bytes, Charsets.UTF_8), t.fileName)
        } catch (e: SocketTimeoutException) {
            return Result.Failed(CUT_SHORT)
        } catch (e: IOException) {
            return Result.Failed(CUT_SHORT)
        } finally {
            runCatching { socket.close() }
        }
    }

    /** Check, then download: refuses a bad code without connecting. Blocking. */
    fun receive(qr: String, newSocket: () -> Socket = { Socket() }): Result = when (val c = check(qr)) {
        is Check.Bad -> Result.Failed(c.message)
        is Check.Ok -> fetch(c.ticket, newSocket)
    }

    /**
     * The six-digit match code the planner shows beside its code (planner core/transfer.ts matchCode): the first 32 bits of
     * the file's SHA-256 as a number, last six digits, "482 913". The same digits on both screens mean the same file.
     * Empty for anything that isn't a SHA-256 in hex.
     */
    fun matchCode(sha256: String): String {
        if (!HEX64.matches(sha256.lowercase())) return ""
        val d = (sha256.take(8).toLong(16) % 1_000_000).toString().padStart(6, '0')
        return "${d.take(3)} ${d.drop(3)}"
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** Reads the status line and headers up to the blank line; null if there is none within the limit. */
    private fun readHead(input: InputStream): String? {
        val head = ByteArrayOutputStream()
        var last4 = 0
        while (head.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) return null
            head.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0d0a0d0a) return head.toString(Charsets.ISO_8859_1.name()).removeSuffix("\r\n\r\n")
            if ((last4 and 0xffff) == 0x0a0a) return head.toString(Charsets.ISO_8859_1.name()).removeSuffix("\n\n")
        }
        return null
    }
}
