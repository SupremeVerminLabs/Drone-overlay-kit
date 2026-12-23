package com.dronesurvey.app.drone

import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.DemoFlight
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** A pretend drone circling a point, so the map, camera footprint and AR pins can be tried with no aircraft. Sends nothing. */
class DemoDrone(center: LatLon) : DroneSource {
    private val flight = DemoFlight(center)
    private val _telemetry = MutableStateFlow(flight.at(0.0))
    override val telemetry: StateFlow<Telemetry> = _telemetry
    override val status: StateFlow<String> = MutableStateFlow("Demo mode: a pretend drone circling. Nothing is sent to any aircraft.")
    override val hasLiveVideo = false

    @Volatile private var pitch = -35.0
    @Volatile private var mode = CameraMode.VIDEO
    @Volatile private var recording = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        val t0 = System.nanoTime()
        job = scope.launch {
            while (isActive) {
                val t = (System.nanoTime() - t0) / 1e9
                _telemetry.value = flight.at(t, pitch, mode).copy(recording = recording)
                delay(100)
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    override fun perform(action: FlightAction, done: Done) = done("Demo mode: \"${action.label}\" is not sent anywhere.")
    override fun shootPhoto(done: Done) = done(null)
    override fun setRecording(on: Boolean, done: Done) { recording = on; done(null) }
    override fun setCameraMode(mode: CameraMode, done: Done) { this.mode = mode; done(null) }
    override fun setGimbalPitch(deg: Double, done: Done) { pitch = deg.coerceIn(-90.0, 0.0); done(null) }
}
