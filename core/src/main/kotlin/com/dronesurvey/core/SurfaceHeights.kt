package com.dronesurvey.core

import java.util.Locale

/*
 * Above-obstacles heights (docs/MISSION_FORMAT.md, "Above-obstacles heights"). The Windows planner can set each spot's
 * height a clearance above the highest lidar surface (treetops, roofs) instead of above bare ground. The app flies altM
 * exactly as for any other mission: this file only reads the optional fields, keeps them for writing back, and words the
 * review lines shown before anything flies. Malformed values are ignored, never a reason to refuse a mission.
 */

enum class SurfaceKind(val json: String) { LIDAR("lidar"), CAMERA("camera"), ASSUMED("assumed") }

/** One source the planner's surface heights came from. [share] is 0..1 of the looked-up points, when given. */
data class SurfaceSource(val id: String, val kind: SurfaceKind, val label: String, val year: Int?, val capturedAt: String? = null, val share: Double? = null)

/**
 * The mission's surface settings. [clearanceM] is null only when the file gave a value the app can't read (missing = the
 * contract's 10 m). [raw] holds every surface key exactly as read, so writing the mission back keeps them unchanged.
 */
data class MissionSurface(
    val obstacles: Boolean,
    val clearanceM: Double? = DEFAULT_CLEARANCE_M,
    val bufferM: Double? = DEFAULT_BUFFER_M,
    val growthMPerYear: Double? = DEFAULT_GROWTH_M,
    val assumeUnknownM: Double? = null,
    val sources: List<SurfaceSource> = emptyList(),
    val raw: Map<String, Any?> = emptyMap(),
) {
    companion object {
        const val DEFAULT_CLEARANCE_M = 10.0
        const val DEFAULT_BUFFER_M = 10.0
        const val DEFAULT_GROWTH_M = 0.5
        val KEYS = listOf("heightMode", "surfaceClearanceM", "surfaceBufferM", "surfaceGrowthMPerYear", "surfaceAssumeUnknownM", "surfaceSources")

        /** The surface settings in a mission's `settings` object, or null when it has none of the keys. */
        fun read(st: Map<*, *>?): MissionSurface? {
            if (st == null || KEYS.none { st.containsKey(it) }) return null
            fun opt(key: String, def: Double?): Double? = if (!st.containsKey(key) || st[key] == null) def else num(st[key])?.takeIf { it >= 0 }
            val sources = (st["surfaceSources"] as? List<*>).orEmpty().mapNotNull { source(it) }
            return MissionSurface(
                obstacles = st["heightMode"] == "obstacles",
                clearanceM = opt("surfaceClearanceM", DEFAULT_CLEARANCE_M),
                bufferM = opt("surfaceBufferM", DEFAULT_BUFFER_M),
                growthMPerYear = opt("surfaceGrowthMPerYear", DEFAULT_GROWTH_M),
                assumeUnknownM = opt("surfaceAssumeUnknownM", null)?.takeIf { it > 0 },
                sources = sources,
                raw = KEYS.filter { st.containsKey(it) }.associateWith { st[it] },
            )
        }

        /** A finite number, or null for anything else (never an error: these fields are optional). */
        fun num(v: Any?): Double? = (v as? Number)?.toDouble()?.takeIf { it.isFinite() }

        private fun source(v: Any?): SurfaceSource? {
            val m = v as? Map<*, *> ?: return null
            val kind = SurfaceKind.entries.firstOrNull { it.json == m["kind"] } ?: return null
            val year = num(m["year"])?.takeIf { it == Math.floor(it) && it in 1900.0..2200.0 }?.toInt()
            val label = (m["label"] as? String)?.trim()?.take(120)?.ifEmpty { null } ?: when (kind) {
                SurfaceKind.LIDAR -> "Lidar"; SurfaceKind.CAMERA -> "Camera check"; SurfaceKind.ASSUMED -> "Assumed height"
            }
            return SurfaceSource((m["id"] as? String)?.take(80) ?: "", kind, label, year,
                (m["capturedAt"] as? String)?.take(40), num(m["share"])?.takeIf { it in 0.0..1.0 })
        }
    }
}

/** How a review line should look. UNKNOWN is never shown as clear: it gets its own look, never green. */
/** DANGER: a stretch that stands on an estimate the pilot accepted (a power line bypass); shown in red, never as clear. */
enum class SurfaceTone { INFO, CAUTION, UNKNOWN, DANGER }

data class SurfaceLine(val text: String, val tone: SurfaceTone)

