package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/** One message from DJI's own diagnostics (DJIDiagnostics), as the drone sent it: which part, DJI's code, why, what to do. */
data class DjiDiagnostic(val component: String, val code: Int, val reason: String, val solution: String)

/**
 * What the drone's own sensors say about themselves, read through DJI's SDK. Null means not reported (by this drone, or not
 * yet). Names are DJI's own enum names, kept as text so this stays free of DJI code. Read only: nothing here is sent.
 */
data class SensorReadings(
    /** DJI's CompassSensorState for each compass: NORMAL_MODULUS, WEAK_MODULUS, SERIOUS_MODULUS, UNCALIBRATED... */
    val compass: List<String>? = null,
    val compassError: Boolean? = null,
    /** DJI's CompassCalibrationState: NOT_CALIBRATING, HORIZONTAL, VERTICAL, SUCCESSFUL, FAILED. */
    val compassCalibration: String? = null,
    /** DJI's IMU SensorState for each IMU's gyroscope and accelerometer: NORMAL_BIAS, MEDIUM_BIAS, LARGE_BIAS, WARMING_UP... */
    val gyro: List<String>? = null,
    val accel: List<String>? = null,
    /** DJI's IMU CalibrationState: NONE, CALIBRATING, SUCCESSFUL, FAILED. */
    val imuCalibration: String? = null,
    val imuCalibrationPct: Int? = null,
    /** During a multi-side IMU calibration: the sides DJI still wants (NOSE_DOWN, TAIL_DOWN, LEFT_DOWN...). */
    val imuSidesLeft: List<String>? = null,
    val imuPreheating: Boolean? = null,
    val ultrasonicError: Boolean? = null,
    /** The downward sensor's height, metres, only while DJI says it is in use. */
    val ultrasonicHeightM: Double? = null,
    val gimbalPitchAtStop: Boolean? = null,
    val gimbalRollAtStop: Boolean? = null,
    val gimbalYawAtStop: Boolean? = null,
    val gimbalOverloaded: Boolean? = null,
    val gimbalCalibrating: Boolean? = null,
    val gimbalCalibrationPct: Int? = null,
    val gimbalCalibrationOk: Boolean? = null,
    val gimbalRollFineTuneDeg: Double? = null,
    val diagnostics: List<DjiDiagnostic> = emptyList(),
)

enum class Health(val word: String) { OK("OK"), CAUTION("Check"), PROBLEM("Problem"), UNKNOWN("Unknown") }

/** A calibration DJI's SDK can start. Vision sensors aren't here: SDK 4 has no call for them (DJI Assistant 2 only). */
enum class Calibration(val label: String, val part: String) {
    COMPASS("Calibrate compass", "compass"), IMU("Calibrate motion sensors (IMU)", "motion sensors (IMU)"), GIMBAL("Calibrate gimbal", "gimbal"),
}

/** One line of the sensor check. [fix]: the calibration that is the usual next step, if one is. [gimbalHelp]: offer the gimbal check. */
data class SensorRow(val key: String, val name: String, val health: Health, val text: String, val fix: Calibration? = null, val gimbalHelp: Boolean = false)

/** What the readings mean for one kind of flying. Advice only. */
data class ReadyLine(val what: String, val health: Health, val text: String)

/**
 * The sensor check: what the drone's compass, IMU, GPS, downward sensor and gimbal report, judged against normal, plus DJI's
 * own diagnostics. Advice only: nothing here allows or blocks anything, and nothing is sent to the drone.
 */
object SensorCheck {
    /** On the ground the drone should sit within this of level, or an IMU calibration (and take-off) is off flat ground. */
    const val LEVEL_DEG = 8.0

    private fun worst(hs: List<Health>): Health = when {
        Health.PROBLEM in hs -> Health.PROBLEM
        Health.CAUTION in hs -> Health.CAUTION
        hs.isNotEmpty() && hs.all { it == Health.OK } -> Health.OK
        Health.OK in hs -> Health.CAUTION
        else -> Health.UNKNOWN
    }

    fun compassRow(s: SensorReadings): SensorRow {
        val states = s.compass.orEmpty().filter { it != "UNKNOWN" }
        fun row(h: Health, text: String, fix: Calibration? = null) = SensorRow("compass", "Compass", h, text, fix)
        return when {
            s.compassCalibration == "HORIZONTAL" || s.compassCalibration == "VERTICAL" || "CALIBRATING" in states -> row(Health.CAUTION, "Calibrating now.")
            "DISCONNECTED" in states -> row(Health.PROBLEM, "DJI says a compass isn't connected. Don't fly; this needs DJI repair.")
            "SERIOUS_MODULUS" in states -> row(Health.PROBLEM, "Strong magnetic interference. Move away from cars, metal, rebar and power lines first; calibrate only if it stays.", Calibration.COMPASS)
            "DIRECTION_EXCEPTION" in states -> row(Health.PROBLEM, "The compasses disagree on direction. Move away from metal, then calibrate.", Calibration.COMPASS)
            "UNCALIBRATED" in states || "CALIBRATION_FAILED" in states -> row(Health.PROBLEM, "Not calibrated. Calibrate away from metal.", Calibration.COMPASS)
            "DATA_EXCEPTION" in states -> row(Health.PROBLEM, "The compass reads odd values. Restart the drone; if it stays, calibrate.", Calibration.COMPASS)
            s.compassError == true -> row(Health.PROBLEM, "DJI reports a compass error. Move away from metal; if it stays, calibrate.", Calibration.COMPASS)
            "WEAK_MODULUS" in states -> row(Health.CAUTION, "Some magnetic interference. Step away from metal and cars before take-off.")
            states.isNotEmpty() && states.all { it == "NORMAL_MODULUS" } -> row(Health.OK, if (states.size > 1) "All ${states.size} compasses read normally." else "Reads normally.")
            s.compassError == false -> row(Health.OK, "No compass error reported.")
            else -> row(Health.UNKNOWN, "Not reported by the drone yet.")
        }
    }

