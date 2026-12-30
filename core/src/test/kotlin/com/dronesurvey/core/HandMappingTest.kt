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

    private fun spot(i: Int, p: LatLon, h: Double, yaw: Double = 0.0, pitch: Double = 0.0, pass: ScanPass = ScanPass.WAYPOINT) =
        plan.spots[0].copy(index = i, pass = pass, line = 0, position = p, heightM = h, aboveGroundM = h, yawDeg = yaw, pitchDeg = pitch)

    @Test fun facadeRowsAreLinesAndTheCardWantsHeightAndFacing() {
        // a 40 m wall: 3 rows at 10, 16 and 22 m, serpentine, each next row starting straight above the last row's end, camera level facing north
        var i = 0
        val spots = (0 until 3).flatMap { r -> (0..4).map { c -> val e = if (r % 2 == 0) c * 10.0 else 40.0 - c * 10.0
            spot(i++, Geo.fromEastNorth(origin, e, 0.0), 10.0 + 6 * r, yaw = 0.0, pitch = 0.0) } }
        val facade = plan.copy(spots = spots)
        assertEquals(listOf(5, 5, 5), HandMapping.lines(facade).map { it.size })
        assertTrue(HandMapping.gridLike(facade))
        // on row 2's path but still at row 1's height: not at the line's height, so no photos yet
        val s = ScanSession("f", 0, facade).copy(target = 5)
        val climbing = HandMapping.guide(s, at(Geo.fromEastNorth(origin, 35.0, 0.0), h = 10.0).copy(aircraftYawDeg = 0.0), 2.0)!!
        assertTrue(climbing.onLine)
        assertFalse(climbing.heightOk)
        // at height, nose facing east and camera 30° down: turn left 90° and tilt up to level
        val g = HandMapping.guide(s, at(Geo.fromEastNorth(origin, 35.0, 0.0), h = 16.0).copy(gimbalPitchDeg = -30.0, gimbalPitchReported = true), 2.0)!!
        assertTrue(g.heightOk)
        assertEquals(-90.0, g.turnDeg!!, 0.5)
        assertEquals(30.0, g.tiltDeg!!, 1e-9)
        assertFalse(g.aimOk)
        // flying west along the row with the nose north: the steer arrow points left of the nose
        assertEquals(-90.0, HandMapping.guide(s, at(Geo.fromEastNorth(origin, 35.0, 0.0), h = 16.0).copy(aircraftYawDeg = 0.0), 2.0)!!.relBearingDeg!!, 5.0)
        // every spot on the row photographed: the guide is on the top row (a round row has no end to fly past)
        val allDone = s.copy(done = (5..9).associateWith { 0L })
        assertEquals(3, HandMapping.guide(allDone, at(Geo.fromEastNorth(origin, 20.0, 0.0), h = 16.0), 2.0)!!.number)
    }

    @Test fun aBendingCorridorIsOneLineMeasuredAlongTheBend() {
        // 60 m east, then 60 m north-east: one line of 13 spots, 10 m apart
        val bend = Geo.fromEastNorth(origin, 60.0, 0.0)
        val pts = (0..12).map { k -> if (k <= 6) Geo.fromEastNorth(origin, k * 10.0, 0.0) else Geo.destination(bend, 45.0, (k - 6) * 10.0) }
        val corridor = plan.copy(spots = pts.mapIndexed { k, p -> spot(k, p, 40.0, pitch = -90.0, pass = ScanPass.NADIR) })
        assertEquals(1, HandMapping.lines(corridor).size)
        assertTrue(HandMapping.gridLike(corridor))
        // 20 m past the bend and 2 m left of the second leg: 80 m along, on the line, no facing asked of a straight-down photo
        val p = Geo.destination(Geo.destination(bend, 45.0, 20.0), 45.0 - 90.0, 2.0)
        val g = HandMapping.guide(ScanSession("c", 0, corridor), at(p, h = 40.0), 2.0)!!
        assertEquals(80.0, g.alongM, 0.3)
        assertEquals(-2.0, g.crossM, 0.3)
        assertEquals(45.0, g.bearingDeg, 0.5)
        assertEquals(120.0, g.lengthM, 0.3)
        assertTrue(g.onLine)
        assertNull(g.turnDeg)
    }

    @Test fun aRoundFacadeRowIsOneLine() {
        // 12 photos round a 20 m circle, then the next row straight above where the first ended, going back round
        val c = origin
        val row = { h: Double, rev: Boolean -> (0 until 12).map { k -> val kk = if (rev) 11 - k else k; Geo.destination(c, kk * 30.0, 20.0) to h } }
        val spots = (row(10.0, false) + row(16.0, true)).mapIndexed { k, (p, h) -> spot(k, p, h) }
        assertEquals(listOf(12, 12), HandMapping.lines(plan.copy(spots = spots)).map { it.size })
    }

    @Test fun roundTheTowerFacingComesFromTheSpotTheDroneIsAt() {
        // 12 spots round a 20 m circle at 10 m, camera level facing the middle; a photo that matched no spot left the target on spot 0
        val row = (0 until 12).map { k -> spot(k, Geo.destination(origin, k * 30.0, 20.0), 10.0, yaw = Geo.norm180(k * 30.0 + 180.0)) }
        val s = ScanSession("o", 0, plan.copy(spots = row)).copy(target = 0)
        // half way round, nose facing the middle (north): no "turn nose" toward spot 0's way, photos go on
        val g = HandMapping.guide(s, at(Geo.destination(origin, 180.0, 20.0), h = 10.0).copy(aircraftYawDeg = 0.0), 2.0)!!
        assertTrue(g.onLine)
        assertEquals(0.0, g.turnDeg!!, 1.0)
        assertTrue(g.aimOk)
    }

    @Test fun heightToleranceStaysUnderHalfTheGapBetweenRows() {
        // a tall wall: rows at 60, 66 and 72 m, 10 m between photos; a tenth of 66 m (6.6 m) would reach the next row
        var i = 0
        val spots = (0 until 3).flatMap { r -> (0..4).map { c -> val e = if (r % 2 == 0) c * 10.0 else 40.0 - c * 10.0
            spot(i++, Geo.fromEastNorth(origin, e, 0.0), 60.0 + 6 * r) } }
        val s = ScanSession("w", 0, plan.copy(spots = spots)).copy(target = 5)
        val on = { h: Double -> HandMapping.guide(s, at(Geo.fromEastNorth(origin, 20.0, 0.0), h = h).copy(aircraftYawDeg = 0.0), 2.0)!! }
        assertEquals(2.7, on(66.0).heightTolM, 1e-9)
        assertTrue(on(64.0).heightOk)
        assertFalse("at row 1's height isn't row 2's", on(60.0).heightOk)
        assertFalse(on(63.0).heightOk)
        // the photo counts within the same height the guide allows, and not beyond it
        assertNotNull(HandMapping.matchOnLine(s, 1, at(Geo.fromEastNorth(origin, 20.0, 0.0), h = 64.0), posM = 7.5, heightM = on(64.0).heightTolM))
        assertNull(HandMapping.matchOnLine(s, 1, at(Geo.fromEastNorth(origin, 20.0, 0.0), h = 63.0), posM = 7.5, heightM = on(63.0).heightTolM))
        // a single row high up keeps a tenth of its height, and its photos count that far off too
        val lone = ScanSession("l", 0, plan.copy(spots = spots.take(5))).copy(target = 0)
        val g = HandMapping.guide(lone, at(Geo.fromEastNorth(origin, 20.0, 0.0), h = 55.0).copy(aircraftYawDeg = 0.0), 2.0)!!
        assertEquals(6.0, g.heightTolM, 1e-9)
        assertTrue(g.heightOk)
        assertNotNull(HandMapping.matchOnLine(lone, 0, at(Geo.fromEastNorth(origin, 20.0, 0.0), h = 55.0), posM = 7.5, heightM = g.heightTolM))
    }

    @Test fun aSlopedGridsNextLineIsntARowAbove() {
        // 3 lines 4 m apart up a slope, 3 m higher each line, 10 m between photos; then the same rows stacked as a facade
        fun rows(northStepM: Double, pass: ScanPass) = (0 until 3).flatMap { r -> (0..4).map { c ->
            spot(r * 5 + c, Geo.fromEastNorth(origin, c * 10.0, r * northStepM), 30.0 + 3 * r, pass = pass).copy(line = r, aboveGroundM = 25.0) } }
        val tol = { spots: List<ScanSpot>, north: Double ->
            HandMapping.guide(ScanSession("g", 0, plan.copy(spots = spots)).copy(target = 7),
                at(Geo.fromEastNorth(origin, 20.0, north), h = 33.0).copy(aircraftYawDeg = 0.0), 2.0)!!.heightTolM }
        assertEquals(2.5, tol(rows(4.0, ScanPass.NADIR), 4.0), 1e-9)
        assertEquals(1.35, tol(rows(0.0, ScanPass.WAYPOINT), 0.0), 1e-9)
    }

    @Test fun tiltTheDroneDoesntReportIsntChecked() {
        val spots = (0..4).map { c -> spot(c, Geo.fromEastNorth(origin, c * 10.0, 0.0), 10.0, yaw = 0.0, pitch = 0.0) }
        val s = ScanSession("t", 0, plan.copy(spots = spots))
        val t = at(Geo.fromEastNorth(origin, 20.0, 0.0), h = 10.0).copy(aircraftYawDeg = 0.0, gimbalPitchDeg = -30.0)
        // only the tilt the app last asked for: unknown, so it neither holds photos nor counts as right
        val asked = HandMapping.guide(s, t, 2.0)!!
        assertNull(asked.tiltDeg)
        assertTrue(asked.aimOk)
        // the same tilt reported by the drone holds them
        val reported = HandMapping.guide(s, t.copy(gimbalPitchReported = true), 2.0)!!
        assertEquals(30.0, reported.tiltDeg!!, 1e-9)
        assertFalse(reported.aimOk)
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
