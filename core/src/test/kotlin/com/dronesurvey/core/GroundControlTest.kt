package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class GroundControlTest {
    private val here = LatLon(38.9071, -120.8388)

    // from FieldSurveyCamera's NavFeaturesTest
    @Test fun vincentyInverseClassicTestCase() {
        // Flinders Peak -> Buninyong (Vincenty 1975): 54 972.271 m, azimuth 306°52'05.37"
        val g = Geodesic.inverse(-(37 + 57 / 60.0 + 3.72030 / 3600), 144 + 25 / 60.0 + 29.52440 / 3600, -(37 + 39 / 60.0 + 10.15610 / 3600), 143 + 55 / 60.0 + 35.38390 / 3600)!!
        assertEquals(54972.271, g.distanceM, 0.01)
        assertEquals(306 + 52 / 60.0 + 5.37 / 3600, g.initialBearingDeg, 1e-4)
    }

    @Test fun navBetweenTwoPointsAndProjected() {
        val b = NavCalc.project(here, 90.0, 1000.0)
        val n = NavCalc.between(here, 800.0, b, 900.0)
        assertEquals(1000.0, n.distanceM, 3.0)
        assertEquals(90.0, n.bearingDeg, 0.05)
        assertEquals(270.0, n.backBearingDeg, 0.05)
        assertEquals(100.0, n.heightDiffM!!, 1e-9)
        assertEquals(Math.toDegrees(Math.atan(0.1)), n.slopeDeg!!, 0.05)
        assertNull(NavCalc.between(here, null, b, 900.0).heightDiffM)
    }

    @Test fun averagingStillFixesStatesAnHonestError() {
        val a = PointAverager()
        val rnd = Random(4)
        val truth = Geo.fromEastNorth(here, 3.0, -2.0)
        for (i in 0 until 120) {
            val p = Geo.fromEastNorth(truth, rnd.nextGaussian() * 2.0, rnd.nextGaussian() * 2.0)
            assertTrue(a.add(p, 4.0, i * 1000L))
        }
        assertFalse(a.add(truth, 4.0, 119_000L))            // a repeat of the last fix
        assertFalse(a.add(truth, 60.0, 200_000L))           // too poor
        val r = a.result()!!
        assertTrue("off by ${Geo.distanceM(r.position, truth)}", Geo.distanceM(r.position, truth) < 1.0)
        // 120 s is four independent samples: never better than the phone's 4 m over two
        assertEquals(2.0, r.estimateM, 0.05)
        assertEquals(120, r.used); assertEquals(1, r.rejected)
    }

    @Test fun aJumpIsLeftOut() {
        val a = PointAverager()
        for (i in 0 until 10) a.add(here, 3.0, i * 1000L)
        a.add(Geo.fromEastNorth(here, 40.0, 0.0), 3.0, 20_000L)
        val r = a.result()!!
        assertEquals(10, r.used)
        assertTrue(Geo.distanceM(r.position, here) < 0.01)
        assertNull(PointAverager().apply { add(here, 3.0, 0) }.result())
    }

    @Test fun pointsFileReadsAsFindMarkersExpects() {
        val pts = listOf(
            ControlPoint(1, "north gate", LatLon(38.900520, -120.801050), 1.2, 40, 120.0, 515.02, 0),
            ControlPoint(0, "", LatLon(38.900013, -120.800012), 0.9, 60, 180.0, null, 0),
        )
        val lines = GroundControl.pointsTxt(pts).lines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals("EPSG:4326", lines[0])
        // the marker with no ground height is left out, not written with z = 0
        assertEquals(2, lines.size)
        val f1 = lines[1].split(Regex("\\s+"))
        assertEquals(listOf("1", "-120.80105000", "38.90052000", "515.020", "north_gate"), f1.take(5))
        assertTrue(GroundControl.pointsTxt(pts).contains("# gcp0 (0) left out: no ground height"))
        assertEquals(1, GroundControl.leftOut(pts))
        assertEquals(2, GroundControl.nextId(pts)); assertEquals(0, GroundControl.nextId(emptyList()))
        assertEquals(pts[0], GroundControl.fromJson(GroundControl.toJson(pts[0])))
        assertEquals(pts[1], GroundControl.fromJson(GroundControl.toJson(pts[1])))
    }

    @Test fun averagingDropsFixesFromBeforeStart() {
        val a = PointAverager()
        a.clear(sinceMs = 100_000)
        // the last fix from before Start, minutes old, would stretch the time and shrink the error figure
        assertFalse(a.add(here, 3.0, 10_000))
        assertTrue(a.add(here, 3.0, 100_500)); assertTrue(a.add(Geo.fromEastNorth(here, 1.0, 0.0), 3.0, 101_500))
        assertEquals(2, a.count)
        assertEquals(1.0, a.result()!!.durationS, 0.01)
    }
}
