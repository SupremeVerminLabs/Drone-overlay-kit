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
        assertTrue(c.detail, c.detail.startsWith("98 ft above"))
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
}
