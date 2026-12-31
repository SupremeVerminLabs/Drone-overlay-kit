package com.dronesurvey.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OfflineTest {
    // about 1 km square near Georgetown, California
    private val box = GeoBox(38.900, -120.845, 38.909, -120.8335)

    @Test fun tileCountsGrowFourTimesAZoom() {
        val z16 = TileMath.count(box, 16); val z17 = TileMath.count(box, 17)
        assertTrue("z16 $z16", z16 in 4L..30L)
        assertTrue("z17 should be about four times z16: $z17 vs $z16", z17 >= 2 * z16 && z17 <= 6 * z16)
        assertEquals(TileMath.count(box, 10) + TileMath.count(box, 11), TileMath.count(box, 10, 11))
        assertEquals(0L, TileMath.count(box, 12, 11))
    }

    @Test fun boxSizeAndText() {
        assertEquals(1000.0, box.widthM, 25.0)
        assertEquals(1000.0, box.heightM, 25.0)
        assertTrue(box.sizeText(), box.sizeText().endsWith("km"))
        assertTrue(GeoBox(38.9, -120.84, 38.901, -120.839).sizeText().endsWith(" m"))
        assertFalse(GeoBox(38.9, -120.84, 38.8, -120.839).valid)
    }

    @Test fun onlyServersThatAllowItCanBeSaved() {
        assertFalse(OfflineCatalog.byId("base:osm")!!.allowed)
        assertFalse(OfflineCatalog.byId("base:opentopo")!!.allowed)
        assertTrue(OfflineCatalog.byId("base:topo")!!.allowed)
        assertTrue(OfflineCatalog.byId("base:imagery")!!.allowed)
        assertTrue(OfflineCatalog.byId("base:imageryFast")!!.allowed)
        for (l in MapLayers.lidar) assertTrue(l.id, OfflineCatalog.byId(l.id)!!.allowed)
        // a not-allowed layer adds nothing to the estimate
        assertEquals(0L, OfflineCatalog.estimate(box, listOf("base:osm"), 10, 17).tiles)
    }

    @Test fun estimateClipsToEachLayersZooms() {
        val e = OfflineCatalog.estimate(box, listOf("lidar:multi", "base:topo", "lidar:c5"), 10, 17)
        assertEquals(TileMath.count(box, 10, 17), e.perItem["lidar:multi"])
        assertEquals(TileMath.count(box, 10, 16), e.perItem["base:topo"])      // USGS topo stops at 16
        assertEquals(TileMath.count(box, 15, 17), e.perItem["lidar:c5"])       // 5 ft contours start at 15
        assertEquals(e.perItem.values.sum(), e.tiles)
        assertTrue(e.bytes > 0)
        assertFalse(e.tooMany)
        val huge = OfflineCatalog.estimate(GeoBox(38.0, -122.0, 40.0, -120.0), listOf("lidar:multi"), 8, 17)
        assertTrue(huge.tooMany)
    }

    @Test fun sharpSatelliteGoesDeeperThanTheQuickOne() {
        val sharp = MapLayers.byId("base:imagery")!!
        assertEquals(19, sharp.maxZoom)                                         // NAIP is ~0.3-1 m; USGS's cached tiles stop at 16
        assertTrue(sharp.tiles.contains("size=512,512") && sharp.tileSize == 256)  // twice the pixels per tile on phone screens
        assertEquals(16, MapLayers.byId("base:imageryFast")!!.maxZoom)
    }

    @Test fun zoom17IsAboutHalfAMetrePerPixel() {
        val t = OfflineCatalog.zoomText(17, 38.9)
        assertTrue(t, t.contains("0.5 m") || t.contains("0.6 m"))
    }

    @Test fun heightPiecesCoverTheBoxWithoutGaps() {
        val cell = HeightPlan.cellFor(box)!!
        assertEquals(1.0, cell, 0.0)
        val pieces = HeightPlan.pieces(box, cell)
        assertTrue(pieces.isNotEmpty())
        assertTrue(pieces.all { it.place.cols <= HeightPlan.PIECE_PX && it.place.rows <= HeightPlan.PIECE_PX })
        assertEquals(box.w, pieces.minOf { it.place.west }, 1e-9)
        assertEquals(box.n, pieces.maxOf { it.place.north }, 1e-9)
        assertTrue(pieces.maxOf { it.place.east } >= box.e - 1e-9)
        assertTrue(pieces.minOf { it.place.south } <= box.s + 1e-9)
        // about a million 1 m cells for a 1 km square
        assertEquals(1_000_000.0, pieces.sumOf { it.cells }.toDouble(), 80_000.0)
        val u = pieces.first().url
        assertTrue(u, u.startsWith(Usgs3dep.EXPORT) && u.contains("bboxSR=4326") && u.contains("pixelType=F32") && u.contains("format=tiff"))
        // a big area gets coarser cells; a gigantic one can't be saved at all
        assertEquals(5.0, HeightPlan.cellFor(GeoBox(38.8, -121.0, 39.0, -120.75))!!, 0.0)
        assertNull(HeightPlan.cellFor(GeoBox(30.0, -125.0, 45.0, -100.0)))
        // a wide box splits into several pieces
        assertTrue(HeightPlan.pieces(GeoBox(38.90, -120.86, 38.92, -120.82), 1.0).size > 1)
    }

    @Test fun gridSamplesBetweenCellCentres() {
        val place = GridPlace(2, 2, -121.0, 39.0, 0.001, 0.001)
        val g = HeightGrid(place, floatArrayOf(100f, 110f, 120f, 130f))
        assertEquals(100.0, g.heightAt(LatLon(38.9995, -120.9995))!!, 1e-6)    // centre of the top-left cell
        assertEquals(115.0, g.heightAt(LatLon(38.999, -120.999))!!, 1e-6)      // middle of all four
        assertNull(g.heightAt(LatLon(39.5, -121.0)))
        val holes = HeightGrid(place, floatArrayOf(100f, Float.NaN, 120f, 130f))
        assertNull("a missing neighbour gives no height rather than a guess", holes.heightAt(LatLon(38.999, -120.999)))
    }

    @Test fun readsPlainDeflateAndFloatPredictorTiffs() {
        val asked = GridPlace(3, 2, -120.84, 38.91, 0.0001, 0.0001)
        val heights = floatArrayOf(800f, 801f, 802f, 810f, 811f, -9999f)
        for ((comp, pred) in listOf(1 to 1, 8 to 1, 8 to 3, 32946 to 1)) for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val g = HeightTiff.read(tiff(3, 2, heights, order, comp, pred, rowsPerStrip = 1, west = -120.84, north = 38.91, cell = 0.0001), asked)
            assertEquals(3, g.place.cols); assertEquals(2, g.place.rows)
            assertEquals(-120.84, g.place.west, 1e-12); assertEquals(38.91, g.place.north, 1e-12)
            assertEquals("comp $comp pred $pred $order", 800f, g.at(0, 0), 0f)
            assertEquals(811f, g.at(1, 1), 0f)
            assertTrue("noData becomes missing", g.at(2, 1).isNaN())
            assertNotNull(g.heightAt(LatLon(38.90995, -120.83995)))
        }
    }

    @Test fun refusesAnErrorMessageInsteadOfHeights() {
        val asked = GridPlace(3, 2, -120.84, 38.91, 0.0001, 0.0001)
        try { HeightTiff.read("{\"error\":{\"code\":400}}".toByteArray(), asked); fail("should refuse") } catch (e: HeightTiffException) { assertTrue(e.message!!.contains("TIFF")) }
        val cut = tiff(3, 2, FloatArray(6) { 5f }, ByteOrder.LITTLE_ENDIAN, 1, 1, 2, -120.84, 38.91, 0.0001)
        try { HeightTiff.read(cut.copyOf(cut.size - 10), asked); fail("should refuse a cut-off file") } catch (e: HeightTiffException) { }
    }

    @Test fun lzwRoundTrip() {
        // "ABABABA" encoded by hand: 256 (clear), 65, 66, 258, 260, 257 (end), 9-bit codes
        val codes = intArrayOf(256, 65, 66, 258, 260, 257)
        var bits = 0L; var acc = 0L; val out = ByteArrayOutputStream()
        for (c in codes) { acc = (acc shl 9) or c.toLong(); bits += 9; while (bits >= 8) { out.write(((acc ushr (bits - 8).toInt()) and 0xFF).toInt()); bits -= 8 } }
        if (bits > 0) out.write(((acc shl (8 - bits).toInt()) and 0xFF).toInt())
        assertEquals("ABABABA", String(HeightTiff.lzw(out.toByteArray(), 7)))
    }

    /** A minimal single-band F32 GeoTIFF in strips, with pixel scale, tie point and GDAL_NODATA. */
    private fun tiff(w: Int, h: Int, v: FloatArray, order: ByteOrder, comp: Int, pred: Int, rowsPerStrip: Int, west: Double, north: Double, cell: Double): ByteArray {
        val strips = ArrayList<ByteArray>()
        var r = 0
        while (r < h) {
            val rows = minOf(rowsPerStrip, h - r)
            var raw = ByteBuffer.allocate(w * rows * 4).order(if (pred == 3) ByteOrder.BIG_ENDIAN else order).apply { for (i in 0 until w * rows) putFloat(v[r * w + i]) }.array()
            if (pred == 3) {
                val rowBytes = w * 4
                for (k in 0 until rows) {
                    val base = k * rowBytes; val tmp = raw.copyOfRange(base, base + rowBytes)
                    for (c in 0 until w) for (j in 0 until 4) raw[base + j * w + c] = tmp[c * 4 + j]
                    for (i in rowBytes - 1 downTo 1) raw[base + i] = (raw[base + i] - raw[base + i - 1]).toByte()
                }
            }
            if (comp != 1) { val d = Deflater(); d.setInput(raw); d.finish(); val buf = ByteArray(raw.size * 2 + 64); val n = d.deflate(buf); d.end(); raw = buf.copyOf(n) }
            strips += raw; r += rows
        }
        val nodata = "-9999\u0000".toByteArray()
        val doubles = { a: DoubleArray -> ByteBuffer.allocate(a.size * 8).order(order).apply { a.forEach { putDouble(it) } }.array() }
        val scale = doubles(doubleArrayOf(cell, cell, 0.0)); val tie = doubles(doubleArrayOf(0.0, 0.0, 0.0, west, north, 0.0))
        val nTags = 14
        val ifdOff = 8; val ifdSize = 2 + nTags * 12 + 4
        var extra = ifdOff + ifdSize
        val offsetsArr = ByteBuffer.allocate(strips.size * 4).order(order); val countsArr = ByteBuffer.allocate(strips.size * 4).order(order)
        val blobs = ArrayList<ByteArray>()
        fun place(bytes: ByteArray): Int { val at = extra; blobs += bytes; extra += bytes.size; return at }
        val scaleAt = place(scale); val tieAt = place(tie); val ndAt = place(nodata)
        val offAt = extra; extra += strips.size * 4; val cntAt = extra; extra += strips.size * 4
        for (s in strips) { offsetsArr.putInt(extra); countsArr.putInt(s.size); extra += s.size }
        val bb = ByteBuffer.allocate(extra).order(order)
        bb.put(if (order == ByteOrder.LITTLE_ENDIAN) "II".toByteArray() else "MM".toByteArray()); bb.putShort(42); bb.putInt(ifdOff)
        bb.position(ifdOff); bb.putShort(nTags.toShort())
        fun tag(t: Int, type: Int, count: Int, value: Int) { bb.putShort(t.toShort()); bb.putShort(type.toShort()); bb.putInt(count); if (type == 3 && count == 1) { bb.putShort(value.toShort()); bb.putShort(0) } else bb.putInt(value) }
        tag(256, 4, 1, w); tag(257, 4, 1, h); tag(258, 3, 1, 32); tag(259, 3, 1, comp)
        tag(273, 4, strips.size, if (strips.size == 1) offsetsArr.getInt(0) else offAt)
        tag(277, 3, 1, 1); tag(278, 4, 1, rowsPerStrip)
        tag(279, 4, strips.size, if (strips.size == 1) countsArr.getInt(0) else cntAt); tag(284, 3, 1, 1)
        tag(317, 3, 1, pred); tag(339, 3, 1, 3)
        tag(33550, 12, 3, scaleAt); tag(33922, 12, 6, tieAt); tag(42113, 2, nodata.size, ndAt)
        bb.putInt(0)
        bb.position(ifdOff + ifdSize); for (x in blobs) bb.put(x)
        bb.position(offAt); bb.put(offsetsArr.array()); bb.position(cntAt); bb.put(countsArr.array())
        bb.position(cntAt + strips.size * 4); for (s in strips) bb.put(s)
        return bb.array()
    }
}
