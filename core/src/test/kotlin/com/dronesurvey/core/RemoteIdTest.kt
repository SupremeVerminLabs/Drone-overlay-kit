package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteIdTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** A location message written out by hand from the ASTM F3411 layout, so the reader isn't only checked against its own writer. */
    @Test fun readsAHandWrittenLocationMessage() {
        // 0x12 location v2; flags: airborne, E/W set (+180), speed x0.25; dir 10 -> 190; speed 40 -> 10 m/s; vert 0;
        // lat 38.9 = 389000000 = 0x172FAB40, lon -120.8 = -1208000000 = 0xB7FF6200; pressure 0 (unknown); geo 1240 m -> 4480 = 0x1180;
        // height 60 m -> 2120 = 0x0848
        val msg = hex("12 22 0A 28 00 40AB2F17 0062FFB7 0000 8011 4808 000000000000")
        val d = RemoteId.fromBluetooth(RidDrone("aa"), hex("0D 07") + msg, 1000)!!
        assertEquals(38.9, d.pos!!.lat, 1e-6)
        assertEquals(-120.8, d.pos!!.lon, 1e-6)
        assertEquals(190.0, d.trackDeg!!, 0.0)
        assertEquals(10.0, d.speedMs!!, 1e-9)
        assertEquals(1240.0, d.altM!!, 1e-9)
        assertEquals(60.0, d.heightM!!, 1e-9)
        assertEquals(1000L, d.lastMs)
    }

    @Test fun packRoundTripsIdLocationAndPilot() {
        val pos = LatLon(38.9, -120.8)
        val pilot = Geo.fromEastNorth(pos, -100.0, 0.0)
        val data = RemoteId.encode("1581F4XSAMPLE01", pos, 45.0, 1200.0, 7.5, 270.0, pilot, 3)
        val d = RemoteId.fromBluetooth(RidDrone("aa"), data, 5)!!
        assertEquals("1581F4XSAMPLE01", d.id)
        assertEquals(2, d.uaType)
        assertEquals(45.0, d.heightM!!, 0.5)
        assertEquals(270.0, d.trackDeg!!, 0.0)
        assertEquals(7.5, d.speedMs!!, 0.25)
        assertTrue(Geo.distanceM(pilot, d.operator!!) < 0.1)
        // the same pack in a Wi-Fi beacon element
        val w = RemoteId.fromWifi(RidDrone("bb"), RemoteId.WIFI_OUI + byteArrayOf(0x0D, 3) + data.copyOfRange(2, data.size), 5)!!
        assertEquals("1581F4XSAMPLE01", w.id)
        assertEquals("Wi-Fi", w.via)
    }

    @Test fun ignoresWhatIsntRemoteId() {
        assertNull(RemoteId.fromBluetooth(RidDrone("a"), hex("0C 00") + ByteArray(25), 0))
        assertNull(RemoteId.fromBluetooth(RidDrone("a"), hex("0D 00 12"), 0))
        assertNull(RemoteId.fromWifi(RidDrone("a"), hex("506F9A 0D 00") + ByteArray(25), 0))
        // a pack that says 3 messages but holds 1
        assertNull(RemoteId.fromBluetooth(RidDrone("a"), hex("0D 00 F2 19 03") + ByteArray(25), 0))
        // zeros are "unknown", not a drone at 0,0
        val d = RemoteId.fromBluetooth(RidDrone("a"), hex("0D 00 12") + ByteArray(24), 0)!!
        assertNull(d.pos); assertNull(d.heightM)
    }

    @Test fun ourOwnBroadcastIsLeftOutAndOthersWarn() {
        val own = LatLon(38.9, -120.8)
        val t = RidTracker()
        t.onBluetooth("mine", RemoteId.encode("OURS", Geo.fromEastNorth(own, 5.0, 0.0), 50.0, null, 0.0, 0.0, null, 1), 1000)
        assertNull(RemoteId.warning(t.drones(1000), own, 50.0, 1000))
        assertEquals("Only your own drone heard.", RemoteId.lines(t.drones(1000), own, 50.0, true, 1000)[0])
        t.onBluetooth("far", RemoteId.encode("FAR", Geo.fromEastNorth(own, 0.0, 400.0), 80.0, null, 0.0, 0.0, null, 1), 1000)
        val w = RemoteId.warning(t.drones(1000), own, 50.0, 1000)!!
        assertEquals(Severity.CAUTION, w.severity)
        assertTrue(w.text, w.text.contains("north") && w.text.contains("above yours"))
        t.onBluetooth("near", RemoteId.encode("NEAR", Geo.fromEastNorth(own, 100.0, 0.0), 50.0, null, 0.0, 0.0, null, 1), 2000)
        val w2 = RemoteId.warning(t.drones(2000), own, 50.0, 2000)!!
        assertEquals(Severity.DANGER, w2.severity)
        assertEquals(setOf("rid:near"), w2.marks)
        assertNotNull(RemoteId.lines(t.drones(2000), own, 50.0, true, 2000).firstOrNull { it.startsWith("Probably yours OURS") })
        // a minute later without hearing them, they are gone
        assertTrue(t.drones(2000 + RemoteId.KEEP_MS + 1).isEmpty())
    }
}
