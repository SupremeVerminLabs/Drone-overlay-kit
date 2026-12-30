package com.dronesurvey.core

/**
 * Exports of the survey log for the pilot to share: CSV (one row per photo or video record, per clip, per clip sample and
 * per explicit gap) and JSON (structured records and clips). Location is left out unless the pilot asks for it for one
 * copy: without it there are no coordinates (drone, home, ground centre, footprint) and no folder paths in file names.
 * Unknown values are empty CSV cells and JSON nulls; a withheld coordinate column or key is left out altogether.
 */
object SurveyExport {
    const val SCHEMA_VERSION = 1

    private val BASE_COLUMNS = listOf(
        "row_type", "record_id", "time_utc", "offset_ms", "end_offset_ms", "reason",
        "height_above_takeoff_m", "height_above_ground_m", "ground_below_m", "camera_heading_deg", "heading_source",
        "gimbal_pitch_deg", "gimbal_pitch_source", "gimbal_roll_deg", "aircraft_yaw_deg", "aircraft_pitch_deg", "aircraft_roll_deg",
        "zoom_factor", "gps_level", "satellites", "drone_model", "camera_setting", "drone_file", "flags", "demo",
        // Full survey mode (photo number, survey info, field tags); empty for clips and plain records
        "photo_number", "project", "job_number", "surveyor", "organisation", "tags",
    )
    private val LOCATION_COLUMNS = listOf("lat", "lon", "home_lat", "home_lon")

    /** The CSV header for an export with or without location. Location columns go after the time columns. */
    fun csvColumns(includeLocation: Boolean): List<String> =
        if (includeLocation) BASE_COLUMNS.take(6) + LOCATION_COLUMNS + BASE_COLUMNS.drop(6) else BASE_COLUMNS

    /**
     * Records and clips as one CSV (RFC 4180, CRLF), oldest first. Each clip gives a "clip" row (its start; end_offset_ms
     * is its length; flags say partial or unfinished), then a "sample" row per second and a "gap" row per gap (offset_ms
     * to end_offset_ms, with its reason), in time order. Nothing is filled in between samples.
     */
    fun csv(records: List<SurveyRecord>, clips: List<SurveyClip>, includeLocation: Boolean): String {
        val cols = csvColumns(includeLocation)
        // one block per record or clip, oldest first; a clip's rows stay together, in time order, right after its own row
        val blocks = ArrayList<Pair<Long, List<Map<String, String>>>>()
        for (r in records) blocks += r.epochMs to listOf(recordRow(r))
        for (c in clips) {
            val inner = c.samples.map { it.offsetMs to sampleRow(c, it) } + c.gaps.map { it.startMs to gapRow(c, it) }
            blocks += c.startEpochMs to (listOf(clipRow(c)) + inner.sortedBy { it.first }.map { it.second })
        }
        val sb = StringBuilder()
        sb.append(cols.joinToString(",")).append("\r\n")
        for ((_, rows) in blocks.sortedBy { it.first }) for (row in rows) {
            sb.append(cols.joinToString(",") { SurveyRecords.csvCell(row[it] ?: "") }).append("\r\n")
        }
        return sb.toString()
    }

    private fun f(d: Double?, decimals: Int): String = d?.takeIf { it.isFinite() }?.let { SurveyRecords.fmt(it, decimals) } ?: ""

    /** Text from the drone (names, file names): a leading = + - @ would run as a spreadsheet formula, so it gets a ' first. */
    private fun guard(s: String): String = if (s.isNotEmpty() && s[0] in "=+-@\t\r") "'$s" else s

    private fun recordRow(r: SurveyRecord): Map<String, String> = mapOf(
        "row_type" to r.kind.id, "record_id" to r.id, "time_utc" to r.timeUtc,
        "lat" to f(r.position?.lat, 7), "lon" to f(r.position?.lon, 7), "home_lat" to f(r.home?.lat, 7), "home_lon" to f(r.home?.lon, 7),
        "height_above_takeoff_m" to f(r.heightAboveTakeoffM, 2), "height_above_ground_m" to f(r.heightAboveGroundM, 2), "ground_below_m" to f(r.groundBelowM, 2),
        "camera_heading_deg" to f(r.cameraHeadingDeg, 2), "heading_source" to (r.headingSource ?: ""),
        "gimbal_pitch_deg" to f(r.gimbalPitchDeg, 2), "gimbal_pitch_source" to (r.gimbalPitchSource ?: ""),
        "aircraft_yaw_deg" to f(r.aircraftYawDeg, 2), "aircraft_pitch_deg" to f(r.aircraftPitchDeg, 2), "aircraft_roll_deg" to f(r.aircraftRollDeg, 2),
        "zoom_factor" to f(r.zoomFactor, 2), "gps_level" to (r.gpsLevel?.toString() ?: ""), "satellites" to (r.satellites?.toString() ?: ""),
        "drone_model" to guard(r.droneModel), "camera_setting" to guard(r.cameraSetting ?: ""),
        "drone_file" to guard(r.droneFiles.joinToString(";") { SurveyRecords.baseName(it) }),
        "flags" to r.flags.joinToString(";"), "demo" to r.demo.toString(),
        "photo_number" to (r.photoNumber?.let { SurveyMode.label(it) } ?: ""), "project" to guard(r.job?.project ?: ""),
        "job_number" to guard(r.job?.jobNumber ?: ""), "surveyor" to guard(r.job?.surveyor ?: ""), "organisation" to guard(r.job?.organisation ?: ""),
        "tags" to r.tags.joinToString(";"),
    )

