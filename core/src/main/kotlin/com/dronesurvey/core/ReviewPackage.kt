package com.dronesurvey.core

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The phone side of a model review copy (.dsreview, docs/REVIEW_PACKAGE.md): a zip the Windows planner makes from a finished
 * model, opened here to look at only. Nothing in it flies, plans or changes anything on the drone, and nothing in it can
 * lift a lock. Reading is careful because the file came from somewhere else: sizes are capped while reading (not trusted
 * from the zip), unknown fields are ignored, a newer major version is refused, and a layer that doesn't read is left out
 * with a plain reason instead of failing the whole copy. Big layers are thinned for the phone while they stream in, and
 * missing ground stays missing: no-data cells are never filled from their neighbours.
 */
enum class ReviewScale(val wire: String) {
    LOCAL("local"), APPROXIMATE("approximate"), SURVEYED("surveyed");

    /** Feet, acres and distance tools are shown only when the copy has a real-world scale. */
    val showsDistances: Boolean get() = this != LOCAL

    companion object { fun of(s: String?) = entries.firstOrNull { it.wire == s } }
}

enum class ReviewLayerKind(val wire: String) {
    POINTS("points"), GROUND("ground"), COVERAGE("coverage"), IMAGE("image");

    companion object { fun of(s: String?) = entries.firstOrNull { it.wire == s } }
}

data class ReviewLayer(
    val id: String, val kind: ReviewLayerKind, val name: String, val file: String, val source: String,
    val date: String?, val aligned: Boolean, val notes: String,
)

/** Metres in the copy's local frame: x east, y north, z up, from its origin. */
data class ReviewBounds(val minX: Double, val minY: Double, val minZ: Double, val maxX: Double, val maxY: Double, val maxZ: Double) {
    val width: Double get() = maxX - minX
    val depth: Double get() = maxY - minY
    val height: Double get() = maxZ - minZ
}

data class ReviewInfo(
    val name: String, val createdBy: String, val createdAt: String, val scale: ReviewScale, val crs: String?,
    val origin: LatLon?, val originAltM: Double?, val bounds: ReviewBounds, val layers: List<ReviewLayer>,
    /** Findings in the file. Phase 1 shows none of them; the count is only so the screen can say they were left out. */
    val findingsCount: Int,
) {
    /** The copy says where it is on Earth (A01 "Location included"). */
    val hasLocation: Boolean get() = origin != null
}

/** A thinned point sample: xyz packed 3 floats per point, colours as opaque ARGB. */
class ReviewPoints(val count: Int, val xyz: FloatArray, val colors: IntArray, val inFile: Int) {
    val thinned: Boolean get() = count < inFile
    fun minZ(): Float { var m = Float.POSITIVE_INFINITY; for (i in 0 until count) m = min(m, xyz[i * 3 + 2]); return m }
    fun maxZ(): Float { var m = Float.NEGATIVE_INFINITY; for (i in 0 until count) m = max(m, xyz[i * 3 + 2]); return m }
}

/**
 * A ground height grid, thinned for the phone. [originX], [originY] are the local x, y of the grid's north-west corner
 * (outer edge of the first cell); row 0 is the north edge. NaN = no data.
 */
class ReviewGround(val cols: Int, val rows: Int, val cellM: Float, val originX: Float, val originY: Float, val heights: FloatArray,
                   val fileCols: Int, val fileRows: Int) {
    fun at(c: Int, r: Int): Float = heights[r * cols + c]
    val dataCells: Int get() = heights.count { !it.isNaN() }
    val dataFraction: Double get() = if (heights.isEmpty()) 0.0 else dataCells.toDouble() / heights.size
    fun minZ(): Float = heights.filter { !it.isNaN() }.minOrNull() ?: Float.NaN
    fun maxZ(): Float = heights.filter { !it.isNaN() }.maxOrNull() ?: Float.NaN
}

class ReviewPackage(
    val info: ReviewInfo,
    val points: Map<String, ReviewPoints>,
    val ground: Map<String, ReviewGround>,
    /** Coverage masks (PNG) and overhead pictures (JPEG), still encoded: the app decodes them at screen size. */
    val pictures: Map<String, ByteArray>,
    /** Layers that are listed but couldn't be used, each with a plain reason. */
    val problems: List<String>,
) {
    /** Layers that read, in file order. */
    val layers: List<ReviewLayer> get() = info.layers.filter { it.id in points || it.id in ground || it.id in pictures }
    fun layer(id: String) = info.layers.firstOrNull { it.id == id }
    val pointLayer: ReviewLayer? get() = layers.firstOrNull { it.kind == ReviewLayerKind.POINTS }
    val groundLayer: ReviewLayer? get() = layers.firstOrNull { it.kind == ReviewLayerKind.GROUND && (ground[it.id]?.dataCells ?: 0) > 0 }
    /** Layers that may be overlaid or swiped against each other (A04); a layer with aligned: false is only ever shown alone. */
    val alignedLayers: List<ReviewLayer> get() = layers.filter { it.aligned }
    val canSwipe: Boolean get() = alignedLayers.size >= 2
}

