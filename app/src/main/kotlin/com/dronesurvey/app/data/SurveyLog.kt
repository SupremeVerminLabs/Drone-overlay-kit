package com.dronesurvey.app.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.drone.DroneMediaFile
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.ClipSubtitles
import com.dronesurvey.core.SurveyClip
import com.dronesurvey.core.SurveyExport
import com.dronesurvey.core.SurveyGround
import com.dronesurvey.core.SurveyRecord
import com.dronesurvey.core.SurveyRecords
import com.dronesurvey.core.Telemetry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The survey log: a record of where the drone was and which way the camera pointed for every photo and video taken from
 * this app, and one sample a second for each video clip ([clips]). Kept in the app's own storage (files/survey/records.jsonl,
 * one JSON record per line; files/survey/clips/) and never uploaded; the pilot shares an export (CSV, JSON, KML, GeoJSON)
 * themselves through Android's share sheet or saves a copy with Android's file picker. Exports leave location out unless
 * the pilot includes it for that one copy. Building and writing the records is in core ([SurveyRecords], [SurveyExport]);
 * this class only stores them. A write that fails pauses logging (never the camera) until [retryStorage] works.
 */
class SurveyLog(private val context: Context) {
    /** Export formats. KML and GeoJSON are maps: they only make sense with location in the copy. */
    enum class Format(val ext: String, val mime: String, val label: String, val needsLocation: Boolean) {
        CSV("csv", "text/csv", "CSV", false),
        JSON("json", "application/json", "JSON", false),
        KML("kml", "application/vnd.google-earth.kml+xml", "KML", true),
        GEOJSON("geojson", "application/geo+json", "GeoJSON", true),
        // photo positions for photogrammetry programs (core SurveyExport.photoPoses)
        ODM_GEO("geo.txt", "text/plain", "WebODM", true),
        METASHAPE("metashape.csv", "text/csv", "Metashape", true),
        // one clip's flight data as subtitles to sit beside its video (core ClipSubtitles)
        SUBTITLES("srt", "application/x-subrip", "Subtitles", false);

        val photogrammetry: Boolean get() = this == ODM_GEO || this == METASHAPE
    }

    /** What an export holds: everything, one photo or video record, or one clip. */
    sealed interface Scope {
        data object All : Scope
        data class Record(val id: String) : Scope
        data class Clip(val id: String) : Scope
    }

    /** Why survey data isn't being saved right now. Logging (and only logging) is paused until [retryStorage] works. */
    data class StorageProblem(val sinceMs: Long, val lastSavedMs: Long?, val clipId: String?, val lastSavedOffsetMs: Long?, val message: String)

    private val dir = File(context.filesDir, "survey").apply { mkdirs() }
    private val file = File(dir, "records.jsonl")
    private val exportDir = File(context.cacheDir, "survey-export")
    // one writer at a time, in order
    private val io = CoroutineScope(SupervisorJob() + java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher())
    private val lock = Any()

    /** Every record, oldest first (as in the file). */
    private val all = ArrayList<SurveyRecord>()
    /** How many of [all] are already in the file, when [needsRewrite] is false. */
    private var written = 0
    private var needsRewrite = false

    private val _records = MutableStateFlow<List<SurveyRecord>>(emptyList())
    /** Newest first. */
    val records: StateFlow<List<SurveyRecord>> = _records

    /** True once the saved records have been read. */
    @Volatile var loaded = false
        private set

    /** The ground values the map uses for its footprint, kept up to date by the flying screen. */
    @Volatile var ground: SurveyGround = SurveyGround()

    /** Adds Full survey mode's survey info, photo number and tags to each new record ([SurveyModeStore.stamp]). */
    // shortcut: a photo taken in the first moment after start, before the saved log is read, can repeat a number; read first if that matters
    @Volatile var stamp: (SurveyRecord, List<SurveyRecord>) -> SurveyRecord = { r, _ -> r }

    /** Test hook for the emulator tests only: every survey write fails as if the phone's storage were full. */
    @Volatile var failWritesForTest = false

    @Volatile private var lastSavedMs: Long? = null
    private val _problem = MutableStateFlow<StorageProblem?>(null)
    /** Set when a survey write failed; cleared only by [retryStorage]. Never touches the camera. */
    val storageProblem: StateFlow<StorageProblem?> = _problem

    /** Video clips: one sample a second while the camera is seen recording. */
    val clips = SurveyClipLog(dir,
        onFailed = { id, off, msg -> reportProblem(id, off, msg) },
        onSaved = { lastSavedMs = System.currentTimeMillis() },
        failWrites = { failWritesForTest })

