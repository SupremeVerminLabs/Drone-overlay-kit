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
import com.dronesurvey.core.CoPilot
import com.dronesurvey.core.GuestAssist
import com.dronesurvey.core.MoveDesk
import com.dronesurvey.core.MoveFollow
import com.dronesurvey.core.MoveRequest
import com.dronesurvey.core.MoveStep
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
import com.dronesurvey.core.PictureMode
import com.dronesurvey.core.RemoteSticks
import com.dronesurvey.core.Authority
import com.dronesurvey.core.KeyframeGate
import com.dronesurvey.core.LiveRetry
import com.dronesurvey.app.drone.DemoDrone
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

/** A short move the second phone asked for, waiting for the pilot's hold or Decline. [atMs]: when it was asked, elapsed realtime. */
data class MoveAsk(val request: MoveRequest, val atMs: Long) {
    /** How long the pilot still has to answer. */
    fun leftMs(nowMs: Long): Long = CoPilot.REQUEST_TTL_MS - (nowMs - atMs)
}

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
    /** The pilot's picture choice for the second phone. */
    val picture: PictureMode = PictureMode.LIVE,
    /** What the second phone gets right now: null while there is no picture to send. */
    val pictureNow: PictureMode? = null,
    /** Why it isn't the live stream when the pilot picked it. */
    val pictureWhy: String? = null,
    /** The pilot lets the second phone ask for short moves. Off whenever sharing starts. */
    val movesAllowed: Boolean = false,
    /** The move waiting for the pilot's hold, or null. */
    val move: MoveAsk? = null,
    /** A phone that found this one nearby and asks to join: the pilot taps Allow or Decline. */
    val asking: String? = null,
    /** Second phones the pilot allowed before; they join without asking. */
    val remembered: Int = 0,
    /** The pilot lets the second phone ask for the sticks (core/RemoteSticks.kt). Off whenever sharing starts. */
    val sticksAllowed: Boolean = false,
    /** When the second phone asked for the sticks (elapsed realtime), waiting for the pilot's hold; null: no ask. */
    val sticksAskAt: Long? = null,
    /** The second phone asked for the camera; the pilot hasn't given it. */
    val cameraAsked: Boolean = false,
    /** The second phone's latest camera ask while it doesn't hold the camera, as a quiet line for the pilot ("tilt to -30°"). */
    val suggestion: String? = null,
)

/**
 * The main phone's side of the second phone link (docs/COMPANION.md). It shares the video and telemetry, applies only the
 * camera asks that [CameraHandoff] allows, saves pins as spots, and holds a suggested path for the pilot to review.
 * The only drone calls here are gimbal tilt, zoom, photo, video and the camera mode. Two things reach automated sticks, both
 * through [com.dronesurvey.app.fork.AutoSticksController] and its guard: the second phone's Stop (it can only end an automated
 * move) and a short move it asked for, which flies only on the pilot's hold here, with the setting on (core/CoPilot.kt).
 */
class CompanionHost(private val app: AppState, private val ctx: android.content.Context) {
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
    private val beacon = HostBeacon(ctx)
    /** Second phones the pilot allowed: their id -> the key this phone gave them. */
    private val allowed = ctx.getSharedPreferences("companion_allowed", android.content.Context.MODE_PRIVATE)
    private var asked: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    private var ownJob: Job? = null

    private class Link(val socket: Socket, val out: DataOutputStream, val name: String, val id: String?) {
        @Volatile var lastRx = SystemClock.elapsedRealtime()
        /** The smallest (our clock - their clock) seen: their clock offset plus the quickest delivery. */
        @Volatile var minDelta: Long? = null
        /** The second phone's app can decode the live stream (its hello says so). */
        var canLive = false
        /** The live stream failed or the link was too weak for it: Light picture until [liveOffUntil], then it tries again. */
        @Volatile var liveOffUntil = 0L
        @Volatile var liveOffWhy: String? = null
        @Volatile var liveFails = 0
        fun liveOff(why: String) {
            liveFails++
            liveOffWhy = why
            liveOffUntil = SystemClock.elapsedRealtime() + LiveRetry.delayMs(liveFails)
        }
        fun liveBlocked(): String? = liveOffWhy?.takeIf { SystemClock.elapsedRealtime() < liveOffUntil }
        fun retryInS(): Long = ((liveOffUntil - SystemClock.elapsedRealtime()) / 1000).coerceAtLeast(0)
        var sentPicture: String? = null
    }

    init {
        _view.update { it.copy(remembered = allowed.all.size) }
        // the remote's gimbal wheel counts as the pilot moving the camera: the second phone's asks pause, it keeps the camera
        scope.launch {
            app.telemetry.collect { t ->
                if (handoff.gimbalReport(t.gimbalPitchDeg, t.gimbalPitchReported, SystemClock.elapsedRealtime())) link?.let { busyToast(it) }
            }
        }
    }

