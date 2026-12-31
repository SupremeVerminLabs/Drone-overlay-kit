package com.dronesurvey.core

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Ignore
import org.junit.Test

/** PdfWriter, PdfText and Jpeg: the file's structure, text encoding and wrapping, and JPEG header reading. */
class PdfWriterTest {

    private fun pdf(build: (PdfWriter) -> Unit): ByteArray {
        val bos = ByteArrayOutputStream()
        PdfWriter(bos).also(build)
        return bos.toByteArray()
    }

    private fun latin(b: ByteArray) = String(b, Charsets.ISO_8859_1)

    /** A tiny baseline JPEG header: SOI, an APP0 segment, then SOF0 for [w] x [h] with [comps] channels. */
    private fun jpegHeader(w: Int, h: Int, comps: Int = 3, sof: Int = 0xC0): ByteArray {
        val app0 = byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0, 4, 0, 0)
        val sofSeg = byteArrayOf(0xFF.toByte(), sof.toByte(), 0, 8, 8, (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(), comps.toByte())
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + app0 + sofSeg + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    }

    private fun xrefOffsets(s: String): List<Long> {
        val start = s.substringAfterLast("startxref\n").substringBefore('\n').trim().toInt()
        assertTrue("startxref points at the xref keyword", s.startsWith("xref\n", start))
        val lines = s.substring(start).split('\n')
        val (first, count) = lines[1].split(' ').map { it.toInt() }
        assertEquals(0, first)
        val entries = lines.subList(2, 2 + count)
        assertEquals("0000000000 65535 f ", entries[0])
        return entries.drop(1).map { e ->
            assertTrue("in-use entry: '$e'", e.endsWith(" 00000 n "))
            assertEquals("each xref entry is 20 bytes with its line end", 19, e.length)
            e.substring(0, 10).toLong()
        }
    }

    @Test fun fileStartsWithHeaderAndEndsWithEof() {
        val s = latin(pdf { w -> w.beginPage(612.0, 792.0).also { it.text(72.0, 72.0, "Hello", 12.0) }.end(); w.finish("T") })
        assertTrue(s.startsWith("%PDF-1.4\n"))
        assertTrue(s.endsWith("%%EOF\n"))
    }

    @Test fun xrefOffsetsPointAtTheirObjects() {
        val s = latin(pdf { w ->
            w.addJpeg(jpegHeader(4, 2))
            repeat(2) { i -> w.beginPage(300.0, 200.0).also { p -> p.text(10.0, 20.0, "page $i", 10.0); p.rect(5.0, 5.0, 50.0, 20.0) }.end() }
            w.finish(title = "Report", author = "Tester", creator = "Unit test")
        })
        val offsets = xrefOffsets(s)
        offsets.forEachIndexed { i, off ->
            val id = i + 1
            assertTrue("object $id at $off", s.startsWith("$id 0 obj\n", off.toInt()))
        }
        val size = Regex("/Size (\\d+)").find(s)!!.groupValues[1].toInt()
        assertEquals(offsets.size + 1, size)
    }

    @Test fun multiPageDocumentCountsItsPages() {
        val pages = 3
        var writer: PdfWriter? = null
        val s = latin(pdf { w ->
            writer = w
            repeat(pages) { w.beginPage(612.0, 792.0).end() }
            w.finish()
        })
        assertEquals(pages, writer!!.pageCount)
        assertTrue(s.contains("/Type /Pages /Kids ["))
        assertTrue(s.contains("/Count $pages >>"))
        assertEquals(pages, Regex("/Type /Page /Parent 2 0 R").findAll(s).count())
    }

    @Test fun emptyDocumentStillGetsOnePage() {
        var writer: PdfWriter? = null
        val s = latin(pdf { w -> writer = w; w.finish() })
        assertEquals(1, writer!!.pageCount)
        assertTrue(s.contains("/Count 1 >>"))
    }

    @Test fun pageMustBeEndedBeforeAnotherOrFinish() {
        val w = PdfWriter(ByteArrayOutputStream())
        w.beginPage(100.0, 100.0)
        try { w.beginPage(100.0, 100.0); fail("second open page") } catch (_: IllegalStateException) {}
        try { w.finish(); fail("finish with an open page") } catch (_: IllegalStateException) {}
    }

