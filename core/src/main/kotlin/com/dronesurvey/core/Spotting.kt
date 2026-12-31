package com.dronesurvey.core

import kotlin.math.max
import kotlin.math.min

/** What the spotter looks for on the live video. */
enum class SpotKind(val label: String) { PERSON("Person"), VEHICLE("Vehicle"), BOAT("Boat") }

/** One thing found on the picture: [left]..[bottom] are 0..1 of the whole frame from its top-left; [score] 0..1. */
data class Sighting(val kind: SpotKind, val score: Float, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val area: Float get() = max(0f, right - left) * max(0f, bottom - top)
}

/** A part of the frame the model looks at on its own (0..1 of the frame), so small things far below keep more pixels. */
data class SpotTile(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * People and vehicle spotting on the live video (docs/FLIGHT_TESTS.md "People spotting"): the sums around the on-phone
 * model (EfficientDet-Lite0, COCO classes). Pictures only; nothing here talks to the drone.
 */
object Spotting {
    /** Below this the model's guesses are mostly wrong on aerial pictures. */
    const val MIN_SCORE = 0.4f
    const val MAX_SPOTS = 12
    const val SAME_THING_IOU = 0.5f

    /** COCO class index (the model's label list, 0-based) to what is shown; everything else is ignored. */
    fun kindOf(cocoIndex: Int): SpotKind? = when (cocoIndex) {
        0 -> SpotKind.PERSON
        1, 2, 3, 5, 7 -> SpotKind.VEHICLE   // bicycle, car, motorcycle, bus, truck
        8 -> SpotKind.BOAT
        else -> null
    }

    /**
     * Square-ish tiles across a [w] x [h] frame: a wide frame is looked at in two overlapping halves (the model squashes
     * everything to 320 x 320, so two looks keep twice the detail), a squarer one whole.
     */
    fun tiles(w: Int, h: Int): List<SpotTile> {
        if (w <= 0 || h <= 0 || w < h * 1.4f) return listOf(SpotTile(0f, 0f, 1f, 1f))
        val half = min(1f, h.toFloat() / w * 1.1f).coerceAtLeast(0.5f)   // a little wider than square, overlapping in the middle
        return listOf(SpotTile(0f, 0f, half, 1f), SpotTile(1f - half, 0f, 1f, 1f))
    }

    /** A box the model gave in a tile (ymin, xmin, ymax, xmax, 0..1 of the tile) as a [Sighting] on the whole frame. */
    fun inFrame(tile: SpotTile, cocoIndex: Int, score: Float, ymin: Float, xmin: Float, ymax: Float, xmax: Float): Sighting? {
        val kind = kindOf(cocoIndex) ?: return null
        if (score < MIN_SCORE || !score.isFinite()) return null
        val tw = tile.right - tile.left; val th = tile.bottom - tile.top
        fun x(v: Float) = (tile.left + v.coerceIn(0f, 1f) * tw)
        fun y(v: Float) = (tile.top + v.coerceIn(0f, 1f) * th)
        val s = Sighting(kind, score, x(min(xmin, xmax)), y(min(ymin, ymax)), x(max(xmin, xmax)), y(max(ymin, ymax)))
        return s.takeIf { it.area > 0f }
    }

    /** Keeps the best of boxes that overlap (the same thing seen in both tiles), best first, at most [MAX_SPOTS]. */
    fun merge(spots: List<Sighting>): List<Sighting> {
        val kept = ArrayList<Sighting>()
        for (s in spots.sortedByDescending { it.score }) {
            if (kept.none { it.kind == s.kind && iou(it, s) > SAME_THING_IOU }) kept += s
            if (kept.size >= MAX_SPOTS) break
        }
        return kept
    }

    fun iou(a: Sighting, b: Sighting): Float {
        val w = min(a.right, b.right) - max(a.left, b.left); val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        if (w <= 0f || h <= 0f) return 0f
        val i = w * h
        return i / (a.area + b.area - i)
    }

    /** Where a spot on the full picture lands when the app shows only its middle 1/[crop] (the view crop), 0..1 of the view. */
    fun inView(s: Sighting, crop: Float): Sighting {
        val k = crop.coerceIn(1f, 8f)
        fun m(v: Float) = (v - 0.5f) * k + 0.5f
        return s.copy(left = m(s.left), top = m(s.top), right = m(s.right), bottom = m(s.bottom))
    }

    /** One line for the screen and for screen readers, e.g. "2 people, 1 vehicle". */
    fun summary(spots: List<Sighting>): String {
        if (spots.isEmpty()) return "Nothing spotted"
        return SpotKind.entries.mapNotNull { k ->
            val n = spots.count { it.kind == k }
            if (n == 0) null else "$n " + when (k) {
                SpotKind.PERSON -> if (n == 1) "person" else "people"
                SpotKind.VEHICLE -> if (n == 1) "vehicle" else "vehicles"
                SpotKind.BOAT -> if (n == 1) "boat" else "boats"
            }
        }.joinToString(", ")
    }
}
