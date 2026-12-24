package com.dronesurvey.app.fork

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.util.Log
import com.dronesurvey.app.drone.Done
import com.dronesurvey.app.drone.DroneSource
import com.dronesurvey.app.drone.StickLink
import com.dronesurvey.core.AutoStickGuard
import com.dronesurvey.core.FailSafe
import com.dronesurvey.core.PilotInput
import com.dronesurvey.core.StickCommand
import com.dronesurvey.core.StickInput
import com.dronesurvey.core.StickMove
import com.dronesurvey.core.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the screen shows about automated sticks. */
data class AutoSticksView(
    val state: AutoStickGuard.State = AutoStickGuard.State.Off,
    /** Where the next move will push the sticks (shown during the warning), or null. */
    val preview: StickCommand? = null,
    /** What is being sent to the drone right now (zero during the warning). */
    val live: StickCommand = StickCommand.ZERO,
    val countdownSec: Int? = null,
    /** Seconds the link has been weak, while holding. */
    val weakForSec: Int? = null,
    val pilot: PilotInput = PilotInput(),
    val failSafe: FailSafe = FailSafe.UNKNOWN,
    /** Why arming or starting isn't possible right now; null when it is. */
    val armBlock: String? = null,
    val startBlock: String? = null,
    val supported: Boolean = false,
    /** The last error or notice for the pilot. */
    val message: String? = null,
    /** The drone's return-home height above takeoff, metres, if read. */
    val returnHeightM: Int? = null,
    /** True when virtual sticks didn't switch off within a second: the pilot should flip the mode switch to Sport and back. */
    val escapeHint: Boolean = false,
) {
    val on: Boolean get() = state !is AutoStickGuard.State.Off
    val active: Boolean get() = when (state) {
        is AutoStickGuard.State.Countdown, is AutoStickGuard.State.Starting, is AutoStickGuard.State.Moving,
        is AutoStickGuard.State.Braking, is AutoStickGuard.State.Holding -> true
        else -> false
    }
}

/**
 * Runs [AutoStickGuard] about 10 times a second and does what it says: virtual sticks on or off, and the stick commands.
 * Off at every app start (not saved). Everything that starts motion is a pilot's press on screen; everything else only
 * stops it. If this loop stops for any reason, DJI's drones hover once commands stop arriving.
 */
