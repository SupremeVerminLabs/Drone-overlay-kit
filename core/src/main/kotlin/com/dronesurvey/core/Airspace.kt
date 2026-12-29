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
                "Confirm with B4UFLY: this check doesn't show parks or military areas. Temporary restrictions have their own check in Menu, Flight.")
            Airspace.OutsideUs -> listOf("Unknown. This check covers the US only.", "Look up the local rules for where you are.")
        }
    }
}