    private fun clipFlags(c: SurveyClip): List<String> = buildList {
        if (c.demo) add(SurveyRecords.FLAG_DEMO)
        if (c.partial) add("partial_start_not_seen")
        if (c.state == ClipState.UNFINISHED) add("unfinished")
        if (c.state == ClipState.RECORDING) add("still_recording")
        if (c.gaps.isNotEmpty()) add("has_gaps")
    }

    private fun clipRow(c: SurveyClip): Map<String, String> = mapOf(
        "row_type" to "clip", "record_id" to c.id, "time_utc" to c.timeUtc, "offset_ms" to "0",
        "end_offset_ms" to (c.endOffsetMs?.toString() ?: ""), "reason" to (c.endReason ?: ""),
        "home_lat" to f(c.home?.lat, 7), "home_lon" to f(c.home?.lon, 7),
        "drone_model" to guard(c.droneModel), "camera_setting" to guard(c.cameraSetting ?: ""),
        "flags" to clipFlags(c).joinToString(";"), "demo" to c.demo.toString(),
    )

    private fun sampleRow(c: SurveyClip, s: ClipSample): Map<String, String> = mapOf(
        "row_type" to "sample", "record_id" to c.id, "time_utc" to SurveyRecords.isoUtc(s.epochMs), "offset_ms" to s.offsetMs.toString(),
        "lat" to f(s.position?.lat, 7), "lon" to f(s.position?.lon, 7),
        "height_above_takeoff_m" to f(s.heightAboveTakeoffM, 2), "height_above_ground_m" to f(s.heightAboveGroundM, 2), "ground_below_m" to f(s.groundBelowM, 2),
        "camera_heading_deg" to f(s.cameraHeadingDeg, 2), "heading_source" to (s.headingSource ?: ""),
        "gimbal_pitch_deg" to f(s.gimbalPitchDeg, 2), "gimbal_pitch_source" to (s.gimbalPitchSource ?: ""), "gimbal_roll_deg" to f(s.gimbalRollDeg, 2),
        "aircraft_yaw_deg" to f(s.aircraftYawDeg, 2), "aircraft_pitch_deg" to f(s.aircraftPitchDeg, 2), "aircraft_roll_deg" to f(s.aircraftRollDeg, 2),
        "zoom_factor" to f(s.zoomFactor, 2), "gps_level" to (s.gpsLevel?.toString() ?: ""), "satellites" to (s.satellites?.toString() ?: ""), "demo" to c.demo.toString(),
    )

    private fun gapRow(c: SurveyClip, g: ClipGap): Map<String, String> = mapOf(
        "row_type" to "gap", "record_id" to c.id, "time_utc" to SurveyRecords.isoUtc(c.startEpochMs + g.startMs), "offset_ms" to g.startMs.toString(),
        "end_offset_ms" to (g.endMs?.toString() ?: ""), "reason" to g.reason, "demo" to c.demo.toString(),
    )

    // ---------------------------------------------------------------- photogrammetry

    /** One photo file's pose for a photogrammetry program. [altitudeM] is above sea level (USGS lidar ground), null when unknown. */
    data class PhotoPose(val file: String, val lat: Double, val lon: Double, val altitudeM: Double?, val yawDeg: Double?, val gimbalPitchDeg: Double?)

    /**
     * Photos (not demo) with a position and the drone's file name, one pose per file (a RAW + JPEG photo gives two). The
     * altitude is the lidar ground at home + the take-off spot's height above it + the drone's height above take-off, which
     * is steadier than the absolute altitude a consumer drone writes into its photos.
     */
    fun photoPoses(records: List<SurveyRecord>): List<PhotoPose> = records
        .filter { it.kind == CaptureKind.PHOTO && !it.demo && it.position != null && it.droneFiles.isNotEmpty() }
        .flatMap { r ->
            val alt = r.groundAtHomeM?.let { g -> r.heightAboveTakeoffM?.let { h -> g + r.takeoffAboveGroundM + h } }
            r.droneFiles.map { PhotoPose(SurveyRecords.baseName(it), r.position!!.lat, r.position.lon, alt, r.cameraHeadingDeg, r.gimbalPitchDeg) }
        }

    /**
     * WebODM / OpenDroneMap image geolocation file (name it geo.txt): "EPSG:4326", then one line per photo, "name lon lat
     * [alt]". Angles are left out: ODM only uses them for radiometric calibration.
     */
    fun odmGeo(records: List<SurveyRecord>): String = buildString {
        append("EPSG:4326\n")
        for (p in photoPoses(records)) {
            append(p.file).append(' ').append(f(p.lon, 8)).append(' ').append(f(p.lat, 8))
            if (p.altitudeM != null) append(' ').append(f(p.altitudeM, 2))
            append('\n')
        }
    }

