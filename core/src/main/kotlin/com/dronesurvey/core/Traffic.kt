package com.dronesurvey.core

import java.util.Locale

/**
 * What a reported height is measured from. Only [GPS] can be set against our own height (through the home ground's height above
 * sea level): a pressure height is out by about 1,000 ft per inch of weather, and [TAKEOFF] is from the other drone's own start.
 */
enum class HeightRef { GPS, PRESSURE, TAKEOFF, /** Its GPS and pressure heights are further apart than weather explains. */ CONFLICT, NONE }

/** One manned aircraft from an online ADS-B feed. [altFt]: GPS height when sent (within ~100 ft of sea level height), else pressure height; [ageSec]: how old its position is. */
data class Plane(
    val hex: String, val callsign: String?, val pos: LatLon, val altFt: Int?, val onGround: Boolean,
    val speedKt: Double?, val trackDeg: Double?, val ageSec: Double,
    /** True for a plane placed only from AirSense's rough direction and distance (no position of its own). */
    val approx: Boolean = false,
    /** The feed's ADS-B emitter category ("A1", "A7"), null when the aircraft doesn't send one. */
    val category: String? = null,
    /** What [altFt] is measured from. */
    val heightRef: HeightRef = HeightRef.GPS,
    /** When this position was true, wall-clock ms; null when that isn't known. */
    val atMs: Long? = null,
)

/** A plane seen from the drone: how far, which way, how high above the drone, and whether it is heading closer. */
data class PlaneNear(val plane: Plane, val distanceM: Double, val bearingDeg: Double, val aboveDroneFt: Int?, val closing: Boolean)

/** DJI AirSense (ADS-B receiver in the Mavic Air 2), as the SDK reports it. [level] 0..4, null when DJI says unknown. */
data class AirSensePlane(val code: String?, val level: Int?, val direction: String?, val distanceM: Int?, val headingDeg: Float?)
data class AirSense(val level: Int?, val planes: List<AirSensePlane>, val atMs: Long)

/**
 * Manned aircraft near the drone, for warnings only (the pilot gives way; nothing is sent to the drone).
 * Online: adsb.lol's free, keyless feed (ODbL; 500 lookups a day per address, so it is asked every 15 s in flight only).
 * Only the place is sent. Planes without ADS-B, or out of the feed's receivers' range low down, are missing, so "none seen"
 * is never "clear".
 */
object Traffic {
    const val RADIUS_NM = 10
    const val POLL_MS = 15_000L
    /** An answer older than this is unknown: a plane at 120 kt covers about a mile in 30 s. */
    const val MAX_AGE_MS = 45_000L
    const val MAX_MOVE_M = 1_000.0
    /** A plane's own position older than this is left out. */
    const val MAX_POSITION_AGE_SEC = 30.0
    const val DANGER_M = 2_000.0
    const val CAUTION_M = 8_047.0   // 5 miles
    /** Planes this far above the drone are left out of warnings (still listed). */
    const val LOW_FT = 2_500
    const val ATTRIBUTION = "Plane positions from adsb.lol (ODbL)"

    fun url(p: LatLon): String = String.format(Locale.ROOT, "https://api.adsb.lol/v2/point/%.4f/%.4f/%d", p.lat, p.lon, RADIUS_NM)

