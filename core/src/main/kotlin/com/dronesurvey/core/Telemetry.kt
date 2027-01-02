package com.dronesurvey.core

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Everything the screen shows about the drone, in one snapshot. Values the drone hasn't sent yet are null. */
data class Telemetry(
    val connected: Boolean = false,
    /**
     * True once the flight controller has reported its state on the current connection. Until then the drone's state is
     * unknown (never assumed to be on the ground), so no flight command is offered.
     */
    val stateFresh: Boolean = false,
    val model: DroneModel = DroneModel.OTHER,
    val modelName: String? = null,
    /** The drone's own firmware package version, as DJI names it; null until the drone said, and when it never does. */
    val firmware: String? = null,
    val position: LatLon? = null,
    /** Height above the takeoff point, metres (what DJI reports as altitude). */
    val heightM: Double? = null,
    val home: LatLon? = null,
    val homeSet: Boolean = false,
    val aircraftYawDeg: Double? = null,
    /** Aircraft nose up (+) or down (-) and roll (right wing down +), degrees, from the flight controller's attitude. */
    val aircraftPitchDeg: Double? = null,
    val aircraftRollDeg: Double? = null,
    /** Velocity north, east, down in m/s (DJI's X, Y, Z). */
    val velN: Double = 0.0, val velE: Double = 0.0, val velD: Double = 0.0,
    val flying: Boolean = false,
    val motorsOn: Boolean = false,
    /** DJI GPS signal level 0 (none) to 5 (best); null when unknown. */
    val gpsLevel: Int? = null,
    val satellites: Int? = null,
    val batteryPct: Int? = null,
    /** The battery's own serial number, times discharged, remaining life (percent) and full charge; null when not reported. */
    val batterySerial: String? = null,
    val batteryCycles: Int? = null,
    val batteryLifePct: Int? = null,
    val batteryCapacityMah: Int? = null,
    /** Battery pack voltage (mV), current (mA, negative while discharging) and temperature (°C), when the battery reports them. */
    val batteryVoltageMv: Int? = null,
    val batteryCurrentMa: Int? = null,
    val batteryTempC: Double? = null,
    /** Each cell's voltage (mV), only if the drone answers DJI's cell voltage request (unconfirmed on the Mini 2 and Air 2). */
    val batteryCellsMv: List<Int>? = null,
    val batteryLow: Boolean = false,
    val batteryCritical: Boolean = false,
    /** DJI's smart return-home (low battery) state, read only: see [LowBattery]. */
    val smartRth: SmartRth = SmartRth.UNKNOWN,
    /** Seconds left before the drone starts its low-battery return home; only while [smartRth] is counting down. */
    val smartRthCountdownSec: Int? = null,
    /** The battery the drone says it needs to fly home, percent, when it reports it. */
    val rthBatteryNeededPct: Int? = null,
    val gimbalPitchDeg: Double? = null,
    /**
     * True when [gimbalPitchDeg] is an angle the gimbal itself reported. False when it is the last tilt the app asked for
     * (the Mini 2 may never report one) or unknown.
     */
    val gimbalPitchReported: Boolean = false,
    /**
     * How far above level the gimbal can tilt, in degrees: 0 when it can't (or that isn't known). DJI's own figures with the
     * gimbal's upward extension on: +24 on the Mavic Air 2, +20 on the Mini 2. See [GimbalLimits].
     */
    val gimbalUpLimitDeg: Double = 0.0,
    /** Gimbal compass direction; on these drones it follows the aircraft. */
    val gimbalYawDeg: Double? = null,
    /** Gimbal roll as the gimbal reported it; null when it hasn't (never guessed as level). */
    val gimbalRollDeg: Double? = null,
    /** Remote-to-drone and drone-to-remote link quality, 0 to 100. */
    val uplinkPct: Int? = null,
    val downlinkPct: Int? = null,
    /** OcuSync's own link figures, read only, for the flight track (see [LinkInfo]); null when the SDK hasn't sent any. */
    val link: LinkInfo? = null,
    val flightMode: String? = null,
    val goingHome: Boolean = false,
    val landing: Boolean = false,
    val landingConfirmationNeeded: Boolean = false,
    val cameraMode: CameraMode = CameraMode.VIDEO,
    val recording: Boolean = false,
    val recordingSec: Int = 0,
    /** A Timed shot (interval) series is running: the shutter button stops it. */
    val shootingTimed: Boolean = false,
    val simulatorActive: Boolean = false,
    val flightTimeSec: Int = 0,
    /** DJI's wind warning at the drone: 0 none, 1 strong, 2 very strong; null when not reported. */
    val windWarning: Int? = null,
    /** DJI's own estimate of flight time left on this battery, seconds; null when not reported. */
    val flightTimeLeftSec: Int? = null,
    val timestampMs: Long = 0,
    /** Controller estimate only, never an input to automated flight. */
    val estimatedHomeSec: Int? = null,
    /** DJI AirSense's last report (Mavic Air 2 only, when the SDK passes it on); null when none came. */
    val airSense: AirSense? = null,
    /** The horizontal obstacle readings (the Mavic Air 2's front and back sensors), when the drone sends them. Only read. */
    val obstacles: ObstacleScan? = null,
    /** Height over whatever is below, from the downward time-of-flight sensor (DJI calls it ultrasonic), only while in use. */
    val downTofM: Double? = null,
    /** That sensor's own state (in use, not in use, error); null until the drone has reported it. */
    val downTof: DownTof? = null,
    /** When [downTof] was last reported, wall-clock ms; a reading older than Obstacles.STALE_MS is no reading. */
    val downTofAtMs: Long? = null,
) {
    val horizontalSpeedMs: Double get() = hypot(velN, velE)
    val verticalSpeedMs: Double get() = -velD
    val distanceFromHomeM: Double? get() = if (position != null && home != null && position.valid && home.valid) Geo.distanceM(home, position) else null

    /** The camera's pose for the footprint and AR: gimbal direction if known, else the aircraft's. */
    fun cameraPose(groundOffsetM: Double = 0.0): CameraPose? {
        val p = position?.takeIf { it.valid } ?: return null
        val h = heightM ?: return null
        val yaw = gimbalYawDeg ?: aircraftYawDeg ?: return null
        return CameraPose(p, h - groundOffsetM, Geo.norm360(yaw), gimbalPitchDeg ?: 0.0)
    }
}

