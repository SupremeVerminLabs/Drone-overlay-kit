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
import com.dronesurvey.core.MissionProgress
import com.dronesurvey.core.MissionProgressBook
import com.dronesurvey.core.MissionResume
import com.dronesurvey.core.MissionSource
import com.dronesurvey.core.PowerLineReview
import com.dronesurvey.core.RouteGround
import com.dronesurvey.core.isTurnSpot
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A mission file the pilot opened, with the name of the file it came from, where it came from (the planner's QR transfer
 * checks size and SHA-256 on the way), the file's SHA-256 (its progress key) and its mission library entry.
 */
data class OpenMission(
    val mission: Mission, val fileName: String,
    val source: MissionSource = MissionSource.FILE, val checked: Boolean = false, val sha256: String = "", val libraryId: String? = null,
    /** Downloaded byte for byte over the planner's Wi-Fi link: the received page shows the match code (docs/MISSION_TRANSFER.md). */
    val wifiLink: Boolean = false,
    /** Why automated flight refuses this route: it goes into the ground (core/RouteGround.kt). Null: nothing known against it. */
    val groundProblem: String? = null,
) {
    /** "Received from planner · checked". */
    val sourceWords: String get() = source.label + if (checked) " · checked" else ""
    /** The mission progress key (core/MissionProgress.kt): file SHA-256 and name. */
    val progressKey: String get() = MissionProgressBook.key(sha256, fileName)
}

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

    /** The phone's mission library (recent and saved missions) and each mission file's progress, in the app's own storage. */
    val library = MissionLibraryStore(context, scope)
    private val progressStore = MissionProgressStore(context)
    private val _progress = MutableStateFlow<MissionProgress?>(null)
    /** Which spots of the open mission file are done (kept across restarts), or null when none are. */
    val progress: StateFlow<MissionProgress?> = _progress
    /** The spot the takeoff check compares with: 0 on a fresh start, or where a resumed or started-from run begins. */
    private var startAt = sp.getInt("startAt", 0)
    /** After a safe start climb on a later start: the spot to go on to once spot 1 is done (-1 = none). */
    private var thenAt = sp.getInt("thenAt", -1)
    private val _startIndex = MutableStateFlow(startAt)
    /** The spot (0-based) the takeoff check compares with, for the review's and the approach card's words. */
    val startIndex: StateFlow<Int> = _startIndex

    private val _open = MutableStateFlow<OpenMission?>(null)
    /** The mission being reviewed or flown, if any. */
    val open: StateFlow<OpenMission?> = _open
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    /**
     * The pilot accepted, on this phone, the open mission's under-passes of wires they didn't measure (code check finding 1,
     * issue 169). Never saved: asked again each time a mission is opened, also after the app restarts.
     */
    private val _wiresAccepted = MutableStateFlow(false)
    val wiresAccepted: StateFlow<Boolean> = _wiresAccepted

    /** The pilot ticked the box and typed the word in the review. */
    fun acceptWires() {
        val m = _open.value?.mission ?: return
        if (!PowerLineReview.needsAcceptance(m)) return
        _wiresAccepted.value = true
        log("Power lines: pilot accepted flying under " + m.powerLines.filter { l -> l.crossings.any { PowerLineReview.needsAcceptance(l, it, PowerLineReview.olderPlanner(m.createdBy)) } }
            .joinToString(", ") { it.name.take(60) } + " (wire height not measured by the pilot).")
        _message.value = null
    }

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
    /** The open mission's ground check: what it was worked out for, the places to look up, and the heights that arrived. */
    private var groundFor: Mission? = null
    private var groundPlaces: List<RouteGround.Place> = emptyList()
    private val routeGround = HashMap<LatLon, Double>()
    private var groundJob: Job? = null
    private var groundKey: Pair<Double?, Int>? = null
    private var groundAnswer: String? = null

    /** A waypoint with no photo action counts as done once the drone has stayed on it this long (its hover time, if any). */
    private var onSpotSince = 0L
    private var onSpotIndex = -1

    init {
        scope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { savedFile.takeIf { it.exists() }?.readText() }.getOrNull() }
            if (saved != null && _open.value == null) {
                runCatching { MissionFormat.parse(saved) }.onSuccess {
                    val sha = sp.getString("sha", null) ?: withContext(Dispatchers.Default) { MissionProgressBook.sha256(saved.toByteArray(Charsets.UTF_8)) }
                    val src = runCatching { MissionSource.valueOf(sp.getString("source", null) ?: "FILE") }.getOrDefault(MissionSource.FILE)
                    val o = OpenMission(it, sp.getString("file", null) ?: "mission", src, sp.getBoolean("checked", false), sha, sp.getString("libId", null), sp.getBoolean("wifi", false))
                    _open.value = o
                    _progress.value = withContext(Dispatchers.IO) { progressStore.load(o.progressKey) }
                }.onFailure { Log.w(TAG, "saved mission: ${it.message}") }
            }
        }
        scope.launch { telemetry.collect { onTelemetry(it) } }
        scope.launch { _open.collect { checkGround() } }
        // progress: each spot the running route counts as done is saved at once, so a restart or a battery swap keeps it
        scope.launch { scan.session.collect { onSession(it) } }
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
            use(text, name, MissionSource.FILE)
        } catch (e: MissionException) {
            _message.value = e.message
        } catch (e: Exception) {
            _message.value = "Couldn't read that file: ${e.message}"
        }
    }

    /** Demo mode: a small sample mission around the demo drone's home point, with a few things the review warns about. */
    fun openSample(home: LatLon) = scope.launch { use(MissionDemo.sample(home), "Demo sample.${MissionFormat.EXTENSION}", MissionSource.SAMPLE) }

    /**
     * Opens [text] in the review: read and checked by the same reader whatever it came from, kept in the mission library
     * ([libraryId] when it was opened from there), with the file's saved progress loaded.
     */
    private suspend fun use(text: String, name: String, source: MissionSource, checked: Boolean = false, libraryId: String? = null, wifiLink: Boolean = false) {
        if (running()) { _message.value = "End the mission's route first (Scan an area › End scan)."; return }
        val m = withContext(Dispatchers.Default) { MissionFormat.parse(text) }
        val sha = withContext(Dispatchers.Default) { MissionProgressBook.sha256(text.toByteArray(Charsets.UTF_8)) }
        withContext(Dispatchers.IO) {
            runCatching { dir.mkdirs(); File(dir, "open.tmp").apply { writeText(text); renameTo(savedFile) } }
            runCatching { File(dir, "recent.tmp").apply { writeText(text); renameTo(recentFile) } }
        }
        val libId = libraryId ?: runCatching { library.add(text, m, name, source, checked, sha).id }.onFailure { Log.w(TAG, "library: ${it.message}") }.getOrNull()
        val o = OpenMission(m, name, source, checked, sha, libId, wifiLink)
        sp.edit().putString("file", name).putString("recentName", name).putString("sha", sha).putString("source", source.name).putBoolean("checked", checked).putBoolean("wifi", wifiLink)
            .putString("libId", libId).remove("startAt").remove("thenAt").apply()
        startAt = 0; thenAt = -1; _startIndex.value = 0
        _recent.value = name
        _progress.value = withContext(Dispatchers.IO) { progressStore.load(o.progressKey) }
        _open.value = o
        _wiresAccepted.value = false
        setTakeoff(TakeoffState())
        _message.value = "Opened ${m.name}: ${m.route.size} waypoint${if (m.route.size == 1) "" else "s"}." +
            if (m.skipped.isNotEmpty()) " ${m.skipped.size} action${if (m.skipped.size == 1) " was" else "s were"} skipped." else ""
    }

    /**
     * Hands the waypoints to the guided scan as its spots. Refused while another scan is running. [from] (0-based) is where the
     * run starts: null carries on from the saved progress (or starts at spot 1). Only the spot guided first changes
     * (core/MissionResume.kt): the takeoff check is made against the spot the run starts at, a plan's safe start climb comes
     * first, and every leg still needs its own review and hold.
     */
    fun start(from: Int? = null): Boolean {
        val o = _open.value ?: run { _message.value = "Open a mission first."; return false }
        if (running()) return true
        if (PowerLineReview.needsAcceptance(o.mission) && !_wiresAccepted.value) {
            _message.value = "Accept the power line under-pass in the review first (tick and type ${PowerLineReview.ACCEPT_WORD})."; return false
        }
        val offset = TakeoffCheck.offsetM(_takeoff.value, _shift.value)
        val run = MissionResume.plan(o.mission, from ?: MissionResume.resumeFrom(_progress.value), _progress.value)
        val id = scan.startRoute(MissionRoute.plan(o.mission, offset), "mission", run.target, run.done)
        if (id == null) { _message.value = scan.message.value ?: "Couldn't start the route."; return false }
        appliedOffsetM = offset
        _wiresAccepted.value = false // for this flight only: the next start asks again
        // a different start spot means a different spot to check the takeoff against: the check is asked again
        if (run.takeoffIndex != startAt) setTakeoff(TakeoffState())
        startAt = run.takeoffIndex; thenAt = run.then ?: -1; _startIndex.value = startAt
        _sessionId.value = id; sp.edit().putString("session", id).putFloat("applied", offset.toFloat()).putInt("startAt", startAt).putInt("thenAt", thenAt).apply()
        if (run.from > 0) log("Mission run starts at spot ${run.from + 1}" + if (run.then != null) " after the safe start climb (spot 1)." else ".")
        _message.value = null
        return true
    }

    /** Forgets the open mission file's progress (the next run starts at spot 1). Refused while its route is running. */
    fun clearProgress() {
        val o = _open.value ?: return
        if (running()) { _message.value = "End the route before clearing its progress."; return }
        _progress.value = null
        scope.launch(Dispatchers.IO) { progressStore.delete(o.progressKey) }
        _message.value = "Progress cleared. The next run starts at spot 1."
    }

    /** Keeps the open mission in the library until the pilot deletes it. */
    fun saveToLibrary() = scope.launch {
        val o = _open.value ?: return@launch
        val id = o.libraryId ?: withContext(Dispatchers.IO) { runCatching { savedFile.readText() }.getOrNull() }?.let { text ->
            runCatching { library.add(text, o.mission, o.fileName, o.source, o.checked, o.sha256).id }.getOrNull()
        }
        if (id == null) { _message.value = "Couldn't keep this mission in the library."; return@launch }
        library.setSaved(id, true)
        if (o.libraryId != id) { _open.value = o.copy(libraryId = id); sp.edit().putString("libId", id).apply() }
        _message.value = "Saved to the mission library."
    }

    /** Opens a mission from the library: its kept file, through the same reader and review as the original. */
    fun openLibrary(id: String) = scope.launch {
        val e = library.entries.value.firstOrNull { it.id == id } ?: run { _message.value = "That mission isn't in the library any more."; return@launch }
        val text = library.read(id) ?: run { _message.value = "That mission's file isn't on this phone any more."; library.delete(id); return@launch }
        try { use(text, e.fileName, e.source, e.checked, e.id) } catch (x: MissionException) { _message.value = x.message } catch (x: Exception) { _message.value = "Couldn't read that mission: ${x.message}" }
    }

    /** Pack 08 frame 23: writes a library mission's original file, byte for byte, where the pilot chose (the system's save screen). */
    fun exportLibrary(id: String, uri: Uri) = scope.launch {
        val text = library.read(id) ?: run { _message.value = "That mission's file isn't on this phone any more."; return@launch }
        val ok = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } != null }.getOrDefault(false)
        }
        _message.value = if (ok) "Mission file saved. On the PC, choose File › Open mission." else "Couldn't save the mission file there."
    }

    /** Pack 08 frame 23: hands a copy of a library mission's original file to Android Share (a copy in the app's cache only). */
    fun shareLibrary(id: String) = scope.launch {
        val e = library.entries.value.firstOrNull { it.id == id } ?: return@launch
        val text = library.read(id) ?: run { _message.value = "That mission's file isn't on this phone any more."; return@launch }
        val out = withContext(Dispatchers.IO) {
            runCatching {
                val d = File(context.cacheDir, "mission-share").apply { deleteRecursively(); mkdirs() }
                File(d, com.dronesurvey.core.Pack08.shareFileName(e.name)).apply { writeText(text) }
            }.getOrNull()
        } ?: run { _message.value = "Couldn't make a copy to share."; return@launch }
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.updates", out)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/octet-stream").putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .putExtra(android.content.Intent.EXTRA_SUBJECT, "DroneSurvey mission: ${e.name}").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri(out.name, uri)
            context.startActivity(android.content.Intent.createChooser(send, "Share mission file")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { _message.value = "Couldn't open Android Share: ${it.message}" }
    }

    /**
     * Pack 08 P10's phone record: hands the open mission's progress (the same text kept on the phone, core/MissionProgress.kt)
     * to Android Share as a .dsprogress file. The planner's Start from spot › Load phone record shows it. Read-only for both.
     */
    fun shareProgress() = scope.launch {
        val o = _open.value ?: return@launch
        val prog = _progress.value?.takeIf { it.key == o.progressKey && it.doneCount > 0 } ?: run { _message.value = "Nothing is done on this mission yet."; return@launch }
        val out = withContext(Dispatchers.IO) {
            runCatching {
                val d = File(context.cacheDir, "mission-share").apply { deleteRecursively(); mkdirs() }
                File(d, com.dronesurvey.core.Pack08.shareFileName(o.mission.name).substringBeforeLast('.') + "-progress.dsprogress").apply { writeText(MissionProgressBook.encode(prog)) }
            }.getOrNull()
        } ?: run { _message.value = "Couldn't make a copy to share."; return@launch }
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.updates", out)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/octet-stream").putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .putExtra(android.content.Intent.EXTRA_SUBJECT, "DroneSurvey progress: ${o.mission.name}").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri(out.name, uri)
            context.startActivity(android.content.Intent.createChooser(send, "Save progress file")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
            _message.value = "Progress file ready. On the PC: Mission tab › Start from spot › Load phone record."
        }.onFailure { _message.value = "Couldn't open Android Share: ${it.message}" }
    }

    /** Saves each spot the running route counts as done; after a safe start climb, goes on to the spot the run was started from. */
    private fun onSession(s: com.dronesurvey.core.ScanSession?) {
        if (s == null || !running()) return
        val o = _open.value ?: return
        val total = o.mission.route.size
        val p0 = _progress.value?.takeIf { it.key == o.progressKey } ?: MissionProgress(o.progressKey, o.mission.name, total)
        val p = MissionProgressBook.merge(p0, s.done, System.currentTimeMillis())
        if (p !== p0) { _progress.value = p; scope.launch(Dispatchers.IO) { progressStore.save(p) } }
        if (thenAt >= 0 && 0 in s.done) {
            val then = thenAt
            thenAt = -1; sp.edit().putInt("thenAt", -1).apply()
            if (then !in s.done) scan.setTarget(then)
        }
    }

    /** Closes the mission. Its route, if running, stays in Scan an area until it's ended there. */
    fun close() {
        if (running()) { _message.value = "End the mission's route first (Scan an area › End scan)."; return }
        _open.value = null; _sessionId.value = null; _progress.value = null; _wiresAccepted.value = false
        setTakeoff(TakeoffState())
        appliedOffsetM = 0.0
        startAt = 0; thenAt = -1; _startIndex.value = 0
        sp.edit().remove("session").remove("file").remove("applied").remove("sha").remove("source").remove("checked").remove("wifi").remove("libId")
            .remove("startAt").remove("thenAt").apply()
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
        val src = runCatching { MissionSource.valueOf(sp.getString("source", null) ?: "FILE") }.getOrDefault(MissionSource.FILE)
        try { use(text, name, src, sp.getBoolean("checked", false)) } catch (e: MissionException) { _message.value = e.message } catch (e: Exception) { _message.value = "Couldn't read the last mission: ${e.message}" }
    }

    /** Opens a mission made in the field builder (already checked by the builder) in the same review as a planner file. */
    fun openText(text: String, name: String) = scope.launch {
        try { use(text, name, MissionSource.FIELD) } catch (e: MissionException) { _message.value = e.message }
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
            // size and SHA-256 were checked against the code on the way in
            is MissionTransfer.Result.Ok -> try { use(result.text, result.fileName, MissionSource.PLANNER, checked = true, wifiLink = true) } catch (e: MissionException) {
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
            use(text, name, MissionSource.PLANNER, checked = true)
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
        _message.value = "Fly by hand to ${if (startAt == 0) "the first spot" else "spot ${startAt + 1}"}, at its height. Automated legs stay off until the drone is there."
        applyOffset()
    }

    /** Option B, after its hold: heights used as planned. Overrides only the takeoff check; every lock stays. */
    fun overrideTakeoff() {
        val s = _shift.value ?: run { _message.value = "The drone's position isn't known yet."; return }
        if (s.underWire) { _message.value = TakeoffCheck.UNDER_WIRE_NO_OVERRIDE; return }
        setTakeoff(TakeoffCheck.decide(TakeoffChoice.OVERRIDE, s))
        log(TakeoffCheck.logLine(_takeoff.value, s))
        _message.value = "Override recorded. " + TakeoffCheck.overrideWarning(s)
        applyOffset()
    }

    /** Why the running mission's route refuses automated legs now, or null. Only ever one more refusal for the leg card. */
    fun legBlock(): String? = if (running()) groundAnswer ?: TakeoffCheck.block(_shift.value, _takeoff.value, startAt) else null

    /**
     * Keeps [OpenMission.groundProblem] right: looks up the heights the file doesn't give once per opened mission (a few at a
     * time, saved ones first), and works the answer out again when heights arrive or the takeoff moves. Returns it.
     */
    fun checkGround(): String? {
        val o = _open.value
        val m = o?.mission
        if (m !== groundFor) {
            groundFor = m; groundKey = null; groundAnswer = null; routeGround.clear(); groundJob?.cancel()
            groundPlaces = m?.let { RouteGround.places(it) }.orEmpty()
            val e = elevation
            groundJob = if (m == null || e == null || groundPlaces.isEmpty()) null else scope.launch {
                for (chunk in groundPlaces.map { it.position }.chunked(8)) {
                    val got = coroutineScope { chunk.map { p -> async { p to e.height(p) } }.awaitAll() }
                    if (m !== groundFor) return@launch
                    got.forEach { (p, h) -> if (h != null) routeGround[p] = h }
                    checkGround()
                }
            }
        }
        if (o == null || m == null) return null
        val s = _shift.value
        val key = RouteGround.baseM(m, s, _takeoff.value.choice, s?.let { groundAt(it.at) }) to routeGround.size
        if (key != groundKey) {
            groundKey = key
            val before = groundAnswer
            groundAnswer = RouteGround.problem(m, key.first, groundPlaces) { routeGround[it] }
            groundAnswer?.let { if (it != before) log("Mission ground check: $it") }
        }
        // also puts it back when something else replaced the open mission with an older copy (saving to the library)
        if (o.groundProblem != groundAnswer) _open.value = o.copy(groundProblem = groundAnswer)
        return groundAnswer
    }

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
        val after = TakeoffCheck.update(before, m, s, t, System.currentTimeMillis(), startAt)
        if (after != before) {
            setTakeoff(after)
            when {
                after.confirmed && !before.confirmed -> { log(TakeoffCheck.logLine(after, s)); _message.value = "The drone is at ${if (startAt == 0) "the first spot" else "spot ${startAt + 1}"}. Later legs are measured from here." }
                after.choice == TakeoffChoice.NONE && before.choice != TakeoffChoice.NONE -> _message.value = "The drone's takeoff point moved since you chose. Choose again."
            }
        }
        checkGround()
        _firstSpot.value = if (after.choice == TakeoffChoice.FLY_TO_FIRST) TakeoffCheck.firstSpot(m, TakeoffCheck.offsetM(after, s), t, startAt) else null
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
        val m = _open.value?.mission ?: return
        val w = m.route.getOrNull(spot.index) ?: return
        // waypoints that ask for a photo count when the photo is taken there (as in a scan); the others count once the drone
        // has held the spot, for the hover time if the plan asks for one
        if (w.takesPhoto || !t.connected || !t.flying) { onSpotIndex = -1; return }
        val g = ScanGuide.guide(spot, t, assumedPitchDeg = scan.assumedPitchDeg)
        // a turn-and-shoot spot sits where the spot before it is: it counts only once the drone faces its heading too
        val on = g != null && g.positionOk && g.heightOk && g.steady && (!m.isTurnSpot(spot.index) || g.headingOk)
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
