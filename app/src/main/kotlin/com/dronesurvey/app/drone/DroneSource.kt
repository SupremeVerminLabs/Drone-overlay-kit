package com.dronesurvey.app.drone

import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.Telemetry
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

    /** Feature fork: virtual sticks and the signal-loss setting, or null when this drone can't do them. */
    val sticks: StickLink? get() = null
}

data class HandoffInfo(val message: String, val wasFlying: Boolean, val slow: Boolean)

private val NO_HANDOFF: StateFlow<HandoffInfo?> = MutableStateFlow(null)
