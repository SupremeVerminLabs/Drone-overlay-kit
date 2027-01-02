package com.dronesurvey.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The flight log's detailed track for Airdata (idea from Litchi's flight logs): position, heights, speed, attitude, battery
 * and signal five times a second, from motors on to motors off, beside the flight log's own summary ([FlightRecorder]).
 * Read only: nothing here talks to the drone. Stored as one CSV per flight in Litchi's V2 log layout ([FlightTrackCsv]), so
 * Airdata and Open DroneLog can read it.
 */
data class TrackSample(
    val epochMs: Long,
    val lat: Double,
    val lon: Double,
    /** Above the takeoff point (DJI's altitude), metres. */
    val heightM: Double?,
    /** Above sea level, when the ground height at home is known; else null. */
    val altitudeMslM: Double?,
    val velN: Double, val velE: Double, val velD: Double,
    val yawDeg: Double?, val pitchDeg: Double?, val rollDeg: Double?,
    val gimbalPitchDeg: Double?,
    val batteryPct: Int?, val voltageMv: Int?, val currentMa: Int?, val batteryTempC: Double?,
    val cellsMv: List<Int>,
    val satellites: Int?, val gpsLevel: Int?,
    val uplinkPct: Int?, val downlinkPct: Int?,
    val flightMode: String?,
    val flying: Boolean,
    val recording: Boolean,
    val home: LatLon?,
    val droneType: String,
    val planeName: String,
    /** Where the pilot (the phone, so the remote) was, from the phone's GPS: the other end of the radio link. */
    val pilot: LatLon? = null,
    val link: LinkInfo? = null,
) {
    val speedMs: Double get() = kotlin.math.hypot(velN, velE)
    val distanceFromHomeM: Double? get() = home?.takeIf { it.valid }?.let { Geo.distanceM(it, LatLon(lat, lon)) }
}

sealed interface TrackEvent {
    data class Started(val id: String, val startEpochMs: Long) : TrackEvent
    data class Point(val id: String, val point: TrackSample) : TrackEvent
    data class Ended(val id: String) : TrackEvent
}

/**
 * Decides when a flight starts and ends and when to take a point. Call [observe] a few times a second with the newest
 * telemetry. A flight starts when the motors start (or the drone reports flying) and ends once they have been off for
 * [END_AFTER_MS]. While the link is lost the flight stays open for [LOST_LINK_MS], so a signal drop doesn't split it; stale
 * telemetry is skipped, leaving a gap.
 */
class TrackRecorder(private val newId: () -> String, private val intervalMs: Long = INTERVAL_MS) {
    var currentId: String? = null
        private set
    private var lastPointMs = 0L
    private var lastActiveMs = 0L

    fun observe(nowMs: Long, t: Telemetry, ageMs: Long?, ground: SurveyGround, pilot: LatLon? = null): List<TrackEvent> {
        val out = ArrayList<TrackEvent>(2)
        val known = t.connected && t.stateFresh
        val active = known && (t.motorsOn || t.flying)
        var id = currentId
        if (active) lastActiveMs = nowMs
        if (id != null && !active) {
            val idle = nowMs - lastActiveMs
            if ((known && idle >= END_AFTER_MS) || idle >= LOST_LINK_MS) { out += end()!!; return out }
        }
        if (id == null) {
            if (!active) return out
            id = newId(); currentId = id; lastPointMs = 0L
            out += TrackEvent.Started(id, nowMs)
        }
        val p = t.position
        val live = known && ageMs != null && ageMs <= STALE_MS && p != null && p.valid
        if (live && nowMs - lastPointMs >= intervalMs) {
            lastPointMs = nowMs
            out += TrackEvent.Point(id, point(nowMs, t, p!!, ground, pilot))
        }
        return out
    }

    /** Ends the open flight, if any (for example when the screen switches between the demo drone and the real one). */
    fun end(): TrackEvent.Ended? = currentId?.let { currentId = null; TrackEvent.Ended(it) }

