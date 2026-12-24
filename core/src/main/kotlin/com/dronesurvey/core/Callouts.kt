package com.dronesurvey.core

/** Which spoken call-outs are on. */
data class CalloutPrefs(
    val battery: Boolean = true,
    val height: Boolean = true,
    val legalHeight: Boolean = true,
    val weakLink: Boolean = true,
    val distance: Boolean = true,
)

/**
 * Turns telemetry into short spoken lines, once per step crossed: battery every 10 % going down, height every new 100 ft step going
 * up, passing 400 ft, a weak radio link, and distance from home every 500 ft going out. Feed it every snapshot; it only speaks
 * on a change, and a reconnect or landing starts it fresh. Speaks only while flying.
 */
class CalloutTracker(private var prefs: CalloutPrefs = CalloutPrefs()) {
    private var batteryStep: Int? = null
    private var heightStep: Int? = null
    private var distStep: Int? = null
    private var aboveLegal = false
    private var linkWeak = false
    private var wasFlying = false

    fun setPrefs(p: CalloutPrefs) { prefs = p }

    fun update(t: Telemetry): List<String> {
        val out = ArrayList<String>()
        if (!t.connected || !t.flying) { reset(); return out }
        if (!wasFlying) { wasFlying = true; prime(t); return out }

        t.batteryPct?.let { b ->
            val step = b / 10
            val last = batteryStep
            if (last != null && step < last && prefs.battery) out += "Battery $b percent"
            if (last == null || step < last) batteryStep = step
        }
        t.heightM?.let { h ->
            val ft = h * 3.28084
            val step = (ft / 100).toInt()
            val last = heightStep
            // only a new highest step speaks, so bobbing around 100 ft doesn't repeat it
            if (last == null || step > last) { if (last != null && step > 0 && prefs.height) out += "${step * 100} feet"; heightStep = step }
            val above = h > FlightSafety.LEGAL_HEIGHT_M
            if (above && !aboveLegal && prefs.legalHeight) out += "Above 400 feet"
            aboveLegal = above
        }
        listOfNotNull(t.uplinkPct, t.downlinkPct).minOrNull()?.let { l ->
            val weak = l < FlightSafety.WEAK_LINK_PCT
            if (weak && !linkWeak && prefs.weakLink) out += "Weak signal"
            linkWeak = weak
        }
        t.distanceFromHomeM?.let { d ->
            val step = (d * 3.28084 / 500).toInt()
            val last = distStep
            if (last == null || step > last) { if (last != null && step > 0 && prefs.distance) out += "${step * 500} feet out"; distStep = step }
        }
        return out
    }

    /** First snapshot of a flight: note where things stand without speaking, so take-off at 76 % doesn't say "70". */
    private fun prime(t: Telemetry) {
        batteryStep = t.batteryPct?.div(10)
        heightStep = t.heightM?.let { (it * 3.28084 / 100).toInt() }
        distStep = t.distanceFromHomeM?.let { (it * 3.28084 / 500).toInt() }
        aboveLegal = (t.heightM ?: 0.0) > FlightSafety.LEGAL_HEIGHT_M
        linkWeak = listOfNotNull(t.uplinkPct, t.downlinkPct).minOrNull()?.let { it < FlightSafety.WEAK_LINK_PCT } ?: false
    }

    private fun reset() { wasFlying = false; batteryStep = null; heightStep = null; distStep = null; aboveLegal = false; linkWeak = false }
}
