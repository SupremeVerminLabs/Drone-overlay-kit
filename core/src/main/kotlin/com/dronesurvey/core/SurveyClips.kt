package com.dronesurvey.core

import kotlin.math.abs

/**
 * One second of a video clip's survey data: where the drone was and which way the camera pointed, [offsetMs] after the
 * clip's confirmed start. Every value the drone didn't give at that moment is null; nothing is carried over from an
 * earlier sample or filled in between samples.
 */
data class ClipSample(
    val offsetMs: Long,
    val epochMs: Long,
    /** How old the drone's telemetry was when this sample was taken (receipt time on the phone), when known. */
    val ageMs: Long?,
    val position: LatLon?,
    val heightAboveTakeoffM: Double?,
    /** Estimated height above the ground below (USGS lidar at home and below); null unless both ground heights are known. */
    val heightAboveGroundM: Double?,
    val groundBelowM: Double?,
    val cameraHeadingDeg: Double?,
    /** "gimbal" or "aircraft". */
    val headingSource: String?,
    val gimbalPitchDeg: Double?,
    /** "reported" by the gimbal, or "commanded" (the last tilt the app asked for: approximate). */
    val gimbalPitchSource: String?,
    /** Gimbal roll, only when the gimbal reported one. */
    val gimbalRollDeg: Double?,
    val aircraftYawDeg: Double?,
    val aircraftPitchDeg: Double?,
    val aircraftRollDeg: Double?,
    val gpsLevel: Int?,
    val satellites: Int?,
    /** The digital zoom the camera confirmed at this moment (1.0 = none); null while it was uncertain. */
    val zoomFactor: Double? = null,
)

/** A stretch of a clip with no samples. [endMs] is null while it is still open (or the app stopped before it closed). */
data class ClipGap(val startMs: Long, val endMs: Long?, val reason: String) {
    fun contains(offsetMs: Long, clipEndMs: Long?): Boolean = offsetMs >= startMs && offsetMs < (endMs ?: clipEndMs ?: Long.MAX_VALUE)
}

enum class ClipState(val id: String) {
    /** The camera is still recording and the logger is collecting samples. */
    RECORDING("recording"),
    /** Ended on this run of the app; [SurveyClip.endReason] says why. */
    DONE("done"),
    /** Found after a restart without an end: the app stopped (or was stopped) while the clip was being logged. */
    UNFINISHED("unfinished");

    companion object { fun of(id: String?): ClipState? = entries.firstOrNull { it.id == id } }
}

/** A video clip's survey data: a header, one sample per second, and explicit gaps. */
data class SurveyClip(
    val id: String,
    /** When the logger saw the camera recording (the confirmed start, or the first moment seen for a partial clip). */
    val startEpochMs: Long,
    /** False when the camera was already recording when the logger first saw it: the clip is partial. */
    val startSeen: Boolean,
    /** For a partial clip: the camera's own recording time when it was first seen, when the camera reported one. */
    val cameraElapsedAtStartSec: Int?,
    val demo: Boolean,
    val appVersion: String?,
    val droneModel: String,
    val cameraSetting: String?,
    val takeoffAboveGroundM: Double,
    val groundAtHomeM: Double?,
    val home: LatLon?,
    val samples: List<ClipSample> = emptyList(),
    val gaps: List<ClipGap> = emptyList(),
    val state: ClipState = ClipState.RECORDING,
    val endOffsetMs: Long? = null,
    val endReason: String? = null,
) {
    val partial: Boolean get() = !startSeen
    /** How long the clip's log covers: to its end, or to the last thing saved when it has no end. */
    val durationMs: Long get() = endOffsetMs ?: maxOf(samples.lastOrNull()?.offsetMs ?: 0L, gaps.maxOfOrNull { it.endMs ?: it.startMs } ?: 0L)
    val timeUtc: String get() = SurveyRecords.isoUtc(startEpochMs)
}

object SurveyClips {
    const val SCHEMA_VERSION = 1
    /** One sample a second. */
    const val SAMPLE_MS = 1_000L
    /**
     * Never two samples closer than this: a late tick (a busy phone) or a resume after a storage error takes the next sample
     * at least this long after the last one, and the following ones drift back onto whole seconds from the start.
     */
    const val MIN_SPACING_MS = 900L
    /** Telemetry older than this isn't sampled: the time is a gap instead. */
    const val FRESH_MS = 1_500L
    /** After a link loss, a recording whose own time differs from the clip's by more than this is a new recording. */
    const val SAME_RECORDING_TOLERANCE_SEC = 5

