package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandMappingTest {
    private val origin = LatLon(38.9071, -120.8388)

    /** 100 m east-west by 60 m north-south: straight-down lines run east-west, the longest edge. */
    private val area = listOf(
        Geo.fromEastNorth(origin, -50.0, -30.0), Geo.fromEastNorth(origin, -50.0, 30.0),
        Geo.fromEastNorth(origin, 50.0, 30.0), Geo.fromEastNorth(origin, 50.0, -30.0),
    )
    private val plan = ScanPlanner.plan(area, ScanSettings(aboveTreesM = 25.0, pattern = ScanPattern.MAP, capture = ScanCapture.DISTANCE))
    private fun session() = ScanSession("t", 0, plan)
    private fun at(p: LatLon, h: Double = 25.0, speed: Double = 0.0) =
        Telemetry(connected = true, stateFresh = true, position = p, heightM = h, aircraftYawDeg = 90.0, velE = speed, flying = true)

    @Test fun cameraGapFollowsDjisTimedShotSteps() {
        assertEquals(2, CameraProfiles.minIntervalSec(DroneModel.MINI_2, mapOf(CamKey.PHOTO_FORMAT to "JPEG")))
        assertEquals(5, CameraProfiles.minIntervalSec(DroneModel.MINI_2, mapOf(CamKey.PHOTO_FORMAT to "RAW_AND_JPEG")))
        assertEquals(7, CameraProfiles.minIntervalSec(DroneModel.MAVIC_AIR_2, mapOf(CamKey.PHOTO_MODE to "PHOTO_HIGH_RESOLUTION")))
        assertEquals(2, CameraProfiles.minIntervalSec(DroneModel.MAVIC_AIR_2, emptyMap()))
    }

    @Test fun spacingNeverTighterThanTheCameraCanKeepUpWith() {
        assertEquals(3.0, HandMapping.minSpacingM(2.0), 1e-9)
        assertEquals(7.0, HandMapping.minSpacingM(7.0), 1e-9)
        // 80 % overlap at 25 m on the Air 2: 5.4 m between photos, so under about 2.2 m/s at a 2 s gap
        assertEquals(5.4, HandMapping.spacingM(HandMapping.lines(plan)[0], 2.0), 1e-3)
        assertEquals(2.16, HandMapping.maxSpeedMs(5.4, 2.0), 1e-9)
        // RAW: the 5 s gap would give 1 m/s, so spacing stays 5.4 and the speed drops
        assertEquals(5.4 / 5.5, HandMapping.maxSpeedMs(HandMapping.spacingM(HandMapping.lines(plan)[0], 5.0), 5.0), 1e-3)
        assertEquals(7.0, HandMapping.spacingM(HandMapping.lines(plan)[0], 7.0), 1e-9)
    }

    @Test fun guideSaysWhereTheDroneIsAgainstTheLine() {
        val s = session()
        val first = HandMapping.lines(plan)[0]
        val start = first.first().position
        val bearing = Geo.bearingDeg(start, first.last().position)
        // 20 m along and 3 m to the right of the first line
        val r = Geo.rad(bearing)
        val p = Geo.fromEastNorth(start, 20 * kotlin.math.sin(r) + 3 * kotlin.math.cos(r), 20 * kotlin.math.cos(r) - 3 * kotlin.math.sin(r))
        val g = HandMapping.guide(s, at(p), 2.0)!!
        assertEquals(1, g.number)
        assertEquals(HandMapping.lines(plan).size, g.lines)
        assertEquals(20.0, g.alongM, 0.2)
        assertEquals(3.0, g.crossM, 0.2)
        assertTrue(g.onLine)
        assertFalse(g.pastEnd)
        assertTrue(g.heightOk)
        assertNull(HandMapping.guide(s, Telemetry(), 2.0))
        // well off to the side is off the line; far past the end is time for the next line
        val off = Geo.fromEastNorth(start, 20 * kotlin.math.sin(r) + 15 * kotlin.math.cos(r), 20 * kotlin.math.cos(r) - 15 * kotlin.math.sin(r))
        assertFalse(HandMapping.guide(s, at(off), 2.0)!!.onLine)
        val beyond = Geo.fromEastNorth(first.last().position, 10 * kotlin.math.sin(r), 10 * kotlin.math.cos(r))
        assertTrue(HandMapping.guide(s, at(beyond), 2.0)!!.pastEnd)
        // too fast for a photo every 5.4 m
        assertTrue(HandMapping.guide(s, at(p, speed = 3.0), 2.0)!!.tooFast)
    }

    @Test fun missionGridLinesFoundByWhichWayTheyFace() {
        assertTrue(HandMapping.gridLike(plan))
        assertEquals(plan.spots.map { it.line }.distinct().size, HandMapping.lines(plan).size)
        // a grid mission's waypoints all carry the same plan item: its lines are told apart by the step across at each end
        val mission = plan.copy(spots = plan.spots.map { it.copy(line = 0, pass = ScanPass.NADIR, yawDeg = 0.0) })
        assertEquals(HandMapping.lines(plan).map { it.size }, HandMapping.lines(mission).map { it.size })
        // the field builder's Scan an area grid, as its route spots
        val field = FieldPlanner.grid(area, 90.0, 6.0, 10.0, origin) { p, h -> FieldSpot(p, 30.0, 3.0, h, -90.0) }
        val fieldPlan = plan.copy(spots = field.mapIndexed { i, f -> plan.spots[0].copy(index = i, line = 0, position = f.position, yawDeg = f.headingDeg ?: 0.0) })
        assertTrue(HandMapping.gridLike(fieldPlan))
        assertEquals(6, HandMapping.lines(fieldPlan).size)
        // a few scattered waypoints aren't a grid
        val scattered = plan.copy(spots = (0 until 6).map { i -> plan.spots[0].copy(index = i, line = 0,
            position = Geo.fromEastNorth(origin, 30 * kotlin.math.sin(i * 2.3), 30 * kotlin.math.cos(i * 2.3))) })
        assertFalse(HandMapping.gridLike(scattered))
    }

    @Test fun nextAndPreviousLineSkipDoneSpots() {
        val s = session()
        val next = HandMapping.otherLineStart(s, forward = true)!!
        assertEquals(1, next.line)
        assertEquals(HandMapping.lines(plan)[1].first().index, next.index)
        // backwards from the first line wraps to the last
        assertEquals(HandMapping.lines(plan).last().first().line, HandMapping.otherLineStart(s, forward = false)!!.line)
        // a line with every spot done is passed over
        val line1 = HandMapping.lines(plan)[1]
        val done = line1.fold(s) { acc, sp -> acc.copy(done = acc.done + (sp.index to 1L)) }
        assertEquals(2, HandMapping.otherLineStart(done, forward = true)!!.line)
    }

    @Test fun photosCountForTheNearestSpotOnTheLineFlown() {
        val s = session()
        val spots = HandMapping.lines(plan)[0]
        val near = Geo.fromEastNorth(spots[2].position, 1.0, 0.0)
        assertEquals(spots[2].index, HandMapping.matchOnLine(s, 0, at(near), posM = 4.0)!!.index)
        // the same place doesn't count for another line, nor at the wrong height
        assertNull(HandMapping.matchOnLine(s, 1, at(near), posM = 4.0))
        assertNull(HandMapping.matchOnLine(s, 0, at(near, h = 40.0), posM = 4.0))
    }

    @Test fun triggerWaitsForDistanceGapAndTheDronesAnswer() {
        val a = origin
        val b = Geo.fromEastNorth(origin, 6.0, 0.0)
        var t = PhotoTrigger()
        assertTrue(t.due(a, 10_000, 5.4, 2.0))
        t = t.fired(10_000)
        assertFalse("one request at a time", t.due(b, 20_000, 5.4, 2.0))
        t = t.answered(true, a)
        assertFalse("not moved far enough", t.due(Geo.fromEastNorth(origin, 3.0, 0.0), 20_000, 5.4, 2.0))
        assertFalse("camera gap not over", t.due(b, 11_000, 5.4, 2.0))
        assertTrue(t.due(b, 12_100, 5.4, 2.0))
        // a missed photo is tried again from the same place once the gap is over
        t = t.fired(12_100).answered(false, b)
        assertEquals(a, t.lastOk)
        assertTrue(t.due(b, 14_200, 5.4, 2.0))
        assertNotNull(t)
    }
}
