package com.dronesurvey.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One moment of a saved flight. Heights in metres above the takeoff point, as the drone reports them. */
data class LogPoint(
    val tMs: Long, val position: LatLon, val heightM: Double?, val speedMs: Double, val climbMs: Double,
    val batteryPct: Int?, val yawDeg: Double?, val pitchDeg: Double?, val homeDistM: Double?,
)

/** One photo: where the drone was and the patch of ground the picture covered (on flat ground at the takeoff height). */
data class PhotoRecord(val tMs: Long, val position: LatLon, val heightM: Double?, val yawDeg: Double?, val pitchDeg: Double?, val footprint: List<LatLon>, val center: LatLon?)

data class FlightLog(val id: String, val startMs: Long, val points: List<LogPoint>, val photos: List<PhotoRecord>, val model: String = "") {
    val durationSec: Int get() = if (points.size < 2) 0 else ((points.last().tMs - points.first().tMs) / 1000).toInt()
    val maxHeightM: Double? get() = points.mapNotNull { it.heightM }.maxOrNull()
    val maxHomeDistM: Double? get() = points.mapNotNull { it.homeDistM }.maxOrNull()
    val pathLengthM: Double get() = points.zipWithNext { a, b -> Geo.distanceM(a.position, b.position) }.sum()
}

/**
 * Collects a flight while it happens: a point when the drone has moved [minDistM] or [maxGapMs] has passed, so a hover
 * doesn't fill the file and a long straight leg still gets points. Starts on take-off, ends on landing (the app decides).
 */
class FlightLogRecorder(val id: String, val startMs: Long, private val model: String = "", private val minDistM: Double = 2.0, private val maxGapMs: Long = 5000) {
    private val points = ArrayList<LogPoint>()
    private val photos = ArrayList<PhotoRecord>()

    /** Adds the snapshot if it says something new; returns true if it was kept. */
    fun add(t: Telemetry, nowMs: Long): Boolean {
        val p = t.position?.takeIf { it.valid } ?: return false
        val last = points.lastOrNull()
        if (last != null && nowMs <= last.tMs) return false
        if (last != null && Geo.distanceM(last.position, p) < minDistM && nowMs - last.tMs < maxGapMs) return false
        points += LogPoint(nowMs, p, t.heightM, t.horizontalSpeedMs, t.verticalSpeedMs, t.batteryPct, t.aircraftYawDeg, t.gimbalPitchDeg, t.distanceFromHomeM)
        return true
    }

    fun addPhoto(t: Telemetry, footprint: Footprint?, nowMs: Long): PhotoRecord? {
        val p = t.position?.takeIf { it.valid } ?: return null
        return PhotoRecord(nowMs, p, t.heightM, t.gimbalYawDeg ?: t.aircraftYawDeg, t.gimbalPitchDeg, footprint?.outline.orEmpty(), footprint?.center).also { photos += it }
    }

    fun snapshot() = FlightLog(id, startMs, points.toList(), photos.toList(), model)
}

/** Saving and exporting flight logs. The app's own file format is the CSV export plus a photos section, so one file does both. */
object FlightLogFormat {
    private const val POINTS = "time_utc,unix_ms,lat,lon,height_ft,speed_mph,climb_mph,battery_pct,heading_deg,gimbal_pitch_deg,from_home_ft"
    private const val PHOTOS = "# photos: unix_ms,lat,lon,height_ft,heading_deg,gimbal_pitch_deg,center_lat,center_lon,footprint(lat lon;...)"
    private const val FT = 3.28084
    private const val MPH = 2.23694

