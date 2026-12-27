package com.dronesurvey.app.fork

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionDemo
import com.dronesurvey.core.MissionException
import com.dronesurvey.core.MissionFormat
import com.dronesurvey.core.MissionRoute
import com.dronesurvey.core.MissionTransfer
import com.dronesurvey.app.data.Elevation
import com.dronesurvey.core.FirstSpotGuide
import com.dronesurvey.core.ScanGuide
import com.dronesurvey.core.TakeoffCheck
import com.dronesurvey.core.TakeoffChoice
import com.dronesurvey.core.TakeoffShift
import com.dronesurvey.core.TakeoffState
import com.dronesurvey.core.Telemetry
import java.util.Locale
import kotlin.math.abs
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
    private val elevation: Elevation? = null,
) {
    /** Writes one line to the automated-sticks run log (set by AppState once the controller exists). */
    var log: (String) -> Unit = {}

    private val dir = File(context.filesDir, "missions").apply { mkdirs() }
    private val savedFile = File(dir, "open.${MissionFormat.EXTENSION}")
    private val sp = context.getSharedPreferences("missions", Context.MODE_PRIVATE)
    /** A copy of the last mission opened, for the Missions sheet's Recent row (kept after Close mission). */
    private val recentFile = File(dir, "recent.${MissionFormat.EXTENSION}")
    private val _recent = MutableStateFlow(sp.getString("recentName", null))
    /** The last mission file's name, or null. */
    val recent: StateFlow<String?> = _recent

    private val _open = MutableStateFlow<OpenMission?>(null)
    /** The mission being reviewed or flown, if any. */
    val open: StateFlow<OpenMission?> = _open
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    /** The guided-scan session started from the open mission (its id), so the panel knows the route is running. */
    private val _sessionId = MutableStateFlow(sp.getString("session", null))
    val sessionId: StateFlow<String?> = _sessionId

    private val _shift = MutableStateFlow<TakeoffShift?>(null)
    /** How far the drone's real takeoff is from the open mission's planned one (core/TakeoffShift.kt), or null when unknown. */
    val shift: StateFlow<TakeoffShift?> = _shift
    private val _takeoff = MutableStateFlow(loadTakeoff())
    /** The pilot's takeoff decision for the open mission. */
    val takeoff: StateFlow<TakeoffState> = _takeoff
    private val _firstSpot = MutableStateFlow<FirstSpotGuide?>(null)
    /** Option A's live readout: the drone against the mission's first spot. */
    val firstSpot: StateFlow<FirstSpotGuide?> = _firstSpot
    /** The height offset already applied to the running route's spots (saved, so a restart never applies it twice). */
    private var appliedOffsetM = sp.getFloat("applied", 0f).toDouble()
    /** Ground heights at the compared point (home or the drone), looked up once per place. */
    private val refGround = HashMap<String, Double?>()
    private val refPending = HashSet<String>()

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
        withContext(Dispatchers.IO) {
            runCatching { File(dir, "open.tmp").apply { writeText(text); renameTo(savedFile) } }
            runCatching { File(dir, "recent.tmp").apply { writeText(text); renameTo(recentFile) } }
        }
        sp.edit().putString("file", name).putString("recentName", name).apply()
        _recent.value = name
        _open.value = OpenMission(m, name)
        setTakeoff(TakeoffState())
        _message.value = "Opened ${m.name}: ${m.route.size} waypoint${if (m.route.size == 1) "" else "s"}." +
            if (m.skipped.isNotEmpty()) " ${m.skipped.size} action${if (m.skipped.size == 1) " was" else "s were"} skipped." else ""
    }

    /** Hands the waypoints to the guided scan as its spots. Refused while another scan is running. */
    fun start(): Boolean {
        val o = _open.value ?: run { _message.value = "Open a mission first."; return false }
        if (running()) return true
        val offset = TakeoffCheck.offsetM(_takeoff.value, _shift.value)
        val id = scan.startRoute(MissionRoute.plan(o.mission, offset), "mission")
        if (id == null) { _message.value = scan.message.value ?: "Couldn't start the route."; return false }
        appliedOffsetM = offset
        _sessionId.value = id; sp.edit().putString("session", id).putFloat("applied", offset.toFloat()).apply()
        _message.value = null
        return true
    }

    /** Closes the mission. Its route, if running, stays in Scan an area until it's ended there. */
    fun close() {
        if (running()) { _message.value = "End the mission's route first (Scan an area › End scan)."; return }
        _open.value = null; _sessionId.value = null
        setTakeoff(TakeoffState())
        appliedOffsetM = 0.0
        sp.edit().remove("session").remove("file").remove("applied").apply()
        scope.launch(Dispatchers.IO) { savedFile.delete() }
        _message.value = null
    }

    fun clearMessage() { _message.value = null }

    /** A plain line for the Missions sheet (the toast lane stays hidden while a sheet is open). */
    fun note(text: String) { _message.value = text }

    /** Opens the last mission again from its kept copy (the same review and checks as opening the file). */
    fun openRecent() = scope.launch {
        val name = _recent.value ?: return@launch
        val text = withContext(Dispatchers.IO) { runCatching { recentFile.takeIf { it.exists() }?.readText() }.getOrNull() }
        if (text == null) { _message.value = "The last mission isn't kept on this phone any more."; _recent.value = null; sp.edit().remove("recentName").apply(); return@launch }
        try { use(text, name) } catch (e: MissionException) { _message.value = e.message } catch (e: Exception) { _message.value = "Couldn't read the last mission: ${e.message}" }
    }

    /** Opens a mission made in the field builder (already checked by the builder) in the same review as a planner file. */
    fun openText(text: String, name: String) = scope.launch {
        try { use(text, name) } catch (e: MissionException) { _message.value = e.message }
    }

    /**
     * Scan from planner (docs/MISSION_TRANSFER.md): checks the QR code's text, refusing a bad code before anything connects,
     * downloads the file from the planner on the local network, checks its size and SHA-256, and then opens it in exactly the
     * same reader and review as a file picked from storage. Nothing is sent to the drone.
     */
    fun openScanned(qrText: String) = scope.launch {
        val ticket = when (val c = MissionTransfer.check(qrText)) {
            is MissionTransfer.Check.Bad -> { _message.value = c.message; return@launch }
            is MissionTransfer.Check.Ok -> c.ticket
        }
        if (running()) { _message.value = "End the mission's route first (Scan an area › End scan)."; return@launch }
        _message.value = "Getting ${ticket.fileName} from the planner…"
        val result = withContext(Dispatchers.IO) { MissionTransfer.fetch(ticket, socketFor(ticket.address)) }
        when (result) {
            is MissionTransfer.Result.Failed -> { _message.value = result.message }
            is MissionTransfer.Result.Ok -> try { use(result.text, result.fileName) } catch (e: MissionException) {
                _message.value = e.message
            } catch (e: Exception) {
                _message.value = "Couldn't read that mission: ${e.message}"
            }
        }
    }

    /**
     * Scan from planner without Wi-Fi (docs/MISSION_TRANSFER.md, format DSQ1): a mission read from one QR code or a series,
     * already checked against its size and SHA-256 (core/MissionQr.kt), opens in exactly the same reader and review as a file
     * picked from storage. Nothing is sent to the drone.
     */
    fun openReceived(text: String, name: String) = scope.launch {
        if (running()) { _message.value = "End the mission's route first (Scan an area › End scan)."; return@launch }
        try {
            use(text, name)
            _message.value = "Received from planner · checked. ${_message.value.orEmpty()}".trim()
        } catch (e: MissionException) {
            _message.value = e.message
        } catch (e: Exception) {
            _message.value = "Couldn't read that mission: ${e.message}"
        }
    }

    /**
     * Makes the download's socket on the network the planner's address belongs to (usually the Wi-Fi), so a phone whose Wi-Fi
     * has no internet (the PC's hotspot) doesn't send it over mobile data instead. Falls back to an ordinary socket.
     */
    private fun socketFor(target: ByteArray): () -> java.net.Socket {
        val plain: () -> java.net.Socket = { java.net.Socket() }
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return plain
        val net = runCatching {
            @Suppress("DEPRECATION")
            cm.allNetworks.firstOrNull { n -> cm.getLinkProperties(n)?.linkAddresses?.any { sameSubnet(it.address.address, it.prefixLength, target) } == true }
        }.getOrNull() ?: return plain
        return { net.socketFactory.createSocket() }
    }

    private fun sameSubnet(a: ByteArray, prefix: Int, b: ByteArray): Boolean {
        if (a.size != 4 || b.size != 4 || prefix !in 1..32) return false
        fun int(x: ByteArray) = x.fold(0) { acc, v -> (acc shl 8) or (v.toInt() and 0xff) }
        val mask = if (prefix == 32) -1 else (-1 shl (32 - prefix))
        return (int(a) and mask) == (int(b) and mask)
    }

    // ---------------- takeoff shift (core/TakeoffShift.kt) ----------------

    /** Option A: legs stay refused until the drone has been flown by hand to the first spot. */
    fun chooseFlyToFirst() {
        val s = _shift.value ?: run { _message.value = "The drone's position isn't known yet."; return }
        setTakeoff(TakeoffCheck.decide(TakeoffChoice.FLY_TO_FIRST, s))
        log(TakeoffCheck.logLine(_takeoff.value, s))
        _message.value = "Fly by hand to the first spot, at its height. Automated legs stay off until the drone is there."
        applyOffset()
    }

    /** Option B, after its hold: heights used as planned. Overrides only the takeoff check; every lock stays. */
    fun overrideTakeoff() {
        val s = _shift.value ?: run { _message.value = "The drone's position isn't known yet."; return }
        setTakeoff(TakeoffCheck.decide(TakeoffChoice.OVERRIDE, s))
        log(TakeoffCheck.logLine(_takeoff.value, s))
        _message.value = "Override recorded. " + TakeoffCheck.overrideWarning(s)
        applyOffset()
    }

    /** Why the running mission's route refuses automated legs now, or null. Only ever one more refusal for the leg card. */
    fun legBlock(): String? = if (running()) TakeoffCheck.block(_shift.value, _takeoff.value) else null

    private fun setTakeoff(st: TakeoffState) {
        _takeoff.value = st
        sp.edit().putString("takeoff", st.choice.name).putBoolean("confirmed", st.confirmed).putFloat("offset", st.offsetM.toFloat())
            .putString("decidedAt", st.decidedAt?.let { "${it.lat},${it.lon}" }).apply()
    }

    private fun loadTakeoff(): TakeoffState = runCatching {
        val choice = TakeoffChoice.valueOf(sp.getString("takeoff", null) ?: return TakeoffState())
        val at = sp.getString("decidedAt", null)?.split(',')?.let { LatLon(it[0].toDouble(), it[1].toDouble()) }
        TakeoffState(choice, at, sp.getBoolean("confirmed", false), sp.getFloat("offset", 0f).toDouble())
    }.getOrDefault(TakeoffState())

    /** Moves the running route's heights to the offset the decision calls for (once; the applied offset is saved). */
    private fun applyOffset() {
        if (!running()) return
        val want = TakeoffCheck.offsetM(_takeoff.value, _shift.value)
        val by = want - appliedOffsetM
        if (abs(by) < 0.01) return
        val id = _sessionId.value ?: return
        scan.shiftRoute(id, by)
        appliedOffsetM = want
        sp.edit().putFloat("applied", want.toFloat()).apply()
    }

    private fun groundAt(p: LatLon): Double? {
        val k = String.format(Locale.ROOT, "%.4f,%.4f", p.lat, p.lon)
        if (refGround.containsKey(k)) return refGround[k]
        val e = elevation ?: return null
        e.cached(p)?.let { refGround[k] = it; return it }
        if (refPending.add(k)) scope.launch { val g = runCatching { e.height(p) }.getOrNull(); refGround[k] = g; refPending.remove(k) }
        return null
    }

    private fun onTakeoffTelemetry(t: Telemetry) {
        val m = _open.value?.mission ?: run { _shift.value = null; _firstSpot.value = null; return }
        val s = TakeoffCheck.shift(m, t, ::groundAt)
        _shift.value = s
        val before = _takeoff.value
        val after = TakeoffCheck.update(before, m, s, t, System.currentTimeMillis())
        if (after != before) {
            setTakeoff(after)
            when {
                after.confirmed && !before.confirmed -> { log(TakeoffCheck.logLine(after, s)); _message.value = "The drone is at the first spot. Later legs are measured from here." }
                after.choice == TakeoffChoice.NONE && before.choice != TakeoffChoice.NONE -> _message.value = "The drone's takeoff point moved since you chose. Choose again."
            }
        }
        _firstSpot.value = if (after.choice == TakeoffChoice.FLY_TO_FIRST) TakeoffCheck.firstSpot(m, TakeoffCheck.offsetM(after, s), t) else null
        applyOffset()
    }

    /** What the pilot should do on arrival at waypoint [index] of the running mission, for the leg card and the panel. */
    fun arrivalNote(index: Int): String? {
        if (!running()) return null
        val w = _open.value?.mission?.route?.getOrNull(index) ?: return null
        return "On arrival: ${w.actionsLabel}. The app never presses the shutter or record for you."
    }

    private fun onTelemetry(t: Telemetry) {
        onTakeoffTelemetry(t)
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