    // gap reasons and end reasons, as written in the files
    const val GAP_LINK_LOST = "link_lost"
    const val GAP_TELEMETRY_STALE = "telemetry_interrupted"
    const val GAP_STORAGE = "storage_error"
    const val END_RECORDING_STOPPED = "recording_stopped"
    const val END_LOGGING_OFF = "logging_turned_off"
    const val END_SOURCE_CHANGED = "drone_source_changed"
    const val END_RECORDING_CHANGED = "recording_changed_during_link_loss"

    /** Plain words for a gap or end reason, for the screen. */
    fun describe(reason: String?): String = when (reason) {
        GAP_LINK_LOST -> "Link to the drone lost"
        GAP_TELEMETRY_STALE -> "Telemetry interrupted"
        GAP_STORAGE -> "Phone storage error"
        END_RECORDING_STOPPED -> "Recording stopped"
        END_LOGGING_OFF -> "Survey saving turned off"
        END_SOURCE_CHANGED -> "Demo mode switched"
        END_RECORDING_CHANGED -> "The camera's recording changed while the link was down"
        null -> "Unknown"
        else -> reason
    }

    /** Whether the drone's telemetry is live enough to sample: linked, the flight controller reporting, and recent. */
    fun fresh(t: Telemetry, ageMs: Long?): Boolean = t.connected && t.stateFresh && ageMs != null && ageMs in 0..FRESH_MS

    /** A sample of this moment's telemetry. Values that aren't known (or aren't finite) stay null. */
    fun sample(offsetMs: Long, epochMs: Long, t: Telemetry, ageMs: Long?, ground: SurveyGround, zoomFactor: Double? = 1.0): ClipSample {
        val pos = t.position?.takeIf { it.valid }
        val h = t.heightM?.takeIf { it.isFinite() }
        val gHome = ground.groundAtHomeM?.takeIf { it.isFinite() }
        val gBelow = ground.groundBelowM?.takeIf { it.isFinite() }?.takeIf { pos != null }
        val agl = if (h != null && gHome != null && gBelow != null) GroundHeight.aboveGroundM(h, ground.takeoffAboveGroundM, gHome, gBelow) else null
        val gimbalYaw = t.gimbalYawDeg?.takeIf { it.isFinite() }
        val acYaw = t.aircraftYawDeg?.takeIf { it.isFinite() }
        val pitch = t.gimbalPitchDeg?.takeIf { it.isFinite() }
        return ClipSample(
            offsetMs = offsetMs, epochMs = epochMs, ageMs = ageMs, position = pos, heightAboveTakeoffM = h, heightAboveGroundM = agl, groundBelowM = gBelow,
            cameraHeadingDeg = (gimbalYaw ?: acYaw)?.let { Geo.norm360(it) },
            headingSource = when { gimbalYaw != null -> "gimbal"; acYaw != null -> "aircraft"; else -> null },
            gimbalPitchDeg = pitch, gimbalPitchSource = when { pitch == null -> null; t.gimbalPitchReported -> "reported"; else -> "commanded" },
            gimbalRollDeg = t.gimbalRollDeg?.takeIf { it.isFinite() },
            aircraftYawDeg = acYaw?.let { Geo.norm360(it) }, aircraftPitchDeg = t.aircraftPitchDeg?.takeIf { it.isFinite() },
            aircraftRollDeg = t.aircraftRollDeg?.takeIf { it.isFinite() }, gpsLevel = t.gpsLevel, satellites = t.satellites,
            zoomFactor = zoomFactor?.takeIf { it.isFinite() && it >= 1.0 },
        )
    }

    /** The sample shown at [offsetMs] on a clip's timeline: the nearest within half a second, never one across a gap. */
    fun sampleAt(c: SurveyClip, offsetMs: Long): ClipSample? {
        if (gapAt(c, offsetMs) != null) return null
        val s = c.samples.minByOrNull { abs(it.offsetMs - offsetMs) } ?: return null
        if (abs(s.offsetMs - offsetMs) > SAMPLE_MS / 2 + 100) return null
        // a sample on the far side of a gap isn't this moment
        val lo = minOf(s.offsetMs, offsetMs); val hi = maxOf(s.offsetMs, offsetMs)
        if (c.gaps.any { g -> g.startMs < hi && (g.endMs ?: c.endOffsetMs ?: Long.MAX_VALUE) > lo }) return null
        return s
    }

