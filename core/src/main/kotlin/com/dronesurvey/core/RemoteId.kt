package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Another drone heard through its Remote ID broadcast (ASTM F3411 / ASD-STAN 4709-002, the messages the FAA rule uses).
 * [key]: who sent it (Bluetooth address or Wi-Fi BSSID); the rest fills in as its messages arrive. Heights in metres:
 * [altM] above sea level (geodetic, else pressure), [heightM] above its take-off point or the ground.
 */
data class RidDrone(
    val key: String, val id: String? = null, val uaType: Int? = null, val pos: LatLon? = null, val altM: Double? = null,
    val heightM: Double? = null, val speedMs: Double? = null, val trackDeg: Double? = null, val operator: LatLon? = null,
    val operatorId: String? = null, val lastMs: Long = 0, val via: String = "Bluetooth",
    /** What [altM] is measured from, and when [pos] was last sent ([lastMs] is any message); null when not known. */
    val altRef: HeightRef = HeightRef.GPS, val posMs: Long? = null,
)

/** A drone seen from ours: how far, which way, and whether it is probably ours (its broadcast sits where our drone is). */
data class RidNear(val drone: RidDrone, val distanceM: Double?, val bearingDeg: Double?, val ours: Boolean)

/**
 * Reading only: other drones' Remote ID broadcasts, for warnings. Our own drone's Remote ID is never touched. A drone
 * with no Remote ID (older, under 250 g, or flown under an exemption) doesn't show, so "none heard" is never "clear".
 */
object RemoteId {
    /** Bluetooth: service data under UUID 0xFFFA, starting with application code 0x0D and a message counter. */
    const val SERVICE_UUID = "0000fffa-0000-1000-8000-00805f9b34fb"
    const val APP_CODE = 0x0D
    /** Wi-Fi beacon: a vendor-specific element with this OUI and type, then a counter and a message pack. */
    val WIFI_OUI = byteArrayOf(0xFA.toByte(), 0x0B, 0xBC.toByte())
    const val WIFI_TYPE = 0x0D
    const val MSG = 25
    /** A drone not heard for this long is dropped (phones scan Wi-Fi only every 30 s or so). */
    const val KEEP_MS = 60_000L
    /** A broadcast this close to our own drone's position is taken as ours and left out of warnings. */
    const val OURS_M = 40.0
    const val DANGER_M = 150.0
    const val CAUTION_M = 600.0

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun i32(b: ByteArray, i: Int) = u16(b, i) or (u16(b, i + 2) shl 16)
    private fun latLon(b: ByteArray, i: Int) = LatLon(i32(b, i) * 1e-7, i32(b, i + 4) * 1e-7).takeIf { it.valid }
    /** Altitudes: raw 0 means unknown, else raw / 2 - 1000 m. */
    private fun alt(b: ByteArray, i: Int) = u16(b, i).takeIf { it != 0 }?.let { it * 0.5 - 1000.0 }
    private fun text(b: ByteArray, from: Int, len: Int) = String(b, from, len, Charsets.US_ASCII).trim { it <= ' ' }.takeIf { it.isNotEmpty() }

    /** Bluetooth service data (the bytes after the UUID) into [old], or null when it isn't Remote ID. */
    fun fromBluetooth(old: RidDrone, data: ByteArray, nowMs: Long): RidDrone? {
        if (data.size < 2 + MSG || u8(data, 0) != APP_CODE) return null
        return message(old.copy(via = "Bluetooth"), data, 2, nowMs)
    }

    /** A Wi-Fi beacon's vendor element body (OUI first), or null when it isn't Remote ID. */
    fun fromWifi(old: RidDrone, element: ByteArray, nowMs: Long): RidDrone? {
        if (element.size < 5 + 3 || (0..2).any { element[it] != WIFI_OUI[it] } || u8(element, 3) != WIFI_TYPE) return null
        return message(old.copy(via = "Wi-Fi"), element, 5, nowMs)
    }

    /** Wi-Fi Aware (NAN) service info: a message counter, then a message pack; null when it isn't Remote ID. */
    fun fromNan(old: RidDrone, info: ByteArray, nowMs: Long): RidDrone? = if (info.size < 2) null else message(old.copy(via = "Wi-Fi Aware"), info, 1, nowMs)

