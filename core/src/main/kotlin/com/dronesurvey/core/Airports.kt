package com.dronesurvey.core

/** What kind of place an airport reference is. [rangeM]: how far away it is still shown. */
enum class AirportKind(val code: Char, val label: String, val rangeM: Double) {
    LARGE('L', "Large airport", 40_000.0),
    MEDIUM('M', "Medium airport", 30_000.0),
    SMALL('S', "Small airport", 15_000.0),
    SEAPLANE('W', "Seaplane base", 10_000.0),
    HELIPORT('H', "Heliport", 5_000.0);

    companion object { fun of(c: Char): AirportKind? = entries.firstOrNull { it.code == c } }
}

/**
 * One airport reference point from the bundled list. A point only: it says where the airport is, nothing about what may be
 * flown near it. DJI's own fly zones (the zone layers) are what the drone actually enforces.
 */
data class Airport(val ident: String, val name: String, val kind: AirportKind, val position: LatLon, val elevationM: Double?, val country: String) {
    val id: String get() = "apt:$ident:${kind.code}"
}

/**
 * The bundled list, with where it came from and when it was made. [airports] may be only the part of the list round one
 * place (see [Airports.parse] with a region); [total] counts every usable line in the file.
 */
data class AirportDataset(val source: String, val date: String, val airports: List<Airport>, val total: Int = airports.size) {
    val empty: Boolean get() = airports.isEmpty()
}

/** An airport near the drone, with its distance and compass bearing from the drone (or the phone when no drone is linked). */
data class NearbyAirport(val airport: Airport, val distanceM: Double, val bearingDeg: Double)

object Airports {
    private const val FT = 0.3048
    const val AR_COLOR = "#81CDFF"
    const val ID_PREFIX = "apt:"

    /**
     * Reads the bundled tab-separated list (see tools/airports/build_airports.py). Bad lines are skipped. With [near] and
     * [radiusM], only airports in a box that size round [near] are kept, so the phone never holds the whole world list.
     */
    fun parse(lines: Sequence<String>, near: LatLon? = null, radiusM: Double = 0.0): AirportDataset {
        var source = ""; var date = ""
        var total = 0
        val box = near?.takeIf { it.valid && radiusM > 0 }
        val dLat = radiusM / 111_000.0
        val dLon = box?.let { radiusM / (111_000.0 * kotlin.math.cos(Geo.rad(it.lat)).coerceAtLeast(0.01)) } ?: 0.0
        val out = ArrayList<Airport>(if (box == null) 80_000 else 512)
        for (line in lines) {
            if (line.startsWith("#source=")) { source = line.removePrefix("#source="); continue }
            if (line.startsWith("#date=")) { date = line.removePrefix("#date="); continue }
            if (line.isBlank() || line.startsWith("#")) continue
            val f = line.split('\t')
            if (f.size < 7) continue
            val kind = f[1].firstOrNull()?.let { AirportKind.of(it) } ?: continue
            val lat = f[2].toDoubleOrNull() ?: continue
            val lon = f[3].toDoubleOrNull() ?: continue
            val pos = LatLon(lat, lon)
            if (!pos.valid) continue
            total++
            if (box != null && (kotlin.math.abs(lat - box.lat) > dLat || kotlin.math.abs(Geo.norm180(lon - box.lon)) > dLon)) continue
            out += Airport(f[0], f[6], kind, pos, f[4].toDoubleOrNull()?.times(FT), f[5])
        }
        return AirportDataset(source, date, out, total)
    }

    /**
     * Airports round [origin], nearest first, each kind out to its own range ([AirportKind.rangeM]), at most [limit].
     * A quick latitude/longitude box goes first so the whole world list is cheap to search.
     */
    fun nearby(all: List<Airport>, origin: LatLon, limit: Int = 40): List<NearbyAirport> {
        if (!origin.valid) return emptyList()
        val maxRange = AirportKind.entries.maxOf { it.rangeM }
        val dLat = maxRange / 111_000.0
        val cosLat = kotlin.math.cos(Geo.rad(origin.lat)).coerceAtLeast(0.01)
        val dLon = maxRange / (111_000.0 * cosLat)
        return all.asSequence()
            .filter { kotlin.math.abs(it.position.lat - origin.lat) <= dLat && kotlin.math.abs(Geo.norm180(it.position.lon - origin.lon)) <= dLon }
            .map { NearbyAirport(it, Geo.distanceM(origin, it.position), Geo.bearingDeg(origin, it.position)) }
            .filter { it.distanceM <= it.airport.kind.rangeM }
            .sortedBy { it.distanceM }
            .take(limit)
            .toList()
    }

    /**
     * Airports as AR pins. With the airport's elevation and the take-off ground both known, the pin sits at the airport's
     * height. Otherwise the pin is put on the horizon at its true bearing ("direction only"), never at a made-up height.
     */
    fun arPins(nearby: List<NearbyAirport>, homeGroundM: Double?, cameraHeightAboveHomeM: Double?): List<ArPin> =
        nearby.mapNotNull { n ->
            val a = n.airport
            val elev = a.elevationM
            if (elev != null && homeGroundM != null) ArPin(a.id, "${a.ident} ${a.name}", a.position, elev - homeGroundM, true, AR_COLOR)
            else cameraHeightAboveHomeM?.let { ArPin(a.id, "${a.ident} ${a.name}", a.position, it, false, AR_COLOR) }
        }

    fun isAirportPin(pin: ArPin): Boolean = pin.id.startsWith(ID_PREFIX)
}
