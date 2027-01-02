package com.dronesurvey.app.fork

import android.content.SharedPreferences
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.util.Log
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.app.drone.Done
import com.dronesurvey.app.drone.DroneSource
import com.dronesurvey.app.drone.StickLink
import com.dronesurvey.core.Authority
import com.dronesurvey.core.AutoStickGuard
import com.dronesurvey.core.FailSafe
import com.dronesurvey.core.FlightEnvelope
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LegSpec
import com.dronesurvey.core.LegStep
import com.dronesurvey.core.LegSupervisor
import com.dronesurvey.core.LineSpec
import com.dronesurvey.core.LineSupervisor
import com.dronesurvey.core.Motion
import com.dronesurvey.core.PilotEdges
import com.dronesurvey.core.PilotInput
import com.dronesurvey.core.MissionPowerLine
import com.dronesurvey.core.MissionQuickStart
import com.dronesurvey.core.RemoteStickLink
import com.dronesurvey.core.RetracePath
import com.dronesurvey.core.RetraceSpec
import com.dronesurvey.core.RouteRun
import com.dronesurvey.core.ScanPass
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.ScanSpot
import com.dronesurvey.core.StickCommand
import com.dronesurvey.core.StickInput
import com.dronesurvey.core.StickMove
import com.dronesurvey.core.StickPositions
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.TestMoves
import com.dronesurvey.core.TrailRecorder
import com.dronesurvey.core.Units
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The one leg the pilot can authorise next: the guided scan's current spot, checked against the plan's boundary. */
data class LegReview(
    val spec: LegSpec,
    /** 1-based spot number and the plan's spot count. */
    val number: Int,
    val total: Int,
    val pass: ScanPass,
    val distanceM: Double,
    val climbM: Double,
    /** Empty when the leg passes review. */
    val problems: List<String>,
    /** For a planner mission's waypoint: what the plan asks for on arrival (shown, never done by the app). */
    val note: String? = null,
)

/** The fly-through line the pilot can authorise next (default off): from the spot the drone is over to the end of its scan line. */
data class LineReview(
    val spec: LineSpec,
    /** Empty when the line passes review. */
    val problems: List<String>,
)

/** Return along my path, as the panel shows it: the way back from here (null with no trail near the drone) and what blocks it. */
data class RetraceReview(
    val spec: RetraceSpec?,
    /** Empty when the return passes review. */
    val problems: List<String>,
    val trailPoints: Int,
    val timeS: Double?,
    val batteryNeedPct: Double?,
    /** Why arming for the return can't happen now, and why the return can't start now (null when it can). */
    val armBlock: String?,
    val startBlock: String?,
)

/** What the screen shows about automated sticks. */
data class AutoSticksView(
    val auth: Authority = Authority.OFF,
    val enabled: Boolean = false,
    val motion: Motion? = null,
    /** Why it's locked (or the last fault). */
    val reason: String? = null,
    /** The last notice for the pilot (canceled, done, cleared). */
    val note: String? = null,
    /** The last error from the drone or the app. */
    val message: String? = null,
    /** Where the next move will push the sticks (during the warning), or null. */
    val preview: StickCommand? = null,
    /** The last command actually handed to the drone, how long ago, and how long ago the drone answered one. */
    val lastSubmitted: StickCommand? = null,
    val submittedAgoMs: Long? = null,
    val answeredAgoMs: Long? = null,
    val countdownSec: Int? = null,
    /** Seconds the link has been weak, or null. */
    val weakForSec: Int? = null,
    val inStateMs: Long = 0,
    val pilot: PilotInput = PilotInput(),
    /** How old the remote's stick report and the flight controller's state are (receipt time), or null if never. */
    val pilotAgeMs: Long? = null,
    /** A pushed stick has been seen on this link. */
    val sticksSeen: Boolean = false,
    val stateAgeMs: Long? = null,
    val failSafe: FailSafe = FailSafe.UNKNOWN,
    val failSafeAgeMs: Long? = null,
    /** The signal-loss choice the pilot asked for, until a readback shows it. */
    val failSafeAsked: FailSafe? = null,
    /** How long ago a readback showed virtual sticks off on this link, or null. */
    val offVerifiedAgeMs: Long? = null,
    val uplinkPct: Int? = null,
    val downlinkPct: Int? = null,
    val armBlock: String? = null,
    /** Why an axis check can't start now (null when it can). */
    val axisBlock: String? = null,
    val leg: LegReview? = null,
    /** Why the reviewed leg can't start now (null when it can). */
    val legBlock: String? = null,
    /** The fly-through line here, when lines are switched on and the drone is at the start of one. */
    val line: LineReview? = null,
    val lineBlock: String? = null,
    /** Why on-screen sticks can't start now (null when they can). */
    val handBlock: String? = null,
    /** Second phone sticks: why they can't start now, the stick link's quality, and why they're held back right now. */
    val remoteBlock: String? = null,
    val remotePct: Int? = null,
    val limitNote: String? = null,
    /** The running leg's latest step. */
    val legStep: LegStep? = null,
    val supported: Boolean = false,
    val real: Boolean = false,
    val simulator: Boolean = false,
    val returnHeightM: Int? = null,
    /** Newest last: state changes with their time and cause. */
    val trace: List<String> = emptyList(),
    val stopShown: Boolean = false,
    val locksSinceLanding: Int = 0,
    /** Return along my path, while it's switched on (default off). */
    val retrace: RetraceReview? = null,
    /** What a one-tap mission does next while no leg moves (taking off, getting ready, a photo stop), to say beside STOP; else null. */
    val missionLine: String? = null,
) {
    /** The panel shows its "on" side while the switch is on or a lockout stands. */
    val on: Boolean get() = enabled || auth.latched
    val active: Boolean get() = auth == Authority.WARN || auth.motionCapable
    val locked: Boolean get() = auth.latched
}

