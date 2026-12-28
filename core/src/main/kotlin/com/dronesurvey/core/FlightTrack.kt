package com.dronesurvey.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The flight track log (idea from Litchi's flight logs): the drone's position, heights, speed, attitude, battery and signal
 * a few times a second for the whole flight, from motors on to motors off. Read only: nothing here talks to the drone.
 * A flight is stored as one CSV in Litchi's V2 log layout ([FlightTrackCsv]), so Airdata and Open DroneLog can read it,
 * and can also be exported as GPX or KML.
 */
data class TrackPoint(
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
) {
    val speedMs: Double get() = kotlin.math.hypot(velN, velE)
    val distanceFromHomeM: Double? get() = home?.takeIf { it.valid }?.let { Geo.distanceM(it, LatLon(lat, lon)) }
}

sealed interface TrackEvent {
    data class Started(val id: String, val startEpochMs: Long) : TrackEvent
    data class Point(val id: String, val point: TrackPoint) : TrackEvent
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

    fun observe(nowMs: Long, t: Telemetry, ageMs: Long?, ground: SurveyGround): List<TrackEvent> {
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
            out += TrackEvent.Point(id, point(nowMs, t, p!!, ground))
        }
        return out
    }

    /** Ends the open flight, if any (for example when the screen switches between the demo drone and the real one). */
    fun end(): TrackEvent.Ended? = currentId?.let { currentId = null; TrackEvent.Ended(it) }

    private fun point(nowMs: Long, t: Telemetry, p: LatLon, g: SurveyGround) = TrackPoint(
        epochMs = nowMs, lat = p.lat, lon = p.lon, heightM = t.heightM,
        altitudeMslM = t.heightM?.let { h -> g.groundAtHomeM?.let { it + g.takeoffAboveGroundM + h } },
        velN = t.velN, velE = t.velE, velD = t.velD,
        yawDeg = t.aircraftYawDeg, pitchDeg = t.aircraftPitchDeg, rollDeg = t.aircraftRollDeg, gimbalPitchDeg = t.gimbalPitchDeg,
        batteryPct = t.batteryPct, voltageMv = t.batteryVoltageMv, currentMa = t.batteryCurrentMa, batteryTempC = t.batteryTempC,
        cellsMv = t.batteryCellsMv.orEmpty(), satellites = t.satellites, gpsLevel = t.gpsLevel,
        uplinkPct = t.uplinkPct, downlinkPct = t.downlinkPct, flightMode = t.flightMode, flying = t.flying, recording = t.recording,
        home = t.home?.takeIf { t.homeSet && it.valid }, droneType = t.model.label, planeName = t.modelName ?: t.model.label,
    )

    companion object {
        /** Five points a second. */
        const val INTERVAL_MS = 200L
        const val END_AFTER_MS = 10_000L
        const val LOST_LINK_MS = 5 * 60_000L
        const val STALE_MS = 2_000L
    }
}

/** How long, how high, how far: the line shown for each flight in the list. */
data class TrackSummary(val startEpochMs: Long, val durationMs: Long, val points: Int, val maxHeightM: Double?, val maxDistanceM: Double?, val travelledM: Double)

/**
 * The flight track file: Litchi's V2 CSV log layout (column names and units as Litchi writes them), plus the kit's own
 * altitude above sea level. One header line, then one line per point, so a flight is saved by appending lines.
 * Airdata takes Litchi V2 logs whose file name has "v2" in it ([exportName]).
 */
object FlightTrackCsv {
    /** Both drones have two (Mini 2) or three (Air 2) cells. */
    const val CELLS = 3

    val HEADER: List<String> = listOf(
        "latitude", "longitude", "altitude(m)", "speed(m/s)", "distance(m)", "velocityX(m/s)", "velocityY(m/s)", "velocityZ(m/s)",
        "pitch(deg)", "roll(deg)", "yaw(deg)", "gimbalPitch(deg)", "remainPowerPercent", "currentVoltage", "currentCurrent",
        "batteryTemperature(c)",
    ) + (1..CELLS).map { "Battery_Cell$it" } + listOf(
        "satellites", "gpslevel", "uplinkSignalQuality", "downlinkSignalQuality", "flightmode", "isflying", "isTakingVideo",
        "home_latitude", "home_longitude", "altitudeMsl(m)", "time(millisecond)", "datetime(utc)", "datetime(local)", "dronetype", "planename",
    )

    private val DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    fun headerLine(): String = HEADER.joinToString(",") + "\r\n"

    /** One CSV line for [p]; [startEpochMs] is the flight's start, for Litchi's time(millisecond). */
    fun line(p: TrackPoint, startEpochMs: Long, zone: ZoneId): String {
        val at = Instant.ofEpochMilli(p.epochMs)
        val cells = listOf(
            f(p.lat, 7), f(p.lon, 7), f(p.heightM, 2), f(p.speedMs, 2), f(p.distanceFromHomeM, 1), f(p.velN, 2), f(p.velE, 2), f(p.velD, 2),
            f(p.pitchDeg, 1), f(p.rollDeg, 1), f(p.yawDeg, 1), f(p.gimbalPitchDeg, 1), i(p.batteryPct), i(p.voltageMv), i(p.currentMa),
            f(p.batteryTempC, 1),
        ) + (0 until CELLS).map { i(p.cellsMv.getOrNull(it)) } + listOf(
            i(p.satellites), i(p.gpsLevel), i(p.uplinkPct), i(p.downlinkPct), p.flightMode.orEmpty(), b(p.flying), b(p.recording),
            f(p.home?.lat, 7), f(p.home?.lon, 7), f(p.altitudeMslM, 2), (p.epochMs - startEpochMs).toString(),
            DT.withZone(java.time.ZoneOffset.UTC).format(at), DT.withZone(zone).format(at), p.droneType, p.planeName,
        )
        return cells.joinToString(",") { SurveyRecords.csvCell(it) } + "\r\n"
    }

