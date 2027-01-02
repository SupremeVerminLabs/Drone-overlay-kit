package com.dronesurvey.core

/**
 * Every optional overlay, one switch for each place it is drawn ([map]: the survey map, else the camera picture). Drawing only:
 * none of these starts or stops a receiver, a feed or a warning. Power lines, the mission's route, warnings and close aircraft
 * are not in the list, so nothing here can hide them.
 */
enum class OverlaySwitch(val map: Boolean) {
    CAM_PINS(false), CAM_AIRPORTS(false), CAM_ZONES(false), CAM_PLANES(false), CAM_DRONES(false),
    MAP_PINS(true), MAP_AIRPORTS(true), MAP_ZONES(true), MAP_TFRS(true), MAP_PLANES(true), MAP_DRONES(true), MAP_WEAK_LINK(true), MAP_TRACK(true), MAP_FOOTPRINT(true);

    companion object { fun of(name: String): OverlaySwitch? = entries.firstOrNull { it.name == name } }
}

/** The overlays that are on, and while decluttered the ones that were on [before]. */
data class OverlaySet(val on: Set<OverlaySwitch>, val before: Set<OverlaySwitch>? = null) {
    val decluttered: Boolean get() = before != null
    fun toggle(s: OverlaySwitch) = copy(on = if (s in on) on - s else on + s)

    /** Hides all of them, in both views. A second press keeps the set the first one remembered. */
    fun declutter(): OverlaySet = if (decluttered || on.isEmpty()) this else OverlaySet(emptySet(), on)

    /** Exactly the set from before Declutter, whatever was switched meanwhile. */
    fun restore(): OverlaySet = before?.let { OverlaySet(it) } ?: this
}

/** Which pins get a label: near the reticle at most [NEAR_LABELS], the rest there are counted together and drawn as marks only. */
object ArDeclutter {
    const val NEAR_LABELS = 2
    /** How far from the middle counts as near, in picture heights. */
    const val NEAR = 0.28

    class Plan(val labelled: List<PlacedPin>, val clustered: List<PlacedPin>) {
        /** "+3 more here, 1 close"; null when nothing was left out. */
        val note: String? get() = clustered.size.takeIf { it > 0 }?.let { n ->
            val close = clustered.count { it.pin.urgency == Urgency.DANGER }
            "+$n more here" + if (close > 0) ", $close close" else ""
        }
    }

    /** The most urgent first, then the pilot's pick, then the nearest. */
    fun order(pins: List<PlacedPin>, picked: LatLon?): List<PlacedPin> = pins.sortedWith(
        compareByDescending<PlacedPin> { it.pin.urgency }
            .thenByDescending { picked != null && Geo.distanceM(picked, it.pin.position) < 1.0 }
            .thenBy { it.screen.distanceM })

    /** [inView]: the pins in the picture; [aspect]: its width over its height. */
    fun plan(inView: List<PlacedPin>, picked: LatLon?, aspect: Double): Plan {
        var near = 0
        val (yes, no) = order(inView, picked).partition {
            kotlin.math.hypot((it.screen.x - 0.5) * aspect, it.screen.y - 0.5) > NEAR || ++near <= NEAR_LABELS
        }
        return Plan(yes, no)
    }
}
