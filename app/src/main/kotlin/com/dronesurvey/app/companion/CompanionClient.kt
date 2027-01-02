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
import com.dronesurvey.core.CoPilot
import com.dronesurvey.core.MoveRequest
import com.dronesurvey.core.MoveStep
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

/**
 * A move this phone asked for, and what the pilot did with it: sending, received, flying or declined; [step] is the exact word
 * (core MoveStep), since [stepAtMs]. [untilMs]: when the request stops being valid. Times are elapsed realtime.
 */
data class SentMove(val request: MoveRequest, val state: String = "sending", val why: String? = null,
                    val step: MoveStep = MoveStep.REQUESTED, val stepAtMs: Long = 0, val untilMs: Long = 0) {
    /** What this phone may say about it now: silence becomes "Not confirmed" ([autoOffAtMs]: when the main phone's automated move ended). */
    fun stepNow(nowMs: Long, running: Boolean, autoOffAtMs: Long): MoveStep = MoveStep.now(step, nowMs - maxOf(stepAtMs, autoOffAtMs), untilMs - nowMs, running)
}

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
    /** A move that was still open when the link dropped: how it ended isn't known here. Cleared by the next ask. */
    val lostMove: SentMove? = null,
    /** When the last flight numbers came, and when the main phone's automated move ended (elapsed realtime; 0: not yet). */
    val numbersAtMs: Long = 0,
    val autoOffAtMs: Long = 0,
    /** Joined the main phone's link and waits for the pilot to tap Allow there. */
    val waiting: Boolean = false,
    /** What the join is doing right now ("Joining the main phone's Wi-Fi"), while connecting. */
    val step: String? = null,
    /** Second phone sticks (core/RemoteSticks.kt): the pilot allows them, and where this phone's session stands. */
    val sticks: SticksView = SticksView(),
    /** The live stream has drawn a picture since it (re)started; until then the last light picture stays up. */
    val liveShowing: Boolean = false,
    /** The link dropped and this phone is joining again by itself: the try it is on (0: not trying). */
    val retrying: Int = 0,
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
class CompanionClient(private val ctx: android.content.Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _view = MutableStateFlow(ClientView())
    val view: StateFlow<ClientView> = _view

    @Volatile private var socket: Socket? = null
    @Volatile private var out: DataOutputStream? = null
    private var job: Job? = null
    private var lastPair: PairInfo? = null
    /** This phone's id, and the keys main phones gave it (by their fingerprint), so it joins again without asking. */
    private val prefs = ctx.getSharedPreferences("companion_join", android.content.Context.MODE_PRIVATE)
    private val myId: String by lazy { prefs.getString("id", null) ?: com.dronesurvey.core.Pairing.newKey().also { prefs.edit().putString("id", it).apply() } }
    private val finder = MainPhoneFinder(ctx)
    private val ownWifi = OwnWifiJoin(ctx)
    /** Main phones found nearby while the join screen is open. */
    val found: StateFlow<List<FoundPhone>> = finder.found

    /** Starts looking for main phones nearby; returns why Bluetooth can't look, or null. */
    fun startLooking(): String? = finder.start()
    fun stopLooking() = finder.stop()
    /** This phone has joined that main phone before, so it joins without the pilot's Allow. */
    fun knows(p: PairInfo): Boolean = p.fp != null && prefs.contains("key." + p.fp)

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
                _view.update { it.copy(frameAtMs = now, fps = fps ?: it.fps, liveShowing = true) }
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
    fun leave() { retryJob?.cancel(); retryJob = null; disconnect("Left."); stopLooking(); ownWifi.release(); _view.value = ClientView() }

    fun connect(pair: PairInfo) {
        retryJob?.cancel(); retryJob = null
        _view.update { it.copy(retrying = 0) }
        dialIn(pair)
    }

    private fun dialIn(pair: PairInfo) {
        disconnect(null)
        lastPair = pair
        _view.update { it.copy(active = true, connecting = true, connected = false, error = null) }
        job = scope.launch {
            dialProblem = null
            var opened = if (pair.addresses.isEmpty()) null else withContext(Dispatchers.IO) { dial(pair, null) }
            // not on the same network: join the Wi-Fi the main phone opened itself (Android asks once), then try again on it
            if (opened == null && dialProblem == null && pair.ssid != null && pair.pass != null) {
                _view.update { it.copy(step = "Joining the main phone's Wi-Fi. Tap Connect when Android asks.") }
                val net = ownWifi.join(OwnWifi(pair.ssid!!, pair.pass!!, pair.wpa3)) { why -> dialProblem = why }
                if (net != null) {
                    _view.update { it.copy(step = "On its Wi-Fi. Reaching the main phone…") }
                    opened = withContext(Dispatchers.IO) {
                        var o: Opened? = null
                        // its address can take a moment to show; the Wi-Fi's gateway is the main phone too
                        for (i in 0 until 3) {
                            val p2 = pair.copy(addresses = (pair.addresses + listOfNotNull(ownWifi.gateway(net))).distinct())
                            o = dial(p2, net); if (o != null || dialProblem != null) break
                            delay(1_500)
                        }
                        o
                    }
                }
            }
            if (opened == null) {
                _view.update { it.copy(connecting = false, step = null, error = dialProblem ?: "Couldn't reach ${pair.addresses.joinToString(" or ").ifBlank { pair.name.ifBlank { "the main phone" } }}. Are both phones on the same Wi-Fi, or this one on the main phone's hotspot?") }
                return@launch
            }
            val (s, input, o) = opened
            socket = s; out = o
            var first = withContext(Dispatchers.IO) { runCatching { s.soTimeout = 5_000; CompanionWire.read(input) as? CompanionFrame.Json }.getOrNull() }
            val ask = first
            if (ask?.type == "asking") {
                // found nearby, first time: the pilot taps Allow on the main phone
                _view.update { it.copy(waiting = true, main = Msg.str(ask.msg, "main"), step = null) }
                first = withContext(Dispatchers.IO) { runCatching { s.soTimeout = (CompanionHost.ASK_TIMEOUT_MS + 5_000).toInt(); CompanionWire.read(input) as? CompanionFrame.Json }.getOrNull() }
                _view.update { it.copy(waiting = false) }
            }
            if (socket !== s) return@launch
            Msg.str(first?.msg ?: emptyMap(), "key")?.let { k -> opened.fp.let { prefs.edit().putString("key.$it", k).apply() } }
            val welcome = first
            if (welcome?.type != "welcome") {
                val why = welcome?.let { Msg.str(it.msg, "why") } ?: "The main phone didn't answer."
                close(); _view.update { it.copy(connecting = false, step = null, error = why) }; return@launch
            }
            s.soTimeout = 0
            lastRx = SystemClock.elapsedRealtime()
            _view.update { it.copy(connecting = false, step = null, connected = true, main = Msg.str(welcome.msg, "main"), mode = CompanionMode.of(Msg.str(welcome.msg, "mode")) ?: CompanionMode.VIEW,
                holder = CameraHolder.MAIN, why = null, error = null) }
            launch(Dispatchers.IO) { readLoop(s, input) }
            // ping every second; no message for 3 s: the link is lost
            while (isActive && socket === s) {
                send(CompanionWire.msg("ping", "ms" to System.currentTimeMillis()))
                delay(1_000)
                live.check()
                if (SystemClock.elapsedRealtime() - lastRx > CameraHandoff.LINK_TIMEOUT_MS) { lost("Lost the main phone."); break }
            }
        }
    }

    /** Maker and model ("Samsung SM-G781B"): what the pilot reads on the sharing sign. Not the owner's own name for the phone. */
    private fun phoneName(): String {
        val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: return "Second phone"
        val maker = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        return (if (maker.isBlank() || model.startsWith(maker, ignoreCase = true)) model else "$maker $model").take(30)
    }

    private data class Opened(val s: Socket, val input: DataInputStream, val out: DataOutputStream, val fp: String)

    /** Why the last dial failed in a way trying another address won't fix (the main phone's key didn't match). */
    @Volatile private var dialProblem: String? = null

    /** Connects to the first address that answers (on [net] when given), over TLS pinned to the main phone's key. */
    private fun dial(p: PairInfo, net: android.net.Network?): Opened? {
        for (a in p.addresses) {
            val plain = net?.socketFactory?.createSocket() ?: Socket()
            val ok = runCatching { plain.connect(InetSocketAddress(a, p.port), 3_000); plain.tcpNoDelay = true }.isSuccess
            if (!ok) { runCatching { plain.close() }; continue }
            val (s, fp) = runCatching { plain.soTimeout = 5_000; LinkTls.client(plain, a, p.port, p.fp) }.getOrElse { e ->
                runCatching { plain.close() }
                if (e.message?.contains(LinkTls.KEY_CHANGED) == true || e.cause?.message?.contains(LinkTls.KEY_CHANGED) == true) { dialProblem = LinkTls.KEY_CHANGED; return null }
                dialProblem = "The main phone didn't answer securely. Update the app on both phones."
                continue
            }
            dialProblem = null
            val o = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 16 * 1024))
            val i = DataInputStream(BufferedInputStream(s.getInputStream(), 128 * 1024))
            if (runCatching { CompanionWire.write(o, CompanionWire.msg("hello", "code" to p.code, "name" to phoneName(), "version" to BuildConfig.VERSION_NAME,
                    "live" to 1, "id" to myId, "key" to prefs.getString("key.$fp", null))) }.isFailure) {
                runCatching { s.close() }; continue
            }
            return Opened(s, i, o, fp)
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
                auto = TelemetryWire.auto(m), movesAllowed = TelemetryWire.moves(m), numbersAtMs = SystemClock.elapsedRealtime(),
                autoOffAtMs = if (it.auto != null && TelemetryWire.auto(m) == null) SystemClock.elapsedRealtime() else it.autoOffAtMs) }
            "move_state" -> _view.update { v ->
                val mv = v.move
                val step = MoveStep.of(Msg.str(m, "step"), Msg.str(m, "state"))
                // only this phone's current request, and never back from an end to something open
                if (mv == null || step == null || mv.request.id != Msg.str(m, "id") || !mv.step.open) v
                else {
                    val now = SystemClock.elapsedRealtime()
                    v.copy(move = mv.copy(state = Msg.str(m, "state") ?: mv.state, why = Msg.str(m, "why")?.take(200), step = step,
                        stepAtMs = if (step == mv.step) mv.stepAtMs else now, untilMs = Msg.num(m, "left")?.toLong()?.let { now + it.coerceIn(0, CoPilot.REQUEST_TTL_MS) } ?: mv.untilMs))
                }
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
            "bye" -> lost(Msg.str(m, "why") ?: "The main phone stopped sharing.", rejoin = false)
            "picture" -> {
                val mode = PictureMode.of(Msg.str(m, "mode"))
                val was = _view.value.picture
                live.setSize(Msg.int(m, "w") ?: 0, Msg.int(m, "h") ?: 0)
                val restart = mode == PictureMode.LIVE && was != PictureMode.LIVE
                if (restart) { live.reset(); liveCount = 0; liveSince = 0L }
                val why = Msg.str(m, "why")
                // a new reason for the light picture (weak link, live stream failed) shows once as a note
                val tell = mode == PictureMode.LIGHT && why != null && why != _view.value.pictureWhy
                _view.update { it.copy(picture = mode, pictureWhy = why, frame = if (mode == null) null else it.frame, liveShowing = if (restart) false else it.liveShowing,
                    note = if (tell) why else it.note, noteSeq = if (tell) it.noteSeq + 1 else it.noteSeq) }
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

    /** Asks for one short move, never a second while one is open. The pilot flies it with a hold on the main phone, or declines it. */
    fun requestMove(dir: MoveDir, amount: Double) {
        val now = SystemClock.elapsedRealtime()
        if (_view.value.let { v -> v.move?.stepNow(now, v.auto != null, v.autoOffAtMs)?.open == true }) return
        val r = MoveRequest("m" + System.currentTimeMillis().toString(36), dir, amount, "this phone")
        // with the time it was sent, like the camera asks, so time on the way counts against the 20 s
        send(CompanionFrame.Json(r.toMsg().msg + ("ms" to System.currentTimeMillis())))
        _view.update { it.copy(move = SentMove(r, stepAtMs = now, untilMs = now + CoPilot.REQUEST_TTL_MS), lostMove = null) }
    }

    /** Takes back the request that waits for the pilot. It can't end an approved move: that's Stop. */
    fun cancelMove() { _view.value.move?.takeIf { it.step.waiting }?.let { send(CompanionWire.msg("move_cancel", "id" to it.request.id)) } }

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

    /** Test hook: the link breaks as a Wi-Fi drop would (no goodbye), so the rejoin can be seen on one emulator. */
    fun breakLinkForTest() { runCatching { socket?.close() } }

    private var retryJob: Job? = null

    /**
     * The link ended. Unless the main phone said goodbye, this phone joins it again by itself for a few minutes (a Wi-Fi
     * blip shouldn't need a tap); all control stays on the main phone meanwhile, as after any drop.
     */
    private fun lost(why: String, rejoin: Boolean = true) {
        close()
        live.reset()
        _view.update { it.copy(connected = false, connecting = false, waiting = false, step = null, holder = CameraHolder.MAIN, frame = null, picture = PictureMode.LIGHT, pictureWhy = null, auto = null,
            movesAllowed = false, move = null, lostMove = it.move?.takeIf { m -> m.step.open } ?: it.lostMove, numbersAtMs = 0, autoOffAtMs = 0, sticks = SticksView(), error = why, liveShowing = false) }
        val p = lastPair
        if (!rejoin || p == null || !_view.value.active || retryJob?.isActive == true) return
        retryJob = scope.launch {
            for (n in 1..REJOIN_TRIES) {
                _view.update { it.copy(retrying = n) }
                delay(if (n == 1) 1_000 else REJOIN_GAP_MS)
                if (!_view.value.active || _view.value.connected) break
                dialIn(p)
                while (_view.value.connecting || _view.value.waiting) delay(200)
                if (_view.value.connected) break
            }
            _view.update { it.copy(retrying = 0) }
            retryJob = null
        }
    }

    private companion object {
        /** About three minutes of tries after a drop. */
        const val REJOIN_TRIES = 60
        const val REJOIN_GAP_MS = 3_000L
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