class ReviewException(message: String) : Exception(message)

object ReviewReader {
    const val FORMAT = "dronesurvey-review"
    const val MAJOR_VERSION = 1
    const val EXTENSION = "dsreview"
    /** The copy's size cap (docs/REVIEW_PACKAGE.md). */
    const val MAX_BYTES = 200L * 1024 * 1024
    /** Most points a points layer may hold (the planner thins to fit). */
    const val MAX_FILE_POINTS = 2_000_000
    /** Points kept on the phone for the viewer: enough to read the shape, light enough to turn smoothly. */
    const val PHONE_POINTS = 200_000
    /** Ground grid cells kept on the phone (longer side). */
    const val PHONE_GROUND_SIDE = 400
    private const val MAX_JSON_BYTES = 2L * 1024 * 1024
    private const val MAX_PICTURE_BYTES = 40L * 1024 * 1024
    private const val MAX_GROUND_CELLS = 50_000_000L

    /** Reads a copy saved on the phone. Throws [ReviewException] with a plain reason when it can't be used at all. */
    fun read(file: File, phonePoints: Int = PHONE_POINTS, groundSide: Int = PHONE_GROUND_SIDE): ReviewPackage {
        if (file.length() > MAX_BYTES) throw ReviewException("That file is bigger than a review copy can be (200 MB).")
        val zip = try { ZipFile(file) } catch (e: Exception) { throw ReviewException("That isn't a review copy (not a .dsreview zip).") }
        zip.use { z ->
            val jsonEntry = z.getEntry("review.json") ?: throw ReviewException("That isn't a review copy: review.json is missing.")
            val text = z.getInputStream(jsonEntry).use { String(readCapped(it, MAX_JSON_BYTES, "review.json"), Charsets.UTF_8) }
            val info = parseInfo(text)
            val points = LinkedHashMap<String, ReviewPoints>()
            val ground = LinkedHashMap<String, ReviewGround>()
            val pictures = LinkedHashMap<String, ByteArray>()
            val problems = ArrayList<String>()
            var budget = MAX_BYTES
            for (l in info.layers) {
                val e = z.getEntry(l.file)
                if (e == null || e.isDirectory) { problems += "${l.name}: its file isn't in the copy."; continue }
                try {
                    z.getInputStream(e).use { raw ->
                        val input = CappedStream(raw, budget, l.name)
                        when (l.kind) {
                            ReviewLayerKind.POINTS -> points[l.id] = readPoints(input, phonePoints)
                            ReviewLayerKind.GROUND -> ground[l.id] = readGround(input, groundSide)
                            ReviewLayerKind.COVERAGE, ReviewLayerKind.IMAGE -> {
                                val bytes = readCapped(input, MAX_PICTURE_BYTES, l.name)
                                if (!looksLikePicture(bytes, l.kind)) throw ReviewException("${l.name}: the picture isn't a ${if (l.kind == ReviewLayerKind.IMAGE) "JPEG" else "PNG"}.")
                                pictures[l.id] = bytes
                            }
                        }
                        budget -= input.read
                    }
                } catch (x: ReviewException) {
                    problems += x.message ?: "${l.name} couldn't be read."
                } catch (x: Exception) {
                    problems += "${l.name} couldn't be read."
                }
            }
            if (points.isEmpty() && ground.isEmpty() && pictures.isEmpty())
                throw ReviewException(problems.firstOrNull()?.let { "Nothing in this copy could be shown. $it" } ?: "This copy has no layers to show.")
            return ReviewPackage(info, points, ground, pictures, problems)
        }
    }

