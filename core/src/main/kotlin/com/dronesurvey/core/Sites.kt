package com.dronesurvey.core

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

// The mine site form follows FieldSurveyCamera's core MineSite.kt (the same owner's project); JSON is this kit's MiniJson.

enum class MineOpening(val label: String) {
    ADIT("Adit"), SHAFT("Shaft"), INCLINE("Incline"), PROSPECT("Prospect pit"), STOPE("Stope opening"), TRENCH("Trench or cut"), OTHER("Other"),
}

enum class MineCondition(val label: String) {
    OPEN("Open"), PARTLY_COLLAPSED("Partly collapsed"), COLLAPSED("Collapsed"), GATED("Gated or grated"), BACKFILLED("Backfilled"), UNKNOWN("Unknown"),
}

enum class MineHazard(val label: String) {
    BAD_AIR("Bad air"), WATER("Water"), OPEN_SHAFT("Open shaft or winze"), LOOSE_ROCK("Loose rock"), ROTTEN_TIMBER("Rotten timber"),
    OLD_EXPLOSIVES("Old explosives"), UNSTABLE_GROUND("Unstable ground"), WILDLIFE("Wildlife"),
}

/**
 * Field form for a mine opening, kept on its site. Every field is optional. Lengths in metres; [bearingDeg] is the direction
 * the opening runs into the hill (true north), [dipDeg] how steeply it goes down (0 level, 90 straight down).
 */
data class MineSite(
    val opening: MineOpening? = null, val condition: MineCondition? = null,
    val bearingDeg: Double? = null, val dipDeg: Double? = null,
    val widthM: Double? = null, val heightM: Double? = null, val depthM: Double? = null,
    val hazards: Set<MineHazard> = emptySet(), val access: String? = null,
) {
    val isEmpty: Boolean get() = opening == null && condition == null && bearingDeg == null && dipDeg == null && widthM == null &&
        heightM == null && depthM == null && hazards.isEmpty() && access.isNullOrBlank()
}

/**
 * A place surveyed over several visits (FieldSurveyCamera's features): a name, what it is, notes, the photos that belong to
 * it (by survey record id) and, for a mine, its site form. Visits are the calendar days its photos were taken.
 */
data class SurveySite(
    val id: String, val name: String, val description: String = "", val notes: String = "",
    val recordIds: Set<String> = emptySet(), val mine: MineSite? = null, val createdMs: Long = 0,
)

object Sites {
    const val TEXT_MAX = 400

    fun photos(site: SurveySite, records: List<SurveyRecord>): List<SurveyRecord> =
        records.filter { it.id in site.recordIds }.sortedBy { it.epochMs }

    /** The calendar days (in [zone]) the site's photos were taken, oldest first. */
    fun visits(site: SurveySite, records: List<SurveyRecord>, zone: ZoneId = ZoneId.systemDefault()) =
        photos(site, records).map { Instant.ofEpochMilli(it.epochMs).atZone(zone).toLocalDate() }.distinct()

    /** The middle of the photos' ground centres (else where the drone was); null with no placed photo. */
    fun centre(site: SurveySite, records: List<SurveyRecord>): LatLon? {
        val pts = photos(site, records).mapNotNull { it.groundCenter ?: it.position }
        if (pts.isEmpty()) return null
        return LatLon(pts.sumOf { it.lat } / pts.size, pts.sumOf { it.lon } / pts.size)
    }

    /** Photos not in the site whose ground centre (else drone position) is within [radiusM] of its centre, newest first. */
    fun nearby(site: SurveySite, records: List<SurveyRecord>, radiusM: Double = 100.0): List<SurveyRecord> {
        val c = centre(site, records) ?: return emptyList()
        return records.filter { it.kind == CaptureKind.PHOTO && it.id !in site.recordIds && (it.groundCenter ?: it.position)?.let { p -> Geo.distanceM(p, c) <= radiusM } == true }
    }

    /** "12 photos over 3 visits, Dec 2 to Dec 29". */
    fun summary(site: SurveySite, records: List<SurveyRecord>): String {
        val v = visits(site, records)
        val n = photos(site, records).size
        if (n == 0) return "No photos yet"
        val f = java.time.format.DateTimeFormatter.ofPattern("MMM d", Locale.US)
        return "$n photo${if (n == 1) "" else "s"} over ${v.size} visit${if (v.size == 1) "" else "s"}" +
            if (v.size > 1) ", ${f.format(v.first())} to ${f.format(v.last())}" else ", ${f.format(v.first())}"
    }