    fun imuRow(s: SensorReadings, t: Telemetry): SensorRow {
        val all = (s.gyro.orEmpty() + s.accel.orEmpty()).filter { it != "UNKNOWN" }
        fun row(h: Health, text: String, fix: Calibration? = null) = SensorRow("imu", "Motion sensors (IMU)", h, text, fix)
        return when {
            s.imuCalibration == "CALIBRATING" || "CALIBRATING" in all -> row(Health.CAUTION, "Calibrating now.")
            "DISCONNECTED" in all -> row(Health.PROBLEM, "DJI says an IMU isn't connected. Don't fly; this needs DJI repair.")
            "DATA_EXCEPTION" in all || "CALIBRATION_FAILED" in all -> row(Health.PROBLEM, "The IMU reads odd values. Restart the drone; if it stays, calibrate it on flat ground.", Calibration.IMU)
            "LARGE_BIAS" in all -> row(Health.PROBLEM, "Large IMU offset. Let it cool or warm up, then calibrate it on flat ground.", Calibration.IMU)
            s.imuPreheating == true || "WARMING_UP" in all -> row(Health.CAUTION, "Warming up. Wait a minute before take-off.")
            "IN_MOTION" in all && !t.flying -> row(Health.CAUTION, "Moving. Set the drone still on flat ground to check it.")
            "MEDIUM_BIAS" in all -> row(Health.CAUTION, "Medium IMU offset. Fine to fly; calibrate if it stays after warm-up.", Calibration.IMU)
            all.isNotEmpty() && all.all { it == "NORMAL_BIAS" || (it == "IN_MOTION" && t.flying) } -> row(Health.OK, "Gyroscope and accelerometer read normally.")
            else -> row(Health.UNKNOWN, "Not reported by the drone yet.")
        }
    }

    fun levelRow(t: Telemetry): SensorRow? {
        if (!t.stateFresh || t.flying || t.motorsOn) return null
        val p = t.aircraftPitchDeg ?: return null
        val r = t.aircraftRollDeg ?: return null
        val tilt = maxOf(abs(p), abs(r))
        return if (tilt <= LEVEL_DEG) SensorRow("level", "Sitting level", Health.OK, String.format(Locale.US, "Within %.0f° of level.", tilt.coerceAtLeast(1.0)))
        else SensorRow("level", "Sitting level", Health.CAUTION, String.format(Locale.US, "Tilted %.0f°. Take off, and calibrate, from flat ground.", tilt))
    }

    fun gpsRow(t: Telemetry): SensorRow {
        val g = t.gpsLevel.takeIf { t.stateFresh } ?: return SensorRow("gps", "GPS", Health.UNKNOWN, "Not reported by the drone yet.")
        val sats = t.satellites?.let { ", $it satellites" } ?: ""
        return when {
            g >= 4 -> SensorRow("gps", "GPS", Health.OK, "Level $g of 5$sats.")
            g == 3 -> SensorRow("gps", "GPS", Health.CAUTION, "Level 3 of 5$sats. Fine for flying; wait for 4 or more before a survey.")
            else -> SensorRow("gps", "GPS", Health.PROBLEM, "Level $g of 5$sats. The drone may drift. Wait in the open.")
        }
    }

    fun downwardRow(s: SensorReadings, t: Telemetry): SensorRow? {
        if (s.ultrasonicError == true) return SensorRow("downward", "Downward sensor", Health.PROBLEM,
            "DJI reports a downward sensor error. Wipe the sensor windows under the drone with a soft cloth; if it stays, contact DJI.")
        val u = s.ultrasonicHeightM ?: return if (s.ultrasonicError == false) SensorRow("downward", "Downward sensor", Health.OK, "No error reported.") else null
        if (!t.flying && u > 1.0) return SensorRow("downward", "Downward sensor", Health.CAUTION,
            String.format(Locale.US, "Reads %.1f m while on the ground. Wipe the sensor windows under the drone.", u))
        return SensorRow("downward", "Downward sensor", Health.OK, String.format(Locale.US, "Reads %.1f m.", u))
    }