    /** One message (or a message pack) starting at [at]. Unknown types are skipped; a short or broken one gives null. */
    fun message(d: RidDrone, b: ByteArray, at: Int, nowMs: Long): RidDrone? {
        if (b.size < at + 1) return null
        val type = u8(b, at) shr 4
        if (type == 0xF) {
            if (b.size < at + 3 || u8(b, at + 1) != MSG) return null
            val count = u8(b, at + 2)
            if (count == 0 || b.size < at + 3 + count * MSG) return null
            return (0 until count).fold(d) { acc, k -> one(acc, b, at + 3 + k * MSG, nowMs) }.copy(lastMs = nowMs)
        }
        if (b.size < at + MSG) return null
        return one(d, b, at, nowMs).copy(lastMs = nowMs)
    }

    private fun one(d: RidDrone, b: ByteArray, s: Int, nowMs: Long): RidDrone = when (u8(b, s) shr 4) {
        0 -> d.copy(uaType = u8(b, s + 1) and 0xF, id = text(b, s + 2, 20) ?: d.id)
        1 -> {
            val f = u8(b, s + 1)
            val dir = u8(b, s + 2) + if (f and 2 != 0) 180 else 0
            val sp = u8(b, s + 3)
            val pressure = alt(b, s + 13); val gps = alt(b, s + 15)
            d.copy(
                trackDeg = dir.takeIf { it < 360 }?.toDouble(),
                speedMs = sp.takeIf { it != 255 }?.let { if (f and 1 == 0) it * 0.25 else it * 0.75 + 63.75 },
                pos = latLon(b, s + 5),
                posMs = nowMs,
                altM = gps ?: pressure,
                altRef = when {
                    gps == null && pressure == null -> HeightRef.NONE
                    gps == null -> HeightRef.PRESSURE
                    pressure != null && abs(gps - pressure) > 450 -> HeightRef.CONFLICT
                    else -> HeightRef.GPS
                },
                heightM = alt(b, s + 17),
            )
        }
        4 -> d.copy(operator = latLon(b, s + 2) ?: d.operator)
        5 -> d.copy(operatorId = text(b, s + 2, 20) ?: d.operatorId)
        else -> d   // authentication, self ID: nothing to show
    }

    fun kind(uaType: Int?): String = when (uaType) {
        1 -> "plane-type drone"; 2 -> "drone"; 4 -> "VTOL drone"; 6 -> "glider"; 8, 9 -> "balloon"; 10 -> "airship"
        else -> "drone"
    }

    /** Heard in the last [KEEP_MS], closest first; drones with no position yet go last. [own]: our drone, when known. */
    fun near(drones: Collection<RidDrone>, own: LatLon?, nowMs: Long): List<RidNear> = drones
        .filter { nowMs - it.lastMs in 0..KEEP_MS }
        .map { d ->
            val dist = if (own != null && d.pos != null) Geo.distanceM(own, d.pos) else null
            RidNear(d, dist, if (own != null && d.pos != null) Geo.bearingDeg(own, d.pos) else null, dist != null && dist <= OURS_M)
        }
        .sortedBy { it.distanceM ?: Double.MAX_VALUE }

    fun describe(n: RidNear, ownHeightM: Double?, nowMs: Long): String {
        val d = n.drone
        val name = "${if (n.ours) "Probably yours" else kind(d.uaType).replaceFirstChar { it.uppercase() }}${d.id?.let { " $it" } ?: ""}"
        val where = if (n.distanceM != null && n.bearingDeg != null) " ${Units.distance(n.distanceM)} ${Traffic.compass(n.bearingDeg)}" else if (d.pos == null) ", no position yet" else ""
        val h = d.heightM?.let { hm ->
            if (ownHeightM != null) { val diff = hm - ownHeightM; if (abs(diff) < 10) ", about your height" else ", ${Units.ft(abs(diff))} ${if (diff > 0) "above" else "below"} yours" }
            else ", ${Units.ft(hm)} up"
        } ?: ""
        val pilot = if (d.operator != null && d.pos != null) ", pilot ${Units.distance(Geo.distanceM(d.pos, d.operator))} ${Traffic.compass(Geo.bearingDeg(d.pos, d.operator))} of it" else ""
        val age = ((nowMs - d.lastMs) / 1000).toInt().takeIf { it >= 10 }?.let { ", heard ${it} s ago" } ?: ""
        return name + where + h + pilot + age + " (${d.via})"
    }

