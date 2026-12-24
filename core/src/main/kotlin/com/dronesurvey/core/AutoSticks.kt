package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Automated sticks (feature fork, pre-alpha): the app moves the drone with DJI's virtual sticks, one short move at a time,
 * always after a 5-second warning, and stops (the drone hovers) the moment anything looks wrong.
 *
 * This file is pure maths and rules; nothing here talks to a drone. The rules are the pilot's spec (Dec 24):
 * - before any automated move, a 5-second countdown with a stick preview showing where the automation will push, while the
 *   live sticks (what is being sent right now) stay at zero;
 * - automation needs a stable remote link; if the link is weak for 5 seconds the app stops sending stick commands so the
 *   drone hovers, and automation locks until the pilot clears the lockout and arms again by hand;
 * - it never arms, takes off or moves without the pilot's press, and it is off until the pilot turns it on.
 *
 * What the app can't do: once the remote link is fully lost the app can no longer reach the drone at all, so the drone's own
 * signal-loss setting (hover, land or return home) decides what happens. [FailSafe] shows that setting.
 */

/** A velocity command in the drone's own frame: metres a second forward, right and up, and degrees a second clockwise. */
data class StickCommand(val forwardMs: Double = 0.0, val rightMs: Double = 0.0, val upMs: Double = 0.0, val yawDegS: Double = 0.0) {
    val isZero: Boolean get() = forwardMs == 0.0 && rightMs == 0.0 && upMs == 0.0 && yawDegS == 0.0

    /** Kept inside the app's own (deliberately slow) limits; the horizontal speed is limited as a whole, not per axis. */
    fun clamped(): StickCommand {
        val h = hypot(forwardMs, rightMs)
        val k = if (h > MAX_HORIZONTAL_MS) MAX_HORIZONTAL_MS / h else 1.0
        return StickCommand(
            fin(forwardMs * k), fin(rightMs * k),
            fin(upMs).coerceIn(-MAX_VERTICAL_MS, MAX_VERTICAL_MS), fin(yawDegS).coerceIn(-MAX_YAW_DEG_S, MAX_YAW_DEG_S),
        )
    }

    /** Where these values would put the sticks of a Mode 2 remote (left: turn and climb, right: sideways and forward). */
    fun asSticks(): StickPositions = StickPositions(
        leftX = (yawDegS / MAX_YAW_DEG_S).coerceIn(-1.0, 1.0), leftY = (upMs / MAX_VERTICAL_MS).coerceIn(-1.0, 1.0),
        rightX = (rightMs / MAX_HORIZONTAL_MS).coerceIn(-1.0, 1.0), rightY = (forwardMs / MAX_HORIZONTAL_MS).coerceIn(-1.0, 1.0),
    )

    companion object {
        val ZERO = StickCommand()
        /** About 6.7 mph. DJI allows 15 m/s; this app stays well under it. */
        const val MAX_HORIZONTAL_MS = 3.0
        /** DJI allows 4 m/s. */
        const val MAX_VERTICAL_MS = 1.0
        const val MAX_YAW_DEG_S = 30.0
        private fun fin(v: Double) = if (v.isFinite()) v else 0.0
    }
}

/**
 * Stick positions from -1 to 1 (right and up are positive), Mode 2. Used for the preview, the live sticks and the pilot's own
 * sticks read from the remote.
 */
data class StickPositions(val leftX: Double = 0.0, val leftY: Double = 0.0, val rightX: Double = 0.0, val rightY: Double = 0.0) {
    val maxAbs: Double get() = maxOf(abs(leftX), abs(leftY), abs(rightX), abs(rightY))

    companion object {
        val CENTRE = StickPositions()
        /** DJI reports each stick axis from -660 to 660. */
        fun fromDji(leftH: Int, leftV: Int, rightH: Int, rightV: Int) =
            StickPositions(leftH / 660.0, leftV / 660.0, rightH / 660.0, rightV / 660.0)
    }
}