    fun gimbalRow(s: SensorReadings, t: Telemetry): SensorRow {
        fun row(h: Health, text: String, fix: Calibration? = null, help: Boolean = false) = SensorRow("gimbal", "Gimbal", h, text, fix, help)
        val pitch = t.gimbalPitchDeg.takeIf { t.gimbalPitchReported }
        // at its pitch end stop is normal when the camera points straight down or at its top limit
        val pitchStopOdd = s.gimbalPitchAtStop == true && pitch != null && pitch > GimbalLimits.DOWN_DEG + 3 && pitch < t.gimbalUpLimitDeg - 3
        val diag = s.diagnostics.any { it.component == "GIMBAL" }
        return when {
            s.gimbalCalibrating == true -> row(Health.CAUTION, "Calibrating now" + (s.gimbalCalibrationPct?.let { ", $it%." } ?: "."))
            s.gimbalOverloaded == true -> row(Health.PROBLEM, "Motor overloaded: something may be blocking it. Check the gimbal.", help = true)
            s.gimbalRollAtStop == true || s.gimbalYawAtStop == true || pitchStopOdd ->
                row(Health.PROBLEM, "Pressed against its end stop. Check nothing touches it, then check the gimbal.", help = true)
            diag -> row(Health.CAUTION, "DJI reported a gimbal message (below). Check the gimbal.", help = true)
            pitch == null -> row(Health.UNKNOWN, if (t.connected) "The drone hasn't reported the gimbal's angle (the Mini 2 may never). The gimbal check can still go by the picture." else "Not reported by the drone yet.", help = t.connected)
            else -> row(Health.OK, String.format(Locale.US, "Reports its angle (%.0f°), no fault.", pitch))
        }
    }

