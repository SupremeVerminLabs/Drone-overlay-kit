package com.dronesurvey.core

import kotlin.math.abs

/*
 * Takeoff shift tolerance (feature fork, missions). Every height in a mission is measured from its planned takeoff point. If
 * the drone takes off somewhere else, those heights are off by the difference in ground height. When the drone's home point
 * (or, before takeoff, the drone's own position) is more than 30 m from the planned takeoff, or the known ground heights
 * differ by more than 5 m, the pilot has to decide before any automated leg:
 *
 *  A. Fly to the first spot by hand. Legs stay refused until the drone's own read-backs put it within 5 m across and 3 m up
 *     or down of spot 1 (its height moved by the ground difference when both ground heights are known), held there for 2 s.
 *     From then on the mission's heights are fixed by that offset, so they stay right above the ground.
 *  B. Override: use the heights as planned. A hold, logged. It overrides only this takeoff check: every automated-sticks lock
 *     stays exactly as it is.
 *
 * Pure logic, no clock or drone access: the app feeds it telemetry and ground heights.
 */

/** What the planned takeoff is compared with. */
enum class TakeoffRef(val label: String) {
    HOME("the drone's home point"),
    DRONE("the drone's position"),
}

/** How far the drone's real takeoff is from the mission's planned one. */
data class TakeoffShift(
    val ref: TakeoffRef,
    val at: LatLon,
    val horizontalM: Double,
    /** Ground height at [at] minus the planned takeoff's ground height; null when either is unknown. Positive: higher. */
    val groundDiffM: Double?,
    /**
     * The mission flies under a power line: the planner's clearance below the wire is measured from the planned takeoff's
     * ground, so a known difference over 1 m needs a decision, and the override is refused.
     */
    val underWire: Boolean = false,
) {
    /** Add this to a mission height (above the planned takeoff) to get the height above where the drone takes off. */
    val offsetM: Double get() = -(groundDiffM ?: 0.0)
    val needsDecision: Boolean
        get() = horizontalM > TakeoffCheck.MAX_HORIZONTAL_M ||
            (groundDiffM != null && abs(groundDiffM) > if (underWire) TakeoffCheck.UNDER_WIRE_GROUND_DIFF_M else TakeoffCheck.MAX_GROUND_DIFF_M)
}

enum class TakeoffChoice { NONE, FLY_TO_FIRST, OVERRIDE }

/** The pilot's takeoff decision for the open mission. */
data class TakeoffState(
    val choice: TakeoffChoice = TakeoffChoice.NONE,
    /** Where the compared point was when the pilot chose; if it moves more than [TakeoffCheck.REASK_M], the choice is asked again. */
    val decidedAt: LatLon? = null,
    /** Option A: the drone reached spot 1 by hand and held there. Heights are fixed with [offsetM] from then on. */
    val confirmed: Boolean = false,
    /** The height offset fixed at confirmation (option A). */
    val offsetM: Double = 0.0,
    /** When the drone was first seen within reach of spot 1 in the current stretch (option A, before confirmation). */
    val withinSinceMs: Long? = null,
)

/** Where the drone is against the mission's first spot, for the pilot's readout. */
data class FirstSpotGuide(
    val horizontalM: Double,
    /** Drone height minus spot 1's height: positive means the drone is above it. */
    val heightErrorM: Double,
    /** Spot 1's height above where the drone took off (offset applied). */
    val targetHeightM: Double,
    val within: Boolean,
)

object TakeoffCheck {
    const val MAX_HORIZONTAL_M = MissionCheck.TAKEOFF_HOME_M
    const val MAX_GROUND_DIFF_M = 5.0
    /** On a route under a power line: the planner's default margin below the wire is 5 m, so far less is allowed to slip. */
    const val UNDER_WIRE_GROUND_DIFF_M = 1.0
    /** Option A: close enough to spot 1. */
    const val SPOT_HORIZONTAL_M = 5.0
    const val SPOT_VERTICAL_M = 3.0
    /** Held within reach this long before it counts. */
    const val HOLD_MS = 2_000L
    /** The compared point moved this far since the choice: ask again (before a confirmation only). */
    const val REASK_M = 10.0

