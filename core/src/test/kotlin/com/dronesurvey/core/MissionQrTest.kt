package com.dronesurvey.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64
import java.util.zip.Deflater

/** Scan from planner without Wi-Fi (docs/MISSION_TRANSFER.md, format DSQ1): reading codes, collecting a series, unpacking. */
class MissionQrTest {
    private val sample = MissionQrTest::class.java.getResource("/missions/sample.dsmission")!!.readBytes()
    /** Made by the planner's own code (planner/src/core/qrSeries.ts, CompressionStream "deflate-raw") from sample.dsmission. */
    private val plannerSeries = MissionQrTest::class.java.getResource("/missions/sample.dsq.txt")!!.readText().lines().filter { it.isNotBlank() }
    /** A single code made by the planner's code from the 58 bytes in [tinyText]. */
    private val plannerSingle = "DSQ1:1/1:558b3f2435eefcd9fe4195970360930a6a37a20b3ea7386f9d994c9c0fee7568:58:Tiny:" +
        "q1ZKyy_KTSxRslJKKcrPSy0uLSpLrdTNzSwuzszPU9JRKkstArOsDHWU8hJzU5WslEIy8yqVagE"
    private val tinyText = """{"format":"dronesurvey-mission","version":1,"name":"Tiny"}"""

    /** Builds codes the way the planner does, with the JVM's raw DEFLATE. */
    private fun codes(bytes: ByteArray, name: String = "Ridge", chunk: Int = 700): List<String> {
        val d = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        d.setInput(bytes); d.finish()
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
        while (!d.finished()) { val n = d.deflate(buf); out.write(buf, 0, n) }
        d.end()
        val blob = Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
        val slices = blob.chunked(chunk)
        val sha = MissionTransfer.sha256Hex(bytes)
        return slices.mapIndexed { i, s -> "DSQ1:${i + 1}/${slices.size}:$sha:${bytes.size}:$name:$s" }
    }

    private fun done(e: MissionQrCollector.Event): MissionQrCollector.Event.Done =
        e as? MissionQrCollector.Event.Done ?: run { fail("expected Done, got $e"); throw IllegalStateException() }

    // ---------------- reading one code ----------------

    @Test fun readsTheExactShape() {
        val r = MissionQr.read(plannerSeries[1]) as MissionQr.Read.Ok
        assertEquals(2, r.part.index)
        assertEquals(2, r.part.total)
        assertEquals(MissionTransfer.sha256Hex(sample), r.part.sha256)
        assertEquals(sample.size, r.part.size)
        assertEquals("Bottle-Hill", r.part.name)
        assertEquals("Bottle-Hill.dsmission", r.part.fileName)
        assertTrue(MissionQr.read("  ${plannerSingle}\n") is MissionQr.Read.Ok)
    }

    @Test fun refusesOtherCodesAndNewerFormats() {
        assertEquals(MissionQr.Read.Refused(MissionQr.NOT_OURS), MissionQr.read("hello"))
        assertEquals(MissionQr.Read.Refused(MissionQr.NOT_OURS), MissionQr.read("https://example.com"))
        assertEquals(MissionQr.Read.Refused(MissionQr.NEWER), MissionQr.read("DSQ2:1/1:abc"))
        assertEquals(MissionQr.Read.Refused(MissionQr.NEWER), MissionQr.read("DSQ10:anything"))
        val sha = "ab".repeat(32)
        assertEquals(MissionQr.Read.Refused(MissionQr.TOO_BIG), MissionQr.read("DSQ1:1/1:$sha:${MissionQr.MAX_BYTES + 1}:m:AAAA"))
        assertTrue(MissionQr.read("DSQ1:1/1:$sha:${MissionQr.MAX_BYTES}:m:AAAA") is MissionQr.Read.Ok)
    }

    @Test fun damagedCodesAreSkippedNotGuessed() {
        val sha = "ab".repeat(32)
        for (t in listOf(
            "DSQ1:", "DSQ1:0/1:$sha:10:m:AAAA", "DSQ1:2/1:$sha:10:m:AAAA", "DSQ1:01/2:$sha:10:m:AAAA", "DSQ1:1/1:${sha.uppercase()}:10:m:AAAA",
            "DSQ1:1/1:${sha.drop(2)}:10:m:AAAA", "DSQ1:1/1:$sha:0:m:AAAA", "DSQ1:1/1:$sha:010:m:AAAA", "DSQ1:1/1:$sha:10:a b:AAAA",
            "DSQ1:1/1:$sha:10:${"x".repeat(65)}:AAAA", "DSQ1:1/1:$sha:10:m:", "DSQ1:1/1:$sha:10:m:AA+A", "DSQ1:1/1:$sha:10:m:AAAA=",
            "DSQ1:1/1000:$sha:10:m:AAAA", "DSQ0:1/1:$sha:10:m:AAAA", "DSQ1:1/1:$sha:10:m:AAAA:extra",
        )) assertEquals(t, MissionQr.Read.Damaged, MissionQr.read(t))
    }