    init { io.launch { load() } }

    /** Main thread. */
    private fun reportProblem(clipId: String?, lastSavedOffsetMs: Long?, message: String) {
        if (_problem.value == null) _problem.value = StorageProblem(System.currentTimeMillis(), lastSavedMs, clipId, lastSavedOffsetMs, message)
    }

    /**
     * "Retry logging": checks only the phone's storage (free space and a test write). When it works, the problem clears,
     * clips carry on (their storage gap stays in them) and records that missed a write are saved. Never touches the camera.
     */
    suspend fun retryStorage(): Boolean {
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                if (failWritesForTest) throw java.io.IOException("No space left on the phone (test)")
                if (dir.usableSpace < MIN_FREE_BYTES) throw java.io.IOException("Less than 2 MB free")
                val probe = File(dir, "storage-check.tmp")
                java.io.FileOutputStream(probe).use { it.write(ByteArray(4096)); it.flush(); it.fd.sync() }
                probe.delete()
            }.isSuccess
        }
        if (!ok) return false
        withContext(Dispatchers.Main) {
            _problem.value = null
            clips.resume()
            synchronized(lock) { needsRewrite = true }
            persist()
        }
        return true
    }

    private fun load() {
        val lines = runCatching { if (file.exists()) file.readLines() else emptyList() }.getOrElse { Log.w(TAG, "read", it); emptyList() }
        val read = lines.filter { it.isNotBlank() }.mapNotNull { SurveyRecords.fromJson(it) }
        if (read.size < lines.count { it.isNotBlank() }) Log.w(TAG, "skipped ${lines.count { it.isNotBlank() } - read.size} unreadable line(s)")
        synchronized(lock) {
            // anything captured while the file was being read goes after what was already saved
            val early = all.toList()
            all.clear(); all.addAll(read); all.addAll(early)
            written = read.size
            if (early.isNotEmpty()) needsRewrite = true
            publish()
            loaded = true
        }
        if (needsRewrite) persist()
    }

    private fun publish() { _records.value = all.asReversed().toList() }

    /** Saves a record for a capture that just happened, and returns it (for the line shown on screen). */
    fun capture(kind: CaptureKind, t: Telemetry, demo: Boolean, cameraSetting: String?, zoomFactor: Double?): SurveyRecord {
        val built = SurveyRecords.build(UUID.randomUUID().toString(), System.currentTimeMillis(), kind, t, ground, demo, cameraSetting, BuildConfig.VERSION_NAME,
            zoomFactor = zoomFactor)
        val r = synchronized(lock) { stamp(built, all).also { all += it; publish() } }
        persist()
        return r
    }

    /** A file the drone reported: its name goes on the capture it belongs to (see [SurveyRecords.matchFile]). */
    fun onMediaFile(f: DroneMediaFile, t: Telemetry, demo: Boolean, cameraSetting: String?, saving: Boolean = true, zoomFactor: Double? = 1.0) {
        if (f.name.isBlank()) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            when (val m = SurveyRecords.matchFile(all.asReversed(), f.kind, f.index, now, t.shootingTimed)) {
                is SurveyRecords.FileMatch.Attach -> {
                    for (i in all.indices) if (all[i].id in m.ids) all[i] = SurveyRecords.withFile(all[i], f.name, f.index)
                    needsRewrite = true
                }
                SurveyRecords.FileMatch.NewIntervalPhoto -> {
                    // survey saving off: no new records
                    if (!saving) return
                    all += SurveyRecords.withFile(stamp(
                        SurveyRecords.build(UUID.randomUUID().toString(), now, CaptureKind.PHOTO, t, ground, demo, cameraSetting, BuildConfig.VERSION_NAME,
                            extraFlags = listOf(SurveyRecords.FLAG_INTERVAL), zoomFactor = zoomFactor), all), f.name, f.index)
                }
                SurveyRecords.FileMatch.Ignore -> return
            }
            publish()
        }
        persist()
    }

    /** Writes what changed: new lines at the end, or the whole file (through a temporary file) when a record was updated. */
    private fun persist() = io.launch {
        val (list, rewrite, from) = synchronized(lock) {
            Triple(all.toList(), needsRewrite, written).also { needsRewrite = false; written = all.size }
        }
        try {
            if (failWritesForTest) throw java.io.IOException("No space left on the phone (test)")
            if (rewrite) {
                val tmp = File(dir, "records.jsonl.tmp")
                tmp.bufferedWriter().use { w -> list.forEach { w.write(SurveyRecords.toJson(it)); w.write("\n") } }
                if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw java.io.IOException("Couldn't replace the survey log") }
            } else if (from < list.size) {
                file.appendText(list.subList(from, list.size).joinToString("") { SurveyRecords.toJson(it) + "\n" })
            }
            lastSavedMs = System.currentTimeMillis()
        } catch (e: Exception) {
            Log.w(TAG, "write", e)
            // try again, whole, next time
            synchronized(lock) { needsRewrite = true }
            withContext(Dispatchers.Main) {
                reportProblem(null, null, e.message ?: e.javaClass.simpleName)
                clips.pauseForStorage()
            }
        }
    }

    /** Whether [format] can hold anything for [scope] with or without location; null when it can, else why not. */
    fun unavailable(scope: Scope, format: Format, includeLocation: Boolean): String? = when {
        format.needsLocation && !includeLocation -> "${format.label} is a map file, so it needs precise location in the copy."
        format == Format.SUBTITLES && scope !is Scope.Clip -> "Subtitles go with one video: open a clip and export it."
        format.photogrammetry && scope is Scope.Clip -> "${format.label} holds photo positions; a clip has none."
        format.needsLocation && scope is Scope.Clip -> "${format.label} holds photo and video records; use CSV or JSON for a clip's samples."
        else -> null
    }

    /** The export's text (oldest first). Location is left out unless [includeLocation]; see core SurveyExport. */
    suspend fun exportText(scope: Scope, format: Format, includeLocation: Boolean): String = withContext(Dispatchers.Default) {
        unavailable(scope, format, includeLocation)?.let { throw IllegalStateException(it) }
        val allRecords = synchronized(lock) { all.toList() }
        val allClips = withContext(Dispatchers.Main) { clips.clips.value }.asReversed()
        val (records, clipList) = when (scope) {
            Scope.All -> allRecords to allClips
            is Scope.Record -> allRecords.filter { it.id == scope.id } to emptyList<SurveyClip>()
            is Scope.Clip -> emptyList<SurveyRecord>() to allClips.filter { it.id == scope.id }
        }
        if (records.isEmpty() && clipList.isEmpty()) throw IllegalStateException("Nothing logged yet.")
        when (format) {
            Format.CSV -> SurveyExport.csv(records, clipList, includeLocation)
            Format.JSON -> SurveyExport.json(records, clipList, includeLocation, System.currentTimeMillis(), BuildConfig.VERSION_NAME)
            Format.KML -> SurveyRecords.toKml(records)
            Format.GEOJSON -> SurveyRecords.toGeoJson(records)
            Format.SUBTITLES -> ClipSubtitles.srt(clipList.single(), includeLocation).also { if (it.isEmpty()) throw IllegalStateException("This clip has no flight data to show.") }
            Format.ODM_GEO, Format.METASHAPE -> {
                if (SurveyExport.photoPoses(records).isEmpty()) throw IllegalStateException("No photos with a position and the drone's file name yet.")
                if (format == Format.ODM_GEO) SurveyExport.odmGeo(records) else SurveyExport.metashapeCsv(records)
            }
        }
    }

    /** A file name for an export: DroneSurvey-log-20261224-184215Z.csv, with "-location" when it holds coordinates. */
    fun fileName(format: Format, includeLocation: Boolean): String {
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now())
        return "DroneSurvey-log-${stamp}Z${if (includeLocation) "-location" else ""}.${format.ext}"
    }

    /** Writes an export to a file in the app's cache for the share sheet, and returns it. */
    suspend fun export(scope: Scope, format: Format, includeLocation: Boolean): File {
        val text = exportText(scope, format, includeLocation)
        return withContext(Dispatchers.IO) {
            exportDir.mkdirs()
            // earlier exports older than a day are no longer being shared
            exportDir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000L) it.delete() }
            File(exportDir, fileName(format, includeLocation)).also { it.writeText(text) }
        }
    }

    /** "Save a copy": writes an export to the document the pilot picked in Android's file picker. */
    suspend fun saveTo(uri: android.net.Uri, scope: Scope, format: Format, includeLocation: Boolean) {
        val text = exportText(scope, format, includeLocation)
        withContext(Dispatchers.IO) {
            val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("Couldn't open the file")
            out.use { it.write(text.toByteArray()) }
        }
    }

    /** Android's share sheet for an exported file. */
    fun shareIntent(out: File, format: Format): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", out)
        val send = Intent(Intent.ACTION_SEND).setType(format.mime).putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "DroneSurvey survey log (${format.label})")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(out.name, uri)
        return Intent.createChooser(send, "Share survey log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    companion object {
        private const val TAG = "DroneSurvey/Survey"
        private const val MIN_FREE_BYTES = 2L * 1024 * 1024
    }
}
