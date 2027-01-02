package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Q23 audit of today's one-tap approach (docs/DEPARTURE_PLAN.md, "What the audit found"). These pin down what a real drone
 * flies now, so a change to it can't slip in with the departure plan: the departure plan stays simulation-only until Vermin
 * approves real-aircraft changes (Q23 deliverable 4).
 */
class MissionQuickStartAuditTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)
    private fun spot(i: Int, p: LatLon, h: Double) = ScanSpot(i, ScanPass.NADIR, 0, p, h, h, 0.0, -90.0, true)

    @Test fun transitTakesInEverySpotOfTheRouteNotJustTheWayThere() {
        // spot 1 is 40 m up next door; a spot 2 km away is 120 m up: the approach crosses at 120 m
        assertEquals(120.0, MissionQuickStart.transitHeightM(listOf(40.0, 40.0, 60.0, 120.0), null, 10.0), 0.0)
        // ...also for a resume from a later spot: spots already flown still count
        assertEquals(120.0, MissionQuickStart.transitHeightM(listOf(120.0, 40.0, 40.0), null, 10.0), 0.0)
    }

    @Test fun airborneNeverComesDownBeforeCrossing() {
        val r = MissionQuickStart.approach(spot(0, at(0.0, 200.0), 30.0), at(0.0, 0.0), 90.0,
            MissionQuickStart.transitHeightM(listOf(30.0), null, 90.0), 1, 10.0)
        assertEquals(listOf(90.0, 90.0, 30.0), r.heights)
    }

    @Test fun alreadyAtWaypointOneStillClimbsToTheRoutesHighestAndComesBack() {
        // over spot 1 at its height, route peak 110 m: straight up 50 m and straight back down, on the same spot
        val s = spot(0, at(0.0, 0.0), 60.0)
        val transit = MissionQuickStart.transitHeightM(listOf(60.0, 110.0), null, 60.0)
        val r = MissionQuickStart.approach(s, at(0.5, 0.0), 60.0, transit, 1, 10.0)
        assertEquals(listOf(60.0, 110.0, 60.0), r.heights)
        assertTrue(r.corners.all { Geo.distanceM(it, s.position) < 1.0 })
        // at spot 1 with no higher spot: a dummy stop is added so the run has two, and nothing moves
        val flat = MissionQuickStart.approach(s, at(0.5, 0.0), 60.0, 60.0, 1, 10.0)
        assertEquals(listOf(MissionQuickStart.NOT_A_SPOT, 0), flat.spots)
    }

    @Test fun theApproachSaysItKnowsTheGroundWhenOnlySpotOneDoes() {
        // groundKnown comes from the start spot alone: nothing under the way there was looked at
        val r = MissionQuickStart.approach(spot(0, at(0.0, 500.0), 30.0), at(0.0, 0.0), 0.0, 30.0, 1, 10.0)
        assertTrue(r.groundKnown)
        val unknown = MissionQuickStart.approach(spot(0, at(0.0, 500.0), 30.0).copy(groundKnown = false), at(0.0, 0.0), 0.0, 30.0, 1, 10.0)
        assertFalse(unknown.groundKnown)
    }

    @Test fun theStretchedBoundaryAlwaysTakesInTheApproachItself() {
        // the review's boundary check can't fail for the approach's own path: the boundary is widened to hold it
        val area = listOf(at(-20.0, 480.0), at(20.0, 480.0), at(20.0, 560.0), at(-20.0, 560.0))
        val r = MissionQuickStart.approach(spot(0, at(0.0, 500.0), 30.0), at(300.0, -400.0), 10.0, 30.0, 1, 10.0)
        val env = MissionQuickStart.envelope(FlightEnvelope(area, 5.0), r)
        assertTrue(r.corners.all { env.contains(it) })
        assertTrue(env.contains(at(150.0, 50.0)))
    }
}
