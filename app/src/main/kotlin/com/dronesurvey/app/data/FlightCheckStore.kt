package com.dronesurvey.app.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.core.content.FileProvider
import com.dronesurvey.app.AppState
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.core.CheckKind
import com.dronesurvey.core.CheckSession
import com.dronesurvey.core.CheckSessions
import com.dronesurvey.core.DataFrom
import com.dronesurvey.core.FlownRun
import com.dronesurvey.core.StopCause
import com.dronesurvey.core.Telemetry
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Saved flight checks (core CheckSession.kt), one small JSON file each in files/checks, on this phone only. Kept apart from the
 * flight log and from the pilot's own answers in [FlightTestStore], which nothing here reads or writes. Nothing is uploaded: a
 * copy leaves only through Android's share sheet, on the pilot's tap, and not while Local data mode is on.
 */
class FlightCheckStore(private val context: Context) {
    private val dir = File(context.filesDir, "checks")
    // one writer at a time, in order
    private val io = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor().asCoroutineDispatcher())
    private val _sessions = MutableStateFlow<List<CheckSession>>(emptyList())
    /** Newest first. */
    val sessions: StateFlow<List<CheckSession>> = _sessions
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem

    init {
        io.launch {
            val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            val read = files.mapNotNull { f -> runCatching { f.readText() }.getOrNull()?.let(CheckSessions::fromJson) }
            if (read.size < files.size) _problem.value = "Checks that couldn't be read: ${files.size - read.size}."
            _sessions.update { now -> merge(read, now) }
        }
    }

    private fun merge(old: List<CheckSession>, new: List<CheckSession>) = (new + old).distinctBy { it.id }.sortedByDescending { it.id }

    /** Adds a check, or replaces its saved copy (a changed note). */
    fun save(s: CheckSession) {
        _sessions.update { merge(it, listOf(s)) }
        io.launch {
            try {
                dir.mkdirs()
                val tmp = File(dir, "${s.id}.tmp")
                tmp.writeText(CheckSessions.toJson(s))
                if (!tmp.renameTo(File(dir, "${s.id}.json"))) throw IOException("rename")
            } catch (e: IOException) {
                Log.w(TAG, "save", e)
                _problem.value = "The phone couldn't save a check. Check its free space."
            }
        }
    }

    fun note(id: Long, text: String) { _sessions.value.firstOrNull { it.id == id }?.let { save(it.copy(note = text.take(CheckSessions.NOTE_MAX))) } }

    /** Deletes one saved check for good. */
    fun delete(id: Long) {
        _sessions.update { l -> l.filter { it.id != id } }
        io.launch { File(dir, "$id.json").delete() }
    }

    /** The shared copy as a file in the app's share folder: exactly [CheckSessions.exportFields]. */
    suspend fun copyFile(s: CheckSession, withNote: Boolean): File = withContext(Dispatchers.IO) {
        LocalData.check(SHARING)
        val bytes = CheckSessions.exportJson(s, withNote).toByteArray()
        if (bytes.size >= CheckSessions.MAX_EXPORT_BYTES) throw IOException("This check is too big to share.")
        File(File(context.cacheDir, "survey-export").apply { mkdirs() }, "DroneSurvey-check.json").also { it.writeBytes(bytes) }
    }

    /** Android's share sheet for [copyFile], by the same route as the flight test report. */
    suspend fun shareIntent(s: CheckSession, withNote: Boolean): Intent {
        val out = copyFile(s, withNote)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", out)
        val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "DroneSurvey flight check").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(out.name, uri)
        return Intent.createChooser(send, "Share flight check").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    companion object {
        private const val TAG = "DroneSurvey/Checks"
        const val SHARING = "Sharing a check"
    }
}

/**
 * The hand-flown note (core [FlownRun]): reads the telemetry the app already has, 20 times a second for 30 s, and saves it. It
 * lives with the app, so the pilot can close the panel and watch the drone. It only reads: it calls nothing on the drone.
 */
class FlownNote(private val app: AppState) {
    private val _elapsedMs = MutableStateFlow<Long?>(null)
    /** How much is noted so far; null while nothing is being noted. */
    val elapsedMs: StateFlow<Long?> = _elapsedMs
    private var run: FlownRun? = null

    /** The app's automation is moving the drone, or may still be. */
    private fun byItself() = app.sticks.view.value.let { it.active || it.stopShown } || app.quickStart.view.value.active

    fun blocked(t: Telemetry): String? = FlownRun.block(t, byItself())

    /** Main thread. Does nothing while it can't be taken. */
    fun start() {
        val first = app.telemetry.value
        if (run != null || blocked(first) != null) return
        val source = app.source.value
        val began = System.currentTimeMillis()
        val r = FlownRun(SystemClock.elapsedRealtime()).also { run = it }
        _elapsedMs.value = 0L
        app.scope.launch {
            while (!r.over) {
                val t = app.telemetry.value
                val same = app.source.value === source && (t.modelName == null || t.modelName == first.modelName)
                r.feed(t, source.sticks?.stateAtMs, byItself(), same, SystemClock.elapsedRealtime())
                _elapsedMs.value = r.elapsedMs
                if (!r.over) delay(50)
            }
            app.flightChecks.save(CheckSession(began, CheckKind.FLOWN, DataFrom.of(first), first.modelName ?: first.model.label, BuildConfig.VERSION_NAME,
                r.elapsedMs, r.cause, samples = r.samples.toList()))
            run = null
            _elapsedMs.value = null
        }
    }

    /** The pilot ended it early: what was noted stays. */
    fun stop() { run?.stop(StopCause.PILOT) }
}

/** When the live picture last changed on screen, for the ground check's frame gaps. A time only: no picture is read or kept. */
object VideoFrames {
    /** Main thread. Set only while a ground check is open. */
    var listener: ((Long) -> Unit)? = null
    fun drawn() { listener?.invoke(SystemClock.elapsedRealtime()) }
}
