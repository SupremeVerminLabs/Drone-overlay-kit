package com.dronesurvey.app.drone

import android.app.Activity
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.Calibration
import com.dronesurvey.core.SensorReadings
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.FlyZoneView
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.SurveyRecords
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Result of a command: null message means it went through. */
typealias Done = (error: String?) -> Unit

/** A drone the screen can show and command: the real DJI one or the demo one. */
interface DroneSource {
    val telemetry: StateFlow<Telemetry>
    /** One line about the link: "Connected to DJI Mini 2", "Plug in the remote", "No DJI app key in this build"... */
    val status: StateFlow<String>
    val hasLiveVideo: Boolean

    /** Sends a flight action. The screen only calls this after the person confirmed it on screen. */
    fun perform(action: FlightAction, done: Done)
    fun shootPhoto(done: Done)
    fun setRecording(on: Boolean, done: Done)
    fun setCameraMode(mode: CameraMode, done: Done)
    /** Gimbal tilt in degrees: 0 level, -90 straight down. */
    fun setGimbalPitch(deg: Double, done: Done)

    /** Stops a Timed shot (interval) series. */
    fun stopShootPhoto(done: Done) = done(null)

    /** The camera's photo and video settings: current values, what this drone has, and why anything is greyed. */
    val camera: StateFlow<CameraState> get() = NO_CAMERA
    /** The drone's brightness histogram (bins, dark to bright) while Histogram is on; null otherwise. */
    val histogram: StateFlow<IntArray?> get() = NO_HISTOGRAM
    /** Changes one camera setting. The screen calls this only when the pilot picks a value in the camera settings panel. */
    fun setCameraSetting(key: CamKey, value: String, done: Done) = done("No camera connected.")
    /** Asks the drone for its current camera settings again. */
    fun refreshCamera() {}

    /** While the remote is handed to another app (DJI Fly) or being taken back: what to tell the pilot. Null otherwise. */
    val handoff: StateFlow<HandoffInfo?> get() = NO_HANDOFF
    /** The app went to the background: let go of the remote so DJI Fly can use it. Sends nothing to the drone. */
    fun leave() {}
    /** The app is back in front: ask for the remote again. Sends nothing to the drone. */
    fun back() {}
    /** The remote is plugged in but another app (almost always DJI Fly) still holds it, so the screen offers to close it. */
    val remoteBusy: StateFlow<Boolean> get() = NOT_BUSY
    /**
     * The remote is plugged in but Android hasn't let this app use it yet (another app, usually DJI Fly, was picked in
     * Android's "Open with" prompt). [requestRemote] asks Android for it: one Allow tap, no replugging.
     */
    val remoteNeedsPermission: StateFlow<Boolean> get() = NOT_BUSY
    /** Asks Android to let this app use the plugged-in remote. Sends nothing to the drone. */
    fun requestRemote() {}

    /** Virtual sticks and the signal-loss setting (automated sticks for missions), or null when this drone can't do them. */
    val sticks: StickLink? get() = null
    // ---- DJI fly zones (GEO). Shown and acknowledged, never hidden or switched off. ----
    /** Zones nearby, DJI's fly-zone messages and the pilot's DJI account. */
    val flyZones: StateFlow<FlyZoneView> get() = NO_ZONES
    /** Reads the zones round [at] (the drone, or the phone before the drone is linked). Sends nothing to the drone. */
    fun refreshZones(at: LatLon) {}
    /**
     * Unlocks one zone DJI lets a pilot unlock, for the pilot's DJI account and this drone. The screen calls this only after
     * the pilot read and tapped DJI's unlock statement themselves.
     */
    fun unlockZone(zoneId: Int, done: Done) = done("Fly-zone unlocks aren't available here.")
    /** Opens DJI's own sign-in page. The password goes to DJI, never to this app. */
    fun signIn(activity: Activity, done: Done) = done("DJI sign-in isn't available here.")
    fun signOut(done: Done) = done(null)
    /** Fetches the custom unlocks (from DJI's unlock website) for this drone and loads them onto it. */
    fun loadCustomUnlocks(done: Done) = done("Custom unlocks aren't available here.")
    /** Switches one custom unlock on (or all off with on = false). Only one can be on at a time; DJI's rule. */
    fun setCustomUnlock(id: Int, on: Boolean, done: Done) = done("Custom unlocks aren't available here.")
    /** Demo only: makes up a DJI fly-zone message so the warning panel can be tried. */
    fun sampleZoneWarning() {}

