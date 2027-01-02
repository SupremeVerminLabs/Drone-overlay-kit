package com.dronesurvey.app.drone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.DjiSupport
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.Calibration
import com.dronesurvey.core.SensorReadings
import dji.common.flightcontroller.imu.IMUState
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.FlightSafety
import com.dronesurvey.core.FlyZoneView
import com.dronesurvey.core.Handoff
import com.dronesurvey.core.GimbalLimits
import com.dronesurvey.core.LinkState
import com.dronesurvey.core.RemoteWatch
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.SurveyRecords
import com.dronesurvey.core.Telemetry
import dji.common.camera.SettingsDefinitions
import dji.common.error.DJIError
import dji.common.error.DJISDKError
import dji.common.flightcontroller.FlightControllerState
import dji.common.flightcontroller.FlightMode
import dji.common.flightcontroller.GPSSignalLevel
import dji.common.flightcontroller.simulator.InitializationData
import dji.common.gimbal.Rotation
import dji.common.gimbal.RotationMode
import dji.common.model.LocationCoordinate2D
import dji.common.product.Model
import dji.common.util.CommonCallbacks
import dji.sdk.base.BaseComponent
import dji.sdk.base.BaseProduct
import dji.sdk.camera.Camera
import dji.sdk.flightcontroller.FlightController
import dji.sdk.media.MediaFile
import dji.sdk.products.Aircraft
import dji.sdk.sdkmanager.DJISDKInitEvent
import dji.sdk.sdkmanager.DJISDKManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * The real drone, through DJI Mobile SDK v4. This file and [DjiCamera] (camera settings) are the only ones that talk to DJI.
 *
 * Safety: it sends a flight command only when [perform] is called, which the screen does only after an on-screen confirm.
 * It never turns off DJI's fly-zone limits, never sends virtual-stick commands itself (DjiSticks, through [sticks], is the only
 * path that does, and only for automated sticks after the pilot arms and starts a move) and never flies the drone by itself. Fly zones (DJI's
 * GEO map, warnings and pilot-asked unlocks) are in DjiFlyZones, which only this object uses.
 */
object DjiDrone : DroneSource {
    private const val TAG = "DroneSurvey/DJI"
    /** Android answers a USB permission request with this broadcast; nothing needs it, the link check sees the answer. */
    private const val USB_PERMISSION = "com.supremeverminlabs.dronesurvey.USB_PERMISSION"
    private val main = Handler(Looper.getMainLooper())

    private val _telemetry = MutableStateFlow(Telemetry())
    override val telemetry: StateFlow<Telemetry> = _telemetry
    private val _status = MutableStateFlow("Starting…")
    override val status: StateFlow<String> = _status
    override val hasLiveVideo: Boolean get() = _telemetry.value.connected
    private val _mediaFiles = MutableSharedFlow<DroneMediaFile>(extraBufferCapacity = 32)
    override val mediaFiles: SharedFlow<DroneMediaFile> = _mediaFiles

    @Volatile private var started = false
    @Volatile private var registered = false
    @Volatile private var aircraft: Aircraft? = null
    /**
     * Connection session. Bumped whenever the link to an aircraft starts or ends, so callbacks from an older link (for
     * example one that arrives just after a switch to DJI Fly) are ignored instead of updating the screen (pack 02 test C03).
     */
    private val session = AtomicInteger(0)

    /**
     * What the gimbal said on one session. [commandedPitch] (the last tilt the app asked for) is shown only while the
     * gimbal has never [reported] an angle on this session (a known Mini 2 firmware gap); a real reported angle always wins.
     */
    private data class GimbalView(
        val session: Int,
        val reported: Boolean = false,
        val pitch: Double? = null,
        val relYaw: Double = 0.0,
        val commandedPitch: Double? = null,
        /** Gimbal roll as reported (survey log); null until the gimbal reports one. */
        val roll: Double? = null,
    )
    private val gimbal = AtomicReference(GimbalView(0))

    // ---- sensor check: what the compass, IMU, downward sensor and gimbal say, and DJI's diagnostics. Read only. ----
    private val _sensors = MutableStateFlow(SensorReadings())
    override val sensors: StateFlow<SensorReadings> = _sensors
    /** The latest state of each IMU by its index (DJI reports them one at a time). */
    private val imus = java.util.concurrent.ConcurrentHashMap<Int, IMUState>()
    private inline fun sensorsOf(s: Int, crossinline change: (SensorReadings) -> SensorReadings) =
        _sensors.update { if (s != session.get()) it else change(it) }
    @Volatile private var takeoffAtMs: Long = 0

    // ---- camera settings (DjiCamera, one per link) ----
    private val _camera = MutableStateFlow(CameraState())
    override val camera: StateFlow<CameraState> = _camera
    private val _histogram = MutableStateFlow<IntArray?>(null)
    override val histogram: StateFlow<IntArray?> = _histogram
    @Volatile private var cam: DjiCamera? = null
    @Volatile private var camOf: Camera? = null
    @Volatile private var camSession = -1

    /** Forgets the camera of an ended link: the panel then says no camera is linked. */
    private fun dropCamera() { cam = null; camOf = null; camSession = -1; _camera.value = CameraState(); _histogram.value = null }

    /** Starts reading the camera's settings on session [s], once per camera object and session. */
    private fun bindCamera(s: Int, c: Camera?, model: DroneModel) {
        if (c == null || (c === camOf && camSession == s)) return
        camOf = c; camSession = s
        val dc = DjiCamera(c, model,
            update = { f -> _camera.update { if (s != session.get()) it else f(it).copy(model = model, linked = true) } },
            state = { _camera.value },
            isLive = { s == session.get() },
            onHistogram = { h -> if (s == session.get()) _histogram.value = h })
        cam = dc
        runCatching { dc.attach() }.onFailure { Log.w(TAG, "camera attach", it) }
    }

    /** Starts a new connection session: older callbacks are ignored from now on and per-link gimbal values are cleared. */
    // above-level tilt: whether this gimbal supports DJI's pitch range extension, its limit, and whether this app has
    // switched the extension on for this link (only when the pilot tilts up past level, never on connect)
    @Volatile private var upLimitDeg = 0.0
    @Volatile private var upExtensionOn = false

    private fun newSession(): Int {
        val n = session.incrementAndGet()
        gimbal.set(GimbalView(n))
        _sensors.value = SensorReadings(); imus.clear()
        upLimitDeg = 0.0; upExtensionOn = false
        DjiSticks.detach()
        return n
    }

    /** Flight controller state older than this while connected means the shown state is no longer live. */
    private const val STALE_MS = 2_000L
    @Volatile private var lastStateAt = 0L
    /**
     * Marks the drone's state as not fresh (so flight buttons wait) when the flight controller has gone quiet. The next
     * state update makes it fresh again. Runs on the main thread while an aircraft is linked; stops by itself otherwise.
     */
    private val watchdog = object : Runnable {
        override fun run() {
            if (aircraft == null) return
            val s = session.get()
            DjiFlyZones.prune()
            if (SystemClock.elapsedRealtime() - lastStateAt > STALE_MS) {
                _telemetry.update { if (s != session.get() || !it.stateFresh) it else it.copy(stateFresh = false) }
            }
            main.postDelayed(this, 500)
        }
    }
    private fun startWatchdog() { main.post { main.removeCallbacks(watchdog); main.postDelayed(watchdog, 500) } }
    private fun stopWatchdog() { main.removeCallbacks(watchdog) }
    /** Where to start the DJI simulator when the drone has no GPS fix yet (the phone's position, set by the screen). */
    @Volatile var fallbackLocation: LatLon? = null
    @Volatile private var appContext: Context? = null

