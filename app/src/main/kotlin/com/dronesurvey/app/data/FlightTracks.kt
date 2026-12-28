package com.dronesurvey.app.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.dronesurvey.core.FlightTrackCsv
import com.dronesurvey.core.SurveyGround
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.TrackEvent
import com.dronesurvey.core.TrackRecorder
import com.dronesurvey.core.TrackSummary
import java.io.File
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The flight track log on the phone: one file per flight in files/tracks/ (Litchi V2 CSV, see core FlightTrackCsv), lines
 * appended as the flight goes. Never uploaded; the pilot shares a flight as CSV (for Airdata), GPX or KML through Android's
 * share sheet. Read only: nothing here talks to the drone.
 */
class FlightTracks(private val context: Context) {
    enum class Format(val ext: String, val mime: String, val label: String) {
        CSV("csv", "text/csv", "CSV for Airdata"),
        GPX("gpx", "application/gpx+xml", "GPX"),
        KML("kml", "application/vnd.google-earth.kml+xml", "KML"),
    }

    data class Flight(val id: String, val file: File, val summary: TrackSummary?, val demo: Boolean, val recording: Boolean)

    private val dir = File(context.filesDir, "tracks").apply { mkdirs() }
    private val exportDir = File(context.cacheDir, "track-export")
    // one writer at a time, in order
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val io = CoroutineScope(SupervisorJob() + writer)
    private val recorder = TrackRecorder({ UUID.randomUUID().toString().take(8) })
    private var openFile: File? = null
    private var openStartMs = 0L
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private val _flights = MutableStateFlow<List<Flight>>(emptyList())
    /** Newest first. */
    val flights: StateFlow<List<Flight>> = _flights

    init { io.launch { refresh() } }

    /** Main thread, a few times a second. */
    fun tick(t: Telemetry, ageMs: Long?, ground: SurveyGround) = handle(recorder.observe(System.currentTimeMillis(), t, ageMs, ground))

    /** The shown drone changed (demo on or off): the open flight belongs to the old one. */
    fun sourceChanged() = handle(listOfNotNull(recorder.end()))

    private fun handle(events: List<TrackEvent>) {
        if (events.isEmpty()) return
        io.launch {
            for (e in events) try {
                when (e) {
                    is TrackEvent.Started -> {
                        openStartMs = e.startEpochMs
                        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC)
                            .format(java.time.Instant.ofEpochMilli(e.startEpochMs))
                        openFile = File(dir, "${stamp}Z-${e.id}.csv").also { it.writeText(FlightTrackCsv.headerLine()) }
                    }
                    is TrackEvent.Point -> openFile?.appendText(FlightTrackCsv.line(e.point, openStartMs, zone))
                    is TrackEvent.Ended -> { openFile = null; refresh() }
                }
            } catch (ex: Exception) {
                // a full phone loses track points, never anything else; the next flight tries again
                Log.w(TAG, "track write", ex)
            }
        }
    }

    private fun refresh() {
        val open = openFile
        _flights.value = (dir.listFiles { f -> f.name.endsWith(".csv") } ?: emptyArray()).sortedByDescending { it.name }.map { f ->
            val pts = runCatching { FlightTrackCsv.parse(f.readText()) }.getOrElse { emptyList() }
            Flight(f.nameWithoutExtension, f, FlightTrackCsv.summary(pts), pts.firstOrNull()?.droneType?.startsWith("Demo") == true, f == open)
        }
    }

    /** Re-reads the list (the panel calls this when it opens, so a flight in progress shows its points so far). */
    fun reload() { io.launch { refresh() } }

    fun delete(f: Flight) { io.launch { if (f.file != openFile) f.file.delete(); refresh() } }

    /** Writes [f] as [format] to the app's cache for the share sheet, and returns the file. */
    suspend fun export(f: Flight, format: Format): File = withContext(writer) {
        val text = f.file.readText()
        val pts = FlightTrackCsv.parse(text)
        if (pts.isEmpty()) throw IllegalStateException("This flight has no points.")
        val name = FlightTrackCsv.exportName(pts.first().epochMs, zone, format.ext)
        exportDir.mkdirs()
        exportDir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000L) it.delete() }
        File(exportDir, name).also {
            it.writeText(when (format) {
                Format.CSV -> text
                Format.GPX -> FlightTrackCsv.gpx(pts, name.substringBeforeLast('.'))
                Format.KML -> FlightTrackCsv.kml(pts, name.substringBeforeLast('.'))
            })
        }
    }

    fun shareIntent(out: File, format: Format): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", out)
        val send = Intent(Intent.ACTION_SEND).setType(format.mime).putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "DroneSurvey flight track (${format.label})")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(out.name, uri)
        return Intent.createChooser(send, "Share flight track").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    companion object { private const val TAG = "DroneSurvey/Track" }
}