    /** Short lines for the screen and the PDF: what it is, its size and direction, hazards, access. Empty when nothing was filled in. */
    fun mineLines(m: MineSite): List<String> {
        fun len(x: Double) = Units.ft(x)
        val out = ArrayList<String>()
        val head = listOfNotNull(m.opening?.label, m.condition?.label?.lowercase(Locale.US)).joinToString(", ")
        val dir = listOfNotNull(
            m.bearingDeg?.let { String.format(Locale.US, "runs %03.0f° true", Geo.norm360(it)) },
            m.dipDeg?.let { String.format(Locale.US, "dip %.0f°", it) },
        ).joinToString(", ")
        val size = listOfNotNull(
            if (m.widthM != null || m.heightM != null) "opening " + listOfNotNull(m.widthM?.let { len(it) + " wide" }, m.heightM?.let { len(it) + " high" }).joinToString(" × ") else null,
            m.depthM?.let { "depth about " + len(it) },
        ).joinToString(", ")
        listOf(head, dir, size).filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { out += "Mine site: " + it.joinToString("; ") }
        if (m.hazards.isNotEmpty()) out += "Hazards: " + m.hazards.sortedBy { it.ordinal }.joinToString(", ") { it.label.lowercase(Locale.US) }
        m.access?.takeIf { it.isNotBlank() }?.let { out += "Access: $it" }
        return out
    }

    // ---------------------------------------------------------------- JSON (one site per line)

    fun toJson(s: SurveySite): String {
        val f = ArrayList<String>()
        f += "\"id\":" + SurveyRecords.jsonString(s.id); f += "\"name\":" + SurveyRecords.jsonString(s.name)
        f += "\"description\":" + SurveyRecords.jsonString(s.description); f += "\"notes\":" + SurveyRecords.jsonString(s.notes)
        f += "\"records\":" + s.recordIds.sorted().joinToString(",", "[", "]") { SurveyRecords.jsonString(it) }
        f += "\"created_ms\":${s.createdMs}"
        s.mine?.takeUnless { it.isEmpty }?.let { m ->
            fun d(v: Double?) = v?.takeIf { it.isFinite() }?.let { SurveyRecords.fmt(it, 2) } ?: "null"
            f += "\"mine\":{" + listOf(
                "\"opening\":" + (m.opening?.let { SurveyRecords.jsonString(it.name.lowercase(Locale.US)) } ?: "null"),
                "\"condition\":" + (m.condition?.let { SurveyRecords.jsonString(it.name.lowercase(Locale.US)) } ?: "null"),
                "\"bearing_deg\":" + d(m.bearingDeg), "\"dip_deg\":" + d(m.dipDeg), "\"width_m\":" + d(m.widthM), "\"height_m\":" + d(m.heightM),
                "\"depth_m\":" + d(m.depthM),
                "\"hazards\":" + m.hazards.sortedBy { it.ordinal }.joinToString(",", "[", "]") { SurveyRecords.jsonString(it.name.lowercase(Locale.US)) },
                "\"access\":" + (m.access?.let { SurveyRecords.jsonString(it) } ?: "null"),
            ).joinToString(",") + "}"
        }
        return "{" + f.joinToString(",") + "}"
    }

    /** Tolerant: unknown values are dropped; null only when the line has no id. */
    fun fromJson(line: String): SurveySite? = runCatching {
        @Suppress("UNCHECKED_CAST") val o = MiniJson.parse(line) as Map<String, Any?>
        val mine = (o["mine"] as? Map<*, *>)?.let { m ->
            fun str(k: String) = m[k] as? String
            fun dbl(k: String) = (m[k] as? Number)?.toDouble()?.takeIf { it.isFinite() }
            MineSite(
                MineOpening.entries.firstOrNull { it.name.equals(str("opening"), true) },
                MineCondition.entries.firstOrNull { it.name.equals(str("condition"), true) },
                dbl("bearing_deg"), dbl("dip_deg"), dbl("width_m"), dbl("height_m"), dbl("depth_m"),
                (m["hazards"] as? List<*>)?.mapNotNull { h -> MineHazard.entries.firstOrNull { it.name.equals(h as? String, true) } }?.toSet() ?: emptySet(),
                str("access")?.takeIf { it.isNotBlank() },
            ).takeUnless { it.isEmpty }
        }
        SurveySite(o["id"] as String, o["name"] as? String ?: "", o["description"] as? String ?: "", o["notes"] as? String ?: "",
            (o["records"] as? List<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet(), mine, (o["created_ms"] as? Number)?.toLong() ?: 0)
    }.getOrNull()
}
