package com.dronesurvey.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** What was captured. [id] is what goes in the files; it never changes. */
enum class CaptureKind(val id: String, val label: String) {
    PHOTO("photo", "Photo"),
    VIDEO_START("video_start", "Video start"),
    VIDEO_STOP("video_stop", "Video stop");

    companion object { fun of(id: String?): CaptureKind? = entries.firstOrNull { it.id == id } }
}

/**
 * One survey record: where the drone was and which way its camera pointed when a photo was taken or a video started or
 * stopped from this app. Kept on the phone only. Every value the drone didn't give is null; nothing is guessed (a missing
 * height above ground stays null, never 0). [flags] say what was weak or missing.
 */
data class SurveyRecord(
    val id: String,
    val epochMs: Long,
    val kind: CaptureKind,
    val demo: Boolean,
    val appVersion: String?,
    val droneModel: String,
    /** "PHOTO" or "VIDEO": the mode the camera was in. */
    val cameraMode: String,
    /** The photo or video mode picked on the drone (PHOTO_SINGLE, VIDEO_NORMAL...), when known. */
    val cameraSetting: String?,
    val position: LatLon?,
    /** Height above the take-off point, as the drone reports it. */
    val heightAboveTakeoffM: Double?,
    /** Height above the ground under the drone; null unless the ground heights at home and under the drone are both known. */
    val heightAboveGroundM: Double?,
    /** The pilot's setting for how far the take-off spot is above the ground (a deck or roof). */
    val takeoffAboveGroundM: Double,
    /** Ground heights (USGS lidar) at home and under the drone, metres above sea level, when known. */
    val groundAtHomeM: Double?,
    val groundBelowM: Double?,
    val home: LatLon?,
    /** Compass direction of the camera axis: the gimbal's when it reports one, else the aircraft's ([headingSource] says which). */
    val cameraHeadingDeg: Double?,
    val headingSource: String?,
    /** Camera tilt: 0 level, -90 straight down. [gimbalPitchSource] is "reported" (by the gimbal) or "commanded" (last tilt asked for). */
    val gimbalPitchDeg: Double?,
    val gimbalPitchSource: String?,
    val aircraftYawDeg: Double?,
    val aircraftPitchDeg: Double?,
    val aircraftRollDeg: Double?,
    val hfovDeg: Double?,
    val vfovDeg: Double?,
    /** Where the middle of the picture meets the ground (flat ground at [heightAboveGroundM], or the take-off ground). */
    val groundCenter: LatLon?,
    val groundCenterDistanceM: Double?,
    /** The patch of ground in the picture, as on the map; empty when none could be drawn. */
    val footprint: List<LatLon>,
    val footprintClipped: Boolean?,
    val gpsLevel: Int?,
    val satellites: Int?,
    val flags: List<String>,
    /** The drone's own file names for this capture (a RAW + JPEG photo has two), when the drone reported them. */
    val droneFiles: List<String> = emptyList(),
    val droneFileIndex: Int? = null,
    /** The digital zoom the camera confirmed at the capture (1.0 = none); null when it wasn't known (a change in flight, or an older record). */
    val zoomFactor: Double? = null,
    /** Full survey mode: the survey info, photo number and field tags given at the capture (core SurveyMode). */
    val job: SurveyJob? = null,
    val photoNumber: Int? = null,
    val tags: List<String> = emptyList(),
) {
    val timeUtc: String get() = SurveyRecords.isoUtc(epochMs)
}

/** What the screen knows about the ground for a capture: the same values the map footprint uses. */
data class SurveyGround(val takeoffAboveGroundM: Double = 0.0, val groundAtHomeM: Double? = null, val groundBelowM: Double? = null)

object SurveyRecords {
    const val SCHEMA_VERSION = 1

    /** A drone file name reported later than this after a capture isn't matched to it. */
    const val FILE_MATCH_MS = 5_000L

