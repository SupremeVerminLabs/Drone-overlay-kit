package com.dronesurvey.core

import kotlin.math.abs

/**
 * Pack 03 L: how much of the last photo's ground patch the camera still covers now, as a fraction of that patch. Patches
 * are the flat-ground footprints the app already draws, so this is an estimate. It only prompts the pilot; it never takes
 * a photo by itself.
 */
object Overlap {
    /** At or under this the prompt says to take the next photo (Astra pack 03: 70%). */
    const val PROMPT = 0.70

    /** Shared area of [live] and [last] divided by [last]'s area; null when either patch isn't a real polygon. */
    fun fraction(live: List<LatLon>, last: List<LatLon>): Double? {
        if (live.size < 3 || last.size < 3) return null
        val o = last.first()
        fun en(p: LatLon) = Geo.toEastNorth(o, p)
        val a = live.map { en(it) }
        val b = last.map { en(it) }
        val areaB = abs(area(b))
        if (areaB < 1.0 || abs(area(a)) < 1.0) return null
        val shared = clip(b, a)
        return (abs(area(shared)) / areaB).coerceIn(0.0, 1.0)
    }

    private fun area(p: List<Pair<Double, Double>>): Double {
        var s = 0.0
        for (i in p.indices) { val (x1, y1) = p[i]; val (x2, y2) = p[(i + 1) % p.size]; s += x1 * y2 - x2 * y1 }
        return s / 2
    }

    /** Sutherland-Hodgman: [subject] clipped to the convex polygon [clipper], either winding. */
    private fun clip(subject: List<Pair<Double, Double>>, clipper: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        val sign = if (area(clipper) >= 0) 1.0 else -1.0
        fun side(a: Pair<Double, Double>, b: Pair<Double, Double>, p: Pair<Double, Double>) =
            sign * ((b.first - a.first) * (p.second - a.second) - (b.second - a.second) * (p.first - a.first))
        fun cross(a: Pair<Double, Double>, b: Pair<Double, Double>, p: Pair<Double, Double>, q: Pair<Double, Double>): Pair<Double, Double> {
            val sp = side(a, b, p); val sq = side(a, b, q)
            val t = sp / (sp - sq)
            return Pair(p.first + t * (q.first - p.first), p.second + t * (q.second - p.second))
        }
        var out = subject
        for (i in clipper.indices) {
            val a = clipper[i]; val b = clipper[(i + 1) % clipper.size]
            val input = out; out = ArrayList()
            if (input.isEmpty()) break
            for (j in input.indices) {
                val p = input[j]; val q = input[(j + 1) % input.size]
                val pIn = side(a, b, p) >= 0; val qIn = side(a, b, q) >= 0
                if (pIn) { out += p; if (!qIn) out += cross(a, b, p, q) } else if (qIn) out += cross(a, b, p, q)
            }
        }
        return out
    }
}
