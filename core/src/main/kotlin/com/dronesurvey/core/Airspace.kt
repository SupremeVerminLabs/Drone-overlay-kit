package com.dronesurvey.core

import java.util.Locale

/** What the FAA's UAS Facility Map says about one spot. */
sealed interface Airspace {
    /** [ceilingFt] null: the FAA gave none. [laanc] false: this airport doesn't take automatic requests. */
    data class Grid(val ceilingFt: Int?, val airport: String?, val airspaceClass: String?, val laanc: Boolean) : Airspace
    data object NoGrid : Airspace
    data object OutsideUs : Airspace
}

/** The airspace check. It never says "clear" and never files a LAANC request. */
object AirspaceCheck {
    const val MAX_AGE_MS = 24 * 60 * 60_000L
    /** A grid cell is about a mile across, so a result only holds near where it was asked for. */
    const val MAX_MOVE_M = 250.0
    const val LAANC_URL = "https://www.faa.gov/uas/getting_started/laanc"
    /** Saved in place of the FAA's empty answer when the spot isn't in the US. */
    const val OUTSIDE_US = """{"outsideUs":true}"""
    val US = setOf("US", "PR", "GU", "VI", "AS", "MP")

    fun url(p: LatLon): String = "https://services6.arcgis.com/ssFJjBXIUyZDrSYZ/ArcGIS/rest/services/FAA_UAS_FacilityMap_Data/FeatureServer/0/query" +
        String.format(Locale.ROOT, "?where=1%%3D1&geometry=%.5f,%.5f", p.lon, p.lat) +
        "&geometryType=esriGeometryPoint&inSR=4326&spatialRel=esriSpatialRelIntersects&returnGeometry=false" +
        "&outFields=CEILING,APT1_NAME,APT1_FAAID,APT1_LAANC,AIRSPACE_1&f=json"

    /** Null when the answer can't be read. ArcGIS sends its errors as a normal page, so only a real feature list counts. */
    fun parse(body: String): Airspace? = runCatching {
        val o = MiniJson.parse(body) as Map<*, *>
        if (o["outsideUs"] == true) return Airspace.OutsideUs
        val cells = (o["features"] as List<*>).map { (it as Map<*, *>)["attributes"] as Map<*, *> }
        if (cells.isEmpty()) return Airspace.NoGrid
        // on the line between two cells, the stricter one counts, and a cell with no ceiling is the strictest
        val c = cells.minBy { (it["CEILING"] as? Number)?.toInt() ?: -1 }
        fun text(k: String) = (c[k] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val name = text("APT1_NAME"); val id = text("APT1_FAAID")
        Airspace.Grid((c["CEILING"] as? Number)?.toInt(), if (name != null && id != null) "$name ($id)" else name ?: id,
            text("AIRSPACE_1")?.takeIf { it in setOf("B", "C", "D", "E") }, (c["APT1_LAANC"] as? Number)?.toInt() == 1)
    }.getOrNull()

    /** The first line is the short answer; the rest explain it. */
    fun lines(saved: Saved<Airspace>?, here: LatLon?, nowMs: Long): List<String> {
        if (saved == null) return listOf("Unknown. Not checked yet.")
        if (!saved.current(here, nowMs, MAX_AGE_MS, MAX_MOVE_M))
            return listOf("Unknown here. The last check is old or for another place (checked ${saved.ageText(here, nowMs, MAX_MOVE_M)}).")
        return when (val a = saved.value) {
            is Airspace.Grid -> listOf(
                when {
                    a.ceilingFt == null -> "Controlled airspace. The FAA gave no ceiling for this spot."
                    a.ceilingFt == 0 -> "Controlled airspace. Ceiling 0 ft: no automatic approval here."
                    !a.laanc -> "Controlled airspace. Ceiling ${a.ceilingFt} ft, but this airport doesn't take automatic requests."
                    else -> "Controlled airspace. Automatic approval possible up to ${a.ceilingFt} ft."
                },
                "Get FAA approval before you fly here.",
                "Airport: ${a.airport ?: "not reported"}. Class: ${a.airspaceClass ?: "not reported"}.")
            Airspace.NoGrid -> listOf("Not in an FAA grid. Likely uncontrolled near the ground.",
                "Confirm with B4UFLY: this check doesn't show parks or military areas. Temporary restrictions have their own check in Menu › Safety.")
            Airspace.OutsideUs -> listOf("Unknown. This check covers the US only.", "Look up the local rules for where you are.")
        }
    }
}

/**
 * The kinds of airspace limit the app knows apart, and who says so. They are never added up into one answer: each has its own
 * provider and its own age, and the first isn't checked here at all.
 */
data class AirspaceKind(val title: String, val says: String, val from: String)

object AirspaceKinds {
    val REGULATORY = AirspaceKind("Regulatory restrictions", "Not checked by this app: prohibited, restricted and military areas, parks and local rules.", "Look them up in B4UFLY")

    /** FAA airspace round airports, from the facility map. */
    fun controlled(s: Saved<Airspace>?, here: LatLon?, nowMs: Long) =
        AirspaceKind("Controlled airspace", AirspaceCheck.lines(s, here, nowMs)[0], "FAA facility map" + checked(s, here, nowMs, AirspaceCheck.MAX_MOVE_M))

    fun temporary(s: Saved<List<Tfr>>?, here: LatLon?, nowMs: Long) =
        AirspaceKind("Temporary notices", TfrCheck.lines(s, here, nowMs)[0], "FAA TFR map" + checked(s, here, nowMs, TfrCheck.MAX_MOVE_M))

    /** DJI's own list, which the drone enforces. It is not the law, and an empty one is not permission. */
    fun dji(v: FlyZoneView, here: LatLon?, nowMs: Long): AirspaceKind {
        val inside = here?.let { h -> v.zones.filter { it.contains(h) } }.orEmpty()
        val min = (nowMs - v.loadedMs) / 60_000
        return AirspaceKind("DJI's own limits", when {
            !v.supported -> "Unknown. DJI's zone list isn't available."
            v.loadedMs <= 0 -> "Unknown. DJI's zone list hasn't been read yet."
            inside.isNotEmpty() -> "Inside a DJI zone: ${inside.minBy { it.category.ordinal }.let { "${it.name} (${it.category.label.lowercase()})" }}."
            v.zones.isNotEmpty() -> "${v.zones.size} DJI ${if (v.zones.size == 1) "zone" else "zones"} listed near here."
            else -> "DJI lists no zones near here. That isn't permission to fly."
        }, (if (v.demo) "Pretend zones for the demo" else "DJI fly-zone database" + (v.database?.let { " (${it.lowercase()})" } ?: "")) +
            if (v.loadedMs <= 0 || nowMs < v.loadedMs) "" else if (min < 1) ", read just now" else if (min < 60) ", read $min min ago" else ", read ${min / 60} h ago")
    }

    private fun checked(s: Saved<*>?, here: LatLon?, nowMs: Long, moveM: Double) = if (s == null) ", not checked yet" else ", checked ${s.ageText(here, nowMs, moveM)}"
}
