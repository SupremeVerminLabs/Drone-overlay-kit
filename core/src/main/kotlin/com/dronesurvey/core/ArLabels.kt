package com.dronesurvey.core

/**
 * Where an AR pin's label goes on the picture, in screen pixels: above the pin, slid sideways to stay inside the centre,
 * else below it. A label never covers a control or panel ([place] gives null and the pin is drawn as a dot alone).
 */
object ArLabels {
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun overlaps(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
        fun inside(o: Box) = left >= o.left && right <= o.right && top >= o.top && bottom <= o.bottom
    }

    fun free(b: Box, area: Box, blocks: Collection<Box>) = b.inside(area) && blocks.none { it.overlaps(b) }

    /** A [w] x [h] label for a pin at [x], [y], [gap] above or below it. */
    fun place(x: Float, y: Float, w: Float, h: Float, gap: Float, area: Box, blocks: Collection<Box>): Box? {
        val left = (x - w / 2).coerceIn(area.left, maxOf(area.left, area.right - w))
        return listOf(Box(left, y - gap - h, left + w, y - gap), Box(left, y + gap, left + w, y + gap + h)).firstOrNull { free(it, area, blocks) }
    }

    /**
     * How far in from each edge of a [w] x [h] full-screen map the open part is (left, top, right, bottom), so whatever the
     * map fits into it isn't under a control: the centre [area], pushed in past any of [covers] that sit at the side across
     * the middle of the screen (gauge columns, the Note button) or wholly in its top or bottom quarter (the demo label, a
     * card). Wide boxes across the middle (an open panel) don't count.
     */
    fun sidePadding(w: Float, h: Float, area: Box, covers: Collection<Box>): FloatArray {
        var left = area.left; var top = area.top; var right = area.right; var bottom = area.bottom
        val midTop = area.top + (area.bottom - area.top) * 0.25f; val midBottom = area.bottom - (area.bottom - area.top) * 0.25f
        val cx = (area.left + area.right) / 2
        for (c in covers) when {
            c.bottom <= midTop -> top = maxOf(top, c.bottom)
            c.top >= midBottom -> bottom = minOf(bottom, c.top)
            c.right - c.left > (area.right - area.left) / 2 -> {}
            (c.left + c.right) / 2 < cx -> left = maxOf(left, c.right)
            else -> right = minOf(right, c.left)
        }
        return floatArrayOf(left, top, w - right, h - bottom)
    }
}

