package com.dronesurvey.core

/**
 * Pack 03 Q, "Repeater estimates": for hovering the drone as a temporary radio repeater. Geometry only: the radio horizon is
 * a flat-earth estimate (4/3 earth), never a promised range, and site links are bare-earth line of sight from the drone to a
 * site's antenna. Nothing here talks to the drone or the radio.
 */
object Repeater {
    /** A site's antenna above its ground (a node on a pole or a person holding one). */
    const val SITE_ANTENNA_M = 2.0

    /** Drone-to-site radio horizon for a drone [droneAboveGroundM] up and a site antenna [SITE_ANTENNA_M] up. */
    fun horizonM(droneAboveGroundM: Double?): Double? =
        droneAboveGroundM?.takeIf { it > 0 }?.let { Terrain.radioHorizonM(it) + Terrain.radioHorizonM(SITE_ANTENNA_M) }

    /** The [max] nearest named points within [withinM] of [from], nearest first; all of them, in order, when [from] is unknown. */
    fun nearestSites(points: List<Pair<String, LatLon>>, from: LatLon?, max: Int = 6, withinM: Double = 15_000.0): List<Pair<String, LatLon>> {
        val named = points.filter { it.second.valid }.distinctBy { it.first to it.second }
        if (from == null || !from.valid) return named.take(max)
        return named.map { it to Geo.distanceM(from, it.second) }.filter { it.second <= withinM }.sortedBy { it.second }.take(max).map { it.first }
    }
}
