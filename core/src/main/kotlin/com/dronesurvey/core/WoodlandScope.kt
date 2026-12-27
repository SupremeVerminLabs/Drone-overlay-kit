package com.dronesurvey.core

import kotlin.math.*

/** Instruments are based on the flight controller, independent of the camera gimbal. */
data class AirReadings(
    val pitch: Double?, val bank: Double?, val heading: Double?, val track: Double?,
    val homeOffset: Double?, val position: LatLon?, val climbAngle: Double? = null
) {
    /** Normalized coordinates in the attitude disc. Do not pin off-scale motion to an edge. */
    fun motionMarker(): Pair<Double, Double>? {
        val yaw = heading ?: return null
        val drift = Geo.norm180((track ?: return null) - yaw)
        val x = drift / 50
        val y = ((pitch ?: return null) - (climbAngle ?: return null)) / 50
        val roll = Geo.rad(bank ?: return null)
        if (hypot(x,y) > .78) return null
        return (x*cos(roll) + y*sin(roll)) to (y*cos(roll) - x*sin(roll))
    }

    companion object {
        fun of(t: Telemetry, ageMs: Long?): AirReadings? {
            if (!SurveyClips.fresh(t, ageMs)) return null
            val hdg = t.aircraftYawDeg?.takeIf { it.isFinite() }?.let(Geo::norm360)
            val fix = t.position?.takeIf { it.valid && (t.gpsLevel ?: 0) >= 3 }
            val home = t.home?.takeIf { it.valid && t.homeSet }
            val arrow = if (fix != null && home != null && hdg != null && Geo.distanceM(fix, home) > 3)
                Geo.norm180(Geo.bearingDeg(fix, home) - hdg) else null
            val track = if (fix != null && t.horizontalSpeedMs.isFinite() && t.horizontalSpeedMs >= 1)
                Geo.norm360(Geo.deg(atan2(t.velE, t.velN))) else null
            return AirReadings(t.aircraftPitchDeg?.takeIf { it in -90.0..90.0 },
                t.aircraftRollDeg?.takeIf { it in -180.0..180.0 }, hdg, track, arrow, fix,
                if (track != null && t.verticalSpeedMs.isFinite())
                    Geo.deg(atan2(t.verticalSpeedMs,t.horizontalSpeedMs)) else null)
        }
    }
}

/** Heading-up map of the ground ahead. Row zero is farthest away. Never interpolate through voids. */
class WoodlandScope private constructor(
    val origin: LatLon, val yaw: Double, val step: Double, private val samples: List<Double?>
) {
    val coverage = samples.count { it != null } * 100 / samples.size
    val low = samples.filterNotNull().minOrNull() ?: 0.0
    val high = samples.filterNotNull().maxOrNull() ?: 0.0
    val mean = (high + low) / 2
    fun z(x: Int, y: Int): Double? = if (x in 0..W && y in 0..H) samples[y*(W+1)+x] else null
    fun position(x: Int, y: Int) = point(origin, yaw, step, x, y)
    fun current(air: AirReadings?): Boolean {
        val pos = air?.position ?: return false
        val heading = air.heading ?: return false
        return Geo.distanceM(pos, origin) <= 5*step && abs(Geo.norm180(yaw - heading)) <= 8
    }
    // A symmetric local plane cancels out. The residual highlights cuts and raised edges, including noise.
    fun reliefM(x: Int, y: Int): Double? {
        val centre = z(x,y) ?: return null
        var total = 0.0
        for (dy in -3..3 step 3) for (dx in -3..3 step 3) {
            if (dx != 0 || dy != 0) total += z(x+dx,y+dy) ?: return null
        }
        return centre - total/8
    }
    fun pick(fx: Double, fy: Double): Pair<Int,Int>? {
        if (fx !in 0.0..1.0 || fy !in 0.0..1.0) return null
        val x = (fx*W).roundToInt()
        val y = (fy*H).roundToInt()
        return if (reliefM(x,y) != null) x to y else null
    }
    companion object {
        const val W = 48
        const val H = 24
        private fun point(origin: LatLon, yaw: Double, spacing: Double, x: Int, y: Int): LatLon {
            val a = Geo.rad(yaw)
            val ahead = (H-y)*spacing
            val right = (x-W/2)*spacing
            return Geo.fromEastNorth(origin, ahead*sin(a)+right*cos(a), ahead*cos(a)-right*sin(a))
        }
        fun sample(origin: LatLon, yaw: Double, spacing: Double, height: (LatLon)->Double?): WoodlandScope {
            require(origin.valid && yaw.isFinite() && spacing in 1.0..30.0)
            val z = List((W+1)*(H+1)) { i ->
                height(point(origin, yaw, spacing, i%(W+1), i/(W+1)))?.takeIf { it.isFinite() && it in -500.0..9000.0 }
            }
            return WoodlandScope(origin, yaw, spacing, z)
        }
    }
}
