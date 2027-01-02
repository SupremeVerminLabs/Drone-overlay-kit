package com.dronesurvey.core

/** One place on a flight's track: seconds after the start, and height above take-off in metres. */
data class TrackPoint(val sec: Int, val at: LatLon, val heightM: Double?)

/** One flight in the log. Anything the drone didn't report is null. */
data class Flight(
    val startMs: Long, val endMs: Long, val demo: Boolean, val drone: String,
    /** Null when the app didn't see the take-off (opened, or linked, in mid-air). */
    val takeoff: LatLon?,
    /** True once the landing was seen. False while flying, or when the link or the app stopped first. */
    val landed: Boolean = false,
    val maxHeightM: Double? = null, val maxDistanceM: Double? = null,
    val startBatteryPct: Int? = null, val endBatteryPct: Int? = null,
    val batterySerial: String? = null, val batteryCycles: Int? = null, val batteryLifePct: Int? = null, val batteryCapacityMah: Int? = null,
    val track: List<TrackPoint> = emptyList(),
    /** Warnings the pilot accepted, for this flight and just before it, each with its time ("14:02:11 Battery 18%..."). */
    val notes: List<String> = emptyList(),
    /** Battery power every 2 s ([PowerDraw]); empty when the drone sent no current. */
    val power: List<PowerPoint> = emptyList(),
    /** Energy taken from the battery (Wh) over [poweredSecExact] seconds of power readings; null when the drone sent no current. */
    val energyWh: Double? = null,
    val poweredSecExact: Double = 0.0,
    /** Distance flown (m), from the drone's ground speed; null before it moved. */
    val flownM: Double? = null,
    /** The drone's firmware package version on this flight; null when the drone didn't say, and in files from before it was kept. */
    val firmware: String? = null,
) {
    val durationSec: Int get() = ((endMs - startMs) / 1000).toInt()
    val poweredSec: Int get() = poweredSecExact.toInt()
}

/** Watches telemetry and builds the flight log. It only watches; it never commands the drone. Call on one thread. */
class FlightRecorder {
    var current: Flight? = null; private set
    private var seenOnGround = false
    /** Notes made on the ground, waiting for the next take-off. */
    private val waiting = ArrayList<String>()
    private val power = PowerTally()

    /** Notes a warning the pilot accepted: on the flight in the air, else on the next one. True when [current] changed. */
    fun note(text: String): Boolean {
        val f = current
        if (f != null) { current = f.copy(notes = (f.notes + text).takeLast(MAX_NOTES)); return true }
        waiting += text
        while (waiting.size > MAX_NOTES) waiting.removeAt(0)
        return false
    }

    /** Returns a flight when it ends, else null. [current] is the one still in the air. */
    fun observe(t: Telemetry, nowMs: Long, demo: Boolean): Flight? {
        // lost link or old data: change nothing, so a short dropout doesn't split the flight
        if (!t.connected || !t.stateFresh) return null
        val f = current
        if (!t.flying) {
            seenOnGround = true
            current = null
            // after a dropout the landing time isn't known, so the last time it was seen flying stands
            return f?.copy(landed = true, endMs = if (nowMs - f.endMs > GAP_MS) f.endMs else nowMs)
        }
        val at = t.position?.takeIf { it.valid }
        val ended = f?.takeIf { nowMs - it.endMs > NEW_FLIGHT_MS }
        // after a long gap, a landing and a new take-off could both have been missed
        if (ended != null) seenOnGround = false
        val base = if (f == null || ended != null) Flight(nowMs, nowMs, demo || t.simulatorActive, t.modelName ?: t.model.label,
            if (seenOnGround) at ?: t.home else null, startBatteryPct = t.batteryPct, notes = waiting.toList()).also { waiting.clear(); power.reset() } else f
        seenOnGround = false
        val last = base.track.lastOrNull()
        current = power.add(base, t, nowMs).copy(
            endMs = nowMs, demo = base.demo || t.simulatorActive,
            maxHeightM = listOfNotNull(base.maxHeightM, t.heightM).maxOrNull(), maxDistanceM = listOfNotNull(base.maxDistanceM, t.distanceFromHomeM).maxOrNull(),
            startBatteryPct = base.startBatteryPct ?: t.batteryPct, endBatteryPct = t.batteryPct ?: base.endBatteryPct,
            batterySerial = t.batterySerial ?: base.batterySerial, batteryCycles = t.batteryCycles ?: base.batteryCycles,
            batteryLifePct = t.batteryLifePct ?: base.batteryLifePct, batteryCapacityMah = t.batteryCapacityMah ?: base.batteryCapacityMah,
            firmware = t.firmware ?: base.firmware,
            track = if (at != null && (last == null || Geo.distanceM(last.at, at) >= STEP_M)) base.track + TrackPoint(((nowMs - base.startMs) / 1000).toInt(), at, t.heightM) else base.track,
        )
        return ended
    }

