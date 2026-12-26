package com.dronesurvey.core

/*
 * The drone's own low-battery return home (DJI "smart return-to-home"), shown and spoken. Read only: the app never starts,
 * confirms or cancels DJI's countdown itself. Once the return has started, Cancel return home goes through the same Stop return
 * home path as the flight column's button (FlightSafety's check, the existing command), nothing new.
 */

/** DJI's smart return-home state as the flight controller reports it. */
enum class SmartRth { UNKNOWN, IDLE, COUNTING_DOWN, EXECUTED, CANCELLED }

data class LowBatteryAlert(
    val kind: Kind,
    /** Seconds left in the countdown, or null. */
    val seconds: Int?,
    val batteryPct: Int?,
    val neededPct: Int?,
) {
    enum class Kind { COUNTDOWN, RETURNING }

    val title: String get() = when (kind) {
        Kind.COUNTDOWN -> "Low battery: returning home" + (seconds?.let { " in $it s" } ?: " soon")
        Kind.RETURNING -> "Low battery: returning home"
    }

    val detail: String get() = listOfNotNull(batteryPct?.let { "Battery $it%" }, neededPct?.takeIf { it > 0 }?.let { "needs $it% to fly home" }).joinToString(" · ")

    /** Cancel return home works only once the drone is actually returning (the existing Stop return home path). */
    val canCancel: Boolean get() = kind == Kind.RETURNING
}

object LowBattery {
    /** What to show now, or null. Only while flying and connected. */
    fun alert(t: Telemetry): LowBatteryAlert? {
        if (!t.connected || !t.flying) return null
        return when {
            t.smartRth == SmartRth.COUNTING_DOWN -> LowBatteryAlert(LowBatteryAlert.Kind.COUNTDOWN, t.smartRthCountdownSec?.coerceAtLeast(0), t.batteryPct, t.rthBatteryNeededPct)
            t.smartRth == SmartRth.EXECUTED && t.goingHome -> LowBatteryAlert(LowBatteryAlert.Kind.RETURNING, null, t.batteryPct, t.rthBatteryNeededPct)
            else -> null
        }
    }

    /** What to say aloud when the alert changes kind; null when nothing new happened. */
    fun speech(prev: LowBatteryAlert?, now: LowBatteryAlert?): String? = when {
        now == null -> null
        prev?.kind == now.kind -> null
        now.kind == LowBatteryAlert.Kind.COUNTDOWN -> "Low battery. The drone will return home" + (now.seconds?.let { " in $it seconds." } ?: " soon.")
        else -> "Low battery. Returning home."
    }

    /** Under the countdown: how to stay out, in plain words. */
    const val CANCEL_NOTE = "Cancel return home works once it starts. Return home, Stop and Land stay where they are."
}