    fun gapAt(c: SurveyClip, offsetMs: Long): ClipGap? = c.gaps.firstOrNull { it.contains(offsetMs, c.endOffsetMs) }

    /** "0:34", "1:02:05": a clip offset or length. */
    fun clock(ms: Long): String {
        val s = (ms.coerceAtLeast(0) / 1000).toInt()
        return if (s >= 3600) String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else Units.clock(s)
    }

    // ---------------------------------------------------------------- the file: one JSON object per line

    fun headerLine(c: SurveyClip): String = Json().apply {
        str("type", "clip"); num("schema_version", SCHEMA_VERSION); str("id", c.id); str("start_utc", c.timeUtc); num("start_epoch_ms", c.startEpochMs)
        bool("start_seen", c.startSeen); num("camera_elapsed_at_start_s", c.cameraElapsedAtStartSec); bool("demo", c.demo); str("app_version", c.appVersion)
        str("drone_model", c.droneModel); str("camera_setting", c.cameraSetting); dec("takeoff_above_ground_m", c.takeoffAboveGroundM, 2)
        dec("ground_at_home_m", c.groundAtHomeM, 2); dec("home_lat", c.home?.lat, 7); dec("home_lon", c.home?.lon, 7)
    }.done()

    fun sampleLine(s: ClipSample): String = Json().apply { str("type", "sample"); sampleFields(this, s, includeLocation = true) }.done()
    fun gapOpenLine(index: Int, g: ClipGap): String = Json().apply { str("type", "gap_open"); num("index", index); num("start_ms", g.startMs); str("reason", g.reason) }.done()
    fun gapCloseLine(index: Int, endMs: Long): String = Json().apply { str("type", "gap_close"); num("index", index); num("end_ms", endMs) }.done()
    fun endLine(c: SurveyClip): String = Json().apply {
        str("type", "end"); num("end_offset_ms", c.endOffsetMs); num("end_epoch_ms", c.endOffsetMs?.let { c.startEpochMs + it }); str("reason", c.endReason)
    }.done()

    /** Every line of a clip, for writing its file whole. */
    fun lines(c: SurveyClip): List<String> = buildList {
        add(headerLine(c))
        // in time order: a gap's opening before the samples after it
        val events = c.samples.map { it.offsetMs to sampleLine(it) } + c.gaps.mapIndexed { i, g -> g.startMs to gapOpenLine(i, g) }
        events.sortedBy { it.first }.forEach { add(it.second) }
        c.gaps.forEachIndexed { i, g -> if (g.endMs != null) add(gapCloseLine(i, g.endMs)) }
        if (c.state == ClipState.DONE) add(endLine(c))
    }

    internal fun sampleFields(o: Json, s: ClipSample, includeLocation: Boolean) {
        o.num("offset_ms", s.offsetMs); o.str("time_utc", SurveyRecords.isoUtc(s.epochMs)); o.num("epoch_ms", s.epochMs); o.num("age_ms", s.ageMs)
        if (includeLocation) { o.dec("lat", s.position?.lat, 7); o.dec("lon", s.position?.lon, 7) }
        o.dec("height_above_takeoff_m", s.heightAboveTakeoffM, 2); o.dec("height_above_ground_m", s.heightAboveGroundM, 2); o.dec("ground_below_m", s.groundBelowM, 2)
        o.dec("camera_heading_deg", s.cameraHeadingDeg, 2); o.str("heading_source", s.headingSource)
        o.dec("gimbal_pitch_deg", s.gimbalPitchDeg, 2); o.str("gimbal_pitch_source", s.gimbalPitchSource); o.dec("gimbal_roll_deg", s.gimbalRollDeg, 2)
        o.dec("aircraft_yaw_deg", s.aircraftYawDeg, 2); o.dec("aircraft_pitch_deg", s.aircraftPitchDeg, 2); o.dec("aircraft_roll_deg", s.aircraftRollDeg, 2)
        o.num("gps_level", s.gpsLevel); o.num("satellites", s.satellites); o.dec("zoom_factor", s.zoomFactor, 2)
    }

