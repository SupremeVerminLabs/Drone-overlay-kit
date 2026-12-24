package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ScanTest {
    private val origin = LatLon(38.9071, -120.8388)

    /** A rectangle [eastM] wide and [northM] tall, centred on [origin], corners clockwise from the south-west. */
    private fun rect(eastM: Double, northM: Double) = listOf(
        Geo.fromEastNorth(origin, -eastM / 2, -northM / 2), Geo.fromEastNorth(origin, -eastM / 2, northM / 2),
        Geo.fromEastNorth(origin, eastM / 2, northM / 2), Geo.fromEastNorth(origin, eastM / 2, -northM / 2),
    )

    @Test fun cameraFactorsMatchTheSpec() {
        assertEquals(1.416, ScanPlanner.kw(DroneModel.MINI_2), 0.001)
        assertEquals(1.062, ScanPlanner.kl(DroneModel.MINI_2), 0.001)
        assertEquals(1.441, ScanPlanner.kw(DroneModel.MAVIC_AIR_2), 0.001)
        assertEquals(1.080, ScanPlanner.kl(DroneModel.MAVIC_AIR_2), 0.001)
        // detail at 20 m: 0.71 and 0.72 cm per pixel at 12 MP
        assertEquals(0.71, ScanPlanner.detailCmPerPx(ScanSettings(aboveTreesM = 20.0, model = DroneModel.MINI_2)), 0.005)
        assertEquals(0.72, ScanPlanner.detailCmPerPx(ScanSettings(aboveTreesM = 20.0, model = DroneModel.MAVIC_AIR_2)), 0.005)
    }

    /** The spec's worked example: 60 x 40 m, D = 20 m. Counts without the edge photos. */
    @Test fun workedExampleCounts() {
        fun counts(model: DroneModel, front: Double, side: Double, along: Double, across: Double): Int {
            val s = ScanSettings(aboveTreesM = 20.0, model = model)
            val (lines, per) = ScanPlanner.gridCounts(along, across, ScanPlanner.spacing(s, front, side))
            return lines * per
        }
        assertEquals(112, counts(DroneModel.MINI_2, 0.80, 0.75, 60.0, 40.0))
        assertEquals(91, counts(DroneModel.MINI_2, 0.75, 0.75, 60.0, 40.0))
        assertEquals(90, counts(DroneModel.MINI_2, 0.75, 0.75, 40.0, 60.0))
        assertEquals(105, counts(DroneModel.MAVIC_AIR_2, 0.80, 0.75, 60.0, 40.0))
        assertEquals(91, counts(DroneModel.MAVIC_AIR_2, 0.75, 0.75, 60.0, 40.0))
        assertEquals(90, counts(DroneModel.MAVIC_AIR_2, 0.75, 0.75, 40.0, 60.0))
        val sp = ScanPlanner.spacing(ScanSettings(aboveTreesM = 20.0, model = DroneModel.MINI_2), 0.80, 0.75)
        assertEquals(4.2, sp.forwardM, 1e-9)
        assertEquals(7.0, sp.sideM, 1e-9)   // 7.08 rounded down
    }

    @Test fun planLaysOutEveryPassWithEdgePhotos() {
        val s = ScanSettings(aboveTreesM = 20.0, treeHeightM = 20.0, model = DroneModel.MINI_2)
        val plan = ScanPlanner.plan(rect(60.0, 40.0), s)
        val by = plan.countByPass
        // nadir: 7 lines (spacing rounded down to 7.0 m still needs 7) x (16 + 2 edge photos)
        assertEquals(7 * 16 + 7 * 2, by[ScanPass.NADIR])
        assertEquals(7 * 13 + 7 * 2, by[ScanPass.ANGLED_A])
        assertEquals(10 * 9 + 10 * 2, by[ScanPass.ANGLED_B])
        assertEquals(90.0, plan.lineBearingDeg, 0.5)
        // spots are numbered in flying order and every spot is 40 m above the ground (trees + D)
        plan.spots.forEachIndexed { i, sp -> assertEquals(i, sp.index); assertEquals(40.0, sp.heightM, 1e-9); assertFalse(sp.groundKnown) }
        assertTrue(plan.warnings.any { it.contains("No lidar") })
        assertEquals(-90.0, plan.spots.first().pitchDeg, 0.0)
        assertEquals(-45.0, plan.spots.last().pitchDeg, 0.0)
    }

    @Test fun linesGoBackAndForthNoseFirst() {
        val plan = ScanPlanner.plan(rect(60.0, 40.0), ScanSettings(aboveTreesM = 20.0, pattern = ScanPattern.MAP, model = DroneModel.MINI_2))
        val line0 = plan.spots.filter { it.line == 0 }; val line1 = plan.spots.filter { it.line == 1 }
        assertEquals(90.0, line0.first().yawDeg, 0.5)
        assertEquals(270.0, line1.first().yawDeg, 0.5)
        // consecutive spots along a line are one spacing apart, heading the way the drone faces
        val a = line0[0].position; val b = line0[1].position
        assertEquals(4.2, Geo.distanceM(a, b), 0.05)
        assertEquals(90.0, Geo.bearingDeg(a, b), 1.0)
        // the end of line 0 is next to the start of line 1 (one side spacing apart)
        assertEquals(7.0, Geo.distanceM(line0.last().position, line1.first().position), 0.1)
        // the first and last photos of a line are one spacing beyond the area
        val (e, _) = Geo.toEastNorth(origin, line0.first().position)
        assertTrue(e < -30.0)
    }

    @Test fun angledSpotsSitBackFromTheirTarget() {
        val s = ScanSettings(aboveTreesM = 20.0, model = DroneModel.MINI_2)
        val plan = ScanPlanner.plan(rect(60.0, 40.0), s)
        val a = plan.spots.filter { it.pass == ScanPass.ANGLED_A && it.line == 0 }
        // first line flies east; a 45° camera D up looks D ahead, so the spots move D west of the nadir positions
        val firstNadir = plan.spots.first { it.pass == ScanPass.NADIR }
        val (eA, _) = Geo.toEastNorth(origin, a.first().position)
        val (eN, _) = Geo.toEastNorth(origin, firstNadir.position)
        // first nadir photo is 1 spacing (4.2) before the start; first angled is 1 spacing (5.3) before it, then 20 m back
        assertTrue(eA < eN - 15)
    }

    @Test fun terrainKeepsTheHeightAboveTheGround() {
        val area = rect(60.0, 40.0)
        // the ground rises 1 m for every 10 m north
        val plan = ScanPlanner.plan(area, ScanSettings(aboveTreesM = 20.0, treeHeightM = 10.0, pattern = ScanPattern.MAP, model = DroneModel.MINI_2)) { p ->
            Geo.toEastNorth(origin, p).second / 10
        }
        assertTrue(plan.spots.all { it.groundKnown })
        assertTrue(plan.warnings.none { it.contains("lidar") })
        for (sp in plan.spots) assertEquals(30.0 + Geo.toEastNorth(origin, sp.position).second / 10, sp.heightM, 1e-6)
        assertTrue(plan.maxHeightM!! > plan.minHeightM!! + 3)
    }

    @Test fun badAreasAreRefused() {
        assertNotNull(ScanPlanner.problem(rect(60.0, 40.0).take(2)))
        assertNotNull(ScanPlanner.problem(rect(5.0, 5.0)))
        val r = rect(60.0, 40.0)
        assertNotNull(ScanPlanner.problem(listOf(r[0], r[2], r[1], r[3])))   // bow tie
        assertNull(ScanPlanner.problem(r))
        assertTrue(ScanPlanner.plan(r.take(2), ScanSettings()).spots.isEmpty())
    }

    @Test fun concaveAreaStillPlans() {
        // an L shape
        val l = listOf(Geo.fromEastNorth(origin, 0.0, 0.0), Geo.fromEastNorth(origin, 0.0, 80.0), Geo.fromEastNorth(origin, 30.0, 80.0),
            Geo.fromEastNorth(origin, 30.0, 30.0), Geo.fromEastNorth(origin, 80.0, 30.0), Geo.fromEastNorth(origin, 80.0, 0.0))
        assertNull(ScanPlanner.problem(l))
        val plan = ScanPlanner.plan(l, ScanSettings(pattern = ScanPattern.MAP))
        assertTrue(plan.spots.size > 10)
        assertEquals(3900.0, ScanPlanner.areaM2(l), 30.0)
    }

    @Test fun settingsStayInRange() {
        val c = ScanSettings(aboveTreesM = 5.0, treeHeightM = 200.0, nadirFront = 0.99, angledSide = 0.1).clamped()
        assertEquals(15.0, c.aboveTreesM, 0.0); assertEquals(60.0, c.treeHeightM, 0.0); assertEquals(0.90, c.nadirFront, 0.0); assertEquals(0.70, c.angledSide, 0.0)
        assertTrue(ScanSettings().withDense(true).dense)
        assertFalse(ScanSettings().withDense(true).withDense(false).dense)
    }

    @Test fun batteriesSplitTheList() {
        val plan = ScanPlanner.plan(rect(60.0, 40.0), ScanSettings(aboveTreesM = 20.0, model = DroneModel.MINI_2))
        val per = ScanPlanner.spotsPerBattery(DroneModel.MINI_2)
        assertEquals(180, per)
        assertEquals((plan.spots.size + per - 1) / per, plan.batteries)
        assertEquals(listOf(1, 181), plan.batteryStarts.take(2))
        assertEquals(plan.spots.size * 0.1, plan.minutes, 1e-9)
    }

    private fun telemetryAt(p: LatLon, h: Double, yaw: Double, pitch: Double?, speed: Double = 0.0) =
        Telemetry(connected = true, stateFresh = true, position = p, heightM = h, aircraftYawDeg = yaw, gimbalYawDeg = yaw, gimbalPitchDeg = pitch, velN = speed, flying = true)

    @Test fun guideSaysWhereToGo() {
        val plan = ScanPlanner.plan(rect(60.0, 40.0), ScanSettings(aboveTreesM = 20.0, model = DroneModel.MINI_2))
        val spot = plan.spots.first { it.pass == ScanPass.ANGLED_A }
        val from = Geo.destination(spot.position, 180.0, 30.0)   // 30 m south of the spot
        val g = ScanGuide.guide(spot, telemetryAt(from, spot.heightM - 10, 0.0, -90.0))!!
        assertEquals(30.0, g.distanceM, 0.1)
        assertEquals(0.0, Geo.norm180(g.bearingDeg), 0.5)
        assertEquals(0.0, g.relBearingDeg!!, 0.5)
        assertEquals(10.0, g.climbM!!, 1e-6)
        assertEquals(Geo.norm180(spot.yawDeg), g.turnDeg!!, 0.5)
        assertEquals(45.0, g.tiltDeg!!, 1e-6)
        assertFalse(g.onSpot)
        val there = ScanGuide.guide(spot, telemetryAt(spot.position, spot.heightM + 1, spot.yawDeg + 5, -48.0))!!
        assertTrue(there.onSpot)
        // moving too fast isn't on the spot yet
        assertFalse(ScanGuide.guide(spot, telemetryAt(spot.position, spot.heightM, spot.yawDeg, -45.0, speed = 2.0))!!.onSpot)
        // the Mini 2 may not report tilt: then tilt doesn't block, unless the app knows the last tilt it asked for
        assertTrue(ScanGuide.guide(spot, telemetryAt(spot.position, spot.heightM, spot.yawDeg, null))!!.onSpot)
        assertFalse(ScanGuide.guide(spot, telemetryAt(spot.position, spot.heightM, spot.yawDeg, null), assumedPitchDeg = -90.0)!!.onSpot)
        // straight down, the heading doesn't matter
        val nadir = plan.spots.first()
        assertTrue(ScanGuide.guide(nadir, telemetryAt(nadir.position, nadir.heightM, nadir.yawDeg + 120, -90.0))!!.onSpot)
        assertNull(ScanGuide.guide(spot, Telemetry()))
    }

    @Test fun photosCountForTheNearestSpot() {
        val plan = ScanPlanner.plan(rect(60.0, 40.0), ScanSettings(aboveTreesM = 20.0, pattern = ScanPattern.MAP, model = DroneModel.MINI_2))
        val s3 = plan.spots[3]
        val near = Geo.destination(s3.position, 45.0, 1.5)
        assertEquals(3, ScanGuide.match(plan, emptySet(), telemetryAt(near, s3.heightM, 0.0, -90.0))?.index)
        assertNull(ScanGuide.match(plan, setOf(3), telemetryAt(s3.position, s3.heightM, 0.0, -90.0), posM = 1.0))
        // wrong tilt for a straight-down spot
        assertNull(ScanGuide.match(plan, emptySet(), telemetryAt(near, s3.heightM, 0.0, -30.0)))
        // too high
        assertNull(ScanGuide.match(plan, emptySet(), telemetryAt(near, s3.heightM + 10, 0.0, -90.0)))
    }

    @Test fun sessionMovesOnAndWrapsRound() {
        val plan = ScanPlanner.plan(rect(60.0, 40.0), ScanSettings(aboveTreesM = 20.0, pattern = ScanPattern.MAP, model = DroneModel.MINI_2))
        var s = ScanSession("t", 0, plan)
        assertEquals(0, s.targetSpot?.index)
        s = s.markDone(0, 10)
        assertEquals(1, s.targetSpot?.index)
        s = s.skip()
        assertEquals(2, s.targetSpot?.index)
        s = s.back()
        assertEquals(1, s.targetSpot?.index)
        // a photo at spot 5 counts for it and leaves the target where it was
        s = s.withShot(ScanShot(20, plan.spots[5].position, plan.spots[5].heightM, 90.0, -90.0, 5))
        assertEquals(setOf(0, 5), s.done.keys)
        assertEquals(1, s.targetSpot?.index)
        // finishing the last spot wraps round to the first one still missing
        s = s.copy(target = plan.spots.lastIndex).markDone(plan.spots.lastIndex, 30)
        assertEquals(1, s.targetSpot?.index)
        var all = s
        for (i in plan.spots.indices) all = all.markDone(i, 40)
        assertTrue(all.finished)
        assertNull(all.targetSpot)
        // an off-plan photo is logged but marks nothing
        val off = s.withShot(ScanShot(50, origin, 10.0, null, null, null))
        assertEquals(s.done, off.done)
        assertEquals(s.shots.size + 1, off.shots.size)
    }

    @Test fun sessionSavesAndReadsBack() {
        val plan = ScanPlanner.plan(rect(60.0, 40.0), ScanSettings(aboveTreesM = 22.5, treeHeightM = 12.0, model = DroneModel.MAVIC_AIR_2).withDense(true)) { p ->
            if (Geo.toEastNorth(origin, p).first > 0) 3.25 else null
        }
        var s = ScanSession("2026-12-24-101500", 1_766_570_000_000, plan.copy(refGroundM = 512.25), target = 4)
        s = s.markDone(1, 1_766_570_010_000).withShot(ScanShot(1_766_570_020_000, plan.spots[2].position, 34.5, 91.0, -90.0, 2))
            .withShot(ScanShot(1_766_570_030_000, origin, null, null, null, null))
        val back = ScanFormat.read(ScanFormat.write(s))!!
        assertEquals(s.id, back.id); assertEquals(s.createdMs, back.createdMs); assertEquals(s.target, back.target)
        assertEquals(s.plan.settings, back.plan.settings)
        assertEquals(s.plan.area.size, back.plan.area.size)
        assertEquals(s.plan.spots.size, back.plan.spots.size)
        assertEquals(s.done, back.done)
        assertEquals(s.shots.size, back.shots.size)
        assertEquals(s.plan.warnings, back.plan.warnings)
        assertEquals(512.25, back.plan.refGroundM!!, 1e-9)
        for ((a, b) in s.plan.spots.zip(back.plan.spots)) {
            assertEquals(a.pass, b.pass); assertEquals(a.line, b.line); assertEquals(a.groundKnown, b.groundKnown)
            assertTrue(Geo.distanceM(a.position, b.position) < 0.02); assertEquals(a.heightM, b.heightM, 0.01); assertEquals(a.yawDeg, b.yawDeg, 0.01)
        }
        assertNull(back.shots[1].heightM); assertNull(back.shots[1].spot); assertEquals(2, back.shots[0].spot)
        assertNull(ScanFormat.read("not a scan"))
    }

    @Test fun handOverFiles() {
        val plan = ScanPlanner.plan(rect(60.0, 40.0), ScanSettings(aboveTreesM = 20.0, model = DroneModel.MINI_2))
        val s = ScanSession("x", 0, plan).withShot(ScanShot(1000, plan.spots[0].position, plan.spots[0].heightM, 90.0, -90.0, 0))
            .withShot(ScanShot(2000, origin, 30.0, null, null, null))
        val csv = ScanFormat.captureLogCsv(s).lines().filter { it.isNotBlank() }
        assertEquals(3, csv.size)
        assertTrue(csv[0].startsWith("photo,time_utc"))
        val row = csv[1].split(',')
        assertEquals(csv[0].split(',').size, row.size)
        assertEquals("Down", row[9]); assertEquals("1", row[10])
        assertTrue(csv[2].contains("off plan"))
        val gj = ScanFormat.areaGeoJson(s)
        assertTrue(gj.contains("\"Polygon\"") && gj.trim().endsWith("}"))
        // the ring is closed: first and last coordinates match
        val ring = Regex("\\[(-?[0-9.]+),(-?[0-9.]+)]").findAll(gj).map { it.value }.toList()
        assertEquals(ring.first(), ring.last())
        val kml = ScanFormat.planKml(s)
        assertTrue(kml.contains("taken (1)") && kml.contains("missed (${plan.countByPass[ScanPass.NADIR]!! - 1})"))
        val readme = ScanFormat.readme(s)
        assertTrue(readme.contains("1 of ${plan.spots.size} spots taken") && readme.contains("gltf") && readme.contains("EPSG:4326"))
    }

    @Test fun rebasingMovesOnlyLidarSpots() {
        val plan = ScanPlanner.plan(rect(60.0, 40.0), ScanSettings(aboveTreesM = 20.0, pattern = ScanPattern.MAP, model = DroneModel.MINI_2)) { p ->
            if (Geo.toEastNorth(origin, p).first > 0) 2.0 else null
        }.copy(refGroundM = 100.0)
        // take-off turned out 3 m lower than planned: lidar spots climb 3 m, level-ground spots stay
        val r = plan.rebased(97.0)
        assertEquals(97.0, r.refGroundM!!, 0.0)
        for ((a, b) in plan.spots.zip(r.spots)) assertEquals(if (a.groundKnown) a.heightM + 3 else a.heightM, b.heightM, 1e-9)
        assertTrue(plan.rebased(null) === plan)
        assertTrue(plan.copy(refGroundM = null).rebased(90.0).spots == plan.spots)
    }

    @Test fun spotsAreAtLeastThreeMetresApart() {
        // very low over open ground the computed spacing drops under 3 m, so it's held at 3 m
        val sp = ScanPlanner.spacing(ScanSettings(aboveTreesM = 15.0, model = DroneModel.MINI_2), 0.90, 0.90)
        assertEquals(3.0, sp.forwardM, 0.0)
        assertTrue(abs(sp.sideM - 3.0) < 1e-9)
    }
}
