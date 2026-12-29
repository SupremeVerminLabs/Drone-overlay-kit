package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.tan

class FrameMeasureTest {
    private val here = LatLon(38.9071, -120.8388)
    private val fov = Fov(70.0, 40.0)

    /** The picture spot (x, y) a camera at [pose] sees [target] (east, north, up metres from the drone's ground point) at. */
    private fun spot(pose: CameraPose, e: Double, n: Double, u: Double): Pair<Double, Double> {
        val a = CameraAxes.of(pose)
        val d = Vec3(e, n, u - pose.heightM)
        val f = d dot a.forward
        val x = ((d dot a.right) / f / fov.tanHalfH + 1) / 2
        val y = (1 - (d dot a.up) / f / fov.tanHalfV) / 2
        return x to y
    }

    @Test fun heightOfAPoleFromItsBaseAndTop() {
        // drone 40 m up, pole 60 m north, 12 m tall, level ground
        val pose = CameraPose(here, 40.0, 0.0, -30.0)
        val (bx, by) = spot(pose, 0.0, 60.0, 0.0)
        val (tx, ty) = spot(pose, 0.0, 60.0, 12.0)
        val base = TapLocate.locate(pose, fov, bx, by, true)!!
        assertEquals(60.0, base.groundRangeM, 0.05)
        val m = FrameMeasure.height(base, FrameMeasure.lookDownDeg(pose, fov, tx, ty))!!
        assertEquals(12.0, m.heightM, 0.05)
        assertTrue(m.levelGround)
        assertTrue("error ${m.likelyErrorM}", m.likelyErrorM in 0.5..10.0)
    }

    @Test fun heightIsRefusedWithoutASideViewOrWithTheTopBelow() {
        val pose = CameraPose(here, 40.0, 0.0, -90.0)
        val under = TapLocate.locate(pose, fov, 0.5, 0.5, true)!!
        assertNull(FrameMeasure.height(under, 80.0))
        val side = CameraPose(here, 40.0, 0.0, -30.0)
        val (bx, by) = spot(side, 0.0, 60.0, 0.0)
        val base = TapLocate.locate(side, fov, bx, by, true)!!
        assertNull(FrameMeasure.height(base, base.lookDownDeg + 2))
    }

    @Test fun groundDistanceBetweenTwoSpots() {
        val pose = CameraPose(here, 50.0, 90.0, -45.0)
        val (ax, ay) = spot(pose, 40.0, -10.0, 0.0)
        val (bx, by) = spot(pose, 70.0, 20.0, 0.0)
        val a = TapLocate.locate(pose, fov, ax, ay, true)!!
        val b = TapLocate.locate(pose, fov, bx, by, true)!!
        val g = FrameMeasure.ground(a, b)
        assertEquals(hypot(30.0, 30.0), g.distanceM, 0.1)
        assertNull(g.climbM)
    }

    @Test fun twoViewsCrossAtTheThingAndGiveItsHeight() {
        // a chimney top 30 m above take-off, 80 m north-east of the first spot; the second spot 60 m east of the first
        val target = Geo.fromEastNorth(here, 56.6, 56.6)
        val b0 = Geo.fromEastNorth(here, 60.0, 0.0)
        fun rayFrom(o: LatLon, h: Double): ViewRay {
            val (e, n) = Geo.toEastNorth(o, target)
            val elev = Geo.deg(atan2(30.0 - h, hypot(e, n)))
            return ViewRay(o, h, Geo.norm360(Geo.deg(atan2(e, n))), elev, true)
        }
        val r = FrameMeasure.cross(rayFrom(here, 50.0), rayFrom(b0, 45.0))
        assertTrue(r.toString(), r is FrameMeasure.Cross.Fix)
        val f = (r as FrameMeasure.Cross.Fix).fix
        assertEquals(0.0, Geo.distanceM(f.position, target), 0.1)
        assertEquals(30.0, f.heightAboveTakeoffM, 0.05)
        assertEquals(0.0, f.heightSpreadM, 0.05)
        assertTrue("95% radius ${f.radius95M}", f.radius95M in 5.0..30.0)
        assertTrue(f.crossAngleDeg > 40)
    }

    @Test fun twoViewsAreRefusedWhenTheyCrossFlatlyOrBehind() {
        val far = Geo.fromEastNorth(here, 0.0, 400.0)
        val b0 = Geo.fromEastNorth(here, 20.0, 0.0)
        fun bearing(o: LatLon) = Geo.bearingDeg(o, far)
        val flat = FrameMeasure.cross(ViewRay(here, 40.0, bearing(here), -5.0, true), ViewRay(b0, 40.0, bearing(b0), -5.0, true))
        assertTrue(flat is FrameMeasure.Cross.Refused)
        val behind = FrameMeasure.cross(ViewRay(here, 40.0, 45.0, -10.0, true), ViewRay(Geo.fromEastNorth(here, 50.0, 0.0), 40.0, 135.0, -10.0, true))
        assertTrue(behind is FrameMeasure.Cross.Refused)
        val same = FrameMeasure.cross(ViewRay(here, 40.0, 0.0, -10.0, true), ViewRay(here, 40.0, 90.0, -10.0, true))
        assertTrue(same is FrameMeasure.Cross.Refused)
    }

    @Test fun rayPointsWhereTheCameraLooks() {
        val pose = CameraPose(here, 40.0, 120.0, -20.0)
        val r = FrameMeasure.ray(pose, fov, 0.5, 0.5, 40.0, true)!!
        assertEquals(120.0, r.bearingDeg, 1e-6); assertEquals(-20.0, r.elevationDeg, 1e-6)
        assertNotNull(FrameMeasure.ray(pose, fov, 0.0, 1.0, 40.0, true))
        assertNull(FrameMeasure.ray(pose, fov, 1.2, 0.5, 40.0, true))
        assertEquals(20.0, FrameMeasure.lookDownDeg(pose, fov, 0.5, 0.5), 1e-6)
        assertEquals(tan(Geo.rad(20.0)), tan(Geo.rad(FrameMeasure.lookDownDeg(pose, fov, 0.5, 0.5))), 1e-9)
    }
}
