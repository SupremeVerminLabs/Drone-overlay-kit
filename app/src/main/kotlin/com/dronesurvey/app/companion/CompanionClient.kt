package com.dronesurvey.app.companion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.core.CameraHandoff
import com.dronesurvey.core.CameraHolder
import com.dronesurvey.core.CompanionFrame
import com.dronesurvey.core.CompanionMode
import com.dronesurvey.core.CompanionWire
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MoveDir
import com.dronesurvey.core.MoveRequest
import com.dronesurvey.core.Msg
import com.dronesurvey.core.PairInfo
import com.dronesurvey.core.PathRequest
import com.dronesurvey.core.PictureMode
import com.dronesurvey.core.RemoteSticks
import com.dronesurvey.core.StickPositions
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.TelemetryWire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket

/** A path this phone sent, and what the pilot did with it. */
data class SentPath(val request: PathRequest, val state: String = "sending", val why: String? = null)

/** A move this phone asked for, and what the pilot did with it: sending, received, flying or declined. */
data class SentMove(val request: MoveRequest, val state: String = "sending", val why: String? = null)

/** What the second phone's screen shows. */
data class ClientView(
    /** True from Join until the person leaves: the app shows the second phone screen instead of the flying screen. */
    val active: Boolean = false,
    val connecting: Boolean = false,
    val connected: Boolean = false,
    val main: String? = null,
    val mode: CompanionMode = CompanionMode.VIEW,
    val holder: CameraHolder = CameraHolder.MAIN,
    val why: String? = null,
    val telemetry: Telemetry = Telemetry(),
    val zoom: String? = null,
    val zoomSteps: List<String> = emptyList(),
    val crop: Double = 1.0,
    val frame: Bitmap? = null,
    /** When the last frame arrived (elapsed realtime), for the frame age readout. */
    val frameAtMs: Long = 0,
    val fps: Double? = null,
    val delayMs: Long? = null,
    val pins: List<Pair<LatLon, String>> = emptyList(),
    val path: SentPath? = null,
    /** A line from the main phone or about the link. */
    val note: String? = null,
    val noteSeq: Int = 0,
    val error: String? = null,
    /** The picture the main phone sends: Live stream or Light picture; null while it has none to send. */
    val picture: PictureMode? = PictureMode.LIGHT,
    /** Why it isn't the live stream, or why there is no picture. */
    val pictureWhy: String? = null,
    /** The automated move running on the main phone (its name), or null. Stop can end it. */
    val auto: String? = null,
    /** The pilot lets this phone ask for short moves. */
    val movesAllowed: Boolean = false,
    val move: SentMove? = null,
    /** Second phone sticks (core/RemoteSticks.kt): the pilot allows them, and where this phone's session stands. */
    val sticks: SticksView = SticksView(),
)

/** off, asked (waiting for the pilot's hold), warn (the 5 second warning), live, or ending; with the link quality the main phone measures. */
data class SticksView(val allowed: Boolean = false, val state: String = "off", val pct: Int? = null, val countdownSec: Int? = null, val limit: String? = null) {
    val up: Boolean get() = state != "off"
}

/**
 * The second phone's side of the link (docs/COMPANION.md). It watches, asks for the camera, sends camera asks the main
 * phone may refuse, drops pins and suggests paths. It sends no stick commands. It can press Stop, which only ends an automated
 * move on the main phone, and, when the pilot allows it, ask for a short move that flies only after the pilot's hold there.
 */
class CompanionClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _view = MutableStateFlow(ClientView())
    val view: StateFlow<ClientView> = _view

    @Volatile private var socket: Socket? = null
    @Volatile private var out: DataOutputStream? = null
    private var job: Job? = null
    private var lastPair: PairInfo? = null

    // the live stream: decoded on this phone onto the screen's surface (LiveDecoder); a failure asks for the light picture
    private var liveCount = 0
    private var liveSince = 0L
    private var liveShownAt = 0L
    private val live = LiveDecoder(
        onFail = { why ->
            send(CompanionWire.msg("live_fail", "why" to why))
            _view.update { it.copy(pictureWhy = why, note = "$why Asking for the light picture.", noteSeq = it.noteSeq + 1) }
        },
        onFrame = {
            val now = SystemClock.elapsedRealtime()
            liveCount++
            if (liveSince == 0L) liveSince = now
            if (now - liveShownAt >= 200) {
                liveShownAt = now
                val fps = if (now - liveSince >= 2_000) (liveCount * 1000.0 / (now - liveSince)).also { liveCount = 0; liveSince = now } else null
                _view.update { it.copy(frameAtMs = now, fps = fps ?: it.fps) }
            }
        })

    /** The screen's surface for the live stream. */
    fun attachSurface(s: android.view.Surface) = live.attach(s)
    fun detachSurface(s: android.view.Surface) = live.detach(s)
    @Volatile private var lastRx = 0L
    private var lastTiltSentMs = 0L

    /** Shows the join screen (no link yet). */
    fun open() = _view.update { ClientView(active = true) }

    /** Leaves the second phone screen. */
    fun leave() { disconnect("Left."); _view.value = ClientView() }

    fun connect(pair: PairInfo) {
        disconnect(null)
        lastPair = pair
        _view.update { it.copy(active = true, connecting = true, connected = false, error = null) }
        job = scope.launch {
            val opened = withContext(Dispatchers.IO) { dial(pair) }
            if (opened == null) {
                _view.update { it.copy(connecting = false, error = "Couldn't reach ${pair.addresses.joinToString(" or ")}. Are both phones on the same Wi-Fi, or this one on the main phone's hotspot?") }
                return@launch
            }
            val (s, input, o) = opened
            socket = s; out = o
            val first = withContext(Dispatchers.IO) { runCatching { s.soTimeout = 5_000; CompanionWire.read(input) as? CompanionFrame.Json }.getOrNull() }
            if (first?.type != "welcome") {
                val why = first?.let { Msg.str(it.msg, "why") } ?: "The main phone didn't answer."
                close(); _view.update { it.copy(connecting = false, error = why) }; return@launch
            }
            s.soTimeout = 0
            lastRx = SystemClock.elapsedRealtime()
            _view.update { it.copy(connecting = false, connected = true, main = Msg.str(first.msg, "main"), mode = CompanionMode.of(Msg.str(first.msg, "mode")) ?: CompanionMode.VIEW,
                holder = CameraHolder.MAIN, why = null, error = null) }
            launch(Dispatchers.IO) { readLoop(s, input) }
            // ping every second; no message for 3 s: the link is lost
            while (isActive && socket === s) {
                send(CompanionWire.msg("ping", "ms" to System.currentTimeMillis()))
                delay(1_000)
                if (SystemClock.elapsedRealtime() - lastRx > CameraHandoff.LINK_TIMEOUT_MS) { lost("Lost the main phone."); break }
            }
        }
    }

    private data class Opened(val s: Socket, val input: DataInputStream, val out: DataOutputStream)

    private fun dial(p: PairInfo): Opened? {
        for (a in p.addresses) {
            val s = Socket()
            val ok = runCatching { s.connect(InetSocketAddress(a, p.port), 3_000); s.tcpNoDelay = true }.isSuccess
            if (!ok) { runCatching { s.close() }; continue }
            val o = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 16 * 1024))
            val i = DataInputStream(BufferedInputStream(s.getInputStream(), 128 * 1024))
            if (runCatching { CompanionWire.write(o, CompanionWire.msg("hello", "code" to p.code, "name" to (Build.MODEL ?: "Second phone").take(30), "version" to BuildConfig.VERSION_NAME, "live" to 1)) }.isFailure) {
                runCatching { s.close() }; continue
            }
            return Opened(s, i, o)
        }
        return null
    }

    private suspend fun readLoop(s: Socket, input: DataInputStream) {
        var count = 0; var since = SystemClock.elapsedRealtime()
        try {
            while (socket === s) {
                val f = CompanionWire.read(input) ?: break
                lastRx = SystemClock.elapsedRealtime()
                when (f) {
                    is CompanionFrame.Video -> {
                        val bmp = BitmapFactory.decodeByteArray(f.jpeg, 0, f.jpeg.size) ?: continue
                        count++
                        val now = SystemClock.elapsedRealtime()
                        val fps = if (now - since >= 2_000) (count * 1000.0 / (now - since)).also { count = 0; since = now } else null
                        withContext(Dispatchers.Main) { _view.update { it.copy(frame = bmp, frameAtMs = now, fps = fps ?: it.fps) } }
                    }
                    is CompanionFrame.Live -> live.push(f.data)
                    is CompanionFrame.Json -> withContext(Dispatchers.Main) { onMessage(f.msg) }
                }
            }
        } catch (e: Exception) { Log.i("DroneSurvey/Companion", "read ended: ${e.message}") }
        withContext(Dispatchers.Main) { if (socket === s) lost("Lost the main phone.") }
    }

    private fun onMessage(m: Map<String, Any?>) {
        when (Msg.str(m, "t")) {
            "tel" -> _view.update { it.copy(telemetry = TelemetryWire.decode(m), zoom = TelemetryWire.zoom(m), zoomSteps = TelemetryWire.zoomSteps(m), crop = TelemetryWire.crop(m),
                auto = TelemetryWire.auto(m), movesAllowed = TelemetryWire.moves(m)) }
            "move_state" -> _view.update { v ->
                val mv = v.move
                if (mv == null || mv.request.id != Msg.str(m, "id")) v else v.copy(move = mv.copy(state = Msg.str(m, "state") ?: mv.state, why = Msg.str(m, "why")))
            }
            "ping" -> send(CompanionWire.msg("pong", "echo" to Msg.num(m, "ms")))
            "pong" -> Msg.num(m, "echo")?.toLong()?.let { sent -> _view.update { it.copy(delayMs = ((System.currentTimeMillis() - sent) / 2).coerceAtLeast(0)) } }
            "mode" -> _view.update { it.copy(mode = CompanionMode.of(Msg.str(m, "mode")) ?: it.mode) }
            "camera" -> _view.update {
                val h = if (Msg.str(m, "holder") == "second") CameraHolder.SECOND else CameraHolder.MAIN
                val why = Msg.str(m, "why")
                it.copy(holder = h, why = why, note = if (h == CameraHolder.MAIN && it.holder == CameraHolder.SECOND) why ?: "The main pilot took the camera." else it.note,
                    noteSeq = if (h != it.holder) it.noteSeq + 1 else it.noteSeq)
            }
            "toast" -> _view.update { it.copy(note = Msg.str(m, "text"), noteSeq = it.noteSeq + 1) }
            "rsticks_state" -> {
                val st = Msg.str(m, "state") ?: "off"
                if (st == "off") pad = StickPositions.CENTRE
                _view.update { it.copy(sticks = SticksView(Msg.bool(m, "allowed") == true, st, Msg.int(m, "pct"), Msg.int(m, "sec"), Msg.str(m, "limit")?.take(120))) }
            }
            "path_state" -> _view.update { v ->
                val p = v.path
                if (p == null || p.request.id != Msg.str(m, "id")) v else v.copy(path = p.copy(state = Msg.str(m, "state") ?: p.state, why = Msg.str(m, "why")))
            }
            "bye" -> lost(Msg.str(m, "why") ?: "The main phone stopped sharing.")
            "picture" -> {
                val mode = PictureMode.of(Msg.str(m, "mode"))
                val was = _view.value.picture
                live.setSize(Msg.int(m, "w") ?: 0, Msg.int(m, "h") ?: 0)
                if (mode == PictureMode.LIVE && was != PictureMode.LIVE) { live.reset(); liveCount = 0; liveSince = 0L }
                _view.update { it.copy(picture = mode, pictureWhy = Msg.str(m, "why"), frame = if (mode == null) null else it.frame) }
            }
            else -> {}
        }
    }

    private fun send(f: CompanionFrame.Json) {
        val o = out ?: return
        scope.launch(Dispatchers.IO) { runCatching { CompanionWire.write(o, f) } }
    }

    // ---------------------------------------------------------------- asks (the main phone decides)

    fun takeCamera() = send(CompanionWire.msg("take"))
    fun giveBack() = send(CompanionWire.msg("release"))

    /** Gimbal tilt; at most 8 a second while a finger drags (the main phone also limits it). */
    fun tilt(deg: Double, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastTiltSentMs < 125) return
        lastTiltSentMs = now
        send(CompanionWire.msg("tilt", "deg" to deg, "ms" to System.currentTimeMillis()))
    }

    fun zoom(value: String) = send(CompanionWire.msg("zoom", "value" to value, "ms" to System.currentTimeMillis()))
    fun shoot() = send(CompanionWire.msg("shoot", "ms" to System.currentTimeMillis()))
    fun record(on: Boolean) = send(CompanionWire.msg("rec", "on" to on, "ms" to System.currentTimeMillis()))
    fun cameraMode(photo: Boolean) = send(CompanionWire.msg("cammode", "mode" to if (photo) "photo" else "video", "ms" to System.currentTimeMillis()))

    fun pin(p: LatLon, label: String) {
        send(CompanionWire.msg("pin", "lat" to p.lat, "lon" to p.lon, "label" to label.take(40)))
        _view.update { it.copy(pins = (it.pins + (p to label)).takeLast(50)) }
    }

    fun sendPath(points: List<LatLon>, aglM: Double, note: String) {
        val r = PathRequest("p" + System.currentTimeMillis().toString(36), points.take(PathRequest.MAX_POINTS), aglM, "this phone", note.take(120))
        send(r.toMsg())
        _view.update { it.copy(path = SentPath(r, "sending")) }
    }

    fun clearPath() = _view.update { it.copy(path = null) }

    /** Stop: ends the automated move running on the main phone, and nothing else. */
    fun stopAuto() = send(CompanionWire.msg("stop_auto", "ms" to System.currentTimeMillis()))

    /** Asks for one short move. The pilot flies it with a hold on the main phone, or declines it. */
    fun requestMove(dir: MoveDir, amount: Double) {
        val r = MoveRequest("m" + System.currentTimeMillis().toString(36), dir, amount, "this phone")
        send(r.toMsg())
        _view.update { it.copy(move = SentMove(r)) }
    }
    // ---------------------------------------------------------------- sticks (the main phone's guard decides everything)

    @Volatile private var pad = StickPositions.CENTRE
    private var stickJob: Job? = null
    private var stickSeq = 0L

    /** Asks the pilot for the sticks and starts sending the sticks' positions 10 times a second, centred until a finger moves. */
    fun askSticks() {
        pad = StickPositions.CENTRE
        send(CompanionWire.msg("rsticks_ask"))
        _view.update { it.copy(sticks = it.sticks.copy(state = "asked")) }
        val o = out ?: return
        stickJob?.cancel()
        val started = SystemClock.elapsedRealtime()
        stickJob = scope.launch(Dispatchers.IO) {
            while (isActive && out === o) {
                // the main phone's answer can lag the ask: keep sending for 3 s before an "off" counts
                if (!_view.value.sticks.up && SystemClock.elapsedRealtime() - started > 3_000) break
                if (runCatching { CompanionWire.write(o, RemoteSticks.frameMsg(++stickSeq, System.currentTimeMillis(), pad)) }.isFailure) break
                delay(RemoteSticks.SEND_MS)
            }
        }
    }

    /** The on-screen sticks moved. Sent with the next frame. */
    fun padSticks(p: StickPositions) { pad = p }

    /** Gives the sticks back (also when this phone leaves the app): the main phone hands control back to its remote. */
    fun endSticks() {
        pad = StickPositions.CENTRE
        if (!_view.value.sticks.up) return
        stickJob?.cancel(); stickJob = null
        send(CompanionWire.msg("rsticks_end"))
        _view.update { it.copy(sticks = it.sticks.copy(state = "off")) }
    }

    fun clearNote() = _view.update { it.copy(note = null) }

    fun reconnect() { lastPair?.let { connect(it) } }

    private fun lost(why: String) {
        close()
        live.reset()
        _view.update { it.copy(connected = false, connecting = false, holder = CameraHolder.MAIN, frame = null, picture = PictureMode.LIGHT, pictureWhy = null, auto = null,
            movesAllowed = false, move = null, sticks = SticksView(), error = why) }
    }

    private fun disconnect(why: String?) {
        if (socket != null) {
            val o = out
            scope.launch(Dispatchers.IO) { if (o != null) runCatching { CompanionWire.write(o, CompanionWire.msg("bye", "why" to (why ?: "Left."))) } }
        }
        close()
    }

    private fun close() {
        stickJob?.cancel(); stickJob = null; pad = StickPositions.CENTRE
        val s = socket
        socket = null; out = null
        job?.cancel(); job = null
        if (s != null) scope.launch(Dispatchers.IO) { delay(200); runCatching { s.close() } }
    }
}