    fun diagnosticRows(s: SensorReadings): List<SensorRow> = s.diagnostics.distinct().map { d ->
        val text = listOf(d.reason, d.solution).map { it.trim().trimEnd('.') }.filter { it.isNotEmpty() }.joinToString(". ").ifEmpty { "Code ${d.code}" } + "."
        SensorRow("diag:${d.component}:${d.code}", "DJI: " + d.component.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }, Health.CAUTION, text,
            gimbalHelp = d.component == "GIMBAL")
    }

    /** The ground check: what each sensor reports now, then DJI's own messages. On the ground or in the air. */
    fun rows(s: SensorReadings, t: Telemetry): List<SensorRow> =
        if (!t.connected) emptyList()
        else listOfNotNull(compassRow(s), imuRow(s, t), levelRow(t), gpsRow(t), downwardRow(s, t), gimbalRow(s, t)) + diagnosticRows(s)

    /** One line for the pre-flight checklist: all normal, the first rows that need a look, or Unknown (no drone linked). */
    fun summary(rows: List<SensorRow>): String {
        if (rows.isEmpty()) return "Unknown. No live drone data."
        val bad = rows.filter { it.health == Health.PROBLEM || it.health == Health.CAUTION }
        return when {
            bad.isNotEmpty() -> bad.take(2).joinToString("; ") { "${it.name}: ${it.health.word.lowercase()}" } + (if (bad.size > 2) "; ${bad.size - 2} more" else "") + "."
            rows.any { it.health == Health.UNKNOWN } -> "Unknown. Some sensors haven't reported yet."
            else -> "All read normally."
        }
    }

    /**
     * What the readings (and the hover check, when one has run) mean for surveys, automated sticks and calibration.
     * [hover]: the last hover check's rows, or null when none ran on this flight.
     */
    fun readiness(rows: List<SensorRow>, hover: List<SensorRow>?): List<ReadyLine> {
        if (rows.isEmpty()) return listOf(ReadyLine("Survey", Health.UNKNOWN, "No drone linked."))
        fun of(key: String) = rows.firstOrNull { it.key == key }
        fun need(what: String, keys: List<String>, unknownText: String, extra: List<SensorRow> = emptyList()): ReadyLine {
            val got = keys.mapNotNull { of(it) } + extra
            val bad = got.filter { it.health == Health.PROBLEM }
            val look = got.filter { it.health == Health.CAUTION }
            return when {
                bad.isNotEmpty() -> ReadyLine(what, Health.PROBLEM, "Not advised until ${bad.joinToString(" and ") { low(it.name) }} ${if (bad.size > 1) "are" else "is"} sorted.")
                look.isNotEmpty() -> ReadyLine(what, Health.CAUTION, "Look at ${look.joinToString(" and ") { low(it.name) }} first.")
                got.any { it.health == Health.UNKNOWN } -> ReadyLine(what, Health.UNKNOWN, unknownText)
                else -> ReadyLine(what, Health.OK, "Sensors read normally.")
            }
        }
        val diag = rows.filter { it.key.startsWith("diag:") }
        val survey = need("Survey", listOf("compass", "imu", "gps", "gimbal"), "Some sensors haven't reported yet.", diag)
        val auto = need("Automated sticks", listOf("compass", "imu", "gps", "downward"), "Some sensors haven't reported yet.", diag + hover.orEmpty())
            .let { if (it.health == Health.OK && hover == null) it.copy(health = Health.CAUTION, text = "Sensors read normally. Fly the hover check once before letting the app move the drone.") else it }
        val fixes = (rows + hover.orEmpty()).filter { it.health != Health.OK }.mapNotNull { it.fix }.distinct()
        val calib = if (fixes.isEmpty()) ReadyLine("Calibration", Health.OK, "None needed now.")
        else ReadyLine("Calibration", Health.CAUTION, "Suggested: " + fixes.joinToString(", ") { it.part } + ".")
        return listOf(survey, auto, calib)
    }

    /**
     * Banner warnings: the sensor faults worth a look at once (each can be accepted, like every warning). Never blocks anything.
     * Each line is short and fixed ([BANNER_MAX] characters at most) so it fits the banner's two lines at large font; the
     * reason and the fix are in the sensor check. The row's text is kept as a mark, so a different fault shows again.
     */
    fun warnings(s: SensorReadings, t: Telemetry): List<Warning> {
        if (!t.connected) return emptyList()
        val w = ArrayList<Warning>()
        val c = compassRow(s)
        if (c.health == Health.PROBLEM) w += if (t.flying) Warning("sensor-compass", Severity.DANGER, "Compass problem: it may drift off its heading. Fly it home carefully.", setOf(c.text))
            else Warning("sensor-compass", Severity.CAUTION, "Compass problem. See Menu › Flight › Sensor check before take-off.", setOf(c.text))
        val i = imuRow(s, t)
        if (i.health == Health.PROBLEM) w += if (t.flying) Warning("sensor-imu", Severity.DANGER, "Motion sensor (IMU) problem: it may drift. Land soon, carefully.", setOf(i.text))
            else Warning("sensor-imu", Severity.CAUTION, "Motion sensor (IMU) problem. See Menu › Flight › Sensor check.", setOf(i.text))
        val g = gimbalRow(s, t)
        if (g.health == Health.PROBLEM) w += Warning("sensor-gimbal", Severity.CAUTION, "Menu › Flight › Sensor check: the gimbal may be blocked.", setOf(g.text))
        if (s.ultrasonicError == true) w += Warning("sensor-downward", Severity.CAUTION, "Downward sensor error: low flying may be less steady.")
        // DJI's own messages for the parts this check covers; battery and the rest have their own warnings
        for (d in s.diagnostics.distinct()) if (d.component in BANNER_PARTS) {
            val text = d.reason.trim().trimEnd('.').ifEmpty { "code ${d.code}" }
            val room = BANNER_MAX - "DJI: . See Sensor check.".length
            w += Warning("dji-diag:${d.component}:${d.code}", Severity.CAUTION,
                "DJI: ${if (text.length > room) text.take(room - 1).trimEnd() + "…" else text}. See Sensor check.")
        }
        return w
    }

    /** The longest banner line this check sends (the banner's two lines at large font on an 832 dp wide phone screen). */
    const val BANNER_MAX = 72

    /** A row's name inside a sentence: "compass", but "GPS" and "DJI: Gimbal" kept as they are. */
    private fun low(n: String) = if (n.length > 1 && n[1].isUpperCase()) n else n.replaceFirstChar { it.lowercase() }

    private val BANNER_PARTS = setOf("GIMBAL", "FLIGHT_CONTROLLER", "VISION", "CAMERA")

    /** Why a calibration can't start now (null when it can). DJI's own checks still apply when the call is sent. */
    fun calibrationBlock(c: Calibration, t: Telemetry, s: SensorReadings): String? = when {
        !t.connected || !t.stateFresh -> "No live drone link."
        t.flying || t.motorsOn -> "Land and stop the motors first."
        c == Calibration.IMU && levelRow(t)?.health == Health.CAUTION -> "Put the drone on flat, level ground first."
        c == Calibration.GIMBAL && levelRow(t)?.health == Health.CAUTION -> "Put the drone on flat, level ground first."
        s.compassCalibration in setOf("HORIZONTAL", "VERTICAL") || s.imuCalibration == "CALIBRATING" || s.gimbalCalibrating == true -> "A calibration is already running."
        else -> null
    }

    /** What to do before starting [c], shown on the confirm. */
    fun calibrationIntro(c: Calibration): String = when (c) {
        Calibration.COMPASS -> "Go outside, at least 10 steps from cars, metal, rebar and power lines, phone and watch away from the drone. " +
            "The drone's lights and this screen tell you when to turn it: a full circle held level, then a full circle nose down."
        Calibration.IMU -> "Put the drone on flat, level, still ground, out of direct sun, with the gimbal cover off. DJI may ask you to " +
            "set it on several sides in turn; this screen says which side next. Don't touch it while a side is being read. It takes 5 to 10 minutes."
        Calibration.GIMBAL -> "Put the drone on flat, level ground with the gimbal cover and any clip off, and keep it still. The gimbal " +
            "moves through its range by itself; it takes about a minute."
    }

    private val SIDE_WORDS = mapOf("NOSE_DOWN" to "nose down", "TAIL_DOWN" to "tail down", "LEFT_DOWN" to "left side down",
        "RIGHT_DOWN" to "right side down", "BOTTOM_DOWN" to "flat on its feet", "TOP_DOWN" to "upside down")

    /** DJI's progress for [c], in words, or null while it isn't running and has no result. */
    fun calibrationProgress(c: Calibration, s: SensorReadings): String? = when (c) {
        Calibration.COMPASS -> when (s.compassCalibration) {
            "HORIZONTAL" -> "Hold the drone level and turn it a full circle, slowly, until the next step shows."
            "VERTICAL" -> "Now hold it nose down and turn it a full circle, slowly."
            "SUCCESSFUL" -> "Compass calibrated."
            "FAILED" -> "Compass calibration failed. Move further from metal and try again."
            else -> null
        }
        Calibration.IMU -> when (s.imuCalibration) {
            "CALIBRATING" -> {
                val sides = s.imuSidesLeft.orEmpty().mapNotNull { SIDE_WORDS[it] }
                (s.imuCalibrationPct?.let { "Calibrating, $it%." } ?: "Calibrating.") +
                    if (sides.isNotEmpty()) " Next, set the drone ${sides.first()} and leave it still." else " Leave the drone still."
            }
            "SUCCESSFUL" -> "IMU calibrated. Restart the drone before flying."
            "FAILED" -> "IMU calibration failed. Check the ground is level and nothing moved, then try again."
            else -> null
        }
        Calibration.GIMBAL -> when {
            s.gimbalCalibrating == true -> "Calibrating" + (s.gimbalCalibrationPct?.let { ", $it%." } ?: ".")
            s.gimbalCalibrationOk == true -> "Gimbal calibrated."
            else -> null
        }
    }
}

