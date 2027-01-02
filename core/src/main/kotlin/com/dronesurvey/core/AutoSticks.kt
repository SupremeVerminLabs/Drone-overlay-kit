package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Automated sticks (feature fork, pre-alpha): the app may move the drone with DJI's virtual sticks for one reviewed run at
 * a time ([Motion]), after a 5-second warning, and gives control back at the first doubt. A one-tap mission's later legs follow
 * its one hold and one warning ([AutoStickGuard.continueLeg]), until the pilot touches the remote between two of them.
 *
 * Pure rules, no SDK calls. Since Astra pack 05 the states follow its state contract ([Authority], [AuthorityContract]):
 * one serialized owner, every lockout latched separately from the on/off switch, release confirmed by reading the mode back,
 * and only TRACK may ask for a nonzero command. The pilot's spec (Dec 24) still holds: a 5-second warning with a stick
 * preview, a stable link, a weak link hovers at once and locks, a manual restart after any lockout, never arming, taking
 * off or moving without the pilot's press.
 *
 * What the app can't do: once the remote link is lost the app can't reach the drone; the drone's own signal-loss setting
 * decides. A dead phone or app can't clean up either. Nothing here certifies that the drone hovered or that the pilot has
 * control: a zero request or a successful callback is only a request or a callback.
 */

/** A velocity command in the drone's own frame: metres a second forward, right and up, and degrees a second clockwise. */
data class StickCommand(val forwardMs: Double = 0.0, val rightMs: Double = 0.0, val upMs: Double = 0.0, val yawDegS: Double = 0.0) {
    val isZero: Boolean get() = forwardMs == 0.0 && rightMs == 0.0 && upMs == 0.0 && yawDegS == 0.0

    /**
     * Kept inside [maxH] across (limited as a whole, not per axis) and DJI's limits up and down and for turns. Callers pass the
     * cap that applies: the guard's own last cap is the pilot's Top speed for every run, second phone sticks included (more only
     * for Fight wind, less for the obstacle slowdown), never more than [CEILING_MS]. [MAX_HORIZONTAL_MS] is only the default.
     */
    fun clamped(maxH: Double = MAX_HORIZONTAL_MS): StickCommand {
        val cap = maxH.coerceIn(0.0, CEILING_MS)
        val h = hypot(forwardMs, rightMs)
        val k = if (h > cap) cap / h else 1.0
        return StickCommand(
            fin(forwardMs * k), fin(rightMs * k),
            fin(upMs).coerceIn(-MAX_VERTICAL_MS, MAX_VERTICAL_MS), fin(yawDegS).coerceIn(-MAX_YAW_DEG_S, MAX_YAW_DEG_S),
        )
    }

    /**
     * Where these values would put the sticks of a Mode 2 remote (left: turn and climb, right: sideways and forward), full throw
     * being [maxH] across: DJI's 15 m/s by default, so a fast leg's preview isn't drawn pinned at 3 m/s.
     */
    fun asSticks(maxH: Double = CEILING_MS): StickPositions = StickPositions(
        leftX = (yawDegS / MAX_YAW_DEG_S).coerceIn(-1.0, 1.0), leftY = (upMs / MAX_VERTICAL_MS).coerceIn(-1.0, 1.0),
        rightX = (rightMs / maxH).coerceIn(-1.0, 1.0), rightY = (forwardMs / maxH).coerceIn(-1.0, 1.0),
    )

    companion object {
        val ZERO = StickCommand()
        /**
         * About 6.7 mph: the most for a drone the app has no figures for, and the cap when no top speed is given. With the pilot's
         * obstacle slowdown on (off by default), also the cap wherever no fresh sensor reading covers the way the drone moves, and
         * the slowdown never goes below it. Otherwise the pilot's top speed is the cap, sensors or not (core/AutoSpeed.kt).
         */
        const val MAX_HORIZONTAL_MS = 3.0
        /** About 34 mph: DJI's own virtual stick limit, the most any command may ask for. The drone's flight mode limits it further. */
        const val CEILING_MS = 15.0
        /** DJI's virtual stick limits up and down, and for turns. Full on-screen and second phone sticks reach them, and so do Sport feel's turns. */
        const val MAX_VERTICAL_MS = 4.0
        const val MAX_YAW_DEG_S = 100.0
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

/**
 * Axis checks: small timed moves for confirming each direction, meant for demo mode and DJI's simulator. Since Dec 31
 * (8798975b) the guard has no demo-or-simulator condition for them, so they can also move a real drone in the air; untested
 * there. Not a way to fly a scan: a timed pulse isn't a position controller (pack 05).
 */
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
        // the guard has already capped the run (its top speed, the obstacle sensor rule); this is only the hard ceiling
        val s = c.clamped(StickCommand.CEILING_MS)
        return Values(pitch = s.rightMs.toFloat(), roll = s.forwardMs.toFloat(), yaw = s.yawDegS.toFloat(), verticalThrottle = s.upMs.toFloat())
    }
}

/** The drone's own choice when the remote's signal is lost completely (DJI's ConnectionFailSafeBehavior). */
enum class FailSafe(val label: String, val explain: String) {
    HOVER("Hover", "The drone holds where it is while the battery drains; the Mini 2 manual says it won't return home by itself. Only under a roof or thick cover."),
    LAND("Land", "The drone lands where it is. Only safe over open ground."),
    RETURN_HOME("Return home", "The drone climbs to its return height and flies home. Under trees or a ridge, the climb can hit branches."),
    UNKNOWN("Not read yet", "The app hasn't read this setting from the drone yet."),
}

/** Short pilot actions latched at receipt, so a pulse between two ticks can't be missed (pack 05 P0). */
data class PilotEdges(
    val pause: Boolean = false, val goHome: Boolean = false, val switchChanged: Boolean = false,
    /** A stick went past [AutoStickGuard.PILOT_DEADBAND] at some point since the last tick. */
    val stickMoved: Boolean = false,
) {
    val any: Boolean get() = pause || goHome || switchChanged || stickMoved
    fun reason(): String? = when {
        pause -> "You pressed pause on the remote."
        goHome -> "You pressed return home on the remote."
        switchChanged -> "You moved the flight mode switch."
        stickMoved -> "You moved the sticks."
        else -> null
    }
}