    /** The closest other drone with a position: within 150 m danger, within 600 m caution. */
    fun warning(drones: Collection<RidDrone>, own: LatLon?, ownHeightM: Double?, nowMs: Long): Warning? {
        val p = own?.takeIf { it.valid } ?: return null
        val n = near(drones, p, nowMs).firstOrNull { !it.ours && it.distanceM != null && it.distanceM <= CAUTION_M } ?: return null
        val marks = setOf("rid:" + n.drone.key)
        return if (n.distanceM!! <= DANGER_M) Warning("remoteid", Severity.DANGER, "Another drone is close: ${describe(n, ownHeightM, nowMs)}. Keep clear.", marks)
        else Warning("remoteid", Severity.CAUTION, "Another drone nearby: ${describe(n, ownHeightM, nowMs)}. Watch for it.", marks)
    }

    /** The first line is the short answer; the rest list the drones. */
    fun lines(drones: Collection<RidDrone>, own: LatLon?, ownHeightM: Double?, listening: Boolean, nowMs: Long): List<String> {
        if (!listening) return listOf("Not listening.")
        val all = near(drones, own, nowMs)
        val others = all.filter { !it.ours }
        val first = when {
            others.isEmpty() -> if (all.isEmpty()) "No Remote ID heard yet." else "Only your own drone heard."
            others.any { (it.distanceM ?: Double.MAX_VALUE) <= DANGER_M } -> "Another drone is close."
            else -> "${others.size} other ${if (others.size == 1) "drone" else "drones"} heard."
        }
        return listOf(first) + all.take(6).map { describe(it, ownHeightM, nowMs) }
    }

    /** Speed in m/s to the broadcast's step (for the demo drone and tests). */
    private fun speedRaw(ms: Double) = (ms / 0.25).roundToInt().coerceIn(0, 254)
    private fun altRaw(m: Double?) = if (m == null) 0 else ((m + 1000.0) * 2).roundToInt().coerceIn(1, 0xFFFF)

    /** A Bluetooth advert as a drone sends it: basic ID, location and operator in one message pack (BT5 style). */
    fun encode(id: String, pos: LatLon, heightM: Double, altM: Double?, speedMs: Double, trackDeg: Double, operator: LatLon?, counter: Int): ByteArray {
        fun le(v: Int, n: Int) = ByteArray(n) { (v shr (8 * it)).toByte() }
        fun ll(p: LatLon) = le((p.lat * 1e7).roundToInt(), 4) + le((p.lon * 1e7).roundToInt(), 4)
        val basic = byteArrayOf(0x02, (1 shl 4 or 2).toByte()) + id.toByteArray(Charsets.US_ASCII).copyOf(20) + ByteArray(3)
        val t = Geo.norm360(trackDeg).roundToInt() % 360
        val loc = byteArrayOf(0x12, ((2 shl 4) or (if (t >= 180) 2 else 0)).toByte(), (t % 180).toByte(), speedRaw(speedMs).toByte(), 0) +
            ll(pos) + le(altRaw(altM), 2) + le(altRaw(altM), 2) + le(altRaw(heightM), 2) + ByteArray(6)
        val sys = byteArrayOf(0x42, 0) + (operator?.let { ll(it) } ?: ByteArray(8)) + ByteArray(15)
        return byteArrayOf(APP_CODE.toByte(), counter.toByte(), 0xF2.toByte(), MSG.toByte(), 3) + basic + loc + sys
    }
}

/** Drones heard, merged by sender. Not thread-safe: feed it from one thread. */
class RidTracker {
    private val byKey = LinkedHashMap<String, RidDrone>()
    fun onBluetooth(key: String, data: ByteArray, nowMs: Long) { RemoteId.fromBluetooth(byKey[key] ?: RidDrone(key), data, nowMs)?.let { byKey[key] = it } }
    fun onWifi(key: String, element: ByteArray, nowMs: Long) { RemoteId.fromWifi(byKey[key] ?: RidDrone(key), element, nowMs)?.let { byKey[key] = it } }
    fun onNan(key: String, info: ByteArray, nowMs: Long) { RemoteId.fromNan(byKey[key] ?: RidDrone(key), info, nowMs)?.let { byKey[key] = it } }
    fun drones(nowMs: Long): List<RidDrone> { byKey.values.removeAll { nowMs - it.lastMs > RemoteId.KEEP_MS }; return byKey.values.toList() }
    fun clear() = byKey.clear()
}
