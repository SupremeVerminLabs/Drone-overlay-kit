package com.dronesurvey.app.drone

import android.content.Context
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.ZoneInfo
import kotlinx.coroutines.flow.MutableStateFlow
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

    /** While the remote is handed to another app (DJI Fly) or being taken back: what to tell the pilot. Null otherwise. */
    val handoff: StateFlow<HandoffInfo?> get() = NO_HANDOFF
    /** The app went to the background: let go of the remote so DJI Fly can use it. Sends nothing to the drone. */
    fun leave() {}
    /** The app is back in front: ask for the remote again. Sends nothing to the drone. */
    fun back() {}

    /** DJI fly zones near the drone (or the phone), the pilot's DJI account, and anything to say about them. */
    val zones: StateFlow<ZoneInfo> get() = NO_ZONES
    /** Asks for the zones nearby again (and which are unlocked on this drone). Changes nothing on the drone. */
    fun refreshZones() {}
    /** Opens DJI's own sign-in page; the pilot types their password there and this app never sees it. */
    fun signInToDji(context: Context, done: Done) = done("DJI sign-in isn't available here.")
    /** Unlocks one authorization zone with the pilot's DJI account. The screen only calls this after a hold-to-confirm. */
    fun unlockZone(id: Int, done: Done) = done("Unlocking isn't available here.")
}

data class HandoffInfo(val message: String, val wasFlying: Boolean, val slow: Boolean)

private val NO_ZONES: StateFlow<ZoneInfo> = MutableStateFlow(ZoneInfo(supported = false, message = "No fly-zone list for this drone."))
private val NO_HANDOFF: StateFlow<HandoffInfo?> = MutableStateFlow(null)
