package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * A pretend drone for demo mode that answers the flight buttons, so takeoff, landing (with the landing confirm),
 * return home and the stop buttons can all be practised with no aircraft. With no sticks to fly it, it circles the
 * home point by itself whenever it isn't doing one of those. Pure maths: nothing here talks to any drone.
 */
class DemoSim(
    private val home: LatLon,
    private val radiusM: Double = 120.0,
    private val cruiseHeightM: Double = 60.0,
    startFlying: Boolean = true,
) {
    enum class Phase(val label: String) {
        GROUND("on the ground"), TAKEOFF("taking off"), HOVER("hovering"), CLIMB_OUT("climbing to the circle"), CIRCLE("circling"),
        LANDING("landing"), WAIT_CONFIRM("waiting for landing confirm"), TOUCHDOWN("touching down"),
        RTH_CLIMB("return home: climbing"), RTH_FLY("return home: flying back"), RTH_LAND("return home: landing"),
        // feature fork: automated sticks
        STICKS("automated sticks"), STICK_HOLD("hovering"),
    }

    var phase: Phase = if (startFlying) Phase.CIRCLE else Phase.GROUND; private set
    private var pos: LatLon = if (startFlying) Geo.fromEastNorth(home, 0.0, radiusM) else home
    private var height = if (startFlying) cruiseHeightM else 0.0
    private var yaw = 90.0
    private var velN = 0.0; private var velE = 0.0; private var velD = 0.0
    private var phaseTime = 0.0
    private var flightTime = 0.0
    private var battery = 95.0
    private var recordingTime = 0.0
    var gimbalPitchDeg = -35.0
    /** Pretend wind: while hovering, the demo drone leans into it as a Mavic Air 2 would (see [WindAloft]), so the wind reading can be tried. */
    var windMs = 4.0
    var windFromDeg = 270.0
    var cameraMode = CameraMode.VIDEO
    var recording = false
        set(v) { if (v && !field) recordingTime = 0.0; field = v }

    val flying: Boolean get() = phase != Phase.GROUND

    /** DJI's low-battery return home, played by the demo drone: counting down, then flying home by itself. */
    var smartRth = SmartRth.IDLE; private set
    private var rthCountdown = 0.0

    /** Demo test: the battery drops low and the drone starts DJI's 10-second countdown to return home. */
    fun startLowBattery(): String? {
        if (!flying || phase.name.startsWith("RTH")) return "Only while the demo drone is flying."
        battery = minOf(battery, 24.0)
        smartRth = SmartRth.COUNTING_DOWN; rthCountdown = SMART_RTH_COUNTDOWN_SEC
        return null
    }

    // ---------------- feature fork: automated sticks, link quality and the signal-loss setting ----------------

    /** The last virtual stick command, while the demo drone's virtual sticks are on; null when they are off. */
    var sticks: StickCommand? = null; private set
    private var stickAge = 0.0
    /** Remote link quality the demo reports (both ways), 0 to 100. */
    var linkPct = 90
    /** True while the demo pretends the remote's signal is lost completely: it stops reporting and its fail-safe takes over. */
    var linkLost = false
        set(v) { if (v && !field) lostFor = 0.0; field = v }
    private var lostFor = 0.0
    private var failSafeDone = false
    /** What the demo drone does when the signal is lost (DJI's default is return home). */
    var failSafe: FailSafe = FailSafe.RETURN_HOME

    /** The pilot armed automated sticks: like centring the sticks on a real drone, the demo drone stops circling and hovers. */
    fun holdHere() { if (flying && phase in HOLDABLE) go(Phase.STICK_HOLD) }

    /** Virtual stick mode on or off. Returns an error to show, or null. */
    fun setVirtualSticks(on: Boolean): String? {
        if (on) {
            if (linkLost) return "No link to the drone."
            if (!flying) return "Not flying."
            if (phase !in HOLDABLE && phase != Phase.STICKS) return "The drone is busy (${phase.label})."
            sticks = StickCommand.ZERO; stickAge = 0.0; go(Phase.STICKS)
        } else {
            sticks = null
            if (phase == Phase.STICKS) go(Phase.STICK_HOLD)
        }
        return null
    }

    /** One virtual stick command. Like DJI's, it only lasts a moment: with no new command for a second, the drone hovers. */
    fun sendSticks(c: StickCommand): String? {
        if (linkLost) return "No link to the drone."
        if (phase != Phase.STICKS || sticks == null) return "Virtual sticks are off."
        sticks = c.clamped(StickCommand.CEILING_MS); stickAge = 0.0 // like DJI: takes up to its own ceiling; the guard caps each run
        return null
    }

    /** Applies a confirmed flight button. Returns an error to show, or null when the demo drone took it. */
    fun perform(action: FlightAction): String? {
        val next: Phase = when (action) {
            FlightAction.TAKEOFF -> if (phase == Phase.GROUND) Phase.TAKEOFF else return "Already flying."
            FlightAction.LAND -> if (flying) Phase.LANDING else return "Not flying."
            FlightAction.CONFIRM_LANDING -> if (phase == Phase.WAIT_CONFIRM) Phase.TOUCHDOWN else return "Not waiting for a landing confirm."
            FlightAction.CANCEL_LANDING -> if (phase == Phase.LANDING || phase == Phase.WAIT_CONFIRM) Phase.HOVER else return "Not landing."
            FlightAction.RETURN_HOME -> if (flying) Phase.RTH_CLIMB else return "Not flying."
            FlightAction.CANCEL_RETURN_HOME -> if (phase.name.startsWith("RTH")) Phase.HOVER else return "Not returning home."
            FlightAction.START_SIMULATOR, FlightAction.STOP_SIMULATOR -> return "Not available in demo mode."
        }
        go(next)
        return null
    }

    private fun go(p: Phase) { phase = p; phaseTime = 0.0 }

    /** Moves the pretend drone on by [dt] seconds. */
    fun step(dt: Double) {
        phaseTime += dt
        if (flying) { flightTime += dt; if (battery > 40.0) battery = (battery - dt / 30.0).coerceAtLeast(40.0) }
        if (!flying) smartRth = SmartRth.IDLE
        if (smartRth == SmartRth.COUNTING_DOWN) {
            rthCountdown -= dt
            if (rthCountdown <= 0.0) { smartRth = SmartRth.EXECUTED; if (phase == Phase.STICKS) sticks = null; go(Phase.RTH_CLIMB) }
        }
        if (recording) recordingTime += dt
        stickAge += dt
        if (linkLost) {
            lostFor += dt
            // the app's commands can't arrive any more: hover, then do what the signal-loss setting says
            if (phase == Phase.STICKS) { sticks = null; go(Phase.STICK_HOLD) }
            if (!failSafeDone && lostFor >= DEMO_FAILSAFE_SEC && flying) {
                failSafeDone = true
                when (failSafe) {
                    FailSafe.RETURN_HOME -> if (!phase.name.startsWith("RTH")) go(Phase.RTH_CLIMB)
                    FailSafe.LAND -> if (phase != Phase.TOUCHDOWN && phase != Phase.RTH_LAND) go(Phase.LANDING)
                    FailSafe.HOVER, FailSafe.UNKNOWN -> if (phase in HOLDABLE) go(Phase.STICK_HOLD)
                }
            }
        } else failSafeDone = false
        var tN = 0.0; var tE = 0.0; var climb = 0.0
        var keepHeading = false
        when (phase) {
            Phase.GROUND -> {}
            Phase.TAKEOFF -> if (height >= TAKEOFF_HEIGHT_M - 0.001) go(Phase.HOVER) else climb = min(1.0, (TAKEOFF_HEIGHT_M - height) / dt)
            Phase.HOVER -> if (phaseTime > HOVER_SEC) go(Phase.CLIMB_OUT)
            Phase.CLIMB_OUT, Phase.CIRCLE -> {
                val (e, n) = Geo.toEastNorth(home, pos)
                // fly along the circle (clockwise), steering in or out by how far off the circle it is, so it joins from anywhere
                val ang = atan2(e, n)
                val err = radiusM - hypot(e, n)
                val ve = cos(ang) + 0.05 * err * sin(ang)
                val vn = -sin(ang) + 0.05 * err * cos(ang)
                val len = hypot(ve, vn)
                tE = ve / len * CRUISE_MS; tN = vn / len * CRUISE_MS
                climb = towardHeight(cruiseHeightM, 3.0, dt)
                if (phase == Phase.CLIMB_OUT && abs(height - cruiseHeightM) < 0.5 && abs(hypot(e, n) - radiusM) < 5.0) go(Phase.CIRCLE)
            }
            Phase.LANDING -> if (height <= CONFIRM_HEIGHT_M + 0.001) go(Phase.WAIT_CONFIRM)
                else climb = -min(if (height > 10.0) DESCENT_MS else 1.0, (height - CONFIRM_HEIGHT_M) / dt)
            Phase.WAIT_CONFIRM -> {}
            Phase.TOUCHDOWN, Phase.RTH_LAND -> if (height <= 0.001) { height = 0.0; go(Phase.GROUND) }
                else climb = -min(if (height > 10.0) DESCENT_MS else 0.8, height / dt)
            Phase.RTH_CLIMB -> { climb = towardHeight(maxOf(RTH_HEIGHT_M, height), 4.0, dt); if (height >= RTH_HEIGHT_M - 0.1) go(Phase.RTH_FLY) }
            Phase.STICK_HOLD -> {}
            Phase.STICKS -> {
                val c = sticks?.takeIf { stickAge <= STICK_TIMEOUT_SEC } ?: StickCommand.ZERO
                yaw = Geo.norm360(yaw + c.yawDegS * dt)
                val r = Geo.rad(yaw)
                tN = c.forwardMs * cos(r) - c.rightMs * sin(r)
                tE = c.forwardMs * sin(r) + c.rightMs * cos(r)
                climb = c.upMs
                keepHeading = true
            }
            Phase.RTH_FLY -> {
                val d = Geo.distanceM(pos, home)
                if (d < 0.5) { pos = home; go(Phase.RTH_LAND) } else { val v = toward(home, min(RTH_MS, d / dt)); tN = v.first; tE = v.second }
            }
        }
        velN = tN; velE = tE; velD = -climb
        if (tN != 0.0 || tE != 0.0) {
            pos = Geo.fromEastNorth(pos, tE * dt, tN * dt)
            if (!keepHeading) yaw = Geo.norm360(Geo.deg(atan2(tE, tN)))
        }
        height = (height + climb * dt).coerceAtLeast(0.0)
    }

    private fun toward(target: LatLon, speed: Double): Pair<Double, Double> {
        val (e, n) = Geo.toEastNorth(pos, target)
        val d = hypot(e, n)
        if (d < 1e-6) return 0.0 to 0.0
        return n / d * speed to e / d * speed
    }

    private fun towardHeight(target: Double, rate: Double, dt: Double): Double {
        val diff = target - height
        return diff.coerceIn(-rate * dt, rate * dt) / dt
    }

    /** Nose-up pitch and right-down roll, degrees, while hovering in [windMs]; null otherwise, as before. */
    private fun lean(): Pair<Double, Double>? {
        if (phase != Phase.HOVER && phase != Phase.STICK_HOLD) return null
        val tanTilt = kotlin.math.tan(Geo.rad(WindAloft.tiltDeg(windMs, DroneModel.DEMO) ?: 0.0))
        val rel = Geo.rad(windFromDeg - yaw)
        return -Geo.deg(kotlin.math.atan(tanTilt * cos(rel))) to Geo.deg(kotlin.math.atan(tanTilt * sin(rel)))
    }

    /**
     * Pretend battery power, so the power tab can be tried: about 30 W hovering (near a Mini 2's 17 Wh pack lasting 30 min),
     * more going fast, climbing or in wind, 3 W on the ground. Made-up figures, not measured on any drone.
     */
    private fun demoWatts(): Double {
        if (!flying) return 3.0
        val v = hypot(velN, velE)
        return 30.0 + 0.12 * v * v + 6.0 * (-velD).coerceAtLeast(0.0) + 0.3 * windMs * windMs
    }

    fun telemetry(): Telemetry = Telemetry(
        connected = true, stateFresh = !linkLost, model = DroneModel.DEMO, modelName = "Demo drone", position = pos, heightM = height, home = home, homeSet = true,
        aircraftYawDeg = yaw, aircraftPitchDeg = lean()?.first, aircraftRollDeg = lean()?.second, velN = velN, velE = velE, velD = velD, flying = flying, motorsOn = flying,
        gpsLevel = 5, satellites = 18, batteryPct = battery.toInt(),
        // a pretend two-cell pack (7.0 V empty to 8.4 V full), so the Airdata track's battery columns can be tried
        batteryVoltageMv = (7000 + battery * 14).toInt(), batteryCurrentMa = -(demoWatts() / ((7000 + battery * 14) / 1000) * 1000).toInt(), gimbalPitchDeg = gimbalPitchDeg, gimbalPitchReported = true, gimbalUpLimitDeg = GimbalLimits.upLimit(DroneModel.DEMO, true), gimbalYawDeg = yaw,
        uplinkPct = linkPct.coerceIn(0, 100), downlinkPct = (linkPct - 5).coerceIn(0, 100), flightMode = "Demo: ${phase.label}",
        // pretend OcuSync figures so the flight track's link columns can be tried; not a radio model
        link = LinkInfo(videoMbps = (24.0 - Geo.distanceM(home, pos) / 60.0).coerceIn(4.0, 24.0) * linkPct / 90.0, band = "2.4 GHz", channel = 3,
            interferenceDbm = -91, interferenceMhz = 2442.5, noiseFloorDbm = -97.0, warnings = if (linkPct < 50) listOf("WEAK_SIGNAL") else emptyList()),
        goingHome = phase.name.startsWith("RTH"), landing = phase == Phase.LANDING || phase == Phase.TOUCHDOWN || phase == Phase.RTH_LAND,
        landingConfirmationNeeded = phase == Phase.WAIT_CONFIRM, cameraMode = cameraMode, recording = recording,
        recordingSec = recordingTime.toInt(), flightTimeSec = flightTime.toInt(),
        // demo values: no wind, and about 16 s of flight per percent of battery (not DJI's figure)
        windWarning = 0, flightTimeLeftSec = if (flying) (battery * 16).toInt() else null,
        timestampMs = (flightTime * 1000).toLong(),
        batteryLow = battery < 30.0, smartRth = smartRth,
        smartRthCountdownSec = if (smartRth == SmartRth.COUNTING_DOWN) kotlin.math.ceil(rthCountdown.coerceAtLeast(0.0)).toInt() else null,
        rthBatteryNeededPct = if (smartRth != SmartRth.IDLE) 21 else null,
        // pretend obstacle readings (a tree in front, a wall behind) while flying; the ground below only within the ToF's 8 m, and
        // like DJI, the sensor reports itself not in use above that
        obstacles = if (flying) Obstacles.demo(flightTime, System.currentTimeMillis()) else null,
        downTofM = height.takeIf { flying && it in 0.1..8.0 },
        downTof = if (!flying) null else if (height in 0.1..8.0) DownTof.IN_USE else DownTof.NOT_IN_USE,
        downTofAtMs = if (flying) System.currentTimeMillis() else null,
    )

    companion object {
        const val TAKEOFF_HEIGHT_M = 1.2
        const val CONFIRM_HEIGHT_M = 0.6
        const val RTH_HEIGHT_M = 40.0
        const val CRUISE_MS = 8.0
        const val RTH_MS = 10.0
        const val DESCENT_MS = 3.0
        const val HOVER_SEC = 4.0
        /** Like DJI: virtual sticks with no new command for this long count as centred. */
        const val STICK_TIMEOUT_SEC = 1.0
        /** How long the demo drone waits after losing the signal before its fail-safe (a demo value, not DJI's). */
        const val DEMO_FAILSAFE_SEC = 3.0
        /** DJI's smart return home counts down 10 seconds. */
        const val SMART_RTH_COUNTDOWN_SEC = 10.0
        private val HOLDABLE = setOf(Phase.HOVER, Phase.CLIMB_OUT, Phase.CIRCLE, Phase.STICK_HOLD)
    }
}