    /** The screen switched to another drone (demo on or off): hands back what was being recorded. */
    fun stop(): Flight? = current.also { current = null; seenOnGround = false; power.reset() }

    companion object {
        const val STEP_M = 5.0
        const val MAX_NOTES = 40
        private const val GAP_MS = 5_000L
        private const val NEW_FLIGHT_MS = 10 * 60_000L
    }
}

/** One battery's history. [flights] oldest first; demo flights are never in it. */
data class BatteryRecord(val serial: String?, val flights: List<Flight>) {
    val totalSec: Int get() = flights.sumOf { it.durationSec }
}

object FlightLogFormat {
    fun toJson(f: Flight): String = SurveyClips.Json().apply {
        num("start", f.startMs); num("end", f.endMs); bool("demo", f.demo); str("drone", f.drone); bool("landed", f.landed)
        dec("lat", f.takeoff?.lat, 7); dec("lon", f.takeoff?.lon, 7); dec("maxHeightM", f.maxHeightM, 1); dec("maxDistanceM", f.maxDistanceM, 1)
        num("startBattery", f.startBatteryPct); num("endBattery", f.endBatteryPct)
        str("serial", f.batterySerial); num("cycles", f.batteryCycles); num("lifePct", f.batteryLifePct); num("capacityMah", f.batteryCapacityMah)
        raw("track", f.track.joinToString(",", "[", "]") { p -> "[${p.sec},${SurveyRecords.fmt(p.at.lat, 7)},${SurveyRecords.fmt(p.at.lon, 7)},${p.heightM?.let { SurveyRecords.fmt(it, 1) }}]" })
        raw("notes", f.notes.joinToString(",", "[", "]") { SurveyRecords.jsonString(it) })
        raw("power", f.power.joinToString(",", "[", "]") { "[${it.sec},${SurveyRecords.fmt(it.watts, 1)}]" })
        dec("energyWh", f.energyWh, 3); dec("poweredSec", f.poweredSecExact, 1); dec("flownM", f.flownM, 1); str("firmware", f.firmware)
    }.done()

