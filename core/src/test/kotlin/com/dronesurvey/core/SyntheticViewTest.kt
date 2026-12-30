package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntheticViewTest {
    private val here = LatLon(38.9, -120.84)
    private val fov = Fov(70.0, 45.0)
    private val pose = CameraPose(here, 50.0, 0.0, -20.0)

    private fun input(height: (LatLon) -> Double?, takeoff: Double? = 100.0, velN: Double = 0.0, lines: List<MissionPowerLine> = emptyList(),
                      route: List<Pair<LatLon, Double>> = emptyList()) =
        SyntheticInput(pose, fov, takeoff, SyntheticTerrain.sample(here, height), velN = velN, lines = lines, route = route, home = here)

    @Test fun flatGroundIsDrawnBelowTheHorizon() {
        val f = SyntheticView.frame(input({ 100.0 }))
        assertTrue(f.terrainPlaced)
        assertEquals(50.0, f.aglM!!, 1e-6)
        val horizon = SurveyHud.horizonY(pose.pitchDeg, fov).toFloat()
        val grid = f.paths.filter { it.kind == SynthKind.GRID_NEAR || it.kind == SynthKind.GRID_FAR }
        assertTrue(grid.isNotEmpty())
        for (p in grid) for (i in 1 until p.xy.size step 2) assertTrue("grid above the horizon", p.xy[i] > horizon - 1e-4f)
        assertTrue(grid.any { it.kind == SynthKind.GRID_NEAR && it.strength > 0.5f })
        val mid = f.groundTop[f.groundTop.size / 2]
        assertTrue("ground top $mid, horizon $horizon", mid > horizon && mid < 0.5f)
        assertFalse(f.groundUnknown.any { it })
        assertTrue(f.notes.none { it.level == SynthLevel.DANGER })
    }

    @Test fun groundWithNoHeightsIsNeverDrawnAsClear() {
        val f = SyntheticView.frame(input({ null }))
        assertTrue(f.paths.none { it.kind == SynthKind.GRID_NEAR || it.kind == SynthKind.GRID_FAR })
        assertTrue(f.groundUnknown.all { it })
        assertTrue(f.groundTop.all { it.isNaN() })
        assertNull(f.aglM)
        assertTrue(f.notes.any { it.text == "No terrain data under the drone." })
    }

    @Test fun noTakeoffHeightMeansNoGround() {
        val f = SyntheticView.frame(input({ 100.0 }, takeoff = null))
        assertFalse(f.terrainPlaced)
        assertTrue(f.paths.isEmpty())
        assertTrue(f.groundUnknown.all { it })
        assertTrue(f.notes.first().text.startsWith("No ground height at the takeoff"))
    }

    @Test fun groundRisingAheadIsADanger() {
        // a ridge from 100 m north of the drone: 140 m above sea level, the drone at 150
        val ridge: (LatLon) -> Double? = { p -> if (Geo.toEastNorth(here, p).second > 100.0) 140.0 else 100.0 }
        val f = SyntheticView.frame(input(ridge, velN = 5.0))
        assertTrue(f.notes.toString(), f.notes.any { it.level == SynthLevel.DANGER && it.text.startsWith("Ground only") })
        val higher: (LatLon) -> Double? = { p -> if (Geo.toEastNorth(here, p).second > 100.0) 170.0 else 100.0 }
        val g = SyntheticView.frame(input(higher, velN = 5.0))
        assertTrue(g.notes.toString(), g.notes.any { it.level == SynthLevel.DANGER && it.text.startsWith("Ground rises above the drone") })
        // flying the other way (south) over flat ground: no danger
        val h = SyntheticView.frame(input(ridge, velN = -5.0))
        assertTrue(h.notes.none { it.level == SynthLevel.DANGER })
    }

    @Test fun powerLinesAreDrawnAndLabelledAgainstTheDrone() {
        val a = Geo.fromEastNorth(here, -300.0, 200.0); val b = Geo.fromEastNorth(here, 300.0, 200.0)
        val cross = Geo.fromEastNorth(here, 0.0, 200.0)
        val line = MissionPowerLine("osm:way/1", "Power line (12 kV)", listOf(a, b), 20.0, "osm-default", 8.0, "manual",
            listOf(PowerLineCrossing(cross, 0, 1, 100.0, 120.0, 108.0, PowerLinePlan.OVER, 150.0, 30.0, true)))
        val f = SyntheticView.frame(input({ 100.0 }, lines = listOf(line)))
        assertTrue(f.paths.any { it.kind == SynthKind.WIRE_TOP })
        assertTrue(f.paths.any { it.kind == SynthKind.TOWER })
        assertTrue(f.paths.any { it.kind == SynthKind.WIRE_BOTTOM })
        val l = f.labels.single()
        assertTrue(l.text, l.text.startsWith("Power line (12 kV) · "))
        // the state comes first, then the top; both lines stay short enough to fit over the video
        assertTrue(l.sub!!, l.sub!!.startsWith("keep out ±41 ft · top 98 ft below"))
        assertTrue(l.sub!!, l.sub!!.length <= 40)
        assertTrue(l.text, l.text.length <= 40)
        assertFalse(l.warn)
    }

    @Test fun aRouteBehindTheCameraIsLeftOut() {
        val behind = listOf(Geo.fromEastNorth(here, 0.0, -100.0) to 50.0, Geo.fromEastNorth(here, 0.0, -200.0) to 50.0)
        assertTrue(SyntheticView.frame(input({ 100.0 }, route = behind)).paths.none { it.kind == SynthKind.ROUTE })
        val ahead = listOf(Geo.fromEastNorth(here, 0.0, 100.0) to 30.0, Geo.fromEastNorth(here, 0.0, 300.0) to 30.0)
        val f = SyntheticView.frame(input({ 100.0 }, route = ahead))
        assertTrue(f.paths.any { it.kind == SynthKind.ROUTE })
        assertEquals(2, f.spots.size)
    }

    @Test fun gridHeightsAreBilinearAndMissingIsNull() {
        val g = TerrainGrid(here, 10.0, 1, floatArrayOf(0f, 10f, 20f, 30f, 40f, 50f, 60f, 70f, Float.NaN))
        assertEquals(40.0, g.heightAt(0.0, 0.0)!!, 1e-6)
        assertEquals(30.0, g.heightAt(5.0, -5.0)!!, 1e-6)
        assertNull(g.heightAt(5.0, 5.0))
        assertNull(g.heightAt(50.0, 0.0))
    }

    @Test fun aHoleInTheFineGridIsNeverFilledFromTheCoarseGrid() {
        // no data in a 40 m square 100 m north of the drone; the coarse grid's points around it all have heights
        val holey: (LatLon) -> Double? = { p -> val (e, n) = Geo.toEastNorth(here, p); if (kotlin.math.abs(e) < 20.0 && n > 80.0 && n < 120.0) null else 100.0 }
        val t = SyntheticTerrain.sample(here, holey)
        assertNull(t.heightAt(0.0, 100.0))
        val f = SyntheticView.frame(input(holey, velN = 5.0))
        assertTrue(f.notes.toString(), f.notes.any { it.text.startsWith("No terrain data for part of the way") })
        assertTrue(f.groundUnknown[f.groundUnknown.size / 2])
    }

    @Test fun clearancesSayTheGroundIsBare() {
        val ridge: (LatLon) -> Double? = { p -> if (Geo.toEastNorth(here, p).second > 100.0) 140.0 else 100.0 }
        val f = SyntheticView.frame(input(ridge, velN = 5.0))
        assertTrue(f.notes.filter { it.text.startsWith("Ground") }.all { it.text.endsWith(SyntheticView.BARE) })
    }

    @Test fun aLineWithNoTopGetsACautionAndACornerWithNoGroundIsNotDrawnFromAFarCrossing() {
        val a = Geo.fromEastNorth(here, -300.0, 200.0); val b = Geo.fromEastNorth(here, 300.0, 200.0)
        val cross = Geo.fromEastNorth(here, 0.0, 200.0)
        val line = MissionPowerLine("osm:way/2", "Line", listOf(a, b), null, "osm-default", null, null,
            listOf(PowerLineCrossing(cross, 0, 1, 100.0, null, null, PowerLinePlan.WARN, 150.0, null, false)))
        // no terrain at the east corner, 300 m from the crossing
        val east: (LatLon) -> Double? = { p -> if (Geo.toEastNorth(here, p).first > 250.0) null else 100.0 }
        val f = SyntheticView.frame(input(east, lines = listOf(line)))
        assertTrue(f.notes.toString(), f.notes.any { it.text.startsWith("Line: height unknown") })
        assertTrue(f.notes.any { it.text.startsWith("Line: no ground height under part of it") })
        assertTrue(f.paths.none { it.kind == SynthKind.WIRE_TOP })
    }

    @Test fun theKeepOutBubbleIsDrawnAndTheDroneInsideItIsADanger() {
        // a 115 kV line 200 m north: bubble 25 m either side, top 20 + 15 m above the ground
        val a = Geo.fromEastNorth(here, -300.0, 200.0); val b = Geo.fromEastNorth(here, 300.0, 200.0)
        val line = MissionPowerLine("osm:way/9", "Power line (115 kV)", listOf(a, b), 20.0, "osm-default", null, null, emptyList())
        assertEquals(25.0, line.bubbleWidthM, 0.0)
        val f = SyntheticView.frame(input({ 100.0 }, lines = listOf(line)))
        assertTrue(f.paths.any { it.kind == SynthKind.BUBBLE_TOP })
        assertTrue(f.paths.any { it.kind == SynthKind.BUBBLE_BOTTOM })
        assertTrue(f.notes.none { it.text.startsWith("Inside the keep-out bubble") })
        assertTrue(f.labels.single().sub!!.contains("keep out ±82 ft"))
        // the same line 10 m north of the drone: the drone (50 m up) is under the bubble's top (35 m)? no: above it
        val c = Geo.fromEastNorth(here, -300.0, 10.0); val d = Geo.fromEastNorth(here, 300.0, 10.0)
        val near = line.copy(points = listOf(c, d))
        val g = SyntheticView.frame(input({ 100.0 }, lines = listOf(near)))
        assertTrue(g.notes.none { it.text.startsWith("Inside the keep-out bubble") })
        // a taller line (top 45 m, bubble top 60 m): the drone at 50 m is inside
        val tall = near.copy(topAglM = 45.0)
        val h = SyntheticView.frame(input({ 100.0 }, lines = listOf(tall)))
        assertTrue(h.notes.toString(), h.notes.any { it.level == SynthLevel.DANGER && it.text.startsWith("Inside the keep-out bubble of Power line (115 kV)") })
        assertTrue(h.labels.single().sub!!, h.labels.single().sub!!.startsWith("INSIDE KEEP-OUT · "))
    }

    @Test fun aBypassCrossingNearbyIsLabelledInTheDangerColour() {
        val a = Geo.fromEastNorth(here, -300.0, 100.0); val b = Geo.fromEastNorth(here, 300.0, 100.0)
        val cross = PowerLineCrossing(Geo.fromEastNorth(here, 0.0, 100.0), 0, 3, 100.0, 120.0, 108.0, PowerLinePlan.UNDER, 103.0, 5.0, true,
            bypass = true, underFromIndex = 1, underToIndex = 2)
        val line = MissionPowerLine("osm:way/7", "Power line (12 kV)", listOf(a, b), 20.0, "osm-default", 8.0, "estimate", listOf(cross))
        val f = SyntheticView.frame(input({ 100.0 }, lines = listOf(line)))
        val l = f.labels.single()
        assertTrue(l.sub, l.sub!!.startsWith("BYPASS: est. wire · "))
        assertTrue(l.sub!!, l.sub!!.length <= 40)
        assertTrue(l.warn)
        // the same crossing without the bypass: no such words
        val g = SyntheticView.frame(input({ 100.0 }, lines = listOf(line.copy(crossings = listOf(cross.copy(bypass = false))))))
        assertFalse(g.labels.single().sub!!.contains("bypass"))
    }

    @Test fun unknownGroundUnderTheBubbleCountsAsInsideAndIsNotDrawn() {
        val c = Geo.fromEastNorth(here, -300.0, 10.0); val d = Geo.fromEastNorth(here, 300.0, 10.0)
        val line = MissionPowerLine("osm:way/9", "Line", listOf(c, d), 20.0, "osm-default", null, null, emptyList(), voltageKv = 12.0)
        val f = SyntheticView.frame(input({ null }, lines = listOf(line)))
        assertTrue(f.paths.none { it.kind == SynthKind.BUBBLE_TOP || it.kind == SynthKind.BUBBLE_BOTTOM })
        assertTrue(f.notes.toString(), f.notes.any { it.text.startsWith("Inside the keep-out bubble of Line") })
    }

    @Test fun offsetKeepsItsDistance() {
        val pts = listOf(0.0 to 0.0, 100.0 to 0.0, 100.0 to 100.0)
        val o = SyntheticView.offset(pts, 10.0)
        assertEquals(0.0, o[0].first, 1e-9); assertEquals(10.0, o[0].second, 1e-9)
        assertEquals(90.0, o[1].first, 1e-6); assertEquals(10.0, o[1].second, 1e-6)
        assertEquals(90.0, o[2].first, 1e-9); assertEquals(100.0, o[2].second, 1e-9)
    }
}
