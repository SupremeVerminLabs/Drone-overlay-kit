package com.dronesurvey.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** What an aircraft is, only as far as its own report says. */
enum class ContactKind(val label: String) { PLANE("Plane"), HELICOPTER("Helicopter"), DRONE("Drone"), UNKNOWN("Aircraft") }

enum class Urgency { CALM, CAUTION, DANGER }

/**
 * One aircraft near our drone, from whichever source heard it, ready for the map and the live video. [key] is "plane:<hex>"
 * or "rid:<sender>"; [heightAboveHomeM] is measured from our take-off ground like the other AR pins, and is only real when
 * [heightKnown] (else the mark sits level with our drone, or at the other drone's own reading).
 */
data class AirContact(
    val key: String, val drone: Boolean, val name: String,
    /** Null when only the direction is known ([bearingDeg] from [seenFrom]); then there is no distance either. */
    val pos: LatLon?, val distanceM: Double?,
    val heightAboveHomeM: Double, val heightKnown: Boolean, val detail: String, val colorHex: String,
    val kind: ContactKind, val source: String,
    /** How old its position is; null when that isn't known. */
    val ageMs: Long?,
    val heightRef: HeightRef, val bearingDeg: Double, val seenFrom: LatLon,
) {
    val bearingOnly: Boolean get() = pos == null
    val stale: Boolean get() = ageMs == null || ageMs > AirTraffic.FRESH_MS
    val opacity: Float get() = AirTraffic.opacity(ageMs, drone)
    val urgency: Urgency get() = when (colorHex) { AirTraffic.DANGER -> Urgency.DANGER; AirTraffic.CAUTION -> Urgency.CAUTION; else -> Urgency.CALM }
}

/**
 * Planes (online ADS-B feed, the drone's AirSense) and other drones (Remote ID heard by the phone) merged into one list, so one
 * aircraft is drawn once. Drawing only: nothing here is sent to the drone, and DJI's own warnings are unchanged.
 * Reports are only ever joined by an ID both sides send (ICAO code, Remote ID serial), never because they are close together;
 * what the camera spots ([Spotting]) is never joined to a report at all.
 */
object AirTraffic {
    const val PIN_PREFIX = "traffic:"
    const val DANGER = "#FF4D4D"
    const val CAUTION = "#FFB020"
    const val CALM = "#7FD4FF"
    /** A mark is solid this long, then fades; past its limit it is no longer drawn at a place. */
    const val FRESH_MS = 20_000L
    const val PLANE_GONE_MS = 45_000L
    /** How far along its bearing a direction-only mark is put for drawing; never shown as a distance. */
    private const val DIRECTION_ONLY_M = 3_000.0
    private val DIRECTIONS = listOf("NORTH", "NORTH_EAST", "EAST", "SOUTH_EAST", "SOUTH", "SOUTH_WEST", "WEST", "NORTH_WEST")

    fun isTrafficPin(p: ArPin) = p.id.startsWith(PIN_PREFIX)
    fun isDronePin(p: ArPin) = p.id.startsWith(PIN_PREFIX + "rid:")

    /** 1 while fresh, fading to 0.3 at its limit, 0 after it. An unknown age is never drawn as fresh. */
    fun opacity(ageMs: Long?, drone: Boolean): Float {
        val gone = if (drone) RemoteId.KEEP_MS else PLANE_GONE_MS
        return when {
            ageMs == null -> 0.6f
            ageMs <= FRESH_MS -> 1f
            ageMs > gone -> 0f
            else -> 1f - 0.7f * (ageMs - FRESH_MS) / (gone - FRESH_MS)
        }
    }

    /** ADS-B's emitter category: A1 to A6 are aeroplanes by size, A7 is rotorcraft, B6 unmanned. Anything else isn't guessed at. */
    fun kind(p: Plane): ContactKind = when (p.category) {
        "A1", "A2", "A3", "A4", "A5", "A6" -> ContactKind.PLANE
        "A7" -> ContactKind.HELICOPTER
        "B6" -> ContactKind.DRONE
        else -> ContactKind.UNKNOWN
    }

    /** Remote ID is only sent by unmanned aircraft; balloons and airships say so and aren't drawn as a drone. */
    fun kind(d: RidDrone): ContactKind = if (d.uaType in 8..10) ContactKind.UNKNOWN else ContactKind.DRONE

    /** How old a report is, in words. */
    fun ageText(ageMs: Long?): String = ageMs?.let { "${it / 1000} s old" } ?: "age unknown"

    /** What the display switches leave: a close aircraft is a hazard, so it stays whatever they say. */
    fun drawn(contacts: List<AirContact>, planes: Boolean, drones: Boolean): List<AirContact> =
        contacts.filter { it.urgency == Urgency.DANGER || if (it.drone) drones else planes }