    /**
     * Reads a clip's file. A file with no end line is an [ClipState.UNFINISHED] clip (the app stopped while logging it);
     * an open gap stays open. Unreadable lines (a line cut off by a crash) are skipped, and so is any sample that falls
     * inside a gap. Null when there's no readable header.
     */
    fun parse(lines: List<String>): SurveyClip? {
        var clip: SurveyClip? = null
        val samples = ArrayList<ClipSample>()
        val gaps = sortedMapOf<Int, ClipGap>()
        var end: Triple<Long?, String?, Boolean>? = null
        for (line in lines) {
            if (line.isBlank()) continue
            @Suppress("UNCHECKED_CAST")
            val m = runCatching { MiniJson.parse(line) as? Map<String, Any?> }.getOrNull() ?: continue
            fun d(k: String) = (m[k] as? Number)?.toDouble()
            fun l(k: String) = (m[k] as? Number)?.toLong()
            fun i(k: String) = (m[k] as? Number)?.toInt()
            fun s(k: String) = m[k] as? String
            fun ll(a: String, b: String): LatLon? { val la = d(a); val lo = d(b); return if (la != null && lo != null) LatLon(la, lo) else null }
            when (s("type")) {
                "clip" -> {
                    if (clip != null) continue
                    if ((i("schema_version") ?: return null) > SCHEMA_VERSION) return null
                    clip = SurveyClip(
                        id = s("id") ?: return null, startEpochMs = l("start_epoch_ms") ?: return null, startSeen = m["start_seen"] == true,
                        cameraElapsedAtStartSec = i("camera_elapsed_at_start_s"), demo = m["demo"] == true, appVersion = s("app_version"),
                        droneModel = s("drone_model") ?: "", cameraSetting = s("camera_setting"), takeoffAboveGroundM = d("takeoff_above_ground_m") ?: 0.0,
                        groundAtHomeM = d("ground_at_home_m"), home = ll("home_lat", "home_lon"),
                    )
                }
                "sample" -> {
                    val off = l("offset_ms") ?: continue
                    samples += ClipSample(
                        offsetMs = off, epochMs = l("epoch_ms") ?: continue, ageMs = l("age_ms"), position = ll("lat", "lon"),
                        heightAboveTakeoffM = d("height_above_takeoff_m"), heightAboveGroundM = d("height_above_ground_m"), groundBelowM = d("ground_below_m"),
                        cameraHeadingDeg = d("camera_heading_deg"), headingSource = s("heading_source"), gimbalPitchDeg = d("gimbal_pitch_deg"),
                        gimbalPitchSource = s("gimbal_pitch_source"), gimbalRollDeg = d("gimbal_roll_deg"), aircraftYawDeg = d("aircraft_yaw_deg"),
                        aircraftPitchDeg = d("aircraft_pitch_deg"), aircraftRollDeg = d("aircraft_roll_deg"), gpsLevel = i("gps_level"), satellites = i("satellites"),
                        zoomFactor = d("zoom_factor"),
                    )
                }
                "gap_open" -> { val idx = i("index") ?: continue; gaps[idx] = ClipGap(l("start_ms") ?: continue, null, s("reason") ?: "unknown") }
                "gap_close" -> { val idx = i("index") ?: continue; val g = gaps[idx] ?: continue; gaps[idx] = g.copy(endMs = l("end_ms")) }
                "end" -> end = Triple(l("end_offset_ms"), s("reason"), true)
            }
        }
        val c = clip ?: return null
        val endMs = end?.first
        val gapList = gaps.values.toList()
        val kept = samples.distinctBy { it.offsetMs }.sortedBy { it.offsetMs }.filter { sm -> gapList.none { it.contains(sm.offsetMs, endMs) } }
        return c.copy(samples = kept, gaps = gapList, state = if (end != null) ClipState.DONE else ClipState.UNFINISHED, endOffsetMs = endMs, endReason = end?.second)
    }

    /** A JSON object written field by field (same number formatting as the survey records). */
    internal class Json {
        private val sb = StringBuilder("{")
        private fun key(k: String) { if (sb.length > 1) sb.append(','); sb.append(SurveyRecords.jsonString(k)).append(':') }
        fun str(k: String, v: String?) { key(k); sb.append(v?.let { SurveyRecords.jsonString(it) } ?: "null") }
        fun num(k: String, v: Number?) { key(k); sb.append(v?.toString() ?: "null") }
        fun dec(k: String, v: Double?, decimals: Int) { key(k); sb.append(v?.takeIf { it.isFinite() }?.let { SurveyRecords.fmt(it, decimals) } ?: "null") }
        fun bool(k: String, v: Boolean?) { key(k); sb.append(v?.toString() ?: "null") }
        fun raw(k: String, json: String) { key(k); sb.append(json) }
        fun done(): String = sb.append('}').toString()
    }
}