    // ---------------------------------------------------------------- sharing on and off

    fun start() {
        if (_view.value.sharing) return
        wrongCodes = 0
        scope.launch {
            val fp = withContext(Dispatchers.IO) { runCatching { LinkTls.ownFingerprint() } }.getOrElse {
                Log.w(TAG, "keystore", it); note("Couldn't start sharing: this phone's key store failed (${it.message})."); return@launch
            }
            val opened = withContext(Dispatchers.IO) { open() }
            if (opened == null) { note("Couldn't start sharing: no free port on this phone."); return@launch }
            val addrs = withContext(Dispatchers.IO) { localAddresses() }
            val pair = PairInfo(addrs, opened.localPort, Pairing.newCode(), phoneName(), fp = fp)
            server = opened
            _view.update { it.copy(sharing = true, pair = pair, peer = null, holder = CameraHolder.MAIN, why = null, remembered = allowed.all.size) }
            acceptJob = scope.launch(Dispatchers.IO) { acceptLoop(opened) }
            // phones nearby find this one by itself: same Wi-Fi (mDNS) or Bluetooth, which also hands out this phone's own
            // Wi-Fi when it has none
            beacon.info = { _view.value.pair }
            beacon.start(opened.localPort, pair.name, fp)?.let { note(it) }
            if (addrs.isEmpty()) beacon.openOwnWifi { why ->
                note(why?.let { "No Wi-Fi here. $it Turn on Wi-Fi or the hotspot." } ?: "No Wi-Fi here, so this phone opened its own. Second phones join it by themselves.")
            }
            ownJob?.cancel()
            ownJob = scope.launch {
                beacon.own.collect { w -> _view.update { v -> v.pair?.let { p -> v.copy(pair = p.copy(ssid = w?.ssid, pass = w?.pass, wpa3 = w?.wpa3 == true)) } ?: v } }
            }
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
        beacon.stop()
        ownJob?.cancel(); ownJob = null
        asked?.complete(false)
        acceptJob?.cancel(); acceptJob = null
        runCatching { server?.close() }; server = null
        checkJob?.cancel()
        _view.update { HostView(mode = it.mode, note = why, noteSeq = it.noteSeq + 1, remembered = allowed.all.size) }
    }

    private fun open(): ServerSocket? {
        for (port in CompanionWire.DEFAULT_PORT..CompanionWire.LAST_PORT) {
            val s = runCatching { LinkTls.serverSocket(port) }.getOrNull()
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
            // each phone on its own, so one waiting for the pilot's Allow doesn't hold up the next
            scope.launch(Dispatchers.IO) { runCatching { greet(s) }.onFailure { Log.w(TAG, "join failed", it); runCatching { s.close() } } }
        }
    }

    private suspend fun greet(s: Socket) {
        s.tcpNoDelay = true
        s.soTimeout = 5_000
        val input = DataInputStream(BufferedInputStream(s.getInputStream()))
        val out = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 64 * 1024))
        val hello = CompanionWire.read(input) as? CompanionFrame.Json
        fun refuse(why: String) { runCatching { CompanionWire.write(out, CompanionWire.msg("refused", "why" to why)) }; s.close() }
        val pair = _view.value.pair
        if (hello?.type != "hello" || pair == null) return refuse("That isn't a DroneSurvey second phone.")
        val name = (Msg.str(hello.msg, "name") ?: "Second phone").take(30).ifBlank { "Second phone" }
        // the second phone's own id; it gets a key once the pilot allows it (or it had the one-time code)
        val id = Msg.str(hello.msg, "id")?.take(40)?.takeIf { it.isNotBlank() }
        val code = Msg.str(hello.msg, "code").orEmpty()
        val known = id != null && Pairing.sameKey(allowed.getString(id, null), Msg.str(hello.msg, "key"))
        // the joined phone coming back (its Wi-Fi blinked before this phone noticed): the new link replaces the old one
        val rejoin = id != null && link?.id == id && (known || code == pair.code)
        if (link != null && !rejoin) return refuse("This phone already has a second phone joined.")
        when {
            known -> {}
            code.isNotEmpty() -> if (code != pair.code) {
                wrongCodes++
                if (wrongCodes >= Pairing.MAX_WRONG_CODES) scope.launch { stop("Sharing stopped after $wrongCodes wrong codes. Start again for a new code.") }
                return refuse("Wrong code.")
            }
            id == null -> return refuse("Update the app on this phone to join without the code.")
            else -> {
                CompanionWire.write(out, CompanionWire.msg("asking", "main" to pair.name))
                when (askPilot(name)) {
                    null -> return refuse("The pilot is answering another phone. Try again in a moment.")
                    false -> return refuse("The pilot didn't allow this phone.")
                    true -> {}
                }
                if (link != null) return refuse("This phone already has a second phone joined.")
            }
        }
        if (rejoin) withContext(Dispatchers.Main) { link?.takeIf { it.id == id }?.let { drop("$name is joining again. All control is back on this phone.", bye = false) } }
        val key = id?.let { allowed.getString(it, null) ?: Pairing.newKey().also { k -> allowed.edit().putString(id, k).apply() } }
        s.soTimeout = 0
        CompanionWire.write(out, CompanionWire.msg("welcome", "mode" to handoff.mode.wire, "main" to pair.name, "version" to BuildConfig.VERSION_NAME, "key" to key))
        val l = Link(s, out, name, id).apply { canLive = Msg.int(hello.msg, "live") == 1 }
        synchronized(this) {
            if (link != null) return refuse("This phone already has a second phone joined.")
            link = l
        }
        _view.update { it.copy(remembered = allowed.all.size) }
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
                    // stick frames are timed here, on arrival, not after a hop to the main thread; the guard reads them on its tick
                    if (f is CompanionFrame.Json && f.type == "rsticks") { RemoteSticks.frame(f.msg)?.let { app.sticks.remoteLink.received(it, l.lastRx, System.currentTimeMillis()) }; continue }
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
                send(l, TelemetryWire.encode(t, cam[CamKey.ZOOM], steps, System.currentTimeMillis(), cam.zoom.crop,
                    auto = app.sticks.runningLabel(), moves = _view.value.movesAllowed))
                expireMove()
                followMove()
                sticksState(l)
                if (n++ % 5 == 0) send(l, CompanionWire.msg("ping", "ms" to System.currentTimeMillis()))
                if (SystemClock.elapsedRealtime() - l.lastRx > CameraHandoff.LINK_TIMEOUT_MS) {
                    drop("Lost ${l.name}. All control is back on this phone.", bye = false); break
                }
                delay(200)
            }
        }
        // video: the live stream (DJI's own bytes, passed through) or the light picture (the newest JPEG, about 4 a
        // second); a busy link skips frames rather than queueing them
        // The live stream watches itself: nothing sent for a few seconds, or the link dropping bytes again and again, falls
        // back to the light picture and tries live again later (LiveRetry). The light picture gets smaller while the link is slow.
        scope.launch(Dispatchers.IO) {
            var count = 0; var since = SystemClock.elapsedRealtime()
            val live = LiveSender(l)
            var liveFrom = 0L; var liveLastSent = 0L
            val drops = java.util.ArrayDeque<Long>()
            var light = 0; var quick = 0
            try {
                while (isActive && link === l) {
                    val started = SystemClock.elapsedRealtime()
                    val (now, why) = pictureFor(l)
                    announce(l, now, why)
                    if (now == PictureMode.LIVE) { if (!live.running) { live.start(); liveFrom = started; liveLastSent = started; drops.clear() } } else live.stop()
                    when (now) {
                        PictureMode.LIGHT -> {
                            val (w, q) = LIGHT_STEPS[light]
                            val jpeg = runCatching { VideoTap.jpegFrame(app, w, q) }.getOrNull()
                            val t0 = SystemClock.elapsedRealtime()
                            if (jpeg != null && runCatching { CompanionWire.write(l.out, CompanionFrame.Video(jpeg)) }.isSuccess) {
                                count++
                                val took = SystemClock.elapsedRealtime() - t0
                                if (took > SLOW_WRITE_MS && light < LIGHT_STEPS.lastIndex) { light++; quick = 0 }
                                else if (took < QUICK_WRITE_MS && light > 0 && ++quick >= 20) { light--; quick = 0 }
                            }
                        }
                        PictureMode.LIVE -> {
                            val n = live.takeSent()
                            count += n
                            if (n > 0) liveLastSent = started
                            repeat(live.takeDrops()) { drops.addLast(started) }
                            while (drops.isNotEmpty() && started - drops.first() > 10_000) drops.removeFirst()
                            val off = when {
                                drops.size >= 3 -> "The Wi-Fi is too weak for the live stream, so the second phone gets the light picture for now."
                                started - liveLastSent > LIVE_SILENT_MS -> "The drone's video had nothing to pass on yet, so the second phone gets the light picture for now."
                                else -> null
                            }
                            if (off != null) {
                                l.liveOff(off); live.stop()
                                withContext(Dispatchers.Main) { note("${off.substringBefore(',')}. Live stream again in ${l.retryInS()} s.") }
                            } else if (started - liveFrom > 30_000 && started - liveLastSent < 1_000) l.liveFails = 0 // steady: the next trouble waits only 15 s
                        }
                        null -> {}
                    }
                    val t = SystemClock.elapsedRealtime()
                    if (t - since >= 2_000) {
                        val fps = count * 1000.0 / (t - since); count = 0; since = t
                        withContext(Dispatchers.Main) { _view.update { it.copy(fps = fps) } }
                    }
                    delay((VideoTap.FRAME_MS - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(10))
                }
            } finally { live.stop() }
        }
    }

    /** Which picture the second phone should get now, and why it isn't the live stream the pilot picked. */
    private fun pictureFor(l: Link): Pair<PictureMode?, String?> {
        if (app.source.value is DemoDrone) return PictureMode.LIGHT to (if (_view.value.picture == PictureMode.LIVE) "Demo mode has no drone video, so it sends the drawn picture." else null)
        if (!VideoTap.hasView()) return null to "The main phone's video isn't on screen."
        if (_view.value.picture == PictureMode.LIGHT) return PictureMode.LIGHT to null
        return when {
            !l.canLive -> PictureMode.LIGHT to "The second phone's app is too old for the live stream."
            !LiveTap.present() -> PictureMode.LIGHT to "No live feed from the drone yet."
            l.liveBlocked() != null -> PictureMode.LIGHT to l.liveBlocked()
            else -> PictureMode.LIVE to null
        }
    }

    /** Tells the second phone when its picture changes, and shows it on the panel. */
    private suspend fun announce(l: Link, now: PictureMode?, why: String?) {
        val key = "${now?.wire}|$why|${LiveTap.width}x${LiveTap.height}"
        if (key == l.sentPicture) return
        l.sentPicture = key
        runCatching { CompanionWire.write(l.out, CompanionWire.msg("picture", "mode" to (now?.wire ?: "none"), "why" to why, "w" to LiveTap.width, "h" to LiveTap.height)) }
        withContext(Dispatchers.Main) { _view.update { it.copy(pictureNow = now, pictureWhy = why) } }
    }

    /**
     * Passes DJI's video bytes to the second phone as they arrive. Starts at a keyframe; when the link can't keep up the
     * waiting bytes are dropped and it starts again at the next keyframe, so the picture skips rather than lags.
     */
    private inner class LiveSender(private val l: Link) {
        private val queue = java.util.ArrayDeque<ByteArray>()
        private var queued = 0
        // the tap keeps DJI's parameter sets, so the stream can start even when they came before this phone joined
        private val gate = KeyframeGate(LiveTap.params)
        private var writer: Job? = null
        @Volatile private var sent = 0
        @Volatile private var drops = 0
        val running: Boolean get() = writer != null

        fun start() {
            if (writer != null) return
            synchronized(queue) { queue.clear(); queued = 0; gate.skip() }
            LiveTap.sink = { chunk -> offer(chunk) }
            writer = scope.launch(Dispatchers.IO) {
                while (isActive && link === l) {
                    val next = synchronized(queue) { queue.pollFirst()?.also { queued -= it.size } }
                    if (next == null) { delay(5); continue }
                    if (runCatching { CompanionWire.write(l.out, CompanionFrame.Live(System.currentTimeMillis(), next)) }.isFailure) break
                    sent++
                }
            }
        }

        private fun offer(chunk: ByteArray) {
            synchronized(queue) {
                if (chunk.size > CompanionWire.MAX_PAYLOAD - 8) { queue.clear(); queued = 0; gate.skip(); return }
                for (c in gate.feed(chunk)) { queue.addLast(c); queued += c.size }
                if (queued > MAX_QUEUED) { queue.clear(); queued = 0; gate.skip(); drops++ }
            }
        }

        fun takeSent(): Int = sent.also { sent = 0 }
        fun takeDrops(): Int = drops.also { drops = 0 }

        fun stop() {
            if (LiveTap.sink != null && writer != null) LiveTap.sink = null
            writer?.cancel(); writer = null
            synchronized(queue) { queue.clear(); queued = 0 }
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
        // a move the second phone asked for doesn't outlive its link: its Stop can't reach this phone any more
        if (app.sticks.nudgeRunning) app.sticks.stop()
        // nor do its sticks (the stick link's quality would hand back within half a second anyway)
        if (app.sticks.remoteRunning) app.sticks.stop()
        app.sticks.remoteLink.reset(); sentSticks = null
        // what waited for the pilot is gone; its id stays known, so a late copy after a rejoin never comes up again
        desk.clear(); following = null
        scope.launch(Dispatchers.IO) {
            if (bye) runCatching { CompanionWire.write(l.out, CompanionWire.msg("bye", "why" to why)) }
            runCatching { l.socket.close() }
        }
        _view.update { it.copy(peer = null, holder = CameraHolder.MAIN, why = why, fps = null, delayMs = null, pictureNow = null, pictureWhy = null, move = null, cameraAsked = false, sticksAskAt = null, suggestion = null, lostBanner = "Second phone disconnected. All control is back on this phone.") }
        scope.launch { delay(10_000); _view.update { v -> if (v.peer == null) v.copy(lostBanner = null) else v } }
    }

    // ---------------------------------------------------------------- the pilot

    /** Shows the pilot "<name> wants to join" and waits up to a minute for Allow or Decline. One phone asks at a time. */
    private suspend fun askPilot(name: String): Boolean? {
        val d = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val mine = withContext(Dispatchers.Main) {
            if (asked != null) false else { asked = d; _view.update { it.copy(asking = name) }; true }
        }
        if (!mine) return null
        val yes = withTimeoutOrNull(ASK_TIMEOUT_MS) { d.await() } ?: false
        withContext(Dispatchers.Main) {
            asked = null
            _view.update { it.copy(asking = null, note = if (yes) it.note else "$name wasn't allowed to join.", noteSeq = it.noteSeq + if (yes) 0 else 1) }
        }
        return yes
    }

    /** The pilot's answer to a phone asking to join. */
    fun answer(allow: Boolean) { asked?.complete(allow) }

    /** Forgets every second phone allowed before: each asks again next time. */
    fun forgetPhones() { allowed.edit().clear().apply(); _view.update { it.copy(remembered = 0, note = "Second phones forgotten. Each asks again next time.", noteSeq = it.noteSeq + 1) } }

    fun setMode(m: CompanionMode) {
        handoff.setMode(m)
        _view.update { it.copy(mode = m) }
        sendAll(CompanionWire.msg("mode", "mode" to m.wire))
        cameraChanged()
    }

    /**
     * Any camera or flight command from this phone (FlyScreen calls this before each). The second phone keeps the camera if
     * the pilot gave it, but its asks are dropped while the pilot is moving the camera (safety rule 2). Cheap when nobody is joined.
     */
    fun mainActed() = handoff.mainActed(SystemClock.elapsedRealtime())

    /** The pilot's picture choice. Picking Live stream again gives a second phone that failed one more try. */
    fun setPicture(m: PictureMode) {
        _view.update { it.copy(picture = m) }
        if (m == PictureMode.LIVE) link?.let { it.liveOffUntil = 0L; it.liveOffWhy = null; it.liveFails = 0 }
    }

    /** The pilot tapped Give camera control: works once the camera is still; why not goes to the pilot as a note. */
    fun give() {
        val no = handoff.give(SystemClock.elapsedRealtime())
        if (no != null) note(no) else link?.let { toast(it, "The pilot gave you the camera.") }
        cameraChanged()
    }

    fun takeBack() { handoff.takeBack(); cameraChanged() }

    /** The one camera button on the panel and the chip: take the camera back, or give it. */
    fun cameraButton() = if (handoff.holder == CameraHolder.SECOND) takeBack() else give()

    /** The app left the screen: the second phone loses the camera (it can still watch). */
    fun appLeft() { if (handoff.takeBack("The main phone left the app. The camera is back on it.")) cameraChanged() }

    private fun cameraChanged() {
        val v = handoff.view
        _view.update { it.copy(holder = v.holder, why = v.why, cameraAsked = v.asked, suggestion = if (v.holder == CameraHolder.SECOND) null else it.suggestion) }
        sendCamera()
    }

    private var suggestJob: Job? = null
    /** A quiet line for the pilot, gone after 8 s; never applied to the drone. */
    private fun suggest(text: String) {
        _view.update { it.copy(suggestion = text) }
        suggestJob?.cancel()
        suggestJob = scope.launch { delay(8_000); _view.update { it.copy(suggestion = null) } }
    }

    private var lastBusyToastMs = Long.MIN_VALUE / 2
    /** "The pilot is moving the camera", at most every 3 s so a held wheel doesn't fill the second phone's screen. */
    private fun busyToast(l: Link) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBusyToastMs < 3_000) return
        lastBusyToastMs = now; toast(l, CameraHandoff.BUSY)
    }

    private fun sendCamera() { val v = handoff.view; sendAll(CompanionWire.msg("camera", "holder" to if (v.holder == CameraHolder.SECOND) "second" else "main", "why" to v.why)) }

    private fun toast(l: Link, text: String) = send(l, CompanionWire.msg("toast", "text" to text))

    private fun note(text: String) = _view.update { it.copy(note = text, noteSeq = it.noteSeq + 1) }

    // ---------------------------------------------------------------- the second phone's messages

    /** What the second phone asked for, in a few words for the pilot. */
    private fun suggestionText(ask: CameraAsk, m: Map<String, Any?>, deg: Double?): String = when (ask) {
        CameraAsk.TILT -> "tilt to ${deg?.let { Math.round(it) } ?: "?"}°"
        CameraAsk.ZOOM -> "zoom ${Msg.str(m, "value")?.take(12).orEmpty()}".trim()
        CameraAsk.PHOTO -> "take a photo"
        CameraAsk.RECORD -> if (Msg.bool(m, "on") == false) "stop video" else "start video"
        CameraAsk.MODE -> if (Msg.str(m, "mode") == "photo") "photo mode" else "video mode"
    }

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
            "take" -> { toast(l, handoff.ask()); cameraChanged() }
            "release" -> { handoff.release(); cameraChanged() }
            "bye" -> drop("${l.name} left. All control is back on this phone.", bye = false)
            "live_fail" -> {
                if (l.liveBlocked() == null) {
                    l.liveOff("The second phone couldn't show the live stream, so it gets the light picture for now.")
                    note("${l.name} couldn't show the live stream. It gets the light picture and tries live again in ${l.retryInS()} s.")
                }
            }
            "tilt", "zoom", "shoot", "rec", "cammode" -> {
                val ask = CameraAsk.of(type) ?: return
                val deg = if (ask == CameraAsk.TILT) Msg.num(m, "deg")?.let { GimbalLimits.clamp(it, t.gimbalUpLimitDeg) } ?: return else null
                val no = handoff.allow(ask, now, ageMs(l, m), deg)
                when (no) {
                    null -> {}
                    CameraHandoff.TOO_FAST -> return
                    CameraHandoff.NOT_GIVEN -> { suggest(suggestionText(ask, m, deg)); return }
                    CameraHandoff.BUSY -> { busyToast(l); return }
                    else -> { toast(l, no); return }
                }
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
            // Stop works in every mode and is never dropped as late: it can only end automated motion, which hands the drone back
            "stop_auto" -> {
                if (app.sticks.stopAutomated()) { note("${l.name} pressed Stop. The automated move stopped."); toast(l, "Stopped the automated move.") }
                else toast(l, "Nothing automated is running.")
            }
            "move" -> onMove(l, m)
            // it can only take back its own request while that waits; an approved move ends with Stop
            "move_cancel" -> desk.clear(Msg.str(m, "id") ?: return)?.let { r ->
                _view.update { it.copy(move = null, note = "${l.name} took its request back.", noteSeq = it.noteSeq + 1) }
                moveState(r.id, MoveStep.WITHDRAWN)
            }
            "rsticks_ask" -> onSticksAsk(l)
            "rsticks_end" -> {
                if (app.sticks.remoteRunning) { app.sticks.stop(); note("${l.name} gave the sticks back.") }
                _view.update { it.copy(sticksAskAt = null) }
            }
            else -> {}
        }
    }

    // ---------------------------------------------------------------- co-pilot moves

    private val desk = MoveDesk()
    /** The approved move, followed to its end so the second phone hears how it went. */
    private var following: MoveFollow? = null

    /** [step] is the exact word (core MoveStep); `state` keeps the three words an older second phone knows. */
    private fun moveState(id: String, step: MoveStep, why: String? = null, leftMs: Long? = null) {
        val state = when (step) {
            MoveStep.REQUESTED, MoveStep.SHOWN -> "received"
            MoveStep.APPROVED, MoveStep.MOVING, MoveStep.DONE, MoveStep.STOPPED, MoveStep.UNCONFIRMED -> "flying"
            MoveStep.REFUSED, MoveStep.EXPIRED, MoveStep.REVOKED, MoveStep.WITHDRAWN -> "declined"
        }
        sendAll(CompanionWire.msg("move_state", "id" to id, "state" to state, "why" to why, "step" to step.wire, "left" to leftMs))
    }

    private fun onMove(l: Link, m: Map<String, Any?>) {
        val r = CoPilot.fromMsg(m, l.name) ?: return
        val block = if (!onScreen()) "The main phone's app isn't on screen." else GuestAssist.block(_view.value.movesAllowed, app.sticks.runningLabel(), app.telemetry.value)
        val had = desk.waiting != null
        when (val a = desk.offer(r, SystemClock.elapsedRealtime(), ageMs(l, m), block)) {
            MoveDesk.Answer.Repeat -> {}
            is MoveDesk.Answer.Refused -> moveState(r.id, a.step, a.why)
            is MoveDesk.Answer.Shown -> {
                if (!had) desk.waiting?.let { w -> _view.update { it.copy(move = MoveAsk(w.request, w.atMs), note = "${l.name} asks: ${r.label}.", noteSeq = it.noteSeq + 1) } }
                moveState(r.id, MoveStep.SHOWN, leftMs = a.leftMs)
            }
        }
    }

    /** The app is what the pilot sees: a request can't be called shown while DJI Fly or the lock screen is up. */
    private fun onScreen(): Boolean {
        val me = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(me)
        return me.importance == android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun expireMove() {
        val r = desk.expire(SystemClock.elapsedRealtime()) ?: return
        _view.update { it.copy(move = null) }
        moveState(r.id, MoveStep.EXPIRED, "The pilot didn't answer within ${CoPilot.REQUEST_TTL_MS / 1000} s.")
    }

    /** Tells the second phone how the move the pilot approved is going, from the guard's own state. Only reads it. */
    private fun followMove() {
        val f = following ?: return
        val v = app.sticks.view.value
        val step = f.next(v.auth, app.sticks.nudgeRunning) ?: return
        moveState(f.id, step, if (step == MoveStep.STOPPED || step == MoveStep.UNCONFIRMED) v.note ?: v.reason else null)
        if (!step.open) following = null
    }

    /** The pilot's switch. Turning it off ends a waiting move; a move already flying is the pilot's to stop. */
    fun setMovesAllowed(on: Boolean) {
        if (!on) declineMove("The pilot turned off moves from the second phone.", MoveStep.REVOKED)
        _view.update { it.copy(movesAllowed = on) }
    }

    /**
     * The pilot's hold on the waiting move: works it out from where the drone is now and hands it to automated sticks, which
     * arm if needed and start the usual 5 second warning. Returns why not, or null.
     */
    fun flyMove(id: String): String? {
        expireMove()
        // the hold approves the request on the card it was made on: if that one was taken back and another came, nothing flies
        val a = desk.waiting?.takeIf { it.request.id == id } ?: return "That move isn't waiting any more."
        if (!_view.value.movesAllowed) return "Moves from the second phone are off."
        val spec = CoPilot.spec(a.request, app.telemetry.value) ?: return "The drone's position, height or heading isn't known."
        app.sticks.startNudge(spec, a.request.from)?.let { return it }
        desk.clear()
        following = MoveFollow(a.request.id)
        moveState(a.request.id, MoveStep.APPROVED)
        _view.update { it.copy(move = null) }
        return null
    }

    fun declineMove(why: String = "The pilot declined it.", step: MoveStep = MoveStep.REFUSED) {
        val r = desk.clear() ?: return
        moveState(r.id, step, why)
        _view.update { it.copy(move = null) }
    }

    /**
     * The pilot's one Revoke: the second phone is back to watching only. Ends what it asked for and any move or sticks run of its
     * own, takes the camera back and turns its switches off. It can still watch, drop pins, suggest paths and press Stop.
     */
    fun revoke() {
        if (app.sticks.nudgeRunning || app.sticks.remoteRunning) app.sticks.stop()
        declineMove("The pilot took everything back.", MoveStep.REVOKED)
        setMovesAllowed(false)
        setSticksAllowed(false)
        setMode(CompanionMode.VIEW)
        note("${_view.value.peer ?: "The second phone"} can only watch now.")
    }

    // ---------------------------------------------------------------- second phone sticks

    private var sentSticks: String? = null
    private var wasRemote = false

    private fun onSticksAsk(l: Link) {
        if (!_view.value.sticksAllowed) { toast(l, "The pilot hasn't turned on sticks for the second phone."); return }
        if (app.sticks.remoteRunning) return
        // a new ask starts a new quality window: frames follow this message on the same stream
        app.sticks.remoteLink.reset()
        _view.update { it.copy(sticksAskAt = SystemClock.elapsedRealtime(), note = "${l.name} asks for the sticks.", noteSeq = it.noteSeq + 1) }
    }

    /**
     * The second phone's sticks state, sent when it changes (about 5 a second at most): off, asked, warn (the 5 second warning
     * and enabling), live, or ending (braking and releasing). With it the stick link's quality as this phone measures it.
     */
    private fun sticksState(l: Link) {
        val now = SystemClock.elapsedRealtime()
        val v = _view.value
        v.sticksAskAt?.let { at -> if (now - at > CoPilot.REQUEST_TTL_MS) { _view.update { it.copy(sticksAskAt = null) }; toast(l, "The pilot didn't hand over the sticks within ${CoPilot.REQUEST_TTL_MS / 1000} s.") } }
        val sv = app.sticks.view.value
        val running = app.sticks.remoteRunning
        if (wasRemote && !running) toast(l, sv.note ?: sv.reason ?: "The pilot has the sticks again.")
        wasRemote = running
        val state = when {
            running -> when (sv.auth) { Authority.TRACK -> "live"; Authority.WARN, Authority.ENABLING, Authority.NEUTRAL -> "warn"; else -> "ending" }
            _view.value.sticksAskAt != null -> "asked"
            else -> "off"
        }
        val pct = app.sticks.remoteLink.quality(now)
        val key = "$state|${v.sticksAllowed}|${pct?.let { it / 5 }}|${sv.countdownSec}|${sv.limitNote}"
        if (key == sentSticks) return
        sentSticks = key
        send(l, CompanionWire.msg("rsticks_state", "state" to state, "allowed" to v.sticksAllowed, "pct" to pct, "sec" to sv.countdownSec, "limit" to sv.limitNote))
    }

    /** The pilot's switch. Off declines a waiting ask and takes the sticks back at once. */
    fun setSticksAllowed(on: Boolean) {
        if (!on) { declineSticks(); if (app.sticks.remoteRunning) app.sticks.stop() }
        _view.update { it.copy(sticksAllowed = on) }
    }

    /** The pilot's hold: arms automated sticks if needed and starts the 5 second warning; then the second phone flies. Returns why not, or null. */
    fun giveSticks(): String? {
        val v = _view.value
        val peer = v.peer ?: return "No second phone joined."
        if (v.sticksAskAt == null) return "The second phone hasn't asked for the sticks."
        if (!v.sticksAllowed) return "Sticks for the second phone are off."
        app.sticks.startRemote(peer)?.let { return it }
        _view.update { it.copy(sticksAskAt = null) }
        return null
    }

    fun declineSticks() {
        if (_view.value.sticksAskAt == null) return
        _view.update { it.copy(sticksAskAt = null) }
        link?.let { toast(it, "The pilot kept the sticks.") }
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
     * leg still needs automated sticks on, armed and started by the pilot (safety rule 4). The card's failed checks go along in
     * the mission's file, so its review shows them as warnings. Returns why not, or null.
     */
    fun reviewPath(): String? {
        val path = _view.value.path ?: return "No path to review."
        val r = path.request
        val t = app.telemetry.value
        val home = t.home ?: return "The drone has no home point yet."
        val pitch = (t.gimbalPitchDeg ?: -30.0).coerceIn(-90.0, 0.0)
        val drone = if (t.model.known) t.model else DroneModel.MAVIC_AIR_2
        val draft = FieldDraft(
            mode = FieldMode.WAYPOINTS, name = "Path from ${r.from}".take(40), drone = drone, takeoff = home,
            waypoints = r.points.map { FieldPoint(it, aglM = r.aglM, headingDeg = null, gimbalPitchDeg = pitch, photo = false) },
            aglM = r.aglM, speedMps = FieldPlanner.SPEED_CAP_MS, gimbalPitchDeg = pitch,
        )
        val res = runCatching { FieldPlanner.build(draft, ::ground, "DroneSurvey app ${BuildConfig.VERSION_NAME} (second phone path)") }
            .getOrElse { return "Couldn't build a mission from it: ${it.message}" }
        val built = res.mission ?: return res.problem ?: "Couldn't build a mission from it."
        val mission = built.copy(pathChecks = PathCheck.forReview(path.checks, built))
        app.missions.openText(MissionFormat.write(mission), "Path from ${r.from}.${MissionFormat.EXTENSION}")
        sendAll(CompanionWire.msg("path_state", "id" to r.id, "state" to "approved", "why" to "The pilot opened it in the mission review."))
        _view.update { it.copy(path = null) }
        return null
    }

    fun clearNote() = _view.update { it.copy(note = null) }

    fun close() { stop(); scope.cancel() }

    companion object {
        private const val TAG = "DroneSurvey/Companion"
        /** How long a phone that asks to join waits for the pilot. */
        const val ASK_TIMEOUT_MS = 60_000L
        /** Live stream bytes allowed to wait for the link before they are dropped (a few frames at most). */
        private const val MAX_QUEUED = 384 * 1024
        /** Live stream on but nothing passed on this long: the light picture instead, for now. */
        private const val LIVE_SILENT_MS = 4_000L
        /** The light picture's width and JPEG quality, smaller while the link is slow. */
        private val LIGHT_STEPS = listOf(VideoTap.WIDTH to VideoTap.QUALITY, 480 to 50, 320 to 40)
        private const val SLOW_WRITE_MS = 300L
        private const val QUICK_WRITE_MS = 60L
        /** The longest the path checks wait for ground heights. */
        const val CHECK_BUDGET_MS = 25_000L
    }
}