    private fun point(nowMs: Long, t: Telemetry, p: LatLon, g: SurveyGround, pilot: LatLon?) = TrackSample(
        epochMs = nowMs, lat = p.lat, lon = p.lon, heightM = t.heightM,
        altitudeMslM = t.heightM?.let { h -> g.groundAtHomeM?.let { it + g.takeoffAboveGroundM + h } },
        velN = t.velN, velE = t.velE, velD = t.velD,
        yawDeg = t.aircraftYawDeg, pitchDeg = t.aircraftPitchDeg, rollDeg = t.aircraftRollDeg, gimbalPitchDeg = t.gimbalPitchDeg,
        batteryPct = t.batteryPct, voltageMv = t.batteryVoltageMv, currentMa = t.batteryCurrentMa, batteryTempC = t.batteryTempC,
        cellsMv = t.batteryCellsMv.orEmpty(), satellites = t.satellites, gpsLevel = t.gpsLevel,
        uplinkPct = t.uplinkPct, downlinkPct = t.downlinkPct, flightMode = t.flightMode, flying = t.flying, recording = t.recording,
        home = t.home?.takeIf { t.homeSet && it.valid }, droneType = t.model.label, planeName = t.modelName ?: t.model.label,
        pilot = pilot?.takeIf { it.valid }, link = t.link,
    )

    companion object {
        /** Five points a second. */
        const val INTERVAL_MS = 200L
        const val END_AFTER_MS = 10_000L
        const val LOST_LINK_MS = 5 * 60_000L
        const val STALE_MS = 2_000L
    }
}

/**
 * The flight track file: Litchi's V2 CSV log layout (column names and units as Litchi writes them), plus the kit's own
 * altitude above sea level. One header line, then one line per point, so a flight is saved by appending lines.
 * Airdata takes Litchi V2 logs whose file name has "v2" in it ([exportName]).
 */
object FlightTrackCsv {
    /** Both drones have two (Mini 2) or three (Air 2) cells. */
    const val CELLS = 3

    /**
     * The kit's own link columns, after Litchi's (Airdata reads by column name; whether it ignores extra columns is
     * unconfirmed). The PC planner's flight import reads these to set real signal against its estimate: docs/FLIGHT_IMPORT.md.
     */
    val LINK_COLUMNS: List<String> = listOf(
        "pilot_latitude", "pilot_longitude", "videoBitrate(Mbps)", "linkBand", "linkChannel", "interference(dBm)",
        "interferenceFreq(MHz)", "noiseFloor(dBm)", "linkWarnings",
    )

    val HEADER: List<String> = listOf(
        "latitude", "longitude", "altitude(m)", "speed(m/s)", "distance(m)", "velocityX(m/s)", "velocityY(m/s)", "velocityZ(m/s)",
        "pitch(deg)", "roll(deg)", "yaw(deg)", "gimbalPitch(deg)", "remainPowerPercent", "currentVoltage", "currentCurrent",
        "batteryTemperature(c)",
    ) + (1..CELLS).map { "Battery_Cell$it" } + listOf(
        "satellites", "gpslevel", "uplinkSignalQuality", "downlinkSignalQuality", "flightmode", "isflying", "isTakingVideo",
        "home_latitude", "home_longitude", "altitudeMsl(m)", "time(millisecond)", "datetime(utc)", "datetime(local)", "dronetype", "planename",
    ) + LINK_COLUMNS


    private val DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    fun headerLine(): String = HEADER.joinToString(",") + "\r\n"

