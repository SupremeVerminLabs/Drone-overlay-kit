package com.dronesurvey.app.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.dronesurvey.core.PdfInput
import com.dronesurvey.core.Paper
import com.dronesurvey.core.Sites
import com.dronesurvey.core.SurveyPdf
import com.dronesurvey.core.SurveySite
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Full survey mode's sites (places surveyed over several visits, with the mine form) in files/survey/sites.jsonl, and the
 * survey PDF written for the share sheet. On the phone only.
 */
class SiteStore(private val context: Context) {
    private val file = File(context.filesDir, "survey/sites.jsonl")
    private val _sites = MutableStateFlow(load())
    val sites: StateFlow<List<SurveySite>> = _sites

    /** The last PDF made, for the emulator tests (which also set [noShareForTest] so the share sheet doesn't cover the app). */
    val lastPdf = MutableStateFlow<File?>(null)
    @Volatile var noShareForTest = false

    private fun load(): List<SurveySite> = runCatching { if (file.exists()) file.readLines().mapNotNull { Sites.fromJson(it) } else emptyList() }
        .getOrElse { Log.w(TAG, "read", it); emptyList() }

    // one save at a time, in order: overlapping saves of the same tmp file could land an older copy last or lose the file
    private val saving = kotlinx.coroutines.sync.Mutex()

    private suspend fun save(list: List<SurveySite>) = saving.withLock { withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(list.joinToString("") { Sites.toJson(it) + "\n" })
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw java.io.IOException("Couldn't save the sites") }
    } }

    /** Adds or replaces (same id) a site. Main thread. */
    suspend fun put(s: SurveySite) {
        val n = if (_sites.value.any { it.id == s.id }) _sites.value.map { if (it.id == s.id) s else it } else _sites.value + s
        _sites.value = n; save(n)
    }

    suspend fun remove(id: String) { val n = _sites.value.filter { it.id != id }; _sites.value = n; save(n) }

    /** Writes the survey PDF to the share folder; returns the file and its page count. */
    suspend fun writePdf(input: PdfInput, paper: Paper, cancelled: () -> Boolean): Pair<File, Int> = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "survey-export").apply { mkdirs() }
        val name = input.title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '-').ifEmpty { "Survey" }.take(40)
        val out = File(dir, "$name.pdf")
        val pages = out.outputStream().buffered().use { SurveyPdf.write(it, input, paper, cancelled) }
        out to pages
    }

    fun shareIntent(pdf: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", pdf)
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, pdf.nameWithoutExtension).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(pdf.name, uri)
        return Intent.createChooser(send, "Share the survey PDF").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    companion object { private const val TAG = "DroneSurvey/Sites" }
}
