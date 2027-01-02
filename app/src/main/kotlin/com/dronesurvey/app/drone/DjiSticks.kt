package com.dronesurvey.app.drone

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.dronesurvey.core.DjiVirtualStick
import com.dronesurvey.core.FailSafe
import com.dronesurvey.core.PilotEdges
import com.dronesurvey.core.PilotInput
import com.dronesurvey.core.StickCommand
import com.dronesurvey.core.StickPositions
import dji.common.error.DJIError
import dji.common.flightcontroller.ConnectionFailSafeBehavior
import dji.common.flightcontroller.virtualstick.FlightControlData
import dji.common.flightcontroller.virtualstick.FlightCoordinateSystem
import dji.common.flightcontroller.virtualstick.RollPitchControlMode
import dji.common.flightcontroller.virtualstick.VerticalControlMode
import dji.common.flightcontroller.virtualstick.YawControlMode
import dji.common.remotecontroller.HardwareState
import dji.common.util.CommonCallbacks
import dji.sdk.products.Aircraft
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Feature fork: DJI Mobile SDK v4 virtual sticks and the signal-loss setting for the real drone. Signatures checked against
 * dji-sdk-provided 4.18 (javap, Dec 24). DJI's docs: waypoint missions aren't supported on Mini 2 or Mavic Air 2, so this is
 * the only way the app can move them; virtual stick commands must come 5 to 25 times a second, or the drone hovers; the
 * signal-loss setting (ConnectionFailSafeBehavior) is supported on Mini 2 and Mavic Air 2.
 *
 * Nothing here runs by itself: [com.dronesurvey.app.fork.AutoSticksController] calls it after the pilot's presses. Not yet
 * tried on a real drone or in DJI's simulator.
 */
internal object DjiSticks : StickLink {
    private const val TAG = "DroneSurvey/Sticks"
    private val main = Handler(Looper.getMainLooper())

    private val _pilot = MutableStateFlow(PilotInput())
    override val pilot: StateFlow<PilotInput> = _pilot
    private val _failSafe = MutableStateFlow(FailSafe.UNKNOWN)
    override val failSafe: StateFlow<FailSafe> = _failSafe
    @Volatile override var failSafeReadAtMs: Long? = null; private set
    private val _returnHeight = MutableStateFlow<Int?>(null)
    override val returnHeightM: StateFlow<Int?> = _returnHeight

    @Volatile override var pilotAtMs: Long? = null; private set
    @Volatile override var stateAtMs: Long? = null; private set
    @Volatile override var sticksSeen = false; private set
    private var edges = PilotEdges()
    private var lastSwitch: String? = null
    private var lastPause = false
    private var lastHome = false
    @Volatile private var listener: (() -> Unit)? = null

    /** The connection session the callbacks belong to (DjiDrone's), so an older link's callbacks are ignored. */
    @Volatile private var session = -1

    /** DjiDrone's flight-controller callback arrived for session [s]: the heartbeat (pack 05 P0: receipt, not change). */
    fun heartbeat(s: Int) { if (s == session) stateAtMs = SystemClock.elapsedRealtime() }

    override fun takeEdges(): PilotEdges = synchronized(this) { edges.also { edges = PilotEdges() } }

    override fun onLinkChange(listener: (() -> Unit)?) { this.listener = listener }

    /** Called by DjiDrone.bind on each (re)bind. Reads only: the remote's sticks and buttons, and the signal-loss setting. */
    fun attach(ac: Aircraft, s: Int) {
        val fresh = s != session
        session = s
        runCatching {
            ac.remoteController?.setHardwareStateCallback(HardwareState.HardwareStateCallback { hs ->
                if (session != s) return@HardwareStateCallback
                val l = hs.leftStick; val r = hs.rightStick
                val sticks = if (l != null && r != null) StickPositions.fromDji(l.horizontalPosition, l.verticalPosition, r.horizontalPosition, r.verticalPosition) else null
                val pause = hs.pauseButton?.isClicked == true
                val home = hs.goHomeButton?.isClicked == true
                val sw = hs.flightModeSwitch?.name
                // latch every edge at receipt; the controller takes them once per tick
                synchronized(this) {
                    edges = PilotEdges(
                        pause = edges.pause || (pause && !lastPause),
                        goHome = edges.goHome || (home && !lastHome),
                        switchChanged = edges.switchChanged || (sw != null && lastSwitch != null && sw != lastSwitch),
                        stickMoved = edges.stickMoved || (sticks != null && sticks.maxAbs > com.dronesurvey.core.AutoStickGuard.PILOT_DEADBAND),
                    )
                    lastPause = pause; lastHome = home; if (sw != null) lastSwitch = sw
                }
                if (sticks != null) pilotAtMs = SystemClock.elapsedRealtime()
                if (sticks != null && sticks.maxAbs > com.dronesurvey.core.AutoStickGuard.PILOT_DEADBAND) sticksSeen = true
                _pilot.value = PilotInput(sticks, pause, home, sw)
            })
        }.onFailure { Log.w(TAG, "remote hardware state", it) }
        if (fresh) { pilotAtMs = null; stateAtMs = null; sticksSeen = false; listener?.invoke() }
        if (fresh) { _failSafe.value = FailSafe.UNKNOWN; failSafeReadAtMs = null; _returnHeight.value = null; refreshFailSafe() }
    }