    // Switching to DJI Fly and back: see core Handoff. Only one app can hold the remote's USB link at a time.
    private val switch = Handoff { SystemClock.elapsedRealtime() }
    private val _handoff = MutableStateFlow<HandoffInfo?>(null)
    override val handoff: StateFlow<HandoffInfo?> = _handoff
    private val tick = object : Runnable {
        override fun run() { publishHandoff(); if (switch.state == LinkState.RECONNECTING) main.postDelayed(this, 1000) }
    }

    private fun publishHandoff() {
        _handoff.value = switch.message()?.let { HandoffInfo(it, switch.wasFlying, switch.waitingMs >= Handoff.SLOW_MS) }
    }

    /**
     * Lets go of the remote's USB link so DJI Fly can pick it up. Sends nothing to the drone: it keeps flying on the
     * remote's sticks, and the remote's own pause and return-home buttons keep working.
     */
    override fun leave() = main.post {
        // Same lock as bind(), so a bind() already under way either finishes before this (and its link is then dropped
        // here) or runs after it and sees HANDED_OFF. The session is bumped before the reset so late callbacks can't undo it.
        val flying = synchronized(this) {
            val t = _telemetry.value
            if (!registered || !switch.leave(t.connected, t.flying)) return@post
            aircraft = null
            newSession()
            _telemetry.value = Telemetry()
            dropCamera()
            DjiFlyZones.onLinkGone()
            t.flying
        }
        stopWatchdog()
        Log.i(TAG, "handing the remote off (flying=$flying)")
        runCatching { DJISDKManager.getInstance().stopConnectionToProduct() }.onFailure { Log.w(TAG, "stopConnectionToProduct", it) }
        runCatching { DJISDKManager.getInstance().closeAOAConnection() }.onFailure { Log.w(TAG, "closeAOAConnection", it) }
        _status.value = "The remote is free for DJI Fly."
        publishHandoff()
    }.let { }

    /** Asks for the remote's USB link again after a switch away. Sends nothing to the drone. */
    override fun back() = main.post {
        if (!registered || !switch.back()) return@post
        Log.i(TAG, "taking the remote back")
        _status.value = "Reconnecting to the remote…"
        publishHandoff()
        askForRemote()
        main.removeCallbacks(tick); main.postDelayed(tick, 1000)
    }.let { }

    // While on screen without a link, keep asking for the remote, so it is picked up as soon as DJI Fly lets go of it
    // (closing DJI Fly doesn't tell this app the remote is free; before this, only replugging the cable did). See core RemoteWatch.
    @Volatile private var onScreen = false
    private val watch = RemoteWatch { SystemClock.elapsedRealtime() }
    private val _remoteBusy = MutableStateFlow(false)
    override val remoteBusy: StateFlow<Boolean> = _remoteBusy
    /** Virtual sticks and the signal-loss setting (DjiSticks), used only by automated sticks after the pilot arms and starts a move. */
    override val sticks: StickLink get() = DjiSticks
    /** The flight controller of the drone linked now, for DjiSticks. */
    internal fun flightControllerNow(): FlightController? = aircraft?.flightController
    private fun linked(): Boolean = runCatching { DJISDKManager.getInstance().product != null }.getOrDefault(false)
    private fun usb(): UsbManager? = appContext?.getSystemService(Context.USB_SERVICE) as? UsbManager
    /** The plugged-in DJI remote, if any (Android lists it as a USB accessory). */
    private fun djiRemote(): UsbAccessory? = runCatching { usb()?.accessoryList?.firstOrNull { it.manufacturer.equals("DJI", ignoreCase = true) } }.getOrNull()
    private fun mayUse(a: UsbAccessory): Boolean = runCatching { usb()?.hasPermission(a) == true }.getOrDefault(false)

    // Android lets an app use the remote only after it was picked in the "Open with" prompt at plug-in, or after the app
    // asks and the pilot taps Allow. So when the remote was given to DJI Fly at plug-in, ask Android once ourselves: one tap
    // instead of replugging the cable. Asked once each time the app comes on screen (and again from the banner's button).
    private val _remoteNeedsPermission = MutableStateFlow(false)
    override val remoteNeedsPermission: StateFlow<Boolean> = _remoteNeedsPermission
    @Volatile private var permissionAskedAt = 0L
    private var hadPermission = false
    private fun askAndroidForRemote(a: UsbAccessory) {
        val ctx = appContext ?: return
        permissionAskedAt = SystemClock.elapsedRealtime()
        runCatching {
            // explicit (package set) and mutable, as Android requires for a USB permission answer
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(ctx, 0, Intent(USB_PERMISSION).setPackage(ctx.packageName), flags)
            usb()?.requestPermission(a, pi)
            Log.i(TAG, "asked Android to let this app use the remote")
        }.onFailure { Log.w(TAG, "USB permission request", it) }
    }
    override fun requestRemote() = main.post { djiRemote()?.let { if (mayUse(it)) askForRemote() else askAndroidForRemote(it) } }.let { }

    private val linkWatch = object : Runnable {
        override fun run() {
            if (!onScreen) return
            val linked = linked()
            val handedOff = switch.state == LinkState.HANDED_OFF
            val remote = djiRemote()
            val allowed = remote != null && mayUse(remote)
            if (registered && remote != null && !linked && !handedOff) {
                // first time this session, ask Android for the remote; once it says yes, connect straight away
                if (!allowed && permissionAskedAt == 0L) askAndroidForRemote(remote)
                if (allowed && !hadPermission) { Log.i(TAG, "Android allowed the remote: connecting"); askForRemote() }
            }
            hadPermission = allowed
            if (registered && watch.shouldAsk(true, linked, handedOff)) { Log.i(TAG, "no link yet: asking for the remote again"); askForRemote() }
            _remoteNeedsPermission.value = registered && remote != null && !allowed && !linked && !handedOff
            // "DJI Fly still has it" only once this app may use the remote: before that, the problem is Android's permission
            _remoteBusy.value = registered && watch.busy(true, linked, handedOff, allowed)
            main.postDelayed(this, 1000)
        }
    }

    /** The app came on screen or left it. Off screen it never asks for the remote. Sends nothing to the drone. */
    fun setOnScreen(on: Boolean) = main.post {
        onScreen = on
        main.removeCallbacks(linkWatch)
        watch.reset()
        // ask Android again on the next visit, but not straight after an answer (its prompt can briefly cover the app)
        if (on && SystemClock.elapsedRealtime() - permissionAskedAt > 30_000) permissionAskedAt = 0L
        hadPermission = false
        if (on) {
            // back() already asks after a switch; this covers coming back with no switch (DJI Fly opened the remote first)
            if (registered && switch.state == LinkState.HELD && !linked()) askForRemote()
            main.postDelayed(linkWatch, 1000)
        } else { _remoteBusy.value = false; _remoteNeedsPermission.value = false }
    }.let { }