    // data-quality flags, as written in the files
    const val FLAG_DEMO = "demo"
    const val FLAG_SIMULATOR = "simulator"
    const val FLAG_NOT_CONNECTED = "not_connected"
    const val FLAG_STATE_NOT_FRESH = "state_not_fresh"
    const val FLAG_NO_POSITION = "no_position"
    const val FLAG_HEIGHT_UNKNOWN = "height_unknown"
    const val FLAG_AGL_UNKNOWN = "height_above_ground_unknown"
    const val FLAG_FLAT_GROUND = "ground_center_assumes_takeoff_ground_level"
    const val FLAG_PITCH_NOT_REPORTED = "gimbal_pitch_not_reported"
    const val FLAG_PITCH_COMMANDED = "gimbal_pitch_is_last_commanded"
    const val FLAG_HEADING_FROM_AIRCRAFT = "heading_from_aircraft"
    const val FLAG_HEADING_UNKNOWN = "heading_unknown"
    const val FLAG_GPS_UNKNOWN = "gps_level_none_or_unknown"
    const val FLAG_GPS_WEAK = "gps_weak"
    const val FLAG_ABOVE_HORIZON = "camera_at_or_above_horizon"
    const val FLAG_FOOTPRINT_CLIPPED = "footprint_cut_at_range_limit"
    const val FLAG_INTERVAL = "timed_shot_series"
    /** The digital zoom wasn't confirmed at the capture, so no field of view or footprint is claimed. */
    const val FLAG_ZOOM_UNKNOWN = "zoom_unknown"

    private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    fun isoUtc(epochMs: Long): String = ISO.format(Instant.ofEpochMilli(epochMs))

    /**
     * Builds the record for a capture from the telemetry at that moment. The camera pose and footprint are worked out exactly
     * as the map does it (same ground offset, same footprint maths), so the record matches what the screen showed.
     */
    fun build(
        id: String, epochMs: Long, kind: CaptureKind, t: Telemetry, ground: SurveyGround, demo: Boolean,
        cameraSetting: String? = null, appVersion: String? = null, extraFlags: List<String> = emptyList(),
        /** The zoom the camera confirmed ([ZoomFlow.factor]); null while uncertain, when no field of view or footprint is claimed. */
        zoomFactor: Double? = 1.0,
    ): SurveyRecord {
        val pos = t.position?.takeIf { it.valid }
        val home = t.home?.takeIf { it.valid }
        val gHome = ground.groundAtHomeM?.takeIf { it.isFinite() }
        val gBelow = ground.groundBelowM?.takeIf { it.isFinite() }
        val terrainKnown = gHome != null && gBelow != null
        val h = t.heightM?.takeIf { it.isFinite() }
        val agl = if (h != null && terrainKnown) GroundHeight.aboveGroundM(h, ground.takeoffAboveGroundM, gHome, gBelow) else null

        val model = if (t.model == DroneModel.OTHER) DroneModel.MINI_2 else t.model
        val zoom = zoomFactor?.takeIf { it.isFinite() && it >= 1.0 }
        // the zoomed field of view, as the map uses it; none while the zoom is uncertain (the map hides its footprint then too)
        val fov = zoom?.let { CameraFov.of(model, t.cameraMode).zoomed(it) }
        val pose = h?.let { t.cameraPose(GroundHeight.groundOffsetM(it, ground.takeoffAboveGroundM, gHome, gBelow)) }
        // as on the map: no footprint while the tilt or the zoom is unknown, since guessing would claim the wrong area
        val fp = if (fov == null) null else pose?.takeIf { t.gimbalPitchDeg != null }?.let { FootprintCalc.compute(it, fov) }
        val center = fp?.center
        val gimbalYaw = t.gimbalYawDeg?.takeIf { it.isFinite() }
        val acYaw = t.aircraftYawDeg?.takeIf { it.isFinite() }
        val heading = (gimbalYaw ?: acYaw)?.let { Geo.norm360(it) }

        val flags = buildList {
            if (demo) add(FLAG_DEMO)
            if (t.simulatorActive) add(FLAG_SIMULATOR)
            if (!t.connected) add(FLAG_NOT_CONNECTED)
            if (!t.stateFresh) add(FLAG_STATE_NOT_FRESH)
            if (pos == null) add(FLAG_NO_POSITION)
            if (h == null) add(FLAG_HEIGHT_UNKNOWN)
            if (agl == null) add(FLAG_AGL_UNKNOWN)
            if (center != null && !terrainKnown) add(FLAG_FLAT_GROUND)
            when {
                t.gimbalPitchDeg == null -> add(FLAG_PITCH_NOT_REPORTED)
                !t.gimbalPitchReported -> add(FLAG_PITCH_COMMANDED)
            }
            when {
                heading == null -> add(FLAG_HEADING_UNKNOWN)
                gimbalYaw == null -> add(FLAG_HEADING_FROM_AIRCRAFT)
            }
            when {
                t.gpsLevel == null -> add(FLAG_GPS_UNKNOWN)
                t.gpsLevel < 3 -> add(FLAG_GPS_WEAK)
            }
            if (pose != null && t.gimbalPitchDeg != null && center == null) add(FLAG_ABOVE_HORIZON)
            if (fp?.clipped == true) add(FLAG_FOOTPRINT_CLIPPED)
            if (zoom == null) add(FLAG_ZOOM_UNKNOWN)
            extraFlags.forEach { if (it !in this) add(it) }
        }
        return SurveyRecord(
            id = id, epochMs = epochMs, kind = kind, demo = demo, appVersion = appVersion,
            droneModel = t.modelName ?: t.model.label, cameraMode = t.cameraMode.name, cameraSetting = cameraSetting,
            position = pos, heightAboveTakeoffM = h, heightAboveGroundM = agl, takeoffAboveGroundM = ground.takeoffAboveGroundM,
            groundAtHomeM = gHome, groundBelowM = gBelow, home = home,
            cameraHeadingDeg = heading, headingSource = when { gimbalYaw != null -> "gimbal"; acYaw != null -> "aircraft"; else -> null },
            gimbalPitchDeg = t.gimbalPitchDeg?.takeIf { it.isFinite() },
            gimbalPitchSource = when { t.gimbalPitchDeg == null -> null; t.gimbalPitchReported -> "reported"; else -> "commanded" },
            aircraftYawDeg = acYaw?.let { Geo.norm360(it) }, aircraftPitchDeg = t.aircraftPitchDeg?.takeIf { it.isFinite() },
            aircraftRollDeg = t.aircraftRollDeg?.takeIf { it.isFinite() },
            hfovDeg = fov?.hDeg, vfovDeg = fov?.vDeg,
            groundCenter = center, groundCenterDistanceM = if (center != null && pos != null) Geo.distanceM(pos, center) else null,
            footprint = fp?.outline ?: emptyList(), footprintClipped = fp?.clipped,
            gpsLevel = t.gpsLevel, satellites = t.satellites, flags = flags, zoomFactor = zoom,
        )
    }