/**
 * The in-air hover check, fed every telemetry update while it runs: first 10 s of hovering still (does it hold its place and
 * height, does it circle, is it steady, do the barometer and downward sensor agree), then 5 s of flying straight forward on
 * the pilot's sticks (does it fly where its nose points: a compass check). The pilot flies; the app only watches.
 */
class HoverCheck(private val takeoffAboveGroundM: Double = 0.0) {
    enum class Phase { WAIT, HOVER, FORWARD, DONE }
    private data class Sample(val ms: Long, val e: Double, val n: Double, val h: Double, val yaw: Double?, val pitch: Double?, val roll: Double?,
                              val vn: Double, val ve: Double, val sonar: Double?)

    var phase = Phase.WAIT; private set
    private var origin: LatLon? = null
    private val hover = ArrayList<Sample>()
    private val forward = ArrayList<Sample>()
    private var skippedForward = false

    /** What the pilot should do now. */
    fun prompt(): String = when (phase) {
        Phase.WAIT -> "Fly up to 3 m or more and let go of the sticks."
        Phase.HOVER -> "Hold still, sticks centred… ${secondsIn(hover, HOVER_MS)} of ${HOVER_MS / 1000} s."
        Phase.FORWARD -> "Now push the right stick forward and fly straight at walking speed or faster… ${secondsIn(forward, FORWARD_MS)} of ${FORWARD_MS / 1000} s."
        Phase.DONE -> "Done."
    }

    private fun secondsIn(s: List<Sample>, of: Long) = if (s.size < 2) 0 else ((s.last().ms - s.first().ms) / 1000).coerceAtMost(of / 1000)

    fun skipForward() { if (phase == Phase.FORWARD) { skippedForward = true; phase = Phase.DONE } }

    fun feed(t: Telemetry, s: SensorReadings, nowMs: Long) {
        if (phase == Phase.DONE) return
        val pos = t.position?.takeIf { it.valid && t.stateFresh } ?: return
        val h = t.heightM ?: return
        val o = origin ?: pos.also { origin = it }
        val (e, n) = Geo.toEastNorth(o, pos)
        val smp = Sample(nowMs, e, n, h, t.aircraftYawDeg, t.aircraftPitchDeg, t.aircraftRollDeg, t.velN, t.velE, s.ultrasonicHeightM)
        val speed = t.horizontalSpeedMs
        when (phase) {
            Phase.WAIT, Phase.HOVER -> {
                if (!t.flying || h < MIN_HEIGHT_M || speed > 3.0 || abs(t.verticalSpeedMs) > 1.0) { hover.clear(); phase = Phase.WAIT; return }
                phase = Phase.HOVER
                hover += smp
                if (smp.ms - hover.first().ms >= HOVER_MS) phase = Phase.FORWARD
            }
            Phase.FORWARD -> {
                if (!t.flying) { phase = Phase.DONE; skippedForward = true; return }
                if (speed < 2.5 || abs(t.verticalSpeedMs) > 1.0) { forward.clear(); return }
                forward += smp
                if (smp.ms - forward.first().ms >= FORWARD_MS) phase = Phase.DONE
            }
            Phase.DONE -> {}
        }
    }

