package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * One aircraft near our drone, from whichever source heard it, ready for the map and the live video. [key] is "plane:<hex>"
 * or "rid:<sender>"; [heightAboveHomeM] is measured from our take-off ground like the other AR pins.
 */
data class AirContact(
    val key: String, val drone: Boolean, val name: String, val pos: LatLon, val distanceM: Double,
    val heightAboveHomeM: Double, val heightKnown: Boolean, val detail: String, val colorHex: String,
)

/**
 * Planes (online ADS-B feed, the drone's AirSense) and other drones (Remote ID heard by the phone) merged into one list, so one
 * aircraft is drawn once. Drawing only: nothing here is sent to the drone, and DJI's own warnings are unchanged.
 */
object AirTraffic {
    const val PIN_PREFIX = "traffic:"
    const val DANGER = "#FF4D4D"
    const val CAUTION = "#FFB020"
    const val CALM = "#7FD4FF"
    private val DIRECTIONS = listOf("NORTH", "NORTH_EAST", "EAST", "SOUTH_EAST", "SOUTH", "SOUTH_WEST", "WEST", "NORTH_WEST")

    fun isTrafficPin(p: ArPin) = p.id.startsWith(PIN_PREFIX)
    fun isDronePin(p: ArPin) = p.id.startsWith(PIN_PREFIX + "rid:")

    /**
     * The online planes plus any AirSense plane the feed doesn't have (matched on its ICAO code), placed from AirSense's rough
     * direction and distance from the drone. AirSense reports older than 10 s are left out, as for its warning.
     * shortcut: AirSense's direction is read as a compass point from the drone; FLIGHT_TESTS AT3 checks it on a real Air 2.
     */
    fun planes(online: List<Plane>, airSense: AirSense?, drone: LatLon?, nowMs: Long): List<Plane> {
        val a = airSense?.takeIf { nowMs - it.atMs in 0..10_000 } ?: return online
        val known = online.map { it.hex.lowercase() }.toSet()
        val here = drone?.takeIf { it.valid } ?: return online
        val extra = a.planes.mapIndexedNotNull { i, p ->
            if (p.code != null && p.code.lowercase() in known) return@mapIndexedNotNull null
            val dir = DIRECTIONS.indexOf(p.direction).takeIf { it >= 0 } ?: return@mapIndexedNotNull null
            val d = p.distanceM?.toDouble() ?: return@mapIndexedNotNull null
            Plane(p.code?.lowercase() ?: "airsense-$i", null, Geo.destination(here, dir * 45.0, d), null, false, null,
                p.headingDeg?.toDouble(), 0.0, approx = true)
        }
        return online + extra
    }

    /**
     * Remote ID heard twice (Bluetooth and Wi-Fi give different senders) is one drone when it sends the same ID: the newest
     * report that has a position, heard as recently as any of them.
     */
    fun drones(heard: List<RidDrone>): List<RidDrone> = heard.groupBy { it.id ?: ("key:" + it.key) }.values.map { g ->
        (g.filter { it.pos != null }.maxByOrNull { it.lastMs } ?: g.maxBy { it.lastMs }).copy(lastMs = g.maxOf { it.lastMs })
    }