    // ---------------- unpacking ----------------

    @Test fun unpacksThePlannersOwnVectors() {
        val c = MissionQrCollector()
        assertTrue(c.offer(plannerSeries[0]) is MissionQrCollector.Event.Progress)
        val d = done(c.offer(plannerSeries[1]))
        assertArrayEquals(sample, d.text.toByteArray(Charsets.UTF_8))
        assertEquals("Bottle-Hill.dsmission", d.fileName)
        // and it reads as a mission
        assertEquals(MissionFormat.parse(String(sample, Charsets.UTF_8)).route.size, MissionFormat.parse(d.text).route.size)

        val one = done(MissionQrCollector().offer(plannerSingle))
        assertEquals(tinyText, one.text)
        assertEquals("Tiny.dsmission", one.fileName)
    }

    @Test fun inflateStopsAtTheCap() {
        val zeros = codes(ByteArray(200_000), chunk = 100_000).single().substringAfterLast(':')
        val blob = Base64.getUrlDecoder().decode(zeros)
        assertTrue(MissionQr.inflateRaw(blob, 100_000) is MissionQr.Inflated.TooBig)
        assertEquals(200_000, (MissionQr.inflateRaw(blob) as MissionQr.Inflated.Ok).bytes.size)
        assertTrue(MissionQr.inflateRaw(byteArrayOf(0x7f, 0x13, 0x00)) is MissionQr.Inflated.Bad)
        // cut short
        assertTrue(MissionQr.inflateRaw(blob.copyOf(blob.size / 2)) is MissionQr.Inflated.Bad)
    }

    @Test fun moreThanTheSizePromisedFailsItsCheck() {
        val bytes = "x".repeat(5000).toByteArray()
        val good = codes(bytes, chunk = 10_000).single()
        // claim a smaller size than the data inflates to
        val lie = good.replace(":5000:", ":4000:")
        assertEquals(MissionQrCollector.Event.Failed(MissionQr.FAILED_CHECK), MissionQrCollector().offer(lie))
    }

    @Test fun aChangedFileFailsItsCheck() {
        val other = "y".repeat(100).toByteArray()
        val code = codes(other).single().replace(MissionTransfer.sha256Hex(other), "cd".repeat(32))
        assertEquals(MissionQrCollector.Event.Failed(MissionQr.FAILED_CHECK), MissionQrCollector().offer(code))
    }

    // ---------------- collecting a series ----------------

    @Test fun collectsPartsInAnyOrderIgnoringRepeats() {
        val bytes = java.util.Random(7).let { r -> ByteArray(6000).also { r.nextBytes(it) } }
        val all = codes(bytes)
        assertTrue(all.size >= 10)
        val c = MissionQrCollector()
        val order = all.indices.reversed().toMutableList().also { java.util.Collections.swap(it, 0, 3) }
        var last: MissionQrCollector.Event? = null
        for ((n, i) in order.withIndex()) {
            last = c.offer(all[i])
            if (n < all.size - 1) {
                val p = last as MissionQrCollector.Event.Progress
                assertEquals(n + 1, p.have)
                assertEquals(all.size, p.total)
                assertEquals(all.size - n - 1, p.missing.size)
                assertEquals(MissionQrCollector.Event.Repeat, c.offer(all[i]))
                assertFalse((i + 1) in c.missing())
            }
        }
        done(last!!) // random bytes aren't UTF-8 text; the hash was checked on the bytes (randomBytesComeBackExactly checks them)
        assertTrue(c.complete)
        assertEquals(MissionQrCollector.Event.Repeat, c.offer(all[0]))
    }