/** The plain-English lines shown with an above-obstacles mission before anything flies. */
object SurfaceReview {
    const val LIMITS_TEXT = "Thin wires, bare dead snags and anything built or grown since the lidar can be missed. Watch the drone."
    /** Lidar older than this gets a caution. */
    const val OLD_LIDAR_YEARS = 5

    /**
     * The header, one line per source, cautions (old lidar, assumed or unknown heights) and the limits line, in that order.
     * Empty unless the mission was planned above obstacles. [nowYear] is the current year, for the lidar's age.
     */
    fun lines(m: Mission, nowYear: Int): List<SurfaceLine> {
        val s = m.settings.surface?.takeIf { it.obstacles } ?: return emptyList()
        val out = ArrayList<SurfaceLine>()
        val kinds = s.sources.map { it.kind }.distinct()
        val from = if (kinds.isEmpty()) "sources not listed" else kinds.joinToString(", ") {
            when (it) { SurfaceKind.LIDAR -> "lidar"; SurfaceKind.CAMERA -> "camera check"; SurfaceKind.ASSUMED -> "assumed heights" }
        }
        val clearance = s.clearanceM
        out += if (clearance != null) SurfaceLine("Height: ${Units.ft(clearance)} above treetops and buildings ($from)", if (kinds.isEmpty()) SurfaceTone.CAUTION else SurfaceTone.INFO)
        else SurfaceLine("Height: set above treetops and buildings, but the clearance in the file can't be read ($from)", SurfaceTone.CAUTION)

        for (src in s.sources) out += when (src.kind) {
            SurfaceKind.LIDAR -> {
                val yearWords = src.year?.let { y -> "$y, ${age(nowYear - y)}" } ?: "year unknown"
                // a label that already ends in its year, "(2022)", doesn't repeat it
                val label = src.label.replace(Regex("\\s*\\(\\d{4}\\)$"), "")
                SurfaceLine("$label ($yearWords)${share(src)}", if (src.year == null) SurfaceTone.CAUTION else SurfaceTone.INFO)
            }
            SurfaceKind.CAMERA -> SurfaceLine("${src.label} (${date(src) ?: "date not given"}): can only raise heights, never lower them${share(src)}", SurfaceTone.INFO)
            SurfaceKind.ASSUMED -> SurfaceLine(
                (s.assumeUnknownM?.let { "Assumed ${Units.ft(it)} tall where no lidar exists" } ?: "${src.label} where no lidar exists") + share(src), SurfaceTone.UNKNOWN)
        }

        val oldest = s.sources.filter { it.kind == SurfaceKind.LIDAR && it.year != null }.maxOfOrNull { nowYear - it.year!! }
        if (oldest != null && oldest > OLD_LIDAR_YEARS) {
            val growth = s.growthMPerYear?.let { " The planner added about ${Units.ft(it)} a year for tree growth, but fast growth, new buildings and towers can still be missed." } ?: ""
            out += SurfaceLine("The lidar is ${age(oldest)}.$growth Start higher than planned and watch the clearance.", SurfaceTone.CAUTION)
        }
        val unknown = m.route.count { it.surfaceM == null }
        val assumed = s.sources.any { it.kind == SurfaceKind.ASSUMED }
        if (assumed || unknown > 0) {
            val where = if (unknown > 0) "${if (unknown == 1) "1 spot has" else "$unknown spots have"} no lidar height" else "Part of the route has no lidar"
            val tall = s.assumeUnknownM?.let { "the planner assumed obstacles ${Units.ft(it)} tall" } ?: "the obstacle height is unknown"
            out += SurfaceLine("$where: there $tall. Real trees or towers may be taller. Fly those parts by eye.", SurfaceTone.UNKNOWN)
        }
        out += SurfaceLine(LIMITS_TEXT, SurfaceTone.CAUTION)
        return out
    }

    private fun age(years: Int): String = when {
        years <= 0 -> "this year"
        years == 1 -> "1 year old"
        else -> "$years years old"
    }

    private fun share(src: SurfaceSource): String = src.share?.let { String.format(Locale.US, " · %.0f%% of points", it * 100) } ?: ""

    /** The camera check's date (yyyy-mm-dd from an ISO time), or its year. */
    private fun date(src: SurfaceSource): String? =
        src.capturedAt?.takeIf { Regex("\\d{4}-\\d{2}-\\d{2}.*").matches(it) }?.take(10) ?: src.year?.toString()
}
