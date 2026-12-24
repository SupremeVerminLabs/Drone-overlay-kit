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
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.FlightSafety
import com.dronesurvey.core.Handoff
import com.dronesurvey.core.LinkState
import com.dronesurvey.core.LatLon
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
import dji.sdk.products.Aircraft
import dji.sdk.sdkmanager.DJISDKInitEvent
import dji.sdk.sdkmanager.DJISDKManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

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
    @Volatile private var session = 0
    /** Last tilt the app asked for; used when the drone doesn't report its gimbal angle (a known Mini 2 firmware gap). */
    @Volatile private var commandedPitch: Double? = null
    @Volatile private var gimbalPitch: Double? = null
    @Volatile private var gimbalRelYaw: Double = 0.0
    @Volatile private var takeoffAtMs: Long = 0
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
        val t = _telemetry.value
        if (!registered || !switch.leave(t.connected, t.flying)) return@post
        Log.i(TAG, "handing the remote off (flying=${t.flying})")
        runCatching { DJISDKManager.getInstance().stopConnectionToProduct() }.onFailure { Log.w(TAG, "stopConnectionToProduct", it) }
        runCatching { DJISDKManager.getInstance().closeAOAConnection() }.onFailure { Log.w(TAG, "closeAOAConnection", it) }
        aircraft = null
        session++
        _telemetry.value = Telemetry()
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
        if (registered) main.post { if (switch.state == LinkState.HANDED_OFF) switch.back(); askForRemote() }
    }

    private fun onDisconnected() {
        aircraft = null
        session++
        _telemetry.value = Telemetry()
        // while handed to DJI Fly or reconnecting, the switch message says what's going on
        if (switch.state == LinkState.HELD) _status.value = if (registered) "Drone disconnected. Plug in the remote and turn on the drone." else _status.value
    }

    private fun modelOf(m: Model?): DroneModel = when (m) {
        Model.DJI_MINI_2 -> DroneModel.MINI_2
        Model.MAVIC_AIR_2 -> DroneModel.MAVIC_AIR_2
        else -> DroneModel.OTHER
    }

    @Synchronized
    private fun bind(product: BaseProduct?) {
        val ac = product as? Aircraft
        if (ac == null || !ac.isConnected) {
            if (product != null) _status.value = "Remote connected. Waiting for the drone…"
            return
        }
        val newLink = ac !== aircraft
        if (newLink) session++
        aircraft = ac
        val s = session
        main.post { if (switch.state != LinkState.HELD) { switch.connected(); publishHandoff(); Log.i(TAG, "remote taken back") } }
        val model = modelOf(ac.model)
        _status.value = when (model) {
            DroneModel.OTHER -> "Connected to ${ac.model?.displayName ?: "a DJI aircraft"}. This app is made for Mini 2 and Mavic Air 2; the camera view on the map may be off."
            else -> "Connected to ${model.label}."
        }
        // linked, but the drone's state stays unknown (stateFresh false, no flight commands) until the flight controller reports
        _telemetry.update { if (it.connected && !newLink) it.copy(model = model, modelName = ac.model?.displayName) else Telemetry(connected = true, model = model, modelName = ac.model?.displayName) }

        ac.flightController?.setStateCallback(FlightControllerState.Callback { st -> if (s == session) onFlightState(st, ac.flightController) })
        ac.battery?.setStateCallback { b -> if (s == session) _telemetry.update { it.copy(batteryPct = b.chargeRemainingInPercent) } }
        ac.gimbal?.setStateCallback { g ->
            if (s != session) return@setStateCallback
            val att = g.attitudeInDegrees
            gimbalPitch = att?.pitch?.toDouble()
            gimbalRelYaw = g.yawRelativeToAircraftHeading.toDouble()
        }
        ac.airLink?.let { link ->
            runCatching { link.setUplinkSignalQualityCallback { q -> if (s == session) _telemetry.update { it.copy(uplinkPct = q) } } }
            runCatching { link.setDownlinkSignalQualityCallback { q -> if (s == session) _telemetry.update { it.copy(downlinkPct = q) } } }
        }
        ac.camera?.setSystemStateCallback { st ->
            if (s != session) return@setSystemStateCallback
            val video = st.flatMode?.let { it == SettingsDefinitions.FlatCameraMode.VIDEO_NORMAL || it.name.startsWith("VIDEO") || it == SettingsDefinitions.FlatCameraMode.SLOW_MOTION }
                ?: (st.mode == SettingsDefinitions.CameraMode.RECORD_VIDEO)
            _telemetry.update { it.copy(recording = st.isRecording, recordingSec = st.currentVideoRecordingTimeInSeconds, cameraMode = if (video) CameraMode.VIDEO else CameraMode.PHOTO) }
        }
        // Fly-zone notices. DJI notes FlyZoneManager isn't available on Mini 2; the geofence itself is enforced by the drone either way.
        runCatching {
            DJISDKManager.getInstance().flyZoneManager?.setFlySafeNotificationCallback { n ->
                val text = n?.seriousWarningInformation?.description ?: n?.warningInformation?.description ?: n?.noticeInformation?.description
                _telemetry.update { it.copy(flySafeNotice = text?.takeIf { s -> s.isNotBlank() }) }
            }
        }
    }

    private fun gpsLevel(l: GPSSignalLevel?): Int? = when (l) {
        null, GPSSignalLevel.NONE -> null
        else -> l.name.removePrefix("LEVEL_").toIntOrNull()?.coerceAtMost(5)
    }

    private fun onFlightState(s: FlightControllerState, fc: FlightController?) {
        val loc = s.aircraftLocation
        val pos = loc?.let { LatLon(it.latitude, it.longitude) }?.takeIf { it.valid }
        val home = s.homeLocation?.let { LatLon(it.latitude, it.longitude) }?.takeIf { it.valid }
        val yaw = s.attitude?.yaw
        val now = System.currentTimeMillis()
        if (s.isFlying && takeoffAtMs == 0L) takeoffAtMs = now
        if (!s.isFlying && !s.areMotorsOn()) takeoffAtMs = 0L
        val reportedPitch = gimbalPitch
        // A gimbal that reports exactly 0 while we asked for a tilt is the firmware gap, not a level camera
        val pitch = if ((reportedPitch == null || reportedPitch == 0.0) && commandedPitch != null) commandedPitch else reportedPitch
        val mode = s.flightMode
        _telemetry.update {
            it.copy(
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
                gimbalYawDeg = yaw?.let { y -> y + gimbalRelYaw },
                flightMode = s.flightModeString,
                goingHome = s.isGoingHome,
                landing = mode == FlightMode.AUTO_LANDING || mode == FlightMode.ATTI_LANDING,
                landingConfirmationNeeded = s.isLandingConfirmationNeeded,
                simulatorActive = runCatching { fc?.simulator?.isSimulatorActive == true }.getOrDefault(false),
                flightTimeSec = if (takeoffAtMs > 0) ((now - takeoffAtMs) / 1000).toInt() else 0,
                timestampMs = now,
            )
        }
    }

    /** Command result on the main thread. A result from an older link is reported as such, never as a fresh success. */
    private fun cb(done: Done): CommonCallbacks.CompletionCallback<DJIError> {
        val s = session
        return CommonCallbacks.CompletionCallback { e ->
            main.post { if (s != session) done("The link changed before the drone answered. Check the drone before trying again.") else done(e?.description) }
        }
    }

    override fun perform(action: FlightAction, done: Done) {
        val check = FlightSafety.check(action, _telemetry.value)
        if (!check.allowed) { done(check.reason); return }
        val fc = aircraft?.flightController ?: run { done("No flight controller connected."); return }
        try {
            when (action) {
                FlightAction.TAKEOFF -> fc.startTakeoff(cb(done))
                FlightAction.LAND -> fc.startLanding(cb(done))
                FlightAction.CONFIRM_LANDING -> fc.confirmLanding(cb(done))
                FlightAction.CANCEL_LANDING -> fc.cancelLanding(cb(done))
                FlightAction.RETURN_HOME -> fc.startGoHome(cb(done))
                FlightAction.CANCEL_RETURN_HOME -> fc.cancelGoHome(cb(done))
                FlightAction.START_SIMULATOR -> {
                    val t = _telemetry.value
                    val at = t.position ?: t.home ?: fallbackLocation ?: run { done("No position to start the simulator at. Allow location for this app first."); return }
                    // fly-zone limits stay ON in the simulator too: this app never switches them off
                    fc.simulator?.start(InitializationData.createInstance(LocationCoordinate2D(at.lat, at.lon), 10, 12), cb(done)) ?: done("This drone has no simulator.")
                }
                FlightAction.STOP_SIMULATOR -> fc.simulator?.stop(cb(done)) ?: done("This drone has no simulator.")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "action $action failed", t)
            done(t.message ?: t.javaClass.simpleName)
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
        runCatching {
            g.rotate(Rotation.Builder().mode(RotationMode.ABSOLUTE_ANGLE).pitch(p.toFloat()).time(0.8).build(), cb { e ->
                if (e == null) commandedPitch = p
                done(e)
            })
        }.onFailure { done(it.message) }
    }
}
