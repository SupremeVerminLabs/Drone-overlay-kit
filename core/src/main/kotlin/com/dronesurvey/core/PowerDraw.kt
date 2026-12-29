package com.dronesurvey.core

import kotlin.math.abs

/** One point of a flight's power graph: seconds after the flight started, and watts drawn from the battery. */
data class PowerPoint(val sec: Int, val watts: Double)

/**
 * Power drawn from the drone's battery, from the pack voltage and current the battery itself reports (DJI Mobile SDK v4
 * BatteryState: millivolts and milliamps, current negative while discharging). This is the whole aircraft's draw: motors,
 * camera, gimbal and radio together. DJI's SDK v4 sends nothing per motor (no motor current, speed or power on any drone),
 * so a per-motor figure isn't shown and is never guessed.
 */
object PowerDraw {
    /** Watts now, or null when the battery sent no voltage or no current (DJI gives 0 for a figure a battery doesn't report). */
    fun watts(t: Telemetry): Double? {
        val mv = t.batteryVoltageMv?.takeIf { it > 0 } ?: return null
        val ma = t.batteryCurrentMa?.takeIf { it != 0 } ?: return null
        return mv / 1000.0 * abs(ma) / 1000.0
    }

    /** Amps now (always positive), or null as for [watts]. */
    fun amps(t: Telemetry): Double? = t.batteryCurrentMa?.takeIf { it != 0 && (t.batteryVoltageMv ?: 0) > 0 }?.let { abs(it) / 1000.0 }
}

/** A flight's power figures, worked out from what [FlightRecorder] kept. Null when the drone sent no current. */
data class PowerSummary(val energyWh: Double, val poweredSec: Int, val peakW: Double, val flownM: Double?) {
    val avgW: Double get() = if (poweredSec > 0) energyWh * 3600 / poweredSec else 0.0
    val whPerMin: Double get() = if (poweredSec > 0) energyWh * 60 / poweredSec else 0.0
    /** Null until the drone has flown [MIN_KM_M] metres: over a shorter hop the figure means little. */
    val whPerKm: Double? get() = flownM?.takeIf { it >= MIN_KM_M }?.let { energyWh / (it / 1000) }

    companion object {
        const val MIN_KM_M = 100.0
        fun of(f: Flight): PowerSummary? {
            val e = f.energyWh ?: return null
            if (f.poweredSec <= 0) return null
            return PowerSummary(e, f.poweredSec, f.power.maxOfOrNull { it.watts } ?: 0.0, f.flownM)
        }
    }
}

/**
 * Adds up power and distance for [FlightRecorder]: energy by the trapezoid rule between readings, distance from the
 * drone's own ground speed (so GPS jitter while hovering doesn't add up). A gap of more than [GAP_MS] is left out of both.
 */
internal class PowerTally {
    private var lastMs = -1L
    private var lastW: Double? = null
    private var lastPointSec = -1

    fun reset() { lastMs = -1L; lastW = null; lastPointSec = -1 }

    fun add(f: Flight, t: Telemetry, nowMs: Long): Flight {
        val w = PowerDraw.watts(t)
        val dt = if (lastMs < 0) 0.0 else (nowMs - lastMs) / 1000.0
        val ok = dt > 0 && dt * 1000 <= GAP_MS
        val prevW = lastW
        lastMs = nowMs; lastW = w
        var energy = f.energyWh; var powered = f.poweredSecExact; var flown = f.flownM
        if (ok) {
            if (w != null && prevW != null) { energy = (energy ?: 0.0) + (w + prevW) / 2 * dt / 3600; powered += dt }
            val v = t.horizontalSpeedMs
            if (v >= MIN_SPEED_MS) flown = (flown ?: 0.0) + v * dt
        }
        val sec = ((nowMs - f.startMs) / 1000).toInt()
        var pts = f.power
        if (w != null && (lastPointSec < 0 || sec - lastPointSec >= STEP_SEC)) {
            lastPointSec = sec
            pts = pts + PowerPoint(sec, w)
            // shortcut: thins to every other point past MAX_POINTS (1 h at 2 s), fine for the graph, not for a lab log
            if (pts.size > MAX_POINTS) pts = pts.filterIndexed { i, _ -> i % 2 == 0 }
        }
        return f.copy(energyWh = energy, poweredSecExact = powered, flownM = flown, power = pts)
    }

    companion object {
        const val GAP_MS = 5_000L
        const val STEP_SEC = 2
        const val MAX_POINTS = 1800
        const val MIN_SPEED_MS = 0.3
    }
}
