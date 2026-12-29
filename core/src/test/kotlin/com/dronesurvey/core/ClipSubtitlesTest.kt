package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipSubtitlesTest {
    private val start = 1_798_560_000_000L   // 2026-12-29 16:00:00 UTC
    private val p0 = LatLon(38.9071, -120.8388)
    private fun sample(off: Long, p: LatLon?) = ClipSample(off, start + off, 100, p, 30.0, null, null, 90.0, "gimbal", -45.0, "reported", null,
        90.0, 0.0, 0.0, 5, 18, 1.0)
    private fun clip(samples: List<ClipSample>, gaps: List<ClipGap> = emptyList(), seen: Boolean = true, elapsed: Int? = null) =
        SurveyClip("c1", start, seen, elapsed, false, "0.2.1", "MAVIC_AIR_2", null, 0.0, null, null, samples, gaps, ClipState.DONE, 4000, "stopped")

    @Test fun oneCuePerSecondWithSpeedAndNoCoordinatesUnlessAsked() {
        val c = clip(listOf(sample(0, p0), sample(1000, Geo.fromEastNorth(p0, 5.0, 0.0)), sample(2000, Geo.fromEastNorth(p0, 10.0, 0.0))))
        val s = ClipSubtitles.srt(c, includeLocation = false)
        assertTrue(s, s.startsWith("1\r\n00:00:00,000 --> 00:00:01,000\r\n98 ft above take-off · 11 mph · heading 090° · tilt -45°\r\n2026-12-29 16:00:00 UTC\r\n\r\n"))
        assertTrue(s.contains("3\r\n00:00:02,000 --> 00:00:03,000\r\n98 ft above take-off · heading 090°"))
        assertFalse(s.contains("38.9"))
        assertTrue(ClipSubtitles.srt(c, includeLocation = true).contains("38.907100, -120.838800 · 2026-12-29 16:00:00 UTC"))
    }

    @Test fun gapsStayEmptyAndPartialClipsLineUpWithTheVideo() {
        val c = clip(listOf(sample(0, p0), sample(1000, p0), sample(3000, p0)), gaps = listOf(ClipGap(1500, 3000, "stale")))
        val s = ClipSubtitles.srt(c, false)
        assertTrue(s, s.contains("00:00:01,000 --> 00:00:01,500"))
        assertTrue(s.contains("00:00:03,000 --> 00:00:04,000"))
        // the camera had been recording 12 s when the app first saw it
        val late = ClipSubtitles.srt(clip(listOf(sample(0, p0)), seen = false, elapsed = 12), false)
        assertTrue(late, late.contains("00:00:12,000 --> 00:00:13,000"))
        assertEquals("01:02:03,045", ClipSubtitles.time(3_723_045))
    }
}