/** What the pilot is doing on the remote: stick positions (null if the remote doesn't report them) and the pause button. */
data class PilotInput(
    val sticks: StickPositions? = null, val pausePressed: Boolean = false, val goHomePressed: Boolean = false,
    /** The remote's flight mode switch position, if it reports one. Moving it ends DJI's virtual stick session. */
    val modeSwitch: String? = null,
)

/** One automated move: a steady command held for a time. */
data class StickMove(val id: String, val label: String, val command: StickCommand, val durationMs: Long) {
    fun safe(): StickMove = copy(command = command.clamped(), durationMs = durationMs.coerceIn(0L, AutoStickGuard.MAX_MOVE_MS))
}

/** Small bench moves for trying the system in demo mode or DJI's simulator. Each is a few feet at walking pace or slower. */
object TestMoves {
    val all = listOf(
        StickMove("fwd", "Forward 6 ft", StickCommand(forwardMs = 1.0), 2_000),
        StickMove("back", "Back 6 ft", StickCommand(forwardMs = -1.0), 2_000),
        StickMove("left", "Left 6 ft", StickCommand(rightMs = -1.0), 2_000),
        StickMove("right", "Right 6 ft", StickCommand(rightMs = 1.0), 2_000),
        StickMove("up", "Up 6 ft", StickCommand(upMs = 0.5), 4_000),
        StickMove("down", "Down 6 ft", StickCommand(upMs = -0.5), 4_000),
        StickMove("yawR", "Turn right 90°", StickCommand(yawDegS = 20.0), 4_500),
        StickMove("yawL", "Turn left 90°", StickCommand(yawDegS = -20.0), 4_500),
    )
}

/**
 * The numbers DJI's v4 virtual sticks take for one command, with roll and pitch in VELOCITY mode, the BODY coordinate system,
 * yaw as ANGULAR_VELOCITY and vertical as VELOCITY. DJI's naming is easy to get backwards: in body velocity mode "pitch" is
 * the sideways speed (right positive) and "roll" is the forward speed (DJI v4 RollPitchControlMode reference).
 */
object DjiVirtualStick {
    data class Values(val pitch: Float, val roll: Float, val yaw: Float, val verticalThrottle: Float)

    fun of(c: StickCommand): Values {
        val s = c.clamped()
        return Values(pitch = s.rightMs.toFloat(), roll = s.forwardMs.toFloat(), yaw = s.yawDegS.toFloat(), verticalThrottle = s.upMs.toFloat())
    }
}

/** The drone's own choice when the remote's signal is lost completely (DJI's ConnectionFailSafeBehavior). */
enum class FailSafe(val label: String, val explain: String) {
    HOVER("Hover", "The drone stops and hovers where it is, giving you time to get the signal back. What it does if the signal stays lost is up to DJI's firmware (low battery still forces a landing or return)."),
    LAND("Land", "The drone lands where it is. Only safe over open ground."),
    RETURN_HOME("Return home", "The drone climbs to its return height and flies home. Under trees or a ridge, the climb can hit branches."),
    UNKNOWN("Not read yet", "The app hasn't read this setting from the drone yet."),
}

/** Everything the guard looks at on each tick. */
data class StickInput(
    val t: Telemetry,
    val pilot: PilotInput = PilotInput(),
    val failSafe: FailSafe = FailSafe.UNKNOWN,
    val appInFront: Boolean = true,
    /** False when the drone (or demo drone) has no virtual stick support at all. */
    val supported: Boolean = true,
    /** How long since the drone's state last changed (the heartbeat; DJI sends it up to 10 times a second). */
    val stateAgeMs: Long = 0,
    /** DJI's current fly-zone notice, if any (main moved these off Telemetry into the fly-zone view). Stops and blocks moves. */
    val flyZoneNotice: String? = null,
    /** How long since the signal-loss setting was last read back from the drone; null if never. */
    val failSafeAgeMs: Long? = 0,
)

/** What the controller should do after a tick. */
data class StickOutput(
    /** Virtual stick mode wanted on the drone. Off except while a move is starting, moving, braking or holding after a weak link. */
    val virtualSticks: Boolean,
    /** Send this command now (only while [virtualSticks] is on and confirmed). Null: send nothing. */
    val send: StickCommand?,
)

