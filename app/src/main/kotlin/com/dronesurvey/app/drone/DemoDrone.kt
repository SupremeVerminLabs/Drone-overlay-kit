package com.dronesurvey.app.drone

import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.DemoSim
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

/**
 * A pretend drone for demo mode. It circles by itself and answers the flight buttons (takeoff, landing with the confirm,
 * return home, the stop buttons), so the whole flow can be practised on the ground. Sends nothing to any aircraft.
 */
class DemoDrone(center: LatLon) : DroneSource {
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
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    private inline fun publish(change: () -> Unit) = synchronized(lock) { change(); _telemetry.value = sim.telemetry() }

    override fun perform(action: FlightAction, done: Done) { var e: String? = null; publish { e = sim.perform(action) }; done(e) }
    override fun shootPhoto(done: Done) = done(null)
    override fun setRecording(on: Boolean, done: Done) { publish { sim.recording = on }; done(null) }
    override fun setCameraMode(mode: CameraMode, done: Done) { publish { sim.cameraMode = mode }; done(null) }
    override fun setGimbalPitch(deg: Double, done: Done) { publish { sim.gimbalPitchDeg = deg.coerceIn(-90.0, 0.0) }; done(null) }
}
