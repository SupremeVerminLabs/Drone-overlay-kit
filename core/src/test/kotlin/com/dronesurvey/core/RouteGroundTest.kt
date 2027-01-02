package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteGroundTest {
    private val home = LatLon(39.5, -119.8)
    private fun at(northM: Double) = Geo.fromEastNorth(home, 0.0, northM)
    private fun spot(i: Int, northM: Double, altM: Double, groundM: Double?) = MissionWaypoint(i, at(northM), altM, groundM = groundM, speedMps = 2.0)
    private fun mission(vararg w: MissionWaypoint, takeoffGroundM: Double? = 1000.0): Mission =
        MissionFormat.parse(MissionDemo.sample(home)).let { it.copy(takeoff = it.takeoff.copy(groundM = takeoffGroundM), route = w.toList()) }
    private fun shift(distanceM: Double, diffM: Double?) = TakeoffShift(TakeoffRef.HOME, home, distanceM, diffM)
    private fun problem(m: Mission, base: Double? = m.takeoff.groundM, ground: (LatLon) -> Double? = { null }) = RouteGround.problem(m, base, RouteGround.places(m), ground)

    @Test fun aSpotBelowItsSavedGroundIsRefusedWithNoLookups() {
        val p = problem(mission(spot(0, 0.0, 30.0, 1000.0), spot(1, 20.0, 30.0, 1040.0)))!!
        assertTrue(p, p.contains("goes about 33 ft below the ground at spot 2"))
        assertNull(problem(mission(spot(0, 0.0, 30.0, 1000.0), spot(1, 20.0, 30.0, 1020.0))))
    }

    @Test fun within3FeetOfTheGroundCountsAsIntoIt() {
        assertTrue(problem(mission(spot(0, 0.0, 30.0, 1029.5)))!!.contains("is only about 2 ft above the ground at spot 1"))
        assertNull(problem(mission(spot(0, 0.0, 30.0, 1029.0))))
    }

    /** Both spots are fine; the hill between them isn't. */
    @Test fun aHillBetweenTwoSpotsIsRefused() {
        val m = mission(spot(0, 0.0, 30.0, 1000.0), spot(1, 200.0, 30.0, 1000.0))
        val hill = { p: LatLon -> if (Geo.distanceM(p, at(100.0)) < 15) 1050.0 else 1000.0 }
        assertTrue(problem(m, ground = hill)!!.contains("below the ground between spots 1 and 2"))
        assertNull(problem(m) { 1000.0 })
    }

    @Test fun unknownGroundNeverRefusesAndNeverThrows() {
        val m = mission(spot(0, 0.0, 30.0, null), spot(1, 200.0, 30.0, null), takeoffGroundM = null)
        assertNull(problem(m, base = null) { 5000.0 })
        assertNull(problem(m, base = 1000.0) { null })
        assertNull(problem(m, base = 1000.0) { Double.NaN })
        // a file with no heights at all is checked from the drone's own home point
        assertNotNull(problem(m, base = RouteGround.baseM(m, shift(0.0, null), TakeoffChoice.NONE, 1000.0)) { 1100.0 })
    }

    @Test fun heightsCountFromWhereTheDroneReallyTakesOff() {
        val m = mission(spot(0, 0.0, 30.0, 1000.0))
        fun base(s: TakeoffShift?, c: TakeoffChoice) = RouteGround.baseM(m, s, c, null)!!
        assertEquals(1000.0, base(null, TakeoffChoice.NONE), 0.0)
        val lower = shift(200.0, -40.0)
        assertEquals("an override flies 40 m lower", 960.0, base(lower, TakeoffChoice.OVERRIDE), 0.0)
        assertTrue(problem(m, base(lower, TakeoffChoice.OVERRIDE))!!.contains("below the ground at spot 1"))
        assertEquals("heights follow the ground", 1000.0, base(lower, TakeoffChoice.FLY_TO_FIRST), 0.0)
        assertEquals("not decided yet", 1000.0, base(lower, TakeoffChoice.NONE), 0.0)
        assertEquals("a small drop counts", 997.0, base(shift(5.0, -3.0), TakeoffChoice.NONE), 0.0)
        assertEquals("a small rise isn't relied on", 1000.0, base(shift(5.0, 3.0), TakeoffChoice.NONE), 0.0)
    }

    @Test fun lookupsStayFewAndReachBothEnds() {
        val m = mission(*Array(400) { spot(it, it * 100.0, 30.0, null) })
        val p = RouteGround.places(m)
        assertEquals(RouteGround.MAX_LOOKUPS, p.size)
        assertEquals(0, p.first().spot); assertEquals(399, p.last().spot)
        assertTrue(RouteGround.places(mission(spot(0, 0.0, 30.0, 1000.0), spot(1, 20.0, 30.0, 1000.0))).isEmpty())
    }
}