    /** What a drone file is, from DJI's media type name. */
    enum class FileKind { PHOTO, VIDEO, OTHER }

    fun fileKind(djiMediaType: String?): FileKind = when (djiMediaType) {
        "JPEG", "RAW_DNG", "TIFF", "PANORAMA", "SHALLOW_FOCUS", "SEQ", "TIFF_SEQ" -> FileKind.PHOTO
        "MOV", "MP4" -> FileKind.VIDEO
        else -> FileKind.OTHER
    }

    /** What to do with a file the drone just reported. */
    sealed interface FileMatch {
        /** Add the file to these records (a video's file goes on its stop record and the start before it). */
        data class Attach(val ids: List<String>) : FileMatch
        /** A photo of a running Timed shot series that no press of the shutter accounts for: make a new photo record. */
        data object NewIntervalPhoto : FileMatch
        data object Ignore : FileMatch
    }

    /**
     * Matches a file the drone reported at [nowMs] to the latest capture it belongs to: a photo to the latest photo record
     * of the last [FILE_MATCH_MS] (a burst or RAW + JPEG puts several files on one record), a video to the latest video stop
     * of the last [FILE_MATCH_MS]. While a Timed shot series runs, a photo with a new [index] is a new shot of the series,
     * not another file of the last one. [records] is newest first.
     */
    fun matchFile(records: List<SurveyRecord>, kind: FileKind, index: Int?, nowMs: Long, shootingTimed: Boolean): FileMatch {
        fun recent(r: SurveyRecord) = nowMs - r.epochMs in 0..FILE_MATCH_MS
        return when (kind) {
            FileKind.PHOTO -> {
                val last = records.firstOrNull { it.kind == CaptureKind.PHOTO && recent(it) }
                val sameShot = last != null && (!shootingTimed || last.droneFiles.isEmpty() || (index != null && last.droneFileIndex == index))
                when {
                    sameShot -> FileMatch.Attach(listOf(last!!.id))
                    shootingTimed -> FileMatch.NewIntervalPhoto
                    else -> FileMatch.Ignore
                }
            }
            FileKind.VIDEO -> {
                val i = records.indexOfFirst { it.kind == CaptureKind.VIDEO_STOP && recent(it) }
                if (i < 0) FileMatch.Ignore
                else {
                    // the start of the same recording: the next video record back, if it is a start with no file yet
                    val start = records.drop(i + 1).firstOrNull { it.kind != CaptureKind.PHOTO }
                        ?.takeIf { it.kind == CaptureKind.VIDEO_START && it.droneFiles.isEmpty() }
                    FileMatch.Attach(listOfNotNull(records[i].id, start?.id))
                }
            }
            FileKind.OTHER -> FileMatch.Ignore
        }
    }

