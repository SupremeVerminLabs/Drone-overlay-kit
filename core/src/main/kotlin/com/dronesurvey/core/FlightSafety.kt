package com.dronesurvey.core

import java.util.Locale

enum class Severity { INFO, CAUTION, DANGER }

/**
 * One banner warning. [marks] say what it is about (a TFR's id, a plane, a wind step): after the pilot accepts it, it stays
 * hidden until it turns more serious or a mark it didn't have appears ([WarningAcks]).
 */
data class Warning(val key: String, val severity: Severity, val text: String, val marks: Set<String> = emptySet())

/** The flight actions the app can send. Each one needs an on-screen confirm before it is sent. */
enum class FlightAction(val label: String) {
    TAKEOFF("Take off"),
    LAND("Land"),
    CONFIRM_LANDING("Confirm landing"),
    CANCEL_LANDING("Stop landing"),
    RETURN_HOME("Return home"),
    CANCEL_RETURN_HOME("Stop return home"),
    START_SIMULATOR("Start DJI simulator"),
    STOP_SIMULATOR("Stop DJI simulator"),
}

/**
 * Whether an action can be sent now, and what the confirm screen says. [accepting]: warnings the pilot takes on by holding
 * anyway (the hold then reads "anyway" and the flight log notes them).
 */
data class ActionCheck(val action: FlightAction, val allowed: Boolean, val reason: String?, val confirmText: String, val accepting: List<String> = emptyList())

/**
 * Safety rules for the screen. These only decide what the app OFFERS and what it warns about; DJI's own firmware still
 * enforces its limits (geofencing, battery, height) whatever the app does. Nothing here sends anything to the drone.
 */
object FlightSafety {
    const val MIN_TAKEOFF_BATTERY = 20
    const val LOW_BATTERY = 30
    const val CRITICAL_BATTERY = 20
    /** 400 ft: the usual legal ceiling for recreational flying in the US. */
    const val LEGAL_HEIGHT_M = 121.9
    const val WEAK_LINK_PCT = 30
    const val FAR_M = 500.0

    fun warnings(t: Telemetry): List<Warning> {
        if (!t.connected) return emptyList()
        val w = ArrayList<Warning>()
        if (t.landingConfirmationNeeded) w += Warning("landconfirm", Severity.DANGER, "The drone is waiting just above the ground. Check below it, then confirm landing.")
        t.batteryPct?.let { b ->
            when {
                t.batteryCritical || b <= CRITICAL_BATTERY -> w += Warning("battery", Severity.DANGER, "Battery $b%. Land or return home now.")
                t.batteryLow || b <= LOW_BATTERY -> w += Warning("battery", Severity.CAUTION, "Battery $b%. Time to head back.")
            }
        }
        if (t.flying && !t.homeSet) w += Warning("home", Severity.DANGER, "No home point recorded, so Return home can't find its way back.")
        else if (!t.flying && !t.homeSet) w += Warning("home", Severity.CAUTION, "Home point not recorded yet. Wait for GPS before taking off so Return home works.")
        t.gpsLevel?.let { g ->
            if (g <= 0) w += Warning("gps", if (t.flying) Severity.DANGER else Severity.CAUTION,
                "No GPS. The drone can't hold position by itself and Return home won't work. " + if (t.flying) "Fly it back by hand, carefully." else "Wait for GPS before taking off.")
            else if (g < 3) w += Warning("gps", if (t.flying) Severity.DANGER else Severity.CAUTION, "Weak GPS (level $g of 5). The drone may drift and can't hold position well.")
        }
        val link = listOfNotNull(t.uplinkPct, t.downlinkPct).minOrNull()
        if (link != null && t.flying && link < WEAK_LINK_PCT) w += Warning("link", Severity.CAUTION, "Weak radio link ($link%). Turn back toward home.")
        t.heightM?.let { h -> if (h > LEGAL_HEIGHT_M) w += Warning("height", Severity.CAUTION, String.format(Locale.US, "%.0f ft above takeoff: above the usual 400 ft limit.", h * 3.28084)) }
        t.distanceFromHomeM?.let { d -> if (t.flying && d > FAR_M) w += Warning("far", Severity.INFO, String.format(Locale.US, "%.0f ft from home. Keep the drone where you can see it.", d * 3.28084)) }
        if (t.simulatorActive) w += Warning("sim", Severity.INFO, "DJI simulator is on: the motors won't spin and the drone won't leave the ground.")
        return w.sortedByDescending { it.severity.ordinal }
    }

