package com.dronesurvey.core

import java.time.Instant
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/**
 * After-landing field check: which of the day's survey photos look blurred, and which parts of the planned area no two
 * sharp photos cover, so they can be reshot the same day. Works only from what the phone has: the survey log's footprints
 * (the same ones the map draws) and, when the pilot asks for it, the drone's small photo previews. A guide for where to
 * look again, not proof that a mapping program will or won't stitch the set.
 */
object Sharpness {
    /** Luminance (0..255) of ARGB pixels, as Android's Bitmap.getPixels gives them. */
    fun luminance(argb: IntArray): IntArray = IntArray(argb.size) { i ->
        val c = argb[i]
        ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
    }

    /**
     * Variance of the 4-neighbour Laplacian over [gray] (row-major, [w] x [h], 0..255): high for crisp edges, low for a
     * blurred picture. Comparable between pictures of the same size only. Too small a picture scores 0.
     */
    fun score(gray: IntArray, w: Int, h: Int): Double {
        require(gray.size >= w * h) { "picture has ${gray.size} pixels, not $w x $h" }
        if (w < 3 || h < 3) return 0.0
        var sum = 0.0; var sum2 = 0.0; var n = 0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                val l = (gray[i - 1] + gray[i + 1] + gray[i - w] + gray[i + w] - 4 * gray[i]).toDouble()
                sum += l; sum2 += l * l; n++
            }
        }
        val mean = sum / n
        return sum2 / n - mean * mean
    }
}

/** Why a part of the area should be shot again. */
enum class GapReason(val label: String) {
    NO_PHOTO("no photo covers it"),
    BLURRED_ONLY("only blurred photos cover it"),
    ONE_VIEW("only one sharp photo covers it"),
}

/** A part of the area to reshoot: its middle, its size and why. */
data class ReshootSpot(val center: LatLon, val areaM2: Double, val reason: GapReason)

data class FieldCheckResult(
    /** The day's photos that were looked at. */
    val photos: Int,
    /** Of those, how many have a footprint (tilt and zoom were known), so they count for coverage. */
    val withFootprint: Int,
    /** Photos whose preview was checked for blur, and their sharpness. Photos not checked count as sharp for coverage. */
    val sharpness: Map<String, Double>,
    /** Record ids of photos that look blurred, worst first. */
    val blurred: List<String>,
    /** The area checked: the planned one, or (with [planned] false) the outline round the photos' footprints. */
    val area: List<LatLon>,
    val planned: Boolean,
    val areaM2: Double,
    /** Share of the area (0..100) that at least [FieldCheck.MIN_VIEWS] sharp photos cover; null with no area to check. */
    val coveredPct: Double?,
    /** Largest first, at most [FieldCheck.MAX_SPOTS]. */
    val spots: List<ReshootSpot>,
)

object FieldCheck {
    /** A spot on the ground needs at least two sharp photos of it for a mapping program to place it. */
    const val MIN_VIEWS = 2
    /** Below this the picture is called blurred whatever the rest of the set looks like (on DJI's 960 x 540 previews). */
    const val BLUR_FLOOR = 15.0
    /** Below this share of the set's middle sharpness a picture is called blurred (with at least [RELATIVE_MIN_SET] checked). */
    const val BLUR_RELATIVE = 0.4
    const val RELATIVE_MIN_SET = 5
    const val MAX_SPOTS = 10
    /** Grid cells over the area; a finer grid finds smaller gaps but takes longer. */
    private const val TARGET_CELLS = 2500
    private const val MIN_CELL_M = 1.0
    /** A gap of fewer cells than this is ignored as edge noise. */
    private const val MIN_SPOT_CELLS = 2

    /** The photos taken on the same local day as the newest photo in [records], oldest first. */
    fun dayPhotos(records: List<SurveyRecord>, zone: ZoneId = ZoneId.systemDefault()): List<SurveyRecord> {
        val photos = records.filter { it.kind == CaptureKind.PHOTO }
        val newest = photos.maxOfOrNull { it.epochMs } ?: return emptyList()
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val d = day(newest)
        return photos.filter { day(it.epochMs) == d }.sortedBy { it.epochMs }
    }

    /** Record ids of the pictures that look blurred, worst first. */
    fun blurred(sharpness: Map<String, Double>): List<String> {
        if (sharpness.isEmpty()) return emptyList()
        val sorted = sharpness.values.sorted()
        val median = sorted[sorted.size / 2]
        val relative = sharpness.size >= RELATIVE_MIN_SET
        return sharpness.entries.filter { (_, s) -> s < BLUR_FLOOR || (relative && s < BLUR_RELATIVE * median) }
            .sortedBy { it.value }.map { it.key }
    }

