package com.dronesurvey.core

/** One pin ready to draw over the video: where it is, how high, and what to call it. */
data class ArPin(val id: String, val name: String, val position: LatLon, val heightAboveHomeM: Double, val heightKnown: Boolean, val colorHex: String?,
                 /** A second label line (planes and drones: height against ours, heading this way); null for the usual one. */
                 val detail: String? = null,
                 /** Aircraft only: its mark, and how much it has faded with age (1 is fresh). */
                 val kind: ContactKind? = null, val opacity: Float = 1f,
                 val urgency: Urgency = Urgency.CALM,
                 /** False when only its direction is known: [position] is then just a point that way, and no distance is shown. */
                 val rangeKnown: Boolean = true)

/** A pin placed on the live picture. */
data class PlacedPin(val pin: ArPin, val screen: ScreenPoint)

object ArPins {
    const val HOME_ID = "home-point"

    /**
     * The home point as a green pin on the take-off ground (Matrice-style AR home point), while flying with a home point set.
     * It comes and goes with "AR on the video" like the other pins; drawing only.
     */
    fun homePin(t: Telemetry): ArPin? =
        t.home?.takeIf { it.valid && t.homeSet && t.flying }?.let { ArPin(HOME_ID, "Home", it, 0.0, true, "#33D17A") }

    /**
     * Height of a KML point above the takeoff ground, which is what the drone's own height is measured from.
     * [pinGroundM] and [homeGroundM] are ground heights above sea level (from USGS lidar) when known.
     * Second value: false when a missing ground height forced a guess (the pin is then drawn on the takeoff ground).
     */
    fun heightAboveHome(mode: AltitudeMode, coordAltM: Double?, pinGroundM: Double?, homeGroundM: Double?): Pair<Double, Boolean> {
        val ground = if (pinGroundM != null && homeGroundM != null) pinGroundM - homeGroundM else null
        return when (mode) {
            AltitudeMode.ABSOLUTE -> when {
                coordAltM != null && homeGroundM != null -> (coordAltM - homeGroundM) to true
                ground != null -> ground to true
                else -> 0.0 to false
            }
            AltitudeMode.RELATIVE_TO_GROUND -> (ground ?: 0.0) + (coordAltM ?: 0.0) to (ground != null)
            AltitudeMode.CLAMP_TO_GROUND -> (ground ?: 0.0) to (ground != null)
        }
    }

    /**
     * Pins on the picture, nearest last so near labels draw on top. Pins further than [maxRangeM] are left out, and so are pins
     * behind the camera. Pins just off the frame come back with inView = false (for edge arrows).
     */
    fun place(pose: CameraPose, fov: Fov, pins: List<ArPin>, maxRangeM: Double = 5000.0): List<PlacedPin> =
        pins.mapNotNull { p -> ArProjection.project(pose, fov, p.position, p.heightAboveHomeM)?.takeIf { it.distanceM <= maxRangeM }?.let { PlacedPin(p, it) } }
            .sortedByDescending { it.screen.distanceM }

    /** How many of [pins] are behind the camera, where no mark or edge arrow can show them. */
    fun behind(pose: CameraPose, fov: Fov, pins: List<ArPin>): Int = pins.count { ArProjection.project(pose, fov, it.position, it.heightAboveHomeM) == null }

    /** Every placemark becomes one pin at its anchor point. */
    fun fromDocument(docId: String, doc: KmlDocument, ground: (LatLon) -> Double?, homeGroundM: Double?): List<ArPin> =
        doc.placemarks.mapIndexedNotNull { i, pm ->
            val a = pm.anchor ?: return@mapIndexedNotNull null
            val (h, known) = heightAboveHome(pm.altitudeMode, a.altM, ground(a.latLon), homeGroundM)
            ArPin("$docId#$i", pm.name, a.latLon, h, known, pm.colorHex)
        }
}
