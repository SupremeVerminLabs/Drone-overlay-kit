package com.dronesurvey.app.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.core.CheckAnswer
import com.dronesurvey.core.FlightCheckSection
import com.dronesurvey.core.FlightTests
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The in-app flight tests (Full survey mode › Tools): docs/FLIGHT_TESTS.md as packed into this build (assets), and the
 * pilot's Pass / Fail / Skip and notes in files/survey/flight_tests.json. Shared as a Markdown report. Phone only.
 */
class FlightTestStore(private val context: Context) {
    private val file = File(context.filesDir, "survey/flight_tests.json")
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The checks, or empty when this build has no copy of the file. */
    val sections: List<FlightCheckSection> by lazy {
        runCatching { context.assets.open("FLIGHT_TESTS.md").bufferedReader().use { FlightTests.parse(it.readText()) } }.getOrElse { Log.w(TAG, "no checks", it); emptyList() }
    }

    private val _answers = MutableStateFlow(runCatching { if (file.exists()) FlightTests.answersFromJson(file.readText()) else emptyMap() }.getOrDefault(emptyMap()))
    val answers: StateFlow<Map<String, CheckAnswer>> = _answers

    /** Sets (or with null clears) one check's answer and saves. Main thread. */
    fun answer(key: String, a: CheckAnswer?) {
        val n = if (a == null) _answers.value - key else _answers.value + (key to a)
        _answers.value = n
        io.launch {
            // one save at a time, each writing the newest answers, so a slow older save never lands last or loses the file
            saving.withLock {
                runCatching {
                    file.parentFile?.mkdirs()
                    val tmp = File(file.path + ".tmp"); tmp.writeText(FlightTests.answersToJson(_answers.value))
                    if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
                }.onFailure { Log.w(TAG, "save", it) }
            }
        }
    }
    private val saving = kotlinx.coroutines.sync.Mutex()

    /** The report as a file in the share folder and Android's share sheet for it. */
    suspend fun shareIntent(drone: String?): Intent {
        val out = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "survey-export").apply { mkdirs() }
            File(dir, "DroneSurvey-flight-tests.md").also { it.writeText(FlightTests.report(sections, _answers.value, BuildConfig.VERSION_NAME, drone, System.currentTimeMillis())) }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", out)
        val send = Intent(Intent.ACTION_SEND).setType("text/markdown").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "DroneSurvey flight tests").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(out.name, uri)
        return Intent.createChooser(send, "Share flight test results").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    companion object { private const val TAG = "DroneSurvey/Tests" }
}
