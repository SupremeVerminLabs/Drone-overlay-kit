package com.dronesurvey.app.data

import android.util.Log
import com.dronesurvey.core.ClipEvent
import com.dronesurvey.core.ClipRecorder
import com.dronesurvey.core.ClipState
import com.dronesurvey.core.SurveyClip
import com.dronesurvey.core.SurveyClips
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.line
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Survey data for video clips: while the drone's camera is seen recording, one sample a second of where the drone was and
 * which way the camera pointed, with explicit gaps where telemetry was missing (see core [ClipRecorder]). It only watches
 * the recording state; it never starts, stops or retries the camera.
 *
 * Each clip is one file, files/survey/clips/<id>.jsonl, appended a line at a time by one background writer with a bounded
 * queue, and synced to the phone's storage after each write. A file with no end line found after a restart is shown as an
 * unfinished clip; it is never joined to a later one.
 *
 * All calls except the writer's own work run on the main thread.
 */
class SurveyClipLog(
    surveyDir: File,
    /** Called on the main thread when a write fails: the clip being written and its last saved offset, if any. */
    private val onFailed: (clipId: String?, lastSavedOffsetMs: Long?, message: String) -> Unit,
    /** Called on the main thread after each successful write. */
    private val onSaved: () -> Unit,
    /** Test hook (emulator tests only): writes fail as if the phone's storage were full. */
    private val failWrites: () -> Boolean,
) {
    /** What the strip shows about the clip being logged now. [savedSamples] counts samples already synced to storage. */
    data class Live(val id: String, val startEpochMs: Long, val partial: Boolean, val savedSamples: Int, val lastSavedOffsetMs: Long?)

    private val dir = File(surveyDir, "clips").apply { mkdirs() }
    private val io = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor().asCoroutineDispatcher())
    private val recorder = ClipRecorder { UUID.randomUUID().toString() }

    private sealed interface Job {
        val clipId: String
        data class Append(override val clipId: String, val lines: List<String>, val samples: Int, val lastOffsetMs: Long?) : Job
        data class Rewrite(val clip: SurveyClip) : Job { override val clipId get() = clip.id }
    }

    /** At most this many writes wait; a writer that falls this far behind counts as a storage failure. */
    private val queue = Channel<Job>(QUEUE)

    // main thread only
    private val finished = ArrayList<SurveyClip>()
    /** Clips whose files must be written whole once storage works again. */
    private val dirty = LinkedHashSet<String>()
    @Volatile private var failed = false
    private var live: Live? = null

    private val _clips = MutableStateFlow<List<SurveyClip>>(emptyList())
    /** Every clip, newest first: the one being logged now (state RECORDING), then finished and unfinished ones. */
    val clips: StateFlow<List<SurveyClip>> = _clips
    private val _live = MutableStateFlow<Live?>(null)
    val current: StateFlow<Live?> = _live

    @Volatile var loaded = false
        private set

    init {
        io.launch {
            val read = (dir.listFiles { f -> f.name.endsWith(".jsonl") } ?: emptyArray()).mapNotNull { f ->
                runCatching { SurveyClips.parse(f.readLines()) }.onFailure { Log.w(TAG, "read ${f.name}", it) }.getOrNull()
            }
            withContext(Dispatchers.Main) {
                val known = finished.map { it.id }.toSet() + listOfNotNull(recorder.clip?.id)
                finished.addAll(0, read.filter { it.id !in known })
                finished.sortBy { it.startEpochMs }
                publish()
                loaded = true
            }
            for (job in queue) {
                if (failed) { withContext(Dispatchers.Main) { dirty += job.clipId }; continue }
                try {
                    write(job)
                    withContext(Dispatchers.Main) { saved(job) }
                } catch (e: Exception) {
                    Log.w(TAG, "write", e)
                    failed = true
                    withContext(Dispatchers.Main) { writeFailed(job, e.message ?: e.javaClass.simpleName) }
                }
            }
        }
    }

    private fun file(id: String) = File(dir, "$id.jsonl")

    private fun write(job: Job) {
        if (failWrites()) throw IOException("No space left on the phone (test)")
        when (job) {
            is Job.Append -> FileOutputStream(file(job.clipId), true).use { out ->
                out.write(job.lines.joinToString("") { it + "\n" }.toByteArray())
                out.flush(); out.fd.sync()
            }
            is Job.Rewrite -> {
                val tmp = File(dir, "${job.clip.id}.jsonl.tmp")
                FileOutputStream(tmp).use { out -> out.write(SurveyClips.lines(job.clip).joinToString("") { it + "\n" }.toByteArray()); out.flush(); out.fd.sync() }
                if (!tmp.renameTo(file(job.clip.id))) { file(job.clip.id).delete(); if (!tmp.renameTo(file(job.clip.id))) throw IOException("Couldn't replace the clip file") }
            }
        }
    }

    private fun saved(job: Job) {
        val l = live ?: run { onSaved(); return }
        if (l.id == job.clipId) {
            live = when (job) {
                is Job.Append -> l.copy(savedSamples = l.savedSamples + job.samples, lastSavedOffsetMs = job.lastOffsetMs ?: l.lastSavedOffsetMs)
                is Job.Rewrite -> l.copy(savedSamples = job.clip.samples.size, lastSavedOffsetMs = job.clip.samples.lastOrNull()?.offsetMs ?: l.lastSavedOffsetMs)
            }
            _live.value = live
        }
        onSaved()
    }

    private fun writeFailed(job: Job, message: String) {
        dirty += job.clipId
        apply(recorder.storageFailed(System.currentTimeMillis()), send = false)
        onFailed(job.clipId, live?.takeIf { it.id == job.clipId }?.lastSavedOffsetMs, message)
    }

    /** Watches one moment of telemetry (main thread, a few times a second). */
    fun tick(t: Telemetry, ageMs: Long?, saving: Boolean, meta: ClipRecorder.Meta) {
        apply(recorder.observe(System.currentTimeMillis(), t, ageMs, saving, meta), send = true)
    }

    /** The drone shown changed (demo on or off): a running clip ends here. */
    fun sourceChanged() = apply(recorder.stop(System.currentTimeMillis(), SurveyClips.END_SOURCE_CHANGED), send = true)

    /** Something else couldn't write (the photo records): pause clip sampling too, with a storage gap. */
    fun pauseForStorage() {
        failed = true
        recorder.clip?.id?.let { dirty += it }
        apply(recorder.storageFailed(System.currentTimeMillis()), send = false)
    }

    /** Storage checked out again: close the storage gap (it stays in the clip) and write every clip that missed writes whole. */
    fun resume() {
        failed = false
        apply(recorder.storageResumed(System.currentTimeMillis()), send = false)
        recorder.clip?.id?.let { dirty += it }
        val ids = dirty.toList(); dirty.clear()
        for (id in ids) {
            val c = recorder.clip?.takeIf { it.id == id } ?: finished.firstOrNull { it.id == id } ?: continue
            send(Job.Rewrite(c))
        }
    }

    private fun apply(events: List<ClipEvent>, send: Boolean) {
        if (events.isEmpty()) return
        for (e in events) when (e) {
            is ClipEvent.Started -> { live = Live(e.clip.id, e.clip.startEpochMs, e.clip.partial, 0, null) }
            is ClipEvent.Ended -> { finished += e.clip; if (live?.id == e.clip.id) live = null }
            else -> {}
        }
        _live.value = live
        publish()
        // one write per clip touched, in order
        if (send && !failed) {
            for ((id, evs) in events.groupBy { it.clipId }) {
                val samples = evs.filterIsInstance<ClipEvent.Sampled>()
                send(Job.Append(id, evs.map { it.line() }, samples.size, samples.lastOrNull()?.sample?.offsetMs))
            }
        } else events.forEach { dirty += it.clipId }
    }

    private fun send(job: Job) {
        if (!queue.trySend(job).isSuccess) {
            // the writer has fallen too far behind: treat it like a failed write
            failed = true
            writeFailed(job, "The phone isn't keeping up with survey writes")
        }
    }

    private fun publish() {
        val running = recorder.clip?.takeIf { it.state == ClipState.RECORDING }
        _clips.value = listOfNotNull(running) + finished.asReversed()
    }

    companion object {
        private const val TAG = "DroneSurvey/Clips"
        private const val QUEUE = 64
    }
}