/**
 * What an automated run is for: a timed axis check, one leg to a scan spot, a fly-through line, on-screen or second phone sticks,
 * one short move a second phone asked for (core/CoPilot.kt), or Return along my path, on the demo drone, DJI's simulator or a real drone.
 */
sealed class Motion(val label: String) {
    /** The leg a leg-like run flies, or null for an axis check. */
    open val leg: LegSpec? get() = null
    class AxisCheck(val move: StickMove) : Motion(move.label)
    class Leg(val spec: LegSpec) : Motion("Spot ${spec.spotLabel}") { override val leg get() = spec }
    class Nudge(val spec: LegSpec, val from: String) : Motion("${spec.spotLabel} (asked by $from)") { override val leg get() = spec }
    /** A fly-through photo line (default off, guided scans only; flies a real drone too, core/LineSupervisor.kt). */
    class Line(val spec: LineSpec) : Motion("Line ${spec.label}")
    /** The pilot flies with two on-screen sticks (default off, core/ScreenSticks.kt). */
    object Hand : Motion("On-screen sticks")
    /**
     * The second phone flies with its sticks (default off, core/RemoteSticks.kt): like [Hand], plus the stick link must stay at
     * 85 % or control goes back to the remote.
     */
    class Remote(val from: String) : Motion("Sticks on $from")
    /** Back along the recorded path (default off, core/RetracePath.kt). Stick emulation: never perfect. */
    class Retrace(val spec: RetraceSpec) : Motion("Return along my path")
}

/** Everything the guard looks at on each tick. Every age is measured by the controller from receipt times, never guessed. */
data class StickInput(
    val t: Telemetry,
    val pilot: PilotInput = PilotInput(),
    /** How long since the remote last reported its sticks; null if it never has on this link. */
    val pilotAgeMs: Long? = 0,
    /** Pilot actions since the last tick. */
    val edges: PilotEdges = PilotEdges(),
    val failSafe: FailSafe = FailSafe.UNKNOWN,
    val appInFront: Boolean = true,
    /** False when the drone (or demo drone) has no virtual stick support at all. */
    val supported: Boolean = true,
    /** How long since the flight controller's last state callback (its own receipt time, pack 05 P0); null if none yet. */
    val stateAgeMs: Long? = 0,
    /** DJI's current fly-zone notice, if any (main moved these off Telemetry into the fly-zone view). Stops and blocks moves. */
    val flyZoneNotice: String? = null,
    /** How long since the signal-loss setting was last read back from the drone; null if never. */
    val failSafeAgeMs: Long? = 0,
    /** A real aircraft (not the demo drone): spots need known ground heights before a leg flies (LegSupervisor.review). */
    val real: Boolean = false,
    /** How long since virtual sticks were last read back as off on this link; null if never. */
    val offVerifiedAgeMs: Long? = 0,
    /** The current scan plan's fingerprint, the leg's spot as planned now, and the spots done (for the photo check). */
    val planRevision: Int? = null,
    val spot: ScanSpot? = null,
    val envelope: FlightEnvelope? = null,
    val spotsDone: Set<Int> = emptySet(),
    /**
     * A reason the route itself refuses legs right now (a mission's takeoff check, core/TakeoffShift.kt), or null. It can only
     * add a refusal: it never lifts any other check.
     */
    val routeBlock: String? = null,
    /** The on-screen sticks' positions; only read while [Motion.Hand] is tracking. */
    val screen: StickPositions = StickPositions.CENTRE,
    /** The second phone's sticks and its stick link quality (core/RemoteSticks.kt); only read while [Motion.Remote] runs. */
    val remote: StickPositions = StickPositions.CENTRE,
    val remotePct: Int? = null,
    /** This phone's wall clock, for the age of the drone's obstacle readings; null: they aren't used. */
    val wallMs: Long? = null,
    /** The open mission's mapped power lines, kept clear by second phone sticks. */
    val wires: List<MissionPowerLine> = emptyList(),
    /** The pilot's top speed for automated flight, already kept inside this drone's limit (core/AutoSpeed.kt). */
    val topMs: Double = StickCommand.MAX_HORIZONTAL_MS,
    /** The pilot's choice to slow for what the front sensors see (off by default; core/AutoSpeed.kt). */
    val obstacleSlow: Boolean = false,
    /** How automated legs and runs speed up, brake, turn and climb (Smooth, Normal or Sport; core/AutoSpeed.kt). */
    val feel: FlightFeel = FlightFeel.NORMAL,
    /** Fight wind: a run may ask for more than Top speed, up to the drone's most, to hold Top speed over the ground (core/RouteRun.kt). */
    val fightWind: Boolean = false,
)

/** What the controller should do after a tick. */
data class StickOutput(
    /** Virtual stick mode wanted on the drone: only while enabling, in the neutral interval, tracking or braking. */
    val virtualSticks: Boolean,
    /** Send this now (only while virtual sticks are on and confirmed, and only for [epoch]). Null: send nothing. */
    val send: StickCommand?,
    /** The run this output belongs to. Anything still in flight for an older epoch is obsolete. */
    val epoch: Int,
    /** A fly-through line asks for this spot's photo now (only while tracking or on arrival). */
    val shootSpot: Int? = null,
    /** Waypoints a fluid route run flew through: mark them done (only while tracking or on arrival). */
    val passedSpots: List<Int> = emptyList(),
)

/**
 * The automated-sticks supervisor: one owner for every state change, fed qualified evidence by the controller. A gate only:
 * it decides what the app may send and never assumes the drone did anything.
 */