    private fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))
    private fun n(v: Double?, digits: Int = 1) = v?.let { String.format(Locale.US, "%.${digits}f", it) } ?: ""
    private fun ll(v: Double) = String.format(Locale.US, "%.7f", v)

    /** CSV that opens in a spreadsheet: one row per point, US units, then the photos as comment lines. */
    fun toCsv(log: FlightLog): String = buildString {
        append("# DroneSurvey flight log,").append(log.id).append(',').append(log.startMs).append(',').append(log.model.replace(',', ' ')).append('\n')
        append(POINTS).append('\n')
        for (p in log.points) {
            append(iso(p.tMs)).append(',').append(p.tMs).append(',').append(ll(p.position.lat)).append(',').append(ll(p.position.lon)).append(',')
            append(n(p.heightM?.times(FT))).append(',').append(n(p.speedMs * MPH)).append(',').append(n(p.climbMs * MPH)).append(',')
            append(p.batteryPct?.toString() ?: "").append(',').append(n(p.yawDeg, 0)).append(',').append(n(p.pitchDeg, 0)).append(',').append(n(p.homeDistM?.times(FT), 0)).append('\n')
        }
        if (log.photos.isNotEmpty()) {
            append(PHOTOS).append('\n')
            for (ph in log.photos) {
                append("#P,").append(ph.tMs).append(',').append(ll(ph.position.lat)).append(',').append(ll(ph.position.lon)).append(',')
                append(n(ph.heightM?.times(FT))).append(',').append(n(ph.yawDeg, 0)).append(',').append(n(ph.pitchDeg, 0)).append(',')
                append(ph.center?.let { ll(it.lat) } ?: "").append(',').append(ph.center?.let { ll(it.lon) } ?: "").append(',')
                append(ph.footprint.joinToString(";") { ll(it.lat) + " " + ll(it.lon) }).append('\n')
            }
        }
    }

    /** Reads back what [toCsv] wrote. Rows it can't read are skipped, so one bad line doesn't lose the flight. */
    fun fromCsv(text: String): FlightLog? {
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        val head = lines.firstOrNull()?.takeIf { it.startsWith("# DroneSurvey flight log,") }?.split(',') ?: return null
        val id = head.getOrNull(1) ?: return null
        val start = head.getOrNull(2)?.toLongOrNull() ?: return null
        val model = head.getOrNull(3).orEmpty()
        fun d(s: String?) = s?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
        val points = ArrayList<LogPoint>()
        val photos = ArrayList<PhotoRecord>()
        for (line in lines.drop(1)) {
            if (line.startsWith("#P,")) {
                val c = line.split(',')
                runCatching {
                    val fp = c.getOrNull(9).orEmpty().split(';').mapNotNull { pair -> pair.trim().split(' ').takeIf { it.size == 2 }?.let { LatLon(it[0].toDouble(), it[1].toDouble()) } }
                    val cl = d(c.getOrNull(7)); val co = d(c.getOrNull(8))
                    photos += PhotoRecord(c[1].toLong(), LatLon(c[2].toDouble(), c[3].toDouble()), d(c[4])?.div(FT), d(c[5]), d(c[6]), fp, if (cl != null && co != null) LatLon(cl, co) else null)
                }
                continue
            }
            if (line.startsWith("#") || line.startsWith("time_utc")) continue
            val c = line.split(',')
            if (c.size < 11) continue
            runCatching {
                points += LogPoint(c[1].toLong(), LatLon(c[2].toDouble(), c[3].toDouble()), d(c[4])?.div(FT), (d(c[5]) ?: 0.0) / MPH, (d(c[6]) ?: 0.0) / MPH,
                    c[7].toIntOrNull(), d(c[8]), d(c[9]), d(c[10])?.div(FT))
            }
        }
        return FlightLog(id, start, points, photos, model)
    }

    /** GPX track (Gaia, CalTopo, Strava...). GPX wants elevation above sea level, so it's only written when the takeoff ground height is known. */
    fun toGpx(log: FlightLog, takeoffGroundM: Double? = null): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<gpx version="1.1" creator="DroneSurvey" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        append("<trk><name>").append(esc(title(log))).append("</name><trkseg>\n")
        for (p in log.points) {
            append("""<trkpt lat="${ll(p.position.lat)}" lon="${ll(p.position.lon)}">""")
            if (takeoffGroundM != null && p.heightM != null) append("<ele>").append(n(takeoffGroundM + p.heightM, 1)).append("</ele>")
            append("<time>").append(iso(p.tMs)).append("</time></trkpt>\n")
        }
        append("</trkseg></trk>\n")
        for ((i, ph) in log.photos.withIndex()) {
            append("""<wpt lat="${ll(ph.position.lat)}" lon="${ll(ph.position.lon)}"><time>${iso(ph.tMs)}</time><name>Photo ${i + 1}</name></wpt>""").append('\n')
        }
        append("</gpx>\n")
    }

    /** KML for Google Earth or CalTopo: the path (heights relative to the ground), each photo's spot and the ground it covered. */
    fun toKml(log: FlightLog): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>""").append(esc(title(log))).append("</name>\n")
        append("<Style id=\"path\"><LineStyle><color>ffffdf19</color><width>3</width></LineStyle></Style>\n")
        append("<Style id=\"patch\"><LineStyle><color>ff47daff</color><width>1</width></LineStyle><PolyStyle><color>4047daff</color></PolyStyle></Style>\n")
        if (log.points.size >= 2) {
            append("<Placemark><name>Flight path</name><styleUrl>#path</styleUrl><LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>\n")
            for (p in log.points) append(ll(p.position.lon)).append(',').append(ll(p.position.lat)).append(',').append(n(p.heightM ?: 0.0, 1)).append('\n')
            append("</coordinates></LineString></Placemark>\n")
        }
        if (log.photos.isNotEmpty()) {
            append("<Folder><name>Photos</name>\n")
            for ((i, ph) in log.photos.withIndex()) {
                append("<Placemark><name>Photo ${i + 1}</name><TimeStamp><when>${iso(ph.tMs)}</when></TimeStamp><Point><coordinates>")
                append(ll(ph.position.lon)).append(',').append(ll(ph.position.lat)).append("</coordinates></Point></Placemark>\n")
                if (ph.footprint.size >= 3) {
                    append("<Placemark><name>Photo ${i + 1} ground</name><styleUrl>#patch</styleUrl><Polygon><outerBoundaryIs><LinearRing><coordinates>")
                    (ph.footprint + ph.footprint.first()).forEach { append(ll(it.lon)).append(',').append(ll(it.lat)).append(",0 ") }
                    append("</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>\n")
                }
            }
            append("</Folder>\n")
        }
        append("</Document></kml>\n")
    }

    fun title(log: FlightLog): String =
        "Flight " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(log.startMs)) + if (log.model.isNotBlank()) " (${log.model})" else ""

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