    /** Null when it isn't a feed answer (so a refusal page is never read as "no planes"). */
    fun parse(body: String): List<Plane>? = runCatching {
        val ac = (MiniJson.parse(body) as Map<*, *>)["ac"] as List<*>
        ac.mapNotNull { e ->
            val m = e as? Map<*, *> ?: return@mapNotNull null
            val lat = (m["lat"] as? Number)?.toDouble() ?: return@mapNotNull null
            val lon = (m["lon"] as? Number)?.toDouble() ?: return@mapNotNull null
            val baro = m["alt_baro"]
            val geomFt = (m["alt_geom"] as? Number)?.toInt(); val baroFt = (baro as? Number)?.toInt()
            Plane(
                hex = (m["hex"] as? String) ?: "?",
                callsign = (m["flight"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: (m["r"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
                pos = LatLon(lat, lon),
                // GPS height first: pressure height is set to 29.92 inHg and reads ~1,000 ft off per inch of weather, which can hide a low plane
                altFt = geomFt ?: baroFt,
                onGround = baro == "ground",
                speedKt = (m["gs"] as? Number)?.toDouble(),
                trackDeg = (m["track"] as? Number)?.toDouble(),
                ageSec = ((m["seen_pos"] ?: m["seen"]) as? Number)?.toDouble() ?: 0.0,
                category = m["category"] as? String,
                heightRef = when {
                    geomFt == null && baroFt == null -> HeightRef.NONE
                    geomFt == null -> HeightRef.PRESSURE
                    baroFt != null && kotlin.math.abs(geomFt - baroFt) > maxOf(1_500, geomFt / 10) -> HeightRef.CONFLICT
                    else -> HeightRef.GPS
                },
            )
        }
    }.getOrNull()

    /** The feed's planes while its answer is current, each with the time its position was true (the answer's age counts too). */
    fun online(saved: Saved<List<Plane>>?, nowMs: Long): List<Plane> = saved?.takeIf { nowMs - it.fetchedMs in 0..MAX_AGE_MS }
        ?.let { s -> s.value.map { it.copy(atMs = s.fetchedMs - (it.ageSec * 1000).toLong()) } }.orEmpty()

    /**
     * Planes in the air round [drone], closest first. [droneAltFt]: the drone's height above sea level (home ground plus
     * height), null when unknown, and then every plane counts as low.
     */
    fun near(planes: List<Plane>, drone: LatLon, droneAltFt: Double?): List<PlaneNear> = planes
        .filter { !it.onGround && it.ageSec <= MAX_POSITION_AGE_SEC }
        .map { p ->
            val d = Geo.distanceM(drone, p.pos)
            val toDrone = Geo.bearingDeg(p.pos, drone)
            // heading within 60 degrees of straight at the drone, and moving
            val closing = p.trackDeg != null && (p.speedKt ?: 0.0) > 20 && kotlin.math.abs(Geo.norm180(p.trackDeg - toDrone)) < 60
            PlaneNear(p, d, Geo.bearingDeg(drone, p.pos), if (p.altFt != null && droneAltFt != null) (p.altFt - droneAltFt).toInt() else null, closing)
        }
        .sortedBy { it.distanceM }

    private fun low(n: PlaneNear) = n.aboveDroneFt == null || n.aboveDroneFt < LOW_FT

    fun describe(n: PlaneNear): String {
        val who = n.plane.callsign ?: "A plane"
        val height = when {
            n.aboveDroneFt != null -> if (n.aboveDroneFt >= 0) "${n.aboveDroneFt} ft above the drone" else "${-n.aboveDroneFt} ft below the drone"
            n.plane.altFt != null -> "${n.plane.altFt} ft above sea level"
            else -> "height unknown"
        }
        return "$who ${Units.distance(n.distanceM)} ${compass(n.bearingDeg)}, $height" + if (n.closing) ", heading this way" else ""
    }

    fun compass(deg: Double): String = listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[((Geo.norm360(deg) + 22.5) / 45).toInt() % 8]

    /**
     * From a current answer only: a low plane within 2 km is danger, within 5 NM caution. While [checking] (a real drone flying,
     * when the app asks the feed), a missing or old answer is a caution too, so a refused or lost feed never looks like "no planes".
     */
    fun warning(saved: Saved<List<Plane>>?, drone: LatLon?, droneAltFt: Double?, nowMs: Long, checking: Boolean = false): Warning? {
        val p = drone?.takeIf { it.valid } ?: return null
        if (saved == null || !saved.current(p, nowMs, MAX_AGE_MS, MAX_MOVE_M)) {
            if (!checking) return null
            val last = saved?.let { " (last answer ${it.ageText(p, nowMs, MAX_MOVE_M)})" } ?: ""
            return Warning("traffic", Severity.CAUTION, "Plane check unknown$last. Keep looking and listening.", setOf("plane:unknown"))
        }
        val n = near(saved.value, p, droneAltFt).firstOrNull { low(it) && it.distanceM <= CAUTION_M } ?: return null
        val marks = setOf("plane:" + n.plane.hex)
        return if (n.distanceM <= DANGER_M) Warning("traffic", Severity.DANGER, "${describe(n)}. Give way: go lower and keep clear.", marks)
        else Warning("traffic", Severity.CAUTION, "${describe(n)}. Watch and listen for it.", marks)
    }

    /** The first line is the short answer; the rest list the planes. */
    fun lines(saved: Saved<List<Plane>>?, here: LatLon?, droneAltFt: Double?, nowMs: Long): List<String> {
        if (saved == null) return listOf("Unknown. Not checked yet.")
        if (here == null) return listOf("Unknown. No position yet.")
        if (!saved.current(here, nowMs, MAX_AGE_MS, MAX_MOVE_M))
            return listOf("Unknown now. The last check is old or for another place (checked ${saved.ageText(here, nowMs, MAX_MOVE_M)}).")
        val all = near(saved.value, here, droneAltFt)
        val close = all.filter { low(it) && it.distanceM <= CAUTION_M }
        val first = when {
            close.any { it.distanceM <= DANGER_M } -> "A low plane is close."
            close.isNotEmpty() -> "${close.size} low ${if (close.size == 1) "plane" else "planes"} within 5 miles."
            else -> "No low planes seen within 5 miles."
        }
        return listOf(first) + all.take(6).map(::describe) +
            "Planes without ADS-B (many small planes, some helicopters) don't show here. Keep looking and listening."
    }

    /** AirSense, while its last report is under 10 s old: DJI's level 3-4 is danger, 1-2 caution, 0 nothing. */
    fun airSenseWarning(a: AirSense?, nowMs: Long): Warning? {
        if (a == null || nowMs - a.atMs !in 0..10_000) return null
        val worst = a.planes.filter { it.level != null }.maxByOrNull { it.level!! }
        val level = maxOf(a.level ?: 0, worst?.level ?: 0)
        if (level <= 0) return null
        val where = worst?.let { w -> listOfNotNull(w.distanceM?.let { Units.distance(it.toDouble()) }, w.direction?.lowercase()?.replace('_', '-')).joinToString(" ") }
            ?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""
        val marks = WarningAcks.steps("level", level)
        return if (level >= 3) Warning("airsense", Severity.DANGER, "AirSense: a plane is close$where, level $level of 4. Give way: go lower and keep clear.", marks)
        else Warning("airsense", Severity.CAUTION, "AirSense: a plane nearby$where, level $level of 4. Watch and listen for it.", marks)
    }
}
