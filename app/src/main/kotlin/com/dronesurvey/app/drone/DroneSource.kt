package com.dronesurvey.app.drone

import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.Telemetry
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
}