    /** The same nudge DJI's sample apps give the SDK when the remote is plugged in. */
    private fun askForRemote() {
        runCatching { appContext?.sendBroadcast(Intent(DJISDKManager.USB_ACCESSORY_ATTACHED).setPackage(appContext?.packageName)) }
            .onFailure { Log.w(TAG, "accessory broadcast", it) }
        runCatching { DJISDKManager.getInstance().startConnectionToProduct() }.onFailure { Log.w(TAG, "startConnectionToProduct", it) }
    }

    fun start(context: Context) {
        if (started) return
        when {
            !DjiSupport.cpuSupported -> { _status.value = "This phone's processor can't run DJI's SDK. Demo mode still works."; return }
            !DjiSupport.loaded -> { _status.value = "DJI's SDK didn't load (${DjiSupport.loadError ?: "unknown reason"}). Demo mode still works."; return }
            !BuildConfig.DJI_KEY_SET -> { _status.value = "No DJI app key in this build, so it can't talk to the drone yet. See Menu › Settings › About."; return }
        }
        started = true
        appContext = context.applicationContext
        _status.value = "Checking the DJI app key (needs internet the first time)…"
        try {
            DJISDKManager.getInstance().registerApp(context.applicationContext, object : DJISDKManager.SDKManagerCallback {
                override fun onRegister(error: DJIError?) {
                    if (error == DJISDKError.REGISTRATION_SUCCESS) {
                        registered = true
                        DjiFlyZones.onRegistered()
                        _status.value = "Plug the remote into the phone and turn on the drone."
                        DJISDKManager.getInstance().startConnectionToProduct()
                    } else {
                        started = false
                        _status.value = "DJI didn't accept the app key: ${error?.description ?: "unknown error"}. Check internet, the key, and that it's registered for com.supremeverminlabs.dronesurvey."
                    }
                }
                override fun onProductDisconnect() { onDisconnected() }
                override fun onProductConnect(product: BaseProduct?) { bind(product) }
                override fun onProductChanged(product: BaseProduct?) { bind(product) }
                override fun onComponentChange(key: BaseProduct.ComponentKey?, old: BaseComponent?, new: BaseComponent?) {
                    // a component (camera, gimbal, battery) can arrive after the product: attach its callbacks now
                    if (new != null) bind(DJISDKManager.getInstance().product)
                    // the flight controller went away (drone off or out of range, remote still plugged in): nothing is live now
                    else if (key == BaseProduct.ComponentKey.FLIGHT_CONTROLLER) droneLost(DJISDKManager.getInstance().product)
                }
                override fun onInitProcess(event: DJISDKInitEvent?, total: Int) {}
                override fun onDatabaseDownloadProgress(current: Long, total: Long) {
                    if (total > 0 && current < total) _status.value = "Downloading DJI's fly-zone database: ${current * 100 / total}%"
                }
            })
        } catch (t: Throwable) {
            started = false
            Log.e(TAG, "registerApp failed", t)
            _status.value = "Couldn't start DJI's SDK: ${t.message}"
        }
    }

    /** Called when the remote is plugged in again (USB accessory intent). */
    fun reconnect() {
        // same as back(): show the reconnect message and start the 10 s guidance timer on this path too
        if (registered) main.post {
            if (switch.state == LinkState.HANDED_OFF) switch.back()
            askForRemote()
            publishHandoff()
            main.removeCallbacks(tick); main.postDelayed(tick, 1000)
        }
    }

    @Synchronized
    private fun onDisconnected() {
        aircraft = null
        newSession()
        DjiFlyZones.onLinkGone()
        _telemetry.value = Telemetry()
        dropCamera()
        stopWatchdog()
        // while handed to DJI Fly or reconnecting, the switch message says what's going on
        if (switch.state == LinkState.HELD) _status.value = if (registered) "Drone disconnected. Plug in the remote and turn on the drone." else _status.value
    }

    private fun modelOf(m: Model?): DroneModel = DroneModel.fromDji(m?.name)

    /**
     * The drone dropped while the remote (or the product object) may still be there. Clears every live value, so nothing
     * frozen is shown as live, and keeps the "waiting for the drone" status. Ignored while the remote is handed to DJI Fly.
     */
    @Synchronized
    private fun droneLost(product: BaseProduct?) {
        if (switch.state == LinkState.HANDED_OFF) return
        if (aircraft != null || _telemetry.value.connected) {
            aircraft = null
            newSession()
            _telemetry.value = Telemetry()
            dropCamera()
            DjiFlyZones.onLinkGone()
            stopWatchdog()
        }
        if (product != null) _status.value = "Remote connected. Waiting for the drone…"
    }

