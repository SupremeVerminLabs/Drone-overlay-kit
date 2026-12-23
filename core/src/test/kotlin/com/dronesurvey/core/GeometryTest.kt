package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryTest {
    private val home = LatLon(38.9071, -120.8388)

    @Test fun destinationAndBack() {
        val p = Geo.destination(home, 45.0, 1000.0)
        assertEquals(1000.0, Geo.distanceM(home, p), 0.5)
        assertEquals(45.0, Geo.bearingDeg(home, p), 0.05)
        val (e, n) = Geo.toEastNorth(home, p)
        assertEquals(707.1, e, 1.0); assertEquals(707.1, n, 1.0)
        val back = Geo.fromEastNorth(home, e, n)
        assertEquals(p.lat, back.lat, 1e-6); assertEquals(p.lon, back.lon, 1e-6)
    }

    @Test fun angleWrapping() {
        assertEquals(350.0, Geo.norm360(-10.0), 1e-9)
        assertEquals(-170.0, Geo.norm180(190.0), 1e-9)
    }

    @Test fun mini2FovMatchesPublishedSpecs() {
        val photo = CameraFov.of(DroneModel.MINI_2, CameraMode.PHOTO)
        assertEquals(70.6, photo.hDeg, 0.3); assertEquals(55.9, photo.vDeg, 0.3)
        val video = CameraFov.of(DroneModel.MINI_2, CameraMode.VIDEO)
        assertEquals(photo.hDeg, video.hDeg, 1e-9)       // video keeps the width
        assertEquals(43.4, video.vDeg, 0.3)
    }

    @Test fun straightDownFootprintIsCentredRectangle() {
        val fov = Fov(60.0, 45.0)
        val f = FootprintCalc.compute(CameraPose(home, 100.0, 0.0, -90.0), fov)!!
        assertFalse(f.clipped)
        assertEquals(0.0, Geo.distanceM(home, f.center!!), 0.01)
        // half-width on the ground = 100 * tan(30) = 57.7 m; half-height = 100 * tan(22.5) = 41.4 m
        val es = f.outline.map { Geo.toEastNorth(home, it) }
        assertEquals(57.7, es.maxOf { it.first }, 0.3); assertEquals(-57.7, es.minOf { it.first }, 0.3)
        // camera faces north with the gimbal down: the picture's top edge is to the north
        assertEquals(41.4, es.maxOf { it.second }, 0.3)
    }

    @Test fun tiltedFootprintCentreDistance() {
        val fov = CameraFov.of(DroneModel.MAVIC_AIR_2, CameraMode.VIDEO)
        val f = FootprintCalc.compute(CameraPose(home, 50.0, 90.0, -45.0), fov)!!
        val c = f.center!!
        assertEquals(50.0, Geo.distanceM(home, c), 0.2)   // 45 degrees down from 50 m: 50 m out
        assertEquals(90.0, Geo.bearingDeg(home, c), 0.1)  // facing east
    }

    @Test fun levelCameraFootprintIsClippedAtRange() {
        val f = FootprintCalc.compute(CameraPose(home, 60.0, 0.0, 0.0), Fov(70.0, 40.0), maxRangeM = 800.0)!!
        assertTrue(f.clipped)
        assertNull(f.center)
        assertTrue(f.outline.all { Geo.distanceM(home, it) <= 800.5 })
    }

    @Test fun noFootprintOnTheGround() {
        assertNull(FootprintCalc.compute(CameraPose(home, 0.0, 0.0, -90.0), Fov(60.0, 45.0)))
    }

    @Test fun arPointStraightAheadIsInTheMiddle() {
        val fov = Fov(70.0, 40.0)
        val pose = CameraPose(home, 50.0, 0.0, -45.0)
        val target = Geo.destination(home, 0.0, 50.0)          // 50 m north on the ground: exactly where the camera looks
        val s = ArProjection.project(pose, fov, target, 0.0)!!
        assertTrue(s.inView)
        assertEquals(0.5, s.x, 1e-3); assertEquals(0.5, s.y, 1e-3)
        assertEquals(70.7, s.distanceM, 0.2)
    }

    @Test fun arPointToTheRightAndBehind() {
        val fov = Fov(70.0, 40.0)
        val pose = CameraPose(home, 30.0, 0.0, 0.0)
        val right = ArProjection.project(pose, fov, Geo.destination(home, 20.0, 300.0), 30.0)!!
        assertTrue(right.x > 0.5); assertEquals(0.5, right.y, 1e-3)
        assertNull(ArProjection.project(pose, fov, Geo.destination(home, 180.0, 300.0), 30.0))
    }

    @Test fun arPointMatchesFootprintEdge() {
        // a ground point on the footprint's bottom-left corner should land on the picture's bottom-left corner
        val fov = Fov(60.0, 45.0)
        val pose = CameraPose(home, 80.0, 30.0, -60.0)
        val f = FootprintCalc.compute(pose, fov, samplesPerEdge = 1)!!
        val s = ArProjection.project(pose, fov, f.outline[0], 0.0)!!
        assertEquals(0.0, s.x, 1e-3); assertEquals(1.0, s.y, 1e-3)
    }

    @Test fun rolledCameraTurnsThePicture() {
        val fov = Fov(70.0, 40.0)
        val level = CameraPose(home, 30.0, 0.0, 0.0)
        val rolled = level.copy(rollDeg = 10.0)
        val p = Geo.destination(home, 10.0, 300.0)
        val a = ArProjection.project(level, fov, p, 30.0)!!
        val b = ArProjection.project(rolled, fov, p, 30.0)!!
        assertNotNull(a); assertTrue("a point right of centre moves up when the camera rolls clockwise", b.y < a.y)
    }
}