    /** Null when the file is damaged. */
    fun fromJson(s: String): Flight? = runCatching {
        val o = MiniJson.parse(s) as Map<*, *>
        fun d(k: String) = (o[k] as? Number)?.toDouble()
        fun i(k: String) = (o[k] as? Number)?.toInt()
        val lat = d("lat"); val lon = d("lon")
        Flight((o["start"] as Number).toLong(), (o["end"] as Number).toLong(), o["demo"] as Boolean, o["drone"] as String,
            if (lat != null && lon != null) LatLon(lat, lon) else null, o["landed"] as Boolean, d("maxHeightM"), d("maxDistanceM"), i("startBattery"), i("endBattery"),
            o["serial"] as? String, i("cycles"), i("lifePct"), i("capacityMah"),
            (o["track"] as List<*>).map { p -> p as List<*>
                TrackPoint((p[0] as Number).toInt(), LatLon((p[1] as Number).toDouble(), (p[2] as Number).toDouble()), (p[3] as? Number)?.toDouble()) },
            // older files have no notes
            (o["notes"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
            // older files have no power
            (o["power"] as? List<*>)?.mapNotNull { p -> (p as? List<*>)?.let { PowerPoint((it[0] as Number).toInt(), (it[1] as Number).toDouble()) } } ?: emptyList(),
            d("energyWh"), d("poweredSec") ?: 0.0, d("flownM"), o["firmware"] as? String)
    }.getOrNull()

    /** Flights grouped by battery, most recently used first. Flights whose battery gave no serial number share one group. */
    fun batteries(flights: List<Flight>): List<BatteryRecord> = flights.filter { !it.demo }.sortedBy { it.startMs }
        .groupBy { it.batterySerial }.map { (s, f) -> BatteryRecord(s, f) }.sortedByDescending { it.flights.last().startMs }

    fun csv(flights: List<Flight>): String {
        fun n(d: Double?, dec: Int) = d?.let { SurveyRecords.fmt(it, dec) }
        val head = "start_utc,end_utc,duration_s,landing_seen,demo,drone,takeoff_lat,takeoff_lon,max_height_m,max_distance_m," +
            "battery_start_pct,battery_end_pct,battery_serial,battery_cycles,battery_life_pct,battery_capacity_mah," +
            "energy_wh,avg_w,peak_w,wh_per_min,flown_m,wh_per_km"
        return (listOf(head) + flights.sortedBy { it.startMs }.map { f ->
            (listOf(SurveyRecords.isoUtc(f.startMs), SurveyRecords.isoUtc(f.endMs), f.durationSec, f.landed, f.demo, f.drone, n(f.takeoff?.lat, 7), n(f.takeoff?.lon, 7),
                n(f.maxHeightM, 1), n(f.maxDistanceM, 1), f.startBatteryPct, f.endBatteryPct, f.batterySerial, f.batteryCycles, f.batteryLifePct, f.batteryCapacityMah) +
                PowerSummary.of(f).let { s -> listOf(n(s?.energyWh, 2), n(s?.avgW, 1), n(s?.peakW, 1), n(s?.whPerMin, 2), n(f.flownM, 1), n(s?.whPerKm, 2)) })
                .joinToString(",") { SurveyRecords.csvCell(it?.toString() ?: "") }
        }).joinToString("") { it + "\r\n" }
    }

    private const val HEIGHT_NOTE = "Heights are metres above the take-off point, not above sea level."
    private fun name(f: Flight) = SurveyRecords.xml("DroneSurvey ${SurveyRecords.isoUtc(f.startMs)}" + if (f.demo) " (demo)" else "")

    fun gpx(f: Flight): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"DroneSurvey\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        append("<trk><name>${name(f)}</name><desc>$HEIGHT_NOTE</desc><trkseg>\n")
        for (p in f.track) {
            append("<trkpt lat=\"${SurveyRecords.fmt(p.at.lat, 7)}\" lon=\"${SurveyRecords.fmt(p.at.lon, 7)}\">")
            p.heightM?.let { append("<ele>${SurveyRecords.fmt(it, 1)}</ele>") }
            append("<time>${SurveyRecords.isoUtc(f.startMs + p.sec * 1000L)}</time></trkpt>\n")
        }
        append("</trkseg></trk>\n</gpx>\n")
    }

    fun kml(f: Flight): String = buildString {
        // a point with no height would draw at ground level, so without every height the line lies on the ground
        val high = f.track.all { it.heightM != null }
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>${name(f)}</name>\n")
        append("<Placemark><name>${name(f)}</name><description>$HEIGHT_NOTE</description><LineString>")
        append("<altitudeMode>${if (high) "relativeToGround" else "clampToGround"}</altitudeMode><coordinates>")
        append(f.track.joinToString(" ") { "${SurveyRecords.fmt(it.at.lon, 7)},${SurveyRecords.fmt(it.at.lat, 7)},${SurveyRecords.fmt(it.heightM ?: 0.0, 1)}" })
        append("</coordinates></LineString></Placemark>\n</Document></kml>\n")
    }
}