/** A drone that flies a slow circle with no aircraft attached, for trying the map, footprint and AR pins on the ground. */
class DemoFlight(private val center: LatLon, private val radiusM: Double = 120.0, private val heightM: Double = 60.0, private val periodSec: Double = 90.0) {
    fun at(tSec: Double, gimbalPitchDeg: Double = -35.0, mode: CameraMode = CameraMode.VIDEO): Telemetry {
        val a = 2 * Math.PI * (tSec / periodSec)
        val pos = Geo.fromEastNorth(center, radiusM * sin(a), radiusM * cos(a))
        // flying clockwise round the centre; the nose points along the circle
        val heading = Geo.norm360(Geo.deg(a) + 90.0)
        val speed = 2 * Math.PI * radiusM / periodSec
        return Telemetry(
            connected = true, stateFresh = true, model = DroneModel.DEMO, modelName = "Demo drone", position = pos, heightM = heightM, home = center, homeSet = true,
            aircraftYawDeg = heading, velN = speed * cos(Geo.rad(heading)), velE = speed * sin(Geo.rad(heading)), flying = true, motorsOn = true,
            gpsLevel = 5, satellites = 18, batteryPct = (95 - (tSec / 30).toInt()).coerceAtLeast(35), gimbalPitchDeg = gimbalPitchDeg, gimbalPitchReported = true,
            gimbalYawDeg = heading, uplinkPct = 90, downlinkPct = 85, flightMode = "Demo", cameraMode = mode,
            flightTimeSec = tSec.toInt(), windWarning = 0, flightTimeLeftSec = ((95 - (tSec / 30).toInt()).coerceAtLeast(35) * 16),
            timestampMs = (tSec * 1000).toLong(),
        )
    }
}

/** The gimbal's tilt range (DJI's published figures): -90 straight down to level, or above level with the extension on. */
object GimbalLimits {
    const val DOWN_DEG = -90.0
    /** Upward limit with DJI's pitch range extension on, for a drone whose gimbal says it supports it; 0 otherwise. */
    fun upLimit(model: DroneModel, extensionSupported: Boolean): Double = if (!extensionSupported) 0.0 else DroneSpecs.of(model)?.gimbalUpDeg ?: 0.0
    /** The tilt to ask for: [deg] kept inside the range this gimbal allows. */
    fun clamp(deg: Double, upLimitDeg: Double): Double = deg.coerceIn(DOWN_DEG, upLimitDeg.coerceIn(0.0, 30.0))
}

/**
 * What OcuSync reports about its radio link besides the 0-100 quality: video bitrate, band, channel, the strongest
 * interference it hears and its own warnings. All listen-only. Which of these the Mini 2 and Air 2 actually send is
 * unconfirmed until a real flight (docs/FLIGHT_TESTS.md S1-S4).
 */
data class LinkInfo(
    val videoMbps: Double? = null,
    /** DJI's band name, e.g. "2.4 GHz", "5.8 GHz", "Dual". */
    val band: String? = null,
    val channel: Int? = null,
    /** Strongest interference OcuSync hears, dBm as DJI reports it, and the middle of that frequency range, MHz. */
    val interferenceDbm: Int? = null,
    val interferenceMhz: Double? = null,
    /** Average over all the ranges DJI reports: the noise floor the link works against. */
    val noiseFloorDbm: Double? = null,
    /** DJI's link warnings, e.g. "STRONG_DOWN_LINK_INTERFERENCE", "WEAK_SIGNAL". */
    val warnings: List<String> = emptyList(),
) {
    companion object {
        /** Sums up DJI's interference list: (from MHz, to MHz, rssi dBm) per range. */
        fun interference(ranges: List<Triple<Double, Double, Int>>): Triple<Int?, Double?, Double?> {
            if (ranges.isEmpty()) return Triple(null, null, null)
            val top = ranges.maxBy { it.third }
            return Triple(top.third, (top.first + top.second) / 2, ranges.map { it.third.toDouble() }.average())
        }
    }
}
