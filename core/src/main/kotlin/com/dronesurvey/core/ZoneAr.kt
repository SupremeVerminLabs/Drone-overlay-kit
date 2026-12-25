package com.dronesurvey.core

/**
 * DJI fly zones drawn on the live picture: each zone part's boundary, traced along the ground and projected like the AR pins.
 * Read-only: drawing a zone never unlocks, changes or hides anything, and DJI's warnings are shown the same whether this
 * layer is on or off. The line is approximate: it is only as good as the drone's position, height, heading and gimbal tilt,
 * and it is drawn on flat ground at the take-off height ([groundAboveHomeM]) because terrain along a boundary isn't known.
 */
data class ZoneArLine(
    val zoneId: Int,
    val partIndex: Int,
    val name: String,
    val category: ZoneCategory,
    /** Runs of screen points (0..1 from the top left). A run breaks where the boundary goes behind the camera or out of range. */
    val runs: List<List<Pair<Double, Double>>>,
    /** A point on the boundary inside the picture to hang the label on, nearest to the middle of the picture; null if none. */
    val labelAt: Pair<Double, Double>?,
    /** Distance from the drone to the nearest boundary point that was projected. */
    val nearestM: Double,
)

object ZoneAr {
    /** Boundary points are traced about this far apart. */
    const val STEP_M = 20.0
    /** A screen point further than this outside the picture (in picture widths) breaks the line: it is too close to the camera to place well. */
    private const val MAX_OFF = 1.5

    /** The part's boundary on the ground, closed (first point repeated at the end). Empty if the part has no usable shape. */
    fun outline(part: ZonePart, stepM: Double = STEP_M): List<LatLon> {
        if (part.isPolygon) {
            val ps = part.polygon
            val out = ArrayList<LatLon>()
            for (i in ps.indices) {
                val a = ps[i]; val b = ps[(i + 1) % ps.size]
                val d = Geo.distanceM(a, b)
                val n = kotlin.math.ceil(d / stepM).toInt().coerceIn(1, 2000)
                val (e, nn) = Geo.toEastNorth(a, b)
                for (k in 0 until n) out += Geo.fromEastNorth(a, e * k / n, nn * k / n)
            }
            if (out.isNotEmpty()) out += out.first()
            return out
        }
        val c = part.center ?: return emptyList()
        if (!c.valid || part.radiusM <= 0.0) return emptyList()
        val n = (2 * Math.PI * part.radiusM / stepM).toInt().coerceIn(24, 720)
        return (0..n).map { i -> Geo.destination(c, 360.0 * i / n, part.radiusM) }
    }

    /**
     * Projects every part of every zone onto the picture. Points further than [maxRangeM] from the drone are left out, and so
     * are points behind or very close to the camera, so the line breaks there instead of joining across the picture.
     */
    fun project(pose: CameraPose, fov: Fov, zones: List<FlyZone>, groundAboveHomeM: Double = 0.0, maxRangeM: Double = 3_000.0): List<ZoneArLine> {
        if (!pose.position.valid || !pose.heightM.isFinite()) return emptyList()
        val out = ArrayList<ZoneArLine>()
        for (z in zones) {
            val parts = z.parts.ifEmpty { if (z.center != null && z.radiusM > 0) listOf(ZonePart(z.center, z.radiusM)) else emptyList() }
            parts.forEachIndexed { pi, part ->
                val runs = ArrayList<List<Pair<Double, Double>>>()
                var run = ArrayList<Pair<Double, Double>>()
                var nearest = Double.MAX_VALUE
                var label: Pair<Double, Double>? = null; var labelScore = Double.MAX_VALUE
                for (p in outline(part)) {
                    val s = if (Geo.distanceM(pose.position, p) > maxRangeM) null else ArProjection.project(pose, fov, p, groundAboveHomeM)
                    val usable = s != null && s.x in -MAX_OFF..(1 + MAX_OFF) && s.y in -MAX_OFF..(1 + MAX_OFF)
                    if (!usable) { if (run.size >= 2) runs += run; run = ArrayList(); continue }
                    s!!
                    run += s.x to s.y
                    if (s.distanceM < nearest) nearest = s.distanceM
                    if (s.inView) {
                        val score = (s.x - 0.5) * (s.x - 0.5) + (s.y - 0.5) * (s.y - 0.5)
                        if (score < labelScore) { labelScore = score; label = s.x to s.y }
                    }
                }
                if (run.size >= 2) runs += run
                if (runs.isNotEmpty()) out += ZoneArLine(z.id, pi, z.name, z.category, runs, label, nearest)
            }
        }
        return out.sortedByDescending { it.nearestM }
    }
}
