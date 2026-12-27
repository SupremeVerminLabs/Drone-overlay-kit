package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app's Dronelink-style additions: mission progress and resume, the library index, parts, POIs and zones, turn-and-shoot
 * spots and the low-battery return home countdown. Fake time; nothing here talks to a drone.
 */
class DronelinkFeaturesTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)

    private fun wp(i: Int, p: LatLon, alt: Double, extra: Map<String, Any?> = emptyMap(), actions: List<Map<String, Any?>> = listOf(mapOf("type" to "photo"))) =
        linkedMapOf<String, Any?>("index" to i, "lat" to p.lat, "lon" to p.lon, "altM" to alt, "speedMps" to 2.0, "headingDeg" to null,
            "gimbalPitchDeg" to -90.0, "actions" to actions) + extra

    private fun file(route: List<Map<String, Any?>>, extra: Map<String, Any?> = emptyMap()): String = MissionJson.write(linkedMapOf<String, Any?>(
        "format" to "dronesurvey-mission", "version" to 1, "name" to "Test", "drone" to "MAVIC_AIR_2",
        "takeoff" to mapOf("lat" to home.lat, "lon" to home.lon, "groundM" to 800.0),
        "settings" to mapOf("speedMps" to 2.0), "route" to route) + extra)

    // ---------------- parts, POIs, zones, gimbal ----------------

    @Test fun readsPoisZonesPartsAndGimbalAndWritesThemBack() {
        val route = listOf(
            wp(0, at(0.0, 20.0), 30.0, mapOf("part" to 0, "poiId" to "poi-1")),
            wp(1, at(0.0, 40.0), 30.0, mapOf("part" to 0), listOf(mapOf("type" to "gimbal", "pitchDeg" to -30.0), mapOf("type" to "photo"))),
            wp(2, at(20.0, 40.0), 30.0, mapOf("part" to 1, "pano" to mapOf("group" to "pano-1", "shot" to 1, "of" to 5))),
        )
        val text = file(route, mapOf(
            "pois" to listOf(mapOf("id" to "poi-1", "name" to "Adit", "lat" to at(10.0, 10.0).lat, "lon" to at(10.0, 10.0).lon, "groundM" to 805.0, "heightM" to 2.0)),
            "zones" to listOf(
                mapOf("id" to "zone-1", "name" to "Houses", "kind" to "noFly", "shape" to "circle", "center" to mapOf("lat" to home.lat, "lon" to home.lon), "radiusM" to 30.0, "floorM" to null, "ceilingM" to null),
                mapOf("id" to "zone-2", "name" to "Field", "kind" to "keepIn", "shape" to "polygon", "polygon" to listOf(at(0.0, 0.0), at(50.0, 0.0), at(50.0, 50.0)).map { mapOf("lat" to it.lat, "lon" to it.lon) }),
            ),
            "parts" to listOf(mapOf("index" to 0, "name" to "Part 1", "from" to 0, "to" to 1, "estimate" to mapOf("distanceM" to 40.0, "flightTimeS" to 60.0, "photos" to 2)),
                mapOf("index" to 1, "name" to "Part 2", "from" to 2, "to" to 2)),
        ))
        val m = MissionFormat.parse(text)
        assertEquals(emptyList<String>(), m.skipped)
        assertEquals("Adit", m.pois.single().name)
        assertEquals(2, m.zones.size)
        assertTrue(m.zones[0].circle && m.zones[0].ring().size == 48)
        assertTrue(m.zones[0].mapLabel.startsWith("Planning zone"))
        assertEquals(ZoneKind.KEEP_IN, m.zones[1].kind)
        assertEquals(2, m.parts.size)
        assertEquals(1, m.partOf(2).index)
        assertEquals("Part 2 of 2 · spots 3–3", m.partWords(m.partOf(2)))
        assertTrue(m.partTimeS(m.parts[0]) > 0)
        assertEquals("Faces Adit", MissionPois.facing(m, 0))
        assertEquals(-30.0, m.route[1].actions.first().pitchDeg!!, 0.0)
        assertEquals("tilt the camera to -30°, take a photo", m.route[1].actionsLabel)
        assertEquals(MissionPano("pano-1", 1, 5), m.route[2].pano)
        // AR pin height: POI ground 805 - takeoff ground 800 + aim 2 = 7 m above takeoff
        val pins = MissionPois.arPins(m)
        assertEquals(m.zones.size + m.pois.size, pins.size)
        val pin = pins.first()
        assertFalse(pins.last().heightKnown)
        assertEquals(7.0, pin.heightAboveHomeM, 1e-9)
        assertTrue(pin.heightKnown)
        // the app's rewrite keeps every addition
        val again = MissionFormat.parse(MissionFormat.write(m))
        assertEquals(m.pois, again.pois); assertEquals(m.zones, again.zones); assertEquals(m.parts, again.parts)
        assertEquals(m.route.map { Triple(it.poiId, it.part, it.pano) }, again.route.map { Triple(it.poiId, it.part, it.pano) })
        assertEquals(m.route[1].actions, again.route[1].actions)
    }

    @Test fun badPartsFallBackToOnePartAndBadZonesAreLeftOut() {
        val route = (0 until 4).map { wp(it, at(0.0, 20.0 + it * 10), 30.0) }
        val gap = MissionFormat.parse(file(route, mapOf("parts" to listOf(mapOf("from" to 0, "to" to 1), mapOf("from" to 3, "to" to 3)))))
        assertTrue(gap.parts.isEmpty())
        assertEquals(1, gap.partsOrWhole.size)
        assertEquals("One part · 4 spots", gap.partWords(gap.partOf(3)))
        assertTrue(gap.skipped.any { it.contains("one part") })
        val zones = MissionFormat.parse(file(route, mapOf("zones" to listOf(mapOf("name" to "x", "kind" to "noFly", "shape" to "polygon", "polygon" to emptyList<Any>())))))
        assertTrue(zones.zones.isEmpty())
        assertTrue(zones.skipped.any { it.contains("fewer than 3") })
        val tilt = MissionFormat.parse(file(listOf(wp(0, at(0.0, 20.0), 30.0, actions = listOf(mapOf("type" to "gimbal", "pitchDeg" to 20.0))))))
        assertTrue(tilt.route[0].actions.isEmpty())
        assertTrue(tilt.skipped.single().contains("camera tilt"))
    }

    @Test fun demoSampleCarriesTheAdditionsWithoutNewWarnings() {
        val m = MissionFormat.parse(MissionDemo.sample(home))
        assertEquals(5, m.route.size)
        assertEquals(2, m.parts.size)
        assertTrue(m.pois.isNotEmpty() && m.zones.isNotEmpty())
        assertEquals(1, m.skipped.size)   // only the panorama action it has always had
    }

    // ---------------- progress ----------------

    @Test fun progressWordsAndResume() {
        val first37 = (0 until 37).toSet()
        assertEquals("Done: spots 1–37 of 120", MissionProgressBook.doneWords(first37, 120))
        assertEquals(37, MissionProgressBook.resumeIndex(first37, 120))
        assertEquals("Done: spot 5 of 9", MissionProgressBook.doneWords(setOf(4), 9))
        // started from spot 50 and flew to 60: carry on at 61
        val split = first37 + (49..59)
        assertEquals("Done: spots 1–37, 50–60 of 120", MissionProgressBook.doneWords(split, 120))
        assertEquals(60, MissionProgressBook.resumeIndex(split, 120))
        // the last spot done but earlier ones not: back to the first left
        assertEquals(2, MissionProgressBook.resumeIndex(setOf(0, 1, 9), 10))
        assertNull(MissionProgressBook.resumeIndex(emptySet(), 10))
        assertNull(MissionProgressBook.resumeIndex((0 until 10).toSet(), 10))
        assertNull(MissionProgressBook.doneWords(emptySet(), 10))
        assertTrue(MissionProgressBook.doneWords(setOf(0, 2, 4, 6, 8), 10)!!.contains("and 2 more"))
    }

    @Test fun progressKeyedByFileAndNameAndSurvivesEncoding() {
        val sha = MissionProgressBook.sha256("mission text".toByteArray())
        assertEquals(64, sha.length)
        val k = MissionProgressBook.key(sha, "Bottle Hill, north")
        assertTrue(k != MissionProgressBook.key(sha, "Other"))
        val p = MissionProgressBook.merge(MissionProgress(k, "Bottle Hill, north", 120), (0 until 37).associateWith { 1000L + it }, 5000L)
        val back = MissionProgressBook.decode(MissionProgressBook.encode(p))!!
        assertEquals(p, back)
        assertEquals("Done: spots 1–37 of 120", back.words)
        assertEquals(37, back.resumeIndex)
        // marking a spot again keeps its first time; spots outside the route are ignored
        val same = MissionProgressBook.merge(back, mapOf(0 to 9999L, 500 to 1L), 6000L)
        assertEquals(back, same)
        assertNull(MissionProgressBook.decode("not a progress file"))
        assertTrue(MissionProgressBook.fileName(k).matches(Regex("[0-9a-f]{32}\\.progress")))
    }

    // ---------------- library ----------------

    private fun entry(sha: String, ms: Long, saved: Boolean = false) =
        LibraryEntry(MissionLibraryIndex.newId(sha, ms), "Mission $sha", "$sha.dsmission", MissionSource.FILE, ms, 2048, "MAVIC_AIR_2", 12, sha, saved)

    @Test fun libraryKeepsSavedAndTheNewestRecent() {
        var list = emptyList<LibraryEntry>()
        val dropped = ArrayList<LibraryEntry>()
        list = MissionLibraryIndex.add(list, entry("aaaaaaaaaaaaaaaa00", 1, saved = true)).first
        for (i in 0 until 20) { val (l, d) = MissionLibraryIndex.add(list, entry("b%016d".format(i), 10L + i)); list = l; dropped += d }
        assertEquals(1 + MissionLibraryIndex.MAX_RECENT, list.size)
        assertEquals(20 - MissionLibraryIndex.MAX_RECENT, dropped.size)
        assertTrue(list.any { it.saved })
        // the same file again moves to the top, keeping its name and saved mark, with the new source and checked flag
        val renamed = MissionLibraryIndex.rename(list, list.first { it.saved }.id, "  My\tfavourite  ")
        assertEquals("My favourite", renamed.first { it.saved }.name)
        val again = MissionLibraryIndex.add(renamed, entry("aaaaaaaaaaaaaaaa00", 99).copy(source = MissionSource.PLANNER, checked = true)).first
        val top = again.first()
        assertEquals("My favourite", top.name); assertTrue(top.saved); assertEquals(99L, top.receivedMs)
        assertEquals("Received from planner · checked", top.sourceWords)
        assertEquals(again, MissionLibraryIndex.decode(MissionLibraryIndex.encode(again)))
        assertTrue(MissionLibraryIndex.sorted(again).first().saved)
        assertFalse(MissionLibraryIndex.validId("../evil"))
        assertTrue(MissionLibraryIndex.details(top).contains("Air 2 · 12 spots"))
    }

    // ---------------- turn-and-shoot spots ----------------

    private val flyingT = Telemetry(
        connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
        flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90,
    )
    private val env = FlightEnvelope(listOf(at(-50.0, -50.0), at(50.0, -50.0), at(50.0, 50.0), at(-50.0, 50.0)), 0.0)
    private fun spot(i: Int, p: LatLon, h: Double, yaw: Double) = ScanSpot(i, ScanPass.WAYPOINT, 0, p, h, h, yaw, -10.0, true)

    @Test fun turnSpotIsATurnInPlaceOnlyWhenTheDroneIsOverIt() {
        val a = spot(0, home, 30.0, 0.0)
        val b = spot(1, Geo.destination(home, 90.0, 0.3), 30.2, 90.0)
        assertTrue(MissionExtras.isTurnSpot(a, b))
        assertFalse(MissionExtras.isTurnSpot(a, spot(1, Geo.destination(home, 90.0, 1.0), 30.0, 90.0)))
        assertFalse(MissionExtras.isTurnSpot(a, spot(1, home, 31.0, 90.0)))
        val turn = LegSupervisor.specFor(b, a, home, 30.0, 1)
        assertEquals(90.0, turn.turnToYawDeg!!, 1e-9)
        // the drone 10 m away: an ordinary leg that flies to the spot first
        assertNull(LegSupervisor.specFor(b, a, Geo.destination(home, 270.0, 10.0), 30.0, 1).turnToYawDeg)
        // an ordinary spot is never a turn
        assertNull(LegSupervisor.specFor(spot(1, Geo.destination(home, 0.0, 20.0), 30.0, 90.0), a, home, 30.0, 1).turnToYawDeg)
    }

    @Test fun turnInPlaceIsReviewedAndOnlyTurns() {
        val a = spot(0, home, 30.0, 0.0)
        val b = spot(1, home, 30.0, 90.0)
        val spec = LegSupervisor.specFor(b, a, home, 30.0, 1)
        assertEquals(emptyList<String>(), LegSupervisor.review(spec, b, env, flyingT, requireTerrain = false))
        // already facing: nothing to do
        assertTrue(LegSupervisor.review(spec, b, env, flyingT.copy(aircraftYawDeg = 89.0), requireTerrain = false).any { it.contains("Already facing") })
        // still every other check: outside the boundary, floor, no heading
        assertTrue(LegSupervisor.review(spec, b, FlightEnvelope(listOf(at(100.0, 100.0), at(120.0, 100.0), at(120.0, 120.0)), 0.0), flyingT, false).any { it.contains("boundary") })
        assertTrue(LegSupervisor.review(spec.copy(targetHeightM = 3.0), b, env, flyingT, false).any { it.contains("floor") })
        assertTrue(LegSupervisor.review(spec, b, env, flyingT.copy(aircraftYawDeg = null), false).any { it.contains("heading") })
        val s = LegSupervisor.step(spec, flyingT, 0, 0, LegSupervisor.Progress())
        assertNull(s.fault)
        assertTrue(s.command.yawDegS > 0)
        assertEquals(0.0, s.command.forwardMs, 0.0); assertEquals(0.0, s.command.rightMs, 0.0); assertEquals(0.0, s.command.upMs, 0.0)
        assertTrue(s.command.yawDegS <= LegSupervisor.TURN_DEG_S)
        assertTrue(LegSupervisor.step(spec, flyingT.copy(aircraftYawDeg = 88.5), 0, 0, LegSupervisor.Progress()).arrive)
        // drifting off the spot or not turning cancels it
        assertNotNull(LegSupervisor.step(spec, flyingT.copy(position = Geo.destination(home, 0.0, 6.0)), 0, 0, LegSupervisor.Progress()).fault)
        val p = LegSupervisor.Progress()
        assertNull(LegSupervisor.step(spec, flyingT, 0, 0, p).fault)
        assertNotNull("not turning for 6 s", LegSupervisor.step(spec, flyingT, 6_500, 0, p).fault)
    }

    @Test fun turnInPlaceGoesThroughTheWholeGuardOnTheDemoDrone() {
        val sim = DemoSim(home)
        sim.holdHere()
        repeat(5) { sim.step(0.1) }
        val t0 = sim.telemetry()
        val here = t0.position!!
        val yaw0 = t0.aircraftYawDeg!!
        val prev = spot(2, here, t0.heightM!!, yaw0)
        val shot = spot(3, here, t0.heightM!!, Geo.norm360(yaw0 + 120.0))
        val spec = LegSupervisor.specFor(shot, prev, here, t0.heightM!!, 4)
        assertTrue(spec.turnInPlace)
        val box = FlightEnvelope(listOf(Geo.fromEastNorth(here, -40.0, -40.0), Geo.fromEastNorth(here, 40.0, -40.0), Geo.fromEastNorth(here, 40.0, 40.0), Geo.fromEastNorth(here, -40.0, 40.0)), 0.0)
        fun inp(done: Set<Int> = emptySet(), touch: Boolean = false) = StickInput(sim.telemetry().copy(batteryPct = 90), pilot = PilotInput(StickPositions.CENTRE),
            failSafe = FailSafe.HOVER, planRevision = 4, spot = shot, envelope = box, spotsDone = done, edges = PilotEdges(stickMoved = touch))
        val g = AutoStickGuard().apply { turnOn() }
        assertNull(g.arm(0, inp()))
        assertNull(g.start(Motion.Leg(spec), 0, inp()))
        // the 5-second warning, and the preview is the turn only
        assertEquals(Authority.WARN, g.auth)
        val pv = g.preview()!!
        assertTrue(pv.yawDegS > 0 && pv.forwardMs == 0.0 && pv.upMs == 0.0)
        var now = 0L; var vsOn = false
        while (now < 60_000 && g.auth != Authority.ARRIVED && !g.auth.latched) {
            val o = g.tick(inp(), now)
            if (now < 4_900) assertNull("nothing sent during the warning", o.send)
            if (o.virtualSticks && !vsOn) { assertNull(sim.setVirtualSticks(true)); vsOn = true; g.enableVerified(now) }
            else if (!o.virtualSticks && vsOn) { sim.setVirtualSticks(false); vsOn = false; g.offVerified(now) }
            o.send?.let { assertEquals(0.0, it.forwardMs, 0.0); assertEquals(0.0, it.rightMs, 0.0); if (vsOn) { assertNull(sim.sendSticks(it)); g.sendAcked() } }
            sim.step(0.1); now += 100
        }
        assertEquals(g.reason ?: "", Authority.ARRIVED, g.auth)
        val end = sim.telemetry()
        assertEquals(0.0, Geo.norm180(end.aircraftYawDeg!! - shot.yawDeg), LegSupervisor.TURN_DONE_DEG + 1.0)
        assertTrue("stayed on the spot", Geo.distanceM(end.position!!, here) < 0.5)
        g.tick(inp(setOf(3)), now + 100)
        assertEquals(Authority.CAPTURED, g.auth)
    }

    @Test fun stickTouchStopsATurnInPlace() {
        val sim = DemoSim(home)
        sim.holdHere(); repeat(5) { sim.step(0.1) }
        val t0 = sim.telemetry()
        val here = t0.position!!
        val prev = spot(0, here, t0.heightM!!, t0.aircraftYawDeg!!)
        val shot = spot(1, here, t0.heightM!!, Geo.norm360(t0.aircraftYawDeg!! + 170.0))
        val spec = LegSupervisor.specFor(shot, prev, here, t0.heightM!!, 1)
        val box = FlightEnvelope(listOf(Geo.fromEastNorth(here, -40.0, -40.0), Geo.fromEastNorth(here, 40.0, -40.0), Geo.fromEastNorth(here, 40.0, 40.0)), 20.0)
        fun inp(touch: Boolean = false) = StickInput(sim.telemetry().copy(batteryPct = 90), pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER,
            planRevision = 1, spot = shot, envelope = box, edges = PilotEdges(stickMoved = touch))
        val g = AutoStickGuard().apply { turnOn() }
        assertNull(g.arm(0, inp()))
        assertNull(g.start(Motion.Leg(spec), 0, inp()))
        (0L..4_900L step 100).forEach { g.tick(inp(), it) }
        g.tick(inp(), 5_000); g.enableVerified(5_100)
        g.tick(inp(), 5_200); g.sendAcked(); g.tick(inp(), 5_300); g.sendAcked(); g.tick(inp(), 5_400)
        assertEquals(Authority.TRACK, g.auth)
        g.tick(inp(touch = true), 5_500)
        assertTrue(g.auth.latched || g.auth == Authority.CANCELING || g.auth == Authority.LOCKED)
        assertNull(g.tick(inp(), 5_600).send?.takeIf { it.yawDegS != 0.0 })
    }

    // ---------------- low battery ----------------

    @Test fun lowBatteryCountdownThenReturnHomeOnTheDemoDrone() {
        val sim = DemoSim(home)
        assertNull(LowBattery.alert(sim.telemetry()))
        assertNull(sim.startLowBattery())
        val a = LowBattery.alert(sim.telemetry())!!
        assertEquals(LowBatteryAlert.Kind.COUNTDOWN, a.kind)
        assertEquals(10, a.seconds)
        assertFalse(a.canCancel)
        assertTrue(a.title.contains("in 10 s"))
        assertEquals("Low battery. The drone will return home in 10 seconds.", LowBattery.speech(null, a))
        assertNull(LowBattery.speech(a, a.copy(seconds = 9)))
        repeat(105) { sim.step(0.1) }
        val r = LowBattery.alert(sim.telemetry())!!
        assertEquals(LowBatteryAlert.Kind.RETURNING, r.kind)
        assertTrue(r.canCancel)
        assertEquals("Low battery. Returning home.", LowBattery.speech(a, r))
        // Stop return home (the existing command) ends the alert; the drone hovers
        assertNull(sim.perform(FlightAction.CANCEL_RETURN_HOME))
        assertNull(LowBattery.alert(sim.telemetry()))
        // the low battery also stops automated sticks, as before
        assertTrue(sim.telemetry().batteryPct!! <= AutoStickGuard.STOP_BATTERY)
        assertNotNull(DemoSim(home, startFlying = false).startLowBattery())
    }

    // ---------------- takeoff check from a start spot ----------------

    @Test fun takeoffCheckUsesTheStartSpot() {
        val route = (0 until 5).map { wp(it, at(0.0, 20.0 + 20 * it), 30.0 + it) }
        val m = MissionFormat.parse(file(route))
        val t = flyingT.copy(position = at(0.0, 80.0), heightM = 33.0)
        assertTrue(TakeoffCheck.firstSpot(m, 0.0, t, startIndex = 3)!!.within)
        assertFalse(TakeoffCheck.firstSpot(m, 0.0, t)!!.within)
        val shift = TakeoffShift(TakeoffRef.HOME, at(100.0, 0.0), 100.0, 0.0)
        val st = TakeoffCheck.decide(TakeoffChoice.FLY_TO_FIRST, shift)
        assertTrue(TakeoffCheck.block(shift, st, startIndex = 3)!!.contains("spot 4"))
        val held = TakeoffCheck.update(TakeoffCheck.update(st, m, shift, t, 0, startIndex = 3), m, shift, t, 2_500, startIndex = 3)
        assertTrue(held.confirmed)
    }
}