/** What the clip logger changed in one step, for the writer: lines to add to a clip's file, in order. */
sealed interface ClipEvent {
    val clipId: String
    data class Started(val clip: SurveyClip) : ClipEvent { override val clipId get() = clip.id }
    data class Sampled(override val clipId: String, val sample: ClipSample) : ClipEvent
    data class GapOpened(override val clipId: String, val index: Int, val gap: ClipGap) : ClipEvent
    data class GapClosed(override val clipId: String, val index: Int, val endMs: Long) : ClipEvent
    data class Ended(val clip: SurveyClip) : ClipEvent { override val clipId get() = clip.id }
}

/** The file line for an event. */
fun ClipEvent.line(): String = when (this) {
    is ClipEvent.Started -> SurveyClips.headerLine(clip)
    is ClipEvent.Sampled -> SurveyClips.sampleLine(sample)
    is ClipEvent.GapOpened -> SurveyClips.gapOpenLine(index, gap)
    is ClipEvent.GapClosed -> SurveyClips.gapCloseLine(index, endMs)
    is ClipEvent.Ended -> SurveyClips.endLine(clip)
}

/**
 * Turns the drone's recording state, watched over time, into clips: a clip starts when the camera is seen recording and
 * ends when it is seen not recording. It only watches; it never starts or stops the camera. Call [observe] a few times a
 * second (all calls on one thread). Samples are taken once a second while telemetry is fresh; stale or missing telemetry
 * opens a gap instead (never a carried-over value). A clip whose start wasn't seen (already recording when first seen,
 * or after the app or link came back) is partial.
 */
class ClipRecorder(private val newId: () -> String) {
    var clip: SurveyClip? = null
        private set
    /** Whether a fresh link last showed the camera not recording (true), recording (false)... null when unknown. */
    private var lastSeenRecording: Boolean? = null
    private var nextSampleMs = 0L
    private var openGap: Int? = null
    /** Sampling paused because the phone couldn't save (see [storageFailed]). */
    var storagePaused = false
        private set

    /** [zoomFactor]: the zoom the camera confirmed now ([ZoomFlow.factor]), null while uncertain. */
    data class Meta(val demo: Boolean, val appVersion: String?, val cameraSetting: String?, val ground: SurveyGround, val zoomFactor: Double? = 1.0)

    fun observe(nowMs: Long, t: Telemetry, ageMs: Long?, saving: Boolean, meta: Meta): List<ClipEvent> {
        val out = ArrayList<ClipEvent>(2)
        val fresh = SurveyClips.fresh(t, ageMs)
        val c = clip
        if (c == null) {
            if (saving && fresh && t.recording) start(nowMs, t, ageMs, meta, startSeen = lastSeenRecording == false, out)
            lastSeenRecording = if (fresh) t.recording else null
            return out
        }
        if (!saving) { end(nowMs, SurveyClips.END_LOGGING_OFF, out); lastSeenRecording = if (fresh) t.recording else null; return out }
        // the camera's own state says it stopped (camera state comes separately from the flight controller's)
        if (t.connected && !t.recording) { end(nowMs, SurveyClips.END_RECORDING_STOPPED, out); lastSeenRecording = if (fresh) false else null; return out }
        if (!fresh) {
            if (!storagePaused && openGap == null) openGap(nowMs, if (!t.connected) SurveyClips.GAP_LINK_LOST else SurveyClips.GAP_TELEMETRY_STALE, out)
            lastSeenRecording = null
            return out
        }
        lastSeenRecording = true
        val g = openGap
        if (g != null && !storagePaused) {
            val cur = clip!!
            // back after a gap: the same recording only if the camera's own recording time still matches the clip's
            val expected = (cur.cameraElapsedAtStartSec ?: 0) + ((nowMs - cur.startEpochMs) / 1000).toInt()
            if (cur.gaps[g].reason == SurveyClips.GAP_LINK_LOST && abs(t.recordingSec - expected) > SurveyClips.SAME_RECORDING_TOLERANCE_SEC) {
                // the old clip ended somewhere inside the gap; the gap runs to now and the new recording is a partial clip
                end(nowMs, SurveyClips.END_RECORDING_CHANGED, out)
                start(nowMs, t, ageMs, meta, startSeen = false, out)
                return out
            }
            closeGap(nowMs, out)
        }
        if (storagePaused) return out
        val cur = clip!!
        val off = nowMs - cur.startEpochMs
        if (off >= nextSampleMs) sampleNow(off, nowMs, t, ageMs, meta, out)
        return out
    }