    /**
     * Checks [photos] against [plannedArea] (null: the outline round the photos' footprints, which finds holes but not
     * missed edges). [sharpness] maps record id to [Sharpness.score] for the photos whose preview was checked.
     */
    fun run(photos: List<SurveyRecord>, plannedArea: List<LatLon>?, sharpness: Map<String, Double> = emptyMap()): FieldCheckResult {
        val shots = photos.filter { it.kind == CaptureKind.PHOTO }
        val withFp = shots.filter { r -> r.footprint.size >= 3 && r.footprint.all { it.valid } }
        val checked = sharpness.filterKeys { id -> shots.any { it.id == id } }
        val blurredIds = blurred(checked)
        val planned = plannedArea?.takeIf { a -> a.size >= 3 && a.all { it.valid } }
        val area = planned ?: hull(withFp.flatMap { it.footprint })
        fun result(areaM2: Double, pct: Double?, spots: List<ReshootSpot>) =
            FieldCheckResult(shots.size, withFp.size, checked, blurredIds, area, planned != null, areaM2, pct, spots)
        if (area.size < 3) return result(0.0, null, emptyList())

        val origin = LatLon(area.sumOf { it.lat } / area.size, area.sumOf { it.lon } / area.size)
        fun en(p: LatLon) = Geo.toEastNorth(origin, p)
        val ring = area.map { en(it) }
        val areaM2 = polygonArea(ring)
        if (areaM2 < 1.0) return result(areaM2, null, emptyList())
        val minE = ring.minOf { it.first }; val maxE = ring.maxOf { it.first }
        val minN = ring.minOf { it.second }; val maxN = ring.maxOf { it.second }
        val cell = max(MIN_CELL_M, sqrt(areaM2 / TARGET_CELLS))
        val cols = ceil((maxE - minE) / cell).toInt().coerceAtLeast(1)
        val rows = ceil((maxN - minN) / cell).toInt().coerceAtLeast(1)
        fun centre(c: Int, r: Int) = (minE + (c + 0.5) * cell) to (minN + (r + 0.5) * cell)

        val inside = BooleanArray(cols * rows)
        for (r in 0 until rows) for (c in 0 until cols) inside[r * cols + c] = inPolygon(ring, centre(c, r))
        val sharpViews = IntArray(cols * rows)
        val blurViews = IntArray(cols * rows)
        val blurredSet = blurredIds.toSet()
        for (photo in withFp) {
            val fp = photo.footprint.map { en(it) }
            val c0 = ((fp.minOf { it.first } - minE) / cell).toInt().coerceIn(0, cols - 1)
            val c1 = ((fp.maxOf { it.first } - minE) / cell).toInt().coerceIn(0, cols - 1)
            val r0 = ((fp.minOf { it.second } - minN) / cell).toInt().coerceIn(0, rows - 1)
            val r1 = ((fp.maxOf { it.second } - minN) / cell).toInt().coerceIn(0, rows - 1)
            val views = if (photo.id in blurredSet) blurViews else sharpViews
            for (r in r0..r1) for (c in c0..c1) {
                val i = r * cols + c
                if (inside[i] && inPolygon(fp, centre(c, r))) views[i]++
            }
        }

        fun reasonAt(i: Int): GapReason? = when {
            !inside[i] || sharpViews[i] >= MIN_VIEWS -> null
            sharpViews[i] == 1 -> GapReason.ONE_VIEW
            blurViews[i] > 0 -> GapReason.BLURRED_ONLY
            else -> GapReason.NO_PHOTO
        }
        val total = inside.count { it }
        if (total == 0) return result(areaM2, null, emptyList())
        val covered = (0 until cols * rows).count { inside[it] && sharpViews[it] >= MIN_VIEWS }

        // neighbouring gap cells (8-way) make one spot; its reason is the worst of its cells
        val seen = BooleanArray(cols * rows)
        val spots = ArrayList<ReshootSpot>()
        for (start in 0 until cols * rows) {
            if (seen[start] || reasonAt(start) == null) continue
            val stack = ArrayDeque(listOf(start)); seen[start] = true
            var n = 0; var se = 0.0; var sn = 0.0; var worst = GapReason.ONE_VIEW
            while (stack.isNotEmpty()) {
                val i = stack.removeLast()
                val reason = reasonAt(i)!!
                if (reason.ordinal < worst.ordinal) worst = reason
                val (e, nn) = centre(i % cols, i / cols); se += e; sn += nn; n++
                for (dr in -1..1) for (dc in -1..1) {
                    val r = i / cols + dr; val c = i % cols + dc
                    if (r !in 0 until rows || c !in 0 until cols) continue
                    val j = r * cols + c
                    if (!seen[j] && reasonAt(j) != null) { seen[j] = true; stack.addLast(j) }
                }
            }
            if (n >= MIN_SPOT_CELLS) spots += ReshootSpot(Geo.fromEastNorth(origin, se / n, sn / n), n * cell * cell, worst)
        }
        return result(areaM2, 100.0 * covered / total, spots.sortedByDescending { it.areaM2 }.take(MAX_SPOTS))
    }

    /** Ray casting in the flat local plane. */
    private fun inPolygon(ring: List<Pair<Double, Double>>, p: Pair<Double, Double>): Boolean {
        var inside = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val (xi, yi) = ring[i]; val (xj, yj) = ring[j]
            if ((yi > p.second) != (yj > p.second) && p.first < (xj - xi) * (p.second - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    private fun polygonArea(ring: List<Pair<Double, Double>>): Double {
        var a = 0.0
        for (i in ring.indices) { val p = ring[i]; val q = ring[(i + 1) % ring.size]; a += p.first * q.second - q.first * p.second }
        return kotlin.math.abs(a) / 2
    }

    /** Convex hull (monotone chain) of [points], counter-clockwise; fewer than 3 points when there is no area. */
    internal fun hull(points: List<LatLon>): List<LatLon> {
        val ps = points.distinct().sortedWith(compareBy({ it.lon }, { it.lat }))
        if (ps.size < 3) return ps
        fun cross(o: LatLon, a: LatLon, b: LatLon) = (a.lon - o.lon) * (b.lat - o.lat) - (a.lat - o.lat) * (b.lon - o.lon)
        val lower = ArrayList<LatLon>()
        for (p in ps) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), p) <= 0) lower.removeAt(lower.size - 1); lower += p }
        val upper = ArrayList<LatLon>()
        for (p in ps.asReversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), p) <= 0) upper.removeAt(upper.size - 1); upper += p }
        return lower.dropLast(1) + upper.dropLast(1)
    }
}