    /**
     * Everything with a position round [own], closest first. [homeGroundM]: our take-off ground above sea level, when known
     * (without it a plane's height against ours is unknown and its pin sits level with the drone, marked so).
     */
    fun contacts(planes: List<Plane>, airSense: AirSense?, heard: List<RidDrone>, own: LatLon, ownHeightM: Double?, homeGroundM: Double?, nowMs: Long): List<AirContact> {
        val droneAltFt = homeGroundM?.let { (it + (ownHeightM ?: 0.0)) * 3.28084 }
        val levels = airSense?.takeIf { nowMs - it.atMs in 0..10_000 }?.planes.orEmpty().filter { it.code != null && it.level != null }
            .associate { it.code!!.lowercase() to it.level!! }
        val flat = ownHeightM ?: 0.0
        val pl = Traffic.near(planes, own, droneAltFt).map { n ->
            val p = n.plane
            val level = levels[p.hex.lowercase()]
            val low = n.aboveDroneFt == null || n.aboveDroneFt < Traffic.LOW_FT
            val color = when {
                level != null && level >= 3 -> DANGER
                level != null && level >= 1 -> CAUTION
                p.approx -> CAUTION   // AirSense only reports planes it thinks matter
                low && n.distanceM <= Traffic.DANGER_M -> DANGER
                low && n.distanceM <= Traffic.CAUTION_M -> CAUTION
                else -> CALM
            }
            val h = if (p.altFt != null && homeGroundM != null) p.altFt * 0.3048 - homeGroundM else null
            val height = n.aboveDroneFt?.let { signedFt(it.toDouble()) } ?: if (p.approx) "height unknown" else "height against yours unknown"
            AirContact("plane:" + p.hex, false, "✈ " + (p.callsign ?: if (p.approx) "AirSense plane" else "Plane"), p.pos, n.distanceM, h ?: flat, h != null,
                listOfNotNull(height, "heading this way".takeIf { n.closing }, "rough place".takeIf { p.approx }).joinToString(" · "), color)
        }
        val dr = RemoteId.near(drones(heard), own, nowMs).filter { !it.ours && it.drone.pos != null && it.distanceM != null }.map { n ->
            val d = n.drone
            val h = if (d.altM != null && homeGroundM != null) d.altM - homeGroundM else d.heightM
            val toUs = Geo.bearingDeg(d.pos!!, own)
            val closing = d.trackDeg != null && (d.speedMs ?: 0.0) > 1.0 && abs(Geo.norm180(d.trackDeg - toUs)) < 60
            val height = if (d.heightM != null && ownHeightM != null) signedFt((d.heightM - ownHeightM) * 3.28084) else d.heightM?.let { Units.ft(it) + " up" } ?: "height unknown"
            AirContact("rid:" + d.key, true, RemoteId.kind(d.uaType).replaceFirstChar { it.uppercase() } + (d.id?.let { " " + it.take(14) } ?: ""),
                d.pos, n.distanceM!!, h ?: flat, h != null,
                listOfNotNull(height, "heading this way".takeIf { closing }, "Remote ID").joinToString(" · "),
                when { n.distanceM <= RemoteId.DANGER_M -> DANGER; n.distanceM <= RemoteId.CAUTION_M -> CAUTION; else -> CALM })
        }
        return (pl + dr).sortedBy { it.distanceM }
    }

    fun pins(contacts: List<AirContact>): List<ArPin> =
        contacts.map { ArPin(PIN_PREFIX + it.key, it.name, it.pos, it.heightAboveHomeM, it.heightKnown, it.colorHex, it.detail) }

    /** Feet against our drone, "about your height" within 30 ft. */
    private fun signedFt(ft: Double): String = when {
        abs(ft) < 30 -> "about your height"
        ft > 0 -> "%.0f ft above".format(java.util.Locale.US, ft)
        else -> "%.0f ft below".format(java.util.Locale.US, -ft)
    }

    /**
     * Demo mode: a pretend small plane circling 1.2 km round a spot about 3 km east-north-east of [home] (in front of the demo
     * drone, which faces east), 1,500 ft above the home ground
     * when that is known. It is drawn on the map and video only, never warned about, so demo screens stay as they are.
     */
    fun demoPlane(home: LatLon, homeGroundM: Double?, nowMs: Long): Plane {
        val a = (nowMs % 180_000) / 180_000.0 * 2 * Math.PI
        val mid = Geo.fromEastNorth(home, 3_000.0, 1_000.0)
        val pos = Geo.fromEastNorth(mid, 1_200 * cos(a), 1_200 * sin(a))
        val track = Geo.norm360(Math.toDegrees(kotlin.math.atan2(-sin(a), cos(a))))
        return Plane("demo01", "DEMO1", pos, homeGroundM?.let { (it * 3.28084 + 1_500).toInt() }, false, 95.0, track, 0.0)
    }
}