    /** Adds one drone file name to a record, once. */
    fun withFile(r: SurveyRecord, fileName: String, index: Int?): SurveyRecord =
        if (fileName.isBlank() || fileName in r.droneFiles) r else r.copy(droneFiles = r.droneFiles + fileName, droneFileIndex = r.droneFileIndex ?: index)

    /** The short line shown on screen after a capture. Feet, like the rest of the screen. */
    fun shortLine(r: SurveyRecord): String {
        val head = r.cameraHeadingDeg?.let { String.format(java.util.Locale.US, "%03.0f°", it) } ?: "?"
        val tilt = r.gimbalPitchDeg?.let { String.format(java.util.Locale.US, "%.0f°", it) } ?: "?"
        val height = r.heightAboveGroundM?.let { Units.ft(it) + " above ground" }
            ?: r.heightAboveTakeoffM?.let { Units.ft(it) + " above take-off" } ?: "height ?"
        val number = r.photoNumber?.let { SurveyMode.label(it) + " " } ?: ""
        val tags = if (r.tags.isEmpty()) "" else " · " + r.tags.joinToString(", ") { "#$it" }
        return "$number${r.kind.label} logged · heading $head · tilt $tilt · $height$tags" + if (r.demo) " (demo)" else ""
    }

    // ---------------------------------------------------------------- JSON (one record per line)

    /**
     * The record as one JSON object. With [includeLocation] false the coordinates are left out entirely (drone position,
     * home, ground centre, footprint), not written as null, so an unknown value and a withheld one can't be confused.
     */
    fun toJson(r: SurveyRecord, includeLocation: Boolean = true): String {
        val o = JsonOut()
        o.num("schema_version", SCHEMA_VERSION)
        o.str("id", r.id); o.str("time_utc", r.timeUtc); o.num("epoch_ms", r.epochMs); o.str("kind", r.kind.id); o.bool("demo", r.demo)
        o.str("app_version", r.appVersion); o.str("drone_model", r.droneModel); o.str("camera_mode", r.cameraMode); o.str("camera_setting", r.cameraSetting)
        if (includeLocation) { o.dec("lat", r.position?.lat, 7); o.dec("lon", r.position?.lon, 7) }
        o.dec("height_above_takeoff_m", r.heightAboveTakeoffM, 2); o.dec("height_above_ground_m", r.heightAboveGroundM, 2)
        o.dec("takeoff_above_ground_m", r.takeoffAboveGroundM, 2); o.dec("ground_at_home_m", r.groundAtHomeM, 2); o.dec("ground_below_m", r.groundBelowM, 2)
        if (includeLocation) { o.dec("home_lat", r.home?.lat, 7); o.dec("home_lon", r.home?.lon, 7) }
        o.dec("camera_heading_deg", r.cameraHeadingDeg, 2); o.str("heading_source", r.headingSource)
        o.dec("gimbal_pitch_deg", r.gimbalPitchDeg, 2); o.str("gimbal_pitch_source", r.gimbalPitchSource)
        o.dec("aircraft_yaw_deg", r.aircraftYawDeg, 2); o.dec("aircraft_pitch_deg", r.aircraftPitchDeg, 2); o.dec("aircraft_roll_deg", r.aircraftRollDeg, 2)
        o.dec("hfov_deg", r.hfovDeg, 2); o.dec("vfov_deg", r.vfovDeg, 2); o.dec("zoom_factor", r.zoomFactor, 2)
        if (includeLocation) { o.dec("ground_center_lat", r.groundCenter?.lat, 7); o.dec("ground_center_lon", r.groundCenter?.lon, 7) }
        o.dec("ground_center_distance_m", r.groundCenterDistanceM, 1)
        if (includeLocation) o.raw("footprint", r.footprint.joinToString(",", "[", "]") { "[" + fmt(it.lat, 7) + "," + fmt(it.lon, 7) + "]" })
        o.bool("footprint_clipped", r.footprintClipped)
        o.num("gps_level", r.gpsLevel); o.num("satellites", r.satellites)
        o.raw("flags", r.flags.joinToString(",", "[", "]") { jsonString(it) })
        o.raw("drone_files", r.droneFiles.joinToString(",", "[", "]") { jsonString(if (includeLocation) it else baseName(it)) })
        o.num("drone_file_index", r.droneFileIndex)
        // Full survey mode keys only when set, so a plain record's line is byte for byte what older versions wrote
        r.job?.let { j ->
            if (j.project.isNotBlank()) o.str("project", j.project); if (j.jobNumber.isNotBlank()) o.str("job_number", j.jobNumber)
            if (j.surveyor.isNotBlank()) o.str("surveyor", j.surveyor); if (j.organisation.isNotBlank()) o.str("organisation", j.organisation)
        }
        r.photoNumber?.let { o.num("photo_number", it) }
        if (r.tags.isNotEmpty()) o.raw("tags", r.tags.joinToString(",", "[", "]") { jsonString(it) })
        return o.done()
    }