    /** Each photo or video file the drone's camera saves, as the drone reports it (for the survey log). Only read; nothing is sent. */
    val mediaFiles: SharedFlow<DroneMediaFile> get() = NO_FILES

    /**
     * After landing, for the field check: reads the drone's small preview (DJI's 960 x 540) of each photo file in [names]
     * from its card, one at a time, and gives [onPreview] the file name and the preview's [sharpnessOf] score (null when
     * the file wasn't found or the preview didn't come). The camera goes into playback while it reads and back to shooting
     * afterwards. Refused while flying. Nothing else is sent; no file is copied, changed or deleted. Callbacks on the main thread.
     */
    fun fetchPhotoPreviews(names: List<String>, onPreview: (name: String, sharpness: Double?) -> Unit, done: Done) =
        done("This drone can't show its photos to the app.")

    // ---- sensor check (core/SensorHealth.kt). Reading only, except the calibrations, which go through DJI's own calls. ----
    /** What the compass, IMU, downward sensor and gimbal report about themselves, and DJI's own diagnostics. */
    val sensors: StateFlow<SensorReadings> get() = NO_SENSORS
    /** Starts one of DJI's calibrations. The screen calls this only after the pilot read its steps and tapped Start, on the ground. */
    fun startCalibration(c: Calibration, done: Done) = done("This drone can't be calibrated from the app.")
    /** Stops a running calibration (DJI has a stop call only for the compass). */
    fun stopCalibration(c: Calibration, done: Done) = done("This calibration can't be stopped from the app.")
    /** Nudges the gimbal's roll trim by [deltaDeg] (DJI's fine tune), when the pilot taps it. */
    fun fineTuneGimbalRoll(deltaDeg: Double, done: Done) = done("This drone's gimbal roll can't be adjusted from the app.")
    /** The drone's video going out live to an RTMP server ([com.dronesurvey.core.LiveStream]). Nothing is sent to the drone. */
    val liveStream: StateFlow<com.dronesurvey.core.LiveStreamState> get() = NO_STREAM
    /** Starts sending the live video to [url] (already checked). Callbacks on the main thread. */
    fun startLiveStream(url: String, done: Done) = done("Live streaming needs a DJI drone connected.")
    fun stopLiveStream() {}
}

/** The blur score ([Sharpness.score]) of a photo preview, scaled to DJI's 960 px preview width so scores compare. */
fun sharpnessOf(bmp: android.graphics.Bitmap): Double {
    val b = if (bmp.width > 960) android.graphics.Bitmap.createScaledBitmap(bmp, 960, (bmp.height * 960.0 / bmp.width).toInt().coerceAtLeast(1), true) else bmp
    val px = IntArray(b.width * b.height)
    b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
    return com.dronesurvey.core.Sharpness.score(com.dronesurvey.core.Sharpness.luminance(px), b.width, b.height)
}

/** A file the drone's camera just saved: its name on the drone's card, DJI's file index, and whether it is a photo or a video. */
data class DroneMediaFile(val name: String, val index: Int?, val kind: SurveyRecords.FileKind)

data class HandoffInfo(val message: String, val wasFlying: Boolean, val slow: Boolean)

private val NO_ZONES: StateFlow<FlyZoneView> = MutableStateFlow(FlyZoneView())
private val NO_HANDOFF: StateFlow<HandoffInfo?> = MutableStateFlow(null)
private val NO_CAMERA: StateFlow<CameraState> = MutableStateFlow(CameraState())
private val NO_HISTOGRAM: StateFlow<IntArray?> = MutableStateFlow(null)
private val NOT_BUSY: StateFlow<Boolean> = MutableStateFlow(false)
private val NO_FILES: SharedFlow<DroneMediaFile> = MutableSharedFlow()
private val NO_SENSORS: StateFlow<SensorReadings> = MutableStateFlow(SensorReadings())
private val NO_STREAM: StateFlow<com.dronesurvey.core.LiveStreamState> = MutableStateFlow(com.dronesurvey.core.LiveStreamState())
