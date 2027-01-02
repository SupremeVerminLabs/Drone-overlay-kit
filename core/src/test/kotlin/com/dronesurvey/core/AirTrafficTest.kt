package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AirTrafficTest {
    private val here = LatLon(34.0, -118.0)
    private val now = 1_000_000L
    private fun plane(hex: String, eastM: Double, altFt: Int?, track: Double? = null) =
        Plane(hex, "N$hex", Geo.fromEastNorth(here, eastM, 0.0), altFt, false, 120.0, track, 1.0)

    @Test fun airSenseOnlyPlaneIsAddedRoughlyAndAMatchedOneIsNotDrawnTwice() {
        val online = listOf(plane("abc123", 3_000.0, 1_500))
        val a = AirSense(3, listOf(AirSensePlane("ABC123", 3, "EAST", 3_000, 270f), AirSensePlane("def456", 2, "NORTH", 1_000, 90f)), now)
        val all = AirTraffic.planes(online, a, here, now)
        assertEquals(2, all.size)
        val rough = all.single { it.approx }
        assertEquals("def456", rough.hex)
        assertEquals(1_000.0, Geo.distanceM(here, rough.pos), 5.0)
        assertEquals(0.0, Geo.norm180(Geo.bearingDeg(here, rough.pos)), 1.0)
        // an old AirSense report adds nothing
        assertEquals(1, AirTraffic.planes(online, a.copy(atMs = now - 20_000), here, now).size)
    }

    @Test fun planeColourHeightAndClosing() {
        // home ground 100 m; drone 50 m up = 492 ft above sea level; plane 1,000 ft above sea level, 1.5 km east, flying west at us
        val c = AirTraffic.contacts(listOf(plane("a1", 1_500.0, 1_000, track = 270.0)), null, emptyList(), here, 50.0, 100.0, now).single()
        assertEquals(AirTraffic.DANGER, c.colorHex)
        assertTrue(c.detail, c.detail.startsWith("507 ft above"))
        assertTrue(c.detail, "heading this way" in c.detail)
        assertEquals(1_000 * 0.3048 - 100.0, c.heightAboveHomeM, 0.01)
        assertTrue(c.heightKnown)
        // far and high: calm; unknown home ground: height not known, pin level with the drone
        val far = AirTraffic.contacts(listOf(plane("a2", 6_000.0, 9_000)), null, emptyList(), here, 50.0, null, now).single()
        assertEquals(AirTraffic.CAUTION, far.colorHex)   // with no home ground every plane counts as low
        assertFalse(far.heightKnown)
        assertEquals(50.0, far.heightAboveHomeM, 0.01)
    }

    @Test fun airSenseLevelSetsColour() {
        val a = AirSense(1, listOf(AirSensePlane("a3", 1, "EAST", 15_000, 0f)), now)
        val c = AirTraffic.contacts(listOf(plane("A3", 15_000.0, 10_000)), a, emptyList(), here, 50.0, 100.0, now).single()
        assertEquals(AirTraffic.CAUTION, c.colorHex)
    }

    @Test fun remoteIdDroneHeardTwiceIsOneContactAndOursIsLeftOut() {
        val p = Geo.fromEastNorth(here, 100.0, 0.0)
        val bt = RidDrone("aa:bb", id = "SN1", pos = p, heightM = 80.0, lastMs = now - 2_000)
        val wifi = RidDrone("11:22", id = "SN1", pos = null, lastMs = now - 1_000, via = "Wi-Fi")
        val ours = RidDrone("cc:dd", id = "MINE", pos = here, heightM = 50.0, lastMs = now)
        val list = AirTraffic.contacts(emptyList(), null, listOf(bt, wifi, ours), here, 50.0, null, now)
        assertEquals(1, list.size)
        val c = list.single()
        assertTrue(c.drone)
        assertEquals(AirTraffic.DANGER, c.colorHex)
        // its own height is from its own take-off: said as that, never set against ours
        assertTrue(c.detail, c.detail.startsWith("262 ft up by its own reading"))
        assertFalse(c.heightKnown)
        assertEquals(80.0, c.heightAboveHomeM, 0.01)
        val pin = AirTraffic.pins(list).single()
        assertTrue(AirTraffic.isTrafficPin(pin) && AirTraffic.isDronePin(pin))
        assertEquals(c.detail, pin.detail)
    }

    @Test fun demoPlaneCirclesAndIsInTheAir() {
        val a = AirTraffic.demoPlane(here, 100.0, 0L)
        val b = AirTraffic.demoPlane(here, 100.0, 45_000L)
        assertFalse(a.onGround)
        assertTrue(Geo.distanceM(a.pos, b.pos) > 1_000)
        assertEquals((100 * 3.28084 + 1_500).toInt(), a.altFt)
    }

    @Test fun wifiAwareServiceInfoIsReadLikeABluetoothPack() {
        // NAN service info is the counter and message pack, the Bluetooth advert without its application code
        val pos = Geo.fromEastNorth(here, 200.0, 0.0)
        val info = RemoteId.encode("SN-NAN", pos, 60.0, null, 5.0, 90.0, null, 7).copyOfRange(1, 5 + 3 * RemoteId.MSG)
        val t = RidTracker(); t.onNan("nan-1", info, now)
        val d = t.drones(now).single()
        assertEquals("SN-NAN", d.id)
        assertEquals("Wi-Fi Aware", d.via)
        assertEquals(200.0, Geo.distanceM(here, d.pos!!), 1.0)
    }

    private fun contacts(vararg p: Plane, sense: AirSense? = null, rid: List<RidDrone> = emptyList(), ground: Double? = 100.0) =
        AirTraffic.contacts(p.toList(), sense, rid, here, 50.0, ground, now)

    @Test fun freshThenFadingThenNoLongerPlaced() {
        fun at(age: Long?) = contacts(plane("a1", 3_000.0, 1_000).copy(atMs = age?.let { now - it })).single()
        val fresh = at(4_000)
        assertFalse(fresh.stale); assertEquals(1f, fresh.opacity); assertTrue(fresh.detail, fresh.detail.endsWith("ADS-B, 4 s old"))
        val old = at(35_000)
        assertTrue(old.stale); assertTrue("${old.opacity}", old.opacity in 0.3f..0.7f); assertTrue(old.detail, old.detail.endsWith("35 s old"))
        // past its limit it is still a report, with its age, but has no mark any more
        val gone = at(50_000)
        assertEquals(0f, gone.opacity); assertTrue(AirTraffic.pins(listOf(gone)).isEmpty())
        val unknown = at(null)
        assertTrue(unknown.stale); assertTrue(unknown.opacity < 1f); assertTrue(unknown.detail, unknown.detail.endsWith("age unknown"))
    }

    @Test fun theFeedsOwnDelayCountsInAPlanesAge() {
        val saved = Saved(listOf(plane("a1", 3_000.0, 1_000).copy(ageSec = 6.0)), here, now - 10_000)
        assertEquals(now - 16_000, Traffic.online(saved, now).single().atMs)
        assertTrue(Traffic.online(saved, now + 60_000).isEmpty())
        assertTrue(Traffic.online(null, now).isEmpty())
    }

    @Test fun onlyAGpsHeightIsSetAgainstOurs() {
        val body = { extra: String -> """{"ac":[{"hex":"a1","lat":34.0,"lon":-117.98,"seen_pos":1$extra}]}""" }
        fun one(extra: String) = contacts(Traffic.parse(body(extra))!!.single())
            .single()
        val gps = one(""","alt_geom":1000,"alt_baro":900""")
        assertTrue(gps.heightKnown); assertEquals(HeightRef.GPS, gps.heightRef)
        for ((extra, ref, words) in listOf(
            Triple(""","alt_baro":900""", HeightRef.PRESSURE, "pressure height 900 ft"),
            Triple(""","alt_geom":1000,"alt_baro":4000""", HeightRef.CONFLICT, "its height reports disagree"),
            Triple("", HeightRef.NONE, "height unknown"))) {
            val c = one(extra)
            assertEquals(ref, c.heightRef); assertFalse(c.heightKnown)
            assertTrue(c.detail, c.detail.startsWith(words)); assertFalse(c.detail, "above" in c.detail)
            assertEquals("the mark sits level with our drone", 50.0, c.heightAboveHomeM, 0.01)
            // an unknown height never makes it less urgent
            assertTrue(c.urgency >= Urgency.CAUTION)
        }
    }

    @Test fun aKindOnlyWhenTheSourceSaysSo() {
        fun kind(category: String?) = contacts(plane("a1", 3_000.0, 1_000).copy(category = category)).single()
        assertEquals(ContactKind.PLANE, kind("A1").kind)
        assertEquals(ContactKind.HELICOPTER, kind("A7").kind)
        assertEquals("Helicopter Na1", kind("A7").name)
        for (c in listOf(null, "A0", "B2", "C1")) { assertEquals(ContactKind.UNKNOWN, kind(c).kind); assertEquals("Aircraft Na1", kind(c).name) }
        assertEquals("A7", Traffic.parse("""{"ac":[{"hex":"a1","lat":34.0,"lon":-118.0,"category":"A7"}]}""")!!.single().category)
        assertEquals(ContactKind.UNKNOWN, AirTraffic.kind(RidDrone("k", uaType = 9)))
        assertEquals(ContactKind.DRONE, AirTraffic.kind(RidDrone("k")))
    }

    @Test fun directionOnlyHasNoPlaceAndNoDistance() {
        val a = AirSense(3, listOf(AirSensePlane("def456", 3, "EAST", null, null), AirSensePlane(null, null, null, null, null)), now - 2_000)
        val c = contacts(sense = a).single()
        assertTrue(c.bearingOnly); assertEquals(null, c.distanceM); assertEquals(90.0, c.bearingDeg, 0.01)
        assertEquals(Urgency.DANGER, c.urgency)
        assertTrue(c.detail, c.detail.startsWith("direction only"))
        val pin = AirTraffic.pins(listOf(c)).single()
        assertFalse(pin.rangeKnown); assertEquals(90.0, Geo.bearingDeg(here, pin.position), 0.5)
        // the feed has the same aircraft with a place: one contact, the one with the place
        assertEquals(listOf(false), contacts(plane("def456", 3_000.0, 1_000), sense = a).map { it.bearingOnly })
    }

    @Test fun remoteIdAloneIsADroneWithItsOwnPositionsAge() {
        val d = RidDrone("aa", id = "SN1", pos = Geo.fromEastNorth(here, 400.0, 0.0), lastMs = now, posMs = now - 30_000)
        val c = contacts(rid = listOf(d)).single()
        assertEquals("Remote ID", c.source); assertEquals(ContactKind.DRONE, c.kind); assertEquals(30_000L, c.ageMs)
        assertTrue(c.stale); assertEquals(HeightRef.NONE, c.heightRef)
        // a plane reported at the very same place stays its own contact: closeness alone never joins two reports
        assertEquals(2, contacts(plane("a1", 400.0, 1_000), rid = listOf(d)).size)
        // and the time of the position survives a later message that has none
        val t = RidTracker()
        val msg = RemoteId.encode("SN2", d.pos!!, 60.0, 200.0, 5.0, 90.0, null, 1)
        t.onBluetooth("k", msg, now - 20_000)
        t.onBluetooth("k", byteArrayOf(RemoteId.APP_CODE.toByte(), 2) + msg.copyOfRange(5, 5 + RemoteId.MSG), now)
        val heard = t.drones(now).single()
        assertEquals(now, heard.lastMs); assertEquals(now - 20_000, heard.posMs); assertEquals(HeightRef.GPS, heard.altRef)
    }

    @Test fun closeAircraftStayWhateverTheSwitchesSay() {
        val near = plane("near", 1_000.0, 1_000); val far = plane("far", 7_000.0, 1_000)
        val rid = listOf(RidDrone("r1", id = "close", pos = Geo.fromEastNorth(here, 100.0, 0.0), lastMs = now), RidDrone("r2", id = "off", pos = Geo.fromEastNorth(here, 500.0, 0.0), lastMs = now))
        val all = contacts(near, far, rid = rid)
        assertEquals(setOf(Urgency.DANGER), all.take(2).map { it.urgency }.toSet())
        assertEquals(4, AirTraffic.drawn(all, planes = true, drones = true).size)
        assertEquals(setOf("plane:near", "rid:r1"), AirTraffic.drawn(all, planes = false, drones = false).map { it.key }.toSet())
        assertEquals(setOf("plane:near", "plane:far", "rid:r1"), AirTraffic.drawn(all, planes = true, drones = false).map { it.key }.toSet())
    }
}
