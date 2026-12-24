package com.dronesurvey.app.drone

import com.dronesurvey.core.CameraMode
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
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
                if (!sim.linkLost) stateAt = android.os.SystemClock.elapsedRealtime()
                if (_zones.value.notices.isNotEmpty()) _zones.update { it.copy(notices = FlyZones.merge(it.notices, null, System.currentTimeMillis())) }
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    private inline fun publish(change: () -> Unit) = synchronized(lock) { change(); _telemetry.value = sim.telemetry() }

    override fun perform(action: FlightAction, done: Done) { var e: String? = null; publish { e = sim.perform(action) }; done(e) }
    override fun shootPhoto(done: Done) = done(null)
    override fun setRecording(on: Boolean, done: Done) { publish { sim.recording = on }; done(null) }
    override fun setCameraMode(mode: CameraMode, done: Done) { publish { sim.cameraMode = mode }; done(null) }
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

    override fun setGimbalPitch(deg: Double, done: Done) { publish { sim.gimbalPitchDeg = deg.coerceIn(-90.0, 0.0) }; done(null) }

    // ---------------- feature fork: automated sticks on the pretend drone ----------------

    private val _pilot = MutableStateFlow(PilotInput(sticks = StickPositions.CENTRE))
    private val _failSafe = MutableStateFlow(FailSafe.RETURN_HOME)
    @Volatile private var failSafeReadAt: Long? = null
    /** The demo drone's heartbeat: stops while its pretend link is lost. */
    @Volatile private var stateAt: Long? = null
    private var demoEdges = com.dronesurvey.core.PilotEdges()
    private val _returnHeight = MutableStateFlow<Int?>(DemoSim.RTH_HEIGHT_M.toInt())

    /** Demo-only test controls: a weak or lost link, and the pilot nudging the sticks. */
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
        // the pretend remote always reports its sticks (centred unless nudged)
        override val pilotAtMs: Long? get() = android.os.SystemClock.elapsedRealtime()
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
