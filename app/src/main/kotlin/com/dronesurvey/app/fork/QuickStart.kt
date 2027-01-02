package com.dronesurvey.app.fork

import com.dronesurvey.app.drone.DroneSource
import com.dronesurvey.core.Authority
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.TakeoffChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Where a one-tap mission stands, for the flight screen's bar. */
data class QuickView(
    val phase: Phase = Phase.IDLE,
    /** Why it stopped, or the last thing said about it. */
    val line: String? = null,
) {
    enum class Phase { IDLE, TAKING_OFF, GETTING_READY, FLYING, DONE, STOPPED }
    val active: Boolean get() = phase == Phase.TAKING_OFF || phase == Phase.GETTING_READY || phase == Phase.FLYING
}

/**
 * One-tap mission start (core/MissionQuickStart.kt): what the Start mission card's hold sets going. It starts the mission's
 * route (taking the drone's real takeoff into account), turns automated sticks on, takes off with DJI's own take-off if the drone
 * is on the ground, waits for the arming checks, then hands over to [AutoSticksController.startQuick], which flies the approach
 * and every leg after it. Nothing here moves the drone by itself: the controller's guard decides, and STOP or any stick touch ends it.
 */
class QuickStartRunner(
    private val scope: CoroutineScope,
    private val source: StateFlow<DroneSource>,
    private val telemetry: StateFlow<Telemetry>,
    private val missions: MissionFeatures,
    private val sticks: AutoSticksController,
) {
    private val _view = MutableStateFlow(QuickView())
    val view: StateFlow<QuickView> = _view
    private var job: Job? = null

    init {
        // also while taking off or getting ready: the pilot's touch, STOP, leaving the app or a new link ends it there too
        sticks.onQuickEnd = { done, why ->
            if (_view.value.active) { job?.cancel(); job = null; _view.value = QuickView(if (done) QuickView.Phase.DONE else QuickView.Phase.STOPPED, why) }
        }
    }

    /** The card's hold. Returns why it can't start, or null once it has. */
    fun start(): String? {
        if (_view.value.active) return null
        val o = missions.open.value ?: return "Open a mission first."
        // the last run was stopped (STOP, a stick, a fault): the pilot's hold here clears that lockout, as Auto sticks' own hold does
        if (sticks.view.value.auth == Authority.LOCKED) sticks.clearLock()?.let { return it }
        sticks.prepareQuick()?.let { return it }
        // the drone isn't where the plan expects to take off: heights follow the ground difference where it's known, and the
        // start spot is reached by the approach instead of by hand (the takeoff check's option A, flown for you)
        val shift = missions.shift.value
        if (shift != null && shift.needsDecision && missions.takeoff.value.choice == TakeoffChoice.NONE) missions.chooseFlyToFirst()
        // the approach skips the leg card's route check, so a route into the ground is refused here, before take-off
        missions.checkGround()?.let { sticks.endQuick(it); return it }
        if (!missions.running() && !missions.start()) return (missions.message.value ?: "Couldn't start the mission's route.").also { sticks.endQuick(it) }
        missions.clearMessage()
        sticks.turnOn()
        val flying = telemetry.value.flying
        _view.value = QuickView(if (flying) QuickView.Phase.GETTING_READY else QuickView.Phase.TAKING_OFF)
        job = scope.launch {
            if (!flying) {
                var err: String? = null
                var answered = false
                source.value.perform(FlightAction.TAKEOFF) { e -> err = e; answered = true }
                var waited = 0L
                while (!answered && waited < ANSWER_MS) { delay(TICK_MS); waited += TICK_MS }
                if (err != null) { stop("Take-off refused: $err"); return@launch }
                // DJI's take-off climbs to about 4 ft and hovers: wait until that hover has lasted a moment. At the instant of
                // lift-off the speeds still read zero, which looked like a hover and started the first leg's warning too early.
                waited = 0L
                var steady = 0L
                while (steady < STEADY_MS && waited < TAKEOFF_MS) {
                    holdStill(); delay(TICK_MS); waited += TICK_MS
                    steady = if (hovering(telemetry.value)) steady + TICK_MS else 0L
                }
                if (!telemetry.value.flying) { stop("The drone didn't take off."); return@launch }
                _view.value = QuickView(QuickView.Phase.GETTING_READY)
            }
            // the arming checks: a home point, the signal-loss setting, fresh read-backs, a steady link (the controller watches
            // the remote meanwhile: a touch ends this)
            var waited = 0L
            while (true) {
                val v = sticks.view.value
                if (v.armBlock == null && hovering(telemetry.value)) break
                if (waited >= READY_MS) { stop(v.armBlock ?: "The drone didn't settle into a hover."); return@launch }
                holdStill(); delay(TICK_MS); waited += TICK_MS
            }
            // a take-off away from the planned one moves the home point: the takeoff check is settled the same way again
            val sh = missions.shift.value
            if (sh != null && sh.needsDecision && missions.takeoff.value.choice == TakeoffChoice.NONE) { missions.chooseFlyToFirst(); missions.clearMessage() }
            missions.checkGround()?.let { stop(it); return@launch }
            val e = sticks.startQuick(o.mission.settings.safeStartM)
            if (e != null) { stop(e); return@launch }
            _view.value = QuickView(QuickView.Phase.FLYING)
        }
        return null
    }

    /** Stop on the bar: STOP for the automated sticks, then the run ends. The drone hovers; a DJI take-off under way finishes first. */
    fun stop(why: String = "Stopped. You're flying.") {
        job?.cancel(); job = null
        if (sticks.view.value.active) sticks.stop()
        sticks.endQuick(why)
        if (_view.value.active) _view.value = QuickView(QuickView.Phase.STOPPED, why)
    }

    /** Puts the bar away after a run ended. */
    fun dismiss() { if (!_view.value.active) _view.value = QuickView() }

    /** Tells the link the app is about to take the sticks: the demo drone stops its own circling and hovers (a real link ignores it). */
    private fun holdStill() { if (telemetry.value.flying) source.value.sticks?.armed(true) }

    private fun hovering(t: Telemetry): Boolean = t.flying && !t.takingOffOrLanding() && t.horizontalSpeedMs < 0.5 && kotlin.math.abs(t.verticalSpeedMs) < 0.3

    private fun Telemetry.takingOffOrLanding() = landing || landingConfirmationNeeded || goingHome

    companion object {
        const val TICK_MS = 200L
        const val ANSWER_MS = 5_000L
        const val TAKEOFF_MS = 20_000L
        /** How long the hover after take-off must last before the mission gets ready. */
        const val STEADY_MS = 1_000L
        const val READY_MS = 20_000L
    }
}
