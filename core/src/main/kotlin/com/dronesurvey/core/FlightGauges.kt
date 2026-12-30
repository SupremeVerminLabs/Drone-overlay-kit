package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The five small gauges over the flying screen (from Astra's HUD bundle, reworked onto the app's own data): battery needed to
 * get home, height above the ground below, the camera's footprint, the wind at the drone and front photo overlap. Every one is
 * an estimate drawn on the phone. None of them flies, blocks or changes anything: DJI's own low-battery return, fly zones,
 * Remote ID and failsafes work exactly as before, whatever these show.
 */
enum class HudGauge(val label: String, val detail: String) {
    HOME_BATTERY("Battery to get home", "DJI's own figure when it sends one, else a rough estimate"),
    ABOVE_GROUND("Height above ground", "Over the lidar ground below, with a 400 ft mark"),
    FOOTPRINT("Camera footprint", "Size and shape of the ground in the picture, level ground"),
    WIND("Wind arrow", "From how the drone leans while it hovers still"),
    OVERLAP("Photo overlap", "Front overlap while taking mapping photos"),
    RANGE("Range to the centre", "Like a rangefinder: distance and ground height where the middle of the picture lands (USGS heights, else level ground)");

    companion object { fun of(s: String?): HudGauge? = entries.firstOrNull { it.name == s } }
}

/** Green, amber or red on a gauge. */
enum class GaugeLevel { OK, CAUTION, DANGER }

data class HomeBattery(
    val batteryPct: Int,
    /** Percent needed to fly home and land, without the spare. */
    val neededPct: Int,
    /** Percent kept spare on top of [neededPct] before the gauge turns red. */
    val sparePct: Int,
    val minutes: Double?,
    /** True when [neededPct] is DJI's own figure; false when it is this app's estimate. */
    val fromDji: Boolean,
    val level: GaugeLevel,
) {
    /** What is left after getting home and the spare: below 0 is red. */
    val marginPct: Int get() = batteryPct - neededPct - sparePct
}

object HomeBatteryGauge {
    /** A slow, conservative return speed: DJI's own return is faster, and a headwind is taken off it. */
    const val CRUISE_MS = 8.0
    const val CLIMB_MS = 3.0
    const val DESCENT_MS = 2.0
    /** Percent of battery per minute (Astra's figures). Air 2 and Mini 2 hover about 30 min on a full pack (~3.3 %/min), so this is on the heavy side. */
    const val PCT_PER_MIN_CRUISE = 3.5
    const val PCT_PER_MIN_CLIMB = 5.0
    const val PCT_PER_MIN_DESCENT = 2.0
    /** Spare on top of the estimate (it can be wrong), and on top of DJI's figure (DJI starts its return at that figure). */
    const val SPARE_ESTIMATE_PCT = 25
    const val SPARE_DJI_PCT = 10
    /** A wind reading older than this isn't used for the headwind. */
    const val WIND_MAX_AGE_MS = 5 * 60_000L

    /** Null on the ground, before home is set, or without a battery reading. */
    fun of(t: Telemetry, wind: WindReading? = null, nowMs: Long = 0): HomeBattery? {
        val bat = t.batteryPct ?: return null
        if (!t.flying || !t.homeSet) return null
        val dji = t.rthBatteryNeededPct
        if (dji != null) return result(bat, dji, SPARE_DJI_PCT, t.estimatedHomeSec?.let { it / 60.0 }, true)
        val dist = t.distanceFromHomeM ?: return null
        val h = max(0.0, t.heightM ?: 0.0)
        val headwind = wind?.takeIf { nowMs - it.atMs in 0..WIND_MAX_AGE_MS }?.let { w ->
            val toHome = t.position?.let { p -> t.home?.let { Geo.bearingDeg(p, it) } } ?: return@let 0.0
            w.speedMs * cos(Geo.rad(w.fromDeg - toHome))
        } ?: 0.0
        val ground = max(2.0, CRUISE_MS - headwind)
        // DJI may climb to its return height first (not known here): the current height again is allowed for that
        val sAcross = dist / ground; val sClimb = h / CLIMB_MS; val sDown = h / DESCENT_MS
        val need = sAcross / 60 * PCT_PER_MIN_CRUISE + sClimb / 60 * PCT_PER_MIN_CLIMB + sDown / 60 * PCT_PER_MIN_DESCENT
        // a NaN distance or height would otherwise read "needs 0%" in green
        if (!need.isFinite()) return null
        return result(bat, kotlin.math.ceil(need).toInt(), SPARE_ESTIMATE_PCT, (sAcross + sClimb + sDown) / 60, false)
    }

    private fun result(bat: Int, need: Int, spare: Int, min: Double?, dji: Boolean): HomeBattery {
        val margin = bat - need - spare
        val level = if (margin <= 0) GaugeLevel.DANGER else if (margin <= 10) GaugeLevel.CAUTION else GaugeLevel.OK
        return HomeBattery(bat, need, spare, min, dji, level)
    }
}

data class AboveGround(val meters: Double, val terrainKnown: Boolean) {
    val feet: Double get() = meters * 3.28084
    val over400: Boolean get() = meters >= AboveGroundGauge.LIMIT_M
}

