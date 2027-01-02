package com.dronesurvey.app.drone

import com.dronesurvey.core.CamKey
import com.dronesurvey.core.Calibration
import com.dronesurvey.core.DjiDiagnostic
import com.dronesurvey.core.SensorReadings
import com.dronesurvey.core.CameraBook
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.CamLabels
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.LiveExposure
import com.dronesurvey.core.StorageInfo
import com.dronesurvey.core.ZoomFlow
import com.dronesurvey.core.ZoomPick
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.FailSafe
import com.dronesurvey.core.PilotInput
import com.dronesurvey.core.StickCommand
import com.dronesurvey.core.StickPositions
import android.app.Activity
import com.dronesurvey.core.DjiAccount
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.FlyZoneView
import com.dronesurvey.core.FlyZones
import com.dronesurvey.core.NoticeKind
import com.dronesurvey.core.ZoneNotice
import kotlinx.coroutines.flow.update
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import com.dronesurvey.core.SurveyRecords
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A pretend drone for demo mode. It circles by itself and answers the flight buttons (takeoff, landing with the confirm,
 * return home, the stop buttons), so the whole flow can be practised on the ground. Sends nothing to any aircraft.
 */
private const val DEMO_W = 240
private const val DEMO_H = 135

class DemoDrone(private val center: LatLon) : DroneSource {
    private val sim = DemoSim(center)
    private val lock = Any()
    private val _telemetry = MutableStateFlow(sim.telemetry())
    override val telemetry: StateFlow<Telemetry> = _telemetry
    override val status: StateFlow<String> = MutableStateFlow("Demo mode: a pretend drone. The flight buttons work on it; nothing is sent to any aircraft.")
    override val hasLiveVideo = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            var last = System.nanoTime()
            while (isActive) {
                delay(100)
                val now = System.nanoTime()
                val dt = ((now - last) / 1e9).coerceIn(0.01, 0.5)
                last = now
                publish { sim.step(dt) }
                if (!sim.linkLost) stateAt = android.os.SystemClock.elapsedRealtime()
                if (_zones.value.notices.isNotEmpty()) _zones.update { it.copy(notices = FlyZones.merge(it.notices, null, System.currentTimeMillis())) }
            }
        }
    }

    fun stop() { job?.cancel(); job = null; histJob?.cancel(); histJob = null }

    @Volatile private var timed = false
    private inline fun publish(change: () -> Unit) = synchronized(lock) { change(); _telemetry.value = sim.telemetry().copy(shootingTimed = timed) }

    // ---- the pretend camera: the Mavic Air 2's settings (the primary test drone), or the Mini 2's to preview what it lacks ----
    private val _camera = MutableStateFlow(demoCamera(DroneModel.MAVIC_AIR_2))
    override val camera: StateFlow<CameraState> = _camera
    private val _histogram = MutableStateFlow<IntArray?>(null)
    override val histogram: StateFlow<IntArray?> = _histogram
    private var histJob: Job? = null

    private fun demoCamera(model: DroneModel) = CameraBook.initial(model, linked = true).copy(mode = sim.cameraMode)
        // as through DJI's SDK 4: the Mini 2 zooms itself, the Air 2 has no zoom of its own, so its zoom is a crop of the view
        .let { ZoomFlow.supported(it, model == DroneModel.MINI_2) }
        .let { ZoomFlow.readBack(it, it.zoom.generation, "1") }.let {
        it.copy(storage = StorageInfo("SD card", remainingMb = 41_200, photosLeft = 5_480, videoSecLeft = 6_900), live = liveFor(it))
    }

    /** Which drone's settings the demo camera shows. */
    fun previewModel(model: DroneModel) { _camera.value = demoCamera(model); syncHistogram() }

    /** Pretend exposure numbers, as the camera's exposure callback would give them. */
    private fun liveFor(s: CameraState): LiveExposure =
        if (s[CamKey.EXPOSURE_MODE] == "MANUAL") LiveExposure(s[CamKey.ISO]?.removePrefix("ISO_")?.toIntOrNull(), s[CamKey.SHUTTER], "N_0_0")
        else LiveExposure(100, "SHUTTER_SPEED_1_640", s[CamKey.EV])

    /**
     * Plays the camera's part after a mode or format change made the zoom unknown: a moment later it reports its zoom, kept or
     * brought down to the new mode's limit, as the real camera does. Nothing in the app writes a zoom to fit the mode.
     */
    private fun demoZoomReport(was: String?) {
        val gen = _camera.value.zoom.generation
        if (_camera.value[CamKey.ZOOM] != null) return
        scope.launch {
            delay(600)
            _camera.update { s -> ZoomFlow.readBack(s, gen, CameraBook.cameraClampsZoom(s, was)) }
        }
    }

    /**
     * A zoom tap. The Air 2 (and a factor past the Mini 2's limit) crops the view at once; the Mini 2's own zoom is one
     * request, the camera's OK, then the read-back a moment later (pack 06 frame 05 shows the wait).
     */
    private fun demoZoom(value: String, done: Done) {
        val (n, t) = when (val p = ZoomFlow.pick(_camera.value, value, _telemetry.value.recording)) {
            is ZoomPick.Native -> p.state to p.ticket
            is ZoomPick.Crop -> { _camera.value = p.state; done(null); return }
            ZoomPick.Nothing -> { done(null); return }
        }
        _camera.value = n
        scope.launch {
            delay(900)
            _camera.update { ZoomFlow.answered(it, t, null) }
            delay(300)
            _camera.update { ZoomFlow.readBack(it, t.generation, value, t) }
        }
        done(null)
    }

    override fun setCameraSetting(key: CamKey, value: String, done: Done) {
        val s = _camera.value
        CameraBook.check(s, key, value, _telemetry.value.recording)?.let { done(it); return }
        if (key == CamKey.ZOOM) { demoZoom(value, done); return }
        val was = s[CamKey.ZOOM]
        val n = CameraBook.apply(s, key, value)
        _camera.value = n.copy(live = liveFor(n))
        // choosing a photo or video mode switches the camera to it, as on the real drone
        if (key == CamKey.PHOTO_MODE) { publish { sim.cameraMode = CameraMode.PHOTO }; _camera.value = CameraBook.withMode(_camera.value, CameraMode.PHOTO) }
        if (key == CamKey.VIDEO_MODE) { publish { sim.cameraMode = CameraMode.VIDEO }; _camera.value = CameraBook.withMode(_camera.value, CameraMode.VIDEO) }
        demoZoomReport(was)
        syncHistogram()
        done(null)
    }

    /** A made-up histogram that moves with EV (or ISO and shutter in Manual), refreshed twice a second while Histogram is on. */
    private fun syncHistogram() {
        val on = _camera.value[CamKey.HISTOGRAM] == CamKey.ON
        if (!on) { histJob?.cancel(); histJob = null; _histogram.value = null; return }
        if (histJob?.isActive == true) return
        histJob = scope.launch {
            var t = 0.0
            while (isActive) {
                val s = _camera.value
                val stops = if (s[CamKey.EXPOSURE_MODE] == "MANUAL") {
                    val iso = s[CamKey.ISO]?.removePrefix("ISO_")?.toDoubleOrNull() ?: 100.0
                    val sec = s[CamKey.SHUTTER]?.let { CamLabels.shutterSeconds(it) } ?: (1.0 / 640)
                    Math.log(iso / 100.0 * sec * 640) / Math.log(2.0)
                } else CamLabels.ev(s[CamKey.EV] ?: "N_0_0").toDoubleOrNull() ?: 0.0
                val centre = (110 + stops * 28 + 6 * Math.sin(t)).coerceIn(5.0, 250.0)
                _histogram.value = IntArray(64) { i ->
                    val x = i * 4.0
                    (900 * Math.exp(-(x - centre) * (x - centre) / 1800.0) + 260 * Math.exp(-(x - 40) * (x - 40) / 400.0)).toInt()
                }
                t += 0.5
                delay(500)
            }
        }
    }

    override fun perform(action: FlightAction, done: Done) { var e: String? = null; publish { e = sim.perform(action) }; done(e) }
    override fun shootPhoto(done: Done) {
        // a Timed shot series keeps going until the shutter is pressed again
        if (_camera.value[CamKey.PHOTO_MODE] == "PHOTO_INTERVAL") publish { timed = true }
        done(null)
        pretendFile("JPG", SurveyRecords.FileKind.PHOTO)
    }
    override fun stopShootPhoto(done: Done) { publish { timed = false }; done(null) }
    override fun setRecording(on: Boolean, done: Done) {
        val was = _telemetry.value.recording
        publish { sim.recording = on }; done(null)
        if (was && !on) pretendFile("MP4", SurveyRecords.FileKind.VIDEO)
    }

    // pretend file names, reported a moment after the capture the way the drone's camera does, so the survey log's matching runs in demo too
    private val _mediaFiles = MutableSharedFlow<DroneMediaFile>(extraBufferCapacity = 8)
    override val mediaFiles: SharedFlow<DroneMediaFile> = _mediaFiles
    private var fileIndex = 0
    private fun pretendFile(ext: String, kind: SurveyRecords.FileKind) {
        val n = synchronized(lock) { ++fileIndex }
        scope.launch { delay(400); _mediaFiles.tryEmit(DroneMediaFile(String.format(java.util.Locale.US, "DEMO_%04d.%s", n, ext), n, kind)) }
    }
    /**
     * Pretend previews for the field check: a busy, sharp texture for most photos and a smooth blur for every fourth demo
     * file (DEMO_0004, DEMO_0008...), so the blur list shows something. Scored the same way as a real preview.
     */
    override fun fetchPhotoPreviews(names: List<String>, onPreview: (name: String, sharpness: Double?) -> Unit, done: Done) {
        scope.launch {
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            for (name in names) {
                val n = Regex("""DEMO_(\d+)""").find(name)?.groupValues?.get(1)?.toIntOrNull()
                val pixels = n?.let { demoPreview(it) }
                val score = pixels?.let { com.dronesurvey.core.Sharpness.score(it, DEMO_W, DEMO_H) }
                // a grey picture for the repeat-a-photo guide, as a real preview would be kept
                pixels?.let { px -> com.dronesurvey.app.data.PhotoPreviews.save(name, android.graphics.Bitmap.createBitmap(
                    IntArray(px.size) { i -> val g = px[i].coerceIn(0, 255); (0xFF shl 24) or (g shl 16) or (g shl 8) or g }, DEMO_W, DEMO_H, android.graphics.Bitmap.Config.ARGB_8888)) }
                delay(120)
                main.post { onPreview(name, score) }
            }
            main.post { done(null) }
        }
    }

    private fun demoPreview(n: Int): IntArray {
        val rnd = java.util.Random(n.toLong())
        return if (n % 4 == 0) IntArray(DEMO_W * DEMO_H) { i -> 60 + (i % DEMO_W) * 120 / DEMO_W + (i / DEMO_W) * 40 / DEMO_H }
        else IntArray(DEMO_W * DEMO_H) { rnd.nextInt(256) }
    }

    override fun setCameraMode(mode: CameraMode, done: Done) {
        val was = _camera.value[CamKey.ZOOM]
        publish { sim.cameraMode = mode }; _camera.value = CameraBook.withMode(_camera.value, mode); demoZoomReport(was); done(null)
    }
    // Pretend fly zones round the demo centre, so the zone map, warnings and unlock screens can be practised.
    // Nothing here talks to DJI; the unlock only marks the pretend zone.
    private val _zones = MutableStateFlow(FlyZoneView(supported = true, zones = FlyZones.demoZones(center), loadedAt = center, loadedMs = System.currentTimeMillis(),
        account = DjiAccount.SIGNED_IN, accountName = "demo pilot (pretend)", database = "Demo zones (pretend)", demo = true))
    override val flyZones: StateFlow<FlyZoneView> = _zones
    override fun refreshZones(at: LatLon) {}
    override fun unlockZone(zoneId: Int, done: Done) {
        val z = _zones.value.zones.firstOrNull { it.id == zoneId }
        if (z == null || !z.selfUnlockable) { done("This zone can't be unlocked."); return }
        _zones.update { v -> v.copy(zones = v.zones.map { if (it.id == zoneId) it.copy(unlockedUntil = "end of the demo") else it }) }
        done(null)
    }
    override fun signIn(activity: Activity, done: Done) = done(null)
    override fun signOut(done: Done) = done("Demo mode keeps its pretend pilot signed in.")
    override fun sampleZoneWarning() {
        val ids = _zones.value.zones.filter { it.selfUnlockable }.map { it.id }.take(1)
        val n = ZoneNotice(NoticeKind.WARNING, "TAKE_OFF_FAILED_IN_AUTHORIZED_ZONE_WITHOUT_UNLOCKING", "Sample message (demo): the aircraft is in an authorization zone.", zoneIds = ids)
        _zones.update { it.copy(notices = FlyZones.merge(it.notices, n, System.currentTimeMillis())) }
    }

    override fun setGimbalPitch(deg: Double, done: Done) {
        // a pretend stuck gimbal takes the command and doesn't move, as a real blocked one does
        if (!gimbalStuck) publish { sim.gimbalPitchDeg = com.dronesurvey.core.GimbalLimits.clamp(deg, com.dronesurvey.core.GimbalLimits.upLimit(com.dronesurvey.core.DroneModel.DEMO, true)) }
        done(null)
    }

    // ---------------- sensor check on the pretend drone: healthy readings, pretend calibrations, a pretend gimbal fault ----------------

    private val healthy = SensorReadings(compass = listOf("NORMAL_MODULUS"), compassError = false, compassCalibration = "NOT_CALIBRATING",
        gyro = listOf("NORMAL_BIAS"), accel = listOf("NORMAL_BIAS"), imuCalibration = "NONE", imuPreheating = false, ultrasonicError = false,
        gimbalPitchAtStop = false, gimbalRollAtStop = false, gimbalYawAtStop = false, gimbalOverloaded = false, gimbalCalibrating = false, gimbalRollFineTuneDeg = 0.0)
    private val _sensors = MutableStateFlow(healthy)
    override val sensors: StateFlow<SensorReadings> = _sensors
    @Volatile private var gimbalStuck = false
    @Volatile private var calibrating: Job? = null

    /** Demo: a gimbal that won't move, with DJI's message for it, to try the gimbal check. Off again with false. */
    fun demoGimbalFault(on: Boolean) {
        gimbalStuck = on
        _sensors.update { it.copy(gimbalOverloaded = on, diagnostics = if (on) listOf(DjiDiagnostic("GIMBAL", 2003, "Gimbal motor overloaded (demo)",
            "Check nothing is blocking the gimbal")) else emptyList()) }
    }
    val demoGimbalStuck: Boolean get() = gimbalStuck
    /** Demo: strong magnetic interference, to try the compass warning. Off again with false. */
    fun demoCompassFault(on: Boolean) = _sensors.update { it.copy(compass = listOf(if (on) "SERIOUS_MODULUS" else "NORMAL_MODULUS")) }

    override fun startCalibration(c: Calibration, done: Done) {
        if (_telemetry.value.flying) { done("Land the demo drone first."); return }
        if (calibrating?.isActive == true) { done("A calibration is already running."); return }
        done(null)
        calibrating = scope.launch {
            when (c) {
                Calibration.COMPASS -> {
                    _sensors.update { it.copy(compassCalibration = "HORIZONTAL", compass = listOf("CALIBRATING")) }; delay(4_000)
                    _sensors.update { it.copy(compassCalibration = "VERTICAL") }; delay(4_000)
                    _sensors.update { it.copy(compassCalibration = "SUCCESSFUL", compass = listOf("NORMAL_MODULUS")) }
                }
                Calibration.IMU -> {
                    val sides = listOf("NOSE_DOWN", "TAIL_DOWN", "LEFT_DOWN", "RIGHT_DOWN", "BOTTOM_DOWN")
                    for (i in sides.indices) { _sensors.update { it.copy(imuCalibration = "CALIBRATING", imuCalibrationPct = i * 20, imuSidesLeft = sides.drop(i)) }; delay(2_000) }
                    _sensors.update { it.copy(imuCalibration = "SUCCESSFUL", imuCalibrationPct = null, imuSidesLeft = null) }
                }
                Calibration.GIMBAL -> {
                    for (pct in 0..100 step 10) { _sensors.update { it.copy(gimbalCalibrating = true, gimbalCalibrationPct = pct) }; delay(400) }
                    _sensors.update { it.copy(gimbalCalibrating = false, gimbalCalibrationPct = null, gimbalCalibrationOk = true) }
                }
            }
        }
    }

    override fun stopCalibration(c: Calibration, done: Done) {
        if (c != Calibration.COMPASS) { done("DJI has no stop for this calibration. Let it finish, or restart the drone."); return }
        calibrating?.cancel(); _sensors.update { it.copy(compassCalibration = "NOT_CALIBRATING", compass = listOf("NORMAL_MODULUS")) }; done(null)
    }

    override fun fineTuneGimbalRoll(deltaDeg: Double, done: Done) {
        _sensors.update { it.copy(gimbalRollFineTuneDeg = ((it.gimbalRollFineTuneDeg ?: 0.0) + deltaDeg).coerceIn(-10.0, 10.0)) }; done(null)
    }

    // ---------------- automated sticks (from the feature fork, for missions) on the pretend drone ----------------

    private val _pilot = MutableStateFlow(PilotInput(sticks = StickPositions.CENTRE))
    private val _failSafe = MutableStateFlow(FailSafe.RETURN_HOME)
    @Volatile private var failSafeReadAt: Long? = null
    /** The demo drone's heartbeat: stops while its pretend link is lost. */
    @Volatile private var stateAt: Long? = null
    private var demoEdges = com.dronesurvey.core.PilotEdges()
    private val _returnHeight = MutableStateFlow<Int?>(DemoSim.RTH_HEIGHT_M.toInt())

    /** Demo-only test controls: a weak or lost link, and the pilot nudging the sticks. */
    /** Demo: the battery drops low and the demo drone starts the drone's own 10-second countdown to return home. */
    fun demoLowBattery(): String? { var e: String? = null; publish { e = sim.startLowBattery() }; return e }
    fun demoWeakLink(on: Boolean) = publish { sim.linkPct = if (on) 20 else 90 }
    fun demoLoseLink(on: Boolean) = publish { sim.linkLost = on }
    fun demoNudgeSticks() {
        synchronized(lock) { demoEdges = demoEdges.copy(stickMoved = true) }
        _pilot.value = PilotInput(sticks = StickPositions(rightY = 0.5))
        scope.launch { delay(800); _pilot.value = PilotInput(sticks = StickPositions.CENTRE) }
    }
    val demoLinkWeak: Boolean get() = synchronized(lock) { sim.linkPct < 50 }
    val demoLinkLost: Boolean get() = synchronized(lock) { sim.linkLost }

    override val sticks: StickLink = object : StickLink {
        override val pilot: StateFlow<PilotInput> = _pilot
        override val failSafe: StateFlow<FailSafe> = _failSafe
        override val failSafeReadAtMs: Long? get() = failSafeReadAt
        // like the real Mavic Air 2's remote: one report, then quiet while nobody moves a stick (Jan 2 2027)
        override val pilotAtMs: Long? = android.os.SystemClock.elapsedRealtime()
        override val stateAtMs: Long? get() = stateAt
        override fun takeEdges(): com.dronesurvey.core.PilotEdges = synchronized(lock) { demoEdges.also { demoEdges = com.dronesurvey.core.PilotEdges() } }
        override fun readVirtualSticks(done: (on: Boolean?, error: String?) -> Unit) {
            val r = synchronized(lock) { if (sim.linkLost) null else sim.sticks != null }
            done(r, if (r == null) "No link to the drone." else null)
        }
        override val returnHeightM: StateFlow<Int?> = _returnHeight
        override fun refreshFailSafe() { _failSafe.value = synchronized(lock) { sim.failSafe }; failSafeReadAt = android.os.SystemClock.elapsedRealtime() }
        override fun setFailSafe(value: FailSafe, done: Done) {
            if (value == FailSafe.UNKNOWN) { done("Pick hover, land or return home."); return }
            publish { sim.failSafe = value }; refreshFailSafe(); done(null)
        }
        override fun armed(on: Boolean) { if (on) publish { sim.holdHere() } }
        override fun setVirtualSticks(on: Boolean, done: Done) { var e: String? = null; publish { e = sim.setVirtualSticks(on) }; done(e) }
        override fun send(command: StickCommand, done: Done) { var e: String? = null; publish { e = sim.sendSticks(command) }; done(e) }
    }
}