    /** Reads one line written by [toJson]; null if it isn't a record this version understands. Unknown keys are ignored. */
    fun fromJson(line: String): SurveyRecord? = runCatching {
        @Suppress("UNCHECKED_CAST")
        val m = MiniJson.parse(line) as? Map<String, Any?> ?: return null
        val v = (m["schema_version"] as? Number)?.toInt() ?: return null
        if (v > SCHEMA_VERSION) return null
        fun d(k: String) = (m[k] as? Number)?.toDouble()
        fun i(k: String) = (m[k] as? Number)?.toInt()
        fun s(k: String) = m[k] as? String
        fun ll(a: String, b: String): LatLon? { val la = d(a); val lo = d(b); return if (la != null && lo != null) LatLon(la, lo) else null }
        fun strings(k: String) = (m[k] as? List<*>)?.filterIsInstance<String>() ?: emptyList()
        SurveyRecord(
            id = s("id") ?: return null, epochMs = (m["epoch_ms"] as? Number)?.toLong() ?: return null, kind = CaptureKind.of(s("kind")) ?: return null,
            demo = m["demo"] == true, appVersion = s("app_version"), droneModel = s("drone_model") ?: "", cameraMode = s("camera_mode") ?: "",
            cameraSetting = s("camera_setting"), position = ll("lat", "lon"), heightAboveTakeoffM = d("height_above_takeoff_m"),
            heightAboveGroundM = d("height_above_ground_m"), takeoffAboveGroundM = d("takeoff_above_ground_m") ?: 0.0,
            groundAtHomeM = d("ground_at_home_m"), groundBelowM = d("ground_below_m"), home = ll("home_lat", "home_lon"),
            cameraHeadingDeg = d("camera_heading_deg"), headingSource = s("heading_source"), gimbalPitchDeg = d("gimbal_pitch_deg"),
            gimbalPitchSource = s("gimbal_pitch_source"), aircraftYawDeg = d("aircraft_yaw_deg"), aircraftPitchDeg = d("aircraft_pitch_deg"),
            aircraftRollDeg = d("aircraft_roll_deg"), hfovDeg = d("hfov_deg"), vfovDeg = d("vfov_deg"),
            groundCenter = ll("ground_center_lat", "ground_center_lon"), groundCenterDistanceM = d("ground_center_distance_m"),
            footprint = (m["footprint"] as? List<*>)?.mapNotNull { p ->
                (p as? List<*>)?.let { val la = (it.getOrNull(0) as? Number)?.toDouble(); val lo = (it.getOrNull(1) as? Number)?.toDouble(); if (la != null && lo != null) LatLon(la, lo) else null }
            } ?: emptyList(),
            footprintClipped = m["footprint_clipped"] as? Boolean, gpsLevel = i("gps_level"), satellites = i("satellites"),
            flags = strings("flags"), droneFiles = strings("drone_files"), droneFileIndex = i("drone_file_index"),
            zoomFactor = d("zoom_factor"),
            job = SurveyJob(s("project") ?: "", s("job_number") ?: "", s("surveyor") ?: "", s("organisation") ?: "").takeUnless { it.isEmpty },
            photoNumber = i("photo_number"), tags = strings("tags"),
        )
    }.getOrNull()

    // ---------------------------------------------------------------- CSV

