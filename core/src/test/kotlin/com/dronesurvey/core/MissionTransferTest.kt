package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class MissionTransferTest {
    private val token = "0123456789abcdef0123456789abcdef"
    private val body = MissionTransferTest::class.java.getResource("/missions/sample.dsmission")!!.readBytes()
    private val sha = MissionTransfer.sha256Hex(body)

    private fun url(host: String = "192.168.1.20", port: String = "51234", name: String = "Bottle%20Hill.dsmission",
                    frag: String = "v=1&sha256=$sha&size=${body.size}") = "http://$host:$port/m/$token/$name#$frag"

    private fun ok(qr: String, hostOk: (IntArray) -> Boolean = MissionTransfer::isPrivate): MissionTransfer.Ticket =
        when (val c = MissionTransfer.check(qr, hostOk)) {
            is MissionTransfer.Check.Ok -> c.ticket
            is MissionTransfer.Check.Bad -> { fail("refused: ${c.message} ($qr)"); throw IllegalStateException() }
        }

    private fun bad(qr: String, message: String = MissionTransfer.NOT_OURS) {
        when (val c = MissionTransfer.check(qr)) {
            is MissionTransfer.Check.Ok -> fail("expected refusal: $qr")
            is MissionTransfer.Check.Bad -> assertEquals(qr, message, c.message)
        }
    }

    // ---------------- reading the code ----------------

    @Test fun acceptsTheContractShape() {
        val t = ok(url())
        assertEquals("192.168.1.20", t.host)
        assertEquals(51234, t.port)
        assertEquals("/m/$token/Bottle%20Hill.dsmission", t.path)
        assertEquals("Bottle Hill.dsmission", t.fileName)
        assertEquals(sha, t.sha256)
        assertEquals(body.size, t.size)
    }

    @Test fun acceptsEveryPrivateRangeAndFieldOrder() {
        ok(url(host = "10.0.0.1"))
        ok(url(host = "172.16.4.2"))
        ok(url(host = "172.31.255.254"))
        ok(url(host = "192.168.0.1"))
        ok(url(frag = "size=${body.size}&sha256=${sha.uppercase()}&v=1"))
        ok(url(name = "plan+1.dsmission")).let { assertEquals("plan+1.dsmission", it.fileName) }
        ok("  " + url() + "\n")
    }

    @Test fun refusesAddressesOutsideTheLocalNetwork() {
        bad(url(host = "8.8.8.8"), MissionTransfer.NOT_LOCAL)
        bad(url(host = "127.0.0.1"), MissionTransfer.NOT_LOCAL)
        bad(url(host = "172.32.0.1"), MissionTransfer.NOT_LOCAL)
        bad(url(host = "172.15.0.1"), MissionTransfer.NOT_LOCAL)
        bad(url(host = "192.169.0.1"), MissionTransfer.NOT_LOCAL)
        bad(url(host = "169.254.1.1"), MissionTransfer.NOT_LOCAL)
        bad(url(host = "192.168.1.300"), MissionTransfer.NOT_LOCAL)
        bad(url(host = "192.168.01.2"), MissionTransfer.NOT_LOCAL)
        bad(url(host = "example.com"), MissionTransfer.NOT_LOCAL)
        bad(url(host = "[fd00::1]"), MissionTransfer.NOT_LOCAL)
    }

    @Test fun refusesOtherShapes() {
        bad("hello")
        bad(url().replace("http://", "https://"))
        bad("http://192.168.1.20/m/$token/a.dsmission#v=1&sha256=$sha&size=10")          // no port
        bad(url(port = "0"))
        bad(url(port = "70000"))
        bad(url().replace("/m/$token/", "/m/abc/"))                                     // short token
        bad(url().replace("/m/$token/", "/x/$token/"))
        bad(url(name = "mission.kml"))
        bad(url(name = ".dsmission"))
        bad(url(name = "a%2Fb.dsmission"))                                               // a slash hidden in the name
        bad(url(name = "a%ZZ.dsmission"))
        bad(url() + "?x=1")
        bad(url(frag = "sha256=$sha&size=10"))                                           // no version
        bad(url(frag = "v=2&sha256=$sha&size=10"), MissionTransfer.NEWER)
        bad(url(frag = "v=1&sha256=abc&size=10"))
        bad(url(frag = "v=1&size=10"))
        bad(url(frag = "v=1&sha256=$sha"))
        bad(url(frag = "v=1&sha256=$sha&size=0"))
        bad(url(frag = "v=1&sha256=$sha&size=-4"))
        bad(url(frag = "v=1&sha256=$sha&size=${MissionTransfer.MAX_BYTES + 1}"), MissionTransfer.TOO_BIG)
        bad(url().substringBefore('#'))
    }

    // ---------------- the download (a real socket on this machine) ----------------

    /** Serves one canned reply on 127.0.0.1 and returns the ticket for it and the request the server saw. */
    private fun serve(reply: ByteArray, sha256: String = sha, size: Int = body.size, close: Boolean = true,
                      block: (MissionTransfer.Ticket) -> Unit): String {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val seen = AtomicReference("")
        val th = thread(isDaemon = true) {
            // the client may hang up mid-reply (oversize, timeout); that is expected here
            runCatching { server.use { s ->
                s.accept().use { c ->
                    val head = StringBuilder()
                    val input = c.getInputStream()
                    while (!head.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) break; head.append(b.toChar()) }
                    seen.set(head.toString())
                    c.getOutputStream().write(reply); c.getOutputStream().flush()
                    if (!close) Thread.sleep(3000)
                }
            } }
        }
        val t = ok(url(host = "127.0.0.1", port = server.localPort.toString(), frag = "v=1&sha256=$sha256&size=$size")) { true }
        block(t)
        th.join(5000)
        return seen.get()
    }

    private fun http(status: String, payload: ByteArray, length: Boolean = true): ByteArray =
        ("HTTP/1.0 $status\r\nContent-Type: application/octet-stream\r\n" + (if (length) "Content-Length: ${payload.size}\r\n" else "") + "\r\n")
            .toByteArray(Charsets.US_ASCII) + payload

    @Test fun downloadsAndChecksTheFile() {
        val request = serve(http("200 OK", body)) { t ->
            val r = MissionTransfer.fetch(t)
            assertTrue(r.toString(), r is MissionTransfer.Result.Ok)
            r as MissionTransfer.Result.Ok
            assertEquals(String(body, Charsets.UTF_8), r.text)
            assertEquals("Bottle Hill.dsmission", r.fileName)
            // and it is the same mission a file would give
            assertEquals("Bottle Hill north slope", MissionFormat.parse(r.text).name)
        }
        assertTrue(request, request.startsWith("GET /m/$token/Bottle%20Hill.dsmission HTTP/1.0\r\n"))
        assertTrue(request, request.contains("\r\nHost: 127.0.0.1:"))
    }

    @Test fun readsToTheEndWithoutContentLength() {
        serve(http("200 OK", body, length = false)) { t ->
            assertTrue(MissionTransfer.fetch(t) is MissionTransfer.Result.Ok)
        }
    }

    @Test fun throwsAwayAChangedFile() {
        val changed = body.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        serve(http("200 OK", changed)) { t -> assertEquals(MissionTransfer.Result.Failed(MissionTransfer.CHANGED), MissionTransfer.fetch(t)) }
        // the right bytes but the wrong size in the code
        serve(http("200 OK", body), size = body.size + 1) { t -> assertEquals(MissionTransfer.Result.Failed(MissionTransfer.CHANGED), MissionTransfer.fetch(t)) }
        // the right size but another file's hash
        serve(http("200 OK", body), sha256 = "0".repeat(64)) { t -> assertEquals(MissionTransfer.Result.Failed(MissionTransfer.CHANGED), MissionTransfer.fetch(t)) }
    }

    @Test fun refusesAnOversizeReply() {
        val big = ByteArray(MissionTransfer.MAX_BYTES + 10) { 'a'.code.toByte() }
        serve(("HTTP/1.0 200 OK\r\nContent-Length: ${big.size}\r\n\r\n").toByteArray()) { t ->
            assertEquals(MissionTransfer.Result.Failed(MissionTransfer.TOO_BIG), MissionTransfer.fetch(t))
        }
        serve(http("200 OK", big, length = false)) { t ->
            assertEquals(MissionTransfer.Result.Failed(MissionTransfer.TOO_BIG), MissionTransfer.fetch(t))
        }
    }

    @Test fun saysWhenThePlannerStoppedSending() {
        serve(http("404 Not Found", "nope".toByteArray())) { t -> assertEquals(MissionTransfer.Result.Failed(MissionTransfer.GONE), MissionTransfer.fetch(t)) }
        serve(http("500 Internal Server Error", ByteArray(0))) { t ->
            val r = MissionTransfer.fetch(t)
            assertTrue(r.toString(), r is MissionTransfer.Result.Failed && r.message.contains("HTTP 500"))
        }
    }

    @Test fun saysWhenTheDownloadIsCutShort() {
        val half = body.copyOfRange(0, body.size / 2)
        val reply = ("HTTP/1.0 200 OK\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray() + half
        serve(reply) { t -> assertEquals(MissionTransfer.Result.Failed(MissionTransfer.CUT_SHORT), MissionTransfer.fetch(t)) }
        // the planner goes quiet mid-file: the read timeout ends it
        serve(reply, close = false) { t -> assertEquals(MissionTransfer.Result.Failed(MissionTransfer.CUT_SHORT), MissionTransfer.fetch(t, readTimeoutMs = 500)) }
    }

    @Test fun refusesNonsenseReplies() {
        serve("SSH-2.0-OpenSSH\r\n\r\n".toByteArray()) { t -> assertEquals(MissionTransfer.Result.Failed(MissionTransfer.BAD_REPLY), MissionTransfer.fetch(t)) }
        serve("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n0\r\n\r\n".toByteArray()) { t ->
            assertEquals(MissionTransfer.Result.Failed(MissionTransfer.BAD_REPLY), MissionTransfer.fetch(t))
        }
    }

    @Test fun saysWhenNothingAnswers() {
        // a port that was just free on this machine: the connection is refused
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val t = ok(url(host = "127.0.0.1", port = port.toString())) { true }
        assertEquals(MissionTransfer.Result.Failed(MissionTransfer.UNREACHABLE), MissionTransfer.fetch(t, connectTimeoutMs = 1000))
    }

    @Test fun receiveRefusesBeforeConnecting() {
        var made = false
        val r = MissionTransfer.receive(url(host = "8.8.8.8")) { made = true; java.net.Socket() }
        assertEquals(MissionTransfer.Result.Failed(MissionTransfer.NOT_LOCAL), r)
        assertTrue("no socket may be made for a refused code", !made)
    }
}