    /**
     * Agisoft Metashape reference CSV ("label,longitude,latitude,altitude,yaw,pitch,roll"). Metashape's pitch is 0 straight
     * down, so it is the gimbal tilt + 90; roll is 0 (the gimbal keeps the camera level). Unknown values are empty.
     */
    fun metashapeCsv(records: List<SurveyRecord>): String = buildString {
        append("label,longitude,latitude,altitude,yaw,pitch,roll\r\n")
        for (p in photoPoses(records)) {
            val yaw = p.yawDeg?.let { ((it % 360) + 360) % 360 }
            append(listOf(SurveyRecords.csvCell(p.file), f(p.lon, 8), f(p.lat, 8), f(p.altitudeM, 2), f(yaw, 2),
                f(p.gimbalPitchDeg?.plus(90.0), 2), "0").joinToString(",")).append("\r\n")
        }
    }

    // ---------------------------------------------------------------- JSON

    fun clipJson(c: SurveyClip, includeLocation: Boolean): String = SurveyClips.Json().apply {
        str("id", c.id); str("kind", "video_clip"); str("start_utc", c.timeUtc); num("start_epoch_ms", c.startEpochMs); bool("start_seen", c.startSeen)
        bool("partial", c.partial); num("camera_elapsed_at_start_s", c.cameraElapsedAtStartSec); str("state", c.state.id)
        num("end_offset_ms", c.endOffsetMs); str("end_reason", c.endReason); num("duration_ms", c.durationMs); bool("demo", c.demo)
        str("app_version", c.appVersion); str("drone_model", c.droneModel); str("camera_setting", c.cameraSetting)
        dec("takeoff_above_ground_m", c.takeoffAboveGroundM, 2); dec("ground_at_home_m", c.groundAtHomeM, 2)
        if (includeLocation) { dec("home_lat", c.home?.lat, 7); dec("home_lon", c.home?.lon, 7) }
        raw("samples", c.samples.joinToString(",", "[", "]") { s -> SurveyClips.Json().apply { SurveyClips.sampleFields(this, s, includeLocation) }.done() })
        raw("gaps", c.gaps.joinToString(",", "[", "]") { g ->
            SurveyClips.Json().apply { num("start_ms", g.startMs); num("end_ms", g.endMs); str("reason", g.reason) }.done()
        })
    }.done()

    /** Records and clips as one JSON document, with units and whether location is in it. */
    fun json(records: List<SurveyRecord>, clips: List<SurveyClip>, includeLocation: Boolean, exportedAtMs: Long, appVersion: String?): String =
        SurveyClips.Json().apply {
            str("format", "dronesurvey-survey-export"); num("schema_version", SCHEMA_VERSION); str("exported_utc", SurveyRecords.isoUtc(exportedAtMs))
            str("app_version", appVersion); bool("location_included", includeLocation)
            raw("units", "{\"height\":\"m\",\"angle\":\"deg\",\"offset\":\"ms\",\"coordinates\":\"WGS84 degrees\"}")
            raw("records", records.joinToString(",\n", "[", "]") { SurveyRecords.toJson(it, includeLocation) })
            raw("clips", clips.joinToString(",\n", "[", "]") { clipJson(it, includeLocation) })
        }.done() + "\n"
}

/**
 * The survey strip's values (frames 16, 17, 19): read-only, from this moment's telemetry. Anything not known now is null
 * and shows as a dash: no fix means no position or ground values (never 0, never the phone's position); a lost or stale
 * link means nothing at all. A tilt that is only the last one asked for is marked approximate.
 */
data class SurveyStripValues(
    val live: Boolean,
    val position: LatLon?,
    val heightAboveTakeoffM: Double?,
    val groundBelowM: Double?,
    val heightAboveGroundM: Double?,
    val cameraHeadingDeg: Double?,
    val gimbalPitchDeg: Double?,
    val pitchApproximate: Boolean,
    val gimbalRollDeg: Double?,
) {
    companion object {
        fun of(t: Telemetry, ageMs: Long?, ground: SurveyGround): SurveyStripValues {
            if (!SurveyClips.fresh(t, ageMs)) return SurveyStripValues(false, null, null, null, null, null, null, false, null)
            val s = SurveyClips.sample(0, 0, t, ageMs, ground)
            return SurveyStripValues(true, s.position, s.heightAboveTakeoffM, s.groundBelowM, s.heightAboveGroundM, s.cameraHeadingDeg,
                s.gimbalPitchDeg, s.gimbalPitchSource == "commanded", s.gimbalRollDeg)
        }

        /** "38.90012° N 120.80027° W". */
        fun latLon(p: LatLon): String = String.format(java.util.Locale.US, "%.5f° %s %.5f° %s",
            kotlin.math.abs(p.lat), if (p.lat >= 0) "N" else "S", kotlin.math.abs(p.lon), if (p.lon >= 0) "E" else "W")
    }
}
