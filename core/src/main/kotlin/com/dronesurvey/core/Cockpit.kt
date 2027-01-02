package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * What the flight instruments (Astra pack 13, Cockpit 01) may draw: the aircraft's attitude, heading, ground speed, climb and
 * height above the takeoff point, straight from the flight controller's telemetry. Each reading is null when the drone hasn't
 * sent it, or when the data has gone stale, so the display removes that part instead of drawing a level horizon or a zero.
 * Display only: nothing here flies, blocks or changes anything.
 */
data class CockpitReadings(
    /** Nose up (+) or down (-) and right wing down (+), degrees; both or neither (a horizon needs both). */
    val pitchDeg: Double? = null,
    val rollDeg: Double? = null,
    /** The aircraft's compass heading, 0 until 360, clockwise from north as DJI reports it. */
    val headingDeg: Double? = null,
    /** Speed over the ground, m/s. */
    val speedMs: Double? = null,
    /** Climbing (+) or sinking (-), m/s. */
    val climbMs: Double? = null,
    /** Height above the takeoff point (H), metres. */
    val heightM: Double? = null,
) {
    val attitude: Boolean get() = pitchDeg != null && rollDeg != null

    val state: PfdState get() {
        val parts = listOf(attitude, headingDeg != null, speedMs != null, heightM != null)
        return when {
            parts.all { it } -> PfdState.TRACKING
            parts.none { it } -> PfdState.NONE
            else -> PfdState.DEGRADED
        }
    }
}

/** Every instrument live, some missing (each missing one removed), or nothing to draw. */
enum class PfdState { TRACKING, DEGRADED, NONE }

object Cockpit {
    /** Degrees of pitch from the middle of the attitude area to its top or bottom edge. */
    const val PITCH_HALF_SPAN_DEG = 20.0
    /** Pitch marks every 5 degrees (pack 13 component 42). */
    const val PITCH_STEP_DEG = 5
    /** Degrees either side of the heading shown on the heading tape, and the mark spacing. */
    const val HEADING_HALF_SPAN_DEG = 30.0
    const val HEADING_STEP_DEG = 10

    /**
     * The instruments' readings from [t], whose newest sample is [ageMs] old. Stale or missing data (not linked, the flight
     * controller not reporting, older than [SurveyClips.FRESH_MS]) gives no readings at all; a value that isn't finite, or is
     * out of range, gives none for that part.
     */
    fun readings(t: Telemetry, ageMs: Long?): CockpitReadings {
        if (!SurveyClips.fresh(t, ageMs)) return CockpitReadings()
        val pitch = t.aircraftPitchDeg?.takeIf { it.isFinite() && it in -90.0..90.0 }
        val roll = t.aircraftRollDeg?.takeIf { it.isFinite() && it in -180.0..180.0 }
        val both = pitch != null && roll != null
        return CockpitReadings(
            pitchDeg = if (both) pitch else null,
            rollDeg = if (both) roll else null,
            headingDeg = t.aircraftYawDeg?.takeIf { it.isFinite() }?.let(Geo::norm360),
            speedMs = t.horizontalSpeedMs.takeIf { it.isFinite() },
            climbMs = t.verticalSpeedMs.takeIf { it.isFinite() },
            heightM = t.heightM?.takeIf { it.isFinite() },
        )
    }

    /**
     * The heading tape's marks around [headingDeg]: each multiple of [stepDeg] within [halfSpanDeg], as (degrees 0..359,
     * offset -1 at the left edge to +1 at the right). Angles are measured the short way across north, so 355 and 005 sit
     * either side of 000.
     */
    fun headingMarks(headingDeg: Double, halfSpanDeg: Double = HEADING_HALF_SPAN_DEG, stepDeg: Int = HEADING_STEP_DEG): List<Pair<Int, Double>> {
        val h = Geo.norm360(headingDeg)
        val first = ceil((h - halfSpanDeg) / stepDeg).toInt()
        val last = floor((h + halfSpanDeg) / stepDeg).toInt()
        return (first..last).map { k ->
            val deg = k * stepDeg
            (Geo.norm360(deg.toDouble()).toInt() % 360) to (deg - h) / halfSpanDeg
        }
    }

    /**
     * A vertical tape's marks around [value]: each multiple of [step] within [halfSpan], as (mark value, offset -1 at the
     * bottom to +1 at the top).
     */
    fun tapeMarks(value: Double, halfSpan: Double, step: Double): List<Pair<Double, Double>> {
        if (!value.isFinite() || halfSpan <= 0 || step <= 0) return emptyList()
        val first = ceil((value - halfSpan) / step).toLong()
        val last = floor((value + halfSpan) / step).toLong()
        return (first..last).map { k -> (k * step) to (k * step - value) / halfSpan }
    }

    /** The pitch marks to draw for [pitchDeg]: multiples of [PITCH_STEP_DEG] (level excluded) within the visible span. */
    fun pitchMarks(pitchDeg: Double): List<Int> {
        val lo = ceil((pitchDeg - PITCH_HALF_SPAN_DEG) / PITCH_STEP_DEG).toInt()
        val hi = floor((pitchDeg + PITCH_HALF_SPAN_DEG) / PITCH_STEP_DEG).toInt()
        return (lo..hi).map { it * PITCH_STEP_DEG }.filter { it != 0 && abs(it) <= 90 }
    }

    /** "072°". */
    fun headingText(deg: Double): String = String.format(Locale.US, "%03d°", Math.round(Geo.norm360(deg)).toInt() % 360)

    /** "+3° pitch", "−4° pitch", "level" (rounded to the degree). */
    fun pitchText(deg: Double): String {
        val r = Math.round(deg).toInt()
        return if (r == 0) "level" else (if (r > 0) "+" else "−") + abs(r) + "° pitch"
    }