    @Synchronized
    private fun bind(product: BaseProduct?) {
        // A late callback after leave() must not take the remote back while the app is in the background.
        // back() moves the state to RECONNECTING first, so a real return still binds.
        if (switch.state == LinkState.HANDED_OFF) return
        val ac = product as? Aircraft
        if (ac == null || !ac.isConnected) { droneLost(product); return }
        val newLink = ac !== aircraft
        if (newLink) newSession()
        aircraft = ac
        val s = session.get()
        if (newLink) { lastStateAt = SystemClock.elapsedRealtime(); startWatchdog(); DjiFlyZones.onNewLink(modelOf(ac.model)) }
        main.post {
            if (s == session.get() && switch.state == LinkState.RECONNECTING) { switch.connected(); publishHandoff(); Log.i(TAG, "remote taken back") }
        }
        val model = modelOf(ac.model)
        _status.value = when (model) {
            DroneModel.OTHER -> "Connected to ${ac.model?.displayName ?: "a DJI aircraft"}. This app knows the Mini 2, Mini SE, Mavic Air 2, Air 2S, Mavic 2 and Phantom 4 Pro V2; the camera view on the map may be off."
            else -> "Connected to ${model.label}."
        }
        // linked, but the drone's state stays unknown (stateFresh false, no flight commands) until the flight controller reports
        _telemetry.update {
            if (s != session.get()) it
            else if (it.connected && !newLink) it.copy(model = model, modelName = ac.model?.displayName)
            else Telemetry(connected = true, model = model, modelName = ac.model?.displayName)
        }

        // Every callback checks its session inside the update, so one from an older link can't overwrite a newer reset.
        ac.flightController?.setStateCallback(FlightControllerState.Callback { st -> onFlightState(s, st, ac.flightController) })
        DjiSticks.attach(ac, s)
        // AirSense (ADS-B receiver): the Mavic Air 2 and Air 2S have one, the others don't. Only listens; whether this SDK passes
        // their reports to apps is unconfirmed, so no report shows as "none yet", never as "clear".
        if (com.dronesurvey.core.DroneSpecs.of(model)?.airSense == true) runCatching {
            ac.flightController?.setASBInformationCallback { info ->
                val planes = info.airplaneStates.orEmpty().map { a ->
                    com.dronesurvey.core.AirSensePlane(a.code, airSenseLevel(a.warningLevel), a.relativeDirection?.name?.takeIf { it != "UNKNOWN" },
                        a.distance.takeIf { it > 0 }, a.heading)
                }
                val report = com.dronesurvey.core.AirSense(airSenseLevel(info.warningLevel), planes, System.currentTimeMillis())
                _telemetry.update { if (s != session.get()) it else it.copy(airSense = report) }
            }
        }.onFailure { Log.w(TAG, "AirSense callback", it) }
        // Obstacle readings for the 3D sensor view (front and back on the Mavic Air 2, Air 2S and Mavic 2). Only listens: DJI's own braking and avoidance
        // settings are never read back or changed here. PerceptionInformation (1-degree distances) is preferred; the older
        // per-sensor sectors fill in only while it is silent. Whether the Air 2 sends either to this app is unconfirmed (FLIGHT_TESTS.md O1-O2).
        if (com.dronesurvey.core.Obstacles.sensors(model).any { it.dir != com.dronesurvey.core.SensorDir.DOWN }) runCatching {
            val fa = ac.flightController?.flightAssistant
            fa?.setVisualPerceptionInformationCallback(object : CommonCallbacks.CompletionCallbackWith<dji.common.flightcontroller.flightassistant.PerceptionInformation> {
                override fun onSuccess(p: dji.common.flightcontroller.flightassistant.PerceptionInformation?) {
                    val scan = com.dronesurvey.core.Obstacles.fromPerception(p?.distances, p?.angleInterval ?: 0f, System.currentTimeMillis(), model) ?: return
                    _telemetry.update { if (s != session.get()) it else it.copy(obstacles = scan) }
                }
                override fun onFailure(e: DJIError?) { Log.i(TAG, "perception information: ${e?.description}") }
            })
            fa?.setVisionDetectionStateUpdatedCallback { v ->
                val sensor = com.dronesurvey.core.Obstacles.sensors(model).firstOrNull {
                    it.dir == when (v?.position) {
                        dji.common.flightcontroller.VisionSensorPosition.NOSE -> com.dronesurvey.core.SensorDir.FRONT
                        dji.common.flightcontroller.VisionSensorPosition.TAIL -> com.dronesurvey.core.SensorDir.BACK
                        else -> null
                    }
                } ?: return@setVisionDetectionStateUpdatedCallback
                val sectors = v.detectionSectors.orEmpty().map { d -> d?.obstacleDistanceInMeters?.toDouble()?.takeIf { m -> m.isFinite() } }
                val now = System.currentTimeMillis()
                _telemetry.update {
                    val o = it.obstacles
                    if (s != session.get() || (o?.source == com.dronesurvey.core.ObstacleSource.PERCEPTION && now - o.atMs < 1_000)) it
                    else it.copy(obstacles = com.dronesurvey.core.Obstacles.fromSectors(o, sensor, sectors, now))
                }
            }
        }.onFailure { Log.w(TAG, "obstacle callbacks", it) }
        // the Airdata track also wants pack voltage, current and temperature (with the battery state) and cell voltages (only on
        // request: asked at most every 5 s, and not again on this link once the drone refuses; unconfirmed on the Mini 2 and Air 2)
        val bat = ac.battery
        var cellsAskedMs = 0L
        var cellsRefused = false
        bat?.setStateCallback { b ->
            _telemetry.update { if (s != session.get()) it else it.copy(batteryPct = b.chargeRemainingInPercent,
                // DJI gives 0 for figures a battery doesn't report, so 0 is "not reported"
                batteryCycles = b.numberOfDischarges.takeIf { v -> v > 0 }, batteryLifePct = b.lifetimeRemaining.takeIf { v -> v > 0 },
                batteryCapacityMah = b.fullChargeCapacity.takeIf { v -> v > 0 },
                batteryVoltageMv = b.voltage.takeIf { v -> v > 0 }, batteryCurrentMa = b.current,
                batteryTempC = b.temperature.toDouble().takeIf { t -> t.isFinite() }) }
            // the SDK's own copy of the version, which can come after the link: looked at again until it is there, never asked of the drone
            if (_telemetry.value.firmware == null) runCatching { ac.firmwarePackageVersion?.trim()?.takeIf { v -> v.isNotEmpty() } }.getOrNull()?.let { fw ->
                _telemetry.update { if (s != session.get()) it else it.copy(firmware = fw) }
            }
            val now = SystemClock.elapsedRealtime()
            if (!cellsRefused && now - cellsAskedMs >= 5_000) {
                cellsAskedMs = now
                bat.getCellVoltages(object : CommonCallbacks.CompletionCallbackWith<Array<Int?>> {
                    override fun onSuccess(v: Array<Int?>?) {
                        val cells = v?.filterNotNull()?.filter { it > 0 }?.takeIf { it.isNotEmpty() } ?: return
                        _telemetry.update { if (s != session.get()) it else it.copy(batteryCellsMv = cells) }
                    }
                    override fun onFailure(e: DJIError?) { cellsRefused = true; Log.i(TAG, "cell voltages not available: ${e?.description}") }
                })
            }
        }
        runCatching {
            ac.battery?.getSerialNumber(object : CommonCallbacks.CompletionCallbackWith<String> {
                override fun onSuccess(serial: String?) = _telemetry.update { if (s != session.get()) it else it.copy(batterySerial = serial?.takeIf { v -> v.isNotBlank() }) }
                override fun onFailure(e: DJIError?) { Log.w(TAG, "battery serial number: ${e?.description}") }
            })
        }.onFailure { Log.w(TAG, "battery serial number", it) }
        // can this gimbal tilt above level? Read from the gimbal's own capability list; sends nothing to the drone
        upLimitDeg = runCatching {
            val ext = ac.gimbal?.capabilities?.get(dji.common.gimbal.CapabilityKey.PITCH_RANGE_EXTENSION)?.isSupported == true
            GimbalLimits.upLimit(model, ext)
        }.getOrDefault(0.0)
        ac.gimbal?.setStateCallback { g ->
            val att = g.attitudeInDegrees ?: return@setStateCallback
            val pitch = att.pitch.toDouble()
            val relYaw = g.yawRelativeToAircraftHeading.toDouble()
            val roll = att.roll.toDouble().takeIf { it.isFinite() }
            gimbal.updateAndGet { v -> if (v.session != s) v else v.copy(reported = true, pitch = pitch, relYaw = relYaw, roll = roll) }
            sensorsOf(s) { it.copy(gimbalPitchAtStop = g.isPitchAtStop, gimbalRollAtStop = g.isRollAtStop, gimbalYawAtStop = g.isYawAtStop,
                gimbalOverloaded = g.isMotorOverloaded, gimbalCalibrating = g.isCalibrating, gimbalCalibrationPct = g.calibrationProgress.takeIf { g.isCalibrating },
                gimbalCalibrationOk = if (g.isCalibrating) null else g.isCalibrationSuccessful.takeIf { v -> v } ?: it.gimbalCalibrationOk,
                gimbalRollFineTuneDeg = g.rollFineTuneInDegrees.toDouble().takeIf { v -> v.isFinite() }) }
        }
        bindSensors(s, ac)
        ac.airLink?.let { link ->
            runCatching { link.setUplinkSignalQualityCallback { q -> _telemetry.update { if (s != session.get()) it else it.copy(uplinkPct = q) } } }
            runCatching { link.setDownlinkSignalQualityCallback { q -> _telemetry.update { if (s != session.get()) it else it.copy(downlinkPct = q) } } }
            // OcuSync's own figures for the flight track (signal against the planner's estimate). Listen-only, plus one read of
            // band and channel now; nothing is set. Nothing else in the app sets these callbacks.
            runCatching { if (link.isOcuSyncLinkSupported) link.ocuSyncLink?.let { o -> bindOcuSync(s, o) } }.onFailure { Log.w(TAG, "OcuSync link", it) }
        }
        bindCamera(s, ac.camera, model)
        ac.camera?.setSystemStateCallback { st ->
            val video = st.flatMode?.let { it == SettingsDefinitions.FlatCameraMode.VIDEO_NORMAL || it.name.startsWith("VIDEO") || it == SettingsDefinitions.FlatCameraMode.SLOW_MOTION }
                ?: (st.mode == SettingsDefinitions.CameraMode.RECORD_VIDEO)
            _telemetry.update {
                if (s != session.get()) it
                else it.copy(recording = st.isRecording, recordingSec = st.currentVideoRecordingTimeInSeconds, cameraMode = if (video) CameraMode.VIDEO else CameraMode.PHOTO,
                    shootingTimed = st.isShootingIntervalPhoto)
            }
            if (s == session.get()) cam?.onFlatMode(st.flatMode?.name)
        }
        // the drone's own name for each new photo or video file, for the survey log. Only listens; sends nothing to the drone.
        // Nothing else in the app sets this callback.
        runCatching {
            ac.camera?.setMediaFileCallback(MediaFile.Callback { f ->
                if (f != null && s == session.get()) _mediaFiles.tryEmit(DroneMediaFile(f.fileName ?: "", f.index, SurveyRecords.fileKind(f.mediaType?.name)))
            })
        }.onFailure { Log.w(TAG, "media file callback", it) }
    }

