package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

/** Expected bytes come from pymavlink 2.4 (MAVLink 1, common dialect, system 1, component 1), not from this encoder. */
class MavlinkOutTest {
    private fun hex(b: ByteArray?) = b!!.joinToString("") { "%02x".format(it) }
    private val p = LatLon(38.9071, -120.8388)

    @Test fun heartbeatInTheAirAndOnTheGround() {
        assertEquals("fe0900010100000000000200810403c938", hex(MavlinkOut.heartbeat(Telemetry(motorsOn = true, flying = true), 0)))
        assertEquals("fe0900010100000000000200010303a299", hex(MavlinkOut.heartbeat(Telemetry(), 0)))
    }

    @Test fun positionAttitudeHudGpsAndBatteryMatchPymavlink() {
        val t = Telemetry(position = p, heightM = 60.5, velN = 1.5, velE = -2.3, velD = 0.1, aircraftYawDeg = 90.5)
        assertEquals("fe1c0101012140e2010098c030176076f9b7b4ed120054ec000096001aff0a005a236a5d", hex(MavlinkOut.position(t, 123456, 1240.5, 1)))
        val a = Telemetry(aircraftRollDeg = Math.toDegrees(0.1), aircraftPitchDeg = Math.toDegrees(-0.05), aircraftYawDeg = Math.toDegrees(1.5))
        assertEquals("fe1c0201011e40e20100cdcccc3dcdcc4cbd0000c03f000000000000000000000000a565", hex(MavlinkOut.attitude(a, 123456, 2)))
        assertEquals("fe1f030101010000000000000000000000000000182effff0000000000000000000000004c01b3",
            hex(MavlinkOut.sysStatus(Telemetry(batteryVoltageMv = 11800, batteryPct = 76), 3)))
        assertEquals("fe140401014a0000b0400000b04000007242cdcc4cbe5a000000be95",
            hex(MavlinkOut.vfrHud(Telemetry(heightM = 60.5, velN = 5.5, velD = 0.2, aircraftYawDeg = 90.0), 4)))
        assertEquals("fe1e0501011800ca5b070000000098c030176076f9b7b4ed1200ffffffff260228230312872f",
            hex(MavlinkOut.gps(Telemetry(position = p, velE = 5.5, gpsLevel = 4, satellites = 18), 123456000, 1240.5, 5)))
        assertNull(MavlinkOut.position(Telemetry(), 0, null, 0))
    }

    @Test fun watchOnlyStatusTextMatchesPymavlink() {
        val b = MavlinkOut.statusText(MavlinkOut.WATCH_ONLY_TEXT, 0)
        assertEquals(6 + 51 + 2, b.size)
        assertEquals("fe33000101fd055761746368206f6e6c793a2074686973206c696e6b2069676e6f72657320636f6d6d616e6473" +
            "0000000000000000000000002a6d", hex(b))
        // longer than 50 bytes: cut to 50, no terminating zero (as pymavlink does)
        assertEquals("fe33070101fd05" + "78".repeat(50) + "063f", hex(MavlinkOut.statusText("x".repeat(60), 7)))
    }

    @Test fun eachPhoneSendsAsItsOwnSystem() {
        assertEquals("fe09002a01000000000002000103039d0f", hex(MavlinkOut.heartbeat(Telemetry(), 0, 42)))
        assertEquals(42, MavlinkOut.statusText("hi", 0, 42)[3].toInt())
        val ids = (0 until 5000).map { MavlinkOut.systemId("android-id-$it") }
        assertTrue(ids.all { it in 2..250 })
        assertTrue(ids.toSet().size > 200)
        assertEquals(MavlinkOut.systemId("abc"), MavlinkOut.systemId("abc"))
        assertTrue(MavlinkOut.systemId(null) in 2..250)
    }

    @Test fun nothingIsLiveWithoutAFreshLink() {
        assertTrue(MavlinkOut.live(Telemetry(connected = true, stateFresh = true)))
        assertFalse(MavlinkOut.live(Telemetry(connected = true, stateFresh = false)))
        assertFalse(MavlinkOut.live(Telemetry(connected = false, stateFresh = true)))
    }

    @Test fun seaLevelHeightIsZeroWhenUnknownNotTheTakeOffHeight() {
        val t = Telemetry(position = p, heightM = 60.5)
        fun int(b: ByteArray, at: Int) = java.nio.ByteBuffer.wrap(b, at, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        val pos = MavlinkOut.position(t, 0, null, 0)!!
        assertEquals(0, int(pos, 6 + 12))          // alt (MSL): unknown
        assertEquals(60500, int(pos, 6 + 16))      // relative_alt: above take-off
        assertEquals(0, int(MavlinkOut.gps(t, 0, null, 0), 6 + 16))
    }

    @Test fun batteryCurrentIsSentAsDrawWhicheverSignDjiUses() {
        // current_battery sits at bytes 22..23 of the frame, in units of 10 mA, positive while drawing
        for (ma in listOf(-1500, 1500)) {
            val b = MavlinkOut.sysStatus(Telemetry(batteryVoltageMv = 11800, batteryCurrentMa = ma), 0)
            assertEquals(150, (b[22].toInt() and 0xFF) or (b[23].toInt() shl 8))
        }
    }

    @Test fun targets() {
        assertEquals("255.255.255.255" to 14550, MavlinkOut.target(""))
        assertEquals("192.168.1.20" to 14550, MavlinkOut.target(" 192.168.1.20 "))
        assertEquals("10.0.0.5" to 14551, MavlinkOut.target("10.0.0.5:14551"))
        assertNull(MavlinkOut.target("laptop.local"))
        assertNull(MavlinkOut.target("10.0.0.300"))
        assertNull(MavlinkOut.target("10.0.0.5:0"))
    }
}
