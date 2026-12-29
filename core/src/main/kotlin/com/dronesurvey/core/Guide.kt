package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs

/**
 * Where Full survey mode guides the pilot: a spot (My spots, a two-view fix) or a logged photo to take again from the same
 * place, height, heading and tilt (FieldSurveyCamera's Find it again and Repeat Photo). [radiusM] is the spot's own
 * "likely within" circle, when it has one.
 */
data class GuideTarget(
    val name: String, val position: LatLon,
    val heightAboveTakeoffM: Double? = null, val headingDeg: Double? = null, val tiltDeg: Double? = null,
    val radiusM: Double = 0.0, val recordId: String? = null, val droneFile: String? = null,
) {
    val repeat: Boolean get() = recordId != null
}

/**
 * How far the drone is from [GuideTarget]: [turnDeg] is how far to turn the camera to face the spot (+ right), and for a
 * repeat [headingOffDeg] and [tiltOffDeg] are how far to turn and tilt to match the old photo (+ right, + up).
 */
data class GuideReading(
    val distanceM: Double, val bearingDeg: Double, val turnDeg: Double?, val climbM: Double?,
    val headingOffDeg: Double?, val tiltOffDeg: Double?, val inPlace: Boolean, val insideRadius: Boolean,
)

object Guide {
    /** How close a repeat must be to count as in place. GPS alone is good to a few metres, so finer than this means little. */
    const val PLACE_M = 3.0
    const val HEIGHT_M = 2.0
    const val HEADING_DEG = 5.0
    const val TILT_DEG = 3.0

    /** A logged photo as a repeat target; null without a position. */
    fun forRecord(r: SurveyRecord): GuideTarget? {
        val p = r.position?.takeIf { it.valid } ?: return null
        val name = r.photoNumber?.let { SurveyMode.label(it) } ?: r.droneFiles.firstOrNull()?.let { SurveyRecords.baseName(it) } ?: "the photo at " + r.timeUtc.substring(11, 16) + " UTC"
        return GuideTarget(name, p, r.heightAboveTakeoffM, r.cameraHeadingDeg, r.gimbalPitchDeg, recordId = r.id, droneFile = r.droneFiles.firstOrNull())
    }

    /** A pinned spot as a target; [likelyErrorM] from its note ("likely within 23 ft") when it has one. */
    fun forSpot(s: Spot): GuideTarget = GuideTarget(s.name.ifBlank { "the spot" }, s.position, radiusM = likelyErrorFromNote(s.note) ?: 0.0)

    /** Reads "likely within 23 ft", "within 0.4 mi" or "95% within 16 ft" back out of a spot's note, in metres. */
    fun likelyErrorFromNote(note: String): Double? {
        val m = Regex("""within ([0-9.]+) (ft|mi)""").find(note) ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        return if (m.groupValues[2] == "mi") v * 1609.344 else v * 0.3048
    }

    /** The reading for the drone at [at] ([heightM] above take-off), its camera pointing [headingDeg] and tilted [tiltDeg]. */
    fun read(target: GuideTarget, at: LatLon, heightM: Double?, headingDeg: Double?, tiltDeg: Double?): GuideReading? {
        if (!at.valid) return null
        val d = Geo.distanceM(at, target.position)
        val b = Geo.bearingDeg(at, target.position)
        val turn = headingDeg?.takeIf { d > PLACE_M }?.let { Geo.norm180(b - it) }
        val climb = if (target.heightAboveTakeoffM != null && heightM != null) target.heightAboveTakeoffM - heightM else null
        val hOff = if (target.repeat && target.headingDeg != null && headingDeg != null) Geo.norm180(target.headingDeg - headingDeg) else null
        val tOff = if (target.repeat && target.tiltDeg != null && tiltDeg != null) target.tiltDeg - tiltDeg else null
        val inPlace = target.repeat && d <= PLACE_M && (climb == null || abs(climb) <= HEIGHT_M) &&
            (hOff == null || abs(hOff) <= HEADING_DEG) && (tOff == null || abs(tOff) <= TILT_DEG)
        return GuideReading(d, b, turn, climb, hOff, tOff, inPlace, target.radiusM > 0 && d <= target.radiusM)
    }

    /**
     * The reading from the drone's own state, or null when there is no live drone position: not linked, or linked but its
     * state reports have stopped (a lost link keeps the last position, which must never count as in place).
     */
    fun live(target: GuideTarget, t: Telemetry): GuideReading? {
        if (!t.connected || !t.stateFresh) return null
        val at = t.position?.takeIf { it.valid } ?: return null
        return read(target, at, t.heightM, t.gimbalYawDeg ?: t.aircraftYawDeg, t.gimbalPitchDeg)
    }

    /** The guide card's line for the drone as it is now: [line] from a live reading, else why there is none. */
    fun cardLine(target: GuideTarget, t: Telemetry): String = live(target, t)?.let { line(target, it) } ?: when {
        !t.connected -> "${target.name}: no drone position"
        else -> "${target.name}: link lost, no fresh drone position"
    }

    /** One line for the guide card: "P-012: 320 ft, turn right 30° · climb 15 ft · tilt 5° down". */
    fun line(t: GuideTarget, r: GuideReading): String {
        if (r.inPlace) return "${t.name}: in place, take the photo"
        val parts = ArrayList<String>()
        parts += when {
            r.distanceM <= PLACE_M -> "here"
            r.turnDeg == null -> Units.distance(r.distanceM) + " at " + String.format(Locale.US, "%03.0f°", r.bearingDeg)
            abs(r.turnDeg) < 5 -> Units.distance(r.distanceM) + " ahead"
            else -> Units.distance(r.distanceM) + ", turn " + side(r.turnDeg) + " " + deg(r.turnDeg)
        }
        if (r.insideRadius && !t.repeat) parts[0] = parts[0] + " (inside its circle, look round)"
        r.climbM?.let { if (abs(it) > HEIGHT_M) parts += (if (it > 0) "climb " else "go down ") + Units.ft(abs(it)) }
        if (r.distanceM <= 15) {
            r.headingOffDeg?.let { if (abs(it) > HEADING_DEG) parts += "yaw " + deg(it) + " " + side(it) }
            r.tiltOffDeg?.let { if (abs(it) > TILT_DEG) parts += "tilt " + deg(it) + if (it > 0) " up" else " down" }
        }
        return t.name + ": " + parts.joinToString(" · ")
    }

    private fun side(d: Double) = if (d > 0) "right" else "left"
    private fun deg(d: Double) = String.format(Locale.US, "%.0f°", abs(d))
}
