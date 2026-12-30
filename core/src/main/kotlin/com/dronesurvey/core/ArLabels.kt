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
}