    /** Reads a track file this app wrote back into points. Lines that can't be read (a half-written last line) are skipped. */
    fun parse(text: String): List<TrackPoint> {
        val lines = text.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() }.toList()
        if (lines.isEmpty()) return emptyList()
        val col = split(lines[0]).withIndex().associate { (i, n) -> n to i }
        return lines.drop(1).mapNotNull { line -> runCatching { point(split(line), col) }.getOrNull() }
    }

    private fun point(c: List<String>, col: Map<String, Int>): TrackPoint? {
        fun s(n: String) = col[n]?.let { c.getOrNull(it) }.orEmpty()
        fun d(n: String) = s(n).toDoubleOrNull()
        fun n(n: String) = s(n).toIntOrNull()
        val lat = d("latitude") ?: return null
        val lon = d("longitude") ?: return null
        val utc = java.time.LocalDateTime.parse(s("datetime(utc)"), DT).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        val hLat = d("home_latitude"); val hLon = d("home_longitude")
        return TrackPoint(
            epochMs = utc, lat = lat, lon = lon, heightM = d("altitude(m)"), altitudeMslM = d("altitudeMsl(m)"),
            velN = d("velocityX(m/s)") ?: 0.0, velE = d("velocityY(m/s)") ?: 0.0, velD = d("velocityZ(m/s)") ?: 0.0,
            yawDeg = d("yaw(deg)"), pitchDeg = d("pitch(deg)"), rollDeg = d("roll(deg)"), gimbalPitchDeg = d("gimbalPitch(deg)"),
            batteryPct = n("remainPowerPercent"), voltageMv = n("currentVoltage"), currentMa = n("currentCurrent"), batteryTempC = d("batteryTemperature(c)"),
            cellsMv = (1..CELLS).mapNotNull { n("Battery_Cell$it") }, satellites = n("satellites"), gpsLevel = n("gpslevel"),
            uplinkPct = n("uplinkSignalQuality"), downlinkPct = n("downlinkSignalQuality"), flightMode = s("flightmode").ifEmpty { null },
            flying = s("isflying") == "1", recording = s("isTakingVideo") == "1",
            home = if (hLat != null && hLon != null) LatLon(hLat, hLon) else null, droneType = s("dronetype"), planeName = s("planename"),
        )
    }

    /** Splits one CSV line, honouring quotes ("" inside quotes is a quote). */
    internal fun split(line: String): List<String> {
        val out = ArrayList<String>(); val cur = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                q && ch == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                ch == '"' -> q = !q
                ch == ',' && !q -> { out += cur.toString(); cur.clear() }
                else -> cur.append(ch)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    fun summary(points: List<TrackPoint>): TrackSummary? {
        if (points.isEmpty()) return null
        val travelled = points.zipWithNext { a, b -> Geo.distanceM(LatLon(a.lat, a.lon), LatLon(b.lat, b.lon)) }.sum()
        return TrackSummary(points.first().epochMs, points.last().epochMs - points.first().epochMs, points.size,
            points.mapNotNull { it.heightM }.maxOrNull(), points.mapNotNull { it.distanceFromHomeM }.maxOrNull(), travelled)
    }

    /** GPX 1.1 track. Elevation (above sea level) only where it is known; never the height above takeoff. */
    fun gpx(points: List<TrackPoint>, name: String): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"DroneSurvey\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n<trk><name>").append(esc(name)).append("</name><trkseg>\n")
        for (p in points) {
            sb.append("<trkpt lat=\"").append(f(p.lat, 7)).append("\" lon=\"").append(f(p.lon, 7)).append("\">")
            p.altitudeMslM?.let { sb.append("<ele>").append(f(it, 2)).append("</ele>") }
            sb.append("<time>").append(Instant.ofEpochMilli(p.epochMs)).append("</time></trkpt>\n")
        }
        return sb.append("</trkseg></trk>\n</gpx>\n").toString()
    }

    /** KML line. Absolute heights when every point has its height above sea level; otherwise drawn on the ground. */
    fun kml(points: List<TrackPoint>, name: String): String {
        val absolute = points.isNotEmpty() && points.all { it.altitudeMslM != null }
        val coords = points.joinToString(" ") { p -> f(p.lon, 7) + "," + f(p.lat, 7) + if (absolute) "," + f(p.altitudeMslM, 2) else "" }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>" + esc(name) +
            "</name><Placemark><name>" + esc(name) + "</name><Style><LineStyle><color>ff00a5ff</color><width>3</width></LineStyle></Style><LineString>" +
            (if (absolute) "<altitudeMode>absolute</altitudeMode>" else "<tessellate>1</tessellate><altitudeMode>clampToGround</altitudeMode>") +
            "<coordinates>" + coords + "</coordinates></LineString></Placemark></Document></kml>\n"
    }

    /** The name Airdata expects for a Litchi log: DroneSurvey-2026-12-28_15-04-05_v2.csv (local time). */
    fun exportName(startEpochMs: Long, zone: ZoneId, ext: String): String =
        "DroneSurvey-" + DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(zone).format(Instant.ofEpochMilli(startEpochMs)) +
            (if (ext == "csv") "_v2" else "") + "." + ext

    private fun f(d: Double?, decimals: Int) = d?.takeIf { it.isFinite() }?.let { SurveyRecords.fmt(it, decimals) } ?: ""
    private fun i(v: Int?) = v?.toString() ?: ""
    private fun b(v: Boolean) = if (v) "1" else "0"
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