    /** Speed in mph without the unit, one decimal under 10 (pack 13 frame 01). */
    fun mphValue(ms: Double): String {
        val v = ms * 2.23694
        return if (abs(v) < 9.95) String.format(Locale.US, "%.1f", v) else String.format(Locale.US, "%.0f", v)
    }

    /** Height in feet without the unit. */
    fun ftValue(m: Double): String = String.format(Locale.US, "%.0f", m * 3.28084)
}

/**
 * The proximity ring (pack 13, Cockpit 01-02): what the drone's horizontal obstacle sensors report, in the drone's own frame.
 * Read from the same data as Menu › Aircraft › Obstacle sensors ([Obstacles]); nothing is inferred. A drone with no horizontal
 * sensors the app reads (Mini 2, Mini SE, unknown drones) shows [ProximityState.UNSUPPORTED] and no bands; a sensor with no
 * recent reading is drawn as unknown, never as clear. Display only: DJI's own braking and avoidance are unchanged (and DJI
 * turns them off in Sport mode and under virtual sticks).
 */
enum class ProximityState { UNSUPPORTED, NO_DATA, STALE, PARTIAL, ACTIVE }

/**
 * One horizontal sensor on the ring: its view, whether it has a fresh reading, the nearest thing it sees and every bearing where it
 * sees something, as (bearing clockwise from the nose, metres). Readings are filled in only while fresh.
 */
data class ProximitySector(
    val sensor: ObstacleSensor, val state: SensorState, val nearestM: Double?, val nearestBearingDeg: Double?,
    val hits: List<Pair<Double, Double>> = emptyList(),
) {
    val closeness: Closeness? get() = nearestM?.let(Obstacles::closeness)
}

data class ProximityView(val state: ProximityState, val sectors: List<ProximitySector>, val headline: String, val detail: String) {
    /** Bands (the range scale) show only when there is a sensor to put on them. */
    val showBands: Boolean get() = state != ProximityState.UNSUPPORTED
}

object Proximity {
    /** The ring's outer band, metres: past DJI's precise ranges (22-30 m), readings beyond it sit on the edge. */
    const val RING_M = 24.0
    /** The bands, metres: where the colours change (red under 3 m, amber under 8 m) and the outer edge. */
    val BANDS_M = listOf(3.0, 8.0, RING_M)

    fun of(model: DroneModel, scan: ObstacleScan?, connected: Boolean, nowMs: Long): ProximityView {
        val sensors = Obstacles.sensors(model).filter { it.dir != SensorDir.DOWN }
        if (!connected) return ProximityView(ProximityState.NO_DATA, emptyList(), "No sensing", "Drone not linked")
        if (sensors.isEmpty()) return ProximityView(ProximityState.UNSUPPORTED, emptyList(), "No sensing", "Unsupported")
        val sectors = sensors.map { s ->
            val st = Obstacles.state(scan, s, nowMs)
            val near = if (st == SensorState.FRESH) Obstacles.nearest(scan, s) else null
            val hits = if (st == SensorState.FRESH) scan?.hits()?.filter { s.sees(it.first) }.orEmpty() else emptyList()
            ProximitySector(s, st, near?.second, near?.first, hits)
        }
        val fresh = sectors.filter { it.state == SensorState.FRESH }
        val only = sensors.joinToString(" and ") { it.label.lowercase(Locale.US) }.replaceFirstChar { it.uppercase() } + " only"
        return when {
            fresh.isEmpty() && sectors.all { it.state == SensorState.NO_READING } ->
                ProximityView(ProximityState.NO_DATA, sectors, "No sensing", "No reading yet")
            fresh.isEmpty() -> ProximityView(ProximityState.STALE, sectors, "No sensing", "No recent reading")
            else -> {
                val nearest = fresh.filter { it.nearestM != null }.minByOrNull { it.nearestM!! }
                val headline = nearest?.let { "${Obstacles.fmt(it.nearestM!!)} ${it.sensor.label.lowercase(Locale.US)}" }
                    ?: "Nothing within ${Obstacles.fmt(fresh.minOf { it.sensor.maxM })}"
                if (fresh.size == sectors.size) ProximityView(ProximityState.ACTIVE, sectors, headline, only)
                else ProximityView(ProximityState.PARTIAL, sectors, headline,
                    sectors.filter { it.state != SensorState.FRESH }.joinToString(", ") { it.sensor.label } + ": no reading")
            }
        }
    }
}

/** What the flight screen's one Stop button ends. */
enum class StopKind { AUTOMATION, LANDING, RETURN }

/**
 * Which operation the fixed stop slot at the bottom left belongs to right now, so it always shows exactly one way to stop, in
 * one place. It only names the operation: the button calls the same cancel as before, and the drone's own state says whether
 * it stopped.
 */
object StopSlots {
    /**
     * [automationStop]: automated sticks may be moving the drone, or may still be in control. Callers also pass true while it
     * is unconfirmed whether the sticks are off ([Authority.UNKNOWN]). [quickRunning]: a one-tap mission in any phase,
     * including the stops between its legs, where nothing moves but the next leg starts by itself.
     *
     * Automation comes first and doesn't need a link: stopping it also ends what the app would do next. A return comes before a
     * landing: while a return home is coming down, both are reported and ending the return is what stops it. Null when nothing is
     * running: the slot then does nothing. The flight column offers the landing's or return's own stop whenever this names another.
     */
    fun of(automationStop: Boolean, quickRunning: Boolean, landing: Boolean, goingHome: Boolean, connected: Boolean): StopKind? = when {
        automationStop || quickRunning -> StopKind.AUTOMATION
        !connected -> null
        goingHome -> StopKind.RETURN
        landing -> StopKind.LANDING
        else -> null
    }
}
