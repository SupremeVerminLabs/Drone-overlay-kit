package com.dronesurvey.core

import com.dronesurvey.core.mesh.FromRadio
import com.dronesurvey.core.mesh.MeshBook
import com.dronesurvey.core.mesh.MeshMsgs
import com.dronesurvey.core.mesh.MeshNodeInfo
import com.dronesurvey.core.mesh.MeshPacketIn
import com.dronesurvey.core.mesh.MeshPort
import com.dronesurvey.core.mesh.MeshPosition
import com.dronesurvey.core.mesh.MeshShare
import com.dronesurvey.core.mesh.ProtoWriter
import com.dronesurvey.core.mesh.Wire
import com.dronesurvey.core.mesh.f
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshTest {
    private val now = 1_800_000_000_000L
    private fun pos(lat: Double, lon: Double, timeS: Long?) =
        ProtoWriter().sfixed32(1, Math.round(lat * 1e7).toInt()).sfixed32(2, Math.round(lon * 1e7).toInt()).apply { if (timeS != null) fixed32(4, timeS) }.toByteArray()

    @Test fun positionPacketRoundTrips() {
        val b = MeshMsgs.positionPacket(38.9071, -120.8388, 1_800_000_000, 0x1234)
        val pkt = Wire.parse(b).f(1)!!.bytes!!
        val p = MeshMsgs.decodePacket(pkt)
        assertEquals(0xffffffffL, p.to)
        assertEquals(MeshPort.POSITION, p.portnum)
        val back = MeshMsgs.decodePosition(p.payload!!)!!
        assertEquals(38.9071, back.lat, 1e-6); assertEquals(-120.8388, back.lon, 1e-6)
        assertEquals(1_800_000_000L, back.timeS)
        assertNull(Wire.parse(pkt).f(10)) // no acknowledgement asked
    }

    @Test fun wantConfigIsNeverNonceOne() {
        assertEquals(2L, Wire.parse(MeshMsgs.wantConfig(1)).f(3)!!.u32)
        assertEquals(77_777L, Wire.parse(MeshMsgs.wantConfig(77_777)).f(3)!!.u32)
    }

    @Test fun nodeListDecodes() {
        val user = ProtoWriter().string(2, "Ridge node").string(3, "RDG")
        val ni = ProtoWriter().fixed32(1, 0xa1b2c3d4).message(2, user).bytes(3, pos(38.9, -120.8, 1_799_999_000)).fixed32(5, 1_799_999_500)
        val fr = ProtoWriter().message(4, ni).toByteArray()
        val n = (MeshMsgs.decodeFromRadio(fr) as FromRadio.Node).node
        assertEquals(0xa1b2c3d4L, n.num); assertEquals("RDG", n.shortName); assertEquals(38.9, n.position!!.lat, 1e-6)
    }

    @Test fun ageGoesByTheFixNotTheLink() {
        val book = MeshBook()
        book.onNodeInfo(MeshNodeInfo(7, "Mill", "MIL", MeshPosition(38.9, -120.8, null, (now - 20 * 60_000) / 1000), null), now)
        val n = book.all().single()
        assertEquals("MIL", n.name)
        assertTrue(n.stale(now))
        assertEquals("20 min", MeshBook.ageText(n.ageMs(now)))
        // a newer position packet refreshes it; an older one doesn't
        book.onPacket(MeshPacketIn(7, 0xffffffffL, 0, 1, null, MeshPort.POSITION, pos(38.91, -120.8, (now - 60_000) / 1000)), now)
        assertEquals(38.91, book.all().single().position.lat, 1e-6)
        book.onPacket(MeshPacketIn(7, 0xffffffffL, 0, 2, null, MeshPort.POSITION, pos(38.95, -120.8, (now - 30 * 60_000) / 1000)), now)
        assertEquals(38.91, book.all().single().position.lat, 1e-6)
        // encrypted packets are skipped, my own node is left out
        book.onPacket(MeshPacketIn(8, 0xffffffffL, 0, 3, null, null, null), now)
        book.myNodeNum = 7
        assertTrue(book.all().isEmpty())
    }

    @Test fun aNodeClockInTheFutureFallsBackToWhenItWasHeard() {
        val book = MeshBook()
        book.onPacket(MeshPacketIn(9, 0xffffffffL, 0, 1, null, MeshPort.POSITION, pos(38.9, -120.8, (now + 3_600_000) / 1000)), now)
        assertEquals(now, book.all().single().fixAtMs)
    }

    @Test fun sendNeedsALiveLinkAndAFreshFix() {
        assertNotNull(MeshShare.blocker(false, 1000, false))
        assertNotNull(MeshShare.blocker(true, null, false))
        assertNotNull(MeshShare.blocker(true, 9000, false))
        assertNotNull(MeshShare.blocker(true, 1000, true))
        assertNull(MeshShare.blocker(true, 1000, false))
    }
}
