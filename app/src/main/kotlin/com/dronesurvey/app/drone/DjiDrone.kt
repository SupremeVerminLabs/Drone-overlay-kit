package com.dronesurvey.app.drone

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.DjiSupport
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.DjiAccount
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.FlightSafety
import com.dronesurvey.core.FlySafeAlert
import com.dronesurvey.core.FlySafeLevel
import com.dronesurvey.core.FlyZone
import com.dronesurvey.core.Handoff
import com.dronesurvey.core.LinkState
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.ZoneArea
import com.dronesurvey.core.ZoneCategory
import com.dronesurvey.core.ZoneInfo
import com.dronesurvey.core.flySafeText
import dji.common.camera.SettingsDefinitions
import dji.common.error.DJIError
import dji.common.error.DJISDKError
import dji.common.flightcontroller.FlightControllerState
import dji.common.flightcontroller.FlightMode
import dji.common.flightcontroller.GPSSignalLevel
import dji.common.flightcontroller.flyzone.FlyZoneCategory
import dji.common.flightcontroller.flyzone.FlyZoneInformation
import dji.common.flightcontroller.flyzone.SubFlyZoneShape
import dji.common.flysafe.notification.FlySafeNotification
import dji.common.flysafe.notification.FlySafeNotificationType
import dji.common.flightcontroller.simulator.InitializationData
import dji.common.gimbal.Rotation
import dji.common.gimbal.RotationMode
import dji.common.model.LocationCoordinate2D
import dji.common.product.Model
import dji.common.useraccount.UserAccountState
import dji.common.util.CommonCallbacks
import dji.sdk.base.BaseComponent
import dji.sdk.base.BaseProduct
import dji.sdk.camera.Camera
import dji.sdk.flightcontroller.FlightController
import dji.sdk.products.Aircraft
import dji.sdk.sdkmanager.DJISDKInitEvent
import dji.sdk.sdkmanager.DJISDKManager
import dji.sdk.useraccount.UserAccountManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * The real drone, through DJI Mobile SDK v4. This is the only file that talks to DJI.
 *
 * Safety: it sends a flight command only when [perform] is called, which the screen does only after an on-screen confirm.
 * It never turns off DJI's fly-zone limits, never uses virtual sticks and never flies the drone by itself.
 */
object DjiDrone : DroneSource {
    private const val TAG = "DroneSurvey/DJI"
    private val main = Handler(Looper.getMainLooper())