    /** The link ended: nothing from it counts any more. */
    fun detach() {
        session = -1
        pilotAtMs = null; stateAtMs = null; sticksSeen = false
        synchronized(this) { edges = PilotEdges(); lastSwitch = null; lastPause = false; lastHome = false }
        listener?.invoke()
        _pilot.value = PilotInput()
        _failSafe.value = FailSafe.UNKNOWN
        failSafeReadAtMs = null
        _returnHeight.value = null
    }

    override fun refreshFailSafe() {
        val fc = DjiDrone.flightControllerNow() ?: return
        val s = session
        runCatching {
            fc.getConnectionFailSafeBehavior(object : CommonCallbacks.CompletionCallbackWith<ConnectionFailSafeBehavior> {
                override fun onSuccess(v: ConnectionFailSafeBehavior?) {
                    if (s != session) return
                    _failSafe.value = fromDji(v)
                    failSafeReadAtMs = if (_failSafe.value == FailSafe.UNKNOWN) null else SystemClock.elapsedRealtime()
                }
                override fun onFailure(e: DJIError?) { Log.w(TAG, "read fail-safe: ${e?.description}") }
            })
            // read only: shown beside "Return home", since a return height under the treetops is the danger there
            fc.getGoHomeHeightInMeters(object : CommonCallbacks.CompletionCallbackWith<Int> {
                override fun onSuccess(v: Int?) { if (s == session) _returnHeight.value = v }
                override fun onFailure(e: DJIError?) { Log.w(TAG, "read return height: ${e?.description}") }
            })
        }.onFailure { Log.w(TAG, "read fail-safe", it) }
    }

    override fun setFailSafe(value: FailSafe, done: Done) {
        val fc = DjiDrone.flightControllerNow() ?: run { done("No flight controller connected."); return }
        val v = when (value) {
            FailSafe.HOVER -> ConnectionFailSafeBehavior.HOVER
            FailSafe.LAND -> ConnectionFailSafeBehavior.LANDING
            FailSafe.RETURN_HOME -> ConnectionFailSafeBehavior.GO_HOME
            FailSafe.UNKNOWN -> { done("Pick hover, land or return home."); return }
        }
        runCatching {
            fc.setConnectionFailSafeBehavior(v, CommonCallbacks.CompletionCallback<DJIError> { e -> main.post { done(e?.description); refreshFailSafe() } })
        }.onFailure { done(it.message ?: it.javaClass.simpleName) }
    }

    override fun setVirtualSticks(on: Boolean, done: Done) {
        val fc = DjiDrone.flightControllerNow() ?: run { done("No flight controller connected."); return }
        val s = session
        try {
            if (on) {
                // velocity commands in the drone's own frame; DJI resets these to angle / ground when the link reconnects
                fc.setRollPitchControlMode(RollPitchControlMode.VELOCITY)
                fc.setYawControlMode(YawControlMode.ANGULAR_VELOCITY)
                fc.setVerticalControlMode(VerticalControlMode.VELOCITY)
                fc.setRollPitchCoordinateSystem(FlightCoordinateSystem.BODY)
                // with good GPS, holds against the wind while hovering (DJI docs)
                fc.setVirtualStickAdvancedModeEnabled(true)
            }
            fc.setVirtualStickModeEnabled(on, CommonCallbacks.CompletionCallback<DJIError> { e ->
                main.post {
                    when {
                        s != session -> done("The link changed before the drone answered.")
                        e != null -> done(e.description)
                        on && !runCatching { fc.isVirtualStickControlModeAvailable }.getOrDefault(false) -> {
                            runCatching { fc.setVirtualStickModeEnabled(false, null) }
                            done("DJI says virtual sticks can't be used right now. Check the remote's flight mode switch is on Normal.")
                        }
                        else -> done(null)
                    }
                }
            })
        } catch (t: Throwable) {
            Log.e(TAG, "virtual sticks $on", t)
            done(t.message ?: t.javaClass.simpleName)
        }
    }

    override fun readVirtualSticks(done: (on: Boolean?, error: String?) -> Unit) {
        val fc = DjiDrone.flightControllerNow() ?: run { done(null, "No flight controller connected."); return }
        val s = session
        runCatching {
            fc.getVirtualStickModeEnabled(object : CommonCallbacks.CompletionCallbackWith<Boolean> {
                override fun onSuccess(v: Boolean?) { main.post { if (s != session) done(null, "The link changed.") else done(v, if (v == null) "No answer." else null) } }
                override fun onFailure(e: DJIError?) { main.post { done(null, e?.description ?: "Read failed.") } }
            })
        }.onFailure { done(null, it.message ?: it.javaClass.simpleName) }
    }

    override fun send(command: StickCommand, done: Done) {
        val fc = DjiDrone.flightControllerNow() ?: run { done("No flight controller connected."); return }
        val v = DjiVirtualStick.of(command)
        val s = session
        try {
            fc.sendVirtualStickFlightControlData(FlightControlData(v.pitch, v.roll, v.yaw, v.verticalThrottle), CommonCallbacks.CompletionCallback<DJIError> { e ->
                if (e != null || s != session) main.post { done(if (s != session) "The link changed." else e?.description) }
                else done(null)
            })
        } catch (t: Throwable) {
            done(t.message ?: t.javaClass.simpleName)
        }
    }

    private fun fromDji(v: ConnectionFailSafeBehavior?): FailSafe = when (v) {
        ConnectionFailSafeBehavior.HOVER -> FailSafe.HOVER
        ConnectionFailSafeBehavior.LANDING -> FailSafe.LAND
        ConnectionFailSafeBehavior.GO_HOME -> FailSafe.RETURN_HOME
        else -> FailSafe.UNKNOWN
    }
}