    private fun age(atMs: Long?, nowMs: Long): Long? = atMs?.let { nowMs - it }?.takeIf { it >= 0 }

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
                p.headingDeg?.toDouble(), 0.0, approx = true, heightRef = HeightRef.NONE, atMs = a.atMs)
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
     * Everything heard round [own]: the most urgent first, then the closest. [homeGroundM]: our take-off ground above sea level,
     * when known (without it a plane's height against ours is unknown and its pin sits level with the drone, marked so). An
     * AirSense plane with a direction but no distance comes back with no position.
     */
    fun contacts(planes: List<Plane>, airSense: AirSense?, heard: List<RidDrone>, own: LatLon, ownHeightM: Double?, homeGroundM: Double?, nowMs: Long): List<AirContact> {
        val droneAltFt = homeGroundM?.let { (it + (ownHeightM ?: 0.0)) * 3.28084 }
        val sensed = airSense?.takeIf { nowMs - it.atMs in 0..10_000 }
        val levels = sensed?.planes.orEmpty().filter { it.code != null && it.level != null }.associate { it.code!!.lowercase() to it.level!! }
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
            // only a GPS height can be set against ours
            val h = if (p.altFt != null && homeGroundM != null && p.heightRef == HeightRef.GPS) p.altFt * 0.3048 - homeGroundM else null
            val height = when {
                h != null && n.aboveDroneFt != null -> signedFt(n.aboveDroneFt.toDouble())
                p.altFt == null -> "height unknown"
                p.heightRef == HeightRef.CONFLICT -> "its height reports disagree"
                p.heightRef == HeightRef.PRESSURE -> "pressure height ${p.altFt} ft"
                else -> "height against yours unknown"
            }
            val kind = kind(p); val source = if (p.approx) "AirSense" else "ADS-B"; val age = age(p.atMs, nowMs)
            AirContact("plane:" + p.hex, false, listOfNotNull(kind.label, p.callsign).joinToString(" "), p.pos, n.distanceM, h ?: flat, h != null,
                listOfNotNull(height, "heading this way".takeIf { n.closing }, "rough place".takeIf { p.approx }, "$source, ${ageText(age)}").joinToString(" · "), color,
                kind, source, age, if (p.altFt == null) HeightRef.NONE else p.heightRef, n.bearingDeg, own)
        }
        val known = planes.map { it.hex.lowercase() }.toSet()
        val directionOnly = sensed?.planes.orEmpty().mapIndexedNotNull { i, p ->
            val dir = DIRECTIONS.indexOf(p.direction)
            if (dir < 0 || p.distanceM != null || p.code?.lowercase() in known) return@mapIndexedNotNull null
            val age = age(sensed!!.atMs, nowMs)
            AirContact("plane:" + (p.code?.lowercase() ?: "airsense-$i"), false, ContactKind.UNKNOWN.label, null, null, flat, false,
                "direction only · height unknown · AirSense, ${ageText(age)}", if ((p.level ?: 0) >= 3) DANGER else CAUTION,
                ContactKind.UNKNOWN, "AirSense", age, HeightRef.NONE, dir * 45.0, own)
        }
        val dr = RemoteId.near(drones(heard), own, nowMs).filter { !it.ours && it.drone.pos != null && it.distanceM != null }.map { n ->
            val d = n.drone
            val h = if (d.altM != null && homeGroundM != null && d.altRef == HeightRef.GPS) d.altM - homeGroundM else null
            val toUs = Geo.bearingDeg(d.pos!!, own)
            val closing = d.trackDeg != null && (d.speedMs ?: 0.0) > 1.0 && abs(Geo.norm180(d.trackDeg - toUs)) < 60
            val height = when {
                h != null && ownHeightM != null -> signedFt((h - ownHeightM) * 3.28084)
                // from its own take-off (or the ground under it), which isn't ours
                d.heightM != null -> "${Units.ft(d.heightM)} up by its own reading"
                d.altM != null && d.altRef == HeightRef.CONFLICT -> "its height reports disagree"
                d.altM != null -> "height against yours unknown"
                else -> "height unknown"
            }
            val age = age(d.posMs ?: d.lastMs, nowMs)
            AirContact("rid:" + d.key, true, RemoteId.kind(d.uaType).replaceFirstChar { it.uppercase() } + (d.id?.let { " " + it.take(14) } ?: ""),
                d.pos, n.distanceM!!, h ?: d.heightM ?: flat, h != null,
                listOfNotNull(height, "heading this way".takeIf { closing }, "Remote ID, ${ageText(age)}").joinToString(" · "),
                when { n.distanceM <= RemoteId.DANGER_M -> DANGER; n.distanceM <= RemoteId.CAUTION_M -> CAUTION; else -> CALM },
                kind(d), "Remote ID", age, if (h != null) HeightRef.GPS else if (d.heightM != null) HeightRef.TAKEOFF else if (d.altM != null) d.altRef else HeightRef.NONE,
                n.bearingDeg ?: 0.0, own)
        }
        return (pl + directionOnly + dr).sortedWith(compareByDescending<AirContact> { it.urgency }.thenBy { it.distanceM ?: Double.MAX_VALUE })
    }

    /** One pin for each contact still fresh enough to have a place. */
    fun pins(contacts: List<AirContact>): List<ArPin> = contacts.filter { it.opacity > 0f }.map {
        ArPin(PIN_PREFIX + it.key, it.name, it.pos ?: Geo.destination(it.seenFrom, it.bearingDeg, DIRECTION_ONLY_M), it.heightAboveHomeM, it.heightKnown, it.colorHex,
            it.detail, it.kind, it.opacity, it.urgency, rangeKnown = !it.bearingOnly)
    }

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
        return Plane("demo01", "DEMO1", pos, homeGroundM?.let { (it * 3.28084 + 1_500).toInt() }, false, 95.0, track, 0.0, category = "A1", atMs = nowMs)
    }
}