    /**
     * Listens to the compass, the IMUs and DJI's diagnostics for the sensor check. Only listens; nothing is sent. Each
     * listener is set inside runCatching, so a drone (or firmware) without one still links.
     */
    private fun bindSensors(s: Int, ac: Aircraft) {
        val fc = ac.flightController
        runCatching {
            fc?.compass?.setCompassStateCallback { st ->
                val subs = st?.subCompassStates?.filterNotNull().orEmpty()
                val names = (subs.ifEmpty { listOfNotNull(st) }).mapNotNull { it.sensorState?.name }
                sensorsOf(s) { it.copy(compass = names) }
            }
        }.onFailure { Log.w(TAG, "compass state callback", it) }
        runCatching { fc?.compass?.setCalibrationStateCallback { c -> sensorsOf(s) { it.copy(compassCalibration = c?.name) } } }
            .onFailure { Log.w(TAG, "compass calibration callback", it) }
        runCatching {
            fc?.setIMUStateCallback { st ->
                if (st == null) return@setIMUStateCallback
                val subs = st.subIMUState?.filterNotNull().orEmpty()
                if (subs.isNotEmpty()) { imus.clear(); subs.forEach { imus[it.index] = it } } else imus[st.index] = st
                val all = imus.values.toList()
                val hint = all.firstNotNullOfOrNull { it.multipleOrientationCalibrationHint }
                sensorsOf(s) { r -> r.copy(gyro = all.mapNotNull { it.gyroscopeState?.name }, accel = all.mapNotNull { it.accelerometerState?.name },
                    imuCalibration = all.firstOrNull { it.calibrationState == dji.common.flightcontroller.imu.CalibrationState.CALIBRATING }?.calibrationState?.name
                        ?: all.firstNotNullOfOrNull { it.calibrationState?.name },
                    imuCalibrationPct = all.firstOrNull { it.calibrationState == dji.common.flightcontroller.imu.CalibrationState.CALIBRATING }?.calibrationProgress,
                    imuSidesLeft = hint?.orientationsToCalibrate?.map { it.name }) }
            }
        }.onFailure { Log.w(TAG, "IMU state callback", it) }
        runCatching {
            ac.setDiagnosticsInformationCallback { list ->
                val d = list.orEmpty().filterNotNull().map { com.dronesurvey.core.DjiDiagnostic(it.type?.name ?: "OTHER", it.code, it.reason.orEmpty(), it.solution.orEmpty()) }
                sensorsOf(s) { it.copy(diagnostics = d) }
            }
        }.onFailure { Log.w(TAG, "diagnostics callback", it) }
    }

    private fun bindOcuSync(s: Int, o: dji.sdk.airlink.OcuSyncLink) {
        fun link(f: (com.dronesurvey.core.LinkInfo) -> com.dronesurvey.core.LinkInfo) =
            _telemetry.update { if (s != session.get()) it else it.copy(link = f(it.link ?: com.dronesurvey.core.LinkInfo())) }
        o.setVideoDataRateCallback { mbps -> link { it.copy(videoMbps = mbps.toDouble().takeIf { v -> v.isFinite() && v >= 0 }) } }
        o.setChannelInterferenceCallback { list ->
            val (top, mhz, floor) = com.dronesurvey.core.LinkInfo.interference(
                list.orEmpty().map { Triple(it.frequencyFrom.toDouble(), it.frequencyTo.toDouble(), it.rssi.toInt()) })
            link { it.copy(interferenceDbm = top, interferenceMhz = mhz, noiseFloorDbm = floor) }
        }
        o.setWarningMessagesCallback { w -> link { it.copy(warnings = w.orEmpty().map { m -> m.name }) } }
        o.getFrequencyBand(object : CommonCallbacks.CompletionCallbackWith<dji.common.airlink.OcuSyncFrequencyBand> {
            override fun onSuccess(b: dji.common.airlink.OcuSyncFrequencyBand?) = link { it.copy(band = bandName(b)) }
            override fun onFailure(e: DJIError?) { Log.i(TAG, "link band not available: ${e?.description}") }
        })
        o.getChannelNumber(object : CommonCallbacks.CompletionCallbackWith<Int> {
            override fun onSuccess(c: Int?) = link { it.copy(channel = c) }
            override fun onFailure(e: DJIError?) { Log.i(TAG, "link channel not available: ${e?.description}") }
        })
    }

    private fun bandName(b: dji.common.airlink.OcuSyncFrequencyBand?): String? = when (b) {
        dji.common.airlink.OcuSyncFrequencyBand.FREQUENCY_BAND_2_DOT_4_GHZ -> "2.4 GHz"
        dji.common.airlink.OcuSyncFrequencyBand.FREQUENCY_BAND_5_DOT_8_GHZ -> "5.8 GHz"
        dji.common.airlink.OcuSyncFrequencyBand.FREQUENCY_BAND_5_DOT_7_GHZ -> "5.7 GHz"
        dji.common.airlink.OcuSyncFrequencyBand.FREQUENCY_BAND_DUAL -> "Dual"
        dji.common.airlink.OcuSyncFrequencyBand.FREQUENCY_BAND_840M_1_DOT_4_GHZ -> "840 MHz / 1.4 GHz"
        else -> null
    }

    /** DJI's smart return-home state, read from the flight controller's state (nothing is sent). */
    private fun smartRth(s: FlightControllerState): com.dronesurvey.core.SmartRth = runCatching {
        com.dronesurvey.core.SmartRth.valueOf(s.goHomeAssessment?.smartRTHState?.name ?: "UNKNOWN")
    }.getOrDefault(com.dronesurvey.core.SmartRth.UNKNOWN)

