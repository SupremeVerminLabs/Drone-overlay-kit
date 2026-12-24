package com.dronesurvey.app.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.drone.DroneMediaFile
import com.dronesurvey.core.CaptureKind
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
 * this app. Kept in the app's own storage (files/survey/records.jsonl, one JSON record per line) and never uploaded; the
 * pilot shares an export (CSV, KML, GeoJSON) themselves through Android's share sheet. Building and writing the records is
 * in core ([SurveyRecords]); this class only stores them.
 */
class SurveyLog(private val context: Context) {
    enum class Format(val ext: String, val mime: String, val label: String) {
        CSV("csv", "text/csv", "CSV"),
        KML("kml", "application/vnd.google-earth.kml+xml", "KML"),
        GEOJSON("geojson", "application/geo+json", "GeoJSON"),
    }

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

    init { io.launch { load() } }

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
    fun capture(kind: CaptureKind, t: Telemetry, demo: Boolean, cameraSetting: String?): SurveyRecord {
        val r = SurveyRecords.build(UUID.randomUUID().toString(), System.currentTimeMillis(), kind, t, ground, demo, cameraSetting, BuildConfig.VERSION_NAME)
        synchronized(lock) { all += r; publish() }
        persist()
        return r
    }

    /** A file the drone reported: its name goes on the capture it belongs to (see [SurveyRecords.matchFile]). */
    fun onMediaFile(f: DroneMediaFile, t: Telemetry, demo: Boolean, cameraSetting: String?) {
        if (f.name.isBlank()) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            when (val m = SurveyRecords.matchFile(all.asReversed(), f.kind, f.index, now, t.shootingTimed)) {
                is SurveyRecords.FileMatch.Attach -> {
                    for (i in all.indices) if (all[i].id in m.ids) all[i] = SurveyRecords.withFile(all[i], f.name, f.index)
                    needsRewrite = true
                }
                SurveyRecords.FileMatch.NewIntervalPhoto -> {
                    all += SurveyRecords.withFile(
                        SurveyRecords.build(UUID.randomUUID().toString(), now, CaptureKind.PHOTO, t, ground, demo, cameraSetting, BuildConfig.VERSION_NAME,
                            extraFlags = listOf(SurveyRecords.FLAG_INTERVAL)), f.name, f.index)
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
            if (rewrite) {
                val tmp = File(dir, "records.jsonl.tmp")
                tmp.bufferedWriter().use { w -> list.forEach { w.write(SurveyRecords.toJson(it)); w.write("\n") } }
                if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw java.io.IOException("Couldn't replace the survey log") }
            } else if (from < list.size) {
                file.appendText(list.subList(from, list.size).joinToString("") { SurveyRecords.toJson(it) + "\n" })
            }
        } catch (e: Exception) {
            Log.w(TAG, "write", e)
            // try again, whole, next time
            synchronized(lock) { needsRewrite = true }
        }
    }

    /** Writes every record (oldest first) to a file for sharing, and returns it. */
    suspend fun export(format: Format): File = withContext(Dispatchers.IO) {
        val list = synchronized(lock) { all.toList() }
        if (list.isEmpty()) throw IllegalStateException("No captures logged yet.")
        exportDir.mkdirs()
        // earlier exports older than a day are no longer being shared
        exportDir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000L) it.delete() }
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now())
        val out = File(exportDir, "DroneSurvey-log-${stamp}Z.${format.ext}")
        out.writeText(when (format) {
            Format.CSV -> SurveyRecords.toCsv(list)
            Format.KML -> SurveyRecords.toKml(list)
            Format.GEOJSON -> SurveyRecords.toGeoJson(list)
        })
        out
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

    companion object { private const val TAG = "DroneSurvey/Survey" }
}