    val CSV_COLUMNS = listOf(
        "time_utc", "kind", "drone_file", "drone_model", "camera_mode", "camera_setting", "lat", "lon", "height_above_takeoff_m",
        "height_above_ground_m", "takeoff_above_ground_m", "home_lat", "home_lon", "camera_heading_deg", "heading_source", "gimbal_pitch_deg",
        "gimbal_pitch_source", "aircraft_yaw_deg", "aircraft_pitch_deg", "aircraft_roll_deg", "ground_center_lat", "ground_center_lon",
        "ground_center_distance_m", "hfov_deg", "vfov_deg", "zoom_factor", "gps_level", "satellites", "flags", "demo", "id",
        // Full survey mode, at the end so older column positions stay put
        "photo_number", "project", "job_number", "surveyor", "organisation", "tags",
    )

    /** All records as CSV (RFC 4180: comma separated, CRLF line ends, quoted where needed), oldest first as given. */
    fun toCsv(records: List<SurveyRecord>): String {
        val sb = StringBuilder()
        sb.append(CSV_COLUMNS.joinToString(",")).append("\r\n")
        for (r in records) {
            val cells = csvValues(r, guard = true)
            sb.append(cells.joinToString(",") { csvCell(it) }).append("\r\n")
        }
        return sb.toString()
    }

    /** Quotes a CSV cell when it holds a comma, quote, line break or edge spaces; quotes inside are doubled. */
    fun csvCell(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' } || s != s.trim()) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /** Text from outside the app (drone names, file names): a leading = + - @ would run as a formula in a spreadsheet, so it gets a ' first. */
    private fun text(s: String): String = if (s.isNotEmpty() && s[0] in "=+-@\t\r") "'$s" else s

    private fun f(d: Double?, decimals: Int): String = d?.takeIf { it.isFinite() }?.let { fmt(it, decimals) } ?: ""

    // ---------------------------------------------------------------- KML

    /** Records with a position as KML placemarks (the whole record in each description), plus their footprints. */
    fun toKml(records: List<SurveyRecord>, title: String = "DroneSurvey captures"): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document>\n")
        sb.append("<name>").append(xml(title)).append("</name>\n")
        sb.append("<Style id=\"fp\"><LineStyle><color>ff00d7ff</color><width>2</width></LineStyle><PolyStyle><color>3300d7ff</color></PolyStyle></Style>\n")
        val placed = records.filter { it.position != null }
        sb.append("<Folder><name>Captures</name>\n")
        for (r in placed) {
            val p = r.position!!
            sb.append("<Placemark>\n<name>").append(xml(placemarkName(r))).append("</name>\n")
            sb.append("<TimeStamp><when>").append(r.timeUtc).append("</when></TimeStamp>\n")
            sb.append("<description>").append(xml(description(r))).append("</description>\n")
            r.cameraHeadingDeg?.let { sb.append("<Style><IconStyle><heading>").append(fmt(it, 1)).append("</heading></IconStyle></Style>\n") }
            // shown at the drone's height above the ground when that is known; on the ground otherwise
            val agl = r.heightAboveGroundM
            sb.append("<Point>")
            if (agl != null) sb.append("<altitudeMode>relativeToGround</altitudeMode>")
            sb.append("<coordinates>").append(fmt(p.lon, 7)).append(',').append(fmt(p.lat, 7))
            if (agl != null) sb.append(',').append(fmt(agl, 1))
            sb.append("</coordinates></Point>\n</Placemark>\n")
        }
        sb.append("</Folder>\n")
        val withFp = records.filter { it.footprint.size >= 3 }
        if (withFp.isNotEmpty()) {
            sb.append("<Folder><name>Footprints</name>\n")
            for (r in withFp) {
                sb.append("<Placemark><name>").append(xml(placemarkName(r) + " footprint")).append("</name><styleUrl>#fp</styleUrl>")
                sb.append("<Polygon><tessellate>1</tessellate><outerBoundaryIs><LinearRing><coordinates>")
                (r.footprint + r.footprint.first()).joinTo(sb, " ") { fmt(it.lon, 7) + "," + fmt(it.lat, 7) }
                sb.append("</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>\n")
            }
            sb.append("</Folder>\n")
        }
        sb.append("</Document>\n</kml>\n")
        return sb.toString()
    }

