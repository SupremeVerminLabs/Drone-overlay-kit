package com.dronesurvey.app.companion

import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.dronesurvey.app.AppState
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CameraAsk
import com.dronesurvey.core.CameraHandoff
import com.dronesurvey.core.CameraHolder
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.CheckLine
import com.dronesurvey.core.CompanionFrame
import com.dronesurvey.core.CompanionMode
import com.dronesurvey.core.CompanionWire
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FieldDraft
import com.dronesurvey.core.FieldMode
import com.dronesurvey.core.FieldPlanner
import com.dronesurvey.core.FieldPoint
import com.dronesurvey.core.GimbalLimits
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MissionFormat
import com.dronesurvey.core.Msg
import com.dronesurvey.core.PairInfo
import com.dronesurvey.core.Pairing
import com.dronesurvey.core.PathCheck
import com.dronesurvey.core.PathRequest
import com.dronesurvey.core.TelemetryWire
import com.dronesurvey.core.ZoomFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

/** A path the second phone suggested, with its checks while they're worked out. */
data class PathReview(
    val request: PathRequest,
    val checks: List<CheckLine>? = null,
    /** "Looking up ground heights 12 of 80" while the checks run. */
    val progress: String? = null,
)

/** What the main phone's Second phone panel shows. */
data class HostView(
    val sharing: Boolean = false,
    val pair: PairInfo? = null,
    val mode: CompanionMode = CompanionMode.VIEW,
    /** The second phone's name once it has joined. */
    val peer: String? = null,
    val holder: CameraHolder = CameraHolder.MAIN,
    /** Why the camera last came back to this phone. */
    val why: String? = null,
    val fps: Double? = null,
    val delayMs: Long? = null,
    val path: PathReview? = null,
    /** A line for the pilot: a pin arrived, the link dropped, sharing couldn't start. */
    val note: String? = null,
    val noteSeq: Int = 0,
    /** Shown as a caution banner on the flying screen for a few seconds after the second phone drops off (M7). */
    val lostBanner: String? = null,
)

/**
 * The main phone's side of the second phone link (docs/COMPANION.md). It shares the video and telemetry, applies only the
 * camera asks that [CameraHandoff] allows, saves pins as spots, and holds a suggested path for the pilot to review.
 * Nothing here can send a flight command: the only drone calls are gimbal tilt, zoom, photo, video and the camera mode.
 */
