package com.dronesurvey.core.mesh

/**
 * The few Meshtastic phone-API messages the drone app's mesh view uses (pack 03 O and P), field numbers from
 * meshtastic/protobufs (mesh.proto, portnums.proto). Trimmed from MeshSurvey Ultra Lite. The app only ever writes two
 * things to a radio: the config download request on connect (it changes nothing on the node), and one position packet
 * when the pilot presses Send. Never settings, channels or admin messages.
 */
object MeshPort {
    const val POSITION = 3
    const val NODEINFO = 4
}

const val MESH_BROADCAST: Long = 0xffffffffL

data class MeshPosition(val lat: Double, val lon: Double, val altitudeM: Int?, val timeS: Long?)

/** A node as the radio's node list (or a later packet) describes it. */
data class MeshNodeInfo(val num: Long, val longName: String?, val shortName: String?, val position: MeshPosition?, val lastHeardS: Long?)

/** A packet as the radio hands it over. [portnum] null: still encrypted (this radio has no key for its channel). */
class MeshPacketIn(val from: Long, val to: Long, val channel: Int?, val id: Long, val rxTimeS: Long?, val portnum: Int?, val payload: ByteArray?)

sealed class FromRadio {
    class MyInfo(val myNodeNum: Long) : FromRadio()
    class Node(val node: MeshNodeInfo) : FromRadio()
    class Packet(val packet: MeshPacketIn) : FromRadio()
    class Channel(val index: Int, val name: String, val role: Int) : FromRadio()
    class ConfigComplete(val nonce: Long) : FromRadio()
    object Other : FromRadio()
}

object MeshMsgs {
    fun decodeFromRadio(b: ByteArray): FromRadio {
        val f = Wire.parse(b)
        f.f(2)?.bytes?.let { return FromRadio.Packet(decodePacket(it)) }
        f.f(3)?.bytes?.let { return FromRadio.MyInfo(Wire.parse(it).f(1)?.u32 ?: 0) }
        f.f(4)?.bytes?.let { return FromRadio.Node(decodeNodeInfo(it)) }
        f.f(10)?.bytes?.let { ch ->
            val c = Wire.parse(ch)
            val name = c.f(2)?.bytes?.let { Wire.parse(it).f(3)?.str } ?: ""
            return FromRadio.Channel(c.f(1)?.int ?: 0, name, c.f(3)?.int ?: 0)
        }
        f.f(7)?.let { return FromRadio.ConfigComplete(it.u32) }
        return FromRadio.Other
    }

    fun decodePacket(b: ByteArray): MeshPacketIn {
        val f = Wire.parse(b)
        val decoded = f.f(4)?.bytes?.let { Wire.parse(it) }
        return MeshPacketIn(f.f(1)?.u32 ?: 0, f.f(2)?.u32 ?: 0, f.f(3)?.int, f.f(6)?.u32 ?: 0, f.f(7)?.u32,
            decoded?.let { it.f(1)?.int ?: 0 }, decoded?.f(2)?.bytes)
    }

    fun decodeNodeInfo(b: ByteArray): MeshNodeInfo {
        val f = Wire.parse(b)
        val u = f.f(2)?.bytes?.let { Wire.parse(it) }
        return MeshNodeInfo(f.f(1)?.u32 ?: 0, u?.f(2)?.str, u?.f(3)?.str, f.f(3)?.bytes?.let { decodePosition(it) }, f.f(5)?.u32?.takeIf { it > 0 })
    }

    /** Position: latitude_i 1 and longitude_i 2 (sfixed32, 1e-7 degrees), altitude 3, time 4. (0, 0) counts as no fix. */
    fun decodePosition(b: ByteArray): MeshPosition? {
        val p = Wire.parse(b)
        val la = p.f(1)?.int ?: 0
        val lo = p.f(2)?.int ?: 0
        if (la == 0 && lo == 0) return null
        return MeshPosition(la * 1e-7, lo * 1e-7, p.f(3)?.int, p.f(4)?.u32?.takeIf { it > 0 })
    }

    /** User (in a NODEINFO packet): long_name 2, short_name 3. */
    fun decodeUser(b: ByteArray): Pair<String?, String?> { val u = Wire.parse(b); return u.f(2)?.str to u.f(3)?.str }

    // ---------------- the only two things written to a radio ----------------

    /** ToRadio { want_config_id = 3 }: asks the radio for its node list. Changes nothing on the node. Never 1. */
    fun wantConfig(nonce: Long): ByteArray = ProtoWriter().uint32(3, if (nonce == 1L) 2L else nonce).toByteArray()

    /**
     * ToRadio { packet: MeshPacket { to = broadcast, channel = [channel], decoded { portnum = POSITION, payload = Position }, id } }.
     * One position, no acknowledgement asked, no retries: sent only when the pilot presses Send.
     */
    fun positionPacket(lat: Double, lon: Double, timeS: Long, id: Long, channel: Int = 0): ByteArray {
        val pos = ProtoWriter().sfixed32(1, Math.round(lat * 1e7).toInt()).sfixed32(2, Math.round(lon * 1e7).toInt()).fixed32(4, timeS)
        val data = ProtoWriter().varint(1, MeshPort.POSITION.toLong()).bytes(2, pos.toByteArray())
        val pkt = ProtoWriter().fixed32(2, MESH_BROADCAST).varint(3, channel.toLong()).message(4, data).fixed32(6, id)
        return ProtoWriter().message(1, pkt).toByteArray()
    }
}