    fun placemarkName(r: SurveyRecord): String = (r.photoNumber?.let { SurveyMode.label(it) + " " } ?: "") + r.kind.label + " " + r.timeUtc.replace('T', ' ').substringBefore('.') + "Z" +
        (r.droneFiles.firstOrNull()?.let { " $it" } ?: "")

    /** The whole record as "key: value" lines, for a KML description. */
    fun description(r: SurveyRecord): String {
        val cells = CSV_COLUMNS.zip(csvValues(r, guard = false))
        return cells.filter { it.second.isNotEmpty() }.joinToString("\n") { "${it.first}: ${it.second}" }
    }

    /** One CSV row's values, unquoted; [guard] puts the spreadsheet formula guard on text that came from the drone. */
    private fun csvValues(r: SurveyRecord, guard: Boolean): List<String> {
        fun g(s: String) = if (guard) text(s) else s
        return listOf(
            r.timeUtc, r.kind.id, g(r.droneFiles.joinToString(";")), g(r.droneModel), r.cameraMode, g(r.cameraSetting ?: ""),
            f(r.position?.lat, 7), f(r.position?.lon, 7), f(r.heightAboveTakeoffM, 2), f(r.heightAboveGroundM, 2), f(r.takeoffAboveGroundM, 2),
            f(r.home?.lat, 7), f(r.home?.lon, 7), f(r.cameraHeadingDeg, 2), r.headingSource ?: "", f(r.gimbalPitchDeg, 2), r.gimbalPitchSource ?: "",
            f(r.aircraftYawDeg, 2), f(r.aircraftPitchDeg, 2), f(r.aircraftRollDeg, 2), f(r.groundCenter?.lat, 7), f(r.groundCenter?.lon, 7),
            f(r.groundCenterDistanceM, 1), f(r.hfovDeg, 2), f(r.vfovDeg, 2), f(r.zoomFactor, 2), r.gpsLevel?.toString() ?: "", r.satellites?.toString() ?: "",
            r.flags.joinToString(";"), r.demo.toString(), r.id,
            r.photoNumber?.let { SurveyMode.label(it) } ?: "", g(r.job?.project ?: ""), g(r.job?.jobNumber ?: ""), g(r.job?.surveyor ?: ""),
            g(r.job?.organisation ?: ""), r.tags.joinToString(";"),
        )
    }

    /** Escapes text for XML element content and attribute values. Characters XML 1.0 can't hold at all are dropped. */
    fun xml(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (c in s) when (c) {
            '&' -> sb.append("&amp;"); '<' -> sb.append("&lt;"); '>' -> sb.append("&gt;"); '"' -> sb.append("&quot;"); '\'' -> sb.append("&apos;")
            '\t', '\n', '\r' -> sb.append(c)
            else -> if (c >= ' ' && c != '\uFFFE' && c != '\uFFFF') sb.append(c)
        }
        return sb.toString()
    }

    // ---------------------------------------------------------------- GeoJSON

    /**
     * Records with a position as a GeoJSON FeatureCollection (RFC 7946): a Point per capture with the record as its properties,
     * and a Polygon per footprint (outer ring closed and counter-clockwise).
     */
    fun toGeoJson(records: List<SurveyRecord>): String {
        val features = ArrayList<String>()
        for (r in records) {
            val p = r.position ?: continue
            // the record's own JSON is the properties object, so every field is there with the same names
            features += "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[" + fmt(p.lon, 7) + "," + fmt(p.lat, 7) + "]}," +
                "\"properties\":" + toJson(r) + "}"
        }
        for (r in records) {
            if (r.footprint.size < 3) continue
            val ring = ccw(r.footprint).let { it + it.first() }
            features += "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Polygon\",\"coordinates\":[[" +
                ring.joinToString(",") { "[" + fmt(it.lon, 7) + "," + fmt(it.lat, 7) + "]" } + "]]}," +
                "\"properties\":{\"feature\":\"footprint\",\"record_id\":" + jsonString(r.id) + ",\"kind\":" + jsonString(r.kind.id) +
                ",\"time_utc\":" + jsonString(r.timeUtc) + ",\"clipped\":" + (r.footprintClipped ?: false) + "}}"
        }
        return "{\"type\":\"FeatureCollection\",\"features\":[" + features.joinToString(",\n") + "]}\n"
    }

    /** The ring counter-clockwise (positive area in lon/lat), as RFC 7946 asks for outer rings. */
    internal fun ccw(ring: List<LatLon>): List<LatLon> {
        var a = 0.0
        for (i in ring.indices) { val p = ring[i]; val q = ring[(i + 1) % ring.size]; a += p.lon * q.lat - q.lon * p.lat }
        return if (a < 0) ring.reversed() else ring
    }