    @Test fun randomBytesComeBackExactly() {
        // the mission is UTF-8 text in practice; random bytes check the transport itself through unpack
        val bytes = java.util.Random(3).let { r -> ByteArray(3000).also { r.nextBytes(it) } }
        val parts = codes(bytes).map { (MissionQr.read(it) as MissionQr.Read.Ok).part }
        val inflated = MissionQr.inflateRaw(Base64.getUrlDecoder().decode(parts.joinToString("") { it.chunk })) as MissionQr.Inflated.Ok
        assertArrayEquals(bytes, inflated.bytes)
    }

    @Test fun reportsMissingParts() {
        val all = codes("z".repeat(3000).toByteArray() + java.util.Random(1).let { r -> ByteArray(3000).also { r.nextBytes(it) } }, chunk = 1000)
        val c = MissionQrCollector()
        c.offer(all[0]); c.offer(all[2])
        assertEquals((1..all.size).filter { it != 1 && it != 3 }, c.missing())
        assertEquals(2, c.have)
        assertEquals("Ridge", c.name)
    }

    @Test fun aDifferentMissionAsksFirstOnceMoreThanOnePartIsIn() {
        val a = codes(java.util.Random(1).let { r -> ByteArray(4000).also { r.nextBytes(it) } }, "A")
        val b = codes(java.util.Random(2).let { r -> ByteArray(4000).also { r.nextBytes(it) } }, "B")
        val c = MissionQrCollector()
        c.offer(a[0])
        // one part in: starts over without asking
        val p = c.offer(b[0]) as MissionQrCollector.Event.Progress
        assertEquals(1, p.have); assertEquals("B", c.name)
        c.offer(b[1])
        val ask = c.offer(a[2]) as MissionQrCollector.Event.OtherMission
        assertEquals(2, ask.have)
        assertEquals("B", c.name) // nothing changed until the pilot says so
        val again = c.startOver(ask.part) as MissionQrCollector.Event.Progress
        assertEquals(1, again.have); assertEquals("A", c.name); assertEquals(listOf(3), (1..a.size).filter { it !in c.missing() })
    }

    @Test fun inconsistentCodesAreSkipped() {
        val all = codes(java.util.Random(5).let { r -> ByteArray(3000).also { r.nextBytes(it) } })
        val c = MissionQrCollector()
        c.offer(all[0])
        // same mission hash, different total, size or name: skipped
        assertEquals(MissionQrCollector.Event.Skipped, c.offer(all[1].replaceFirst("/${all.size}:", "/${all.size + 1}:")))
        assertEquals(MissionQrCollector.Event.Skipped, c.offer(all[1].replaceFirst(":Ridge:", ":Other:")))
        // a middle slice of the wrong length
        assertEquals(MissionQrCollector.Event.Skipped, c.offer(all[1].dropLast(4)))
        // a last slice longer than the others
        val lastIdx = all.size
        val longLast = all.last().substringBeforeLast(':') + ":" + "A".repeat(701)
        assertEquals(MissionQrCollector.Event.Skipped, c.offer(longLast))
        assertEquals(1, c.have)
        assertEquals(MissionQrCollector.Event.Skipped, c.offer("DSQ1:garbage"))
        assertEquals(MissionQrCollector.Event.Refused(MissionQr.NOT_OURS), c.offer("not a code"))
        assertEquals(1, c.have)
        assertTrue(lastIdx > 1)
    }

    @Test fun aFailedCheckDropsEverything() {
        val all = codes(java.util.Random(9).let { r -> ByteArray(2000).also { r.nextBytes(it) } })
        val c = MissionQrCollector()
        c.offer(all[0])
        for (i in 1 until all.size - 1) c.offer(all[i])
        // change the first character of the last slice: it still reads as base64url, but the file can't match its hash
        val head = all.last().substringBeforeLast(':') + ":"
        val chunk = all.last().substringAfterLast(':')
        val e = c.offer(head + (if (chunk[0] == 'A') 'B' else 'A') + chunk.drop(1))
        assertEquals(MissionQrCollector.Event.Failed(MissionQr.FAILED_CHECK), e)
        assertEquals(0, c.have)
        assertEquals(null, c.sha256)
    }

    @Test fun missingPartsReadShort() {
        assertEquals("", MissionQr.missingText(emptyList()))
        assertEquals("4", MissionQr.missingText(listOf(4)))
        assertEquals("1-3, 5, 9-12", MissionQr.missingText(listOf(1, 2, 3, 5, 9, 10, 11, 12)))
        assertEquals("1, 3 and more", MissionQr.missingText(listOf(1, 3, 5, 7), max = 2))
    }
}
