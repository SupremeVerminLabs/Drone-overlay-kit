package com.dronesurvey.core

/**
 * How much of the open camera view things drawn over it cover, in screen pixels. The open view is the picture between the
 * flight column, the rail, the top bar and the bottom row; cards, gauges and messages may cover at most [LIMIT] of it
 * outside a menu, so optional ones (gauges, histogram, obstacle card) give way, least important first.
 */
object ViewCover {
    const val LIMIT = 0.5

    /** The share (0..1) of [area] that the union of [rects] covers; overlaps count once. */
    fun fraction(area: ArLabels.Box, rects: List<ArLabels.Box>): Double {
        val total = (area.right - area.left).toDouble() * (area.bottom - area.top)
        if (total <= 0.0) return 0.0
        val clipped = rects.mapNotNull { r ->
            val l = maxOf(r.left, area.left); val t = maxOf(r.top, area.top); val rr = minOf(r.right, area.right); val b = minOf(r.bottom, area.bottom)
            if (l < rr && t < b) ArLabels.Box(l, t, rr, b) else null
        }
        // sweep across x: in each slab, merge the y spans of the boxes that cross it
        val xs = clipped.flatMap { listOf(it.left, it.right) }.distinct().sorted()
        var covered = 0.0
        for (i in 0 until xs.size - 1) {
            val x0 = xs[i]; val x1 = xs[i + 1]
            val spans = clipped.filter { it.left <= x0 && it.right >= x1 }.map { it.top to it.bottom }.sortedBy { it.first }
            var h = 0.0; var top = Float.NaN; var bottom = Float.NaN
            for ((t, b) in spans) {
                if (top.isNaN() || t > bottom) { if (!top.isNaN()) h += bottom - top; top = t; bottom = b } else bottom = maxOf(bottom, b)
            }
            if (!top.isNaN()) h += bottom - top
            covered += h * (x1 - x0)
        }
        return covered / total
    }

    /**
     * How many of [optional] (most important first) may show over [area] next to [fixed], which always shows: the first ones
     * that keep the cover at or under [limit]. It stops at the first that doesn't fit, so a column of cards loses its bottom
     * cards and never a card in the middle.
     */
    fun admit(area: ArLabels.Box, fixed: List<ArLabels.Box>, optional: List<ArLabels.Box>, limit: Double = LIMIT): Int {
        for (n in optional.indices) if (fraction(area, fixed + optional.subList(0, n + 1)) > limit + 1e-9) return n
        return optional.size
    }
}
