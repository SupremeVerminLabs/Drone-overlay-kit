package com.dronesurvey.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class HeightTiffException(msg: String) : Exception(msg)

/** A decoded grid of heights in metres (NaN where there's no data), placed on the ground by [place]. */
class HeightGrid(val place: GridPlace, val values: FloatArray) {
    fun at(col: Int, row: Int): Float = values[row * place.cols + col]
    fun heightAt(p: LatLon): Double? = place.sample(p) { c, r -> at(c, r) }
}

/**
 * Reads the single-band GeoTIFF of heights that USGS 3DEP's exportImage sends back (WGS84 degrees, 32-bit floats). Handles
 * classic TIFF in either byte order, strips or tiles, no / LZW / Deflate compression, predictors 1 to 3. The placement comes
 * from the file's own pixel scale and tie point; when those are missing it falls back to the box that was asked for.
 * Anything it can't read correctly is refused with a reason; it never guesses heights.
 */
object HeightTiff {
    private const val MAX_PIXELS = 25_000_000L

    fun read(bytes: ByteArray, asked: GridPlace): HeightGrid {
        try { return parse(bytes, asked) } catch (e: HeightTiffException) { throw e } catch (e: Exception) { throw HeightTiffException("Not a readable heights file: ${e.message}") }
    }

    private class Entry(val type: Int, val count: Int, val data: ByteArray)

    private fun typeSize(t: Int) = when (t) { 1, 2, 6, 7 -> 1; 3, 8 -> 2; 4, 9, 11, 13 -> 4; 5, 10, 12 -> 8; else -> 0 }