/**
 * The automated-sticks state machine. A UI and controller gate only: it decides what the app may send, and never assumes the
 * drone did anything. Every fault ends in hover (stop sending, virtual sticks off), and the serious ones in [State.Locked].
 */
class AutoStickGuard(
    val countdownMs: Long = COUNTDOWN_MS,
    val weakLinkMs: Long = WEAK_LINK_MS,
) {
    sealed class State(val label: String) {
        object Off : State("Off")
        /** On, but not armed: nothing will move. */
        data class Disarmed(val note: String? = null) : State("Not armed")
        /** Armed and waiting for the pilot to start a move. The pilot flies normally with the remote. */
        data class Armed(val sinceMs: Long, val note: String? = null) : State("Armed")
        /** The 5-second warning before [move]. Nothing is sent. */
        data class Countdown(val plan: List<StickMove>, val index: Int, val startMs: Long) : State("Countdown") { val move get() = plan[index] }
        /** Virtual sticks were asked for; waiting for the drone to say yes. */
        data class Starting(val plan: List<StickMove>, val index: Int, val sinceMs: Long) : State("Starting") { val move get() = plan[index] }
        data class Moving(val plan: List<StickMove>, val index: Int, val startMs: Long) : State("Moving") { val move get() = plan[index] }
        /** Zero sticks for a moment after a move, so the drone brakes before virtual sticks go off. */
        data class Braking(val plan: List<StickMove>, val nextIndex: Int, val untilMs: Long) : State("Stopping")
        /** The link went weak mid-move: zero sticks (hover) while it lasts; [weakSinceMs] is when it started. */
        data class Holding(val plan: List<StickMove>, val index: Int, val weakSinceMs: Long) : State("Holding")
        /** Something went wrong mid-automation. Needs [clearLock] and then [arm] again: a manual restart. */
        data class Locked(val reason: String, val atMs: Long, val landFirst: Boolean = false) : State("Locked")
    }

    var state: State = State.Off; private set
    private var vsConfirmed = false
    /** Lockouts since the drone was last on the ground; a second one (or a lost link) means land before going again. */
    private var locksSinceLanding = 0
    /** The mode switch position when the current plan started. */
    private var switchAtStart: String? = null

    /** True while the automation is doing something the pilot must watch (countdown, moving, stopping, holding). */
    val active: Boolean get() = when (state) { is State.Countdown, is State.Starting, is State.Moving, is State.Braking, is State.Holding -> true; else -> false }

    // ---------------- pilot actions (each one is a press on screen) ----------------

    fun turnOn() { if (state == State.Off) state = State.Disarmed() }

    /** Turning the whole feature off. Mid-move this still ends in hover: virtual sticks go off. */
    fun turnOff() { state = State.Off }

    /** Null when arming is allowed now, else why not. */
    fun armBlock(input: StickInput): String? = when (state) {
        State.Off -> "Automated sticks are off."
        is State.Locked -> "Locked. Clear the lockout first."
        is State.Disarmed -> readiness(input, forArm = true)
        else -> "Already armed."
    }

    fun arm(nowMs: Long, input: StickInput): String? {
        armBlock(input)?.let { return it }
        state = State.Armed(nowMs)
        return null
    }

    fun disarm(note: String? = null) {
        if (state is State.Armed || active) state = State.Disarmed(note)
    }

    /** Null when [plan] can start now, else why not. */
    fun startBlock(input: StickInput): String? = when (state) {
        is State.Armed -> readiness(input, forArm = false)
        State.Off -> "Automated sticks are off."
        is State.Locked -> "Locked. Clear the lockout first."
        is State.Disarmed -> "Arm first."
        else -> "A move is already under way."
    }

    /** The pilot's press: starts the 5-second warning before the first move of [plan]. */
    fun start(plan: List<StickMove>, nowMs: Long, input: StickInput): String? {
        val safe = plan.map { it.safe() }.filter { it.durationMs > 0 && !it.command.isZero }
        if (safe.isEmpty()) return "Nothing to do."
        startBlock(input)?.let { return it }
        switchAtStart = input.pilot.modeSwitch
        state = State.Countdown(safe, 0, nowMs)
        return null
    }

    /** The STOP button: hover now and disarm. Arming again is a fresh press. */
    fun stop() {
        if (state is State.Armed || active) state = State.Disarmed("Stopped. The drone is hovering; you have the sticks.")
    }

    /** The pilot's press to clear a lockout. Refused (with why) when the drone has to land first. */
    fun clearLock(): String? {
        val s = state as? State.Locked ?: return null
        if (s.landFirst) return "Land first, then take off by hand before arming again."
        state = State.Disarmed("Lockout cleared. Arm again when ready.")
        return null
    }

    // ---------------- results from the drone ----------------

    /** The drone confirmed virtual sticks on or off. */
    fun virtualSticksConfirmed(on: Boolean, nowMs: Long) {
        vsConfirmed = on
        val s = state
        if (on && s is State.Starting) state = State.Moving(s.plan, s.index, nowMs)
    }

    /** A command or mode change failed, or the drone said virtual sticks aren't available. */
    fun fault(reason: String, nowMs: Long) {
        if (state is State.Off) return
        if (active) lock(reason, nowMs)
        else if (state is State.Armed) state = State.Disarmed(reason)
    }

    // ---------------- the tick, about 10 times a second ----------------

    fun tick(input: StickInput, nowMs: Long): StickOutput {
        // on the ground with a live link: a fresh start for the land-first rule
        val t0 = input.t
        if (t0.connected && t0.stateFresh && !t0.flying && !t0.motorsOn) {
            locksSinceLanding = 0
            (state as? State.Locked)?.let { if (it.landFirst) state = it.copy(landFirst = false) }
        }
        val s = state
        if (s is State.Off || s is State.Disarmed || s is State.Locked) return OFF

        // things that end any automation at once, and lock it if a move was on its way
        hardStop(input)?.let { reason ->
            if (s is State.Armed) { state = State.Disarmed(reason); return OFF }
            lock(reason, nowMs, linkLost = linkGone(input)); return OFF
        }

        if (s is State.Armed) {
            // while armed the pilot flies normally; only a weak link disarms (the hard stops are checked above)
            if (linkWeak(input.t)) { state = State.Disarmed("Disarmed: the remote link is weak."); return OFF }
            if (nowMs - s.sinceMs > ARM_TIMEOUT_MS) { state = State.Disarmed("Disarmed after ${ARM_TIMEOUT_MS / 60_000} minutes without a move."); return OFF }
            return OFF
        }

        // the pilot touching the sticks or pressing pause during automation is an override
        pilotOverride(input.pilot)?.let { lock(it, nowMs); return OFF }

        // a weak link: zero sticks at once (hover), lock if it lasts [weakLinkMs], back to armed if it recovers sooner
        val weak = linkWeak(input.t)
        when (s) {
            is State.Holding -> {
                if (!weak) { state = State.Armed(nowMs, "The link came back; that move was cancelled. Start it again when ready."); return OFF }
                if (nowMs - s.weakSinceMs >= weakLinkMs) { lock("Weak remote link for ${weakLinkMs / 1000} seconds. The drone is hovering.", nowMs); return OFF }
                // zero sticks while virtual sticks are on (the drone brakes and hovers); never switch them on just to hold
                return if (vsConfirmed) StickOutput(true, StickCommand.ZERO) else OFF
            }
            is State.Countdown, is State.Starting, is State.Moving, is State.Braking -> if (weak) {
                val (plan, idx) = when (s) {
                    is State.Countdown -> s.plan to s.index
                    is State.Starting -> s.plan to s.index
                    is State.Moving -> s.plan to s.index
                    is State.Braking -> s.plan to s.nextIndex
                    else -> return OFF
                }
                state = State.Holding(plan, idx, nowMs)
                return if (vsConfirmed) StickOutput(true, StickCommand.ZERO) else OFF
            }
            else -> {}
        }

        return when (s) {
            is State.Countdown -> {
                // nothing is sent during the warning; virtual sticks stay off so the pilot's sticks work
                if (nowMs - s.startMs >= countdownMs) {
                    readiness(input, forArm = false)?.let { state = State.Armed(nowMs, it); return OFF }
                    state = State.Starting(s.plan, s.index, nowMs)
                    StickOutput(true, null)
                } else OFF
            }
            is State.Starting -> {
                if (nowMs - s.sinceMs > START_TIMEOUT_MS) { lock("The drone didn't switch to virtual sticks.", nowMs); OFF }
                else StickOutput(true, null)
            }
            is State.Moving -> {
                val m = s.move
                // the first command after virtual sticks come on is always zero, never a stale one
                if (nowMs - s.startMs < FIRST_ZERO_MS) StickOutput(true, StickCommand.ZERO)
                else if (nowMs - s.startMs >= m.durationMs + FIRST_ZERO_MS) {
                    state = State.Braking(s.plan, s.index + 1, nowMs + BRAKE_MS)
                    StickOutput(true, StickCommand.ZERO)
                } else StickOutput(true, guarded(m.command, input.t))
            }
            is State.Braking -> {
                if (nowMs < s.untilMs) StickOutput(true, StickCommand.ZERO)
                else if (s.nextIndex < s.plan.size) {
                    // each move gets its own 5-second warning, with virtual sticks off in between
                    state = State.Countdown(s.plan, s.nextIndex, nowMs); OFF
                } else { state = State.Armed(nowMs, "Done. The drone is hovering."); OFF }
            }
            else -> OFF
        }
    }

    /** What the next move will push (for the preview), or null when no move is coming. */
    fun preview(): StickCommand? = when (val s = state) {
        is State.Countdown -> s.move.command
        is State.Starting -> s.move.command
        is State.Braking -> s.plan.getOrNull(s.nextIndex)?.command
        is State.Holding -> s.plan.getOrNull(s.index)?.command
        else -> null
    }

    /** Seconds left in the countdown, rounded up, or null outside it. */
    fun countdownLeftSec(nowMs: Long): Int? = (state as? State.Countdown)?.let { ((countdownMs - (nowMs - it.startMs)).coerceAtLeast(0) + 999) / 1000 }?.toInt()

    private fun lock(reason: String, nowMs: Long, linkLost: Boolean = false) {
        locksSinceLanding++
        state = State.Locked(reason, nowMs, landFirst = linkLost || locksSinceLanding >= 2)
    }

    /** Never push down near the ground or up past the height limit; the move just stops climbing or sinking there. */
    private fun guarded(c: StickCommand, t: Telemetry): StickCommand {
        var up = c.upMs
        val h = t.heightM
        if (h == null || (h <= MIN_HEIGHT_M && up < 0)) up = max(up, 0.0)
        if (h != null && h >= MAX_HEIGHT_M && up > 0) up = 0.0
        return c.copy(upMs = up).clamped()
    }

    private fun linkGone(i: StickInput): Boolean = !i.t.connected || !i.t.stateFresh || i.stateAgeMs > STALE_MS
    private fun linkPct(t: Telemetry): Int? = listOfNotNull(t.uplinkPct, t.downlinkPct).minOrNull()
    private fun linkWeak(t: Telemetry): Boolean = (linkPct(t) ?: 0) < WEAK_LINK_PCT

    private fun pilotOverride(p: PilotInput): String? = when {
        switchAtStart != null && p.modeSwitch != null && p.modeSwitch != switchAtStart -> "You moved the flight mode switch."
        p.pausePressed -> "You pressed pause on the remote."
        p.goHomePressed -> "You pressed return home on the remote."
        (p.sticks?.maxAbs ?: 0.0) > PILOT_DEADBAND -> "You moved the sticks, so you have control."
        else -> null
    }

    /** Faults that end automation now, armed or moving. */
    private fun hardStop(i: StickInput): String? {
        val t = i.t
        return when {
            !i.supported -> "This drone can't take virtual sticks."
            !t.connected -> "The drone disconnected."
            !t.stateFresh || i.stateAgeMs > STALE_MS -> "The drone stopped reporting. The app can't reach it, so its own signal-loss setting is in charge."
            !i.appInFront -> "The app left the screen."
            !t.flying -> "The drone isn't flying."
            t.goingHome -> "The drone is returning home (DJI is in control)."
            t.landing || t.landingConfirmationNeeded -> "The drone is landing."
            t.batteryCritical || t.batteryLow || (t.batteryPct ?: 0) <= STOP_BATTERY -> "Battery ${t.batteryPct ?: "?"}%: time to fly back by hand."
            (t.gpsLevel ?: 0) < MIN_GPS_RUNNING -> "GPS too weak to hold position."
            i.flyZoneNotice != null -> "DJI fly-zone notice."
            else -> null
        }
    }

    /** What must be true to arm or to start a move (stricter than staying armed). */
    private fun readiness(i: StickInput, forArm: Boolean): String? {
        hardStop(i)?.let { return it }
        val t = i.t
        val link = linkPct(t)
        return when {
            link == null || link < STABLE_LINK_PCT -> "Remote link must be steady: ${link?.let { "$it%" } ?: "unknown"} (needs $STABLE_LINK_PCT%)."
            forArm && (t.batteryPct ?: 0) <= ARM_BATTERY -> "Battery must be over $ARM_BATTERY% to arm."
            (t.gpsLevel ?: 0) < MIN_GPS_START -> "Needs strong GPS (level $MIN_GPS_START of 5)."
            (t.heightM ?: 0.0) < MIN_HEIGHT_M -> String.format(Locale.US, "Fly at least %.0f ft up first.", MIN_HEIGHT_M * 3.28084)
            !t.homeSet -> "No home point recorded yet."
            i.failSafe == FailSafe.UNKNOWN -> "Read the drone's signal-loss setting first."
            i.failSafeAgeMs == null || i.failSafeAgeMs > FAILSAFE_FRESH_MS -> "Reading the drone's signal-loss setting again…"
            (i.pilot.sticks?.maxAbs ?: 0.0) > PILOT_DEADBAND -> "Let go of the sticks."
            !forArm && t.horizontalSpeedMs > 1.0 -> "Bring the drone to a hover first."
            else -> null
        }
    }

    companion object {
        const val COUNTDOWN_MS = 5_000L
        const val WEAK_LINK_MS = 5_000L
        const val BRAKE_MS = 600L
        /** Zero sticks for this long when a move starts, so the first command is never a stale one. */
        const val FIRST_ZERO_MS = 200L
        /** No change in the drone's state for this long counts as the link gone. */
        const val STALE_MS = 1_000L
        /** The signal-loss setting must have been read back from the drone this recently to arm or start. */
        const val FAILSAFE_FRESH_MS = 15_000L
        const val START_TIMEOUT_MS = 3_000L
        const val ARM_TIMEOUT_MS = 180_000L
        const val MAX_MOVE_MS = 30_000L
        /** Below this (either way), a move is weak: hover at once, lock after 5 s. Research spec S11: 40 %. */
        const val WEAK_LINK_PCT = 40
        /** Needed to arm or start (spec S1: 70 %). */
        const val STABLE_LINK_PCT = 70
        /** Arming needs more than this (spec S1), and automation stops at [STOP_BATTERY] (spec S18). */
        const val ARM_BATTERY = 50
        const val STOP_BATTERY = 35
        const val MIN_GPS_START = 4
        const val MIN_GPS_RUNNING = 3
        /** About 16 ft above takeoff. Moves never push down below this. */
        const val MIN_HEIGHT_M = 5.0
        const val MAX_HEIGHT_M = FlightSafety.LEGAL_HEIGHT_M
        /** A stick moved more than this (of full travel, 33 of 660) counts as the pilot taking over (spec S8). */
        const val PILOT_DEADBAND = 0.05
        private val OFF = StickOutput(false, null)
    }
}