    @Test fun pageContentIsDeflatedAndUsesFlippedY() {
        val s = latin(pdf { w -> w.beginPage(200.0, 100.0).also { it.line(10.0, 10.0, 50.0, 30.0) }.end(); w.finish() })
        assertTrue(s.contains("/Filter /FlateDecode"))
        val len = Regex("<< /Filter /FlateDecode /Length (\\d+) >>\nstream\n").find(s)!!
        val start = len.range.last + 1
        val data = s.substring(start, start + len.groupValues[1].toInt()).toByteArray(Charsets.ISO_8859_1)
        val inf = Inflater().apply { setInput(data) }
        val buf = ByteArray(4096); val n = inf.inflate(buf)
        val content = String(buf, 0, n, Charsets.ISO_8859_1)
        // y is measured from the top: a point 10 pt down on a 100 pt page sits at 90 in PDF space
        assertTrue(content, content.contains("10 90 m 50 70 l S"))
    }

    @Test fun textEscapesParenthesesAndBackslash() {
        assertEquals("(a\\(b\\)c\\\\d)", PdfText.literal("a(b)c\\d"))
    }

    @Test fun nonAsciiTextIsEncodedAsOctalOrReplaced() {
        assertEquals("(caf\\351)", PdfText.literal("café"))          // é is 0xE9 in Windows-1252
        assertEquals("(\\200 5)", PdfText.literal("€ 5"))           // € is 0x80
        assertEquals("(??)", PdfText.literal("日本"))                // not in Windows-1252
        assertEquals("(-3 <= x -> y)", PdfText.literal("−3 ≤ x → y")) // look-alike substitutes
        assertEquals("(a b c)", PdfText.literal("a\tb\nc"))        // tab and control characters become spaces
    }

    @Test fun documentInfoStringsAreEscapedToo() {
        val s = latin(pdf { w -> w.finish(title = "Site (north) \\ é") })
        assertTrue(s, s.contains("/Title (Site \\(north\\) \\\\ \\351)"))
    }

    @Test fun numbersHaveAtMostTwoDecimalsAndNoNegativeZero() {
        assertEquals("2", PdfWriter.n(2.0))
        assertEquals("1.5", PdfWriter.n(1.5))
        assertEquals("0.33", PdfWriter.n(1.0 / 3.0))
        assertEquals("0", PdfWriter.n(-0.001))
        assertEquals("-12.25", PdfWriter.n(-12.25))
        assertEquals("1000000", PdfWriter.n(1e6))
    }

    @Test fun widthsFollowHelveticaMetrics() {
        assertEquals(5.56, PdfText.width("a", 10.0), 1e-9)      // 556 units
        assertEquals(6.11, PdfText.width("b", 10.0, bold = true), 1e-9)
        assertEquals(0.0, PdfText.width("", 10.0), 0.0)
    }

    @Test fun fitShortensWithEllipsisOnlyWhenNeeded() {
        assertEquals("short", PdfText.fit("short", 10.0, 1000.0))
        val cut = PdfText.fit("A long site name that will not fit", 10.0, 60.0)
        assertTrue(cut, cut.endsWith("..."))
        assertTrue(PdfText.width(cut, 10.0) <= 60.0)
        assertEquals("", PdfText.fit("Wide", 10.0, 1.0))
    }

    @Test fun wrapKeepsLineBreaksBreaksLongWordsAndCapsLines() {
        assertEquals(listOf("one", "two"), PdfText.wrap("one\ntwo", 10.0, 500.0))
        val lines = PdfText.wrap("Supercalifragilisticexpialidocious", 10.0, 40.0)
        assertTrue(lines.size > 1)
        lines.forEach { assertTrue(it, PdfText.width(it, 10.0) <= 40.0) }
        assertEquals(lines.joinToString(""), "Supercalifragilisticexpialidocious")
        val capped = PdfText.wrap("a b c d e f g h i j k l m n o p", 10.0, 20.0, maxLines = 2)
        assertEquals(2, capped.size)
        assertTrue(capped[1], capped[1].endsWith("..."))
    }