class AutoSticksController(
    private val scope: CoroutineScope,
    private val source: StateFlow<DroneSource>,
    private val telemetry: StateFlow<Telemetry>,
) {
    private val guard = AutoStickGuard()
    private val _view = MutableStateFlow(AutoSticksView())
    val view: StateFlow<AutoSticksView> = _view

    @Volatile var appInFront = true
    private var boundTo: DroneSource? = null
    /** What the drone last confirmed for virtual stick mode, and whether a change is waiting for its answer. */
    private var vsOn = false
    private var vsPending = false
    private var sendPending = false
    private var vsAskedAt = 0L
    private var sendAt = 0L
    /** When the last stick command went out; after a gap the next one is zero (spec S7). */
    private var lastSentAt = 0L
    /** Since when virtual sticks have been wanted off while still on (spec S10), or 0. */
    private var offWantedSince = 0L
    /** The drone's state and when it last changed: the heartbeat (spec S12). */
    private var lastT: Telemetry? = null
    private var lastTChangeAt = 0L
    private var lastFailSafeRefresh = 0L
    private var lastBeepSec: Int? = null
    private val tone: ToneGenerator? by lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull() }
    private var message: String? = null

    private val link: StickLink? get() = source.value.sticks
    private fun now() = SystemClock.elapsedRealtime()

    init {
        scope.launch {
            while (isActive) {
                runCatching { step() }.onFailure { Log.e(TAG, "step", it); guard.fault("App error: ${it.message}", now()) }
                delay(TICK_MS)
            }
        }
    }

    private fun input(): StickInput {
        val l = link
        val n = now()
        val t = telemetry.value
        if (t != lastT) { lastT = t; lastTChangeAt = n }
        return StickInput(
            t = t, pilot = l?.pilot?.value ?: PilotInput(), failSafe = l?.failSafe?.value ?: FailSafe.UNKNOWN,
            appInFront = appInFront, supported = l != null, stateAgeMs = n - lastTChangeAt,
            failSafeAgeMs = l?.failSafeReadAtMs?.let { n - it },
            // DJI's FlySafe messages live in the fly-zone view now; they expire there once DJI stops repeating them
            flyZoneNotice = source.value.flyZones.value.notices.firstOrNull()?.djiText,
        )
    }

    private fun step() {
        val src = source.value
        // demo on or off, or a different drone: whatever was going on stops (and locks if it was moving)
        if (src !== boundTo) {
            val old = boundTo
            boundTo = src
            if (old != null) {
                if (vsOn || vsPending) old.sticks?.setVirtualSticks(false) {}
                vsOn = false; vsPending = false
                if (guard.active) guard.fault("Switched between demo and the real drone.", now()) else guard.disarm()
            }
            src.sticks?.refreshFailSafe()
        }
        val l = link
        val n = now()
        // keep the signal-loss setting read back fresh while the feature is on and nothing is moving (spec S2)
        if (guard.state !is AutoStickGuard.State.Off && !guard.active && n - lastFailSafeRefresh > FAILSAFE_REFRESH_MS) {
            lastFailSafeRefresh = n; l?.refreshFailSafe()
        }
        val inp = input()
        val wasArmed = guard.state is AutoStickGuard.State.Armed || guard.active
        val out = guard.tick(inp, n)

        // a drone that stops answering: stick commands that get no answer end the move; a mode change is asked again
        if (sendPending && n - sendAt > NO_ANSWER_MS) { sendPending = false; guard.fault("The drone stopped answering stick commands.", n) }
        if (vsPending && n - vsAskedAt > 3 * NO_ANSWER_MS) vsPending = false

        if (l != null) {
            // virtual stick mode: only change it when no earlier change is waiting for the drone's answer
            if (out.virtualSticks != vsOn && !vsPending) {
                val want = out.virtualSticks
                // stop first: a zero command, then let go of virtual sticks (spec S8)
                if (!want) l.send(StickCommand.ZERO) {}
                vsPending = true; vsAskedAt = n
                l.setVirtualSticks(want, onMain { e ->
                    vsPending = false
                    if (e == null) { vsOn = want; guard.virtualSticksConfirmed(want, now()) }
                    else if (want) { message = "Virtual sticks: $e"; guard.fault("The drone refused virtual sticks: $e", now()) }
                    else Log.w(TAG, "virtual sticks off failed: $e (trying again)")
                })
            }
            // after any gap in the stream, the first command is zero, never an old one (spec S7)
            val cmd = out.send?.let { if (n - lastSentAt > STREAM_GAP_MS) StickCommand.ZERO else it }
            if (cmd != null && vsOn && out.virtualSticks && !sendPending) {
                sendPending = true; sendAt = n; lastSentAt = n
                l.send(cmd, onMain { e ->
                    sendPending = false
                    if (e != null) { message = "Stick command: $e"; guard.fault("A stick command failed: $e", now()) }
                })
            }
        }
        // virtual sticks that won't switch off: tell the pilot how to take the sticks back (spec S10)
        offWantedSince = if (!out.virtualSticks && vsOn) (if (offWantedSince == 0L) n else offWantedSince) else 0L
        beep(n)
        val armedNow = guard.state is AutoStickGuard.State.Armed || guard.active
        if (armedNow != wasArmed) l?.armed(armedNow)
        publish(inp, n)
    }

    private fun publish(inp: StickInput = input(), n: Long = now()) {
        val s = guard.state
        val live = if (vsOn && (s is AutoStickGuard.State.Moving)) s.move.command else StickCommand.ZERO
        _view.value = AutoSticksView(
            state = s, preview = guard.preview(), live = live, countdownSec = guard.countdownLeftSec(n),
            weakForSec = (s as? AutoStickGuard.State.Holding)?.let { ((n - it.weakSinceMs) / 1000).toInt() },
            pilot = inp.pilot, failSafe = inp.failSafe, armBlock = guard.armBlock(inp), startBlock = guard.startBlock(inp),
            supported = inp.supported, message = message, returnHeightM = link?.returnHeightM?.value,
            escapeHint = offWantedSince != 0L && n - offWantedSince > RELEASE_CHECK_MS,
        )
    }

    /** A short beep each second of the warning and a long one as the move starts (spec S4: count down with sound). */
    private fun beep(n: Long) {
        val sec = guard.countdownLeftSec(n)
        if (sec != null && sec != lastBeepSec) runCatching { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }
        if (sec == null && lastBeepSec != null && guard.state is AutoStickGuard.State.Starting) runCatching { tone?.startTone(ToneGenerator.TONE_PROP_ACK, 400) }
        lastBeepSec = sec
    }

    /** Runs a drone callback's result on this controller's (main) scope. */
    private fun onMain(f: (String?) -> Unit): Done = { e -> scope.launch { f(e) } }

    // ---------------- the pilot's presses ----------------

    fun turnOn() { message = null; guard.turnOn(); link?.refreshFailSafe(); publish() }
    fun turnOff() { guard.turnOff(); message = null; link?.armed(false); publish() }
    fun arm(): String? = guard.arm(now(), input()).also { message = it; if (it == null) link?.armed(true); publish() }
    fun disarm() { guard.disarm(); link?.armed(false); publish() }
    fun start(plan: List<StickMove>): String? = guard.start(plan, now(), input()).also { message = it; publish() }
    /** STOP: hover now. Always allowed, never needs a hold. */
    fun stop() { guard.stop(); link?.armed(false); publish() }
    fun clearLock(): String? = guard.clearLock().also { message = it; publish() }
    fun refreshFailSafe() = link?.refreshFailSafe()
    fun setFailSafe(value: FailSafe, done: Done) {
        val l = link ?: run { done("No drone connected."); return }
        l.setFailSafe(value, onMain { e -> done(e); publish() })
    }

    /** The app left the screen: anything in progress stops and locks on the next tick. */
    fun appLeft() { appInFront = false }
    fun appBack() { appInFront = true }

    companion object {
        private const val TAG = "DroneSurvey/AutoSticks"
        /** 10 times a second: inside DJI's 5 to 25 Hz. */
        const val TICK_MS = 100L
        const val NO_ANSWER_MS = 1_000L
        const val STREAM_GAP_MS = 300L
        const val RELEASE_CHECK_MS = 1_000L
        const val FAILSAFE_REFRESH_MS = 5_000L
    }
}