object AboveGroundGauge {
    /** 400 ft, the usual US limit; the mark is a reference, not a ruling on what is allowed where. */
    const val LIMIT_M = 121.92
    /** The ribbon's top: 500 ft. */
    const val SCALE_M = 152.4

    fun of(t: Telemetry, takeoffAboveGroundM: Double, homeGroundM: Double?, groundBelowM: Double?): AboveGround? {
        val h = t.heightM ?: return null
        if (!t.flying) return null
        return AboveGround(GroundHeight.aboveGroundM(h, takeoffAboveGroundM, homeGroundM, groundBelowM), homeGroundM != null && groundBelowM != null)
    }
}

/** The footprint turned so the camera's heading is up: [shape] in metres (x right, y ahead) around the drone. */
data class FootprintShape(val shape: List<Pair<Double, Double>>, val widthM: Double, val depthM: Double, val clipped: Boolean)

object FootprintGauge {
    fun of(f: Footprint?, pose: CameraPose?): FootprintShape? {
        if (f == null || pose == null || f.outline.size < 3) return null
        val y = Geo.rad(pose.yawDeg)
        val pts = f.outline.map { ll -> Geo.toEastNorth(pose.position, ll).let { (e, n) -> (e * cos(y) - n * sin(y)) to (e * sin(y) + n * cos(y)) } }
        return FootprintShape(pts, pts.maxOf { it.first } - pts.minOf { it.first }, pts.maxOf { it.second } - pts.minOf { it.second }, f.clipped)
    }
}

data class WindGaugeReading(
    val speedMs: Double, val fromDeg: Double,
    /** Which way the arrow points, degrees clockwise from the drone's nose (or from north when the heading isn't known). */
    val arrowDeg: Double, val noseUp: Boolean,
    val ageMs: Long, val limitMs: Double, val level: GaugeLevel,
) {
    val stale: Boolean get() = ageMs > WindAloft.WARN_AGE_MS
}

object WindGauge {
    /** A reading older than this is not shown at all. */
    const val HIDE_AGE_MS = 10 * 60_000L

    fun of(r: WindReading?, t: Telemetry, nowMs: Long): WindGaugeReading? {
        if (r == null) return null
        val age = (nowMs - r.atMs).coerceAtLeast(0)
        if (age > HIDE_AGE_MS) return null
        val toward = Geo.norm360(r.fromDeg + 180)
        val yaw = t.aircraftYawDeg
        val limit = FlightWeather.windLimitMs(t.model)
        val level = if (r.speedMs > limit) GaugeLevel.DANGER else if (r.speedMs > limit * 0.7) GaugeLevel.CAUTION else GaugeLevel.OK
        return WindGaugeReading(r.speedMs, r.fromDeg, yaw?.let { Geo.norm360(toward - it) } ?: toward, yaw != null, age, limit, level)
    }
}

data class Overlap(val percent: Double, val spacingM: Double, val photoLengthM: Double, val measured: Boolean, val level: GaugeLevel)

object OverlapGauge {
    const val TARGET_PCT = 80.0
    /** The camera has to look about straight down for front overlap to mean anything. */
    const val MAX_PITCH_DEG = -60.0
    /** Two photos further apart in time than this aren't one mapping run. */
    const val PAIR_GAP_MS = 20_000L
    /** The newest photo must be this recent. */
    const val FRESH_MS = 30_000L

    /** Front overlap on level ground from the gap between shots and the photo's length along the track. */
    fun percent(spacingM: Double, aboveGroundM: Double, fov: Fov): Pair<Double, Double> {
        val length = 2 * max(0.0, aboveGroundM) * fov.tanHalfV
        val pct = if (length <= 0) 0.0 else ((1 - spacingM / length) * 100).coerceIn(0.0, 100.0)
        return pct to length
    }

    /**
     * From the last two photos' positions when they are recent ([photos] newest first), else from speed times the Timed shot
     * interval while one runs. Null outside photo mode, with the camera not looking down, or with no shots to go by.
     */
    fun of(t: Telemetry, aboveGroundM: Double?, fov: Fov, photos: List<SurveyRecord>, intervalSec: Double?, nowMs: Long): Overlap? {
        val agl = aboveGroundM ?: return null
        if (!t.flying || t.cameraMode != CameraMode.PHOTO) return null
        if ((t.gimbalPitchDeg ?: 0.0) > MAX_PITCH_DEG) return null
        val shots = photos.filter { it.kind == CaptureKind.PHOTO && it.position?.valid == true }.take(2)
        val pair = shots.takeIf { it.size == 2 && nowMs - it[0].epochMs in 0..FRESH_MS && abs(it[0].epochMs - it[1].epochMs) <= PAIR_GAP_MS }
        val (spacing, measured) = when {
            pair != null -> Geo.distanceM(pair[0].position!!, pair[1].position!!) to true
            t.shootingTimed && intervalSec != null && intervalSec > 0 -> t.horizontalSpeedMs * intervalSec to false
            else -> return null
        }
        val (pct, length) = percent(spacing, agl, fov)
        val level = if (pct >= TARGET_PCT) GaugeLevel.OK else if (pct >= TARGET_PCT - 10) GaugeLevel.CAUTION else GaugeLevel.DANGER
        return Overlap(pct, spacing, length, measured, level)
    }
}
