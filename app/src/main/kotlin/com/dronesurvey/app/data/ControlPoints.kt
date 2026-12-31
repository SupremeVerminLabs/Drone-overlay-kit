package com.dronesurvey.app.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.dronesurvey.core.ControlPoint
import com.dronesurvey.core.GroundControl
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Ground control points placed by standing on each marker with the phone (Full survey mode › GCPs), kept on the phone in
 * files/survey/gcp.jsonl and shared as tools/gcp's points.txt. Nothing is sent anywhere but where the pilot shares it.
 */
class ControlPoints(private val context: Context) {
    private val file = File(context.filesDir, "survey/gcp.jsonl")
    private val _points = MutableStateFlow(load())
    val points: StateFlow<List<ControlPoint>> = _points

    private fun load(): List<ControlPoint> = runCatching { if (file.exists()) file.readLines().mapNotNull { GroundControl.fromJson(it) } else emptyList() }
        .getOrElse { Log.w(TAG, "read", it); emptyList() }

    // one change at a time, each made to the list the one before it left: overlapping ones would drop a point or the file
    private val saving = kotlinx.coroutines.sync.Mutex()

    private suspend fun edit(change: (List<ControlPoint>) -> List<ControlPoint>) = saving.withLock {
        val list = change(_points.value)
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(list.joinToString("") { GroundControl.toJson(it) + "\n" })
            if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw java.io.IOException("Couldn't save the control points") }
        }
        _points.value = list
    }

    /** Adds or replaces (same marker number) a point. Main thread. */
    suspend fun put(p: ControlPoint) = edit { l -> (l.filter { it.id != p.id } + p).sortedBy { it.id } }

    suspend fun remove(id: Int) = edit { l -> l.filter { it.id != id } }

    /** Fills in [p]'s ground height once it is known, unless that marker was removed or saved again meanwhile. */
    suspend fun setGround(p: ControlPoint, groundMslM: Double) {
        if (_points.value.none { it.id == p.id && it.epochMs == p.epochMs }) return
        edit { l -> l.map { if (it.id == p.id && it.epochMs == p.epochMs) it.copy(groundMslM = groundMslM) else it } }
    }

    /** Writes points.txt to the share folder and returns Android's share sheet for it. */
    suspend fun shareIntent(): Intent {
        val out = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "survey-export").apply { mkdirs() }
            File(dir, "points.txt").also { it.writeText(GroundControl.pointsTxt(_points.value)) }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", out)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "DroneSurvey ground control points (points.txt)").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(out.name, uri)
        return Intent.createChooser(send, "Share control points").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    companion object { private const val TAG = "DroneSurvey/GCP" }
}