class CompanionHost(private val app: AppState) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handoff = CameraHandoff()
    private val _view = MutableStateFlow(HostView())
    val view: StateFlow<HostView> = _view

    private var server: ServerSocket? = null
    private var acceptJob: Job? = null
    @Volatile private var link: Link? = null
    private var wrongCodes = 0
    private var checkJob: Job? = null
    private val cells = HashMap<String, Double?>()

    private class Link(val socket: Socket, val out: DataOutputStream, val name: String) {
        @Volatile var lastRx = SystemClock.elapsedRealtime()
        /** The smallest (our clock - their clock) seen: their clock offset plus the quickest delivery. */
        @Volatile var minDelta: Long? = null
    }

    init {
        // the remote's gimbal wheel counts as the pilot taking the camera back
        scope.launch {
            app.telemetry.collect { t ->
                if (handoff.gimbalReport(t.gimbalPitchDeg, t.gimbalPitchReported, SystemClock.elapsedRealtime())) cameraChanged()
            }
        }
    }

    // ---------------------------------------------------------------- sharing on and off

    fun start() {
        if (_view.value.sharing) return
        wrongCodes = 0
        scope.launch {
            val opened = withContext(Dispatchers.IO) { open() }
            if (opened == null) { note("Couldn't start sharing: no free port on this phone."); return@launch }
            val addrs = withContext(Dispatchers.IO) { localAddresses() }
            if (addrs.isEmpty()) note("This phone isn't on Wi-Fi or a hotspot yet. Turn one on; the address shows here once it has one.")
            val pair = PairInfo(addrs, opened.localPort, Pairing.newCode(), phoneName())
            server = opened
            _view.update { it.copy(sharing = true, pair = pair, peer = null, holder = CameraHolder.MAIN, why = null) }
            acceptJob = scope.launch(Dispatchers.IO) { acceptLoop(opened) }
            // the address can change (hotspot turned on later): refresh it while nobody has joined
            scope.launch {
                while (isActive && _view.value.sharing) {
                    delay(4_000)
                    if (link == null) {
                        val a = withContext(Dispatchers.IO) { localAddresses() }
                        _view.update { v -> v.pair?.let { p -> if (p.addresses != a) v.copy(pair = p.copy(addresses = a)) else v } ?: v }
                    }
                }
            }
        }
    }

    fun stop(why: String = "Sharing stopped. All control is on this phone.") {
        drop(why, bye = true)
        acceptJob?.cancel(); acceptJob = null
        runCatching { server?.close() }; server = null
        checkJob?.cancel()
        _view.update { HostView(mode = it.mode, note = why, noteSeq = it.noteSeq + 1) }
    }

    private fun open(): ServerSocket? {
        for (port in CompanionWire.DEFAULT_PORT..CompanionWire.LAST_PORT) {
            val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) } }.getOrNull()
            if (s != null) return s
        }
        return null
    }

    /** This phone's private IPv4 addresses (Wi-Fi, hotspot), Wi-Fi first. */
    private fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { i -> i.inetAddresses.toList().filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress } }
            .filter { Pairing.isPrivateIpv4(it) }.distinct().take(4)
    }.getOrDefault(emptyList())

    private fun phoneName(): String = (Build.MODEL ?: "Main phone").take(30)

    // ---------------------------------------------------------------- the link

    private suspend fun acceptLoop(ss: ServerSocket) {
        while (scope.isActive && !ss.isClosed) {
            val s = runCatching { ss.accept() }.getOrNull() ?: break
            runCatching { greet(s) }.onFailure { Log.w(TAG, "join failed", it); runCatching { s.close() } }
        }
    }

    private fun greet(s: Socket) {
        s.tcpNoDelay = true
        s.soTimeout = 5_000
        val input = DataInputStream(BufferedInputStream(s.getInputStream()))
        val out = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 64 * 1024))
        val hello = CompanionWire.read(input) as? CompanionFrame.Json
        fun refuse(why: String) { runCatching { CompanionWire.write(out, CompanionWire.msg("refused", "why" to why)) }; s.close() }
        val pair = _view.value.pair
        if (hello?.type != "hello" || pair == null) return refuse("That isn't a DroneSurvey second phone.")
        if (link != null) return refuse("This phone already has a second phone joined.")
        if (Msg.str(hello.msg, "code") != pair.code) {
            wrongCodes++
            if (wrongCodes >= Pairing.MAX_WRONG_CODES) scope.launch { stop("Sharing stopped after $wrongCodes wrong codes. Start again for a new code.") }
            return refuse("Wrong code.")
        }
        val name = (Msg.str(hello.msg, "name") ?: "Second phone").take(30).ifBlank { "Second phone" }
        s.soTimeout = 0
        CompanionWire.write(out, CompanionWire.msg("welcome", "mode" to handoff.mode.wire, "main" to pair.name, "version" to BuildConfig.VERSION_NAME))
        val l = Link(s, out, name)
        link = l
        scope.launch {
            _view.update { it.copy(peer = name, note = "$name joined.", noteSeq = it.noteSeq + 1) }
            sendCamera()
        }
        // reader
        scope.launch(Dispatchers.IO) {
            try {
                while (isActive && link === l) {
                    val f = CompanionWire.read(input) ?: break
                    l.lastRx = SystemClock.elapsedRealtime()
                    if (f is CompanionFrame.Json) withContext(Dispatchers.Main) { onMessage(l, f.msg) }
                }
            } catch (e: Exception) { Log.i(TAG, "link read ended: ${e.message}") }
            withContext(Dispatchers.Main) { if (link === l) drop("${l.name} disconnected. All control is back on this phone.", bye = false) }
        }
        // telemetry 5 a second, a ping every second, and the watchdog
        scope.launch {
            var n = 0
            while (isActive && link === l) {
                val t = app.telemetry.value
                val cam = app.source.value.camera.value
                val steps = ZoomFlow.options(cam).map { it.id }
                send(l, TelemetryWire.encode(t, cam[CamKey.ZOOM], steps, System.currentTimeMillis(), cam.zoom.crop))
                if (n++ % 5 == 0) send(l, CompanionWire.msg("ping", "ms" to System.currentTimeMillis()))
                if (SystemClock.elapsedRealtime() - l.lastRx > CameraHandoff.LINK_TIMEOUT_MS) {
                    drop("Lost ${l.name}. All control is back on this phone.", bye = false); break
                }
                delay(200)
            }
        }
        // video: the newest frame only, about 4 a second; a busy link skips frames rather than queueing them
        scope.launch(Dispatchers.IO) {
            var count = 0; var since = SystemClock.elapsedRealtime()
            while (isActive && link === l) {
                val started = SystemClock.elapsedRealtime()
                val jpeg = runCatching { VideoTap.jpegFrame(app) }.getOrNull()
                if (jpeg != null && runCatching { CompanionWire.write(l.out, CompanionFrame.Video(jpeg)) }.isSuccess) count++
                val now = SystemClock.elapsedRealtime()
                if (now - since >= 2_000) {
                    val fps = count * 1000.0 / (now - since); count = 0; since = now
                    withContext(Dispatchers.Main) { _view.update { it.copy(fps = fps) } }
                }
                delay((VideoTap.FRAME_MS - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(10))
            }
        }
    }

    private fun send(l: Link, f: CompanionFrame.Json) {
        scope.launch(Dispatchers.IO) {
            runCatching { CompanionWire.write(l.out, f) }.onFailure { withContext(Dispatchers.Main) { if (link === l) drop("Lost ${l.name}. All control is back on this phone.", bye = false) } }
        }
    }

    private fun sendAll(f: CompanionFrame.Json) { link?.let { send(it, f) } }

    /** The link ended: all control back on this phone at once (safety rule 3). */
    private fun drop(why: String, bye: Boolean) {
        val l = link ?: return
        link = null
        handoff.linkLost(why)
        scope.launch(Dispatchers.IO) {
            if (bye) runCatching { CompanionWire.write(l.out, CompanionWire.msg("bye", "why" to why)) }
            runCatching { l.socket.close() }
        }
        _view.update { it.copy(peer = null, holder = CameraHolder.MAIN, why = why, fps = null, delayMs = null, lostBanner = "Second phone disconnected. All control is back on this phone.") }
        scope.launch { delay(10_000); _view.update { v -> if (v.peer == null) v.copy(lostBanner = null) else v } }
    }

    // ---------------------------------------------------------------- the pilot

    fun setMode(m: CompanionMode) {
        handoff.setMode(m)
        _view.update { it.copy(mode = m) }
        sendAll(CompanionWire.msg("mode", "mode" to m.wire))
        cameraChanged()
    }

    /**
     * Any camera or flight command from this phone (FlyScreen calls this before each). Takes the camera back from the second
     * phone at once (safety rule 2). Cheap when nobody is joined.
     */
    fun mainActed() {
        if (handoff.mainActed(SystemClock.elapsedRealtime())) cameraChanged()
    }

    fun takeBack() { handoff.mainActed(SystemClock.elapsedRealtime(), "Main pilot took the camera."); cameraChanged() }

    /** The app left the screen: the second phone loses the camera (it can still watch). */
    fun appLeft() { if (handoff.holder == CameraHolder.SECOND) { handoff.mainActed(SystemClock.elapsedRealtime(), "The main phone left the app. The camera is back on it."); cameraChanged() } }

    private fun cameraChanged() {
        val v = handoff.view
        _view.update { it.copy(holder = v.holder, why = v.why) }
        sendCamera()
    }

    private fun sendCamera() { val v = handoff.view; sendAll(CompanionWire.msg("camera", "holder" to if (v.holder == CameraHolder.SECOND) "second" else "main", "why" to v.why)) }

    private fun toast(l: Link, text: String) = send(l, CompanionWire.msg("toast", "text" to text))

    private fun note(text: String) = _view.update { it.copy(note = text, noteSeq = it.noteSeq + 1) }

    // ---------------------------------------------------------------- the second phone's messages

    private fun ageMs(l: Link, m: Map<String, Any?>): Long? {
        val sent = Msg.num(m, "ms")?.toLong() ?: return null
        val delta = System.currentTimeMillis() - sent
        val best = l.minDelta?.let { minOf(it, delta) } ?: delta
        l.minDelta = best
        return (delta - best).coerceAtLeast(0)
    }

    private fun onMessage(l: Link, m: Map<String, Any?>) {
        if (link !== l) return
        val now = SystemClock.elapsedRealtime()
        val src = app.source.value
        val t = app.telemetry.value
        when (val type = Msg.str(m, "t")) {
            "pong" -> {
                val sent = Msg.num(m, "echo")?.toLong()
                if (sent != null) _view.update { it.copy(delayMs = ((System.currentTimeMillis() - sent) / 2).coerceAtLeast(0)) }
            }
            "ping" -> { ageMs(l, m); send(l, CompanionWire.msg("pong", "echo" to Msg.num(m, "ms"))) }
            "take" -> { val why = handoff.take(now); if (why != null) toast(l, why); cameraChanged() }
            "release" -> { handoff.release(); cameraChanged() }
            "bye" -> drop("${l.name} left. All control is back on this phone.", bye = false)
            "tilt", "zoom", "shoot", "rec", "cammode" -> {
                val ask = CameraAsk.of(type) ?: return
                val deg = if (ask == CameraAsk.TILT) Msg.num(m, "deg")?.let { GimbalLimits.clamp(it, t.gimbalUpLimitDeg) } ?: return else null
                val no = handoff.allow(ask, now, ageMs(l, m), deg)
                if (no != null) { if (no != "Too fast.") toast(l, no); return }
                val fail: (String?) -> Unit = { e -> if (e != null) toast(l, e) }
                when (ask) {
                    CameraAsk.TILT -> { app.scan.assumedPitchDeg = deg!!; src.setGimbalPitch(deg, fail) }
                    CameraAsk.ZOOM -> {
                        val z = Msg.str(m, "value") ?: return
                        val cam = src.camera.value
                        if (ZoomFlow.options(cam).none { it.id == z }) { toast(l, "That zoom isn't offered."); return }
                        src.setCameraSetting(CamKey.ZOOM, z, fail)
                    }
                    CameraAsk.PHOTO -> {
                        if (t.cameraMode != CameraMode.PHOTO) { toast(l, "The camera is in video mode."); return }
                        src.shootPhoto { e -> if (e != null) toast(l, e) else app.recordCapture(CaptureKind.PHOTO) }
                    }
                    CameraAsk.RECORD -> {
                        val on = Msg.bool(m, "on") ?: !t.recording
                        if (t.cameraMode != CameraMode.VIDEO) { toast(l, "The camera is in photo mode."); return }
                        src.setRecording(on) { e -> if (e != null) toast(l, e) else app.recordCapture(if (on) CaptureKind.VIDEO_START else CaptureKind.VIDEO_STOP) }
                    }
                    CameraAsk.MODE -> {
                        if (t.recording) { toast(l, "Stop recording first."); return }
                        val mode = if (Msg.str(m, "mode") == "photo") CameraMode.PHOTO else CameraMode.VIDEO
                        src.setCameraMode(mode, fail)
                    }
                }
            }
            "pin" -> {
                val p = Msg.latLon(m, "lat", "lon") ?: return
                val label = Msg.str(m, "label")?.take(40)?.trim().orEmpty()
                app.kml.addSpot(p, "from ${l.name} (second phone)" + if (label.isNotEmpty()) ": $label" else "")
                note("${l.name} dropped a pin" + if (label.isNotEmpty()) ": $label." else ". It's in My spots.")
                toast(l, "Pin sent to the main phone.")
            }
            "path" -> onPath(l, m)
            else -> {}
        }
    }

    // ---------------------------------------------------------------- suggested paths

    private fun onPath(l: Link, m: Map<String, Any?>) {
        val r = PathRequest.fromMsg(m, l.name) ?: return
        val home = app.telemetry.value.home
        val problem = PathRequest.problem(r, home)
        if (problem != null) { send(l, CompanionWire.msg("path_state", "id" to r.id, "state" to "declined", "why" to problem)); return }
        _view.value.path?.let { old -> send(l, CompanionWire.msg("path_state", "id" to old.request.id, "state" to "declined", "why" to "A newer path replaced it.")) }
        _view.update { it.copy(path = PathReview(r, progress = "Looking up ground heights…"), note = "${l.name} asked for a flight path.", noteSeq = it.noteSeq + 1) }
        send(l, CompanionWire.msg("path_state", "id" to r.id, "state" to "received"))
        checkJob?.cancel()
        checkJob = scope.launch { runChecks(r) }
    }

    private fun input(r: PathRequest): PathCheck.Input {
        val t = app.telemetry.value
        return PathCheck.Input(r, t.home, t.position, app.phoneGps.fix.value?.position ?: app.phoneLocation(), t.flightTimeLeftSec, t.batteryPct, t.windWarning)
    }

    /**
     * Looks up the ground heights the checks need, a few at a time, within [CHECK_BUDGET_MS] (no signal must not leave the
     * card waiting), then works out the checks. Heights that didn't arrive count as unknown, never as fine.
     */
    private suspend fun runChecks(r: PathRequest) {
        val want = PathCheck.lookups(input(r)).filter { !cells.containsKey(PathCheck.cellKey(it)) }
        var done = 0
        withTimeoutOrNull(CHECK_BUDGET_MS) {
            for (chunk in want.chunked(8)) {
                val got = coroutineScope {
                    chunk.map { pt -> async { pt to (app.elevation.cached(pt) ?: withTimeoutOrNull(6_000) { runCatching { app.elevation.height(pt) }.getOrNull() }) } }.awaitAll()
                }
                for ((pt, h) in got) cells[PathCheck.cellKey(pt)] = h
                done += chunk.size
                _view.update { v -> if (v.path?.request?.id == r.id) v.copy(path = v.path.copy(progress = "Looking up ground heights $done of ${want.size}…")) else v }
            }
        }
        val lines = PathCheck.run(input(r), ::ground)
        _view.update { v -> if (v.path?.request?.id == r.id) v.copy(path = v.path.copy(checks = lines, progress = null)) else v }
        // missing heights are tried again next time (a later request may have signal)
        cells.entries.removeAll { it.value == null }
    }

    private fun ground(p: LatLon): Double? = cells[PathCheck.cellKey(p)] ?: app.elevation.cached(p)

    fun declinePath() {
        val r = _view.value.path?.request ?: return
        checkJob?.cancel()
        sendAll(CompanionWire.msg("path_state", "id" to r.id, "state" to "declined", "why" to "The pilot declined it."))
        _view.update { it.copy(path = null) }
    }

    /**
     * Opens the suggested path in the normal mission review as a waypoint mission. Flies nothing: from the review, every
     * leg still needs automated sticks on, armed and started by the pilot (safety rule 4). Returns why not, or null.
     */
    fun reviewPath(): String? {
        val r = _view.value.path?.request ?: return "No path to review."
        val t = app.telemetry.value
        val home = t.home ?: return "The drone has no home point yet."
        val pitch = (t.gimbalPitchDeg ?: -30.0).coerceIn(-90.0, 0.0)
        val drone = if (t.model == DroneModel.MINI_2 || t.model == DroneModel.MAVIC_AIR_2) t.model else DroneModel.MAVIC_AIR_2
        val draft = FieldDraft(
            mode = FieldMode.WAYPOINTS, name = "Path from ${r.from}".take(40), drone = drone, takeoff = home,
            waypoints = r.points.map { FieldPoint(it, aglM = r.aglM, headingDeg = null, gimbalPitchDeg = pitch, photo = false) },
            aglM = r.aglM, speedMps = FieldPlanner.SPEED_CAP_MS, gimbalPitchDeg = pitch,
        )
        val res = runCatching { FieldPlanner.build(draft, ::ground, "DroneSurvey app ${BuildConfig.VERSION_NAME} (second phone path)") }
            .getOrElse { return "Couldn't build a mission from it: ${it.message}" }
        val mission = res.mission ?: return res.problem ?: "Couldn't build a mission from it."
        app.missions.openText(MissionFormat.write(mission), "Path from ${r.from}.${MissionFormat.EXTENSION}")
        sendAll(CompanionWire.msg("path_state", "id" to r.id, "state" to "approved", "why" to "The pilot opened it in the mission review."))
        _view.update { it.copy(path = null) }
        return null
    }

    fun clearNote() = _view.update { it.copy(note = null) }

    fun close() { stop(); scope.cancel() }

    companion object {
        private const val TAG = "DroneSurvey/Companion"
        /** The longest the path checks wait for ground heights. */
        const val CHECK_BUDGET_MS = 25_000L
    }
}
