package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A video clip's flight data as a subtitle file (SubRip .srt) to sit beside the video: any player (VLC, the phone's own)
 * shows height, speed, heading and tilt under the picture, and video editors can burn it in for inspection evidence. One
 * cue per logged second; nothing is shown in a gap, and nothing is made up between samples. Coordinates only when the
 * pilot includes location in that copy.
 */
object ClipSubtitles {
    /** Where the video file's own clock starts against the clip's log: a partial clip began before the app saw it. */
    fun videoOffsetMs(c: SurveyClip): Long = if (c.partial) (c.cameraElapsedAtStartSec ?: 0) * 1000L else 0L

    fun srt(c: SurveyClip, includeLocation: Boolean): String {
        val shift = videoOffsetMs(c)
        val samples = c.samples.sortedBy { it.offsetMs }
        val sb = StringBuilder()
        var n = 0
        samples.forEachIndexed { i, s ->
            val next = samples.getOrNull(i + 1)
            // a cue lasts until the next sample, at most a second and a half, and never into a gap
            var end = minOf(next?.offsetMs ?: (s.offsetMs + 1000), s.offsetMs + 1500)
            c.gaps.firstOrNull { it.startMs > s.offsetMs && it.startMs < end }?.let { end = it.startMs }
            c.endOffsetMs?.let { end = minOf(end, it) }
            if (end <= s.offsetMs) return@forEachIndexed
            val speed = if (next?.position != null && s.position != null && next.offsetMs - s.offsetMs in 1..2000)
                Geo.distanceM(s.position, next.position) / ((next.offsetMs - s.offsetMs) / 1000.0) else null
            n++
            sb.append(n).append("\r\n")
                .append(time(s.offsetMs + shift)).append(" --> ").append(time(end + shift)).append("\r\n")
                .append(lineOne(s, speed)).append("\r\n")
                .append(lineTwo(s, includeLocation)).append("\r\n\r\n")
        }
        return sb.toString()
    }

    private fun lineOne(s: ClipSample, speedMs: Double?): String = listOfNotNull(
        s.heightAboveGroundM?.let { "${Units.ft(it)} above ground" } ?: s.heightAboveTakeoffM?.let { "${Units.ft(it)} above take-off" },
        speedMs?.let { Units.mph(it) },
        s.cameraHeadingDeg?.let { "heading ${String.format(Locale.US, "%03d", Geo.norm360(it).roundToInt() % 360)}°" },
        s.gimbalPitchDeg?.let { "tilt ${it.roundToInt()}°" + if (s.gimbalPitchSource == "commanded") " (set)" else "" },
        s.zoomFactor?.takeIf { abs(it - 1.0) > 0.05 }?.let { String.format(Locale.US, "%.1fx", it) },
    ).joinToString(" · ").ifEmpty { "no flight data" }

    private fun lineTwo(s: ClipSample, includeLocation: Boolean): String = listOfNotNull(
        s.position?.takeIf { includeLocation }?.let { String.format(Locale.US, "%.6f, %.6f", it.lat, it.lon) },
        SurveyRecords.isoUtc(s.epochMs).replace('T', ' ').removeSuffix("Z").substringBefore('.') + " UTC",
    ).joinToString(" · ")

    /** SubRip's clock: 00:01:02,500. */
    fun time(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000)
    }
}
