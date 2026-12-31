package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fluid runs through a planner mission: which waypoints are flown through, the review, and a whole run on the demo drone's maths. */
class RouteRunTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)

    /** A square-ish route at 30 m: four bare waypoints, then one with a photo, then one marked Stop here, then the end. */
    private fun mission(): Mission {
        fun wp(i: Int, e: Double, n: Double, actions: String = "[]", extra: String = "") =
            """{"index":$i,"lat":${at(e, n).lat},"lon":${at(e, n).lon},"altM":${if (i == 2) 36.0 else 30.0},"speedMps":8.0,"gimbalPitchDeg":-30.0,"actions":$actions$extra}"""
        val route = listOf(
            wp(0, 0.0, 40.0), wp(1, 0.0, 80.0), wp(2, 40.0, 90.0), wp(3, 70.0, 60.0),
            wp(4, 70.0, 20.0, actions = """[{"type":"photo"}]"""), wp(5, 40.0, 0.0, extra = ""","stop":true"""), wp(6, 10.0, 0.0),
        )
        val text = """{"format":"dronesurvey-mission","version":1,"name":"Fluid","drone":"MAVIC_AIR_2","takeoff":{"lat":${home.lat},"lon":${home.lon},"groundM":null},"settings":{"speedMps":8.0},"route":[${route.joinToString(",")}]}"""
        return MissionFormat.parse(text)
    }

    private val base = Telemetry(
        connected = true, stateFresh = true, position = at(0.0, 0.0), heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
        flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90,
    )

    @Test fun bareWaypointsAreFlownThroughAndStopsEndTheRun() {
        val m = mission()
        assertEquals(listOf(true, true, true, true, false, false, false), m.route.indices.map { MissionRoute.flyThrough(m, it) })
        // "stop" is read and written back
        assertTrue(m.route[5].stop)
        assertTrue(MissionFormat.parse(MissionFormat.write(m)).route[5].stop)
        val plan = MissionRoute.plan(m)
        val run = RouteRun.specFor(plan, emptySet(), plan.spots[0], at(0.0, 0.0), 30.0, 1, topMs = 15.0)!!
        assertEquals("flies through 1 to 4 and stops at the photo", listOf(0, 1, 2, 3, 4), run.spots)
        assertEquals(8.0, run.speeds.max(), 0.0) // the plan's speed, under the top speed
        assertEquals(5.0, RouteRun.specFor(plan, emptySet(), plan.spots[0], at(0.0, 0.0), 30.0, 1, topMs = 5.0)!!.speeds.max(), 0.0)
        // from the photo spot on: the next spot asks for a stop, so it's an ordinary leg
        assertNull(RouteRun.specFor(plan, setOf(0, 1, 2, 3), plan.spots[4], at(70.0, 20.0), 30.0, 1, 15.0))
        // a done spot ends a run
        assertEquals(listOf(0, 1), RouteRun.specFor(plan, setOf(2), plan.spots[0], at(0.0, 0.0), 30.0, 1, 15.0)!!.spots)
        // corners: straight on is full speed, a right angle much slower, the stop is 0
        assertTrue(RouteRun.cornerMs(run, 1) > 7.9)
        assertTrue(RouteRun.cornerMs(run, 2) < 4.0)
        assertEquals(0.0, RouteRun.cornerMs(run, run.stretches), 0.0)
    }

    @Test fun reviewNeedsTheDroneWhereItWasAndTheBoundary() {
        val plan = MissionRoute.plan(mission())
        val run = RouteRun.specFor(plan, emptySet(), plan.spots[0], at(0.0, 0.0), 30.0, 1, 15.0)!!
        val env = FlightEnvelope.of(plan.area, plan.spots.map { it.position }, 10.0)
        assertEquals(emptyList<String>(), RouteRun.review(run, env, base, requireTerrain = false))
        assertTrue(RouteRun.review(run, env, base.copy(position = at(10.0, 0.0)), false).any { it.contains("moved") })
        assertTrue(RouteRun.review(run, null, base, false).any { it.contains("boundary") })
        assertTrue("no lidar heights in this file", RouteRun.review(run, env, base, requireTerrain = true).any { it.contains("lidar") })
        // as a leg: the same review, and the leg stops at the run's last spot
        val leg = LegSupervisor.specFor(run, 15.0)
        assertEquals(4, leg.spotIndex)
        assertEquals(emptyList<String>(), LegSupervisor.review(leg, plan.spots[4], env, base, false))
    }

    @Test fun aWholeRunOnTheDemoDroneFliesThroughWithoutStopping() {
        val sim = DemoSim(home)
        assertNull(sim.setVirtualSticks(true))
        val m = mission()
        val plan = MissionRoute.plan(m)
        // get to the start: hover at the takeoff's north edge facing north, 30 m up
        var ms = 0L
        var t = sim.telemetry()
        repeat(2000) {
            if (t.position != null && Geo.distanceM(t.position!!, at(0.0, 0.0)) < 1.0 && kotlin.math.abs(t.heightM!! - 30.0) < 0.5 && t.horizontalSpeedMs < 0.2) return@repeat
            val p = t.position!!
            val brg = Geo.bearingDeg(p, at(0.0, 0.0)); val d = Geo.distanceM(p, at(0.0, 0.0))
            val r = Geo.rad(Geo.norm180(brg - t.aircraftYawDeg!!))
            val v = kotlin.math.min(8.0, d * 0.8)
            sim.sendSticks(StickCommand(v * kotlin.math.cos(r), v * kotlin.math.sin(r), (30.0 - t.heightM!!).coerceIn(-3.0, 3.0), 0.0))
            sim.step(0.1); ms += 100; t = sim.telemetry()
        }
        val start = sim.telemetry()
        val run = RouteRun.specFor(plan, emptySet(), plan.spots[0], start.position!!, start.heightM!!, 1, 15.0)!!
        val leg = LegSupervisor.specFor(run, 15.0)
        val pr = LegSupervisor.Progress().also { it.reset(ms, Double.MAX_VALUE) }
        val t0 = ms
        val passed = ArrayList<Int>()
        var arrived = false
        var slowest = Double.MAX_VALUE
        var worstCross = 0.0
        while (ms - t0 < 300_000 && !arrived) {
            val now = sim.telemetry()
            val step = LegSupervisor.step(leg, now, ms, t0, pr)
            assertNull("fault at ${(ms - t0) / 1000} s: ${step.fault}", step.fault)
            passed += step.passedSpots
            if (step.arrive) arrived = true
            // between the first and last fly-through waypoint the drone never comes to a stop
            if (passed.contains(0) && !passed.contains(3)) slowest = minOf(slowest, now.horizontalSpeedMs)
            val p = now.position!!
            worstCross = maxOf(worstCross, (0 until run.stretches).minOf { LegSupervisor.crossTrackM(run.corners[it], run.corners[it + 1], p) })
            sim.sendSticks(step.command.clamped(StickCommand.CEILING_MS))
            sim.step(0.1); ms += 100
        }
        assertTrue("didn't arrive", arrived)
        assertEquals(listOf(0, 1, 2, 3), passed)
        assertTrue("came almost to a stop ($slowest m/s) on the way", slowest > 0.5)
        assertTrue("strayed $worstCross m", worstCross <= RouteRun.CORRIDOR_M)
        assertTrue(Geo.distanceM(sim.telemetry().position!!, plan.spots[4].position) <= LegSupervisor.ARRIVE_M + 0.5)
        assertFalse(passed.contains(4))
    }

    @Test fun fightWindAsksForMoreToHoldTheSpeedOverTheGroundUpToTheDronesMost() {
        val start = at(0.0, 0.0)
        val spec = LegSpec(0, "1", at(0.0, 300.0), 30.0, start, 30.0, 1, speedCapMs = 6.7, fightWind = true, maxMs = 10.0)
        val pr = LegSupervisor.Progress().also { it.reset(0, Double.MAX_VALUE) }
        // well along the leg, facing it, held back to 3 m/s over the ground by a headwind
        val t = base.copy(position = at(0.0, 100.0), velN = 3.0)
        var ms = 0L
        var asked = 0.0
        repeat(50) { asked = LegSupervisor.step(spec, t, ms, 0, pr).command.forwardMs; ms += 100 }
        assertTrue("asked $asked", asked > 6.7 + 1.0)
        assertTrue("never past the drone's most: $asked", asked <= 10.0 + 1e-9)
        // off: the leg's own speed
        val plain = spec.copy(fightWind = false)
        val p2 = LegSupervisor.Progress().also { it.reset(0, Double.MAX_VALUE) }
        var off = 0.0
        ms = 0L
        repeat(50) { off = LegSupervisor.step(plain, t, ms, 0, p2).command.forwardMs; ms += 100 }
        assertTrue("plain $off", off <= 6.7 + 1e-9)
    }

    @Test fun feelSetsTheTopSpeedPresets() {
        assertEquals(AutoSpeed.DEFAULT_MS, FlightFeel.SMOOTH.speedMs(DroneModel.MAVIC_AIR_2), 0.0)
        assertEquals(AutoSpeed.maxMs(DroneModel.MAVIC_AIR_2), FlightFeel.SPORT.speedMs(DroneModel.MAVIC_AIR_2), 0.0)
        val normal = FlightFeel.NORMAL.speedMs(DroneModel.MAVIC_AIR_2)
        assertTrue(normal > AutoSpeed.DEFAULT_MS && normal < AutoSpeed.maxMs(DroneModel.MAVIC_AIR_2))
        assertEquals(FlightFeel.NORMAL, FlightFeel.of("nonsense"))
        // Sport brakes later and reaches speed sooner than Smooth on the same leg
        val leg = LegSpec(0, "1", at(0.0, 60.0), 30.0, at(0.0, 0.0), 30.0, 1, speedCapMs = 10.0)
        fun fwd(f: FlightFeel, n: Double) = LegSupervisor.step(leg.copy(feel = f), base.copy(position = at(0.0, n)), 0, 0,
            LegSupervisor.Progress().also { it.reset(0, Double.MAX_VALUE) }).command.forwardMs
        assertTrue(fwd(FlightFeel.SPORT, 5.0) > fwd(FlightFeel.SMOOTH, 5.0))
        assertTrue(fwd(FlightFeel.SPORT, 55.0) > fwd(FlightFeel.SMOOTH, 55.0))
    }

    @Test fun aClimbWaypointOverTheTakeoffIsClimbedToBeforeMovingOn() {
        // a safe start: waypoint 1 straight above the drone, 20 m up; the run climbs there before heading across
        val text = """{"format":"dronesurvey-mission","version":1,"name":"S","drone":"MAVIC_AIR_2","takeoff":{"lat":${home.lat},"lon":${home.lon},"groundM":null},"settings":{"speedMps":5.0},"route":[""" +
            """{"index":0,"lat":${home.lat},"lon":${home.lon},"altM":50.0,"speedMps":5.0,"gimbalPitchDeg":-90.0,"actions":[]},""" +
            """{"index":1,"lat":${at(0.0, 60.0).lat},"lon":${at(0.0, 60.0).lon},"altM":50.0,"speedMps":5.0,"gimbalPitchDeg":-90.0,"actions":[{"type":"photo"}]}]}"""
        val plan = MissionRoute.plan(MissionFormat.parse(text))
        val run = RouteRun.specFor(plan, emptySet(), plan.spots[0], home, 30.0, 1, 5.0)!!
        val pr = LegSupervisor.Progress().also { it.reset(0, Double.MAX_VALUE) }
        val low = RouteRun.step(run, base.copy(position = home, heightM = 30.0), 0, 0, pr)
        assertEquals("climbs in place", 0.0, low.command.forwardMs, 1e-9)
        assertTrue(low.command.upMs > 0.5)
        val up = RouteRun.step(run, base.copy(position = home, heightM = 49.0), 100, 0, pr)
        assertEquals(listOf(0), up.passedSpots)
        assertTrue("then on across", up.command.forwardMs > 0.0)
    }
}