    private fun airSenseLevel(l: dji.common.flightcontroller.adsb.AirSenseWarningLevel?): Int? = l?.name?.removePrefix("LEVEL_")?.toIntOrNull()

    private fun gpsLevel(l: GPSSignalLevel?): Int? = when (l) {
        null -> null
        // NONE is DJI's "no GPS signal": level 0, so it warns like (and louder than) a weak signal, never as "not read"
        GPSSignalLevel.NONE -> 0
        else -> l.name.removePrefix("LEVEL_").toIntOrNull()?.coerceAtMost(5)
    }

    private fun onFlightState(session0: Int, s: FlightControllerState, fc: FlightController?) {
        if (session0 != session.get()) return
        lastStateAt = SystemClock.elapsedRealtime()
        DjiSticks.heartbeat(session0)
        val loc = s.aircraftLocation
        val pos = loc?.let { LatLon(it.latitude, it.longitude) }?.takeIf { it.valid }
        val home = s.homeLocation?.let { LatLon(it.latitude, it.longitude) }?.takeIf { it.valid }
        val yaw = s.attitude?.yaw
        val now = System.currentTimeMillis()
        if (s.isFlying && takeoffAtMs == 0L) takeoffAtMs = now
        if (!s.isFlying && !s.areMotorsOn()) takeoffAtMs = 0L
        val g = gimbal.get().takeIf { it.session == session0 } ?: GimbalView(session0)
        // The commanded tilt stands in only while the gimbal has never reported an angle on this link (Mini 2 firmware gap)
        val pitch = if (g.reported) g.pitch else g.commandedPitch
        val relYaw = g.relYaw
        val mode = s.flightMode
        sensorsOf(session0) { r -> r.copy(imuPreheating = s.isIMUPreheating, ultrasonicError = s.doesUltrasonicHaveError(),
            ultrasonicHeightM = s.ultrasonicHeightInMeters.toDouble().takeIf { s.isUltrasonicBeingUsed && it.isFinite() && it >= 0 },
            compassError = runCatching { fc?.compass?.hasError() }.getOrNull()) }
        _telemetry.update {
            if (session0 != session.get()) it
            else it.copy(
                connected = true,
                stateFresh = true,
                position = pos,
                heightM = loc?.altitude?.toDouble()?.takeIf { a -> a.isFinite() },
                home = home,
                homeSet = s.isHomeLocationSet,
                aircraftYawDeg = yaw,
                aircraftPitchDeg = s.attitude?.pitch?.takeIf { a -> a.isFinite() },
                aircraftRollDeg = s.attitude?.roll?.takeIf { a -> a.isFinite() },
                velN = s.velocityX.toDouble(), velE = s.velocityY.toDouble(), velD = s.velocityZ.toDouble(),
                flying = s.isFlying,
                motorsOn = s.areMotorsOn(),
                gpsLevel = gpsLevel(s.gpsSignalLevel),
                satellites = s.satelliteCount,
                batteryLow = s.isLowerThanBatteryWarningThreshold,
                batteryCritical = s.isLowerThanSeriousBatteryWarningThreshold,
                // DJI's low-battery return home countdown: read only (the app never confirms or cancels it itself)
                smartRth = smartRth(s),
                smartRthCountdownSec = runCatching { s.goHomeAssessment?.smartRTHCountdown }.getOrNull()?.takeIf { smartRth(s) == com.dronesurvey.core.SmartRth.COUNTING_DOWN },
                rthBatteryNeededPct = runCatching { s.goHomeAssessment?.batteryPercentageNeededToGoHome }.getOrNull()?.takeIf { it in 1..100 },
                gimbalPitchDeg = pitch,
                gimbalUpLimitDeg = upLimitDeg,
                gimbalPitchReported = g.reported && g.pitch != null,
                gimbalYawDeg = yaw?.let { y -> y + relYaw },
                gimbalRollDeg = if (g.reported) g.roll else null,
                flightMode = s.flightModeString,
                goingHome = s.isGoingHome,
                landing = mode == FlightMode.AUTO_LANDING || mode == FlightMode.ATTI_LANDING || mode == FlightMode.CONFIRM_LANDING || mode == FlightMode.MOTOR_STOP_LANDING,
                landingConfirmationNeeded = s.isLandingConfirmationNeeded,
                simulatorActive = runCatching { fc?.simulator?.isSimulatorActive == true }.getOrDefault(false),
                flightTimeSec = if (takeoffAtMs > 0) ((now - takeoffAtMs) / 1000).toInt() else 0,
                windWarning = windLevel(s),
                flightTimeLeftSec = runCatching { s.goHomeAssessment?.remainingFlightTime?.takeIf { v -> v > 0 } }.getOrNull(),
                timestampMs = now,
                // the downward time-of-flight sensor (DJI's "ultrasonic"): a height only while the drone says it is using it, and its
                // state kept apart so "not in use" or "error" never reads as "nothing below". Only read; no sensor setting is changed.
                downTofM = runCatching { s.ultrasonicHeightInMeters.toDouble().takeIf { h -> s.isUltrasonicBeingUsed && !s.doesUltrasonicHaveError() && h.isFinite() && h > 0 } }.getOrNull(),
                downTof = runCatching {
                    when {
                        !s.isUltrasonicBeingUsed -> com.dronesurvey.core.DownTof.NOT_IN_USE
                        s.doesUltrasonicHaveError() -> com.dronesurvey.core.DownTof.ERROR
                        else -> com.dronesurvey.core.DownTof.IN_USE
                    }
                }.getOrNull(),
                downTofAtMs = now,
                estimatedHomeSec = runCatching { s.goHomeAssessment?.timeNeededToGoHome }.getOrNull()
                    ?.takeIf { s.isFlying && s.isHomeLocationSet && it in 1..3600 },
            )
        }
    }

    /** DJI's wind warning as 0 (none), 1 (strong), 2 (very strong), or null when the drone doesn't say. */
    private fun windLevel(s: FlightControllerState): Int? = runCatching {
        when (s.flightWindWarning) {
            dji.common.flightcontroller.FlightWindWarning.LEVEL_0 -> 0
            dji.common.flightcontroller.FlightWindWarning.LEVEL_1 -> 1
            dji.common.flightcontroller.FlightWindWarning.LEVEL_2 -> 2
            else -> null
        }
    }.getOrNull()

    /** Command result on the main thread. A result from an older link is reported as such, never as a fresh success. */
    private fun cb(done: Done): CommonCallbacks.CompletionCallback<DJIError> {
        val s = session.get()
        return CommonCallbacks.CompletionCallback { e ->
            main.post { if (s != session.get()) done("The link changed before the drone answered. Check the drone before trying again.") else done(e?.description) }
        }
    }

    private const val NO_ANSWER_MS = 10_000L
    private const val NO_ANSWER = "No answer from the drone. Check it before trying again."