class AutoStickGuard(
    val countdownMs: Long = COUNTDOWN_MS,
    val weakLinkMs: Long = WEAK_LINK_MS,
) {
    var auth: Authority = Authority.OFF; private set
    /** The feature's switch. Separate from [auth]: turning it off never clears a lockout. */
    var enabled = false; private set
    var motion: Motion? = null; private set
    /** Why it's locked, or the last notice for the pilot. */
    var reason: String? = null; private set
    var note: String? = null; private set
    /** Changes every time permission to move is revoked or a new run starts. */
    var epoch = 0; private set
    /** The leg's latest step (remaining distance, phase), for the screen. */
    var legStep: LegStep? = null; private set
    /** What the run asked for this tick before the final filters, and after them. */
    var requested: StickCommand? = null; private set
    var filtered: StickCommand? = null; private set
    /** Why second phone sticks are held back right now (an obstacle, the home fence, a power line), or null. */
    var limitNote: String? = null; private set
    /** Fault lockouts since the drone was last seen on the ground; the second means land first. */
    var locksSinceLanding = 0; private set
    /**
     * Why the pilot took the drone since the last leg ended ([MissionQuickStart.takenOver]), or null. Kept until a new start hold:
     * it only makes [continueLeg] refuse. A leg started by hand isn't affected, the pilot may fly between those.
     */
    var takenOver: String? = null; private set

    private var stateSince = 0L
    private var armedSince = 0L
    /** How long the current warning lasts: [countdownMs], or none for a one-tap mission's next leg ([continueLeg]). */
    private var warnForMs = countdownMs
    private var neutralAcks = 0
    private var settleSince = 0L
    private var weakSince = 0L
    private var weakWhileActive = false
    private val progress = LegSupervisor.Progress()
    private val retrace = RetracePath.Progress()
    /** What the pilot armed for, when the arm hold was the return's own (its battery rules differ: see [batteryStop]). */
    private var armedFor: Motion? = null
    /** When the on-screen sticks were last off centre. */
    private var handMovedAt = 0L

    val active: Boolean get() = auth == Authority.WARN || auth.motionCapable
    /** True while the app may have, or may soon have, virtual sticks on: STOP must stay on screen. */
    val stopShown: Boolean get() = active || auth == Authority.UNKNOWN

    // ---------------- restore after a restart ----------------

    /**
     * Called once at start with what was saved. A latch survives restarts; an open motion session that the app didn't see
     * end (killed, crashed) means the drone's state is unknown: land first (pack 05 A01, A06, C08).
     */
    fun restore(latch: Authority?, motionWasOpen: Boolean, why: String?) {
        if (motionWasOpen) { set(Authority.LAND_FIRST, 0); reason = "The app stopped during an automated run. Its result is unknown."; return }
        if (latch != null && latch.latched) { set(if (latch == Authority.UNKNOWN) Authority.LAND_FIRST else latch, 0); reason = why }
    }

    // ---------------- pilot actions (each one is a press on screen) ----------------

    fun turnOn() {
        enabled = true
        if (auth == Authority.OFF) event(AuthEvent.onHold, 0)
    }

    fun turnOff(nowMs: Long) {
        enabled = false
        val was = auth
        event(AuthEvent.off, nowMs)
        if (was.motionCapable && was != Authority.UNKNOWN) note = "Turned off. Releasing virtual sticks."
    }

    fun armBlock(i: StickInput, forMotion: Motion? = armedFor): String? = when {
        !enabled -> "Automated sticks are off."
        auth == Authority.LAND_FIRST -> "Land, then take off by hand before arming again."
        auth.latched -> "Locked. Clear the lockout first."
        auth != Authority.DISARMED && auth != Authority.CAPTURED -> "Already armed."
        else -> readiness(i, forStart = false, m = forMotion)
    }

    fun arm(nowMs: Long, i: StickInput, forMotion: Motion? = null): String? {
        armedFor = forMotion
        armBlock(i)?.let { armedFor = null; return it }
        event(AuthEvent.armHoldReady, nowMs)
        armedSince = nowMs; note = null
        return null
    }

    /** Null when [m] can start now, else why not. */
    fun startBlock(m: Motion?, i: StickInput): String? = when {
        auth != Authority.ARMED -> when { !enabled -> "Automated sticks are off."; auth.latched -> "Locked."; auth == Authority.DISARMED || auth == Authority.CAPTURED -> "Arm first."; else -> "A move is already under way." }
        m == null -> "Nothing to do."
        else -> readiness(i, forStart = true, m = m) ?: motionBlock(m, i)
    }

    /** The pilot's start hold, bound to this exact motion: begins the 5-second warning. Nothing is sent during it. */
    fun start(m: Motion, nowMs: Long, i: StickInput): String? {
        startBlock(m, i)?.let { return it }
        begin(m, nowMs, countdownMs)
        return null
    }

    /**
     * A one-tap mission's next leg (core/MissionQuickStart.kt), straight after the last one was captured: the pilot's one hold
     * and 5-second warning covered the whole mission, so it arms and starts with no second warning. Only from [Authority.CAPTURED],
     * only for a leg, never once the pilot took the drone since that capture ([takenOver]), and only when every start check passes now (the arming battery level aside: automation still stops at
     * [STOP_BATTERY]). The checks run again as the warning ends, as for any start.
     */
    fun continueLeg(m: Motion.Leg, nowMs: Long, i: StickInput): String? {
        if (!enabled) return "Automated sticks are off."
        if (auth != Authority.CAPTURED) return if (auth.latched) "Locked." else "The last leg hasn't finished."
        takenOver?.let { return it }
        (readiness(i, forStart = true, m = m) ?: motionBlock(m, i))?.let { return it }
        armedFor = null
        event(AuthEvent.armHoldReady, nowMs)
        armedSince = nowMs; note = null
        begin(m, nowMs, 0L)
        return null
    }

    private fun begin(m: Motion, nowMs: Long, warnMs: Long) {
        motion = m; legStep = null; requested = null; filtered = null; handMovedAt = 0L; limitNote = null; takenOver = null
        warnForMs = warnMs
        epoch++
        event(AuthEvent.startHoldValid, nowMs)
    }

    /** STOP: revokes every pending authorisation at once. From the warning nothing was sent; from a move, release is tracked. */
    fun stop(nowMs: Long) {
        val was = auth
        event(AuthEvent.stop, nowMs)
        note = when {
            was == Authority.WARN -> "Canceled. No motion submitted."
            was.motionCapable -> "Stopped. Zero requested; releasing virtual sticks. Control not confirmed yet."
            else -> note
        }
    }

    /** Null when the lockout can be cleared now, else why not. */
    fun clearBlock(i: StickInput): String? = when {
        auth == Authority.LAND_FIRST -> "Land, then take off by hand before this can be cleared."
        auth == Authority.UNKNOWN -> "Virtual sticks aren't confirmed off yet."
        auth != Authority.LOCKED -> null
        (i.offVerifiedAgeMs ?: Long.MAX_VALUE) > OFF_FRESH_MS -> "Waiting for the drone to confirm virtual sticks are off."
        else -> causeNow(i)?.let { "Still: $it" }
    }

    fun clearLock(nowMs: Long, i: StickInput): String? {
        if (auth != Authority.LOCKED) return clearBlock(i)
        clearBlock(i)?.let { return it }
        event(AuthEvent.clearHoldVerified, nowMs)
        reason = null; note = "Lockout cleared. Arm again when ready."
        return null
    }

    // ---------------- evidence from the controller ----------------

    /** Virtual sticks were confirmed on by the enable answer plus a readback (enabled and available). */
    fun enableVerified(nowMs: Long) {
        if (auth == Authority.ENABLING) { neutralAcks = 0; event(AuthEvent.enableVerified, nowMs) }
        else if (auth != Authority.NEUTRAL && auth != Authority.TRACK && auth != Authority.BRAKE) unexpectedOn(nowMs)
    }

    /** A readback says virtual sticks are on when nothing asked for them: block, reconcile. */
    fun unexpectedOn(nowMs: Long) {
        if (auth == Authority.ENABLING || auth == Authority.NEUTRAL || auth == Authority.TRACK || auth == Authority.BRAKE) return
        // Land first keeps its latch (pack 05), but the pilot is told; the app keeps releasing and keeps STOP up until a readback says off
        if (auth == Authority.LAND_FIRST) { note = "Virtual sticks read back on. Releasing them. If the sticks don't respond, press the remote's pause button."; return }
        val was = auth
        event(AuthEvent.unexpectedOn, nowMs)
        if (auth != was) reason = "Virtual sticks reported on when nothing asked for them."
    }

    /** A fresh readback on the current link says virtual sticks are off. */
    fun offVerified(nowMs: Long) {
        if (auth == Authority.RELEASE || auth == Authority.CANCELING || auth == Authority.UNKNOWN) event(AuthEvent.offVerified, nowMs)
    }

    /** A zero (or any) command was answered without error, for the neutral-interval check. */
    fun sendAcked() { if (auth == Authority.NEUTRAL) neutralAcks++ }

    /** A command, mode change or readback failed or went unanswered. */
    fun fault(why: String, nowMs: Long) {
        if (!enabled && auth == Authority.OFF) return
        when (auth) {
            Authority.OFF, Authority.DISARMED, Authority.LOCKED, Authority.UNKNOWN, Authority.LAND_FIRST -> return
            else -> {}
        }
        revoke(why, nowMs)
    }

    // ---------------- the tick, about 10 times a second ----------------

    fun tick(i: StickInput, nowMs: Long): StickOutput {
        val t = i.t
        lastT = t; lastIn = i
        if (takenOver == null && (auth == Authority.ARRIVED || auth == Authority.CAPTURED)) takenOver = MissionQuickStart.takenOver(i)
        // a fresh view of the same kind of drone on the ground, motors off, virtual sticks read back off: a ground reset
        if (t.connected && t.stateFresh && stateFresh(i) && !t.flying && !t.motorsOn && (i.offVerifiedAgeMs ?: Long.MAX_VALUE) <= OFF_FRESH_MS) {
            locksSinceLanding = 0
            if (auth == Authority.LAND_FIRST) { event(AuthEvent.groundVerifiedAndOff, nowMs); note = "On the ground with virtual sticks off. Hold to clear the lockout." }
        }

        // the weak-link timer runs on its own, whatever the mode does (pack 05 fallback ladder)
        val weak = linkProblem(t) != null
        if (weak) { if (weakSince == 0L) { weakSince = nowMs; weakWhileActive = active } } else { weakSince = 0L; weakWhileActive = false }

        // 1. lost link, stale controller stream, or weak for too long after a move: land first, at once (B08, B09)
        val engaged = auth != Authority.OFF && auth != Authority.DISARMED && auth != Authority.LAND_FIRST
        if (engaged) {
            val lost = lostReason(i) ?: if (weakWhileActive && weakSince != 0L && nowMs - weakSince >= weakLinkMs) "Weak remote link for ${weakLinkMs / 1000} seconds." else null
            if (lost != null) { latch(AuthEvent.lostOrRepeat, lost, nowMs); return out() }
        }

        // 2. STOP-class: pilot intervention, lifecycle, DJI's own actions, faults
        if (auth == Authority.ARMED || auth == Authority.WARN) {
            i.edges.reason()?.let { stop(nowMs); note = "$it Disarmed."; return out() }
        }
        if (active || auth == Authority.ARMED) {
            val why = hardStop(i) ?: (if (active && auth != Authority.WARN) i.edges.reason() else null) ?: linkProblem(t) ?: planProblem(i)
            if (why != null) { revoke(why, nowMs); return out() }
        }
        if (auth == Authority.ARRIVED || auth == Authority.CAPTURED) {
            hardStop(i)?.let { revoke(it, nowMs); return out() }
        }
        // second phone sticks: a weak or silent stick link hands straight back to the remote (a stop, not a fault)
        if (active && motion is Motion.Remote) RemoteSticks.linkProblem(i.remotePct)?.let { handBack(it, nowMs); return out() }
        // the remote's own stick reports stopped: the app couldn't see the pilot take over, so it ends like a touched stick. Last, so
        // no other reason is hidden, and only while virtual sticks are wanted on: a release already under way is never restarted
        if (virtualSticksWanted && (i.pilotAgeMs ?: Long.MAX_VALUE) > PILOT_SILENT_MS) { revoke(REMOTE_SILENT, nowMs); return out() }

        // 3. qualified confirmations and the run itself
        when (auth) {
            Authority.ARMED -> if (nowMs - armedSince > ARM_TIMEOUT_MS) { event(AuthEvent.stop, nowMs); note = "Disarmed after ${ARM_TIMEOUT_MS / 60_000} minutes without a move." }
            Authority.WARN -> if (nowMs - stateSince >= warnForMs) {
                val m = motion
                val again = readiness(i, forStart = true, m = m) ?: m?.let { motionBlock(it, i) }
                if (again != null) { event(AuthEvent.stop, nowMs); note = "Canceled at the end of the warning: $again" }
                else event(AuthEvent.fiveSecondsAndValid, nowMs)
            }
            Authority.ENABLING -> if (nowMs - stateSince > ENABLE_DEADLINE_MS) unresolved("The drone didn't confirm virtual sticks on.", nowMs)
            Authority.NEUTRAL -> {
                if (nowMs - stateSince >= NEUTRAL_MS && neutralAcks >= 2 && stateFresh(i)) {
                    event(AuthEvent.freshNeutralObserved, nowMs); progress.reset(nowMs, Double.MAX_VALUE); retrace.reset(nowMs)
                } else if (nowMs - stateSince > NEUTRAL_DEADLINE_MS) revoke("Zero commands weren't answered in time.", nowMs)
            }
            Authority.TRACK -> trackTick(i, nowMs)
            Authority.BRAKE -> {
                val slow = t.horizontalSpeedMs < LegSupervisor.SETTLE_SPEED_MS && kotlin.math.abs(t.verticalSpeedMs) < LegSupervisor.SETTLE_SPEED_MS
                if (!slow) settleSince = 0L else if (settleSince == 0L) settleSince = nowMs
                if (settleSince != 0L && nowMs - settleSince >= LegSupervisor.SETTLE_MS) event(AuthEvent.settled, nowMs)
                else if (nowMs - stateSince > LegSupervisor.SETTLE_TIMEOUT_MS) revoke("The drone didn't settle after braking.", nowMs)
            }
            Authority.RELEASE, Authority.CANCELING -> if (nowMs - stateSince > RELEASE_DEADLINE_MS) unresolved("No release confirmation from the drone.", nowMs)
            Authority.ARRIVED -> when (val m = motion) {
                is Motion.AxisCheck -> { event(AuthEvent.stop, nowMs); note = "Axis check done. Arm again for the next one." }
                is Motion.Leg -> if (m.spec.spotIndex in i.spotsDone) { event(AuthEvent.shotMatchedAndSaved, nowMs); note = "Spot ${m.spec.spotLabel} saved. Review the next leg when ready." }
                is Motion.Line -> if (m.spec.spots.last() in i.spotsDone) {
                    event(AuthEvent.shotMatchedAndSaved, nowMs)
                    val missed = m.spec.spots.filter { it !in i.spotsDone }
                    note = "Line ${m.spec.label} done: ${m.spec.spots.size - missed.size} of ${m.spec.spots.size} photos saved." +
                        (if (missed.isEmpty()) "" else " Missed spots ${missed.joinToString { "${it + 1}" }} stay on the plan.")
                }
                is Motion.Nudge -> { event(AuthEvent.stop, nowMs); note = "${m.spec.spotLabel} done. The next move needs its own hold." }
                Motion.Hand -> { event(AuthEvent.stop, nowMs); note = "On-screen sticks ended after ${ScreenSticks.IDLE_MS / 1000} s untouched. Arm again to fly them." }
                is Motion.Remote -> { event(AuthEvent.stop, nowMs); note = "Sticks on ${m.from} ended after ${RemoteSticks.IDLE_MS / 1000} s untouched. Control is back on the remote." }
                is Motion.Retrace -> { event(AuthEvent.stop, nowMs); note = "Back at the start of the recorded path, hovering. Land by hand or with Land." }
                null -> event(AuthEvent.stop, nowMs)
            }
            else -> {}
        }
        return out()
    }

    private fun trackTick(i: StickInput, nowMs: Long) {
        when (val m = motion) {
            is Motion.AxisCheck -> {
                requested = m.move.command
                if (nowMs - stateSince >= m.move.durationMs) { requested = StickCommand.ZERO; event(AuthEvent.arrive, nowMs); settleSince = 0L }
            }
            is Motion.Leg, is Motion.Nudge -> {
                val s = LegSupervisor.step(m.leg!!, i.t, nowMs, stateSince, progress)
                legStep = s
                requested = s.command
                passed += s.passedSpots
                when {
                    s.fault != null -> revoke(s.fault, nowMs)
                    s.arrive -> { requested = StickCommand.ZERO; event(AuthEvent.arrive, nowMs); settleSince = 0L }
                }
            }
            is Motion.Line -> {
                val s = LineSupervisor.step(m.spec, i.t, nowMs, stateSince, progress)
                legStep = s
                requested = s.command
                shoot = s.shootSpot
                when {
                    s.fault != null -> revoke(s.fault, nowMs)
                    s.arrive -> { requested = StickCommand.ZERO; event(AuthEvent.arrive, nowMs); settleSince = 0L }
                }
            }
            is Motion.Retrace -> {
                val s = RetracePath.step(m.spec, i.t, nowMs, stateSince, retrace, i.wallMs ?: System.currentTimeMillis())
                legStep = s
                requested = s.command
                when {
                    s.fault != null -> revoke("${s.fault} Hovering: fly back by hand or use Return home.", nowMs)
                    s.arrive -> { requested = StickCommand.ZERO; event(AuthEvent.arrive, nowMs); settleSince = 0L }
                }
            }
            Motion.Hand -> {
                if (i.screen.maxAbs > 0.0) handMovedAt = nowMs
                requested = ScreenSticks.command(i.screen, maxMs = i.topMs)
                if (nowMs - maxOf(stateSince, handMovedAt) >= ScreenSticks.IDLE_MS) { requested = StickCommand.ZERO; event(AuthEvent.arrive, nowMs); settleSince = 0L }
            }
            is Motion.Remote -> {
                if (i.remote.maxAbs > 0.0) handMovedAt = nowMs
                val (c, why) = RemoteSticks.limit(ScreenSticks.command(i.remote, maxMs = i.topMs), i.t, i.wallMs, i.wires)
                requested = c; limitNote = why
                if (nowMs - maxOf(stateSince, handMovedAt) >= RemoteSticks.IDLE_MS) { requested = StickCommand.ZERO; event(AuthEvent.arrive, nowMs); settleSince = 0L }
            }
            null -> revoke("No motion to run.", nowMs)
        }
    }

    /** The command for this tick: only TRACK may be nonzero; NEUTRAL and BRAKE send zero; nothing else sends. */
    private fun out(): StickOutput {
        val vs = virtualSticksWanted
        val send = when (auth) {
            Authority.NEUTRAL, Authority.BRAKE -> StickCommand.ZERO
            Authority.TRACK -> guarded(requested ?: StickCommand.ZERO, lastT)
            else -> null
        }
        filtered = send
        if (auth != Authority.TRACK) requested = if (send != null) StickCommand.ZERO else null
        // a photo only from the tick that asked for it, and only while that run is still tracking or just arrived
        val photo = shoot?.takeIf { auth == Authority.TRACK || auth == Authority.BRAKE }
        shoot = null
        val through = passed.toList()
        passed.clear()
        return StickOutput(vs, send, epoch, photo, through)
    }

    // ---------------- helpers ----------------

    private val virtualSticksWanted: Boolean
        get() = auth == Authority.ENABLING || auth == Authority.NEUTRAL || auth == Authority.TRACK || auth == Authority.BRAKE
    private var lastT: Telemetry = Telemetry()
    private var lastIn: StickInput? = null
    /** The photo the line asked for on this tick, handed out once by [out]. */
    private var shoot: Int? = null
    /** The waypoints a route run flew through on this tick, handed out once by [out]. */
    private val passed = ArrayList<Int>()

    private fun set(a: Authority, nowMs: Long) {
        if (a == auth) return
        val wasRun = auth in RUN
        auth = a; stateSince = nowMs
        // leaving the run (stop, fault, release, lockout): every output still in flight is obsolete
        if (wasRun && a !in RUN) epoch++
    }

    private fun event(e: AuthEvent, nowMs: Long) = set(AuthorityContract.next(auth, e), nowMs)

    /** A fault: the second one in a flight latches land-first, as does any lost link (spec S13, contract priority). */
    private fun revoke(why: String, nowMs: Long) {
        locksSinceLanding++
        if (locksSinceLanding >= 2) { latch(AuthEvent.lostOrRepeat, "Second lockout this flight: $why", nowMs); return }
        reason = why
        event(AuthEvent.fault, nowMs)
    }

    private fun latch(e: AuthEvent, why: String, nowMs: Long) { reason = why; event(e, nowMs) }

    private fun unresolved(why: String, nowMs: Long) { reason = why; event(AuthEvent.unresolved, nowMs) }

    /** Second phone sticks end because their link isn't good enough: STOP's path, so it never counts toward land first. */
    private fun handBack(why: String, nowMs: Long) {
        val from = (motion as? Motion.Remote)?.from ?: "the second phone"
        stop(nowMs)
        reason = "Sticks taken back from $from: $why"
        note = "$why Control is back on the remote."
    }

    /**
     * Never push up past the height limit (the move just stops climbing there), nor down without a height reading. There is no
     * floor: with a height reading nothing here stops a descent near the ground. Then the speed cap across.
     */
    private fun guarded(c: StickCommand, t: Telemetry): StickCommand {
        var up = c.upMs
        val h = t.heightM
        // no height reading: never push down blind
        if (h == null && up < 0) up = 0.0
        if (h != null && h >= MAX_HEIGHT_M && up > 0) up = 0.0
        // at DJI's faster vertical limits, ease in so the ceiling isn't overshot: at most the room left, per second
        if (h != null && up > 0) up = min(up, max(0.0, MAX_HEIGHT_M - h))
        val c2 = c.copy(upMs = up)
        // up to the pilot's top speed; slower for what the front sensors see only when the pilot turned that on (core/AutoSpeed.kt)
        val i = lastIn
        // a run fighting the wind may ask for more than Top speed to hold it over the ground, never past the drone's most
        val top = max(i?.topMs ?: StickCommand.MAX_HORIZONTAL_MS, (motion as? Motion.Leg)?.spec?.route?.takeIf { it.fightWind }?.maxMs ?: 0.0)
        return c2.clamped(if (i?.obstacleSlow == true) min(top, AutoSpeed.allowedMs(c2, t.model, t.obstacles, i.wallMs)) else top)
    }

    private fun stateFresh(i: StickInput): Boolean = (i.stateAgeMs ?: Long.MAX_VALUE) <= STALE_MS

    /** Both directions must be present and strong enough (pack 05 A02). */
    private fun linkProblem(t: Telemetry): String? {
        val up = t.uplinkPct; val down = t.downlinkPct
        return when {
            up == null && down == null -> "Remote link quality isn't reported."
            up == null -> "Remote-to-drone link quality isn't reported."
            down == null -> "Drone-to-remote link quality isn't reported."
            up < WEAK_LINK_PCT || down < WEAK_LINK_PCT -> "Weak remote link (up $up%, down $down%)."
            else -> null
        }
    }

    private fun lostReason(i: StickInput): String? = when {
        !i.t.connected -> "The drone disconnected."
        !i.t.stateFresh || !stateFresh(i) -> "The flight controller stopped reporting. The app can't reach the drone; its own signal-loss setting is in charge."
        else -> null
    }

    /** Faults that end automation now, armed or moving: DJI's own actions, battery, GPS, airspace, lifecycle. */
    private fun hardStop(i: StickInput): String? {
        val t = i.t
        return when {
            !i.supported -> "This drone can't take virtual sticks."
            !i.appInFront -> "The app left the screen."
            !t.flying -> NOT_FLYING
            t.goingHome -> "The drone is returning home (DJI is in control)."
            t.landing || t.landingConfirmationNeeded -> "The drone is landing."
            batteryStop(t) -> "Battery ${t.batteryPct ?: "?"}%: time to fly back by hand."
            (t.gpsLevel ?: 0) < MIN_GPS_RUNNING -> "GPS too weak to hold position."
            i.flyZoneNotice != null -> "DJI fly-zone notice."
            else -> null
        }
    }

    /**
     * The battery level that ends automation. A return along the path is meant for the end of a flight, so it runs past the
     * usual [STOP_BATTERY] and stops only when critical; its own check keeps enough for the rest plus a reserve (RetracePath).
     */
    private fun batteryStop(t: Telemetry): Boolean {
        val forReturn = if (auth == Authority.ARMED || auth == Authority.DISARMED || auth == Authority.CAPTURED) armedFor is Motion.Retrace else motion is Motion.Retrace
        if (forReturn)
            return t.batteryCritical || (t.batteryPct ?: 0) <= FlightSafety.CRITICAL_BATTERY
        return t.batteryCritical || t.batteryLow || (t.batteryPct ?: 0) <= STOP_BATTERY
    }

    private fun planProblem(i: StickInput): String? {
        if (auth != Authority.WARN && !auth.motionCapable) return null
        val rev = when (val m = motion) { is Motion.Leg -> m.spec.planRevision; is Motion.Line -> m.spec.planRevision; else -> return null }
        return if (i.planRevision != rev) "The scan plan changed (for example the heights were re-measured)." else null
    }

    /** A cause that would fault again right away: clearing waits for it to go. */
    private fun causeNow(i: StickInput): String? = lostReason(i) ?: hardStop(i)?.takeIf { it != NOT_FLYING } ?: linkProblem(i.t)

    /** What must be true to arm or to start a run. */
    private fun readiness(i: StickInput, forStart: Boolean, m: Motion? = null): String? {
        lastT = i.t
        val t = i.t
        lostReason(i)?.let { return it }
        hardStop(i)?.let { return it }
        linkProblem(t)?.let { return it }
        val up = t.uplinkPct ?: 0; val down = t.downlinkPct ?: 0
        return when {
            up < STABLE_LINK_PCT || down < STABLE_LINK_PCT -> "Remote link must be steady: up $up%, down $down% (needs $STABLE_LINK_PCT% both ways)."
            (t.gpsLevel ?: 0) < MIN_GPS_START -> "Needs strong GPS (level $MIN_GPS_START of 5)."
            !forStart && m !is Motion.Retrace && (t.batteryPct ?: 0) <= ARM_BATTERY -> "Battery must be over $ARM_BATTERY% to arm."
            !t.homeSet -> "No home point recorded yet."
            i.failSafe == FailSafe.UNKNOWN -> "Read the drone's signal-loss setting first."
            i.failSafeAgeMs == null || i.failSafeAgeMs > FAILSAFE_FRESH_MS -> "Reading the drone's signal-loss setting again…"
            i.pilot.sticks == null || i.pilotAgeMs == null -> "The remote isn't reporting its sticks, so automation stays off. The manual guide still works."
            i.pilotAgeMs > PILOT_FRESH_MS -> "The remote's stick reports are late."
            i.pilot.sticks.maxAbs > PILOT_DEADBAND -> "Let go of the sticks."
            (i.offVerifiedAgeMs ?: Long.MAX_VALUE) > OFF_FRESH_MS -> "Waiting for the drone to confirm virtual sticks are off."
            forStart && t.horizontalSpeedMs > 1.0 -> "Bring the drone to a hover first."
            else -> null
        }
    }

    /** Whether this particular run is allowed here. */
    private fun motionBlock(m: Motion, i: StickInput): String? = when (m) {
        is Motion.AxisCheck -> null
        is Motion.Leg -> when {
            i.routeBlock != null && !m.spec.approach -> i.routeBlock
            i.planRevision != m.spec.planRevision -> "The scan plan changed since the review."
            else -> {
                val run = m.spec.route
                val env = if (m.spec.approach && run != null) i.envelope?.let { MissionQuickStart.envelope(it, run) } else i.envelope
                LegSupervisor.review(m.spec, i.spot, env, i.t, requireTerrain = i.real && !i.t.simulatorActive).firstOrNull()
            }
        }
        is Motion.Line -> when {
            i.routeBlock != null -> i.routeBlock
            i.planRevision != m.spec.planRevision -> "The scan plan changed since the review."
            else -> LineSupervisor.review(m.spec, i.envelope, i.t, requireTerrain = i.real).firstOrNull()
        }
        is Motion.Nudge -> CoPilot.review(m.spec, i.t).firstOrNull()
        Motion.Hand -> null
        is Motion.Remote -> RemoteSticks.linkProblem(i.remotePct)
        is Motion.Retrace -> RetracePath.review(m.spec, i.t).firstOrNull()
    }

    /** Seconds left in the warning, rounded up, or null outside it. */
    fun countdownLeftSec(nowMs: Long): Int? =
        if (auth == Authority.WARN) (((warnForMs - (nowMs - stateSince)).coerceAtLeast(0L) + 999) / 1000).toInt() else null

    /** Seconds the link has been weak, or null. */
    fun weakForSec(nowMs: Long): Int? = if (weakSince == 0L) null else ((nowMs - weakSince) / 1000).toInt()

    /** How long the current state has lasted. */
    fun inStateMs(nowMs: Long): Long = nowMs - stateSince

    /** What the next move will push (for the preview), or null when no move is coming. */
    fun preview(): StickCommand? = when (val m = motion) {
        null -> null
        is Motion.AxisCheck -> if (auth == Authority.WARN || auth == Authority.ENABLING || auth == Authority.NEUTRAL) m.move.command else null
        is Motion.Leg -> if (auth == Authority.WARN || auth == Authority.ENABLING || auth == Authority.NEUTRAL) firstLegCommand(m.spec) else null
        is Motion.Line -> if (auth == Authority.WARN || auth == Authority.ENABLING || auth == Authority.NEUTRAL) {
            val err = lastT.aircraftYawDeg?.let { Geo.norm180(m.spec.bearingDeg - it) }
            if (err != null && kotlin.math.abs(err) > LegSupervisor.FACE_DEG) StickCommand(yawDegS = err.coerceIn(-LegSupervisor.TURN_DEG_S, LegSupervisor.TURN_DEG_S))
            else StickCommand(forwardMs = LineSupervisor.MIN_SPEED_MS)
        } else null
        is Motion.Nudge -> if (auth == Authority.WARN || auth == Authority.ENABLING || auth == Authority.NEUTRAL) CoPilot.firstCommand(m.spec, lastT.aircraftYawDeg) else null
        // nothing moves until a finger moves a stick
        Motion.Hand, is Motion.Remote -> null
        is Motion.Retrace -> if (auth == Authority.WARN || auth == Authority.ENABLING || auth == Authority.NEUTRAL) {
            val yaw = lastT.aircraftYawDeg; val pos = lastT.position
            val err = if (yaw != null && pos != null && m.spec.corners.size > 1) Geo.norm180(Geo.bearingDeg(pos, m.spec.corners[1]) - yaw) else 0.0
            val dh = m.spec.floors.first() - (lastT.heightM ?: 0.0)
            when {
                dh > 1.0 -> StickCommand(upMs = (0.5 * dh).coerceAtMost(LegSupervisor.CLIMB_MS))
                kotlin.math.abs(err) > LegSupervisor.FACE_DEG + 10 -> StickCommand(yawDegS = err.coerceIn(-LegSupervisor.TURN_DEG_S, LegSupervisor.TURN_DEG_S))
                else -> StickCommand(forwardMs = 1.0)
            }
        } else null
    }

    private fun firstLegCommand(s: LegSpec): StickCommand {
        s.route?.let { r ->
            // a route run turns onto its first stretch, else starts forward
            val yaw = lastT.aircraftYawDeg ?: return StickCommand(forwardMs = AutoSpeed.MIN_MS)
            val err = Geo.norm180(Geo.bearingDeg(r.corners[0], r.corners[1]) - yaw)
            return if (kotlin.math.abs(err) > RouteRun.TURN_FIRST_DEG) StickCommand(yawDegS = (1.5 * err).coerceIn(-StickCommand.MAX_YAW_DEG_S, StickCommand.MAX_YAW_DEG_S))
            else StickCommand(forwardMs = AutoSpeed.MIN_MS)
        }
        s.turnToYawDeg?.let { want ->
            // a turn in place previews its turn only
            val yaw = lastT.aircraftYawDeg ?: return StickCommand(yawDegS = LegSupervisor.TURN_DEG_S)
            return StickCommand(yawDegS = (1.0 * Geo.norm180(want - yaw)).coerceIn(-LegSupervisor.TURN_DEG_S, LegSupervisor.TURN_DEG_S))
        }
        val yaw = lastT.aircraftYawDeg ?: return StickCommand(forwardMs = s.speedCapMs)
        val err = Geo.norm180(s.bearingDeg - yaw)
        return if (kotlin.math.abs(err) > LegSupervisor.FACE_DEG) StickCommand(yawDegS = (1.0 * err).coerceIn(-LegSupervisor.TURN_DEG_S, LegSupervisor.TURN_DEG_S))
        else StickCommand(forwardMs = s.speedCapMs)
    }

    /** Remember the newest telemetry for the filters and the preview. */
    fun observe(t: Telemetry) { lastT = t }

    companion object {
        private const val NOT_FLYING = "The drone isn't flying."
        private const val REMOTE_SILENT = "The remote's stick reports stopped, so the app can't see you take over."
        private val RUN = setOf(Authority.WARN, Authority.ENABLING, Authority.NEUTRAL, Authority.TRACK, Authority.BRAKE)
        const val COUNTDOWN_MS = 5_000L
        const val WEAK_LINK_MS = 5_000L
        /** Zero sticks for this long when virtual sticks come on, so the first command is never a stale one. */
        const val NEUTRAL_MS = 200L
        const val NEUTRAL_DEADLINE_MS = 2_000L
        const val ENABLE_DEADLINE_MS = 3_000L
        /** No release confirmation by this: control unconfirmed (UNKNOWN). The warning shows after 1 s. */
        const val RELEASE_DEADLINE_MS = 4_000L
        const val RELEASE_WARNING_MS = 1_000L
        /** No flight-controller callback for this long: the link is gone (spec S12, stricter than the 2 s generic watchdog). */
        const val STALE_MS = 1_000L
        const val FAILSAFE_FRESH_MS = 15_000L
        const val PILOT_FRESH_MS = 1_000L
        /**
         * No stick report from the remote for this long stops a run: the app couldn't see the pilot take over. Twice what a start
         * needs ([PILOT_FRESH_MS]), so one late report never stops a run. Proposed, not measured on a real remote.
         */
        const val PILOT_SILENT_MS = 2_000L
        /** Virtual sticks read back off within this to arm, start or clear. */
        const val OFF_FRESH_MS = 6_000L
        const val ARM_TIMEOUT_MS = 180_000L
        const val MAX_MOVE_MS = 30_000L
        /** Below this either way: weak (spec S11: 40 %). */
        const val WEAK_LINK_PCT = 40
        /** Needed both ways to arm or start (spec S1: 70 %). */
        const val STABLE_LINK_PCT = 70
        const val ARM_BATTERY = 50
        const val STOP_BATTERY = 35
        const val MIN_GPS_START = 4
        const val MIN_GPS_RUNNING = 3
        /** 400 ft above takeoff. Moves never push up past this. There is no lowest height (no floor since Dec 31). */
        const val MAX_HEIGHT_M = FlightSafety.LEGAL_HEIGHT_M
        /** A stick moved more than this (33 of 660) counts as the pilot taking over (spec S8). */
        const val PILOT_DEADBAND = 0.05
    }
}
