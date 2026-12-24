package com.dronesurvey.core

import kotlin.math.abs

/** Feature fork (Astra pack 03 J): the kinds of mine site mark, saved in My spots with their type in KML ExtendedData. */
enum class SiteType(val id: String, val label: String) {
    PORTAL("portal", "Portal / adit"),
    SHAFT("shaft", "Shaft"),
    STOPE("stope", "Stope"),
    DUMP("dump", "Waste dump"),
    MILL("mill", "Mill"),
    HAZARD("hazard", "Hazard"),
    OTHER("other", "Other");

    companion object {
        fun of(id: String?): SiteType? = entries.firstOrNull { it.id == id }
    }
}

object SiteMarks {
    /** "Shaft 3" when two shafts are already marked (counts only marks of the same type). */
    fun nextName(existing: List<Spot>, type: SiteType): String = Spots.nextName(existing.filter { it.type == type.id }, type.label)
}

/** Feature fork (Astra pack 03 K): distance, bearing and area of points tapped on the map. */
object Measure {
    data class Leg(val distanceM: Double, val bearingDeg: Double)

    fun legs(points: List<LatLon>, closed: Boolean = false): List<Leg> {
        val ring = if (closed && points.size >= 3) points + points.first() else points
        return ring.zipWithNext { a, b -> Leg(Geo.distanceM(a, b), Geo.norm360(Geo.bearingDeg(a, b))) }
    }

    fun lengthM(points: List<LatLon>, closed: Boolean = false): Double = legs(points, closed).sumOf { it.distanceM }

    /** Area inside the points in square metres (flat-earth shoelace about the first point; fine at site scale). 0 under 3 points. */
    fun areaM2(points: List<LatLon>): Double {
        if (points.size < 3) return 0.0
        val o = points.first()
        val xy = points.map { Geo.toEastNorth(o, it) }
        var s = 0.0
        for (i in xy.indices) { val (x1, y1) = xy[i]; val (x2, y2) = xy[(i + 1) % xy.size]; s += x1 * y2 - x2 * y1 }
        return abs(s) / 2
    }

    /** Acres (1 acre = 4046.856 m²), or square feet under a tenth of an acre. */
    fun areaText(m2: Double): String = if (m2 >= 404.6856) String.format(java.util.Locale.US, "%.2f acres", m2 / 4046.856)
        else String.format(java.util.Locale.US, "%.0f sq ft", m2 * 10.7639)
}