    /**
     * Wraps a flight command's callback so it is called exactly once: with the drone's answer, or with [NO_ANSWER] if the
     * drone hasn't answered within [NO_ANSWER_MS]. A real answer that comes after the timeout is ignored, so the screen
     * never sits on "Sending…" and never shows a late result as new.
     */
    private fun answerOnce(done: Done): Done {
        val answered = AtomicBoolean(false)
        val timeout = Runnable { if (answered.compareAndSet(false, true)) done(NO_ANSWER) }
        main.postDelayed(timeout, NO_ANSWER_MS)
        return { e -> main.removeCallbacks(timeout); if (answered.compareAndSet(false, true)) done(e) }
    }

    override fun perform(action: FlightAction, done: Done) {
        val check = FlightSafety.check(action, _telemetry.value)
        if (!check.allowed) { done(check.reason); return }
        val fc = aircraft?.flightController ?: run { done("No flight controller connected."); return }
        val reply = answerOnce(done)
        try {
            when (action) {
                FlightAction.TAKEOFF -> fc.startTakeoff(cb(reply))
                FlightAction.LAND -> fc.startLanding(cb(reply))
                FlightAction.CONFIRM_LANDING -> fc.confirmLanding(cb(reply))
                FlightAction.CANCEL_LANDING -> fc.cancelLanding(cb(reply))
                FlightAction.RETURN_HOME -> fc.startGoHome(cb(reply))
                FlightAction.CANCEL_RETURN_HOME -> fc.cancelGoHome(cb(reply))
                FlightAction.START_SIMULATOR -> {
                    val t = _telemetry.value
                    val at = t.position ?: t.home ?: fallbackLocation ?: run { reply("No position to start the simulator at. Allow location for this app first."); return }
                    // fly-zone limits stay ON in the simulator too: this app never switches them off
                    fc.simulator?.start(InitializationData.createInstance(LocationCoordinate2D(at.lat, at.lon), 10, 12), cb(reply)) ?: reply("This drone has no simulator.")
                }
                FlightAction.STOP_SIMULATOR -> fc.simulator?.stop(cb(reply)) ?: reply("This drone has no simulator.")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "action $action failed", t)
            reply(t.message ?: t.javaClass.simpleName)
        }
    }

    // ---- fly zones: see DjiFlyZones ----
    override val flyZones: StateFlow<FlyZoneView> get() = DjiFlyZones.view
    override fun refreshZones(at: LatLon) { if (registered) DjiFlyZones.refresh(at) }
    override fun unlockZone(zoneId: Int, done: Done) = DjiFlyZones.unlock(zoneId, done)
    override fun signIn(activity: Activity, done: Done) { if (registered) DjiFlyZones.signIn(activity, done) else done("DJI hasn't accepted the app key yet, so its sign-in isn't available.") }
    override fun signOut(done: Done) = DjiFlyZones.signOut(done)
    override fun loadCustomUnlocks(done: Done) = DjiFlyZones.loadCustom(done)
    override fun setCustomUnlock(id: Int, on: Boolean, done: Done) = DjiFlyZones.setCustom(id, on, done)

    private fun camera(): Camera? = aircraft?.camera

    /** One DJI call with a completion callback, waited for: null when it went through, else the drone's reason. */
    private suspend fun djiCall(ms: Long = 15_000, call: (CommonCallbacks.CompletionCallback<DJIError>) -> Unit): String? {
        val r = kotlinx.coroutines.withTimeoutOrNull(ms) {
            kotlinx.coroutines.suspendCancellableCoroutine<String> { k ->
                call(CommonCallbacks.CompletionCallback<DJIError> { e -> if (k.isActive) k.resumeWith(Result.success(e?.description ?: "")) })
            }
        }
        return when (r) { null -> NO_ANSWER; "" -> null; else -> r }
    }

    @Volatile private var readingPreviews = false

    // ---------------- live stream (DJI's LiveStreamManager: RTMP out from the phone, the drone isn't told anything) ----------------

    private val _liveStream = MutableStateFlow(com.dronesurvey.core.LiveStreamState())
    override val liveStream: StateFlow<com.dronesurvey.core.LiveStreamState> = _liveStream
    @Volatile private var streamWatch: kotlinx.coroutines.Job? = null

