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
     * A map marker at [x], [y] that would be hidden (outside [area], or under one of [blocks] such as the right-side rail):
     * where a [s] x [s] stand-in goes, at the edge of [area] nearest to it, slid along that edge off any block. Null when
     * the marker itself is in plain view. If every spot along the edge is covered, the nearest one is used anyway.
     */
    fun edgeSpot(x: Float, y: Float, s: Float, area: Box, blocks: Collection<Box>): Box? {
        if (area.right - area.left < s || area.bottom - area.top < s) return null
        val inView = x >= area.left && x <= area.right && y >= area.top && y <= area.bottom
        if (inView && blocks.none { x >= it.left && x <= it.right && y >= it.top && y <= it.bottom }) return null
        val cx = x.coerceIn(area.left + s / 2, area.right - s / 2)
        val cy = y.coerceIn(area.top + s / 2, area.bottom - s / 2)
        fun at(px: Float, py: Float) = Box(px - s / 2, py - s / 2, px + s / 2, py + s / 2)
        // off the left or right side (or under a block inside): slide up and down; off the top or bottom: slide sideways
        val vertical = x < area.left || x > area.right || inView
        val span = if (vertical) area.bottom - area.top else area.right - area.left
        var step = 0f
        while (step <= span) {
            for (d in if (step == 0f) listOf(0f) else listOf(step, -step)) {
                val b = if (vertical) at(cx, cy + d) else at(cx + d, cy)
                if (free(b, area, blocks)) return b
            }
            step += s / 2
        }
        return at(cx, cy)
    }
}