    /** One CSV line for [p]; [startEpochMs] is the flight's start, for Litchi's time(millisecond). */
    fun line(p: TrackSample, startEpochMs: Long, zone: ZoneId): String {
        val at = Instant.ofEpochMilli(p.epochMs)
        val cells = listOf(
            f(p.lat, 7), f(p.lon, 7), f(p.heightM, 2), f(p.speedMs, 2), f(p.distanceFromHomeM, 1), f(p.velN, 2), f(p.velE, 2), f(p.velD, 2),
            f(p.pitchDeg, 1), f(p.rollDeg, 1), f(p.yawDeg, 1), f(p.gimbalPitchDeg, 1), i(p.batteryPct), i(p.voltageMv), i(p.currentMa),
            f(p.batteryTempC, 1),
        ) + (0 until CELLS).map { i(p.cellsMv.getOrNull(it)) } + listOf(
            i(p.satellites), i(p.gpsLevel), i(p.uplinkPct), i(p.downlinkPct), p.flightMode.orEmpty(), b(p.flying), b(p.recording),
            f(p.home?.lat, 7), f(p.home?.lon, 7), f(p.altitudeMslM, 2), (p.epochMs - startEpochMs).toString(),
            DT.withZone(java.time.ZoneOffset.UTC).format(at), DT.withZone(zone).format(at), p.droneType, p.planeName,
            f(p.pilot?.lat, 7), f(p.pilot?.lon, 7), f(p.link?.videoMbps, 1), p.link?.band.orEmpty(), i(p.link?.channel),
            i(p.link?.interferenceDbm), f(p.link?.interferenceMhz, 1), f(p.link?.noiseFloorDbm, 1), p.link?.warnings.orEmpty().joinToString(" "),
        )
        return cells.joinToString(",") { SurveyRecords.csvCell(it) } + "\r\n"
    }

    /** The name Airdata expects for a Litchi log: DroneSurvey-2026-12-28_15-04-05_v2.csv (local time). */
    fun exportName(startEpochMs: Long, zone: ZoneId): String =
        "DroneSurvey-" + DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(zone).format(Instant.ofEpochMilli(startEpochMs)) + "_v2.csv"

    /** Further than this from [links]'s place, a track isn't read past its first point. */
    private const val LINKS_NEAR_M = 2_000.0
    /** The pilot's position is believed only this close to the home point, which the drone's own GPS recorded. */
    private const val PILOT_HOME_M = 100.0

    /**
     * The link records in one saved track, one a second, for a controller near [near]: the seconds in the air with the pilot's
     * position, the drone's and at least one direction of the link. Anything missing leaves that second out.
     */
    fun links(lines: Sequence<String>, startEpochMs: Long, near: LatLon): List<PastLink> {
        val out = ArrayList<PastLink>()
        var col: Map<String, Int>? = null
        var n = 0
        for (line in lines) {
            val c = col
            if (c == null) { col = cells(line.trimEnd()).withIndex().associate { it.value to it.index }; continue }
            if (n++ % 5 != 0) continue
            val v = cells(line.trimEnd())
            fun s(k: String) = c[k]?.let { v.getOrNull(it) }?.takeIf { it.isNotEmpty() }
            fun at(la: String, lo: String) = s(la)?.toDoubleOrNull()?.let { a -> s(lo)?.toDoubleOrNull()?.let { b -> LatLon(a, b) } }?.takeIf { it.valid }
            val pilot = at("pilot_latitude", "pilot_longitude") ?: continue
            if (Geo.distanceM(pilot, near) > LINKS_NEAR_M) return out
            val home = at("home_latitude", "home_longitude") ?: continue
            val drone = at("latitude", "longitude") ?: continue
            val pct = RadioLive.pct(s("uplinkSignalQuality")?.toIntOrNull(), s("downlinkSignalQuality")?.toIntOrNull()) ?: continue
            val t = s("time(millisecond)")?.toLongOrNull() ?: continue
            val type = s("dronetype") ?: continue
            if (s("isflying") != "1" || Geo.distanceM(pilot, home) > PILOT_HOME_M || Geo.distanceM(pilot, drone) < 20.0) continue
            out += PastLink(startEpochMs, startEpochMs + t, pilot, drone, pct, type, s("linkBand"))
        }
        return out
    }

    /** One CSV line's cells, as [SurveyRecords.csvCell] writes them. */
    private fun cells(line: String): List<String> {
        val out = ArrayList<String>(); val b = StringBuilder()
        var quoted = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                quoted && ch == '"' && line.getOrNull(i + 1) == '"' -> { b.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> { out += b.toString(); b.setLength(0) }
                else -> b.append(ch)
            }
            i++
        }
        return out + b.toString()
    }

    private fun f(d: Double?, decimals: Int) = d?.takeIf { it.isFinite() }?.let { SurveyRecords.fmt(it, decimals) } ?: ""
    private fun i(v: Int?) = v?.toString() ?: ""
    private fun b(v: Boolean) = if (v) "1" else "0"
}
