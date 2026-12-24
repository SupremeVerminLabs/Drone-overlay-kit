package com.dronesurvey.core

/** Whether the straight line between two points clears the ground. */
enum class SightState { CLEAR, CLOSE, BLOCKED, UNKNOWN }

data class Sight(
    val state: SightState,
    /** Smallest gap between the line and the ground, metres; negative when the ground is in the way. */
    val minClearanceM: Double?,
    /** Where along the line (0 at the start, 1 at the end) the gap is smallest. */
    val worstAt: Double?,
    /** The ground heights used, as (fraction along the line, metres above sea level); null where unknown. */
    val profile: List<Pair<Double, Double?>>,
)

/**
 * Lidar checks. All heights are metres above sea level from USGS 3DEP, which is bare earth: trees and buildings are not in it,
 * so every answer here is an estimate and says so on screen.
 */
object Terrain {
    /** Under this many metres to spare the line counts as close (about 30 ft). */
    const val CLOSE_M = 9.0
    /** Pilot's eyes / the phone above the ground. */
    const val EYE_M = 1.5
    private const val EARTH_R = 6_371_000.0
    /** Radio waves bend a little over the horizon; the usual 4/3 earth radius. */
    private const val K = 4.0 / 3.0

    /** Points along the line from [a] to [b], ends included, about every [stepM] metres (at least [minPoints], at most [maxPoints]). */
    fun samples(a: LatLon, b: LatLon, stepM: Double = 25.0, minPoints: Int = 8, maxPoints: Int = 40): List<Pair<Double, LatLon>> {
        val d = Geo.distanceM(a, b)
        val n = kotlin.math.ceil(d / stepM - 1e-6).toInt().coerceIn(minPoints - 1, maxPoints - 1)
        val (e, nn) = Geo.toEastNorth(a, b)
        return (0..n).map { i -> val f = i.toDouble() / n; f to if (i == n) b else Geo.fromEastNorth(a, e * f, nn * f) }
    }

    /**
     * Height above the ground under the drone: drone height above takeoff + takeoff ground − ground under the drone.
     * Null when either ground height is unknown.
     */
    fun aboveGroundM(heightAboveTakeoffM: Double?, takeoffGroundM: Double?, groundUnderM: Double?): Double? =
        if (heightAboveTakeoffM == null || takeoffGroundM == null || groundUnderM == null) null else heightAboveTakeoffM + takeoffGroundM - groundUnderM

    /**
     * Line of sight from [startAltM] to [endAltM] (metres above sea level) over [ground] = (fraction along, ground height),
     * which must include both ends' fractions 0 and 1 and be in order. [lengthM] is the line's length, for the earth's curve.
     * Unknown when more than a quarter of the inside points have no ground height, or either end is unknown.
     */
    fun lineOfSight(startAltM: Double?, endAltM: Double?, ground: List<Pair<Double, Double?>>, lengthM: Double): Sight {
        if (startAltM == null || endAltM == null || ground.size < 3) return Sight(SightState.UNKNOWN, null, null, ground)
        val inside = ground.filter { it.first > 0.0 && it.first < 1.0 }
        val known = inside.filter { it.second != null }
        if (inside.isEmpty() || known.size * 4 < inside.size * 3) return Sight(SightState.UNKNOWN, null, null, ground)
        var worst = Double.MAX_VALUE
        var worstAt = 0.0
        for ((f, g) in known) {
            val d1 = f * lengthM
            val d2 = (1 - f) * lengthM
            val bulge = d1 * d2 / (2 * K * EARTH_R)
            val gap = startAltM + f * (endAltM - startAltM) - (g!! + bulge)
            if (gap < worst) { worst = gap; worstAt = f }
        }
        val state = when { worst < 0 -> SightState.BLOCKED; worst < CLOSE_M -> SightState.CLOSE; else -> SightState.CLEAR }
        return Sight(state, worst, worstAt, ground)
    }

    /** Radio horizon in metres for an antenna [heightM] above flat ground (4/3 earth), for the repeater helper. */
    fun radioHorizonM(heightM: Double): Double = if (heightM <= 0) 0.0 else kotlin.math.sqrt(2 * K * EARTH_R * heightM)

    /** Spoken / shown words for a sight result. */
    fun describe(s: Sight): String = when (s.state) {
        SightState.CLEAR -> "Clear line of sight (" + Units.ft(s.minClearanceM!!) + " to spare)"
        SightState.CLOSE -> "Line of sight is close: " + Units.ft(s.minClearanceM!!) + " above the ground"
        SightState.BLOCKED -> "Ground blocks the line of sight by about " + Units.ft(-s.minClearanceM!!) + ". The video may drop."
        SightState.UNKNOWN -> "Line of sight unknown (no lidar heights here yet)"
    }
}