    private fun parse(b: ByteArray, asked: GridPlace): HeightGrid {
        if (b.size < 16) throw HeightTiffException("The answer is too small to be heights")
        val order = when {
            b[0] == 'I'.code.toByte() && b[1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
            b[0] == 'M'.code.toByte() && b[1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
            else -> throw HeightTiffException("The answer isn't a TIFF (USGS may have sent an error message)")
        }
        val bb = ByteBuffer.wrap(b).order(order)
        if (bb.getShort(2).toInt() != 42) throw HeightTiffException("Unsupported TIFF kind (only classic TIFF is read)")
        val ifd = bb.getInt(4).toLong() and 0xFFFFFFFFL
        if (ifd <= 0 || ifd + 2 > b.size) throw HeightTiffException("Broken TIFF directory")
        val n = bb.getShort(ifd.toInt()).toInt() and 0xFFFF
        val tags = HashMap<Int, Entry>()
        for (i in 0 until n) {
            val p = ifd.toInt() + 2 + i * 12
            val tag = bb.getShort(p).toInt() and 0xFFFF; val type = bb.getShort(p + 2).toInt() and 0xFFFF
            val count = bb.getInt(p + 4); val size = typeSize(type).toLong() * count
            if (count < 0 || size > 64L * 1024 * 1024) throw HeightTiffException("Broken TIFF tag $tag")
            val data = if (size <= 4) b.copyOfRange(p + 8, p + 8 + size.toInt()) else {
                val off = bb.getInt(p + 8).toLong() and 0xFFFFFFFFL
                if (off + size > b.size) throw HeightTiffException("TIFF tag $tag points past the end (cut-off download?)")
                b.copyOfRange(off.toInt(), (off + size).toInt())
            }
            tags[tag] = Entry(type, count, data)
        }

        fun nums(e: Entry?): DoubleArray? {
            if (e == null) return null
            val v = ByteBuffer.wrap(e.data).order(order)
            return DoubleArray(e.count) { i ->
                when (e.type) {
                    1, 7 -> (v.get(i).toInt() and 0xFF).toDouble(); 6 -> v.get(i).toDouble()
                    3 -> (v.getShort(i * 2).toInt() and 0xFFFF).toDouble(); 8 -> v.getShort(i * 2).toDouble()
                    4, 13 -> (v.getInt(i * 4).toLong() and 0xFFFFFFFFL).toDouble(); 9 -> v.getInt(i * 4).toDouble()
                    11 -> v.getFloat(i * 4).toDouble(); 12 -> v.getDouble(i * 8)
                    5 -> (v.getInt(i * 8).toLong() and 0xFFFFFFFFL).toDouble() / (v.getInt(i * 8 + 4).toLong() and 0xFFFFFFFFL).toDouble()
                    10 -> v.getInt(i * 8).toDouble() / v.getInt(i * 8 + 4).toDouble()
                    else -> throw HeightTiffException("Unsupported TIFF field type ${e.type}")
                }
            }
        }
        fun one(tag: Int): Int? = nums(tags[tag])?.firstOrNull()?.toInt()

        val width = one(256) ?: throw HeightTiffException("Image width missing")
        val height = one(257) ?: throw HeightTiffException("Image height missing")
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_PIXELS) throw HeightTiffException("Unexpected heights size $width × $height")
        if ((one(277) ?: 1) != 1) throw HeightTiffException("Expected one band of heights")
        val bits = one(258) ?: 1
        val fmt = one(339) ?: 1
        if (bits !in listOf(8, 16, 32, 64) || (fmt == 3 && bits !in listOf(32, 64)) || fmt !in 1..3) throw HeightTiffException("Unsupported sample type ($bits-bit, format $fmt)")
        val comp = one(259) ?: 1
        if (comp !in listOf(1, 5, 8, 32946)) throw HeightTiffException("Unsupported compression $comp")
        val pred = one(317) ?: 1
        if (pred !in 1..3) throw HeightTiffException("Unsupported predictor $pred")
        val noData = tags[42113]?.data?.toString(Charsets.US_ASCII)?.trim('\u0000', ' ')?.toDoubleOrNull()

        val tiled = tags.containsKey(322)
        val bw = if (tiled) one(322)!! else width
        val bh = if (tiled) one(323) ?: throw HeightTiffException("Tile height missing") else min(one(278) ?: height, height)
        val offs = nums(tags[if (tiled) 324 else 273]) ?: throw HeightTiffException("Data offsets missing")
        val cnts = nums(tags[if (tiled) 325 else 279]) ?: throw HeightTiffException("Data sizes missing")
        val bps = bits / 8
        val out = FloatArray(width * height) { Float.NaN }
        val perRow = if (tiled) (width + bw - 1) / bw else 1

        for (idx in offs.indices) {
            val off = offs[idx].toLong(); val cnt = cnts.getOrNull(idx)?.toLong() ?: 0L
            if (off <= 0 || cnt <= 0) continue
            if (off + cnt > b.size) throw HeightTiffException("Heights data is cut short (incomplete download?)")
            val bx = if (tiled) idx % perRow else 0; val by = if (tiled) idx / perRow else idx
            val rows = if (tiled) bh else min(bh, height - by * bh)
            if (rows <= 0) continue
            val expected = bw * rows * bps
            val raw = b.copyOfRange(off.toInt(), (off + cnt).toInt())
            val data = when (comp) { 1 -> raw; 5 -> lzw(raw, expected); else -> inflate(raw, expected) }
            if (data.size < expected) throw HeightTiffException("Heights block $idx is cut short")
            val rowBytes = bw * bps
            if (pred == 3) {
                val tmp = ByteArray(rowBytes)
                for (r in 0 until rows) {
                    val base = r * rowBytes
                    for (i in 1 until rowBytes) data[base + i] = (data[base + i] + data[base + i - 1]).toByte()
                    System.arraycopy(data, base, tmp, 0, rowBytes)
                    for (k in 0 until bw) for (j in 0 until bps) data[base + k * bps + j] = tmp[j * bw + k]
                }
            }
            val v = ByteBuffer.wrap(data, 0, expected).order(if (pred == 3) ByteOrder.BIG_ENDIAN else order)
            val block = DoubleArray(bw * rows) { i ->
                when (fmt) {
                    3 -> if (bps == 4) v.getFloat(i * 4).toDouble() else v.getDouble(i * 8)
                    2 -> when (bps) { 1 -> v.get(i).toDouble(); 2 -> v.getShort(i * 2).toDouble(); 4 -> v.getInt(i * 4).toDouble(); else -> v.getLong(i * 8).toDouble() }
                    else -> when (bps) { 1 -> (v.get(i).toInt() and 0xFF).toDouble(); 2 -> (v.getShort(i * 2).toInt() and 0xFFFF).toDouble(); 4 -> (v.getInt(i * 4).toLong() and 0xFFFFFFFFL).toDouble(); else -> v.getLong(i * 8).toDouble() }
                }
            }
            if (pred == 2) for (r in 0 until rows) for (c in 1 until bw) block[r * bw + c] += block[r * bw + c - 1]
            for (r in 0 until rows) {
                val row = by * bh + r; if (row >= height) break
                for (c in 0 until bw) {
                    val col = bx * bw + c; if (col >= width) break
                    val h = block[r * bw + c]
                    val bad = h.isNaN() || (noData != null && abs(h - noData) < 1e-3 * max(1.0, abs(noData))) || h < -1000.0 || h > 9000.0
                    out[row * width + col] = if (bad) Float.NaN else h.toFloat()
                }
            }
        }

        // placement: ModelPixelScale + ModelTiepoint in degrees (PixelIsArea: the tie point is the outer corner)
        val scale = nums(tags[33550]); val tie = nums(tags[33922])
        val place = if (scale != null && tie != null && tie.size >= 6 && scale[0] > 0 && scale[1] > 0 &&
            abs(tie[3]) <= 180 && abs(tie[4]) <= 90 && abs(scale[0] * width - (asked.east - asked.west)) < 0.5 * (asked.east - asked.west) + 1e-9) {
            val pointPixel = rasterIsPoint(nums(tags[34735]))
            val west = tie[3] - tie[0] * scale[0] - if (pointPixel) scale[0] / 2 else 0.0
            val north = tie[4] + tie[1] * scale[1] + if (pointPixel) scale[1] / 2 else 0.0
            GridPlace(width, height, west, north, scale[0], scale[1])
        } else GridPlace(width, height, asked.west, asked.north, (asked.east - asked.west) / width, (asked.north - asked.south) / height)
        return HeightGrid(place, out)
    }

    /** GeoKey 1025 (GTRasterTypeGeoKey) = 2 means PixelIsPoint. */
    private fun rasterIsPoint(keys: DoubleArray?): Boolean {
        if (keys == null || keys.size < 4) return false
        val count = keys[3].toInt()
        for (k in 0 until count) {
            val i = 4 + k * 4; if (i + 3 >= keys.size) break
            if (keys[i].toInt() == 1025 && keys[i + 1].toInt() == 0) return keys[i + 3].toInt() == 2
        }
        return false
    }

    private fun inflate(raw: ByteArray, expected: Int): ByteArray {
        val inf = Inflater(); inf.setInput(raw)
        val out = ByteArray(expected); var n = 0
        try {
            while (n < expected && !inf.finished()) {
                val k = inf.inflate(out, n, expected - n)
                if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break
                n += k
            }
        } finally { inf.end() }
        return if (n == expected) out else out.copyOf(n)
    }

    /** TIFF LZW (MSB-first codes, 9 to 12 bits, clear 256, end 257, early change). */
    internal fun lzw(input: ByteArray, expected: Int): ByteArray {
        val out = ByteArrayOutputStream(max(16, expected))
        val prefix = IntArray(4096); val suffix = ByteArray(4096); val length = IntArray(4096)
        for (i in 0 until 256) { suffix[i] = i.toByte(); length[i] = 1; prefix[i] = -1 }
        var bits = 9; var next = 258; var old = -1; var bitPos = 0L; val total = input.size * 8L
        val buf = ByteArray(4096)
        fun first(code: Int): Byte { var c = code; while (prefix[c] >= 0) c = prefix[c]; return suffix[c] }
        fun emit(code: Int) { val len = length[code]; var c = code; var i = len - 1; while (i >= 0) { buf[i] = suffix[c]; c = prefix[c]; i-- }; out.write(buf, 0, len) }
        while (bitPos + bits <= total && out.size() < expected) {
            var code = 0
            for (k in 0 until bits) { val p = bitPos + k; code = (code shl 1) or ((input[(p ushr 3).toInt()].toInt() ushr (7 - (p and 7).toInt())) and 1) }
            bitPos += bits
            if (code == 257) break
            if (code == 256) { bits = 9; next = 258; old = -1; continue }
            if (old == -1) { if (code > 255) break; emit(code); old = code; continue }
            if (code < next) { emit(code); if (next < 4096) { prefix[next] = old; suffix[next] = first(code); length[next] = length[old] + 1; next++ } }
            else if (code == next) { if (next < 4096) { prefix[next] = old; suffix[next] = first(old); length[next] = length[old] + 1; next++ }; emit(code) }
            else break
            old = code
            if (next + 1 >= (1 shl bits) && bits < 12) bits++
        }
        return out.toByteArray()
    }
}