    /** The take-off battery warning, or null when the battery is read and at or over [MIN_TAKEOFF_BATTERY]. */
    fun lowTakeoffBattery(t: Telemetry): String? = when (val b = t.batteryPct) {
        null -> "Battery not read yet."
        in 0 until MIN_TAKEOFF_BATTERY -> "Battery $b%, under $MIN_TAKEOFF_BATTERY%."
        else -> null
    }

    fun check(action: FlightAction, t: Telemetry): ActionCheck {
        fun no(r: String) = ActionCheck(action, false, r, "")
        if (!t.connected) return no("No drone connected.")
        if (!t.stateFresh) return no("Waiting for the drone to report its state.")
        return when (action) {
            FlightAction.TAKEOFF -> when {
                t.flying || t.motorsOn -> no("Already flying.")
                // a low or unread battery is a warning the pilot can take on, not a refusal; DJI's own battery limits still apply
                else -> ActionCheck(action, true, null, buildString {
                    lowTakeoffBattery(t)?.let { append(it.uppercase(Locale.US)).append(" Only take off for a short, close flight.\n\n") }
                    append("The motors will start and the drone will climb to about 1.2 m and hover.\n\n")
                    append("Check that the area is clear of people, branches and wires, and keep your thumbs on the sticks.")
                    if (t.gpsLevel != null && t.gpsLevel <= 0) append("\n\nNO GPS: the drone will drift with the wind and can't hold position by itself. Only take off if you can fly it fully by hand.")
                    else if (t.gpsLevel != null && t.gpsLevel < 3) append("\n\nGPS is weak (level ${t.gpsLevel} of 5): the drone may drift.")
                    if (!t.homeSet) append("\n\nNo home point is recorded yet, so Return home won't work until GPS locks.")
                    if (t.simulatorActive) append("\n\nThe DJI simulator is on, so this takeoff is simulated.")
                }, accepting = listOfNotNull(lowTakeoffBattery(t)))
            }
            FlightAction.LAND -> if (!t.flying) no("Not flying.") else ActionCheck(action, true, null,
                "The drone will descend where it is and land. Make sure the spot below it is clear. Move the left stick up to stop the descent at any time.")
            FlightAction.CONFIRM_LANDING -> if (!t.landingConfirmationNeeded) no("The drone isn't waiting for a landing confirm.") else ActionCheck(action, true, null,
                "The drone is hovering just above the ground because the surface may not be safe. Confirm only if the spot below is flat and clear.")
            FlightAction.CANCEL_LANDING -> if (!t.flying || !t.landing) no("Not landing.") else ActionCheck(action, true, null, "The drone will stop descending and hover.")
            FlightAction.RETURN_HOME -> when {
                !t.flying -> no("Not flying.")
                !t.homeSet -> ActionCheck(action, true, null, "No home point is recorded, so the drone may refuse. If it does, fly it back with the sticks.")
                else -> ActionCheck(action, true, null, buildString {
                    append("The drone will climb to its return height, fly straight back to the home point and land.")
                    t.distanceFromHomeM?.let { append(String.format(Locale.US, " It is %.0f ft away.", it * 3.28084)) }
                    append("\n\nWatch for trees and wires on the way. You can stop it any time with Stop return home or the remote's pause button.")
                })
            }
            FlightAction.CANCEL_RETURN_HOME -> if (!t.goingHome) no("Not returning home.") else ActionCheck(action, true, null, "The drone will stop and hover where it is. You fly it from there.")
            FlightAction.START_SIMULATOR -> when {
                t.flying || t.motorsOn -> no("Only on the ground with the motors off.")
                t.simulatorActive -> no("The simulator is already on.")
                t.model == DroneModel.DEMO -> no("Not available in demo mode.")
                else -> ActionCheck(action, true, null,
                    "DJI's built-in simulator makes the drone pretend to fly: the motors stay off and it reports a simulated position. Take the propellers off anyway. Restart the drone afterwards to be sure it is off.")
            }
            FlightAction.STOP_SIMULATOR -> if (!t.simulatorActive) no("The simulator is off.") else ActionCheck(action, true, null, "The drone goes back to normal. Restart it before a real flight.")
        }
    }
}

object Units {
    fun ft(m: Double): String = String.format(Locale.US, "%.0f ft", m * 3.28084)
    fun distance(m: Double): String = if (m < 1609.0) ft(m) else String.format(Locale.US, "%.2f mi", m / 1609.344)
    fun mph(ms: Double): String = String.format(Locale.US, "%.0f mph", ms * 2.23694)
    /** "15 m/s", "7.5 m/s". */
    fun ms(v: Double): String = String.format(Locale.US, "%.1f", v).removeSuffix(".0") + " m/s"
    fun clock(sec: Int): String = String.format(Locale.US, "%d:%02d", sec / 60, sec % 60)
}
