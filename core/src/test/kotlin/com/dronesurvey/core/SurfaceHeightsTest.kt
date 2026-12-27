package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfaceHeightsTest {
    private val lidar2018 = """{"id":"lidar:CA_X_2018","kind":"lidar","label":"USGS 3DEP lidar, CA_X_2018","year":2018,"share":0.9}"""

    /** A valid two-spot mission; [settings] is added to its settings object, [wp0]/[wp1] to its spots. */
    private fun mission(settings: String, wp0: String = ",\"surfaceM\":850.0,\"surfaceSource\":\"lidar:CA_X_2018\"", wp1: String = wp0) = """{
        "format":"dronesurvey-mission","version":1,"name":"T","drone":"MAVIC_AIR_2",
        "takeoff":{"lat":38.9,"lon":-120.84,"groundM":812.0},
        "settings":{"speedMps":2.0,"terrainFollow":true$settings},
        "route":[{"lat":38.9005,"lon":-120.84,"altM":48.0$wp0},{"lat":38.9008,"lon":-120.84,"altM":50.0$wp1}]}"""

    private val obstacles = ",\"heightMode\":\"obstacles\",\"surfaceClearanceM\":10,\"surfaceBufferM\":10,\"surfaceGrowthMPerYear\":0.5," +
        "\"surfaceAssumeUnknownM\":null,\"surfaceSources\":[$lidar2018]"

    private fun lines(text: String, year: Int = 2026) = SurfaceReview.lines(MissionFormat.parse(text), year)

    @Test fun readsTheSurfaceSettingsAndSpots() {
        val m = MissionFormat.parse(mission(obstacles))
        val s = m.settings.surface!!
        assertTrue(s.obstacles)
        assertEquals(10.0, s.clearanceM!!, 0.0); assertEquals(10.0, s.bufferM!!, 0.0); assertEquals(0.5, s.growthMPerYear!!, 0.0)
        assertNull(s.assumeUnknownM)
        assertEquals(listOf(SurfaceSource("lidar:CA_X_2018", SurfaceKind.LIDAR, "USGS 3DEP lidar, CA_X_2018", 2018, null, 0.9)), s.sources)
        assertEquals(850.0, m.route[0].surfaceM!!, 0.0)
        assertEquals("lidar:CA_X_2018", m.route[0].surfaceSource)
    }

    @Test fun aMissionWithoutSurfaceFieldsIsUnchanged() {
        val m = MissionFormat.parse(mission("", wp0 = ""))
        assertNull(m.settings.surface)
        assertNull(m.route[0].surfaceM)
        assertTrue(SurfaceReview.lines(m, 2026).isEmpty())
        val out = MissionFormat.write(m)
        assertFalse("no surface keys should be added: $out", out.contains("surface") || out.contains("heightMode"))
    }

    @Test fun groundModeShowsNoLines() {
        assertTrue(lines(mission(",\"heightMode\":\"ground\"", wp0 = "")).isEmpty())
    }

    @Test fun malformedValuesAreIgnoredNeverRefused() {
        val m = MissionFormat.parse(mission(",\"heightMode\":7,\"surfaceClearanceM\":\"ten\",\"surfaceBufferM\":-3,\"surfaceGrowthMPerYear\":true," +
            "\"surfaceAssumeUnknownM\":\"x\",\"surfaceSources\":[5,{\"kind\":\"radar\"},{\"kind\":\"lidar\",\"year\":\"2018\",\"label\":42},null]",
            wp0 = ",\"surfaceM\":\"high\",\"surfaceSource\":3"))
        val s = m.settings.surface!!
        assertFalse(s.obstacles)
        assertNull(s.clearanceM); assertNull(s.bufferM); assertNull(s.growthMPerYear); assertNull(s.assumeUnknownM)
        assertEquals(1, s.sources.size)
        assertEquals(SurfaceKind.LIDAR, s.sources[0].kind); assertNull(s.sources[0].year); assertEquals("Lidar", s.sources[0].label)
        assertNull(m.route[0].surfaceM); assertNull(m.route[0].surfaceSource)
        // obstacles mode with an unreadable clearance: said plainly, as a caution
        val l = lines(mission(",\"heightMode\":\"obstacles\",\"surfaceClearanceM\":\"ten\""))
        assertTrue(l[0].text.contains("can't be read")); assertEquals(SurfaceTone.CAUTION, l[0].tone)
    }

    @Test fun missingNumbersUseTheContractDefaults() {
        val s = MissionFormat.parse(mission(",\"heightMode\":\"obstacles\"")).settings.surface!!
        assertEquals(10.0, s.clearanceM!!, 0.0); assertEquals(10.0, s.bufferM!!, 0.0); assertEquals(0.5, s.growthMPerYear!!, 0.0)
    }

    @Test fun roundTripKeepsEverySurfaceField() {
        val a = MissionFormat.parse(mission(obstacles, wp1 = ",\"surfaceM\":null,\"surfaceSource\":null"))
        val text = MissionFormat.write(a)
        val b = MissionFormat.parse(text)
        assertEquals(a.settings.surface, b.settings.surface)
        assertEquals(a.route.map { it.surfaceM to it.surfaceSource }, b.route.map { it.surfaceM to it.surfaceSource })
        assertTrue(text.contains("\"surfaceAssumeUnknownM\": null"))
        assertTrue(text.contains("\"share\": 0.9"))
        // the app's own settings still come first and unchanged
        assertTrue(b.settings.terrainFollow)
    }

    @Test fun reviewLinesForOldLidar() {
        val l = lines(mission(obstacles))
        assertEquals("Height: 33 ft above treetops and buildings (lidar)", l[0].text)
        assertEquals(SurfaceTone.INFO, l[0].tone)
        assertEquals("USGS 3DEP lidar, CA_X_2018 (2018, 8 years old) · 90% of points", l[1].text)
        assertTrue(l.any { it.tone == SurfaceTone.CAUTION && it.text.startsWith("The lidar is 8 years old.") && it.text.contains("2 ft a year") })
        assertEquals(SurfaceLine(SurfaceReview.LIMITS_TEXT, SurfaceTone.CAUTION), l.last())
        assertTrue(l.none { it.tone == SurfaceTone.UNKNOWN })
    }

    @Test fun recentLidarHasNoAgeCaution() {
        val l = lines(mission(obstacles.replace("2018,", "2023,")))
        assertEquals("USGS 3DEP lidar, CA_X_2018 (2023, 3 years old) · 90% of points", l[1].text)
        assertTrue(l.none { it.text.startsWith("The lidar is") })
        assertEquals(3, l.size)
        // exactly five years: still no caution; six: caution
        assertTrue(lines(mission(obstacles.replace("2018,", "2021,"))).none { it.text.startsWith("The lidar is") })
        assertTrue(lines(mission(obstacles.replace("2018,", "2020,"))).any { it.text.startsWith("The lidar is 6 years old") })
    }

    @Test fun cameraAndAssumedSources() {
        val src = "[$lidar2018,{\"id\":\"cam1\",\"kind\":\"camera\",\"label\":\"Camera check\",\"year\":2026,\"capturedAt\":\"2026-12-20T17:04:00Z\"}," +
            "{\"id\":\"assumed\",\"kind\":\"assumed\",\"label\":\"Assumed 40 m tall where no lidar exists\",\"year\":null}]"
        val l = lines(mission(",\"heightMode\":\"obstacles\",\"surfaceClearanceM\":10,\"surfaceAssumeUnknownM\":40,\"surfaceSources\":$src",
            wp1 = ",\"surfaceM\":null,\"surfaceSource\":\"assumed\""))
        assertEquals("Height: 33 ft above treetops and buildings (lidar, camera check, assumed heights)", l[0].text)
        assertEquals("Camera check (2026-12-20): can only raise heights, never lower them", l[2].text)
        assertEquals(SurfaceLine("Assumed 131 ft tall where no lidar exists", SurfaceTone.UNKNOWN), l[3])
        val caution = l.single { it.tone == SurfaceTone.UNKNOWN && it.text.startsWith("1 spot has no lidar height") }
        assertTrue(caution.text.contains("assumed obstacles 131 ft tall"))
        assertEquals(SurfaceReview.LIMITS_TEXT, l.last().text)
    }

    @Test fun unknownSpotsAreNeverShownAsClear() {
        // a spot with no surface height and no assumed height: flagged as unknown, not passed over
        val l = lines(mission(obstacles, wp1 = ",\"surfaceM\":null"))
        val u = l.single { it.tone == SurfaceTone.UNKNOWN }
        assertTrue(u.text.startsWith("1 spot has no lidar height: there the obstacle height is unknown."))
        // no sources listed: the headline itself is a caution
        assertEquals(SurfaceTone.CAUTION, lines(mission(",\"heightMode\":\"obstacles\""))[0].tone)
    }

    @Test fun labelWithItsYearIsNotRepeatedAndUnknownYearIsACaution() {
        val l = lines(mission(",\"heightMode\":\"obstacles\",\"surfaceSources\":[{\"id\":\"a\",\"kind\":\"lidar\",\"label\":\"USGS 3DEP lidar, CA_B22 (2022)\",\"year\":2022}," +
            "{\"id\":\"b\",\"kind\":\"lidar\",\"label\":\"USGS 3DEP lidar, CA_Old\",\"year\":null}]"))
        assertEquals("USGS 3DEP lidar, CA_B22 (2022, 4 years old)", l[1].text)
        assertEquals(SurfaceLine("USGS 3DEP lidar, CA_Old (year unknown)", SurfaceTone.CAUTION), l[2])
    }

    @Test fun flyingHeightsAreUnchanged() {
        val m = MissionFormat.parse(mission(obstacles))
        val spots = MissionRoute.spots(m)
        assertEquals(listOf(48.0, 50.0), spots.map { it.heightM })
    }
}
