package com.dronesurvey.core

import kotlin.math.ceil
import kotlin.math.min

/**
 * Does a mission's route go into the ground? If it does, automated flight refuses it (Vermin, Jan 2 2027: refuse obviously bad
 * flights). It only ever adds a refusal. The ground is bare earth: trees, buildings and wires are not in it. Where no height is
 * known it says nothing, so no answer never means the route is clear.
 */
object RouteGround {
    /** Lower than this over known ground counts as into it: about 3 ft. */
    const val MIN_CLEAR_M = 1.0
    /** Legs longer than this are also checked between their ends. */
    const val STEP_M = 25.0
    /** shortcut: at most this many lookups per mission (USGS answers one point at a time), spread evenly; raise it if heights come in bulk. */
    const val MAX_LOOKUPS = 120

    /** A place on the route whose ground the mission file doesn't give. [spot] is the spot there, or the one the leg arrives at. */
    data class Place(val position: LatLon, val altM: Double, val spot: Int, val between: Boolean)

    /** The places to look up: along long legs, and at spots saved without a ground height. */
    fun places(m: Mission): List<Place> {
        val out = ArrayList<Place>()
        m.route.forEachIndexed { i, w ->
            m.route.getOrNull(i - 1)?.let { a ->
                val n = ceil(Geo.distanceM(a.position, w.position) / STEP_M).toInt()
                for (k in 1 until n) { val f = k.toDouble() / n; out += Place(PathCheck.lerp(a.position, w.position, f), a.altM + (w.altM - a.altM) * f, i, true) }
            }
            if (w.groundM == null) out += Place(w.position, w.altM, i, false)
        }
        return if (out.size <= MAX_LOOKUPS) out else List(MAX_LOOKUPS) { out[(it.toLong() * (out.size - 1) / (MAX_LOOKUPS - 1)).toInt()] }
    }

    /**
     * Ground height above sea level that the mission's heights really count from. Flying to the first spot by hand moves the
     * heights to fit the planned takeoff; an override leaves them counting from where the drone took off ([homeGroundM]).
     * A small difference that asks for no decision only counts when it makes the drone fly lower.
     */
    fun baseM(m: Mission, s: TakeoffShift?, choice: TakeoffChoice, homeGroundM: Double?): Double? {
        val planned = m.takeoff.groundM ?: return homeGroundM
        val diff = s?.groundDiffM ?: 0.0
        return planned + when {
            choice == TakeoffChoice.OVERRIDE -> diff
            choice == TakeoffChoice.FLY_TO_FIRST || s?.needsDecision == true -> 0.0
            else -> min(0.0, diff)
        }
    }

    /** Why automated flight refuses the route, naming its worst place, or null. [groundAt]: looked-up heights, null where unknown. */
    fun problem(m: Mission, baseM: Double?, places: List<Place>, groundAt: (LatLon) -> Double?): String? {
        if (baseM == null) return null
        val spots = m.route.mapIndexedNotNull { i, w -> w.groundM?.let { Place(w.position, w.altM, i, false) to baseM + w.altM - it } }
        val (at, clear) = (spots + places.mapNotNull { p -> groundAt(p.position)?.let { p to baseM + p.altM - it } })
            .filter { it.second.isFinite() }.minByOrNull { it.second } ?: return null
        if (clear >= MIN_CLEAR_M) return null
        val where = if (at.between) "between spots ${at.spot} and ${at.spot + 1}" else "at spot ${at.spot + 1}"
        val how = if (clear < 0) "goes about ${Units.ft(-clear)} below the ground" else "is only about ${Units.ft(clear)} above the ground"
        return "This route $how $where, so automated flight refuses it. Raise the route, or fly it by hand."
    }
}
