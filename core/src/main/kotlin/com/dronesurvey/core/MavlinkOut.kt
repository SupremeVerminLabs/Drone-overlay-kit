package com.dronesurvey.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Read-only telemetry out as MAVLink v1, so QGroundControl, Mission Planner or a TAK plug-in on a laptop on the same Wi-Fi
 * can watch the flight. It only sends: nothing that comes back is read, so no ground station can fly the drone or change
 * a setting through it (the RosettaDrone bridge can; this deliberately can't).
 */
object MavlinkOut {
    const val DEFAULT_PORT = 14550
    const val SYSTEM_ID = 1
    const val COMPONENT_ID = 1   // the autopilot, so ground stations show it as a vehicle

    /**
     * Only a live, fresh link is sent. While the drone's updates stop, nothing goes out (no heartbeat either), so the ground
     * station shows its own "lost communication" instead of a drone that looks connected and frozen in place.
     */
    fun live(t: Telemetry): Boolean = t.connected && t.stateFresh

    /** X.25 CRC-16/MCRF4XX, MAVLink's checksum, over [bytes] then the message's [extra] byte. */
    fun crc(bytes: ByteArray, from: Int, to: Int, extra: Int): Int {
        var c = 0xFFFF
        fun add(b: Int) {
            var t = (b xor c) and 0xFF
            t = (t xor (t shl 4)) and 0xFF
            c = ((c shr 8) xor (t shl 8) xor (t shl 3) xor (t shr 4)) and 0xFFFF
        }
        for (i in from until to) add(bytes[i].toInt() and 0xFF)
        add(extra)
        return c
    }

    /** One v1 frame: 0xFE, length, sequence, system, component, message id, payload, checksum (low byte first). */
    fun frame(msgId: Int, crcExtra: Int, seq: Int, payload: ByteArray): ByteArray {
        val out = ByteArray(6 + payload.size + 2)
        out[0] = 0xFE.toByte(); out[1] = payload.size.toByte(); out[2] = seq.toByte()
        out[3] = SYSTEM_ID.toByte(); out[4] = COMPONENT_ID.toByte(); out[5] = msgId.toByte()
        payload.copyInto(out, 6)
        val c = crc(out, 1, 6 + payload.size, crcExtra)
        out[6 + payload.size] = c.toByte(); out[7 + payload.size] = (c shr 8).toByte()
        return out
    }

    private fun buf(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)

    /** HEARTBEAT: a quadcopter with a generic autopilot, armed while the motors run; active in the air, standby on the ground. */
    fun heartbeat(t: Telemetry, seq: Int) = frame(0, 50, seq, buf(9).putInt(0).put(2).put(0)
        .put(((if (t.motorsOn) 0x80 else 0) or 0x01).toByte()).put((if (t.flying) 4 else 3).toByte()).put(3).array())

    /**
     * GLOBAL_POSITION_INT, or null without a position. [altAmslM]: height above sea level when the ground at home is known;
     * without it the sea-level field is 0 (unknown), never the height above take-off, which a ground station would read as MSL.
     */
    fun position(t: Telemetry, bootMs: Long, altAmslM: Double?, seq: Int): ByteArray? {
        val p = t.position?.takeIf { it.valid } ?: return null
        val rel = t.heightM ?: 0.0
        return frame(33, 104, seq, buf(28).putInt(bootMs.toInt()).putInt((p.lat * 1e7).roundToInt()).putInt((p.lon * 1e7).roundToInt())
            .putInt(((altAmslM ?: 0.0) * 1000).roundToInt()).putInt((rel * 1000).roundToInt())
            .putShort((t.velN * 100).roundToInt().toShort()).putShort((t.velE * 100).roundToInt().toShort()).putShort((t.velD * 100).roundToInt().toShort())
            .putShort((t.aircraftYawDeg?.let { (Geo.norm360(it) * 100).roundToInt() % 36000 } ?: 65535).toShort()).array())
    }

    /** ATTITUDE in radians (rates unknown, sent as 0). */
    fun attitude(t: Telemetry, bootMs: Long, seq: Int): ByteArray = frame(30, 39, seq, buf(28).putInt(bootMs.toInt())
        .putFloat(Geo.rad(t.aircraftRollDeg ?: 0.0).toFloat()).putFloat(Geo.rad(t.aircraftPitchDeg ?: 0.0).toFloat())
        .putFloat(Geo.rad(Geo.norm180(t.aircraftYawDeg ?: 0.0)).toFloat()).putFloat(0f).putFloat(0f).putFloat(0f).array())

    /** SYS_STATUS: the battery's voltage, current and percentage (-1 where the drone doesn't say). */
    fun sysStatus(t: Telemetry, seq: Int): ByteArray = frame(1, 124, seq, buf(31).putInt(0).putInt(0).putInt(0).putShort(0)
        .putShort((t.batteryVoltageMv ?: 65535).coerceIn(0, 65535).toShort())
        .putShort((t.batteryCurrentMa?.let { (abs(it) / 10).coerceIn(0, 32767) } ?: -1).toShort())
        .putShort(0).putShort(0).putShort(0).putShort(0).putShort(0).putShort(0)
        .put((t.batteryPct ?: -1).coerceIn(-1, 100).toByte()).array())

    /**
     * VFR_HUD: ground speed, heading, height and climb, as a ground station's main gauges show them. The height is above
     * take-off (MAVLink defines it as above sea level), so the ground station's altitude gauge reads like the app's own.
     */
    fun vfrHud(t: Telemetry, seq: Int): ByteArray = frame(74, 20, seq, buf(20).putFloat(t.horizontalSpeedMs.toFloat()).putFloat(t.horizontalSpeedMs.toFloat())
        .putFloat((t.heightM ?: 0.0).toFloat()).putFloat((-t.velD).toFloat())
        .putShort((t.aircraftYawDeg?.let { Geo.norm360(it).roundToInt() % 360 } ?: 0).toShort()).putShort(0).array())

    /** GPS_RAW_INT: fix (3D once DJI's GPS level is 3 or more) and satellites. Sea-level height 0 (unknown) without [altAmslM]. */
    fun gps(t: Telemetry, epochUs: Long, altAmslM: Double?, seq: Int): ByteArray {
        val p = t.position?.takeIf { it.valid }
        val fix = when { p == null -> 1; (t.gpsLevel ?: 0) >= 3 -> 3; else -> 2 }
        return frame(24, 24, seq, buf(30).putLong(epochUs).putInt(p?.let { (it.lat * 1e7).roundToInt() } ?: 0).putInt(p?.let { (it.lon * 1e7).roundToInt() } ?: 0)
            .putInt(((altAmslM ?: 0.0) * 1000).roundToInt()).putShort(-1).putShort(-1)
            .putShort((t.horizontalSpeedMs * 100).roundToInt().coerceIn(0, 65534).toShort())
            .putShort((if (t.horizontalSpeedMs > 0.3) (Geo.norm360(Geo.deg(kotlin.math.atan2(t.velE, t.velN))) * 100).roundToInt() % 36000 else 65535).toShort())
            .put(fix.toByte()).put((t.satellites ?: 255).coerceIn(0, 255).toByte()).array())
    }

    /** Where to send: "192.168.1.20" or "192.168.1.20:14550"; null when it isn't an IPv4 address and port. Empty = this Wi-Fi's broadcast. */
    fun target(s: String): Pair<String, Int>? {
        val v = s.trim()
        if (v.isEmpty()) return "255.255.255.255" to DEFAULT_PORT
        val host = v.substringBefore(':')
        val port = if (':' in v) v.substringAfter(':').toIntOrNull() ?: return null else DEFAULT_PORT
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 } || port !in 1..65535) return null
        return host to port
    }
}
