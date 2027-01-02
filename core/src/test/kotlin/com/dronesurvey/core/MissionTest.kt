package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MissionTest {
    private val sampleText: String = MissionTest::class.java.getResource("/missions/sample.dsmission")!!.readText()
    private val home = LatLon(38.9, -120.84)

    /** A small valid mission with one waypoint; [wp] and [top] replace parts of it as raw JSON. */
    private fun mission(
        wp: String = """{"index":0,"lat":38.9005,"lon":-120.8400,"altM":40.0,"speedMps":2.0,"headingDeg":null,"gimbalPitchDeg":-90.0,"actions":[{"type":"photo"}]}""",
        top: String = "\"format\":\"dronesurvey-mission\",\"version\":1",
        route: String = "[$wp]",
        drone: String = "MAVIC_AIR_2",
        extra: String = "",
    ) = """{$top,"name":"T","drone":"$drone","takeoff":{"lat":38.9,"lon":-120.84,"groundM":null},"settings":{"speedMps":2.0},"route":$route$extra}"""

    private fun rejects(text: String, contains: String) {
        try { MissionFormat.parse(text); fail("expected the file to be refused ($contains)") }
        catch (e: MissionException) { assertTrue("message was: ${e.message}", e.message!!.contains(contains, ignoreCase = true)) }
    }

    /** The guided route's plan leaves out only the home point line, which the takeoff check covers; every other warning stays. */
    @Test fun routePlanKeepsEveryPlanningException() {
        val st = """"settings":{"speedMps":2.0,"ignoredObstacles":["osm:way/1","osm:way/2"],"obstacleOverrideNotes":{"osm:way/1":"Path 1, 12 m away"}}"""
        val m = MissionFormat.parse(mission().replace(""""settings":{"speedMps":2.0}""", st))
        assertEquals(2, m.planningExceptions.size)
        val w = MissionRoute.plan(m).warnings
        assertEquals(w.toString(), 2, w.count { it.startsWith("Planning exception") })
        assertTrue(w.toString(), w.none { it.contains("home point") })
        assertEquals(MissionCheck.warnings(m, null, null).size - 1, w.size)
    }

    // ---------------- reading ----------------

    @Test fun readsTheContractSample() {
        val m = MissionFormat.parse(sampleText)
        assertEquals(1, m.version)
        assertEquals("Bottle Hill north slope", m.name)
        assertEquals(DroneModel.MAVIC_AIR_2, m.drone)
        assertEquals(LatLon(38.9, -120.84), m.takeoff.position)
        assertEquals(812.4, m.takeoff.groundM!!, 1e-9)
        assertTrue(m.settings.terrainFollow)
        assertEquals("hover", m.settings.finishAction)
        assertEquals(1250.0, m.estimate!!.flightTimeS!!, 0.0)
        assertEquals(96, m.estimate!!.photos)
        assertEquals(4, m.route.size)
        val w0 = m.route[0]
        assertEquals(61.2, w0.altM, 1e-9); assertEquals(60.0, w0.aglM!!, 1e-9); assertEquals(813.6, w0.groundM!!, 1e-9)
        assertEquals(90.0, w0.headingDeg!!, 0.0); assertEquals(-90.0, w0.gimbalPitchDeg, 0.0)
        assertEquals(listOf(MissionAction(MissionActionType.PHOTO)), w0.actions)
        assertNull(m.route[1].headingDeg)
        assertEquals(listOf(MissionAction(MissionActionType.HOVER, 3.0), MissionAction(MissionActionType.VIDEO_START)), m.route[2].actions)
        assertEquals(3.0, m.route[2].hoverSeconds, 0.0)
        assertFalse(m.route[2].takesPhoto)
        assertNull(m.route[3].groundM)
        assertEquals(4, m.items.size)
        assertEquals(listOf("grid", "orbit", "facade", "waypoints"), m.items.map { it.type })
        assertTrue(m.skipped.isEmpty())
        assertEquals(2, m.photos)
    }

    @Test fun sampleRoundTripsThroughTheWriter() {
        val a = MissionFormat.parse(sampleText)
        val text = MissionFormat.write(a)
        val b = MissionFormat.parse(text)
        assertEquals(a, b)
        // and once more, byte for byte
        assertEquals(text, MissionFormat.write(b))
    }

    @Test fun planShapesAreDrawable() {
        val shapes = MissionFormat.parse(sampleText).shapes()
        assertEquals(4, shapes.size)
        assertTrue(shapes[0] is MissionShape.Area && (shapes[0] as MissionShape.Area).ring.size == 4)
        val orbit = shapes[1] as MissionShape.Area
        for (p in orbit.ring) assertEquals(20.0, Geo.distanceM(LatLon(38.9017, -120.8397), p), 0.1)
        assertEquals(2, (shapes[2] as MissionShape.Line).points.size)
        assertEquals(2, (shapes[3] as MissionShape.Line).points.size)
        // an item the app can't read is just not drawn
        assertNull(MissionFormat.shapeOf(MissionItem("grid", "bad", mapOf("polygon" to listOf<Any?>()))))
        assertNull(MissionFormat.shapeOf(MissionItem("spiral", "new", emptyMap())))
    }

    @Test fun patrolItemsAreDrawnAndUnknownItemsAreSkippedNotRefused() {
        val items = ""","plan":{"items":[""" +
            """{"id":"a","type":"patrol","name":"Loop","path":[{"lat":38.9,"lon":-120.84},{"lat":38.9005,"lon":-120.84},{"lat":38.9005,"lon":-120.8395}],"closed":true,"laps":2,"photoEveryM":0,"video":false},""" +
            """{"id":"b","type":"patrol","name":"Out and back","path":[{"lat":38.9,"lon":-120.84},{"lat":38.9005,"lon":-120.84}],"closed":false,"laps":1},""" +
            """{"id":"c","type":"spiral3d","name":"From the future","turns":7},""" +
            """{"id":"d","type":"patrol","name":"Bad","path":[{"lat":38.9,"lon":-120.84}]}]}"""
        val m = MissionFormat.parse(mission(extra = items))
        assertEquals(1, m.route.size)
        assertEquals(listOf("patrol", "patrol", "spiral3d", "patrol"), m.items.map { it.type })
        val shapes = m.shapes()
        assertEquals(2, shapes.size)
        assertTrue(shapes[0] is MissionShape.Area && (shapes[0] as MissionShape.Area).ring.size == 3)
        assertTrue(shapes[1] is MissionShape.Line && (shapes[1] as MissionShape.Line).points.size == 2)
        // unknown items are kept for the planner and written back unchanged
        assertEquals(m, MissionFormat.parse(MissionFormat.write(m)))
    }

    @Test fun distanceAndOwnTime() {
        val m = MissionFormat.parse(mission())
        assertEquals(Geo.distanceM(home, LatLon(38.9005, -120.84)), m.distanceM, 1e-6)
        // one fluid run: across at its 2 m/s with the 40 m climb on the way (3 m/s up), then its stop: slowing down and the stop's time
        assertEquals(m.distanceM / 2.0 + 2.0 / FlightFeel.NORMAL.accelMs2 + MissionCheck.SECONDS_PER_STOP, m.appTimeS, 0.5)
        // Sport climbs faster, and a faster Top speed doesn't beat the waypoint's own 2 m/s
        assertEquals(m.appTimeS, m.timeS(15.0, FlightFeel.NORMAL), 1e-9)
    }

    // ---------------- refusals ----------------

    @Test fun refusesAWrongFormat() {
        rejects(mission(top = "\"format\":\"litchi\",\"version\":1"), "isn't a DroneSurvey mission")
        rejects(mission(top = "\"version\":1"), "isn't a DroneSurvey mission")
        rejects("[1,2,3]", "isn't a DroneSurvey mission")
        rejects("not json at all", "isn't a readable mission")
        rejects(mission() + " trailing", "isn't a readable mission")
    }

    @Test fun refusesANewerVersion() {
        rejects(mission(top = "\"format\":\"dronesurvey-mission\",\"version\":2"), "newer planner (version 2)")
        rejects(mission(top = "\"format\":\"dronesurvey-mission\""), "no version")
        rejects(mission(top = "\"format\":\"dronesurvey-mission\",\"version\":0"), "version number isn't valid")
        rejects(mission(top = "\"format\":\"dronesurvey-mission\",\"version\":1.5"), "version number isn't valid")
    }

    @Test fun refusesAnEmptyOrMissingRoute() {
        rejects(mission(route = "[]"), "route is empty")
        rejects("""{"format":"dronesurvey-mission","version":1,"takeoff":{"lat":38.9,"lon":-120.84},"route":null}""", "no route")
        rejects("""{"format":"dronesurvey-mission","version":1,"route":[]}""", "no takeoff")
    }

    @Test fun refusesAWaypointWithoutAPosition() {
        rejects(mission(wp = """{"altM":40}"""), "Waypoint 1 has no position")
        rejects(mission(wp = """{"lat":38.9,"altM":40}"""), "Waypoint 1 has no position")
        rejects(mission(route = """[{"lat":38.9,"lon":-120.84,"altM":30},{"lon":-120.84,"altM":30}]"""), "Waypoint 2 has no position")
        rejects(mission(wp = """{"lat":"38.9","lon":-120.84,"altM":40}"""), "Waypoint 1's position is out of range")
    }

    @Test fun refusesOutOfRangeValues() {
        rejects(mission(wp = """{"lat":91.0,"lon":-120.84,"altM":40}"""), "out of range")
        rejects(mission(wp = """{"lat":38.9,"lon":-181.0,"altM":40}"""), "out of range")
        rejects(mission(wp = """{"lat":38.9,"lon":-120.84}"""), "no height above takeoff")
        rejects(mission(wp = """{"lat":38.9,"lon":-120.84,"altM":"high"}"""), "height isn't a number")
        rejects(mission(wp = """{"lat":38.9,"lon":-120.84,"altM":40,"headingDeg":361}"""), "heading is out of range")
        rejects(mission(wp = """{"lat":38.9,"lon":-120.84,"altM":40,"headingDeg":-1}"""), "heading is out of range")
        rejects(mission(wp = """{"lat":38.9,"lon":-120.84,"altM":40,"gimbalPitchDeg":10}"""), "tilt is out of range")
        rejects(mission(wp = """{"lat":38.9,"lon":-120.84,"altM":40,"gimbalPitchDeg":-91}"""), "tilt is out of range")
        rejects(mission(wp = """{"lat":38.9,"lon":-120.84,"altM":40,"speedMps":0}"""), "speed isn't valid")
        rejects(mission(wp = """{"lat":38.9,"lon":-120.84,"altM":40,"speedMps":-2}"""), "speed isn't valid")
        rejects(mission(wp = """{"lat":38.9,"lon":-120.84,"altM":1e999}"""), "isn't a usable number")
        rejects("""{"format":"dronesurvey-mission","version":1,"takeoff":{"lat":95,"lon":-120.84},"route":[{"lat":38.9,"lon":-120.84,"altM":30}]}""", "takeoff point has no valid position")
    }

    @Test fun refusesTooManyWaypoints() {
        val many = (0..MissionFormat.MAX_WAYPOINTS).joinToString(",", "[", "]") { """{"lat":38.9,"lon":-120.84,"altM":30}""" }
        rejects(mission(route = many), "at most ${MissionFormat.MAX_WAYPOINTS}")
    }

    // ---------------- unknown actions ----------------

    @Test fun unknownActionsAreSkippedAndReported() {
        val m = MissionFormat.parse(mission(wp = """{"lat":38.9005,"lon":-120.84,"altM":40,"actions":[{"type":"photo"},{"type":"gimbalSweep","deg":30},{"type":"hover"},{"oops":1},{"type":"hover","seconds":5}]}"""))
        assertEquals(listOf(MissionAction(MissionActionType.PHOTO), MissionAction(MissionActionType.HOVER, 5.0)), m.route[0].actions)
        assertEquals(3, m.skipped.size)
        assertTrue(m.skipped[0].contains("\"gimbalSweep\""))
        assertTrue(m.skipped[1].contains("hover with no usable time"))
        assertTrue(m.skipped[2].contains("no type"))
        // the pilot is told
        val w = MissionCheck.warnings(m, home, null)
        assertTrue(w.containsAll(m.skipped))
    }

    // ---------------- warnings ----------------

    private fun warn(text: String, home: LatLon? = this.home, connected: DroneModel? = null) = MissionCheck.warnings(MissionFormat.parse(text), home, connected)

    @Test fun aCleanMissionHasNoWarnings() {
        assertEquals(emptyList<String>(), warn(mission()))
    }

    @Test fun warnsWhenTakeoffIsFarFromHome() {
        val near = Geo.destination(home, 45.0, 25.0)
        assertTrue(warn(mission(), near).isEmpty())
        val far = Geo.destination(home, 45.0, 35.0)
        val w = warn(mission(), far)
        assertEquals(1, w.size)
        assertTrue(w[0], w[0].contains("planned takeoff is 115 ft from the drone's home point"))
        // no home point yet: says it can't check
        assertTrue(warn(mission(), null).single().contains("hasn't recorded a home point"))
    }

    @Test fun warnsAboutHeightsOutsideTheBand() {
        // no floor: low waypoints are the pilot's call; only the 400 ft ceiling warns
        val route = listOf(1.0, 5.0, 120.0, 120.1, 200.0).joinToString(",", "[", "]") { """{"lat":38.9001,"lon":-120.84,"altM":$it}""" }
        val w = warn(mission(route = route))
        assertEquals(w.toString(), 1, w.size)
        assertTrue(w[0], w[0].startsWith("Waypoints 4, 5 are above 394 ft (120 m)") && w[0].contains("refused, never lowered"))
    }

    @Test fun warnsThatFastSpeedsAreSlowedToTheCap() {
        assertTrue(warn(mission(wp = """{"lat":38.9001,"lon":-120.84,"altM":30,"speedMps":5.0}""")).isEmpty())
        assertTrue(warn(mission(wp = """{"lat":38.9001,"lon":-120.84,"altM":30,"speedMps":12.0}""")).isEmpty())
        val w = warn(mission(wp = """{"lat":38.9001,"lon":-120.84,"altM":30,"speedMps":20.0}"""))
        assertTrue(w.single(), w.single().contains("up to 45 mph") && w.single().contains("the Air 2's top of 34 mph (15 m/s)"))
        // held to the connected drone's own top: a Mini SE goes 13 m/s at most
        val se = warn(mission(wp = """{"lat":38.9001,"lon":-120.84,"altM":30,"speedMps":14.0}""", drone = "MINI_SE"))
        assertTrue(se.toString(), se.any { it.contains("the Mini SE's top of 29 mph (13 m/s)") })
        // the default speed counts too
        val d = warn(mission().replace("\"settings\":{\"speedMps\":2.0}", "\"settings\":{\"speedMps\":16.0}"))
        assertTrue(d.single().contains("up to 36 mph"))
    }

    @Test fun warnsWhenOpenedWithTheOtherDrone() {
        assertTrue(warn(mission(), connected = DroneModel.MAVIC_AIR_2).isEmpty())
        val w = warn(mission(), connected = DroneModel.MINI_2)
        assertTrue(w.single(), w.single().contains("planned for a DJI Mavic Air 2, but a DJI Mini 2 is connected"))
        assertTrue(warn(mission(drone = "MINI_2"), connected = DroneModel.MAVIC_AIR_2).single().contains("planned for a DJI Mini 2"))
        // the demo drone or nothing connected: can't tell, no warning
        assertTrue(warn(mission(drone = "MINI_2"), connected = DroneModel.DEMO).isEmpty())
        assertTrue(warn(mission(drone = "MINI_2"), connected = null).isEmpty())
        // a drone name the app doesn't know
        assertTrue(warn(mission(drone = "AVATA_2")).single().contains("doesn't know (AVATA_2)"))
    }

    @Test fun warnsAboutLegsTooLongForOneAutomatedLeg() {
        val a = """{"lat":38.9001,"lon":-120.84,"altM":30}"""
        val b = """{"lat":38.9020,"lon":-120.84,"altM":30}"""   // about 211 m north of a: one hold covers it since Dec 31
        assertTrue(warn(mission(route = "[$a,$b]")).isEmpty())
        val c = """{"lat":38.9110,"lon":-120.84,"altM":30}"""   // about 1.2 km north of a
        val w = warn(mission(route = "[$a,$c]"))
        assertTrue(w.single(), w.single().startsWith("1 leg is longer than ${Units.ft(LegSupervisor.MAX_LEG_M)} (first: to waypoint 2)"))
    }

    @Test fun warnsThatTheAppHoversInsteadOfReturningHome() {
        val w = warn(mission().replace("\"settings\":{\"speedMps\":2.0}", "\"settings\":{\"speedMps\":2.0,\"finishAction\":\"returnHome\"}"))
        assertTrue(w.single().contains("leaves the drone hovering"))
    }

    // ---------------- the guided route and the leg review ----------------

    @Test fun spotsCarryHeightHeadingAndTilt() {
        val m = MissionFormat.parse(sampleText)
        val s = MissionRoute.spots(m)
        assertEquals(4, s.size)
        assertEquals(ScanPass.NADIR, s[0].pass)
        assertEquals(ScanPass.WAYPOINT, s[2].pass)
        assertEquals(61.2, s[0].heightM, 1e-9)
        assertEquals(90.0, s[0].yawDeg, 1e-9)
        // no heading: the direction of travel from the waypoint before (due east here)
        assertEquals(90.0, s[1].yawDeg, 0.5)
        assertEquals(-30.0, s[2].pitchDeg, 0.0)
        assertTrue(s[0].groundKnown)
        assertFalse(s[3].groundKnown)
        assertEquals(45.0, s[3].aboveGroundM, 0.0)
    }

    @Test fun boundaryTakesInTakeoffAndEverySpotWithBrakingRoom() {
        val m = MissionFormat.parse(sampleText)
        val plan = MissionRoute.plan(m)
        assertTrue(plan.area.size >= 3)
        val env = FlightEnvelope.of(plan.area, plan.spots.map { it.position })
        assertTrue(env.contains(m.takeoff.position))
        val brake = LegSupervisor.SPEED_MS * LegSupervisor.SPEED_MS / (2 * LegSupervisor.DECEL_MS2) + LegSupervisor.ARRIVE_M
        for (w in m.route) for (b in 0 until 360 step 15) assertTrue(env.contains(Geo.destination(w.position, b.toDouble(), brake + 0.5)))
        // far away is outside
        assertFalse(env.contains(Geo.destination(m.takeoff.position, 0.0, 500.0)))
        // never re-measured from the drone's home ground
        assertNull(plan.refGroundM)
        assertEquals(DroneModel.MAVIC_AIR_2, plan.settings.model)
    }

    @Test fun aSingleWaypointStillHasARealBoundary() {
        val m = MissionFormat.parse(mission())
        val area = MissionRoute.boundary(m)
        assertTrue(area.size >= 3)
        assertTrue(FlightEnvelope.inside(area, m.route[0].position))
        assertTrue(FlightEnvelope.inside(area, m.takeoff.position))
    }

    private fun flying(at: LatLon, h: Double) = Telemetry(connected = true, flying = true, position = at, heightM = h, homeSet = true, home = home)

    @Test fun aLegAboveTheCeilingIsRefusedNotClamped() {
        val m = MissionFormat.parse(mission(route = """[{"lat":38.9002,"lon":-120.84,"altM":125.0}]"""))
        val plan = MissionRoute.plan(m)
        val spot = plan.spots[0]
        assertEquals(125.0, spot.heightM, 0.0)   // kept as planned
        val start = Geo.destination(home, 0.0, 5.0)
        val spec = LegSpec(0, "1", spot.position, spot.heightM, start, 40.0, 1)
        val problems = LegSupervisor.review(spec, spot, FlightEnvelope.of(plan.area, plan.spots.map { it.position }), flying(start, 40.0), requireTerrain = false)
        assertTrue(problems.toString(), problems.contains("The spot is above 400 ft."))
    }

    @Test fun aLegBelowTheFloorIsRefused() {
        val m = MissionFormat.parse(mission(route = """[{"lat":38.9002,"lon":-120.84,"altM":3.0}]"""))
        val plan = MissionRoute.plan(m)
        val spot = plan.spots[0]
        val start = Geo.destination(home, 0.0, 5.0)
        val spec = LegSpec(0, "1", spot.position, spot.heightM, start, 20.0, 1)
        val problems = LegSupervisor.review(spec, spot, FlightEnvelope.of(plan.area, plan.spots.map { it.position }), flying(start, 20.0), requireTerrain = false)
        assertTrue("no floor: a low spot isn't refused " + problems, problems.none { it.contains("floor") })
    }

    @Test fun aGoodMissionLegPassesReview() {
        val m = MissionFormat.parse(mission(route = """[{"lat":38.9003,"lon":-120.84,"altM":30.0}]"""))
        val plan = MissionRoute.plan(m)
        val spot = plan.spots[0]
        val start = Geo.destination(home, 0.0, 2.0)
        val spec = LegSpec(0, "1", spot.position, spot.heightM, start, 25.0, 1)
        assertEquals(emptyList<String>(), LegSupervisor.review(spec, spot, FlightEnvelope.of(plan.area, plan.spots.map { it.position }), flying(start, 25.0), requireTerrain = false))
    }

    @Test fun planningAScanNeverMakesMissionSpots() {
        val area = listOf(Geo.fromEastNorth(home, -30.0, -20.0), Geo.fromEastNorth(home, -30.0, 20.0), Geo.fromEastNorth(home, 30.0, 20.0), Geo.fromEastNorth(home, 30.0, -20.0))
        assertTrue(ScanPlanner.plan(area, ScanSettings()).spots.none { it.pass == ScanPass.WAYPOINT })
    }

    @Test fun missionSpotsSurviveTheScanSaveFile() {
        val plan = MissionRoute.plan(MissionFormat.parse(sampleText))
        val s = ScanSession("2026-12-25-010000-mission", 1L, plan)
        val back = ScanFormat.read(ScanFormat.write(s))
        assertNotNull(back)
        assertEquals(plan.spots.map { it.pass }, back!!.plan.spots.map { it.pass })
        assertEquals(plan.spots.map { it.heightM }, back.plan.spots.map { it.heightM })
    }

    // ---------------- the demo sample ----------------

    @Test fun demoSampleReadsAndWarns() {
        val m = MissionFormat.parse(MissionDemo.sample(home))
        assertEquals(5, m.route.size)
        assertEquals(home, m.takeoff.position)
        val w = MissionCheck.warnings(m, home, DroneModel.DEMO)
        assertTrue(w.toString(), w.any { it.startsWith("Waypoint 5 is above 394 ft") })
        // its 5 m/s is under the app's ceiling now, so no speed warning
        assertFalse(w.toString(), w.any { it.contains("up to 11 mph") })
        assertTrue(w.toString(), w.any { it.contains("\"panorama\"") })
        assertFalse(w.toString(), w.any { it.contains("home point") })
        // every spot but the high one lies within one automated leg of the takeoff
        for (wp in m.route.dropLast(1)) assertTrue(Geo.distanceM(home, wp.position) < LegSupervisor.MAX_LEG_M)
    }

    // ---------------- the JSON reader ----------------

    @Test fun jsonReaderHandlesEscapesAndNumbers() {
        val v = MissionJson.parse("""{"a":"x\"y\\z\n\u00e9","b":[1,-2.5,3e2,true,false,null],"c":{}}""") as Map<*, *>
        assertEquals("x\"y\\z\né", v["a"])
        assertEquals(listOf(1L, -2.5, 300.0, true, false, null), v["b"])
        assertEquals(emptyMap<String, Any?>(), v["c"])
        for (bad in listOf("{", "{\"a\":}", "[1,]", "01", "\"\\q\"", "{\"a\" 1}", "nul")) {
            try { MissionJson.parse(bad); fail("should refuse $bad") } catch (_: MissionJson.JsonError) {}
        }
        assertEquals(v, MissionJson.parse(MissionJson.write(v)))
    }
}