    @Test fun jpegHeaderIsRead() {
        assertEquals(Jpeg.Info(640, 480, 3, false), Jpeg.info(jpegHeader(640, 480)))
        assertEquals(Jpeg.Info(10, 20, 1, true), Jpeg.info(jpegHeader(10, 20, comps = 1, sof = 0xC2)))
        assertNull(Jpeg.info(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())))
        assertNull(Jpeg.info(jpegHeader(0, 10)))
        assertNull(Jpeg.info(jpegHeader(10, 10, comps = 2)))
    }

    @Test fun jpegIsEmbeddedAsDctWithItsColourSpace() {
        var id = 0
        val s = latin(pdf { w ->
            val img = w.addJpeg(jpegHeader(8, 6, comps = 1))
            id = img.id
            assertEquals(8, img.widthPx); assertEquals(6, img.heightPx)
            w.beginPage(100.0, 100.0).also { it.image(img, 0.0, 0.0, 50.0, 40.0) }.end()
            w.finish()
        })
        assertTrue(s.contains("/Subtype /Image /Width 8 /Height 6 /ColorSpace /DeviceGray /BitsPerComponent 8 /Filter /DCTDecode"))
        assertTrue(s.contains("/XObject << /Im$id $id 0 R >>"))
    }

    @Test fun nonJpegIsRefused() {
        try { PdfWriter(ByteArrayOutputStream()).addJpeg(byteArrayOf(1, 2, 3, 4)); fail("accepted a non-JPEG") }
        catch (e: IllegalArgumentException) { assertNotNull(e.message) }
    }

    @Test fun alphaAddsOneSharedGraphicsState() {
        val s = latin(pdf { w -> w.beginPage(100.0, 100.0).also { it.alpha(0.5); it.alpha(0.5); it.alpha(2.0) }.end(); w.finish() })
        assertTrue(s, s.contains("/ExtGState << /GA50 << /ca 0.5 /CA 0.5 >> /GA100 << /ca 1 /CA 1 >> >>"))
        assertFalse(s.contains("/GA200"))
    }

    // Bugs found while writing these tests. PdfWriter.kt is left as it is (Q4); each test fails today and is switched
    // off with the reason, so a fix can switch it back on.

    @Ignore("Info strings are written as WinAnsi bytes, but viewers read them as PDFDocEncoding: a typed ’ shows as ™ in Document Properties")
    @Test fun infoStringsUsePdfDocEncoding() {
        val s = latin(pdf { w -> w.finish(title = "Vermin\u2019s mine \u20AC5 \u2013 north") })
        val title = Regex("/Title (\\([^\n]*?\\)) /").find(s)!!.groupValues[1]
        assertFalse("’ written as \\222, which PDFDocEncoding reads as ™: $title", title.contains("\\222"))
        assertFalse("€ written as \\200, a bullet in PDFDocEncoding: $title", title.contains("\\200"))
        assertFalse("– written as \\226: $title", title.contains("\\226"))
    }

    @Ignore("wrap(maxLines = 0) throws IndexOutOfBoundsException at keep[maxLines - 1]")
    @Test fun wrapWithZeroMaxLinesReturnsNothing() {
        assertEquals(emptyList<String>(), PdfText.wrap("a b c", 10.0, 5.0, maxLines = 0))
    }

    @Ignore("wrap with a negative maxWidth never ends: width(\"\") = 0 > maxWidth keeps adding empty lines")
    @Test fun wrapWithNegativeWidthEnds() {
        var result: List<String>? = null
        val t = Thread { result = runCatching { PdfText.wrap("ab", 10.0, -1.0) }.getOrNull() }.apply { isDaemon = true; start() }
        t.join(2000)
        assertFalse("wrap(maxWidth = -1) still running after 2 s", t.isAlive)
        assertTrue(result != null)
    }

    @Ignore("Jpeg.info accepts 12-bit and lossless frames, which addJpeg then labels 8-bit DCTDecode, so the PDF shows a broken image")
    @Test fun jpegInfoRefusesWhatDctDecodeCannotCarry() {
        fun sof(marker: Int, precision: Int) =
            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), marker.toByte(), 0, 17, precision.toByte(), 0, 2, 0, 3, 3)
        assertNull("12-bit extended", Jpeg.info(sof(0xC1, 12)))
        assertNull("lossless", Jpeg.info(sof(0xC3, 8)))
    }
}
