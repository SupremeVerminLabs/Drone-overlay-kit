package com.dronesurvey.core

/**
 * Flight facts for one drone, from DJI's published spec sheets. The camera's own figures are on [DroneModel].
 *
 * [usableMin] is the flying the app plans per battery, kept well short of DJI's [ratedMin] (still air, no reserve).
 * [windLimitMs] is the low end of DJI's wind resistance range. The two speed and tilt pairs (fastest mode, normal mode) feed
 * the wind-from-lean fit in [WindAloft]. [gimbalUpDeg] is how far up the gimbal can look with DJI's pitch range extension on.
 */
data class DroneSpec(
    val ratedMin: Int,
    val usableMin: Double,
    val windLimitMs: Double,
    val lowTempC: Double,
    val gimbalUpDeg: Double,
    val fastMs: Double, val fastTiltDeg: Double,
    val normalMs: Double, val normalTiltDeg: Double,
    /** Has DJI's AirSense (ADS-B receiver) built in. */
    val airSense: Boolean,
)

object DroneSpecs {
    // Mini 2: 31 min, 10.7 m/s wind (Level 5), 0 to 40 C, tilt -90 to +20 extended, 16 m/s at 40 deg (S), 10 m/s at 25 deg (N).
    private val MINI_2 = DroneSpec(31, 18.0, 10.5, 0.0, 20.0, 16.0, 40.0, 10.0, 25.0, false)
    // Mavic Air 2: 34 min, 29-38 km/h wind, -10 to 40 C, +24 extended, 19 m/s at 35 deg (S), 12 m/s at 20 deg (N).
    private val AIR_2 = DroneSpec(34, 22.0, 8.0, -10.0, 24.0, 19.0, 35.0, 12.0, 20.0, true)
    // Air 2S: 31 min, 8.5-10.5 m/s wind, -10 to 40 C, -90 to +24 extended, 19 m/s at 35 deg (S), 15 m/s at 25 deg (N).
    private val AIR_2S = DroneSpec(31, 20.0, 8.5, -10.0, 24.0, 19.0, 35.0, 15.0, 25.0, true)
    // Mini SE: 30 min, 8.5-10.5 m/s wind, 0 to 40 C, -90 to +20 extended, 13 m/s at 30 deg (S), 8 m/s at 20 deg (P).
    private val MINI_SE = DroneSpec(30, 17.0, 8.5, 0.0, 20.0, 13.0, 30.0, 8.0, 20.0, false)
    // Mavic 2 Pro and Zoom: 31 min, 29-38 km/h wind, -10 to 40 C, -90 to +30, 72 km/h at 35 deg (S), 25 deg in P.
    // shortcut: DJI's sheet gives no P-mode top speed; 50 km/h (14 m/s) is the usual Mavic 2 figure. Check with FLIGHT_TESTS W rows.
    private val MAVIC_2 = DroneSpec(31, 20.0, 8.0, -10.0, 30.0, 20.0, 35.0, 14.0, 25.0, false)
    // Phantom 4 Pro V2.0: 30 min, 10 m/s wind, 0 to 40 C, -90 to +30, 72 km/h at 42 deg (S), 50 km/h at 25 deg (P). No AirSense.
    private val PHANTOM_4_PRO_V2 = DroneSpec(30, 19.0, 10.0, 0.0, 30.0, 20.0, 42.0, 14.0, 25.0, false)

    /** This drone's facts; the demo drone flies like a Mavic Air 2, the owner's drone (Vermin, Dec 31). Null for a drone the app doesn't know. */
    fun of(model: DroneModel): DroneSpec? = when (model) {
        DroneModel.MINI_2 -> MINI_2
        DroneModel.MAVIC_AIR_2, DroneModel.DEMO -> AIR_2
        DroneModel.AIR_2S -> AIR_2S
        DroneModel.MINI_SE -> MINI_SE
        DroneModel.MAVIC_2_PRO, DroneModel.MAVIC_2_ZOOM -> MAVIC_2
        DroneModel.PHANTOM_4_PRO_V2 -> PHANTOM_4_PRO_V2
        DroneModel.OTHER -> null
    }

    /** The limits a plan for [model] follows, in one line (the mission builder's drone picker); null for a drone the app doesn't know. */
    fun limits(model: DroneModel): String? {
        val s = of(model) ?: return null
        val top = AutoSpeed.maxMs(model)
        val sensors = AutoSpeed.sensorStopMs(model)?.let { "Front sensors can stop in time up to ${Units.mph(it)}." } ?: "No front sensors."
        return "Flies by itself at up to ${Units.mph(top)} (${if (top < s.fastMs) "DJI's 15 m/s stick limit" else "Sport mode"}), ${Units.mph(s.normalMs)} in Normal mode. " +
            "$sensors Wind limit ${Units.mph(s.windLimitMs)}. DJI rates ${s.ratedMin} min per battery; the app plans on ${s.usableMin.toInt()}."
    }
}
