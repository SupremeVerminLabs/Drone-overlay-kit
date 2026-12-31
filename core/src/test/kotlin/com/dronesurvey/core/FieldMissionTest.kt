package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Field missions (feature fork): routes built on the phone in the planner's four modes, saved and read back as `.dsmission`. */
// Drafts here leave the safe start off (safeStartM = null) unless a test is about it; SafeStartTest covers it.
class FieldMissionTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)
    private val square = listOf(at(0.0, 20.0), at(80.0, 20.0), at(80.0, 80.0), at(0.0, 80.0))

    private fun built(d: FieldDraft, ground: (LatLon) -> Double? = { null }): Mission {
        val r = FieldPlanner.build(d, ground, "DroneSurvey app test", 1_766_620_800_000)
        assertNull(r.problem, r.problem)
        return r.mission!!
    }

    private fun legs(m: Mission) = (listOf(m.takeoff.position) + m.route.map { it.position }).zipWithNext { a, b -> Geo.distanceM(a, b) }

    /** Every mission the builder makes stays inside the app's own limits. */
    private fun checkLimits(m: Mission) {
        assertTrue("legs: ${legs(m).max()}", legs(m).all { it <= FieldPlanner.MAX_LEG_M + 0.01 })
        assertTrue(m.route.all { it.speedMps <= 3.0 + 1e-9 })
        assertTrue(m.route.size <= 2000)
        assertEquals((0 until m.route.size).toList(), m.route.map { it.index })
    }

    // ---------------- scan an area ----------------

    @Test fun scanCountsAndSpacing() {
        val d = FieldDraft(FieldMode.SCAN, safeStartM = null, takeoff = home, points = square, aglM = 40.0, frontPct = 80.0, sidePct = 70.0, angleDeg = 0.0)
        val r = FieldPlanner.build(d)
        val m = r.mission!!
        checkLimits(m)
        val (w, h) = FieldPlanner.footprintM(40.0, DroneModel.MAVIC_AIR_2)
        assertEquals(h * 0.2, r.photoSpacingM!!, 1e-9)
        assertEquals(w * 0.3, r.lineSpacingM!!, 1e-9)
        // lines run north: 80 m wide area, ceil(80 / line spacing) lines, each 60 m long split into ceil(60 / photo spacing) gaps
        val lines = kotlin.math.ceil(80.0 / r.lineSpacingM!! - 1e-9).toInt()
        val perLine = kotlin.math.ceil(60.0 / r.photoSpacingM!! - 1e-9).toInt() + 1
        assertEquals(lines * perLine, r.photos)
        assertEquals(r.photos, m.photos)
        // photos along a line sit no farther apart than the spacing, and every one points along its line
        val line0 = m.route.filter { it.takesPhoto }.take(perLine)
        line0.zipWithNext().forEach { (a, b) -> assertTrue(Geo.distanceM(a.position, b.position) <= r.photoSpacingM!! + 1e-6) }
        assertTrue(line0.all { it.headingDeg == 0.0 || it.headingDeg == 180.0 })
        assertTrue(r.gsdCmPerPx!! > 0)
        // the plan item is a grid with the contract's fields
        val item = m.items.single()
        assertEquals("grid", item.type)
        assertEquals(4, (item.raw["polygon"] as List<*>).size)
    }

    @Test fun treeDensityRaisesOverlapAndShrinksSpacing() {
        assertEquals(80.0 to 70.0, FieldPlanner.effectiveOverlap(80.0, 70.0, 0.0))
        assertEquals(90.0 to 85.0, FieldPlanner.effectiveOverlap(80.0, 70.0, 100.0))
        val half = FieldPlanner.effectiveOverlap(80.0, 70.0, 50.0)
        assertEquals(85.0, half.first, 1e-9); assertEquals(77.5, half.second, 1e-9)
        // an overlap already above the dense value stays
        assertEquals(92.0, FieldPlanner.effectiveOverlap(92.0, 70.0, 100.0).first, 1e-9)
        val open = FieldPlanner.build(FieldDraft(FieldMode.SCAN, safeStartM = null, takeoff = home, points = square, treeDensityPct = 0.0))
        val dense = FieldPlanner.build(FieldDraft(FieldMode.SCAN, safeStartM = null, takeoff = home, points = square, treeDensityPct = 100.0))
        assertTrue(dense.photoSpacingM!! < open.photoSpacingM!!)
        assertTrue(dense.lineSpacingM!! < open.lineSpacingM!!)
        assertTrue(dense.photos > open.photos)
        assertEquals(100.0, dense.mission!!.items.single().raw["treeDensityPct"])
    }

    @Test fun scanIsConcaveSafe() {
        // a U shape: lines across the notch are split, so no photo lands in the gap between the arms
        val u = listOf(at(0.0, 0.0), at(90.0, 0.0), at(90.0, 90.0), at(60.0, 90.0), at(60.0, 30.0), at(30.0, 30.0), at(30.0, 90.0), at(0.0, 90.0))
        val m = built(FieldDraft(FieldMode.SCAN, safeStartM = null, takeoff = home, points = u, aglM = 30.0))
        checkLimits(m)
        val photos = m.route.filter { it.takesPhoto }
        assertTrue(photos.isNotEmpty())
        val inNotch = photos.filter { p -> val (e, n) = Geo.toEastNorth(home, p.position); e > 31 && e < 59 && n > 31 && n < 89 }
        assertTrue("photos in the notch: ${inNotch.size}", inNotch.isEmpty())
    }

    @Test fun scanLineDirectionAndFitToLongestSide() {
        val long = listOf(at(0.0, 0.0), at(200.0, 0.0), at(200.0, 40.0), at(0.0, 40.0))
        assertEquals(90.0, FieldPlanner.longestSideDeg(long), 0.5)
        val ew = built(FieldDraft(FieldMode.SCAN, safeStartM = null, takeoff = home, points = long, angleDeg = 90.0))
        val ns = built(FieldDraft(FieldMode.SCAN, safeStartM = null, takeoff = home, points = long, angleDeg = 0.0))
        assertTrue(ew.route.filter { it.takesPhoto }.all { abs(it.headingDeg!! - 90.0) < 0.1 || abs(it.headingDeg!! - 270.0) < 0.1 })
        // fewer turns along the long side: the east-west plan has fewer line ends
        fun turns(m: Mission) = m.route.zipWithNext().count { (a, b) -> a.headingDeg != b.headingDeg }
        assertTrue(turns(ew) < turns(ns))
    }

    @Test fun scanStartsAtTheCornerNearestTheTakeoff() {
        val farTakeoff = at(80.0, 85.0)
        val m = built(FieldDraft(FieldMode.SCAN, safeStartM = null, takeoff = farTakeoff, points = square))
        assertTrue(Geo.distanceM(farTakeoff, m.route.first().position) < 20)
    }

    @Test fun tooManySpotsIsRefused() {
        val big = listOf(at(0.0, 0.0), at(1500.0, 0.0), at(1500.0, 1500.0), at(0.0, 1500.0))
        val r = FieldPlanner.build(FieldDraft(FieldMode.SCAN, safeStartM = null, takeoff = home, points = big, aglM = 10.0, frontPct = 90.0, sidePct = 90.0))
        assertNull(r.mission)
        assertTrue(r.problem!!, r.problem!!.contains("2000"))
    }

    // ---------------- orbit a pin ----------------

    @Test fun orbitPointsFaceThePin() {
        val pin = at(0.0, 60.0)
        val r = FieldPlanner.build(FieldDraft(FieldMode.ORBIT, safeStartM = null, takeoff = home, center = pin, radiusM = 25.0, orbitPhotos = 12, aglM = 30.0, targetHeightM = 5.0))
        val m = r.mission!!
        checkLimits(m)
        val photos = m.route.filter { it.takesPhoto }
        assertEquals(12, photos.size)
        for (w in photos) {
            assertEquals(25.0, Geo.distanceM(pin, w.position), 0.05)
            assertEquals(Geo.bearingDeg(w.position, pin), w.headingDeg!!, 0.5)
            assertEquals(r.gimbalDeg!!, w.gimbalPitchDeg, 0.01)
        }
        // aimed down at the 5 m target from 30 m up, 25 m out: atan(25/25) = 45°
        assertEquals(-45.0, r.gimbalDeg!!, 0.01)
        // the first spot is on the takeoff's side of the pin
        assertEquals(180.0, Geo.bearingDeg(pin, photos.first().position), 0.5)
        // clockwise: bearings from the pin go up
        val b1 = Geo.bearingDeg(pin, photos[1].position)
        assertEquals(210.0, b1, 0.5)
        val ccw = built(FieldDraft(FieldMode.ORBIT, safeStartM = null, takeoff = home, center = pin, radiusM = 25.0, orbitPhotos = 12, clockwise = false))
        assertEquals(150.0, Geo.bearingDeg(pin, ccw.route.filter { it.takesPhoto }[1].position), 0.5)
        assertEquals("orbit", m.items.single().type)
    }

    @Test fun orbitKeepsConstantHeightAboveTerrain() {
        val pin = at(0.0, 60.0)
        // ground rises 1 m per metre east; takeoff ground 100 m
        val ground = { p: LatLon -> 100.0 + Geo.toEastNorth(home, p).first }
        val r = FieldPlanner.build(FieldDraft(FieldMode.ORBIT, safeStartM = null, takeoff = home, center = pin, radiusM = 20.0, orbitPhotos = 8, aglM = 30.0), ground)
        val m = r.mission!!
        assertTrue(r.terrainFollow)
        assertTrue(m.settings.terrainFollow)
        assertEquals(100.0, m.takeoff.groundM!!, 0.01)
        for (w in m.route) {
            assertEquals(30.0, w.aglM!!, 1e-9)
            assertEquals(w.groundM!! - 100.0 + 30.0, w.altM, 0.02)
        }
        val alts = m.route.map { it.altM }
        assertTrue(alts.max() - alts.min() > 35)
    }

    @Test fun unknownGroundMeansHeightAboveTakeoffAndSaysSo() {
        val r = FieldPlanner.build(FieldDraft(FieldMode.ORBIT, safeStartM = null, takeoff = home, center = at(0.0, 60.0), radiusM = 20.0, orbitPhotos = 8, aglM = 30.0))
        assertFalse(r.terrainFollow)
        assertTrue(r.mission!!.route.all { it.altM == 30.0 && it.groundM == null })
        assertTrue(r.notes.toString(), r.notes.any { it.contains("above the takeoff point") })
        assertNull(r.mission!!.takeoff.groundM)
    }

    // ---------------- patrol ----------------

    @Test fun closedPatrolLapsReturnToStart() {
        val outline = listOf(at(0.0, 10.0), at(40.0, 10.0), at(40.0, 50.0), at(0.0, 50.0))
        val m = built(FieldDraft(FieldMode.PATROL, safeStartM = null, takeoff = home, points = outline, closed = true, laps = 3))
        checkLimits(m)
        // 4 corners + back to the first, 3 laps, shared joins: 1 + 4 * 3
        assertEquals(13, m.route.size)
        assertEquals(outline.first(), m.route.first().position)
        assertEquals(outline.first(), m.route.last().position)
        assertTrue(m.route.all { it.headingDeg == null })   // heading follows the path
        assertEquals("patrol", m.items.single().type)
        assertEquals(3L, m.items.single().raw["laps"])
        assertTrue(m.shapes().single() is MissionShape.Area)
    }

    @Test fun openPatrolGoesOutAndBack() {
        val path = listOf(at(0.0, 10.0), at(30.0, 10.0), at(60.0, 10.0))
        val m = built(FieldDraft(FieldMode.PATROL, safeStartM = null, takeoff = home, points = path, closed = false, laps = 2))
        val pos = m.route.map { it.position }
        assertEquals(listOf(path[0], path[1], path[2], path[1], path[0], path[1], path[2], path[1], path[0]), pos)
        assertTrue(m.shapes().single() is MissionShape.Line)
    }

    @Test fun patrolPhotosEveryNMetresAndVideo() {
        val path = listOf(at(0.0, 10.0), at(50.0, 10.0))
        val m = built(FieldDraft(FieldMode.PATROL, safeStartM = null, takeoff = home, points = path, closed = false, laps = 1, photoEveryM = 10.0, video = true))
        val photos = m.route.filter { it.takesPhoto }
        // 100 m flown (out and back): a photo at 0, 10, ..., 100
        assertEquals(11, photos.size)
        photos.zipWithNext().forEach { (a, b) -> assertEquals(10.0, Geo.distanceM(a.position, b.position), 0.6) }
        assertEquals(MissionActionType.VIDEO_START, m.route.first().actions.first().type)
        assertEquals(MissionActionType.VIDEO_STOP, m.route.last().actions.last().type)
        assertTrue(m.route.drop(1).dropLast(1).none { w -> w.actions.any { it.type == MissionActionType.VIDEO_START || it.type == MissionActionType.VIDEO_STOP } })
    }

    @Test fun patrolNeedsEnoughPoints() {
        assertNotNull(FieldPlanner.build(FieldDraft(FieldMode.PATROL, safeStartM = null, takeoff = home, points = listOf(at(0.0, 10.0), at(10.0, 10.0)), closed = true)).problem)
        assertNotNull(FieldPlanner.build(FieldDraft(FieldMode.PATROL, safeStartM = null, takeoff = home, points = listOf(at(0.0, 10.0)), closed = false)).problem)
        assertNotNull(FieldPlanner.build(FieldDraft(FieldMode.PATROL, safeStartM = null, takeoff = home, points = listOf(at(0.0, 10.0), at(10.0, 10.0)), closed = false, laps = 21)).problem)
    }

    // ---------------- waypoints ----------------

    @Test fun waypointsKeepTheirOwnSettings() {
        val pts = listOf(
            FieldPoint(at(0.0, 20.0), aglM = 25.0, headingDeg = 90.0, gimbalPitchDeg = -30.0, photo = true, hoverS = 4.0),
            FieldPoint(at(20.0, 20.0), photo = false),
        )
        val m = built(FieldDraft(FieldMode.WAYPOINTS, safeStartM = null, takeoff = home, waypoints = pts, aglM = 40.0, speedMps = 5.0))
        assertEquals(2, m.route.size)
        val a = m.route[0]
        assertEquals(25.0, a.altM, 0.0); assertEquals(90.0, a.headingDeg!!, 0.0); assertEquals(-30.0, a.gimbalPitchDeg, 0.0)
        assertEquals(listOf(MissionAction(MissionActionType.HOVER, 4.0), MissionAction(MissionActionType.PHOTO)), a.actions)
        val b = m.route[1]
        assertEquals(40.0, b.altM, 0.0); assertNull(b.headingDeg); assertTrue(b.actions.isEmpty())
        // 5 m/s is under the app's ceiling, so it is kept
        assertTrue(m.route.all { it.speedMps == 5.0 })
        assertEquals(5.0, m.settings.speedMps, 0.0)
        // faster than the ceiling is kept at it
        val fast = built(FieldDraft(FieldMode.WAYPOINTS, safeStartM = null, takeoff = home, waypoints = pts, aglM = 40.0, speedMps = 20.0))
        assertTrue(fast.route.all { it.speedMps == StickCommand.CEILING_MS })
        // held to the chosen drone's own top: the Mini SE's Sport mode is 13 m/s
        val se = FieldPlanner.forDrone(FieldDraft(FieldMode.WAYPOINTS, safeStartM = null, takeoff = home, waypoints = pts, aglM = 40.0, speedMps = 20.0), DroneModel.MINI_SE)
        assertEquals(13.0, se.speedMps, 0.0)
        assertTrue(built(se.copy(speedMps = 20.0)).route.all { it.speedMps == 13.0 })
        assertEquals(DroneModel.AIR_2S.photoWidthPx, FieldPlanner.forDrone(se, DroneModel.AIR_2S).photoWidthPx)
    }

    @Test fun longLegsAreSplitBelowTheLimit() {
        val pts = listOf(FieldPoint(at(0.0, 250.0)), FieldPoint(at(250.0, 250.0)))
        val r = FieldPlanner.build(FieldDraft(FieldMode.WAYPOINTS, safeStartM = null, takeoff = home, waypoints = pts))
        val m = r.mission!!
        checkLimits(m)
        // takeoff → first: 250 m in 3 legs; first → second: 250 m in 3 legs
        assertEquals(6, m.route.size)
        assertEquals(2, m.route.count { it.takesPhoto })
        assertTrue(r.notes.any { it.contains("added") })
        // added spots have no action
        assertTrue(m.route.filter { !it.takesPhoto }.all { it.actions.isEmpty() })
    }

    @Test fun splitLegHeightsBlendButNotFromTheGround() {
        val spots = listOf(FieldSpot(at(0.0, 200.0), 40.0, 3.0, null, -90.0), FieldSpot(at(0.0, 400.0), 80.0, 3.0, null, -90.0))
        val s = FieldPlanner.splitLongLegs(spots, 95.0, home)
        // from takeoff: two added spots at the first spot's height
        assertEquals(listOf(40.0, 40.0, 40.0), s.take(3).map { it.aglM })
        // between spots: blended
        val blended = s.drop(3).map { it.aglM }
        assertEquals(3, blended.size)
        listOf(40.0 + 40.0 / 3, 40.0 + 80.0 / 3, 80.0).forEachIndexed { k, v -> assertEquals(v, blended[k], 1e-6) }
    }

    @Test fun invalidDraftsSayWhy() {
        assertEquals("Set the takeoff point first.", FieldPlanner.problem(FieldDraft(FieldMode.WAYPOINTS, safeStartM = null, waypoints = listOf(FieldPoint(home)))))
        assertTrue(FieldPlanner.problem(FieldDraft(FieldMode.WAYPOINTS, safeStartM = null, takeoff = home))!!.contains("Tap at least one"))
        assertTrue(FieldPlanner.problem(FieldDraft(FieldMode.ORBIT, safeStartM = null, takeoff = home))!!.contains("pin"))
        assertTrue(FieldPlanner.problem(FieldDraft(FieldMode.SCAN, safeStartM = null, takeoff = home, points = square.take(2)))!!.contains("3 corners"))
        assertTrue(FieldPlanner.problem(FieldDraft(FieldMode.WAYPOINTS, safeStartM = null, takeoff = home, waypoints = listOf(FieldPoint(home)), aglM = 200.0))!!.contains("394 ft"))
    }

    // ---------------- saving ----------------

    @Test fun eachModeRoundTripsThroughTheMissionFile() {
        val ground = { p: LatLon -> 800.0 + Geo.toEastNorth(home, p).second * 0.1 }
        val drafts = listOf(
            FieldDraft(FieldMode.SCAN, safeStartM = null, name = "North field", takeoff = home, points = square, treeDensityPct = 40.0),
            FieldDraft(FieldMode.ORBIT, safeStartM = null, takeoff = home, center = at(0.0, 60.0), radiusM = 20.0, orbitPhotos = 10),
            FieldDraft(FieldMode.PATROL, safeStartM = null, takeoff = home, points = square, closed = true, laps = 2, photoEveryM = 15.0, video = true),
            FieldDraft(FieldMode.WAYPOINTS, safeStartM = null, takeoff = home, waypoints = listOf(FieldPoint(at(0.0, 20.0), hoverS = 2.5), FieldPoint(at(10.0, 30.0), headingDeg = 45.0, photo = false))),
        )
        for (d in drafts) {
            val m = built(d, ground)
            val text = MissionFormat.write(m)
            val back = MissionFormat.parse(text)
            assertEquals(d.mode.name, m, back)
            assertEquals(text, MissionFormat.write(back))
            assertEquals("DroneSurvey app test", back.createdBy)
            assertEquals("MAVIC_AIR_2", back.droneName)
            assertEquals(FieldPlanner.MAX_LEG_M, back.settings.maxLegM!!, 0.0)
            assertTrue(back.skipped.isEmpty())
            assertNotNull(back.estimate)
            assertTrue(MissionFormat.shapeOf(back.items.single()) != null)
            // the same review a planner file gets: no warnings for a clean mission at its own takeoff
            val w = MissionCheck.warnings(back, home, DroneModel.MAVIC_AIR_2)
            assertTrue("${d.mode}: $w", w.none { it.contains("home point") || it.contains("above takeoff") || it.contains("longer than") })
        }
        assertEquals("North field", built(drafts[0], ground).name)
    }
}
