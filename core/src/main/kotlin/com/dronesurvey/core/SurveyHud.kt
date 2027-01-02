package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.tan

/** How much is drawn over the video. */
enum class VideoView(val label: String) {
    /** The picture first: what is in it (AR pins, zone lines), the centre cross and the grid; only a close aircraft or the picked pin points in from outside. */
    STANDARD("Fly"),
    /** Standard plus every reading the pilot has on: the overlay cards, the Note button and arrows to all that is outside the picture. */
    DETAILS("Details"),
    /** Standard plus a survey viewport like the Field Survey Camera app: compass tape, horizon with a pitch ladder, readout. */
    SURVEY("Survey"),
    /** Nothing over the picture: no AR, no cross, no grid. The flight buttons and warnings stay. */
    CLEAN("Clean"),
    /**
     * Survey plus the synthetic view (SyntheticView.kt): the ground, the mission's power lines, the route and home drawn from
     * map data over the picture, for when the video shows nothing (fog). Drawing only; nothing is sent to the drone.
     */
    SYNTHETIC("Fog");

    /** True for the views that draw the survey viewport (compass tape, horizon, pitch ladder). */
    val survey: Boolean get() = this == SURVEY || this == SYNTHETIC

    companion object {
        fun of(s: String?): VideoView = entries.firstOrNull { it.name == s } ?: STANDARD
        /** The three segments of the bottom row's switch; Synthetic is picked in Camera overlays and shows on the Survey segment. */
        val switchable: List<VideoView> = listOf(STANDARD, SURVEY, CLEAN)
    }
}

/** One mark on the compass tape: [xFrac] across the tape (0 left, 1 right). */
data class TapeTick(val bearingDeg: Int, val xFrac: Double, val label: String?, val major: Boolean)

/** One rung of the pitch ladder: [elevationDeg] above (+) or below (-) the horizon and its height on the picture (0 top, 1 bottom). */
data class LadderRung(val elevationDeg: Int, val yFrac: Double)

/**
 * The survey viewport's geometry, worked out from the camera's heading, tilt and field of view so the marks sit where the
 * world really is in the picture (the same maths as the AR pins), with the gimbal's roll taken as level (it holds the
 * picture level in flight).
 */
object SurveyHud {
    private val CARDINALS = mapOf(0 to "N", 45 to "NE", 90 to "E", 135 to "SE", 180 to "S", 225 to "SW", 270 to "W", 315 to "NW")

    /**
     * Ticks every 5 degrees across a tape [spanDeg] wide centred on [headingDeg]: numbers every 30, letters at the eight
     * compass points. The tape is linear (degrees evenly spaced), like a theodolite's.
     */
    fun tape(headingDeg: Double, spanDeg: Double = 90.0): List<TapeTick> {
        if (!headingDeg.isFinite() || spanDeg <= 0) return emptyList()
        val half = spanDeg / 2
        val first = Math.floorDiv((headingDeg - half).toInt(), 5) * 5
        val out = ArrayList<TapeTick>()
        var b = first
        while (b <= headingDeg + half) {
            val off = Geo.norm180(b - headingDeg)
            if (abs(off) <= half) {
                val n = Geo.norm360(b.toDouble()).toInt()
                val label = CARDINALS[n] ?: if (n % 30 == 0) n.toString() else null
                out += TapeTick(n, 0.5 + off / spanDeg, label, n % 15 == 0)
            }
            b += 5
        }
        return out
    }

    /** Where the horizon is on the picture (0 top, 1 bottom) for a camera tilted [pitchDeg]; may be off the picture. */
    fun horizonY(pitchDeg: Double, fov: Fov): Double = yFor(0.0, pitchDeg, fov)

    /** Height on the picture of a direction [elevationDeg] above the horizon, straight ahead, camera tilted [pitchDeg]. */
    fun yFor(elevationDeg: Double, pitchDeg: Double, fov: Fov): Double {
        val d = elevationDeg - pitchDeg
        if (abs(d) >= 89.0) return if (d > 0) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        return (1 - tan(Geo.rad(d)) / fov.tanHalfV) / 2
    }

    /** Ladder rungs every [stepDeg] that fall on the picture, from -90 to +90. */
    fun ladder(pitchDeg: Double, fov: Fov, stepDeg: Int = 10): List<LadderRung> =
        (-90..90 step stepDeg).mapNotNull { e -> yFor(e.toDouble(), pitchDeg, fov).takeIf { it in 0.0..1.0 }?.let { LadderRung(e, it) } }
}
