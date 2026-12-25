package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoneArTest {
    private val home = LatLon(38.9, -120.8)
    private val fov = Fov(70.0, 45.0)

    @Test fun circleOutlineIsClosedAtTheRadius() {
        val c = Geo.destination(home, 0.0, 500.0)
        val o = ZoneAr.outline(ZonePart(c, 300.0))
        assertEquals(o.first().lat, o.last().lat, 1e-9)
        assertTrue(o.all { kotlin.math.abs(Geo.distanceM(c, it) - 300.0) < 1.0 })
    }

    @Test fun polygonOutlineFollowsTheEdges() {
        val sq = listOf(home, Geo.destination(home, 90.0, 100.0), Geo.fromEastNorth(home, 100.0, 100.0), Geo.destination(home, 0.0, 100.0))
        val o = ZoneAr.outline(ZonePart(polygon = sq))
        assertTrue(o.size >= 20)
        assertEquals(o.first().lon, o.last().lon, 1e-9)
    }

    @Test fun zoneAheadIsInThePictureAndLabelled() {
        // a 300 m circle 800 m north, camera 60 m up looking north 20 degrees down
        val z = FlyZone(1, "Test field", ZoneCategory.AUTHORIZATION, parts = listOf(ZonePart(Geo.destination(home, 0.0, 800.0), 300.0)))
        val lines = ZoneAr.project(CameraPose(home, 60.0, 0.0, -20.0), fov, listOf(z))
        assertEquals(1, lines.size)
        val l = lines.first()
        assertNotNull(l.labelAt)
        assertEquals(500.0, l.nearestM, 15.0)            // the near edge is 500 m out (3D distance from 60 m up)
        assertTrue(l.runs.all { it.size >= 2 })
    }

    @Test fun zoneBehindTheCameraDrawsNothing() {
        val z = FlyZone(2, "Behind", ZoneCategory.RESTRICTED, parts = listOf(ZonePart(Geo.destination(home, 180.0, 800.0), 200.0)))
        assertTrue(ZoneAr.project(CameraPose(home, 60.0, 0.0, -10.0), fov, listOf(z)).isEmpty())
    }

    @Test fun zoneAroundTheDroneBreaksInsteadOfJoiningAcrossThePicture() {
        // inside a big circle: part of the boundary is behind the camera, so the line comes in pieces, none crossing behind
        val z = FlyZone(3, "Around", ZoneCategory.WARNING, parts = listOf(ZonePart(home, 400.0)))
        val lines = ZoneAr.project(CameraPose(home, 40.0, 0.0, -15.0), fov, listOf(z))
        assertEquals(1, lines.size)
        assertTrue(lines.first().runs.flatten().all { (x, y) -> x in -1.5..2.5 && y in -1.5..2.5 })
    }

    @Test fun beyondRangeIsLeftOut() {
        val z = FlyZone(4, "Far", ZoneCategory.WARNING, parts = listOf(ZonePart(Geo.destination(home, 0.0, 8_000.0), 300.0)))
        assertTrue(ZoneAr.project(CameraPose(home, 60.0, 0.0, -5.0), fov, listOf(z), maxRangeM = 3_000.0).isEmpty())
    }
}
