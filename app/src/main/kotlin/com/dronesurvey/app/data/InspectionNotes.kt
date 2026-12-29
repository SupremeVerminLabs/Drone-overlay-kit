package com.dronesurvey.app.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.dronesurvey.core.InspectionNote
import com.dronesurvey.core.Inspections
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Inspection notes, on this phone only: one JSON line per marked problem (inspection/notes.jsonl) and its still beside it
 * (inspection/<id>.jpg). The report is written to the cache for the share sheet; nothing is sent anywhere by itself.
 */
class InspectionNotes(private val context: Context) {
    private val dir = File(context.filesDir, "inspection")
    private val file = File(dir, "notes.jsonl")
    private val reportDir = File(context.cacheDir, "inspection-report")
    // one writer at a time, in order
    private val io = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor().asCoroutineDispatcher())
    private val _notes = MutableStateFlow<List<InspectionNote>>(emptyList())
    /** Oldest first. */
    val notes: StateFlow<List<InspectionNote>> = _notes
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem

    init {
        io.launch {
            val lines = runCatching { file.readLines() }.getOrDefault(emptyList()).filter { it.isNotBlank() }
            val read = lines.mapNotNull(Inspections::fromJson)
            if (read.size < lines.size) _problem.value = "Inspection notes that couldn't be read: ${lines.size - read.size}."
            _notes.update { now -> (read + now).distinctBy { it.id }.sortedBy { it.epochMs } }
        }
    }

    fun photoFile(id: String) = File(dir, "$id.jpg")

    /** Saves a marked problem and its still. */
    fun add(n: InspectionNote, jpeg: ByteArray) {
        _notes.update { (it + n).sortedBy { x -> x.epochMs } }
        io.launch {
            try {
                dir.mkdirs()
                photoFile(n.id).writeBytes(jpeg)
                file.appendText(Inspections.toJson(n) + "\n")
            } catch (e: IOException) {
                Log.w(TAG, "add", e)
                _problem.value = "The phone couldn't save that note. Check its free space."
            }
        }
    }

    /** Removes one note and its still (its pin stays in My spots, which has its own Remove). */
    fun remove(id: String) {
        _notes.update { l -> l.filter { it.id != id } }
        rewrite { photoFile(id).delete() }
    }

    /** Removes every note and still, to start the next inspection. */
    fun clear() {
        val ids = _notes.value.map { it.id }
        _notes.value = emptyList()
        rewrite { ids.forEach { photoFile(it).delete() } }
    }

    private fun rewrite(then: () -> Unit) {
        val now = _notes.value
        io.launch {
            try {
                dir.mkdirs()
                val tmp = File(dir, "notes.tmp")
                tmp.writeText(now.joinToString("") { Inspections.toJson(it) + "\n" })
                if (!tmp.renameTo(file)) throw IOException("rename")
                then()
            } catch (e: IOException) {
                Log.w(TAG, "rewrite", e)
                _problem.value = "The phone couldn't save the change. Check its free space."
            }
        }
    }

    /** Writes the report (one HTML file, stills inside) to the cache and returns it. */
    suspend fun writeReport(title: String, appVersion: String?): File = withContext(Dispatchers.IO) {
        val list = _notes.value
        val html = Inspections.reportHtml(title, list, { n -> photoFile(n.id).takeIf { it.isFile }?.readBytes() }, System.currentTimeMillis(), appVersion = appVersion)
        reportDir.mkdirs()
        // earlier reports older than a day are no longer being shared
        reportDir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000L) it.delete() }
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.now())
        File(reportDir, "Inspection-$stamp.html").also { it.writeText(html) }
    }

    /** Android's share sheet for a report (email, Drive, Files, a printer through Chrome...). */
    fun shareIntent(out: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", out)
        val send = Intent(Intent.ACTION_SEND).setType("text/html").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, out.nameWithoutExtension.replace('-', ' '))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(out.name, uri)
        return Intent.createChooser(send, "Share inspection report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Opens the report in a browser on this phone (to read it, or print it to PDF from the browser's menu). */
    fun viewIntent(out: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", out)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/html")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    companion object { private const val TAG = "DroneSurvey/Inspect" }
}