    override fun startLiveStream(url: String, done: Done) {
        if (!linked() || !hasLiveVideo) { done("Connect the drone first: the stream sends its live video."); return }
        val lsm = runCatching { DJISDKManager.getInstance().liveStreamManager }.getOrNull() ?: run { done("This SDK has no live streaming."); return }
        val shown = com.dronesurvey.core.LiveStream.shown(url)
        // startStream blocks while it connects to the server
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val result = runCatching {
                if (lsm.isStreaming) lsm.stopStream()
                lsm.setAudioMuted(true)   // the phone's microphone stays out of it
                lsm.setLiveUrl(url.trim())
                lsm.startStream()
            }
            val code = result.getOrNull()
            val error = when {
                result.isFailure -> "Live streaming couldn't start (${result.exceptionOrNull()?.javaClass?.simpleName})."
                code != 0 -> "The stream didn't start (DJI code $code). Check the address and stream key, and the phone's internet."
                else -> null
            }
            _liveStream.value = if (error == null) com.dronesurvey.core.LiveStreamState(streaming = true, to = shown)
                else com.dronesurvey.core.LiveStreamState(problem = error)
            if (error == null) watchStream(lsm, shown)
            main.post { done(error) }
        }
    }

    private fun watchStream(lsm: dji.sdk.sdkmanager.LiveStreamManager, shown: String) {
        streamWatch?.cancel()
        streamWatch = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            while (true) {
                kotlinx.coroutines.delay(2_000)
                val on = runCatching { lsm.isStreaming }.getOrDefault(false)
                if (!on) { _liveStream.value = com.dronesurvey.core.LiveStreamState(problem = "The stream stopped (the server or the phone's internet dropped it)."); return@launch }
                _liveStream.value = com.dronesurvey.core.LiveStreamState(true, shown,
                    runCatching { lsm.liveVideoBitRate.toDouble() }.getOrNull(), runCatching { lsm.liveVideoFps.toDouble() }.getOrNull())
            }
        }
    }

    override fun stopLiveStream() {
        streamWatch?.cancel(); streamWatch = null
        runCatching { DJISDKManager.getInstance().liveStreamManager?.stopStream() }.onFailure { Log.w(TAG, "stopStream", it) }
        _liveStream.value = com.dronesurvey.core.LiveStreamState()
    }

    override fun fetchPhotoPreviews(names: List<String>, onPreview: (name: String, sharpness: Double?) -> Unit, done: Done) {
        val t = _telemetry.value
        if (t.flying || t.motorsOn) { done("Land first: the drone shows its photos to the app only on the ground."); return }
        if (t.recording) { done("Stop recording first."); return }
        val cam = camera() ?: run { done("No camera connected."); return }
        val mm = cam.mediaManager ?: run { done("This drone's camera can't show its photos to the app."); return }
        if (readingPreviews) { done("Already reading the photos."); return }
        readingPreviews = true
        val s = session.get()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val flat = cam.isFlatCameraModeSupported
            var error: String? = null
            try {
                error = if (flat) djiCall { cam.enterPlayback(it) } else djiCall { cam.setMode(SettingsDefinitions.CameraMode.MEDIA_DOWNLOAD, it) }
                if (error == null) {
                    // the card first, then the Mavic Air 2's own storage; a drone without one just answers with an error
                    val files = ArrayList<MediaFile>()
                    val sdError = djiCall(30_000) { mm.refreshFileListOfStorageLocation(SettingsDefinitions.StorageLocation.SDCARD, it) }
                    if (sdError == null) mm.sdCardFileListSnapshot?.let { files += it }
                    if (djiCall(10_000) { mm.refreshFileListOfStorageLocation(SettingsDefinitions.StorageLocation.INTERNAL_STORAGE, it) } == null)
                        mm.internalStorageFileListSnapshot?.let { files += it }
                    if (files.isEmpty()) error = sdError ?: "The drone listed no photos."
                    else for (name in names) {
                        if (s != session.get()) { error = "The link changed while reading the photos."; break }
                        val f = files.firstOrNull { it.fileName.equals(SurveyRecords.baseName(name), ignoreCase = true) }
                        val score = if (f == null) null else runCatching {
                            if (djiCall(20_000) { f.fetchPreview(it) } != null) null
                            // kept for Full survey mode's repeat-a-photo guide (data/PhotoPreviews)
                            else f.preview?.let { com.dronesurvey.app.data.PhotoPreviews.save(f.fileName, it); sharpnessOf(it) }.also { f.resetPreview(null) }
                        }.getOrNull()
                        main.post { onPreview(name, score) }
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "photo previews", e)
                error = e.message ?: e.javaClass.simpleName
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    val back = if (flat) djiCall { cam.exitPlayback(it) } else djiCall { cam.setMode(SettingsDefinitions.CameraMode.SHOOT_PHOTO, it) }
                    if (back != null && error == null) error = "Read the photos, but the camera didn't go back to shooting ($back). Check it before flying."
                }
                readingPreviews = false
                val e = error
                main.post { done(e) }
            }
        }
    }

    /** Switches the camera to photo or video, using the newer "flat" modes on drones that have them (Mini 2, Mavic Air 2). */
    private fun ensureMode(cam: Camera, mode: CameraMode, then: Done) {
        if (_telemetry.value.cameraMode == mode) { then(null); return }
        if (cam.isFlatCameraModeSupported) {
            // the photo or video mode picked in the camera settings panel, else Single / Normal
            val chosen = _camera.value[if (mode == CameraMode.PHOTO) CamKey.PHOTO_MODE else CamKey.VIDEO_MODE]
                ?.let { n -> runCatching { SettingsDefinitions.FlatCameraMode.valueOf(n) }.getOrNull() }
            cam.setFlatMode(chosen ?: if (mode == CameraMode.PHOTO) SettingsDefinitions.FlatCameraMode.PHOTO_SINGLE else SettingsDefinitions.FlatCameraMode.VIDEO_NORMAL, cb(then))
        } else {
            cam.setMode(if (mode == CameraMode.PHOTO) SettingsDefinitions.CameraMode.SHOOT_PHOTO else SettingsDefinitions.CameraMode.RECORD_VIDEO, cb(then))
        }
    }

    override fun setCameraMode(mode: CameraMode, done: Done) {
        val cam = camera() ?: run { done("No camera connected."); return }
        runCatching { ensureMode(cam, mode) { e -> if (e == null) _telemetry.update { it.copy(cameraMode = mode) }; done(e) } }.onFailure { done(it.message) }
    }

    override fun shootPhoto(done: Done) {
        val cam = camera() ?: run { done("No camera connected."); return }
        runCatching {
            ensureMode(cam, CameraMode.PHOTO) { e ->
                if (e != null) done(e)
                else main.postDelayed({ runCatching { cam.startShootPhoto(cb(done)) }.onFailure { done(it.message) } }, 300)
            }
        }.onFailure { done(it.message) }
    }

    override fun stopShootPhoto(done: Done) {
        val cam = camera() ?: run { done("No camera connected."); return }
        runCatching { cam.stopShootPhoto(cb(done)) }.onFailure { done(it.message) }
    }

    override fun setCameraSetting(key: CamKey, value: String, done: Done) {
        val dc = cam ?: run { done("No camera connected."); return }
        val now = _camera.value
        com.dronesurvey.core.CameraBook.check(now, key, value, _telemetry.value.recording)?.let { done(it); return }
        if (key == CamKey.ZOOM) dc.setZoom(value, _telemetry.value.recording, done) else dc.set(key, value, now, done)
    }

    override fun refreshCamera() { cam?.readAll() }

    override fun setRecording(on: Boolean, done: Done) {
        val cam = camera() ?: run { done("No camera connected."); return }
        runCatching {
            if (!on) cam.stopRecordVideo(cb(done))
            else ensureMode(cam, CameraMode.VIDEO) { e ->
                if (e != null) done(e) else main.postDelayed({ runCatching { cam.startRecordVideo(cb(done)) }.onFailure { done(it.message) } }, 300)
            }
        }.onFailure { done(it.message) }
    }

    override fun setGimbalPitch(deg: Double, done: Done) {
        val g = aircraft?.gimbal ?: run { done("No gimbal connected."); return }
        val p = GimbalLimits.clamp(deg, upLimitDeg)
        val s = session.get()
        // above level needs DJI's pitch range extension: switch it on the first time the pilot tilts up past level
        if (p > 0.0 && !upExtensionOn) {
            runCatching {
                g.setPitchRangeExtensionEnabled(true, cb { e ->
                    if (e != null) done("The gimbal won't tilt above level: $e")
                    else if (s == session.get()) { upExtensionOn = true; setGimbalPitch(p, done) }
                })
            }.onFailure { done(it.message) }
            return
        }
        runCatching {
            g.rotate(Rotation.Builder().mode(RotationMode.ABSOLUTE_ANGLE).pitch(p.toFloat()).yaw(Rotation.NO_ROTATION).roll(Rotation.NO_ROTATION).time(0.8).build(), cb { e ->
                if (e == null) gimbal.updateAndGet { v -> if (v.session != s) v else v.copy(commandedPitch = p) }
                done(e)
            })
        }.onFailure { done(it.message) }
    }

    override fun startCalibration(c: Calibration, done: Done) {
        val ac = aircraft ?: run { done("No drone connected."); return }
        val reply = answerOnce(done)
        runCatching {
            when (c) {
                Calibration.COMPASS -> ac.flightController?.compass?.startCalibration(cb(reply)) ?: reply("This drone didn't offer its compass to the app.")
                Calibration.IMU -> ac.flightController?.startIMUCalibration(cb(reply)) ?: reply("No flight controller connected.")
                Calibration.GIMBAL -> ac.gimbal?.startCalibration(cb(reply)) ?: reply("No gimbal connected.")
            }
        }.onFailure { reply(it.message ?: "The drone refused.") }
    }

    override fun stopCalibration(c: Calibration, done: Done) {
        if (c != Calibration.COMPASS) { done("DJI has no stop for this calibration. Let it finish, or restart the drone."); return }
        runCatching { aircraft?.flightController?.compass?.stopCalibration(cb(answerOnce(done))) ?: done("No drone connected.") }.onFailure { done(it.message) }
    }

    override fun fineTuneGimbalRoll(deltaDeg: Double, done: Done) {
        val g = aircraft?.gimbal ?: run { done("No gimbal connected."); return }
        runCatching { g.fineTuneRollInDegrees(deltaDeg.toFloat(), cb(answerOnce(done))) }.onFailure { done(it.message) }
    }
}
