package com.dronesurvey.app.drone

import android.content.Context
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.DjiAccount
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.FlySafeAlert
import com.dronesurvey.core.FlySafeLevel
import com.dronesurvey.core.FlyZone
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.ZoneArea
import com.dronesurvey.core.ZoneCategory
import com.dronesurvey.core.ZoneInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A pretend drone for demo mode. It circles by itself and answers the flight buttons (takeoff, landing with the confirm,
 * return home, the stop buttons), so the whole flow can be practised on the ground. Sends nothing to any aircraft.
 */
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
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    /** A pretend DJI notice from the fly-zones panel, so the alert can be practised; it clears itself after [ALERT_MS]. */
    private var pretend: FlySafeAlert? = null
    private var pretendAt = 0L

    private inline fun publish(change: () -> Unit) = synchronized(lock) {
        change()
        if (pretend != null && System.currentTimeMillis() - pretendAt > ALERT_MS) pretend = null
        _telemetry.value = sim.telemetry().copy(flySafe = pretend)
    }

    /** Shows a pretend DJI fly-zone warning on the demo drone only. Nothing is sent anywhere. */
    fun showPretendAlert() = publish {
        pretend = FlySafeAlert(FlySafeLevel.WARNING, "Demo: pretend DJI warning. An authorization zone is nearby; DJI may stop the drone at its edge.",
            heightLimitM = 60, zoneNames = listOf("Demo authorization zone"))
        pretendAt = System.currentTimeMillis()
    }

    // ---- pretend fly zones round the demo centre, one of each kind; unlocking only changes this list ----
    private val _zones = MutableStateFlow(ZoneInfo(zones = pretendZones(center), account = DjiAccount.NOT_SIGNED_IN, demo = true,
        message = "Demo: pretend zones near the demo drone. Real zones come from DJI when a drone is connected."))
    override val zones: StateFlow<ZoneInfo> = _zones
    override fun refreshZones() {}
    override fun signInToDji(context: Context, done: Done) {
        _zones.update { it.copy(account = DjiAccount.SIGNED_IN, message = "Demo: pretend DJI sign-in. Nothing was sent.") }
        done(null)
    }
    override fun unlockZone(id: Int, done: Done) {
        val z = _zones.value.zones.firstOrNull { it.id == id }
        when {
            z == null -> done("That zone isn't in the list any more.")
            !z.canUnlock -> done("Only locked authorization zones can be unlocked.")
            !_zones.value.account.canUnlock -> done("Sign in to DJI first.")
            else -> {
                val until = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(System.currentTimeMillis() + 3 * 86_400_000L))
                _zones.update { info -> info.copy(zones = info.zones.map { if (it.id == id) it.copy(unlockedUntil = "$until (demo)") else it },
                    message = "Demo: nothing sent. The pretend zone shows as unlocked here only.") }
                done(null)
            }
        }
    }

    override fun perform(action: FlightAction, done: Done) { var e: String? = null; publish { e = sim.perform(action) }; done(e) }
    override fun shootPhoto(done: Done) = done(null)
    override fun setRecording(on: Boolean, done: Done) { publish { sim.recording = on }; done(null) }
    override fun setCameraMode(mode: CameraMode, done: Done) { publish { sim.cameraMode = mode }; done(null) }
    override fun setGimbalPitch(deg: Double, done: Done) { publish { sim.gimbalPitchDeg = deg.coerceIn(-90.0, 0.0) }; done(null) }

    companion object {
        private const val ALERT_MS = 30_000L

        /** Outside the demo drone's 120 m circle, so the pretend flight never flies into one. */
        fun pretendZones(c: LatLon): List<FlyZone> {
            val authCentre = Geo.fromEastNorth(c, 0.0, 700.0)
            val square = listOf(-200.0 to -150.0, 200.0 to -150.0, 200.0 to 150.0, -200.0 to 150.0).map { (e, n) -> Geo.fromEastNorth(authCentre, e, n) }
            return listOf(
                FlyZone(-1, "Demo restricted zone", ZoneCategory.RESTRICTED, Geo.fromEastNorth(c, 0.0, -1600.0), 500.0),
                FlyZone(-2, "Demo authorization zone", ZoneCategory.AUTHORIZATION, authCentre, 250.0, listOf(ZoneArea.Polygon(square, 60))),
                FlyZone(-3, "Demo enhanced warning zone", ZoneCategory.ENHANCED_WARNING, Geo.fromEastNorth(c, -900.0, 0.0), 250.0),
                FlyZone(-4, "Demo warning zone", ZoneCategory.WARNING, Geo.fromEastNorth(c, 450.0, 0.0), 150.0),
            )
        }
    }
}