    /** The results so far (hover rows once the hover part is done, heading once the forward part is). */
    fun results(): List<SensorRow> {
        if (phase == Phase.WAIT || phase == Phase.HOVER) return emptyList()
        val out = ArrayList<SensorRow>()
        val first = hover.first()
        val maxDrift = hover.maxOf { hypot(it.e - first.e, it.n - first.n) }
        val turned = circling(hover)
        out += when {
            abs(turned) >= 300 && maxDrift >= 1.5 -> SensorRow("hold", "Holding position", Health.PROBLEM,
                String.format(Locale.US, "It circled while hovering (drifted %.1f m, turning round). This is the usual sign of a compass that is off: land and calibrate the compass away from metal.", maxDrift), Calibration.COMPASS)
            maxDrift > 3.0 -> SensorRow("hold", "Holding position", Health.CAUTION,
                String.format(Locale.US, "Drifted %.1f m in 10 s. Wind, weak GPS or a compass that is off; if it's calm, calibrate the compass.", maxDrift), Calibration.COMPASS)
            else -> SensorRow("hold", "Holding position", Health.OK, String.format(Locale.US, "Held within %.1f m.", maxDrift))
        }
        val hRange = hover.maxOf { it.h } - hover.minOf { it.h }
        out += if (hRange > 1.5) SensorRow("height", "Holding height", Health.CAUTION, String.format(Locale.US, "Rose and sank %.1f m. Gusts, or a barometer upset by prop wash or sun.", hRange))
        else SensorRow("height", "Holding height", Health.OK, String.format(Locale.US, "Within %.1f m.", hRange))
        val rock = listOf(sd(hover.mapNotNull { it.pitch }), sd(hover.mapNotNull { it.roll })).filterNotNull().maxOrNull()
        if (rock != null) out += if (rock > 2.5) SensorRow("steady", "Steady", Health.CAUTION,
            String.format(Locale.US, "Rocking about %.1f°. Gusts, or a chipped prop or weak motor: check the props after landing.", rock))
        else SensorRow("steady", "Steady", Health.OK, String.format(Locale.US, "Rocking under %.1f°.", rock.coerceAtLeast(0.5)))
        val yaws = hover.mapNotNull { it.yaw }
        if (yaws.size >= 2) {
            val creep = abs(Geo.norm180(yaws.last() - yaws.first()))
            if (creep > 10) out += SensorRow("yaw", "Holding heading", Health.CAUTION,
                String.format(Locale.US, "The nose turned %.0f° by itself (if you weren't turning it). Compass or IMU: restart, then calibrate the compass if it stays.", creep), Calibration.COMPASS)
        }
        // barometer vs downward sensor, only low down where the sensor reads and the ground is likely near the take-off point's
        val pairs = hover.filter { it.sonar != null && it.h <= 8.0 }.map { it.h + takeoffAboveGroundM to it.sonar!! }
        if (pairs.size >= 5) {
            val diff = pairs.map { it.first - it.second }.average()
            val baro = pairs.map { it.first }.average()
            out += if (abs(diff) > maxOf(1.0, 0.25 * baro)) SensorRow("heights", "Height sensors agree", Health.CAUTION,
                String.format(Locale.US, "Barometer says %.1f m, downward sensor %.1f m. Uneven ground below, or a dirty sensor window.", baro, baro - diff))
            else SensorRow("heights", "Height sensors agree", Health.OK, String.format(Locale.US, "Within %.1f m.", abs(diff)))
        }
        if (phase == Phase.DONE) out += headingRow()
        return out
    }

    private fun headingRow(): SensorRow {
        val diffs = forward.mapNotNull { s -> s.yaw?.let { y -> Geo.norm180(Geo.deg(atan2(s.ve, s.vn)) - y) } }
        if (skippedForward || diffs.size < 5) return SensorRow("heading", "Flies where it points", Health.UNKNOWN, "Not checked: the forward part was skipped.")
        val mean = diffs.average()
        val wobble = sd(diffs) ?: 0.0
        return when {
            wobble > 20 -> SensorRow("heading", "Flies where it points", Health.UNKNOWN, "Couldn't tell: the path wasn't straight. Try again in a straight line.")
            abs(mean) > 25 -> SensorRow("heading", "Flies where it points", Health.PROBLEM,
                String.format(Locale.US, "It flew %.0f° off its nose. The compass is likely off: land and calibrate it away from metal.", abs(mean)), Calibration.COMPASS)
            abs(mean) > 12 -> SensorRow("heading", "Flies where it points", Health.CAUTION,
                String.format(Locale.US, "It flew %.0f° off its nose. Strong crosswind, or a compass slightly off.", abs(mean)), Calibration.COMPASS)
            else -> SensorRow("heading", "Flies where it points", Health.OK, String.format(Locale.US, "Within %.0f° of its nose.", abs(mean).coerceAtLeast(1.0)))
        }
    }

    companion object {
        const val HOVER_MS = 10_000L
        const val FORWARD_MS = 5_000L
        const val MIN_HEIGHT_M = 3.0

        /** Total turn (degrees, signed) of the drift direction, counting only moments it was really moving. */
        private fun circling(s: List<Sample>): Double {
            var total = 0.0
            var last: Double? = null
            for (x in s) {
                if (hypot(x.vn, x.ve) < 0.3) continue
                val a = Geo.deg(atan2(x.ve, x.vn))
                last?.let { total += Geo.norm180(a - it) }
                last = a
            }
            return total
        }

        private fun sd(v: List<Double>): Double? {
            if (v.size < 3) return null
            val m = v.average()
            return sqrt(v.sumOf { (it - m) * (it - m) } / v.size)
        }
    }
}

/**
 * The gimbal check: the app tilts the camera in two small steps and watches what the gimbal reports and what the picture
 * does. That can tell a gimbal that moves normally from one that is stuck, strains, shakes or sits off level, which points to
 * calibration or to something in the way. It cannot see dust: causes are worded as likely ones, each with the next step.
 */