/**
 * Runs [AutoStickGuard] about 10 times a second and does what it says, against the drone's own answers: virtual sticks count as
 * on only once read back on, off only once read back off; commands go out only while the guard's state allows them and its
 * epoch is current (Astra pack 05).
 *
 * One guard per drone kind (the demo drone and the real one), so landing the demo drone can never clear a real drone's lockout.
 * A lockout and an unfinished run are saved at once and survive a restart (pack 05 A01, A06, C08).
 */
class AutoSticksController(
    private val scope: CoroutineScope,
    private val source: StateFlow<DroneSource>,
    private val telemetry: StateFlow<Telemetry>,
    private val prefs: SharedPreferences?,
    private val scanSession: () -> ScanSession?,
    /** A line about spot n's arrival (a planner mission's actions), or null. */
    private val spotNote: (Int) -> String? = { null },
    /** Why the route refuses automated legs now (a mission's takeoff check), or null. Only ever adds a refusal. */
    private val legGate: () -> String? = { null },
    /** Fly-through lines are switched on for the current route (default off). */
    private val linesAllowed: () -> Boolean = { false },
    /** Take the photo a fly-through line asks for, for spot n (its result is logged with [record]). */
    private val shoot: (Int) -> Unit = {},
    /** The open mission's mapped power lines, which second phone sticks keep clear of. */
    private val wires: () -> List<MissionPowerLine> = { emptyList() },
    /** Return along my path is switched on (default off). The trail is kept either way. */
    private val retraceAllowed: () -> Boolean = { false },
    /** The pilot's top speed for automated flight, m/s (kept inside each drone's limit by core/AutoSpeed.kt). */
    private val topSpeed: () -> Double = { com.dronesurvey.core.AutoSpeed.DEFAULT_MS },
    /** The pilot's choice to slow for what the front sensors see (off by default). */
    private val obstacleSlow: () -> Boolean = { false },
    /** The pilot's Smooth, Normal or Sport feel, and Fight wind (core/AutoSpeed.kt FlightFeel, core/RouteRun.kt). */
    private val feel: () -> com.dronesurvey.core.FlightFeel = { com.dronesurvey.core.FlightFeel.NORMAL },
    private val fightWind: () -> Boolean = { false },
    /** A fluid route run flew through waypoint n of the running mission: count it done. */
    private val passed: (Int) -> Unit = {},
    /** Waypoint n of the running mission asks for a photo: a one-tap mission takes it on arrival (core/MissionQuickStart.kt). */
    private val photoAt: (Int) -> Boolean = { false },
) {
    /** The second phone's stick frames, written by the second phone link (companion/CompanionHost.kt), read on each tick. */
    val remoteLink = RemoteStickLink()

    private val guards = mapOf(true to AutoStickGuard(), false to AutoStickGuard())
    private var real = false
    private val guard: AutoStickGuard get() = guards.getValue(real)
    /** Where each kind of drone flew this flight, for Return along my path. Kept only in memory: a restart starts a new trail. */
    private val trails = mapOf(true to TrailRecorder(), false to TrailRecorder())
    private val trail: TrailRecorder get() = trails.getValue(real)
    private var cachedPlan: RetraceSpec? = null
    private var retracePlanAt = 0L

    private val _view = MutableStateFlow(AutoSticksView())
    val view: StateFlow<AutoSticksView> = _view

    @Volatile private var resumed = true
    @Volatile private var focused = true
    private val appInFront: Boolean get() = resumed && focused
    private var boundTo: DroneSource? = null

    // ---------------- what the drone told us, per link ----------------
    /** True from the moment virtual sticks were asked on until a readback shows them off. */
    private var vsMaybeOn = false
    /** Set at start when the app stopped during an automated run; used once, by the first link. */
    private var restoredOpen = false
    /** True once a readback showed virtual sticks on for the current run. */
    private var vsOn = false
    /** Operation ids: an answer to an older request is ignored. */
    private var op = 0
    private var modeOp = 0
    private var modeAt = 0L
    private var sendOp = 0
    private var sendAt = 0L
    private var readOp = 0
    private var readAt = 0L
    private var offVerifiedAt: Long? = null
    private var lastReleaseTry = 0L
    private var lastRead = 0L
    private var lastSubmitted: StickCommand? = null
    private var submittedAt = 0L
    private var answeredAt = 0L
    private var lastFailSafeRefresh = 0L
    private var failSafeAsked: FailSafe? = null
    private var lastBeepSec: Int? = null
    private var lastAuth: Authority? = null
    private val trace = ArrayDeque<String>()
    private var message: String? = null
    /** The on-screen sticks as last touched; the guard reads them only while an on-screen session is tracking. */
    @Volatile private var screen = StickPositions.CENTRE
    private val savedLatch = mutableMapOf<Boolean, String?>()
    private val tone: ToneGenerator? by lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull() }
    private val clock = SimpleDateFormat("HH:mm:ss.S", Locale.US)

    private val link: StickLink? get() = source.value.sticks
    private fun now() = SystemClock.elapsedRealtime()

    init {
        for ((r, g) in guards) {
            val k = key(r)
            val name = prefs?.getString("$k.latch", null)
            val latch = Authority.entries.firstOrNull { it.name == name }
            g.restore(latch, prefs?.getBoolean("$k.open", false) == true, prefs?.getString("$k.why", null))
            savedLatch[r] = name
        }
        // an automated run was open when the app stopped: virtual sticks may still be on, so keep releasing them and keep
        // STOP on screen until a readback shows them off
        restoredOpen = guards.keys.any { prefs?.getBoolean("${key(it)}.open", false) == true }
        scope.launch {
            while (isActive) {
                runCatching { step() }.onFailure { Log.e(TAG, "step", it); guard.fault("App error: ${it.message}", now()) }
                delay(TICK_MS)
            }
        }
    }

    private fun key(r: Boolean) = if (r) "real" else "demo"

    // ---------------- the tick ----------------

    private fun step() {
        val src = source.value
        if (src !== boundTo) rebind(src)
        val l = link
        val n = now()

        // expire what the drone never answered before deciding anything (pack 05 P0)
        if (sendOp != 0 && n - sendAt > NO_ANSWER_MS) { sendOp = 0; guard.fault("The drone stopped answering stick commands.", n) }
        if (modeOp != 0 && n - modeAt > MODE_ANSWER_MS) modeOp = 0
        if (readOp != 0 && n - readAt > NO_ANSWER_MS) readOp = 0

        // keep the signal-loss setting fresh while the feature is on and nothing is moving
        if (guard.enabled && !guard.active && n - lastFailSafeRefresh > FAILSAFE_REFRESH_MS) { lastFailSafeRefresh = n; l?.refreshFailSafe() }

        // pilot edges are acted on only while something is armed; otherwise they're just the pilot flying
        val edges = l?.takeEdges() ?: PilotEdges()
        val inp = input(n, if (guard.auth != Authority.OFF && guard.auth != Authority.DISARMED) edges else PilotEdges())
        // ...except before a one-tap mission's first leg (taking off, getting ready): a touch there ends it before it starts
        if (quickPrep) MissionQuickStart.takenOver(inp.copy(edges = edges))?.let { endQuick("$it You're flying.") }
        val wasArmed = guard.auth == Authority.ARMED || guard.active
        val out = guard.tick(inp, n)
        trail.observe(inp.t, n, returning = guard.motion is Motion.Retrace && guard.active)

        if (l != null) {
            // virtual sticks on: save the open run first, then ask, then believe only the readback
            if (out.virtualSticks && !vsMaybeOn && modeOp == 0) enable(l)
            // virtual sticks off (or maybe still on): zero, ask off, read back; again every second until a readback says off
            if (!out.virtualSticks && vsMaybeOn && modeOp == 0 && n - lastReleaseTry > RELEASE_RETRY_MS) release(l)
            // nothing asked for them: read back now and then, to unlock arming and the ground reset, and to catch them on unexpectedly
            // (also during the warning, so the end-of-warning check finds a fresh read-back)
            if (!vsMaybeOn && !guard.auth.motionCapable && readOp == 0 && n - lastRead > READBACK_MS && (guard.enabled || guard.auth.latched)) readBack(l)
            // a command, only after the send boundary's own check: state, epoch and a confirmed mode
            out.send?.let { c -> if (vsOn && sendOp == 0 && out.epoch == guard.epoch && guard.auth in SENDING) submit(l, c, n) }
        }
        // a fly-through line passed a spot: its photo, only for the run that asked
        out.shootSpot?.let { i -> if (out.epoch == guard.epoch) { log("Line: photo asked for spot ${i + 1}"); shoot(i) } }
        // a route run flew through waypoints: they're done, only for the run that passed them
        if (out.epoch == guard.epoch) out.passedSpots.forEach { i -> log("Route: flew through waypoint ${i + 1}"); passed(i) }

        quickTick(inp, n)
        traceChanges()
        persist()
        beep(n)
        val armedNow = guard.auth == Authority.ARMED || guard.active
        if (armedNow != wasArmed) l?.armed(armedNow)
        publish(inp, n)
    }

    private fun rebind(src: DroneSource) {
        val old = boundTo
        // a one-tap mission never carries over to the other drone, whatever that one's guard was left at
        if (old != null) endQuick("Switched between demo and the real drone.")
        val oldReal = real
        boundTo = src
        real = src !is DemoDrone
        if (old != null) {
            val g = guards.getValue(oldReal)
            // virtual sticks on the old link: ask them off; no readback can come, so the old guard stays unresolved
            if (vsMaybeOn) old.sticks?.setVirtualSticks(false) {}
            if (g.active || vsMaybeOn) g.fault("Switched between demo and the real drone.", now()) else if (g.auth == Authority.ARMED) g.stop(now())
            old.sticks?.onLinkChange(null)
        }
        resetLink()
        src.sticks?.onLinkChange { scope.launch { linkChanged() } }
        src.sticks?.refreshFailSafe()
        src.sticks?.takeEdges()
    }

    private fun resetLink() {
        // the first link after a restart that left a run open: the sticks may still be on, so release and read back first
        vsMaybeOn = guard.auth.motionCapable || restoredOpen
        restoredOpen = false
        vsOn = false
        modeOp = 0; sendOp = 0; readOp = 0
        offVerifiedAt = null
        lastSubmitted = null
    }

    /** The link ended or changed under us (USB, a new drone): nothing earlier counts, and a run stops at once. */
    private fun linkChanged() {
        val n = now()
        offVerifiedAt = null; vsOn = false
        modeOp = 0; sendOp = 0; readOp = 0
        if (guard.active) guard.tick(input(n), n)
        // a press may have been lost with the old link: a one-tap mission between legs doesn't wait for the next tick
        if (!guard.active) endQuick(guard.reason ?: "The link to the drone changed.")
        traceChanges(); persist(); publish()
    }

    private fun runningLeg(): LegSpec? = (guard.motion as? Motion.Leg)?.spec?.takeIf { guard.active || guard.auth == Authority.ARRIVED }
    private fun runningLine(): LineSpec? = (guard.motion as? Motion.Line)?.spec?.takeIf { guard.active || guard.auth == Authority.ARRIVED }

    private fun input(n: Long, edges: PilotEdges = PilotEdges()): StickInput {
        val l = link
        val t = telemetry.value
        val s = scanSession()
        val leg = runningLeg()
        val spot = s?.let { ss -> if (leg != null) ss.plan.spots.getOrNull(leg.spotIndex) else ss.targetSpot }
        return StickInput(
            t = t, pilot = l?.pilot?.value ?: PilotInput(), pilotAgeMs = l?.pilotAtMs?.let { n - it }, sticksSeen = l?.sticksSeen == true,
            edges = edges, failSafe = l?.failSafe?.value ?: FailSafe.UNKNOWN,
            appInFront = appInFront, supported = l != null, stateAgeMs = l?.stateAtMs?.let { n - it },
            // DJI's FlySafe messages live in the fly-zone view; they expire there once DJI stops repeating them
            flyZoneNotice = source.value.flyZones.value.notices.firstOrNull()?.djiText,
            failSafeAgeMs = l?.failSafeReadAtMs?.let { n - it }, real = real, offVerifiedAgeMs = offVerifiedAt?.let { n - it },
            planRevision = s?.let { revision(it) }, spot = spot, envelope = s?.let { envelope(it) },
            spotsDone = s?.done?.keys ?: emptySet(),
            routeBlock = if (s != null) legGate() else null,
            screen = screen,
            remote = remoteLink.sticks(n), remotePct = remoteLink.quality(n),
            wallMs = System.currentTimeMillis(), wires = wires(), topMs = top(t), obstacleSlow = obstacleSlow(), feel = feel(), fightWind = fightWind(),
        )
    }

    private fun top(t: Telemetry): Double = com.dronesurvey.core.AutoSpeed.topMs(t.model, topSpeed())

    /** A fingerprint of the plan's spots and boundary: re-measured heights or a moved corner cancel a reviewed leg. */
    private fun revision(s: ScanSession): Int =
        s.plan.spots.map { listOf(it.position.lat, it.position.lon, it.heightM) }.hashCode() * 31 + s.plan.area.hashCode()

    private fun envelope(s: ScanSession): FlightEnvelope = FlightEnvelope.of(s.plan.area, s.plan.spots.map { it.position })

    // ---------------- talking to the drone ----------------

    private fun enable(l: StickLink) {
        val id = ++op
        modeOp = id; modeAt = now()
        vsMaybeOn = true
        persistOpen(true)
        l.setVirtualSticks(true, onMain { e ->
            if (modeOp != id) return@onMain
            modeOp = 0
            if (e != null) { message = "Virtual sticks: $e"; guard.fault("The drone refused virtual sticks: $e", now()); return@onMain }
            // a success answer isn't proof: read it back
            val rid = ++op
            readOp = rid; readAt = now()
            l.readVirtualSticks { on, err ->
                scope.launch {
                    if (readOp == rid) readOp = 0
                    when (on) {
                        true -> { vsOn = true; guard.enableVerified(now()) }
                        false -> guard.fault("The drone said yes but reads back virtual sticks off.", now())
                        null -> guard.fault("Couldn't read virtual sticks back: ${err ?: "no answer"}", now())
                    }
                    traceChanges(); publish()
                }
            }
        })
    }

    private fun release(l: StickLink) {
        val n = now()
        lastReleaseTry = n
        // a zero first, so nothing old keeps pushing while the mode changes
        if (vsOn) l.send(StickCommand.ZERO) {}
        vsOn = false
        val id = ++op
        modeOp = id; modeAt = n
        l.setVirtualSticks(false, onMain { e ->
            if (modeOp == id) modeOp = 0
            if (e != null) Log.w(TAG, "virtual sticks off: $e (asking again)")
            readBack(l)
        })
    }

    private fun readBack(l: StickLink) {
        val id = ++op
        readOp = id; readAt = now(); lastRead = readAt
        l.readVirtualSticks { on, _ ->
            scope.launch {
                if (readOp != id) return@launch
                readOp = 0
                val n = now()
                when (on) {
                    false -> {
                        offVerifiedAt = n
                        if (vsMaybeOn) { vsMaybeOn = false; vsOn = false; persistOpen(false) }
                        guard.offVerified(n)
                    }
                    true -> if (guard.auth !in ON_STATES) {
                        offVerifiedAt = null
                        if (!vsMaybeOn) { vsMaybeOn = true; persistOpen(true); guard.unexpectedOn(n) }
                    }
                    null -> if (vsMaybeOn || guard.auth.latched) message = "Couldn't read virtual sticks back from the drone. Still trying; treat them as maybe on."
                }
                traceChanges(); persist(); publish()
            }
        }
    }

    private fun submit(l: StickLink, c0: StickCommand, n: Long) {
        // after any gap in the stream, the first command is zero, never an old one
        val c = if (lastSubmitted != null && n - submittedAt > STREAM_GAP_MS) StickCommand.ZERO else c0
        val id = ++op
        sendOp = id; sendAt = n
        lastSubmitted = c; submittedAt = n
        l.send(c, onMain { e ->
            if (sendOp == id) sendOp = 0
            answeredAt = now()
            if (e != null) { message = "Stick command: $e"; guard.fault("A stick command failed: $e", now()) } else guard.sendAcked()
        })
    }

    /** Runs a drone callback's result on this controller's (main) scope. */
    private fun onMain(f: (String?) -> Unit): Done = { e -> scope.launch { f(e) } }

    // ---------------- records ----------------

    private fun traceChanges() {
        val a = guard.auth
        if (a == lastAuth) return
        val why = when (a) {
            Authority.LOCKED, Authority.UNKNOWN, Authority.LAND_FIRST, Authority.CANCELING -> guard.reason
            else -> guard.note
        }
        trace.addLast("${clock.format(Date())}  ${lastAuth?.label ?: "start"} → ${a.label}${why?.let { ": $it" } ?: ""}")
        while (trace.size > TRACE_LINES) trace.removeFirst()
        Log.i(TAG, trace.last())
        lastAuth = a
    }

    private fun persist() {
        val p = prefs ?: return
        val k = key(real)
        val latch = guard.auth.takeIf { it.latched }?.name
        if (savedLatch[real] == latch) return
        savedLatch[real] = latch
        p.edit().putString("$k.latch", latch).putString("$k.why", if (latch != null) guard.reason else null).apply()
    }

    /** Written synchronously before virtual sticks are asked on: a restart mid-run must find it (pack 05 C08). */
    private fun persistOpen(open: Boolean) {
        prefs?.edit()?.putBoolean("${key(real)}.open", open)?.commit()
    }

    private fun publish(inp: StickInput = input(now()), n: Long = now()) {
        val g = guard
        val t = inp.t
        // off and nothing latched: a view that doesn't change every tick, so the flying screen isn't redrawn 10 times a second
        // STOP stays up while the guard says so, and while a lockout (Land first, or one restored after a restart) holds and
        // virtual sticks may still be on (no readback has shown them off yet). With the feature off and nothing latched, the
        // release keeps being retried in the background without taking over the screen. A one-tap mission keeps STOP up from its
        // hold to its end, also while nothing moves: it would go on by itself.
        val stopUp = g.stopShown || quickOn || (vsMaybeOn && (g.enabled || g.auth.latched))
        val retrace = retraceReview(inp, n)
        if (!g.enabled && !g.auth.latched && !stopUp) {
            _view.value = AutoSticksView(auth = g.auth, reason = g.reason, note = g.note, message = message, supported = inp.supported, remotePct = inp.remotePct,
                real = real, trace = trace.toList(), retrace = retrace)
            return
        }
        val leg = legReview(inp)
        val line = lineReview(inp)
        _view.value = AutoSticksView(
            auth = g.auth, enabled = g.enabled, motion = g.motion, reason = g.reason, note = g.note, message = message,
            preview = g.preview(), lastSubmitted = lastSubmitted, submittedAgoMs = lastSubmitted?.let { sec(n - submittedAt) },
            answeredAgoMs = if (answeredAt == 0L) null else sec(n - answeredAt),
            countdownSec = g.countdownLeftSec(n), weakForSec = g.weakForSec(n),
            pilot = inp.pilot, pilotAgeMs = inp.pilotAgeMs?.let(::sec), sticksSeen = inp.sticksSeen, stateAgeMs = inp.stateAgeMs?.let(::sec), failSafe = inp.failSafe,
            failSafeAgeMs = inp.failSafeAgeMs?.let(::sec), failSafeAsked = failSafeAsked?.takeIf { it != inp.failSafe },
            offVerifiedAgeMs = inp.offVerifiedAgeMs?.let(::sec), uplinkPct = t.uplinkPct, downlinkPct = t.downlinkPct,
            armBlock = g.armBlock(inp), axisBlock = g.startBlock(Motion.AxisCheck(TestMoves.all.first()), inp),
            leg = leg, legBlock = leg?.let { g.startBlock(Motion.Leg(it.spec), inp) }, legStep = g.legStep,
            line = line, lineBlock = line?.let { g.startBlock(Motion.Line(it.spec), inp) },
            handBlock = g.startBlock(Motion.Hand, inp),
            remoteBlock = g.startBlock(Motion.Remote("the second phone"), inp), remotePct = inp.remotePct, limitNote = g.limitNote,
            supported = inp.supported, real = real, simulator = t.simulatorActive,
            returnHeightM = link?.returnHeightM?.value, trace = trace.toList(), stopShown = stopUp,
            locksSinceLanding = g.locksSinceLanding, retrace = retrace, missionLine = quickLine(),
        )
    }

    /** The way back along the trail from where the drone is: worked out at most once a second, or the one running. */
    private fun retracePlan(t: Telemetry, n: Long, fresh: Boolean = false): RetraceSpec? {
        (guard.motion as? Motion.Retrace)?.takeIf { guard.active }?.let { return it.spec }
        val pos = t.position?.takeIf { it.valid } ?: return null
        if (fresh || n - retracePlanAt >= 1_000) { cachedPlan = RetracePath.plan(trail, pos, top(t)); retracePlanAt = n }
        return cachedPlan
    }

    private fun retraceReview(inp: StickInput, n: Long): RetraceReview? {
        if (!retraceAllowed()) return null
        val t = inp.t
        val s = retracePlan(t, n)
        val h = t.heightM
        val m = s?.let { Motion.Retrace(it) }
        return RetraceReview(s, RetracePath.review(s, t), trail.points.size, s?.let { sp -> h?.let { RetracePath.timeLeftS(sp, 0, it, t.position) } },
            s?.let { sp -> h?.let { RetracePath.batteryNeedPct(sp, 0, it, t.position) } },
            armBlock = if (m == null) RetracePath.review(null, t).first() else guard.armBlock(inp, m),
            startBlock = if (m == null) RetracePath.review(null, t).first() else guard.startBlock(m, inp))
    }

    /** Ages rounded down to whole seconds for the screen (the checks themselves use exact ages). */
    private fun sec(ms: Long): Long = ms / 1000 * 1000

    private fun legReview(inp: StickInput): LegReview? {
        val s = scanSession() ?: return null
        val running = runningLeg()
        val spot: ScanSpot = (running?.let { s.plan.spots.getOrNull(it.spotIndex) } ?: s.targetSpot) ?: return null
        val t = inp.t
        val pos = t.position?.takeIf { it.valid } ?: return null
        val h = t.heightM ?: return null
        // a planner mission's waypoints that ask for nothing are flown through in one fluid run to the next one that does
        // (core/RouteRun.kt); a turn-and-shoot spot (where the spot before it is) is a turn in place when the drone is already
        // over it; any other spot is an ordinary leg. Same review, holds, warning and stops either way (core/LegSupervisor.kt)
        val max = com.dronesurvey.core.AutoSpeed.maxMs(t.model)
        val spec = running ?: RouteRun.specFor(s.plan, s.done.keys, spot, pos, h, revision(s), inp.topMs, inp.feel, inp.fightWind, max)?.let { LegSupervisor.specFor(it, inp.topMs) }
            ?: LegSupervisor.specFor(spot, s.plan.spots.getOrNull(spot.index - 1), pos, h, revision(s), inp.topMs, inp.feel, inp.fightWind, max)
        val stop = s.plan.spots.getOrNull(spec.spotIndex) ?: spot
        val run = spec.route
        val note = listOfNotNull(run?.let(::runNote), spotNote(stop.index)).joinToString(" ").ifEmpty { null }
        return LegReview(spec, stop.index + 1, s.total, stop.pass, run?.lengthM ?: Geo.distanceM(pos, stop.position), stop.heightM - h,
            listOfNotNull(inp.routeBlock) + LegSupervisor.review(spec, stop, inp.envelope, t, requireTerrain = real && !t.simulatorActive), note)
    }

    /** "Flies through waypoints 3 to 6 without stopping (420 ft, about 30 s), then stops at 7." */
    private fun runNote(r: com.dronesurvey.core.RouteSpec): String {
        val through = r.spots.dropLast(1).map { it + 1 }
        val which = if (through.size == 1) "waypoint ${through[0]}" else "waypoints ${through.first()} to ${through.last()}"
        return "Flies through $which without stopping (${Units.ft(r.lengthM)}, about ${RouteRun.timeS(r).toInt()} s), then stops at ${r.stopSpot + 1}."
    }

    /** The line from where the drone is, when lines are on and it is at the start of one (or the one running). */
    private fun lineReview(inp: StickInput): LineReview? {
        val s = scanSession() ?: return null
        val spec = runningLine() ?: run {
            if (!linesAllowed()) return null
            val target = s.targetSpot ?: return null
            val pos = inp.t.position?.takeIf { it.valid } ?: return null
            LineSupervisor.specFor(s.plan, s.done.keys, target, pos, inp.t.heightM ?: return null, revision(s), inp.topMs) ?: return null
        }
        return LineReview(spec, listOfNotNull(inp.routeBlock) + LineSupervisor.review(spec, inp.envelope, inp.t, requireTerrain = real))
    }

    /** A short beep each second of the warning and a long one as motion starts. */
    private fun beep(n: Long) {
        val sec = guard.countdownLeftSec(n)
        if (sec != null && sec != lastBeepSec) runCatching { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }
        if (sec == null && lastBeepSec != null && guard.auth == Authority.ENABLING) runCatching { tone?.startTone(ToneGenerator.TONE_PROP_ACK, 400) }
        lastBeepSec = sec
    }

    // ---------------- the pilot's presses ----------------

    fun turnOn() { message = null; guard.turnOn(); link?.refreshFailSafe(); link?.let { if (readOp == 0) readBack(it) }; step0() }
    fun turnOff() { guard.turnOff(now()); if (!guard.active) endQuick("Automated sticks were turned off."); message = null; link?.armed(false); releaseNow(); step0() }
    /** The pilot's own arm. During a one-tap mission what follows is the pilot's run, so the mission doesn't go on after it. */
    fun arm(): String? { endQuick(OWN_ARM); return armNow() }
    private fun armNow(): String? = guard.arm(now(), input(now())).also { message = it; if (it == null) link?.armed(true); step0() }
    /** Disarm while armed: nothing was moving, nothing to release. */
    fun disarm() { if (guard.auth == Authority.ARMED) guard.stop(now()); link?.armed(false); step0() }
    fun startAxis(move: StickMove): String? = guard.start(Motion.AxisCheck(move), now(), input(now())).also { message = it; step0() }
    fun startLeg(): String? {
        val inp = input(now())
        val leg = legReview(inp) ?: return "No scan spot to fly to. Start a guided scan first.".also { message = it; step0() }
        return guard.start(Motion.Leg(leg.spec), now(), inp).also { message = it; step0() }
    }
    fun startLine(): String? {
        val inp = input(now())
        val line = lineReview(inp) ?: return "No fly-through line here. Fly to the start of a scan line first.".also { message = it; step0() }
        return guard.start(Motion.Line(line.spec), now(), inp).also { message = it; step0() }
    }
    /** Return along my path: arm for it (its own battery rules), then [startRetrace]. Never moves by itself. */
    fun armRetrace(): String? {
        val inp = input(now())
        val s = retracePlan(inp.t, now(), fresh = true) ?: return RetracePath.review(null, inp.t).first().also { message = it; step0() }
        endQuick(OWN_ARM)
        return guard.arm(now(), inp, Motion.Retrace(s)).also { message = it; if (it == null) link?.armed(true); step0() }
    }
    fun startRetrace(): String? {
        val inp = input(now())
        // worked out again from where the drone is now, so the run starts from its own hover point
        val s = retracePlan(inp.t, now(), fresh = true) ?: return RetracePath.review(null, inp.t).first().also { message = it; step0() }
        return guard.start(Motion.Retrace(s), now(), inp).also { message = it; if (it == null) log("Return along my path: ${s.stretches} stretches, ${com.dronesurvey.core.Units.ft(s.lengthM)}"); step0() }
    }
    /** On-screen sticks (default off): the usual warning first; the sticks stay greyed until the guard is tracking. */
    fun startHand(): String? { screen = StickPositions.CENTRE; return guard.start(Motion.Hand, now(), input(now())).also { message = it; step0() } }
    /** The on-screen sticks moved. Sends nothing by itself: the next tick hands them to the guard. */
    fun screenSticks(p: StickPositions) { screen = p }

    // ---------------- one-tap mission (core/MissionQuickStart.kt) ----------------

    /** A one-tap mission is running: after each captured leg the next one starts by itself, and arrival photos are taken. */
    @Volatile var quickRunning = false; private set
    /** How a one-tap mission ended: done, or why it stopped. Called on the main scope once per run. */
    var onQuickEnd: ((done: Boolean, why: String) -> Unit)? = null
    /** From the Start mission hold until its first leg starts: DJI's take-off and the arming checks. Nothing is armed yet. */
    private var quickPrep = false
    /** A one-tap mission is under way in any phase, also while nothing moves: STOP has to show and work. */
    private val quickOn: Boolean get() = quickPrep || quickRunning
    /** Why the last one-tap mission ended. */
    private var quickWhy: String? = null
    private var quickShot = -1
    private var quickShotAt = 0L
    private var quickShotTries = 0
    private var quickWaitSince = 0L

    /**
     * The Start mission hold, before any take-off: from here a touch on the remote, STOP, leaving the app or a new link ends it
     * ([onQuickEnd]). Returns why it can't start (the sticks aren't centred, or the remote isn't reporting them), or null.
     */
    fun prepareQuick(): String? {
        link?.takeEdges()   // flying by hand before the hold doesn't count
        val inp = input(now())
        if ((inp.pilot.sticks?.maxAbs ?: 0.0) > AutoStickGuard.PILOT_DEADBAND) return "Let go of the sticks."
        MissionQuickStart.takenOver(inp)?.let { return it }
        quickPrep = true
        return null
    }

    /**
     * The pilot's one hold on the Start mission card, once the drone is flying: arms, then starts the approach (climb to the
     * transit height, across, down onto the start spot) with the usual 5-second warning. [safeStartM] is the plan's safe start
     * climb, if any. Every later leg of this mission follows by itself ([quickTick]).
     */
    fun startQuick(safeStartM: Double?): String? {
        if (!quickPrep) return quickWhy ?: "Stopped."
        val n = now()
        val s = scanSession() ?: return "Start the mission's route first.".also { message = it; step0() }
        val spot = s.targetSpot ?: return "Every spot of this mission is done.".also { message = it; step0() }
        armNow()?.let { return it }
        val inp = input(n)
        val pos = inp.t.position?.takeIf { it.valid }
        val h = inp.t.heightM?.takeIf { it.isFinite() }
        if (pos == null || h == null) { disarm(); return "The drone's position isn't known.".also { message = it; step0() } }
        val transit = com.dronesurvey.core.MissionQuickStart.transitHeightM(s.plan.spots.map { it.heightM }, safeStartM, h)
        val run = com.dronesurvey.core.MissionQuickStart.approach(spot, pos, h, transit, revision(s), inp.topMs, inp.feel, inp.fightWind,
            com.dronesurvey.core.AutoSpeed.maxMs(inp.t.model))
        val e = guard.start(Motion.Leg(LegSupervisor.specFor(run, inp.topMs).copy(approach = true)), n, inp)
        if (e != null) { disarm(); message = e; step0(); return e }
        quickPrep = false; quickRunning = true; quickShot = -1; quickShotTries = 0; quickWaitSince = 0L
        log("One-tap mission: climb to ${Units.ft(transit)}, across to spot ${spot.index + 1}, then every spot in order")
        step0()
        return null
    }

    /**
     * Ends a one-tap mission in any phase. Commands nothing: between legs the drone hovers where the last one left it, and DJI's
     * own take-off, if it's under way, finishes by itself. A leg that is moving is STOP's or the guard's to end.
     */
    fun endQuick(why: String) { if (quickOn) quickDone(false, why) }

    private fun quickDone(done: Boolean, why: String) {
        quickPrep = false; quickRunning = false; quickWhy = why
        // stopped between legs: virtual sticks are off already, so this only disarms, and the next start hold begins clean
        if (!done && (guard.auth == Authority.ARRIVED || guard.auth == Authority.CAPTURED)) guard.stop(now())
        log(if (done) "One-tap mission: done" else "One-tap mission stopped: $why")
        val cb = onQuickEnd
        scope.launch { cb?.invoke(done, why) }
    }

    private fun quickLine(): String? {
        if (!quickOn || guard.active) return null
        if (quickPrep) return "The mission starts by itself once it's ready. STOP or any stick ends it."
        val s = scanSession() ?: return null
        val at = (guard.motion as? Motion.Leg)?.spec?.spotIndex
        return if (s.plan.spots.any { it.index != at && it.index !in s.done.keys }) "The next leg starts by itself. STOP or any stick ends the mission."
            else "Last spot. The mission ends here."
    }

    /** One tick of a one-tap mission: the arrival photo, then the next leg with no second warning, or the end. */
    private fun quickTick(inp: StickInput, n: Long) {
        if (!quickRunning) return
        val g = guard
        when (g.auth) {
            Authority.OFF, Authority.DISARMED, Authority.LOCKED, Authority.UNKNOWN, Authority.LAND_FIRST ->
                quickDone(false, g.reason ?: g.note ?: "Stopped.")
            Authority.ARRIVED -> {
                g.takenOver?.let { quickDone(false, "$it You're flying."); return }
                val i = (g.motion as? Motion.Leg)?.spec?.spotIndex ?: return
                if (i in inp.spotsDone || !photoAt(i)) return
                // the photo at this spot; asked again if the drone hasn't saved one in 8 s, three times at most
                if (quickShot != i) { quickShot = i; quickShotTries = 0; quickShotAt = 0L }
                if (quickShotAt == 0L || n - quickShotAt > QUICK_PHOTO_RETRY_MS) {
                    if (quickShotTries >= QUICK_PHOTO_TRIES) { quickDone(false, "The photo at spot ${i + 1} didn't save. Hovering there."); return }
                    quickShotTries++; quickShotAt = n
                    log("One-tap mission: photo at spot ${i + 1}")
                    shoot(i)
                }
            }
            Authority.CAPTURED -> {
                val s = scanSession()
                if (s == null || s.finished || s.targetSpot == null) { quickDone(true, "Every spot is done. Hovering at the last one."); return }
                g.takenOver?.let { quickDone(false, "$it You're flying."); return }
                val leg = legReview(inp)
                val e = if (leg == null) "No next spot to fly to." else g.continueLeg(Motion.Leg(leg.spec), n, inp)
                if (e == null) { quickWaitSince = 0L; log("One-tap mission: on to spot ${leg!!.number}"); return }
                // a short wait is normal (the takeoff check confirming the start spot, a fresh read-back); a long one ends the run
                if (quickWaitSince == 0L) quickWaitSince = n
                if (n - quickWaitSince > QUICK_WAIT_MS) quickDone(false, e)
            }
            else -> {}
        }
    }

    /** STOP: always allowed, never needs a hold. Release starts now, not on the next tick. */
    fun stop() {
        screen = StickPositions.CENTRE
        // a one-tap mission with no leg moving has nothing to release, it just must not go on; a moving leg ends it once released
        if (!guard.active) endQuick("Stopped. You're flying.")
        guard.stop(now()); link?.armed(false); releaseNow(); step0()
    }

    /**
     * A second phone's short move (core/CoPilot.kt), on the pilot's hold: arms first if needed, then starts the usual warning.
     * Same checks, warning, stops and lockouts as any leg. If it can't start, an arm made here is undone.
     */
    fun startNudge(spec: LegSpec, from: String): String? {
        val armedHere = guard.auth == Authority.DISARMED || guard.auth == Authority.CAPTURED
        if (armedHere) arm()?.let { return it }
        val e = guard.start(Motion.Nudge(spec, from), now(), input(now()))
        if (e != null && armedHere) disarm()
        message = e; step0()
        return e
    }

    /**
     * Second phone sticks (core/RemoteSticks.kt), on the pilot's hold: arms first if needed, then the usual warning. The stick
     * link must already be judged at 85 % or more. If it can't start, an arm made here is undone.
     */
    fun startRemote(from: String): String? {
        val armedHere = guard.auth == Authority.DISARMED || guard.auth == Authority.CAPTURED
        if (armedHere) arm()?.let { return it }
        val e = guard.start(Motion.Remote(from), now(), input(now()))
        if (e != null && armedHere) disarm()
        message = e; step0()
        return e
    }

    /** True while second phone sticks are running or in their warning. */
    val remoteRunning: Boolean get() = guard.active && guard.motion is Motion.Remote

    /** The second phone's Stop: ends an automated move (or its warning, or a one-tap mission) and nothing else. False when nothing was running. */
    fun stopAutomated(): Boolean { if (!guard.active && !quickOn) return false; stop(); return true }

    /** The automated move running now (its name), for the second phone's Stop, or null. */
    fun runningLabel(): String? = guard.motion?.label?.takeIf { guard.active } ?: "Mission".takeIf { quickOn }

    /** True while a second phone's move is running or in its warning. */
    val nudgeRunning: Boolean get() = guard.active && guard.motion is Motion.Nudge
    fun clearLock(): String? = guard.clearLock(now(), input(now())).also { message = it; step0() }
    fun refreshFailSafe() = link?.refreshFailSafe()

    /** Adds one line to the run log (a mission's takeoff decision, for example). */
    fun record(line: String) { log(line); step0() }

    private fun log(line: String) {
        trace.addLast("${clock.format(Date())}  $line")
        while (trace.size > TRACE_LINES) trace.removeFirst()
        Log.i(TAG, line)
    }
    fun setFailSafe(value: FailSafe, done: Done) {
        val l = link ?: run { done("No drone connected."); return }
        failSafeAsked = value
        l.setFailSafe(value, onMain { e -> if (e != null) failSafeAsked = null; done(e); publish() })
    }

    /** The app left the screen (or DJI Fly came forward): the run is revoked now, not on the next tick. */
    fun appLeft() { resumed = false; invalidate("The app left the screen.") }
    fun appBack() { resumed = true }
    /** Another window took focus (a system dialog, the notification shade): treated like leaving the screen. */
    fun focusChanged(has: Boolean) { focused = has; if (!has) invalidate("The app lost focus.") }

    private fun invalidate(why: String) {
        val n = now()
        if (guard.active && guard.auth != Authority.UNKNOWN) guard.fault(why, n)
        else if (guard.auth == Authority.ARMED) guard.stop(n)
        // at once: a quick return to the app could come before the next tick saw it gone
        endQuick(why)
        releaseNow()
        step0()
    }

    private fun releaseNow() { val l = link ?: return; if (vsMaybeOn && modeOp == 0) release(l) }

    private fun step0() { traceChanges(); persist(); publish() }

    companion object {
        private const val TAG = "DroneSurvey/AutoSticks"
        private const val OWN_ARM = "You armed automated sticks yourself."
        /** 10 times a second: inside DJI's 5 to 25 Hz. */
        const val TICK_MS = 100L
        const val NO_ANSWER_MS = 1_000L
        const val MODE_ANSWER_MS = 3_000L
        const val STREAM_GAP_MS = 300L
        const val RELEASE_RETRY_MS = 1_000L
        const val READBACK_MS = 3_000L
        const val FAILSAFE_REFRESH_MS = 5_000L
        const val TRACE_LINES = 40
        /** One-tap mission: how long the next leg may wait for its checks (the takeoff check's 2 s hold, a read-back) before the run ends. */
        const val QUICK_WAIT_MS = 15_000L
        const val QUICK_PHOTO_RETRY_MS = 8_000L
        const val QUICK_PHOTO_TRIES = 3
        private val SENDING = setOf(Authority.NEUTRAL, Authority.TRACK, Authority.BRAKE)
        /** States where virtual sticks are meant to be on: a read-back saying on is expected there and nowhere else. */
        private val ON_STATES = setOf(Authority.ENABLING, Authority.NEUTRAL, Authority.TRACK, Authority.BRAKE)
    }
}