    private val _telemetry = MutableStateFlow(Telemetry())
    override val telemetry: StateFlow<Telemetry> = _telemetry
    private val _status = MutableStateFlow("Starting…")
    override val status: StateFlow<String> = _status
    override val hasLiveVideo: Boolean get() = _telemetry.value.connected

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
    )
    private val gimbal = AtomicReference(GimbalView(0))
    @Volatile private var takeoffAtMs: Long = 0

    /** Starts a new connection session: older callbacks are ignored from now on and per-link gimbal values are cleared. */
    private fun newSession(): Int {
        val n = session.incrementAndGet()
        gimbal.set(GimbalView(n))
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
            if (SystemClock.elapsedRealtime() - lastStateAt > STALE_MS) {
                _telemetry.update { if (s != session.get() || !it.stateFresh) it else it.copy(stateFresh = false) }
            }
            expireFlySafe(s)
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
            !BuildConfig.DJI_KEY_SET -> { _status.value = "No DJI app key in this build, so it can't talk to the drone yet. See Menu › About."; return }
        }
        started = true
        appContext = context.applicationContext
        _status.value = "Checking the DJI app key (needs internet the first time)…"
        try {
            DJISDKManager.getInstance().registerApp(context.applicationContext, object : DJISDKManager.SDKManagerCallback {
                override fun onRegister(error: DJIError?) {
                    if (error == DJISDKError.REGISTRATION_SUCCESS) {
                        registered = true
                        _status.value = "Plug the remote into the phone and turn on the drone."
                        watchAccount()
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
        _telemetry.value = Telemetry()
        stopWatchdog()
        // while handed to DJI Fly or reconnecting, the switch message says what's going on
        if (switch.state == LinkState.HELD) _status.value = if (registered) "Drone disconnected. Plug in the remote and turn on the drone." else _status.value
    }

    private fun modelOf(m: Model?): DroneModel = when (m) {
        Model.DJI_MINI_2 -> DroneModel.MINI_2
        Model.MAVIC_AIR_2 -> DroneModel.MAVIC_AIR_2
        else -> DroneModel.OTHER
    }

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
        if (newLink) { lastStateAt = SystemClock.elapsedRealtime(); startWatchdog() }
        main.post {
            if (s == session.get() && switch.state == LinkState.RECONNECTING) { switch.connected(); publishHandoff(); Log.i(TAG, "remote taken back") }
        }
        val model = modelOf(ac.model)
        _status.value = when (model) {
            DroneModel.OTHER -> "Connected to ${ac.model?.displayName ?: "a DJI aircraft"}. This app is made for Mini 2 and Mavic Air 2; the camera view on the map may be off."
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
        ac.battery?.setStateCallback { b -> _telemetry.update { if (s != session.get()) it else it.copy(batteryPct = b.chargeRemainingInPercent) } }
        ac.gimbal?.setStateCallback { g ->
            val att = g.attitudeInDegrees ?: return@setStateCallback
            val pitch = att.pitch.toDouble()
            val relYaw = g.yawRelativeToAircraftHeading.toDouble()
            gimbal.updateAndGet { v -> if (v.session != s) v else v.copy(reported = true, pitch = pitch, relYaw = relYaw) }
        }
        ac.airLink?.let { link ->
            runCatching { link.setUplinkSignalQualityCallback { q -> _telemetry.update { if (s != session.get()) it else it.copy(uplinkPct = q) } } }
            runCatching { link.setDownlinkSignalQualityCallback { q -> _telemetry.update { if (s != session.get()) it else it.copy(downlinkPct = q) } } }
        }
        ac.camera?.setSystemStateCallback { st ->
            val video = st.flatMode?.let { it == SettingsDefinitions.FlatCameraMode.VIDEO_NORMAL || it.name.startsWith("VIDEO") || it == SettingsDefinitions.FlatCameraMode.SLOW_MOTION }
                ?: (st.mode == SettingsDefinitions.CameraMode.RECORD_VIDEO)
            _telemetry.update {
                if (s != session.get()) it
                else it.copy(recording = st.isRecording, recordingSec = st.currentVideoRecordingTimeInSeconds, cameraMode = if (video) CameraMode.VIDEO else CameraMode.PHOTO)
            }
        }
        // Fly-zone notices (DJI FlySafe). DJI notes FlyZoneManager may not work on Mini 2; the drone enforces the zones either way.
        // A new session starts with none; a notice stays listed until it goes stale (see expireFlySafe).
        runCatching {
            DJISDKManager.getInstance().flyZoneManager?.setFlySafeNotificationCallback { n ->
                val a = n?.let { flySafeAlert(it) } ?: return@setFlySafeNotificationCallback
                flySafeAt = SystemClock.elapsedRealtime()
                _telemetry.update { if (s != session.get()) it else it.copy(flySafe = a) }
            }
        }.onFailure { Log.w(TAG, "fly-safe callback", it) }
        // the zone list is asked for once the drone reports a position on this link (onFlightState)
    }

    private fun gpsLevel(l: GPSSignalLevel?): Int? = when (l) {
        null, GPSSignalLevel.NONE -> null
        else -> l.name.removePrefix("LEVEL_").toIntOrNull()?.coerceAtMost(5)
    }

    private fun onFlightState(session0: Int, s: FlightControllerState, fc: FlightController?) {
        if (session0 != session.get()) return
        lastStateAt = SystemClock.elapsedRealtime()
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
        if (pos != null && zonesAskedFor != session0) { zonesAskedFor = session0; main.post { refreshZones() } }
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
                velN = s.velocityX.toDouble(), velE = s.velocityY.toDouble(), velD = s.velocityZ.toDouble(),
                flying = s.isFlying,
                motorsOn = s.areMotorsOn(),
                gpsLevel = gpsLevel(s.gpsSignalLevel),
                satellites = s.satelliteCount,
                batteryLow = s.isLowerThanBatteryWarningThreshold,
                batteryCritical = s.isLowerThanSeriousBatteryWarningThreshold,
                gimbalPitchDeg = pitch,
                gimbalYawDeg = yaw?.let { y -> y + relYaw },
                flightMode = s.flightModeString,
                goingHome = s.isGoingHome,
                landing = mode == FlightMode.AUTO_LANDING || mode == FlightMode.ATTI_LANDING || mode == FlightMode.CONFIRM_LANDING || mode == FlightMode.MOTOR_STOP_LANDING,
                landingConfirmationNeeded = s.isLandingConfirmationNeeded,
                simulatorActive = runCatching { fc?.simulator?.isSimulatorActive == true }.getOrDefault(false),
                flightTimeSec = if (takeoffAtMs > 0) ((now - takeoffAtMs) / 1000).toInt() else 0,
                timestampMs = now,
            )
        }
    }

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
    private fun answerOnce(done: Done, ms: Long = NO_ANSWER_MS, noAnswer: String = NO_ANSWER): Done {
        val answered = AtomicBoolean(false)
        val timeout = Runnable { if (answered.compareAndSet(false, true)) done(noAnswer) }
        main.postDelayed(timeout, ms)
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

    private fun camera(): Camera? = aircraft?.camera

    /** Switches the camera to photo or video, using the newer "flat" modes on drones that have them (Mini 2, Mavic Air 2). */
    private fun ensureMode(cam: Camera, mode: CameraMode, then: Done) {
        if (_telemetry.value.cameraMode == mode) { then(null); return }
        if (cam.isFlatCameraModeSupported) {
            cam.setFlatMode(if (mode == CameraMode.PHOTO) SettingsDefinitions.FlatCameraMode.PHOTO_SINGLE else SettingsDefinitions.FlatCameraMode.VIDEO_NORMAL, cb(then))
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
        val p = deg.coerceIn(-90.0, 0.0)
        val s = session.get()
        runCatching {
            g.rotate(Rotation.Builder().mode(RotationMode.ABSOLUTE_ANGLE).pitch(p.toFloat()).yaw(Rotation.NO_ROTATION).roll(Rotation.NO_ROTATION).time(0.8).build(), cb { e ->
                if (e == null) gimbal.updateAndGet { v -> if (v.session != s) v else v.copy(commandedPitch = p) }
                done(e)
            })
        }.onFailure { done(it.message) }
    }

    // ---------------- DJI fly zones (GEO): the list, the pilot's DJI account, unlocking authorization zones ----------------

    private const val NO_ZONE_LIST = "DJI's fly-zone list isn't available for this drone through the SDK; DJI still enforces zones."
    private const val ENHANCED_NOTE = "Enhanced warning zones: DJI may ask you to confirm before take-off. This app can't confirm them through DJI's SDK; if take-off is refused, confirm it in DJI Fly (DJI Fly button at the top)."

    private val _zones = MutableStateFlow(ZoneInfo(message = "Fly zones load once DJI's SDK is ready and the drone has a position."))
    override val zones: StateFlow<ZoneInfo> = _zones
    /** The session the zone list was last asked for automatically, so it's asked once per link when a position arrives. */
    @Volatile private var zonesAskedFor = -1
    /** Bumped on every refresh, so an older answer can't overwrite a newer list. */
    private val zoneAsk = AtomicInteger(0)
    @Volatile private var nearby: List<FlyZone> = emptyList()
    /** Zone id to "unlocked until", from the connected aircraft. */
    @Volatile private var unlocked: Map<Int, FlyZone> = emptyMap()
    @Volatile private var flySafeAt = 0L

    private fun accountOf(st: UserAccountState?): DjiAccount = when (st) {
        UserAccountState.NOT_LOGGED_IN -> DjiAccount.NOT_SIGNED_IN
        UserAccountState.NOT_AUTHORIZED -> DjiAccount.NEEDS_AUTHORIZATION
        UserAccountState.AUTHORIZED -> DjiAccount.SIGNED_IN
        UserAccountState.TOKEN_OUT_OF_DATE -> DjiAccount.EXPIRED
        else -> DjiAccount.UNKNOWN
    }

    private fun accountNow(): DjiAccount = runCatching { accountOf(UserAccountManager.getInstance().userAccountState) }.getOrDefault(DjiAccount.UNKNOWN)

    private fun watchAccount() {
        runCatching {
            UserAccountManager.getInstance().addUserAccountStateChangeListener { st, _ -> _zones.update { it.copy(account = accountOf(st)) } }
            _zones.update { it.copy(account = accountNow()) }
        }.onFailure { Log.w(TAG, "account listener", it) }
    }

    /**
     * A DJI notice older than this is dropped from the screen: tips after a minute; warnings once the drone is on the ground
     * and two minutes have passed since DJI last sent one (DJI sends them again while they apply).
     */
    private fun expireFlySafe(s: Int) {
        val a = _telemetry.value.flySafe ?: return
        val age = SystemClock.elapsedRealtime() - flySafeAt
        val stale = if (a.level == FlySafeLevel.TIP) age > 60_000 else age > 120_000 && !_telemetry.value.flying
        if (stale) _telemetry.update { if (s != session.get() || it.flySafe != a) it else it.copy(flySafe = null) }
    }

    private fun zoneNames(list: List<FlyZoneInformation>?): List<String> = list.orEmpty().mapNotNull { it.name?.trim()?.takeIf { n -> n.isNotEmpty() } }.distinct()

    private fun flySafeAlert(n: FlySafeNotification): FlySafeAlert? = when (n.type) {
        FlySafeNotificationType.RETURN_TO_HOME -> n.returnToHomeInformation?.let { FlySafeAlert(FlySafeLevel.RETURN_HOME, flySafeText(it.description, it.event?.name)) }
        FlySafeNotificationType.FLYING_SAFETY_TIP -> n.noticeInformation?.let {
            FlySafeAlert(FlySafeLevel.TIP, flySafeText(it.description, it.event?.name), it.heightLimit.takeIf { h -> h > 0 }, null, zoneNames(it.flyZoneInformation))
        }
        FlySafeNotificationType.WARNING -> n.warningInformation?.let {
            FlySafeAlert(FlySafeLevel.WARNING, flySafeText(it.description, it.event?.name), it.heightLimit.takeIf { h -> h > 0 }, null, zoneNames(it.flyZoneInformation))
        }
        FlySafeNotificationType.SERIOUS_WARNING -> n.seriousWarningInformation?.let {
            FlySafeAlert(FlySafeLevel.SERIOUS, flySafeText(it.description, it.event?.name), it.heightLimit.takeIf { h -> h > 0 },
                it.countdown.takeIf { c -> c > 0 }, zoneNames(it.flyZoneInformation))
        }
        else -> null
    }

    private fun categoryOf(c: FlyZoneCategory?): ZoneCategory = when (c) {
        FlyZoneCategory.RESTRICTED -> ZoneCategory.RESTRICTED
        FlyZoneCategory.AUTHORIZATION -> ZoneCategory.AUTHORIZATION
        FlyZoneCategory.ENHANCED_WARNING -> ZoneCategory.ENHANCED_WARNING
        FlyZoneCategory.WARNING -> ZoneCategory.WARNING
        else -> ZoneCategory.OTHER
    }

    private fun toZone(z: FlyZoneInformation, unlockedUntil: String? = null): FlyZone? {
        val c = z.coordinate ?: return null
        val centre = LatLon(c.latitude, c.longitude).takeIf { it.valid } ?: return null
        val areas = z.subFlyZones.orEmpty().mapNotNull { sub ->
            val h = sub.maxFlightHeight.takeIf { it >= 0 }
            when (sub.shape) {
                SubFlyZoneShape.CYLINDER -> sub.center?.let { LatLon(it.latitude, it.longitude) }?.takeIf { it.valid && sub.radius > 0 }?.let { ZoneArea.Circle(it, sub.radius, h) }
                SubFlyZoneShape.POLYGON -> sub.vertices.orEmpty().map { LatLon(it.latitude, it.longitude) }.filter { it.valid }.takeIf { it.size >= 3 }?.let { ZoneArea.Polygon(it, h) }
                else -> null
            }
        }
        return FlyZone(z.flyZoneID, z.name?.trim()?.takeIf { it.isNotEmpty() } ?: "Zone ${z.flyZoneID}", categoryOf(z.category), centre, z.radius.coerceAtLeast(0.0), areas, unlockedUntil)
    }

    private fun publishZones(ask: Int, message: String?, loading: Boolean) {
        if (ask != zoneAsk.get()) return
        val near = nearby
        val extra = unlocked.values.filter { u -> near.none { it.id == u.id } }
        val list = near.map { z -> unlocked[z.id]?.let { z.copy(unlockedUntil = it.unlockedUntil ?: "unlocked") } ?: z } + extra
        _zones.update { it.copy(zones = list, supported = true, loading = loading, account = accountNow(), message = message) }
    }

    /** Asks DJI for the zones round the drone (or the phone) and which this aircraft has unlocked. Sends no flight command. */
    override fun refreshZones() {
        if (!registered) { _zones.update { it.copy(loading = false, message = "DJI's SDK isn't ready yet (it needs the app key checked first).") }; return }
        val fzm = runCatching { DJISDKManager.getInstance().flyZoneManager }.getOrNull()
        if (fzm == null) { _zones.update { it.copy(zones = emptyList(), supported = false, loading = false, account = accountNow(), message = NO_ZONE_LIST) }; return }
        val ask = zoneAsk.incrementAndGet()
        val t = _telemetry.value
        val at = t.position ?: fallbackLocation
        _zones.update { it.copy(loading = true, supported = true, account = accountNow(), message = "Asking DJI for fly zones nearby…") }
        var pending = if (t.connected) 2 else 1
        val notes = java.util.Collections.synchronizedList(ArrayList<String>())
        fun finished(note: String?) = main.post {
            if (note != null) notes += note
            pending--
            if (pending <= 0) publishZones(ask, (notes + ENHANCED_NOTE).joinToString("\n"), loading = false)
        }
        // nothing back within 20 s: say so, and keep whatever list was there
        main.postDelayed({ if (ask == zoneAsk.get() && _zones.value.loading) _zones.update { it.copy(loading = false, message = "No answer from DJI's fly-zone list. Check internet and try Refresh.") } }, 20_000)
        val onList = object : CommonCallbacks.CompletionCallbackWith<ArrayList<FlyZoneInformation>> {
            override fun onSuccess(list: ArrayList<FlyZoneInformation>?) {
                if (ask == zoneAsk.get()) nearby = list.orEmpty().mapNotNull { runCatching { toZone(it) }.getOrNull() }
                finished(if (list.isNullOrEmpty()) "DJI lists no fly zones nearby." else null)
            }
            override fun onFailure(e: DJIError?) {
                val m = modelOf(aircraft?.model)
                finished("DJI's fly-zone list failed: ${e?.description ?: "unknown error"}." + if (m == DroneModel.MINI_2) " $NO_ZONE_LIST" else "")
            }
        }
        runCatching { if (at != null && at.valid) fzm.getFlyZonesInSurroundingArea(at.lat, at.lon, onList) else fzm.getFlyZonesInSurroundingArea(onList) }
            .onFailure { finished("DJI's fly-zone list failed: ${it.message}") }
        if (t.connected) runCatching {
            fzm.getUnlockedFlyZonesForAircraft(object : CommonCallbacks.CompletionCallbackWith<List<FlyZoneInformation>> {
                override fun onSuccess(list: List<FlyZoneInformation>?) {
                    if (ask == zoneAsk.get()) unlocked = list.orEmpty().mapNotNull { z ->
                        runCatching { toZone(z, z.unlockEndTime?.trim()?.takeIf { it.isNotEmpty() } ?: "unlocked") }.getOrNull() }.associateBy { it.id }
                    finished(null)
                }
                override fun onFailure(e: DJIError?) { finished("Couldn't read this drone's unlocked zones: ${e?.description ?: "unknown error"}.") }
            })
        }.onFailure { finished("Couldn't read this drone's unlocked zones: ${it.message}") }
        else unlocked = emptyMap()
    }

    /** DJI's own sign-in page (a DJI dialog). The pilot types their own password there; this app never sees it. */
    override fun signInToDji(context: Context, done: Done) {
        if (!registered) { done("DJI's SDK isn't ready yet (it needs the app key checked first)."); return }
        val reply = answerOnce(done, 10 * 60_000L, "DJI's sign-in didn't finish. Try again.")
        runCatching {
            // third argument true: DJI also runs its account verification, which unlocking authorization zones needs (for example in the US)
            UserAccountManager.getInstance().logIntoDJIUserAccount(context, object : CommonCallbacks.CompletionCallbackWith<UserAccountState> {
                override fun onSuccess(st: UserAccountState?) {
                    _zones.update { it.copy(account = accountOf(st)) }
                    main.post { reply(null); refreshZones() }
                }
                override fun onFailure(e: DJIError?) { main.post { reply(e?.description ?: "DJI sign-in failed.") } }
            }, true)
        }.onFailure { reply("Couldn't open DJI's sign-in: ${it.message}") }
    }

    /**
     * Unlocks one authorization zone on the connected drone with the pilot's DJI account. The screen calls this only after a
     * hold-to-confirm. Only authorization zones, only when signed in and verified, only with a drone linked. Never anything else.
     */
    override fun unlockZone(id: Int, done: Done) {
        val z = _zones.value.zones.firstOrNull { it.id == id } ?: run { done("That zone isn't in the list any more. Refresh and try again."); return }
        if (z.category != ZoneCategory.AUTHORIZATION) { done("Only authorization zones can be unlocked. Restricted zones can't; warning zones need no unlock."); return }
        if (z.unlocked) { done("This zone is already unlocked on this drone."); return }
        if (!accountNow().canUnlock) { done("Sign in to your DJI account first (and finish DJI's account verification)."); return }
        val ac = aircraft
        if (ac == null || !_telemetry.value.connected) { done("Connect the drone first: the unlock is saved on the aircraft."); return }
        val fzm = runCatching { DJISDKManager.getInstance().flyZoneManager }.getOrNull() ?: run { done(NO_ZONE_LIST); return }
        val reply = answerOnce({ e -> done(e); refreshZones() }, 30_000L, "No answer from DJI. Refresh the list to see whether the zone unlocked.")
        try {
            when (modelOf(ac.model)) {
                // GEO 2.0 aircraft (Mavic Air 2, Mini 2) unlock one authorization zone at a time
                DroneModel.MAVIC_AIR_2, DroneModel.MINI_2 -> fzm.unlockAuthorizationFlyZone(id, cb(reply))
                else -> fzm.unlockFlyZones(arrayListOf(id), cb(reply))
            }
        } catch (t: Throwable) {
            Log.e(TAG, "unlock $id failed", t)
            reply(t.message ?: t.javaClass.simpleName)
        }
    }
}