    // ---------------------------------------------------------------- helpers

    /** A number with at most [decimals] places and no exponent or trailing zeros ("12.5", "-90", "38.9071"). */
    fun fmt(d: Double, decimals: Int): String =
        BigDecimal.valueOf(d).setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().let { if (it == "-0") "0" else it }

    /** A file's name without any folder path before it ("DCIM/100MEDIA/DJI_0001.JPG" becomes "DJI_0001.JPG"). */
    fun baseName(path: String): String = path.substringAfterLast('/').substringAfterLast('\\')

    /** A JSON string literal: quotes, backslashes and control characters escaped. */
    fun jsonString(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for (c in s) when (c) {
            '"' -> sb.append("\\\""); '\\' -> sb.append("\\\\"); '\n' -> sb.append("\\n"); '\r' -> sb.append("\\r"); '\t' -> sb.append("\\t")
            '\b' -> sb.append("\\b"); '\u000C' -> sb.append("\\f")
            '\u2028', '\u2029' -> sb.append(String.format("\\u%04x", c.code))
            else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
        }
        return sb.append('"').toString()
    }

    private class JsonOut {
        private val sb = StringBuilder("{")
        private fun key(k: String) { if (sb.length > 1) sb.append(','); sb.append(jsonString(k)).append(':') }
        fun str(k: String, v: String?) { key(k); sb.append(v?.let { jsonString(it) } ?: "null") }
        fun num(k: String, v: Number?) { key(k); sb.append(v?.toString() ?: "null") }
        fun dec(k: String, v: Double?, decimals: Int) { key(k); sb.append(v?.takeIf { it.isFinite() }?.let { fmt(it, decimals) } ?: "null") }
        fun bool(k: String, v: Boolean?) { key(k); sb.append(v?.toString() ?: "null") }
        fun raw(k: String, json: String) { key(k); sb.append(json) }
        fun done(): String = sb.append('}').toString()
    }
}

/** A small JSON reader for the survey log (objects, arrays, strings, numbers, true, false, null). */
object MiniJson {
    fun parse(s: String): Any? {
        val p = P(s)
        p.ws(); val v = p.value(); p.ws()
        if (p.i != s.length) throw IllegalArgumentException("Extra text at ${p.i}")
        return v
    }

    private class P(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            if (i >= s.length) throw IllegalArgumentException("Unexpected end")
            return when (s[i]) {
                '{' -> obj(); '[' -> arr(); '"' -> str()
                't' -> word("true", true); 'f' -> word("false", false); 'n' -> word("null", null)
                else -> num()
            }
        }
        fun word(w: String, v: Any?): Any? { if (!s.startsWith(w, i)) throw IllegalArgumentException("Bad value at $i"); i += w.length; return v }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>(); i++; ws()
            if (s.getOrNull(i) == '}') { i++; return m }
            while (true) {
                ws(); if (s.getOrNull(i) != '"') throw IllegalArgumentException("Key expected at $i")
                val k = str(); ws()
                if (s.getOrNull(i) != ':') throw IllegalArgumentException(": expected at $i"); i++; ws()
                m[k] = value(); ws()
                when (s.getOrNull(i)) { ',' -> i++; '}' -> { i++; return m }; else -> throw IllegalArgumentException(", or } expected at $i") }
            }
        }
        fun arr(): List<Any?> {
            val a = ArrayList<Any?>(); i++; ws()
            if (s.getOrNull(i) == ']') { i++; return a }
            while (true) {
                ws(); a += value(); ws()
                when (s.getOrNull(i)) { ',' -> i++; ']' -> { i++; return a }; else -> throw IllegalArgumentException(", or ] expected at $i") }
            }
        }
        fun str(): String {
            val sb = StringBuilder(); i++
            while (true) {
                if (i >= s.length) throw IllegalArgumentException("Unterminated string")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        when (val e = s.getOrNull(i++)) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> throw IllegalArgumentException("Bad escape $e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
        fun num(): Number {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            val t = s.substring(start, i)
            if (t.isEmpty()) throw IllegalArgumentException("Bad value at $start")
            return if (t.any { it in ".eE" }) t.toDouble() else t.toLongOrNull() ?: t.toDouble()
        }
    }
}