object GimbalCheck {
    /** One tilt the app asked for and what came of it. [videoShiftPx]: how far the picture moved (null: couldn't tell). */
    data class Step(val fromDeg: Double, val toDeg: Double, val reportedBeforeDeg: Double?, val reportedAfterDeg: Double?, val reachedMs: Long?,
                    val videoShiftPx: Double?, val expectedShiftPx: Double, val overloaded: Boolean = false, val atStop: Boolean = false)

    enum class Cause(val label: String) {
        NORMAL("Moves normally"), STUCK("Stuck or blocked"), STRAINING("Moves but strains"), ANGLE_READING("Angle reading off"),
        PICTURE("Picture doesn't follow"), OFF_LEVEL("Sits off level"), SHAKING("Picture shakes"), UNKNOWN("Couldn't tell"),
    }

    data class Result(val cause: Cause, val findings: List<String>, val next: String)

    /** The two tilts for a check from [nowDeg]: 20° away from the nearer end of the range and back. */
    fun plan(nowDeg: Double): List<Double> {
        val start = nowDeg.coerceIn(-85.0, 0.0)
        val away = if (start > -45) start - 20 else start + 20
        return listOf(away, start)
    }

    /** The picture's expected vertical move for a tilt of [deltaDeg], in pixels of a frame [heightPx] tall showing [vFovDeg]. */
    fun expectedShift(deltaDeg: Double, heightPx: Int, vFovDeg: Double): Double = deltaDeg * heightPx / vFovDeg

    fun judge(steps: List<Step>, shakePx: Double?, horizonTiltDeg: Double?, reportedRollDeg: Double?, frameHeightPx: Int): Result {
        val f = ArrayList<String>()
        val reports = steps.any { it.reportedAfterDeg != null }
        var stuck = 0; var strained = 0; var noFollow = 0; var angleOff = 0; var good = 0; var unknown = 0
        for (s in steps) {
            val want = s.toDeg - s.fromDeg
            val moved = if (s.reportedBeforeDeg != null && s.reportedAfterDeg != null) s.reportedAfterDeg - s.reportedBeforeDeg else null
            val reached = s.reportedAfterDeg != null && abs(s.reportedAfterDeg - s.toDeg) <= 2.5
            val video = s.videoShiftPx?.let { v -> v * want > 0 && abs(v) >= maxOf(4.0, 0.25 * abs(s.expectedShiftPx)) }
            val name = String.format(Locale.US, "%.0f° to %.0f°", s.fromDeg, s.toDeg)
            when {
                moved != null && abs(moved) < 0.3 * abs(want) && video != true -> { stuck++; f += "$name: the gimbal didn't move" + if (video == false) ", and the picture stayed put." else "." }
                moved != null && abs(moved) < 0.3 * abs(want) && video == true -> { angleOff++; f += "$name: the picture moved, but the gimbal reported it hadn't." }
                s.overloaded || s.atStop || (moved != null && !reached) || (s.reachedMs ?: 0) > 1_800 -> {
                    strained++
                    f += "$name: " + when {
                        s.overloaded -> "the motor reported overload."
                        s.atStop -> "it hit an end stop early."
                        !reached -> String.format(Locale.US, "it stopped short, at %.0f°.", s.reportedAfterDeg)
                        else -> String.format(Locale.US, "it got there slowly (%.1f s).", (s.reachedMs ?: 0) / 1000.0)
                    }
                }
                moved != null && video == false -> { noFollow++; f += "$name: the gimbal reported moving, but the picture didn't follow." }
                moved == null && video == true -> { good++; f += "$name: the picture moved as asked (this drone doesn't report the gimbal's angle)." }
                moved == null && video == false -> { stuck++; f += "$name: the picture didn't move (this drone doesn't report the gimbal's angle)." }
                moved != null -> { good++; f += "$name: moved and reached it" + if (video == true) ", and the picture followed." else "." }
                else -> { unknown++; f += "$name: no angle reported and the picture couldn't be read." }
            }
        }
        val shaking = shakePx != null && shakePx > SHAKE_PX * frameHeightPx / 360.0
        if (shakePx != null) f += if (shaking) String.format(Locale.US, "Holding still, the picture shook about %.1f px.", shakePx) else "Holding still, the picture was steady."
        val offLevel = horizonTiltDeg != null && abs(horizonTiltDeg) >= 1.5 && (reportedRollDeg == null || abs(reportedRollDeg) < 1.0)
        if (horizonTiltDeg != null) f += String.format(Locale.US, "The horizon leans %.1f° %s.", abs(horizonTiltDeg), if (horizonTiltDeg > 0) "down to the right" else "down to the left")

        val guess = "The app can't see dust or grit; this is a guess from how it moves."
        return when {
            stuck > 0 -> Result(Cause.STUCK, f, "Land and power off. Take off the gimbal cover or clip if it is on, and look for anything touching the camera or " +
                "caught in the arm (grass, hair, grit). Don't force it. Power on again on flat ground: the gimbal checks itself at start-up. If it still " +
                "won't move, a motor or the ribbon cable may be faulty: contact DJI. $guess")
            strained > 0 -> Result(Cause.STRAINING, f, "Something is likely rubbing: grit or dust in a gimbal motor, a bent or torn rubber damper, or the cover " +
                "partly on. Power off, blow the gimbal clean (no liquids), check the four rubber dampers, then run Calibrate gimbal on flat ground. $guess")
            angleOff > 0 -> Result(Cause.ANGLE_READING, f, "The gimbal's own angle reading looks off. Run Calibrate gimbal on flat ground; if it stays, contact DJI.")
            noFollow > 0 -> Result(Cause.PICTURE, f, "Check the video is live (not frozen), then try again. If the picture still doesn't follow, run Calibrate gimbal; " +
                "if that doesn't help, contact DJI.")
            offLevel -> Result(Cause.OFF_LEVEL, f, "The gimbal moves fine but sits off level: a calibration matter. Run Calibrate gimbal on flat ground, then " +
                "adjust the roll here in small steps until the horizon is level.")
            shaking -> Result(Cause.SHAKING, f, "The gimbal moves fine but the picture shakes: check the four rubber dampers under the gimbal and the " +
                "propellers (bent, chipped or loose).")
            good == 0 -> Result(Cause.UNKNOWN, f, "Not enough to go on. Wait for the video, point the camera at something with detail, and try again.")
            else -> Result(Cause.NORMAL, f, "The gimbal moves normally. If DJI still shows a gimbal error, run Calibrate gimbal on flat ground and restart " +
                "the drone; if the error comes back, contact DJI.")
        }
    }