    /**
     * The shift for [m] now: against the drone's home point once it has one, else (on the ground) the drone's position. Null
     * when neither is known. [groundAt] gives the ground height above sea level at a place, or null.
     */
    fun shift(m: Mission, t: Telemetry, groundAt: (LatLon) -> Double?): TakeoffShift? {
        val home = t.home?.takeIf { t.homeSet && it.valid }
        val pos = t.position?.takeIf { it.valid && !t.flying }
        val (ref, at) = when {
            home != null -> TakeoffRef.HOME to home
            pos != null -> TakeoffRef.DRONE to pos
            else -> return null
        }
        val g = groundAt(at)?.takeIf { it.isFinite() }
        val gd = if (g != null && m.takeoff.groundM != null) g - m.takeoff.groundM else null
        val under = m.powerLines.any { l -> l.crossings.any { it.plan == PowerLinePlan.UNDER } }
        return TakeoffShift(ref, at, Geo.distanceM(at, m.takeoff.position), gd, under)
    }

    /** "the ground there is 23 ft higher" / "... lower" / "height difference unknown". */
    fun heightWords(s: TakeoffShift): String = when {
        s.groundDiffM == null -> "ground height difference unknown"
        abs(s.groundDiffM) < 0.5 -> "same ground height"
        s.groundDiffM > 0 -> "${Units.ft(s.groundDiffM)} higher"
        else -> "${Units.ft(-s.groundDiffM)} lower"
    }

    /** The decision's explanation, shown to the pilot. */
    fun message(s: TakeoffShift): String =
        "The drone isn't where this mission expects to take off (${Units.ft(s.horizontalM)} away, ${heightWords(s)}). " +
            "Heights in the mission are measured from the planned takeoff. You will need to manually fly to a known safe position " +
            "first — the mission's first spot, at its height — before starting, or manually override this safety check."

    /** How far off the heights may be when the pilot overrides. */
    fun overrideWarning(s: TakeoffShift): String =
        if (s.groundDiffM == null) "Heights may be off by an unknown amount: the ground height difference isn't known."
        else "Heights may be off by ${Units.ft(abs(s.groundDiffM))} (${String.format(java.util.Locale.US, "%.0f", abs(s.groundDiffM))} m)."

    /** Said beside the override: what it does not change. */
    val OVERRIDE_SCOPE: String = "This overrides only the takeoff check. Every automated-sticks lock stays exactly as it is: off by default, " +
        "the arming hold, the 5-second warning, the stick-touch stop, the weak-link lockout, Land first, the 16 ft floor and 400 ft ceiling, " +
        "your top speed across (at most ${Units.mph(StickCommand.CEILING_MS)}, and ${Units.mph(StickCommand.MAX_HORIZONTAL_MS)} where the obstacle sensors don't cover the way), 1 m/s up and down, ${StickCommand.MAX_YAW_DEG_S.toInt()}°/s turns, " +
        "${Units.ft(LegSupervisor.MAX_LEG_M)} (100 m) per leg, and legs only shown, never sent, on a real drone in this build."

    const val UNDER_WIRE_NO_OVERRIDE = "This route flies under a power line, so the takeoff check can't be overridden: the clearance below the wire " +
        "is measured from the planned takeoff. Fly to the first spot by hand instead."

    /** The pilot's choice, recorded against the point it was made for. */
    fun decide(choice: TakeoffChoice, s: TakeoffShift): TakeoffState =
        TakeoffState(choice, s.at, confirmed = false, offsetM = if (choice == TakeoffChoice.FLY_TO_FIRST) s.offsetM else 0.0)

    /** The height offset to fly the mission with now. Only option A moves heights; before its confirmation it follows the shift. */
    fun offsetM(state: TakeoffState, s: TakeoffShift?): Double = when (state.choice) {
        TakeoffChoice.FLY_TO_FIRST -> if (state.confirmed) state.offsetM else s?.offsetM ?: state.offsetM
        else -> 0.0
    }

