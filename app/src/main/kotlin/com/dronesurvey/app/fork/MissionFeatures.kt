package com.dronesurvey.app.fork

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionDemo
import com.dronesurvey.core.MissionException
import com.dronesurvey.core.MissionFormat
import com.dronesurvey.core.MissionRoute
import com.dronesurvey.core.ScanGuide
import com.dronesurvey.core.Telemetry
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A mission file the pilot opened, with the name of the file it came from. */
data class OpenMission(val mission: Mission, val fileName: String)

/**
 * Planner missions (feature fork, docs/MISSION_FORMAT.md): open a `.dsmission` file, check it, show it, and hand its waypoints
 * to the guided scan as the spots of a route. Nothing here sends anything to the drone. Each waypoint is then flown by hand
 * with the Lead me card, or as one reviewed leg at a time by the automated-sticks panel's One leg card, with every lock
 * unchanged (docs/AUTO_STICKS.md).
 */
class MissionFeatures(
    private val context: Context, private val scope: CoroutineScope, private val telemetry: StateFlow<Telemetry>, private val scan: ScanFeatures,
) {
    private val dir = File(context.filesDir, "missions").apply { mkdirs() }
    private val savedFile = File(dir, "open.${MissionFormat.EXTENSION}")
    private val sp = context.getSharedPreferences("missions", Context.MODE_PRIVATE)

    private val _open = MutableStateFlow<OpenMission?>(null)
    /** The mission being reviewed or flown, if any. */
    val open: StateFlow<OpenMission?> = _open
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    /** The guided-scan session started from the open mission (its id), so the panel knows the route is running. */
    private val _sessionId = MutableStateFlow(sp.getString("session", null))
    val sessionId: StateFlow<String?> = _sessionId

    /** A waypoint with no photo action counts as done once the drone has stayed on it this long (its hover time, if any). */
    private var onSpotSince = 0L
    private var onSpotIndex = -1

    init {
        scope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { savedFile.takeIf { it.exists() }?.readText() }.getOrNull() }
            if (saved != null && _open.value == null) {
                runCatching { MissionFormat.parse(saved) }.onSuccess { _open.value = OpenMission(it, sp.getString("file", null) ?: "mission") }
                    .onFailure { Log.w(TAG, "saved mission: ${it.message}") }
            }
        }
        scope.launch { telemetry.collect { onTelemetry(it) } }
    }

    /** True while the guided scan in progress is this mission's route. */
    fun running(): Boolean { val id = _sessionId.value; return id != null && scan.session.value?.id == id && _open.value != null }

    /** Reads a mission file the pilot picked. A bad file is refused with the reason and changes nothing. */
    fun openFile(uri: Uri) = scope.launch {
        try {
            val name = displayName(uri) ?: "mission.${MissionFormat.EXTENSION}"
            val text = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024); var total = 0L
                    while (true) { val r = input.read(buf); if (r < 0) break; total += r; if (total > MissionFormat.MAX_BYTES) throw MissionException("That file is too big to be a mission."); out.write(buf, 0, r) }
                    out.toString(Charsets.UTF_8.name())
                } ?: throw MissionException("Couldn't open that file.")
            }
            use(text, name)
        } catch (e: MissionException) {
            _message.value = e.message
        } catch (e: Exception) {
            _message.value = "Couldn't read that file: ${e.message}"
        }
    }

    /** Demo mode: a small sample mission around the demo drone's home point, with a few things the review warns about. */
    fun openSample(home: LatLon) = scope.launch { use(MissionDemo.sample(home), "Demo sample.${MissionFormat.EXTENSION}") }

    private suspend fun use(text: String, name: String) {
        if (running()) { _message.value = "End the mission's route first (Scan an area › End scan)."; return }
        val m = withContext(Dispatchers.Default) { MissionFormat.parse(text) }
        withContext(Dispatchers.IO) { runCatching { File(dir, "open.tmp").apply { writeText(text); renameTo(savedFile) } } }
        sp.edit().putString("file", name).apply()
        _open.value = OpenMission(m, name)
        _message.value = "Opened ${m.name}: ${m.route.size} waypoint${if (m.route.size == 1) "" else "s"}." +
            if (m.skipped.isNotEmpty()) " ${m.skipped.size} action${if (m.skipped.size == 1) " was" else "s were"} skipped." else ""
    }

    /** Hands the waypoints to the guided scan as its spots. Refused while another scan is running. */
    fun start(): Boolean {
        val o = _open.value ?: run { _message.value = "Open a mission first."; return false }
        if (running()) return true
        val id = scan.startRoute(MissionRoute.plan(o.mission), "mission")
        if (id == null) { _message.value = scan.message.value ?: "Couldn't start the route."; return false }
        _sessionId.value = id; sp.edit().putString("session", id).apply()
        _message.value = null
        return true
    }

    /** Closes the mission. Its route, if running, stays in Scan an area until it's ended there. */
    fun close() {
        if (running()) { _message.value = "End the mission's route first (Scan an area › End scan)."; return }
        _open.value = null; _sessionId.value = null
        sp.edit().remove("session").remove("file").apply()
        scope.launch(Dispatchers.IO) { savedFile.delete() }
        _message.value = null
    }

    fun clearMessage() { _message.value = null }

    /** What the pilot should do on arrival at waypoint [index] of the running mission, for the leg card and the panel. */
    fun arrivalNote(index: Int): String? {
        if (!running()) return null
        val w = _open.value?.mission?.route?.getOrNull(index) ?: return null
        return "On arrival: ${w.actionsLabel}. The app never presses the shutter or record for you."
    }

    private fun onTelemetry(t: Telemetry) {
        if (!running()) { onSpotIndex = -1; return }
        val s = scan.session.value ?: return
        val spot = s.targetSpot ?: return
        val w = _open.value?.mission?.route?.getOrNull(spot.index) ?: return
        // waypoints that ask for a photo count when the photo is taken there (as in a scan); the others count once the drone
        // has held the spot, for the hover time if the plan asks for one
        if (w.takesPhoto || !t.connected || !t.flying) { onSpotIndex = -1; return }
        val g = ScanGuide.guide(spot, t, assumedPitchDeg = scan.assumedPitchDeg)
        val on = g != null && g.positionOk && g.heightOk && g.steady
        val now = System.currentTimeMillis()
        if (!on) { onSpotIndex = -1; return }
        if (onSpotIndex != spot.index) { onSpotIndex = spot.index; onSpotSince = now }
        if (now - onSpotSince >= (w.hoverSeconds * 1000).toLong()) { scan.markDone(spot.index); onSpotIndex = -1 }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    companion object { private const val TAG = "DroneSurvey/Mission" }
}