    /** Reads review.json. Unknown fields are ignored; a newer major version is refused. */
    fun parseInfo(text: String): ReviewInfo {
        val root = try { MissionJson.parse(text) } catch (e: Exception) { throw ReviewException("review.json doesn't read: ${e.message}") }
        val o = root as? Map<*, *> ?: throw ReviewException("review.json doesn't read.")
        if (o["format"] != FORMAT) throw ReviewException("That isn't a review copy (format is not $FORMAT).")
        val major = when (val v = o["version"]) {
            is Number -> v.toDouble().toInt()
            is String -> v.substringBefore('.').trim().toIntOrNull()
            else -> null
        } ?: throw ReviewException("review.json has no version.")
        if (major > MAJOR_VERSION) throw ReviewException("This copy was made by a newer planner (version $major). Update the app to open it.")
        if (major < 1) throw ReviewException("review.json has an unknown version.")
        val scale = ReviewScale.of(o["scale"] as? String) ?: ReviewScale.LOCAL
        val b = o["bounds"] as? Map<*, *> ?: throw ReviewException("review.json has no bounds.")
        fun num(m: Map<*, *>, k: String): Double = (m[k] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: throw ReviewException("review.json bounds are missing $k.")
        val bounds = ReviewBounds(num(b, "minX"), num(b, "minY"), num(b, "minZ"), num(b, "maxX"), num(b, "maxY"), num(b, "maxZ"))
        if (bounds.width <= 0 || bounds.depth <= 0 || bounds.height < 0) throw ReviewException("review.json bounds are empty.")
        val origin = (o["origin"] as? Map<*, *>)?.let { m ->
            val lat = (m["lat"] as? Number)?.toDouble(); val lon = (m["lon"] as? Number)?.toDouble()
            if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) null else LatLon(lat, lon) to (m["altM"] as? Number)?.toDouble()
        }
        val seen = HashSet<String>()
        val layers = (o["layers"] as? List<*>).orEmpty().mapNotNull { e ->
            val m = e as? Map<*, *> ?: return@mapNotNull null
            val kind = ReviewLayerKind.of(m["kind"] as? String) ?: return@mapNotNull null   // a kind from a later version: skip it
            val id = (m["id"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val file = (m["file"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            ReviewLayer(id, kind, (m["name"] as? String)?.takeIf { it.isNotBlank() } ?: defaultName(kind), file,
                (m["source"] as? String).orEmpty(), (m["date"] as? String)?.takeIf { DATE.matches(it) }, m["aligned"] == true,
                (m["notes"] as? String).orEmpty())
        }
        return ReviewInfo(
            name = (o["name"] as? String)?.takeIf { it.isNotBlank() } ?: "Review copy",
            createdBy = (o["createdBy"] as? String).orEmpty(), createdAt = (o["createdAt"] as? String).orEmpty(),
            scale = scale, crs = (o["crs"] as? String)?.takeIf { it.startsWith("EPSG:") },
            origin = origin?.first, originAltM = origin?.second, bounds = bounds, layers = layers,
            findingsCount = (o["findings"] as? List<*>)?.size ?: 0,
        )
    }

    private val DATE = Regex("\\d{4}-\\d{2}-\\d{2}")
    private fun defaultName(k: ReviewLayerKind) = when (k) {
        ReviewLayerKind.POINTS -> "Photo points"; ReviewLayerKind.GROUND -> "Ground"
        ReviewLayerKind.COVERAGE -> "Coverage"; ReviewLayerKind.IMAGE -> "Overhead picture"
    }

    /**
     * DSPT points, thinned while reading to at most [limit]: every k-th point, so the sample stays spread over the whole
     * model in the order the planner wrote it. Points with a non-finite coordinate are dropped.
     */
    fun readPoints(input: InputStream, limit: Int = PHONE_POINTS): ReviewPoints {
        val d = DataInputStream(input.buffered(256 * 1024))
        val head = ByteArray(8)
        try { d.readFully(head) } catch (e: EOFException) { throw ReviewException("The points file is empty.") }
        if (String(head, 0, 4, Charsets.US_ASCII) != "DSPT") throw ReviewException("The points file isn't in the review format.")
        val count = le32(head, 4)
        if (count < 0 || count > MAX_FILE_POINTS) throw ReviewException("The points file says it has too many points.")
        val step = max(1, ceil(count.toDouble() / max(1, limit)).toInt())
        val keep = (count + step - 1) / step
        val xyz = FloatArray(keep * 3); val colors = IntArray(keep)
        val rec = ByteArray(16)
        var n = 0
        for (i in 0 until count) {
            try { d.readFully(rec) } catch (e: EOFException) { throw ReviewException("The points file ends early (${i} of $count points).") }
            if (i % step != 0 || n >= keep) continue
            val x = Float.fromBits(le32(rec, 0)); val y = Float.fromBits(le32(rec, 4)); val z = Float.fromBits(le32(rec, 8))
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            xyz[n * 3] = x; xyz[n * 3 + 1] = y; xyz[n * 3 + 2] = z
            colors[n] = (0xFF shl 24) or ((rec[12].toInt() and 0xFF) shl 16) or ((rec[13].toInt() and 0xFF) shl 8) or (rec[14].toInt() and 0xFF)
            n++
        }
        if (n == 0) throw ReviewException("The points file has no usable points.")
        return ReviewPoints(n, if (n == keep) xyz else xyz.copyOf(n * 3), if (n == keep) colors else colors.copyOf(n), count)
    }

    /**
     * DSGR ground, thinned while reading to at most [side] cells on its longer side by averaging blocks of cells. A block
     * has a height only when at least half of its cells do; otherwise it stays no data. Holes are never filled.
     */
    fun readGround(input: InputStream, side: Int = PHONE_GROUND_SIDE): ReviewGround {
        val d = DataInputStream(input.buffered(256 * 1024))
        val head = ByteArray(24)
        try { d.readFully(head) } catch (e: EOFException) { throw ReviewException("The ground file is too short.") }
        if (String(head, 0, 4, Charsets.US_ASCII) != "DSGR") throw ReviewException("The ground file isn't in the review format.")
        val cols = le32(head, 4); val rows = le32(head, 8)
        val cellM = Float.fromBits(le32(head, 12)); val ox = Float.fromBits(le32(head, 16)); val oy = Float.fromBits(le32(head, 20))
        if (cols <= 0 || rows <= 0 || cols.toLong() * rows > MAX_GROUND_CELLS) throw ReviewException("The ground file has an impossible size.")
        if (!(cellM > 0f) || !cellM.isFinite() || !ox.isFinite() || !oy.isFinite()) throw ReviewException("The ground file's cell size or corner doesn't read.")
        val f = max(1, ceil(max(cols, rows).toDouble() / max(1, side)).toInt())
        val oc = (cols + f - 1) / f; val orows = (rows + f - 1) / f
        val sum = DoubleArray(oc * orows); val have = IntArray(oc * orows); val total = IntArray(oc * orows)
        val row = ByteArray(cols * 4)
        for (r in 0 until rows) {
            try { d.readFully(row) } catch (e: EOFException) { throw ReviewException("The ground file ends early (row ${r + 1} of $rows).") }
            val br = (r / f) * oc
            for (c in 0 until cols) {
                val h = Float.fromBits(le32(row, c * 4))
                val k = br + c / f
                total[k]++
                if (h.isFinite()) { sum[k] += h; have[k]++ }
            }
        }
        val heights = FloatArray(oc * orows) { k -> if (have[k] > 0 && have[k] * 2 >= total[k]) (sum[k] / have[k]).toFloat() else Float.NaN }
        return ReviewGround(oc, orows, cellM * f, ox, oy, heights, cols, rows)
    }

    private fun looksLikePicture(b: ByteArray, kind: ReviewLayerKind): Boolean = when (kind) {
        ReviewLayerKind.IMAGE -> b.size > 3 && (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xFF) == 0xD8
        else -> b.size > 8 && (b[0].toInt() and 0xFF) == 0x89 && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()
    }

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun readCapped(input: InputStream, cap: Long, what: String): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024); var total = 0L
        while (true) {
            val r = input.read(buf); if (r < 0) break
            total += r; if (total > cap) throw ReviewException("$what is too big.")
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    /** Counts what is read and stops at [cap], whatever sizes the zip claims (a small zip can unpack huge). */
    private class CappedStream(input: InputStream, private val cap: Long, private val what: String) : FilterInputStream(input) {
        var read = 0L
        private fun add(n: Int) { if (n > 0) { read += n; if (read > cap) throw ReviewException("$what makes the copy bigger than 200 MB.") } }
        override fun read(): Int = super.read().also { if (it >= 0) add(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { add(it) }
        override fun skip(n: Long): Long = super.skip(n).also { add(it.toInt()) }
    }
}

/** Plain words about a review copy for the screens. Feet and acres only when the copy has a real-world scale. */
object ReviewWords {
    fun scaleLine(s: ReviewScale): String = when (s) {
        ReviewScale.LOCAL -> "Local scale: shape only, no feet or distances"
        ReviewScale.APPROXIMATE -> "Approximate scale from photo GPS"
        ReviewScale.SURVEYED -> "Surveyed scale from ground control"
    }

    /** "About 820 × 640 ft, 12 acres", or null when the copy has no real-world scale. */
    fun sizeLine(info: ReviewInfo): String? {
        if (!info.scale.showsDistances) return null
        val w = info.bounds.width * 3.28084; val d = info.bounds.depth * 3.28084
        val acres = info.bounds.width * info.bounds.depth / 4046.856
        val about = if (info.scale == ReviewScale.APPROXIMATE) "About " else ""
        val a = if (acres >= 10) String.format(Locale.US, "%.0f", acres) else String.format(Locale.US, "%.1f", acres)
        return String.format(Locale.US, "%s%.0f × %.0f ft, %s acres", about, w, d, a)
    }

    /** "200,000 of 1,834,112 points" when thinned. */
    fun pointsLine(p: ReviewPoints): String =
        if (p.thinned) String.format(Locale.US, "Reduced sample: %,d of %,d points", p.count, p.inFile)
        else String.format(Locale.US, "%,d points", p.count)

    fun gapLine(g: ReviewGround): String? {
        val pct = ((1.0 - g.dataFraction) * 100).roundToInt()
        return when {
            g.dataCells == g.heights.size -> null
            pct < 1 -> "A few small gaps have no ground data; they stay empty."
            else -> "$pct% of the area has no ground data; those gaps stay empty."
        }
    }

    /** A nice round scale-bar length in feet for [metresAcross] of view, or null when the copy has no real-world scale. */
    fun scaleBarFt(metresAcross: Double, scale: ReviewScale): Int? {
        if (!scale.showsDistances || metresAcross <= 0) return null
        val target = metresAcross * 3.28084 / 4
        return listOf(10, 20, 25, 50, 100, 200, 250, 500, 1000, 2000, 2500, 5000).lastOrNull { it <= target } ?: 10
    }
}

/** The review screen's three views (A02-A04, A07). */
enum class ReviewTab(val label: String) { POINTS("Points"), GROUND("Ground"), COMPARE("Compare") }

/** What the review screen offers for a copy, and the swipe's layer choices. Only aligned layers are ever paired. */
object ReviewChoices {
    /** Ground is always offered, so a copy without it says so (A07) instead of hiding the question. */
    fun tabs(p: ReviewPackage): List<ReviewTab> = buildList {
        if (p.pointLayer != null) add(ReviewTab.POINTS)
        add(ReviewTab.GROUND)
        add(ReviewTab.COMPARE)
    }

    fun firstTab(p: ReviewPackage): ReviewTab = if (p.pointLayer != null) ReviewTab.POINTS else ReviewTab.GROUND

    /**
     * The swipe's starting pair: photos (points, or a picture) on the left and ground on the right when both are aligned,
     * otherwise the first two aligned layers. Null when fewer than two layers are aligned.
     */
    fun swipePair(p: ReviewPackage): Pair<String, String>? {
        val a = p.alignedLayers
        if (a.size < 2) return null
        val right = a.firstOrNull { it.kind == ReviewLayerKind.GROUND && it.id == p.groundLayer?.id } ?: a[1]
        val left = a.firstOrNull { it.id != right.id && (it.kind == ReviewLayerKind.POINTS || it.kind == ReviewLayerKind.IMAGE) }
            ?: a.first { it.id != right.id }
        return left.id to right.id
    }

    /** The next aligned layer after [current], skipping [other] (the layer on the swipe's other side). */
    fun nextAligned(p: ReviewPackage, current: String, other: String): String {
        val ids = p.alignedLayers.map { it.id }.filter { it != other }
        if (ids.isEmpty()) return current
        val i = ids.indexOf(current)
        return ids[(i + 1).mod(ids.size)]
    }

    /** The next layer of any kind, for looking at one layer alone (unaligned layers are only ever shown this way). */
    fun nextAny(p: ReviewPackage, current: String): String {
        val ids = p.layers.map { it.id }
        if (ids.isEmpty()) return current
        return ids[(ids.indexOf(current) + 1).mod(ids.size)]
    }

    /** "Different years" (A04) when both layers carry dates in different years. */
    fun differentYears(p: ReviewPackage, a: String, b: String): Boolean {
        val ya = p.layer(a)?.date?.take(4); val yb = p.layer(b)?.date?.take(4)
        return ya != null && yb != null && ya != yb
    }

    /** "Photo 2026", "Ground 2021": the layer's name, with its year when the name doesn't already say it. */
    fun label(l: ReviewLayer): String {
        val y = l.date?.take(4)
        return if (y == null || l.name.contains(y)) l.name else "${l.name} $y"
    }
}