    /** The phone couldn't save: stop sampling and open a storage gap until [storageResumed]. */
    fun storageFailed(nowMs: Long): List<ClipEvent> {
        if (storagePaused) return emptyList()
        storagePaused = true
        val out = ArrayList<ClipEvent>(2)
        if (clip?.state == ClipState.RECORDING) {
            closeGap(nowMs, out)
            openGap(nowMs, SurveyClips.GAP_STORAGE, out)
        }
        return out
    }

    /** Storage works again: close the storage gap (it stays in the clip) and carry on sampling. */
    fun storageResumed(nowMs: Long): List<ClipEvent> {
        if (!storagePaused) return emptyList()
        storagePaused = false
        val out = ArrayList<ClipEvent>(1)
        val c = clip
        if (c?.state == ClipState.RECORDING && openGap != null) {
            closeGap(nowMs, out)
            val slot = 0L.coerceAtLeast(((nowMs - c.startEpochMs) / SurveyClips.SAMPLE_MS) * SurveyClips.SAMPLE_MS)
            nextSampleMs = maxOf(slot, c.samples.lastOrNull()?.let { it.offsetMs + SurveyClips.MIN_SPACING_MS } ?: 0L)
        }
        return out
    }

    /** Ends the running clip (the drone shown changed, or the app is closing it for another reason). */
    fun stop(nowMs: Long, reason: String): List<ClipEvent> {
        val out = ArrayList<ClipEvent>(2)
        if (clip?.state == ClipState.RECORDING) end(nowMs, reason, out)
        lastSeenRecording = null
        return out
    }

    private fun start(nowMs: Long, t: Telemetry, ageMs: Long?, meta: Meta, startSeen: Boolean, out: MutableList<ClipEvent>) {
        val c = SurveyClip(
            id = newId(), startEpochMs = nowMs, startSeen = startSeen, cameraElapsedAtStartSec = if (startSeen) 0 else t.recordingSec.takeIf { it > 0 },
            demo = meta.demo, appVersion = meta.appVersion, droneModel = t.modelName ?: t.model.label, cameraSetting = meta.cameraSetting,
            takeoffAboveGroundM = meta.ground.takeoffAboveGroundM, groundAtHomeM = meta.ground.groundAtHomeM?.takeIf { it.isFinite() },
            home = t.home?.takeIf { it.valid },
        )
        clip = c; openGap = null; nextSampleMs = 0L
        out += ClipEvent.Started(c)
        if (!storagePaused) sampleNow(0L, nowMs, t, ageMs, meta, out)
        else openGap(nowMs, SurveyClips.GAP_STORAGE, out)
    }

    private fun sampleNow(off: Long, nowMs: Long, t: Telemetry, ageMs: Long?, meta: Meta, out: MutableList<ClipEvent>) {
        val c = clip ?: return
        val s = SurveyClips.sample(off, nowMs, t, ageMs, meta.ground, meta.zoomFactor)
        clip = c.copy(samples = c.samples + s)
        // the next whole second after this one, but never sooner than MIN_SPACING_MS: a late tick doesn't bunch samples up
        nextSampleMs = maxOf((off / SurveyClips.SAMPLE_MS + 1) * SurveyClips.SAMPLE_MS, off + SurveyClips.MIN_SPACING_MS)
        out += ClipEvent.Sampled(c.id, s)
    }

    private fun openGap(nowMs: Long, reason: String, out: MutableList<ClipEvent>) {
        val c = clip ?: return
        val g = ClipGap((nowMs - c.startEpochMs).coerceAtLeast(0), null, reason)
        clip = c.copy(gaps = c.gaps + g)
        openGap = c.gaps.size
        out += ClipEvent.GapOpened(c.id, c.gaps.size, g)
    }

    private fun closeGap(nowMs: Long, out: MutableList<ClipEvent>) {
        val c = clip ?: return
        val i = openGap ?: return
        val end = (nowMs - c.startEpochMs).coerceAtLeast(c.gaps[i].startMs)
        clip = c.copy(gaps = c.gaps.toMutableList().also { it[i] = it[i].copy(endMs = end) })
        openGap = null
        out += ClipEvent.GapClosed(c.id, i, end)
    }

    private fun end(atMs: Long, reason: String, out: MutableList<ClipEvent>) {
        closeGap(atMs, out)
        val c = clip ?: return
        val done = c.copy(state = ClipState.DONE, endOffsetMs = (atMs - c.startEpochMs).coerceAtLeast(c.samples.lastOrNull()?.offsetMs ?: 0L), endReason = reason)
        out += ClipEvent.Ended(done)
        clip = null; openGap = null
    }
}
