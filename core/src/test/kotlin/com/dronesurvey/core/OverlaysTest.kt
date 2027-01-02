package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlaysTest {
    private val here = LatLon(34.0, -118.0)

    @Test fun declutterHidesAllAndRestoreBringsBackExactlyTheSameSet() {
        // every set that could have been on, in both views
        val all = OverlaySwitch.entries
        for (bits in 1 until (1 shl all.size) step 37) {
            val on = all.filterIndexed { i, _ -> bits shr i and 1 == 1 }.toSet()
            val d = OverlaySet(on).declutter()
            assertTrue(d.on.isEmpty() && d.decluttered)
            assertEquals(OverlaySet(on), d.restore())
            assertEquals("a second press mustn't forget the set", on, d.declutter().restore().on)
            assertEquals("a switch used meanwhile mustn't change what comes back", OverlaySet(on), d.toggle(all[3]).toggle(all[5]).restore())
        }
        val none = OverlaySet(emptySet())
        assertFalse("nothing to hide, so nothing to restore", none.declutter().decluttered)
        assertSame(none, none.restore())
    }

    @Test fun eachSwitchIsItsOwnInEachView() {
        val s = OverlaySet(OverlaySwitch.entries.toSet()).toggle(OverlaySwitch.CAM_AIRPORTS)
        assertEquals(setOf(OverlaySwitch.CAM_AIRPORTS), OverlaySwitch.entries.toSet() - s.on)
        assertEquals(OverlaySwitch.entries.toSet(), s.toggle(OverlaySwitch.CAM_AIRPORTS).on)
        assertNull(OverlaySwitch.of("POWER_LINES"))
    }

    private fun pin(id: String, x: Double, y: Double, m: Double, u: Urgency = Urgency.CALM) =
        PlacedPin(ArPin(id, id, Geo.fromEastNorth(here, m, 0.0), 0.0, true, null, urgency = u), ScreenPoint(x, y, m, true))

    @Test fun twoLabelsNearTheReticleByUrgencyThenPickThenDistance() {
        val close = pin("close", 0.5, 0.5, 100.0); val mid = pin("mid", 0.52, 0.5, 200.0); val picked = pin("picked", 0.5, 0.55, 900.0)
        val urgent = pin("urgent", 0.55, 0.5, 1_500.0, Urgency.DANGER); val side = pin("side", 0.95, 0.5, 2_000.0)
        val all = listOf(close, mid, picked, urgent, side)
        val p = ArDeclutter.plan(all, picked.pin.position, 16.0 / 9)
        assertEquals(listOf("urgent", "picked", "side"), p.labelled.map { it.pin.id })
        assertEquals(setOf("close", "mid"), p.clustered.map { it.pin.id }.toSet())
        assertEquals("+2 more here", p.note)
        val three = ArDeclutter.plan(List(3) { pin("d$it", 0.5, 0.5, 100.0 + it, Urgency.DANGER) }, null, 1.0)
        assertEquals("+1 more here, 1 close", three.note)
        assertNull(ArDeclutter.plan(listOf(close, side), null, 1.0).note)
    }

    @Test fun anAircraftBehindTheCameraIsCountedNotDrawnOrDropped() {
        val pose = CameraPose(here, 50.0, 0.0, 0.0)
        val fov = CameraFov.of(DroneModel.MINI_2, CameraMode.VIDEO)
        val rid = listOf(RidDrone("front", pos = Geo.fromEastNorth(here, 0.0, 300.0), lastMs = 1_000), RidDrone("back", pos = Geo.fromEastNorth(here, 0.0, -300.0), lastMs = 1_000))
        val pins = AirTraffic.pins(AirTraffic.contacts(emptyList(), null, rid, here, 50.0, null, 1_000))
        assertEquals(listOf("traffic:rid:front"), ArPins.place(pose, fov, pins).map { it.pin.id })
        assertEquals(1, ArPins.behind(pose, fov, pins))
    }

    @Test fun theFourKindsOfAirspaceKeepTheirOwnProviderAndAge() {
        val now = 10 * 60 * 60_000L
        val grid = Saved<Airspace>(Airspace.Grid(200, "Somewhere (XXX)", "D", true), here, now - 5 * 60_000)
        val c = AirspaceKinds.controlled(grid, here, now); val t = AirspaceKinds.temporary(null, here, now)
        assertEquals("FAA facility map, checked 5 min ago", c.from); assertTrue(c.says.startsWith("Controlled airspace"))
        assertEquals("FAA TFR map, not checked yet", t.from); assertTrue(t.says.startsWith("Unknown"))
        assertTrue(AirspaceKinds.REGULATORY.says.startsWith("Not checked"))
        assertTrue(AirspaceKinds.dji(FlyZoneView(), here, now).says.startsWith("Unknown"))
        assertTrue(AirspaceKinds.dji(FlyZoneView(supported = true), here, now).says.startsWith("Unknown"))
        val none = AirspaceKinds.dji(FlyZoneView(supported = true, loadedMs = now - 3 * 60_000, database = "Up to date"), here, now)
        assertTrue(none.says, "isn't permission" in none.says); assertEquals("DJI fly-zone database (up to date), read 3 min ago", none.from)
        val inside = AirspaceKinds.dji(FlyZoneView(supported = true, loadedMs = now, zones = listOf(FlyZone(1, "Field", ZoneCategory.RESTRICTED, center = here, radiusM = 500.0))), here, now)
        assertTrue(inside.says, inside.says.startsWith("Inside a DJI zone: Field"))
    }
}
