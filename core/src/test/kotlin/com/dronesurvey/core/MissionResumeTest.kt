package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a mission run starts (resume, start from a spot or a part) and the words the route bar adds. No drone involved. */
class MissionResumeTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)

    private fun wp(i: Int, p: LatLon, alt: Double, heading: Double? = null, extra: Map<String, Any?> = emptyMap()) =
        linkedMapOf<String, Any?>("index" to i, "lat" to p.lat, "lon" to p.lon, "altM" to alt, "speedMps" to 2.0, "headingDeg" to heading,
            "gimbalPitchDeg" to -30.0, "actions" to listOf(mapOf("type" to "photo"))) + extra

    private fun mission(route: List<Map<String, Any?>>, safeStart: Double? = null, extra: Map<String, Any?> = emptyMap()): Mission = MissionFormat.parse(MissionJson.write(linkedMapOf<String, Any?>(
        "format" to "dronesurvey-mission", "version" to 1, "name" to "Test", "drone" to "MAVIC_AIR_2",
        "takeoff" to mapOf("lat" to home.lat, "lon" to home.lon, "groundM" to 800.0),
        "settings" to mapOf("speedMps" to 2.0, "safeStartM" to safeStart), "route" to route) + extra))

    private fun line(n: Int, safe: Boolean = false) = mission((0 until n).map { i -> wp(i, at(0.0, if (safe && i == 0) 0.0 else 10.0 * i), 40.0) }, if (safe) 40.0 else null)

    private fun progress(m: Mission, done: Set<Int>) = MissionProgress("k", m.name, m.route.size, done.associateWith { 1000L + it })

    @Test fun freshStartBeginsAtSpotOne() {
        val m = line(10)
        val r = MissionResume.plan(m, 0, null)
        assertEquals(0, r.target); assertNull(r.then); assertTrue(r.done.isEmpty()); assertEquals(0, r.takeoffIndex)
        assertEquals(0, MissionResume.resumeFrom(null))
        assertNull(MissionResume.progressWords(null))
    }

    @Test fun resumeKeepsTheDoneSpotsAndStartsAtTheNextOne() {
        val m = line(120)
        val p = progress(m, (0 until 37).toSet())
        assertEquals(37, MissionResume.resumeFrom(p))
        assertEquals("Done: spots 1–37 of 120 · Resume from spot 38", MissionResume.progressWords(p))
        val r = MissionResume.plan(m, MissionResume.resumeFrom(p), p)
        assertEquals(37, r.target); assertNull(r.then); assertEquals(37, r.done.size); assertEquals(37, r.takeoffIndex)
    }

    @Test fun startFromAnEarlierSpotFliesItAndTheRestAgain() {
        val m = line(20)
        val p = progress(m, (0 until 15).toSet())
        val r = MissionResume.plan(m, 5, p)
        assertEquals(5, r.target)
        assertEquals((0 until 5).toSet(), r.done.keys)   // spots 6-15 are guided again for this run
        // the saved progress itself is untouched
        assertEquals(15, p.doneCount)
    }

    @Test fun aSafeStartClimbComesFirstOnEveryLaterStart() {
        val m = line(10, safe = true)
        val p = progress(m, setOf(0, 1, 2, 3))
        val r = MissionResume.plan(m, 4, p)
        assertEquals(0, r.target)      // the climb over the takeoff
        assertEquals(4, r.then)        // then on to spot 5
        assertEquals(0, r.takeoffIndex)
        assertFalse(0 in r.done)       // the climb is flown again
        assertEquals(setOf(1, 2, 3), r.done.keys)
        // starting at the very beginning needs nothing extra
        val r0 = MissionResume.plan(m, 0, p)
        assertEquals(0, r0.target); assertNull(r0.then)
    }

    @Test fun outOfRangeStartsAreClamped() {
        val m = line(5)
        assertEquals(4, MissionResume.plan(m, 99, null).target)
        assertEquals(0, MissionResume.plan(m, -3, null).target)
    }

    @Test fun finishedProgressSaysSoAndHasNothingToResume() {
        val m = line(4)
        val p = progress(m, (0 until 4).toSet())
        assertEquals("Done: all 4 spots", MissionResume.progressWords(p))
        assertNull(MissionResume.resumeWords(p))
        assertEquals(0, MissionResume.resumeFrom(p))
    }

    @Test fun routeWordsForTurnSpotsPartsAndPois() {
        val route = listOf(
            wp(0, at(0.0, 0.0), 30.0),
            wp(1, at(0.0, 20.0), 30.0, heading = 0.0, extra = mapOf("pano" to mapOf("group" to "p1", "shot" to 1, "of" to 2))),
            wp(2, at(0.0, 20.0), 30.0, heading = 180.0, extra = mapOf("pano" to mapOf("group" to "p1", "shot" to 2, "of" to 2), "poiId" to "a")),
        )
        val m = mission(route, extra = mapOf(
            "pois" to listOf(mapOf("id" to "a", "name" to "Adit", "lat" to at(0.0, 40.0).lat, "lon" to at(0.0, 40.0).lon, "heightM" to 2.0)),
            "zones" to listOf(mapOf("id" to "z", "name" to "Houses", "kind" to "noFly", "shape" to "circle",
                "center" to mapOf("lat" to home.lat, "lon" to home.lon), "radiusM" to 10.0)),
            "parts" to listOf(mapOf("from" to 0, "to" to 0), mapOf("from" to 1, "to" to 2))))
        assertFalse(m.isTurnSpot(0)); assertFalse(m.isTurnSpot(1)); assertTrue(m.isTurnSpot(2))
        assertNull(m.turnWords(1))
        assertEquals("Turn in place to 180°", m.turnWords(2))
        assertEquals("Panorama shot 2 of 2 · Faces Adit", m.spotExtras(2))
        assertEquals("Panorama shot 1 of 2", m.spotExtras(1))
        assertNull(m.spotExtras(0))
        assertEquals("Part 1 of 2", m.partLabel(0))
        assertEquals("Part 2 of 2", m.partLabel(2))
        assertEquals("1 point of interest · 1 planning zone", m.extrasSummary())
        assertNull(line(3).partLabel(1))
        assertNull(line(3).extrasSummary())
    }
}
