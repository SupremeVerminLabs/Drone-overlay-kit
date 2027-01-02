package com.dronesurvey.core

/** The return strip's verdict. */
enum class ReturnState { OK, TIGHT, RETURN_NOW, UNKNOWN }

/**
 * The flagship return strip (Astra pack 13, r1 section 2): battery from 0 to 100 %, the start-return threshold (battery
 * needed to get home plus the spare), the current charge and the spare above the threshold. It draws [HomeBatteryGauge]'s
 * figures and nothing more: DJI's own low-battery return, the app's battery warnings and every failsafe are unchanged.
 * [state] UNKNOWN keeps the strip on screen, empty, with [reason], instead of hiding it: an estimate that can't be made is
 * never shown as a number.
 */
data class ReturnGauge(
    val state: ReturnState,
    val batteryPct: Int?,
    /** Battery needed to get home plus the spare: at or under it the strip reads RETURN NOW. Null when unknown. */
    val thresholdPct: Int?,
    /** Percentage points above the threshold (negative under it). Null when unknown. */
    val sparePct: Int?,
    /** True for DJI's own figure, false for this app's estimate, null when unknown. */
    val fromDji: Boolean?,
    val minutes: Double?,
    /** Why there is no estimate (UNKNOWN only). */
    val reason: String? = null,
) {
    /** 0..1 positions along the strip; null when unknown. */
    val chargeAt: Float? get() = batteryPct?.let { (it / 100f).coerceIn(0f, 1f) }
    val thresholdAt: Float? get() = thresholdPct?.let { (it / 100f).coerceIn(0f, 1f) }

    /** The words at the strip's right end. */
    val headline: String get() = when (state) {
        ReturnState.RETURN_NOW -> "RETURN NOW · ${batteryPct}% left"
        ReturnState.TIGHT -> "${sparePct}% spare · tight"
        ReturnState.OK -> "${sparePct}% spare"
        ReturnState.UNKNOWN -> "Estimate unavailable · Check battery"
    }

    /** Where the figure comes from, for the strip's title and a long press. */
    val sourceText: String get() = when (fromDji) {
        true -> "DJI figure"
        false -> "Estimate"
        null -> reason ?: "No estimate"
    }

    /** The whole reading for TalkBack. */
    val said: String get() = when (state) {
        ReturnState.UNKNOWN -> "Return battery estimate unavailable: ${reason ?: "no estimate"}. Check the battery."
        else -> "Return battery, ${sourceText.lowercase()}: battery $batteryPct percent, return threshold $thresholdPct percent, " +
            (if (state == ReturnState.RETURN_NOW) "return now" else "$sparePct percent spare" + if (state == ReturnState.TIGHT) ", tight" else "")
    }
}

object ReturnGaugeModel {
    /**
     * Null on the ground or with no drone linked (nothing to return from). In the air: the strip from [home] (what
     * [HomeBatteryGauge.of] gave for the same telemetry), or UNKNOWN with the reason when there is no estimate or the flight
     * data has stopped.
     */
    fun of(t: Telemetry, home: HomeBattery?): ReturnGauge? {
        if (!t.connected || !t.flying) return null
        if (!t.stateFresh) return unknown(t, "Flight data stale")
        if (home == null) return unknown(t, when {
            t.batteryPct == null -> "No battery reading"
            !t.homeSet -> "No home point"
            else -> "No distance to home"
        })
        val threshold = home.neededPct + home.sparePct
        val state = when (home.level) {
            GaugeLevel.DANGER -> ReturnState.RETURN_NOW
            GaugeLevel.CAUTION -> ReturnState.TIGHT
            GaugeLevel.OK -> ReturnState.OK
        }
        return ReturnGauge(state, home.batteryPct, threshold, home.marginPct, home.fromDji, home.minutes)
    }

    // the battery reading itself stays when it is current; a stale one is not shown as the charge
    private fun unknown(t: Telemetry, why: String) =
        ReturnGauge(ReturnState.UNKNOWN, if (t.stateFresh) t.batteryPct else null, null, null, null, null, why)
}