    /** Picture shake (rms px, for a 360 px tall frame) above which the gimbal isn't holding the camera still. */
    const val SHAKE_PX = 3.0

    // ---- picture measurements, on luminance (0..255), row-major [w] x [h] ----

    /** Mean brightness of each row, over columns [x0] until [x1]. */
    fun rowProfile(lum: IntArray, w: Int, h: Int, x0: Int = 0, x1: Int = w): DoubleArray = DoubleArray(h) { y ->
        var s = 0L
        for (x in x0 until x1) s += lum[y * w + x]
        s.toDouble() / (x1 - x0).coerceAtLeast(1)
    }

    /** Mean brightness of each column from [x0] on. */
    fun columnProfile(lum: IntArray, w: Int, h: Int, x0: Int = 0): DoubleArray = DoubleArray(w - x0) { i ->
        val x = x0 + i
        var s = 0L
        for (y in 0 until h) s += lum[y * w + x]
        s.toDouble() / h.coerceAtLeast(1)
    }

    /**
     * How far (in rows, + down) the content of profile [a] moved to give profile [b], up to [maxShift]; null when the
     * profile is too flat to tell (a plain sky or wall). Compares the overlap only, so a big move still lines up.
     */
    fun shift(a: DoubleArray, b: DoubleArray, maxShift: Int): Double? {
        val n = a.size
        if (n < 8 || b.size != n) return null
        val am = a.average(); val bm = b.average()
        if ((sdOf(a) ?: 0.0) < 3.0 || (sdOf(b) ?: 0.0) < 3.0) return null
        var best = 0; var bestErr = Double.MAX_VALUE
        val lim = maxShift.coerceAtMost(n * 2 / 3)
        for (d in -lim..lim) {
            var err = 0.0; var cnt = 0
            for (i in 0 until n) { val j = i + d; if (j in 0 until n) { err += abs((a[i] - am) - (b[j] - bm)); cnt++ } }
            if (cnt < n / 3) continue
            val e = err / cnt
            if (e < bestErr) { bestErr = e; best = d }
        }
        return best.toDouble()
    }

    /**
     * Rms frame-to-frame move (rows and columns combined) over pictures taken while the gimbal holds still, read from columns
     * [x0] on; null if unreadable.
     */
    fun shake(frames: List<IntArray>, w: Int, h: Int, x0: Int = 0): Double? {
        if (frames.size < 3) return null
        val moves = frames.zipWithNext().mapNotNull { (a, b) ->
            val dy = shift(rowProfile(a, w, h, x0), rowProfile(b, w, h, x0), 20) ?: return@mapNotNull null
            val dx = shift(columnProfile(a, w, h, x0), columnProfile(b, w, h, x0), 20) ?: 0.0
            hypot(dx, dy)
        }
        if (moves.size < 2) return null
        return sqrt(moves.sumOf { it * it } / moves.size)
    }

    /**
     * How far the horizon leans, degrees (+ right side lower), from where brightness changes most in the left and right
     * quarters of the picture; null when either side has no clear sky-to-ground edge. Only meaningful near level.
     */
    fun horizonTilt(lum: IntArray, w: Int, h: Int): Double? {
        if (w < 40 || h < 20) return null
        val q = w / 4
        fun edge(x0: Int, x1: Int): Pair<Int, Double>? {
            val p = rowProfile(lum, w, h, x0, x1)
            var best = -1; var bestD = 0.0
            for (y in 2 until h - 2) { val d = abs(p[y + 2] - p[y - 2]); if (d > bestD) { bestD = d; best = y } }
            return if (best < 0 || bestD < 30.0) null else best to bestD
        }
        val l = edge(0, q) ?: return null
        val r = edge(w - q, w) ?: return null
        return Geo.deg(atan2((r.first - l.first).toDouble(), (w - q).toDouble()))
    }

    private fun sdOf(v: DoubleArray): Double? {
        if (v.size < 2) return null
        val m = v.average()
        return sqrt(v.sumOf { (it - m) * (it - m) } / v.size)
    }
}