    /**
     * Where the drone is against the route's start spot with heights moved by [offsetM]; null without a position, height or
     * route. [startIndex] is spot 1 (0) on a fresh start, or the spot a resume or "Start from spot" begins at: the takeoff check
     * then works exactly as for a fresh start, against that spot.
     */
    fun firstSpot(m: Mission, offsetM: Double, t: Telemetry, startIndex: Int = 0): FirstSpotGuide? {
        val first = m.route.getOrNull(startIndex.coerceIn(0, maxOf(0, m.route.size - 1))) ?: return null
        val pos = t.position?.takeIf { it.valid } ?: return null
        val h = t.heightM?.takeIf { it.isFinite() } ?: return null
        val target = first.altM + offsetM
        val d = Geo.distanceM(pos, first.position)
        val err = h - target
        return FirstSpotGuide(d, err, target, d <= SPOT_HORIZONTAL_M && abs(err) <= SPOT_VERTICAL_M)
    }

    /**
     * Moves the decision on with the latest read-backs: a choice is dropped (asked again) when the compared point moved far
     * before a confirmation; option A is confirmed once the drone has held within reach of spot 1 for [HOLD_MS].
     */
    fun update(state: TakeoffState, m: Mission, s: TakeoffShift?, t: Telemetry, nowMs: Long, startIndex: Int = 0): TakeoffState {
        if (state.choice == TakeoffChoice.NONE || state.confirmed) return state
        val at = state.decidedAt
        if (s != null && at != null && Geo.distanceM(s.at, at) > REASK_M) return TakeoffState()
        if (state.choice != TakeoffChoice.FLY_TO_FIRST) return state
        val g = firstSpot(m, offsetM(state, s), t, startIndex)
        if (g == null || !g.within || !t.flying) return if (state.withinSinceMs == null) state else state.copy(withinSinceMs = null)
        val since = state.withinSinceMs ?: nowMs
        return if (nowMs - since >= HOLD_MS) state.copy(confirmed = true, offsetM = offsetM(state, s), withinSinceMs = since)
        else if (state.withinSinceMs == null) state.copy(withinSinceMs = since) else state
    }

    /**
     * Why automated legs are refused because of the takeoff, or null when the takeoff check doesn't stand in the way. This
     * only ever adds a refusal; it never lifts any other lock.
     */
    fun block(s: TakeoffShift?, state: TakeoffState, startIndex: Int = 0): String? = when {
        s == null -> "The drone's home point and position aren't known yet, so the mission's takeoff can't be checked."
        s.underWire && state.choice == TakeoffChoice.OVERRIDE -> UNDER_WIRE_NO_OVERRIDE
        !s.needsDecision && state.choice != TakeoffChoice.FLY_TO_FIRST -> null
        state.choice == TakeoffChoice.NONE -> "The drone isn't where this mission expects to take off. Choose in Open mission: fly to the first spot by hand, or override."
        state.choice == TakeoffChoice.FLY_TO_FIRST && !state.confirmed ->
            "Fly to ${if (startIndex == 0) "the mission's first spot" else "spot ${startIndex + 1}, where this run starts,"} by hand first (within ${Units.ft(SPOT_HORIZONTAL_M)} across and ${Units.ft(SPOT_VERTICAL_M)} up or down, held 2 s). Automated legs stay off until then."
        else -> null
    }

    /** One line for the run log when the pilot decides or option A is confirmed. */
    fun logLine(state: TakeoffState, s: TakeoffShift?): String = when (state.choice) {
        TakeoffChoice.NONE -> "Mission takeoff check: no choice yet."
        TakeoffChoice.OVERRIDE -> "Mission takeoff check overridden by the pilot (hold): heights used as planned. " + (s?.let { overrideWarning(it) } ?: "")
        TakeoffChoice.FLY_TO_FIRST -> if (state.confirmed)
            "Mission takeoff check: the drone reached spot 1 by hand. Heights moved ${if (state.offsetM >= 0) "up" else "down"} ${Units.ft(abs(state.offsetM))} to match the ground."
        else "Mission takeoff check: pilot chose to fly to spot 1 by hand first."
    }

    /** The mission with every height moved by [offsetM] (measured from where the drone really took off). */
    fun rebase(m: Mission, offsetM: Double): Mission =
        if (offsetM == 0.0) m else m.copy(route = m.route.map { it.copy(altM = it.altM + offsetM) })
}
