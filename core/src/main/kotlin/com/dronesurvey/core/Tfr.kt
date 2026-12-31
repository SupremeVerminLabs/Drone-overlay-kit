package com.dronesurvey.core

import kotlin.math.hypot

/** One FAA temporary flight restriction near the place it was looked up for. [rings]: its outer edges (several for a multi-part TFR). */
data class Tfr(val id: String, val type: String?, val text: String?, val rings: List<List<LatLon>>)

/** Where a spot is against one TFR: [distanceM] 0 when inside. */
data class TfrHit(val tfr: Tfr, val inside: Boolean, val distanceM: Double)

/**
 * FAA temporary flight restrictions (wildfires, stadiums, VIP visits, rocket launches...), from tfr.faa.gov: the map shapes
 * (the site's GeoServer layer TFR:V_TFR_LOC) and its list for the type and dates. Both are public and keyless, but not a
 * documented, versioned API, so a changed answer reads as "unknown", never as "none".
 *
 * The shapes carry no times and include TFRs that start later, so a hit says "published here", never "active now".
 * Warnings only: nothing here touches take-off, DJI's fly zones or the drone.
 */
object TfrCheck {
    const val SHAPES_URL = "https://tfr.faa.gov/geoserver/TFR/ows?service=WFS&version=1.1.0&request=GetFeature" +
        "&typeName=TFR:V_TFR_LOC&maxFeatures=5000&outputFormat=application/json&srsname=EPSG:4326"
    const val LIST_URL = "https://tfr.faa.gov/tfrapi/getTfrList"
    const val PAGE_URL = "https://tfr.faa.gov/"
    /** Shapes are kept for this far round the place asked for, so a flight from there is covered without asking again. */
    const val KEEP_M = 50_000.0
    /** A saved answer covers flights up to this far from where it was asked (KEEP_M less the longest flight away). */
    const val MAX_MOVE_M = 40_000.0
    /** New TFRs (a wildfire) can appear within the hour; older than this reads as unknown. */
    const val MAX_AGE_MS = 2 * 60 * 60_000L
    /** Looked up again when older than this. */
    const val REFRESH_MS = 15 * 60_000L
    /** Within a nautical mile of the edge counts as near. */
    const val NEAR_M = 1852.0

    /** The FAA's shapes and (optional) list, cut down to the TFRs within [keepM] of [at]. Null when the shapes can't be read. */
    fun parseFaa(shapes: String, list: String?, at: LatLon, keepM: Double = KEEP_M): List<Tfr>? = runCatching {
        val o = MiniJson.parse(shapes) as Map<*, *>
        val features = o["features"] as List<*>
        val info = list?.let { parseList(it) } ?: emptyMap()
        val byId = LinkedHashMap<String, Tfr>()
        for (f in features) {
            val m = f as? Map<*, *> ?: continue
            val props = m["properties"] as? Map<*, *> ?: emptyMap<Any, Any>()
            val rings = rings(m["geometry"] as? Map<*, *>).filter { it.size >= 3 }
            if (rings.isEmpty()) continue
            val id = notamId(props)
            val key = baseId(id)
            val listed = info[key]
            val old = byId[key]
            val text = listed?.second ?: text(props, "TITLE") ?: text(props, "LEGAL")
            byId[key] = Tfr(key, listed?.first ?: old?.type, old?.text ?: text, (old?.rings ?: emptyList()) + rings)
        }
        byId.values.filter { t -> t.rings.any { distanceM(at, it) <= keepM } }
    }.getOrNull()

    /** NOTAM id to (type, description). The list's field names have changed before, so both spellings count. */
    private fun parseList(body: String): Map<String, Pair<String?, String?>> = runCatching {
        val rows = when (val v = MiniJson.parse(body)) { is List<*> -> v; is Map<*, *> -> v.values.firstOrNull { it is List<*> } as? List<*> ?: emptyList<Any>(); else -> emptyList<Any>() }
        rows.mapNotNull { r ->
            val m = r as? Map<*, *> ?: return@mapNotNull null
            val id = text(m, "notam_id") ?: text(m, "notam") ?: return@mapNotNull null
            baseId(id) to (text(m, "type") to text(m, "description"))
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun text(m: Map<*, *>, k: String): String? = (m[k] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.take(300)

    /** "6/3011-1-FDC-F" and "6/3011" are the same TFR. */
    private fun baseId(id: String) = id.substringBefore('-').trim()

    private fun notamId(props: Map<*, *>): String =
        text(props, "NOTAM_KEY") ?: props.entries.firstOrNull { (k, v) -> k.toString().contains("NOTAM", true) && v is String && v.isNotBlank() }?.value as? String ?: "TFR"

    /** Outer rings of a Polygon or MultiPolygon. Holes are left out: being near a TFR's hole is still near the TFR. */
    private fun rings(g: Map<*, *>?): List<List<LatLon>> {
        val c = g?.get("coordinates") as? List<*> ?: return emptyList()
        val polys = when (g["type"]) { "Polygon" -> listOf(c); "MultiPolygon" -> c.mapNotNull { it as? List<*> }; else -> emptyList() }
        return polys.mapNotNull { p -> (p.firstOrNull() as? List<*>)?.let(::ring) }
    }

    /**
     * GeoServer can send EPSG:4326 as lat,lon instead of GeoJSON's lon,lat. US latitudes are positive and longitudes negative
     * (or over 90 east for Guam), so the first point tells which.
     */
    private fun ring(pts: List<*>): List<LatLon> {
        val xy = pts.mapNotNull { p -> (p as? List<*>)?.takeIf { it.size >= 2 }?.let { (it[0] as Number).toDouble() to (it[1] as Number).toDouble() } }
        val (a, b) = xy.firstOrNull() ?: return emptyList()
        val latFirst = kotlin.math.abs(b) > 90 || (a > 0 && b < 0)
        return xy.map { (x, y) -> if (latFirst) LatLon(x, y) else LatLon(y, x) }
    }

    /** Our own short form, saved on the phone. */
    fun encode(list: List<Tfr>): String = buildString {
        append("{\"tfrs\":[")
        list.forEachIndexed { i, t ->
            if (i > 0) append(',')
            append("{\"id\":").append(q(t.id)).append(",\"type\":").append(q(t.type)).append(",\"text\":").append(q(t.text)).append(",\"rings\":[")
            t.rings.forEachIndexed { j, r ->
                if (j > 0) append(',')
                append('[').append(r.joinToString(",") { String.format(java.util.Locale.ROOT, "[%.5f,%.5f]", it.lon, it.lat) }).append(']')
            }
            append("]}")
        }
        append("]}")
    }

    fun decode(body: String): List<Tfr>? = runCatching {
        ((MiniJson.parse(body) as Map<*, *>)["tfrs"] as List<*>).map { e ->
            val m = e as Map<*, *>
            Tfr(m["id"] as String, m["type"] as? String, m["text"] as? String,
                (m["rings"] as List<*>).map { r -> (r as List<*>).map { p -> (p as List<*>).let { LatLon((it[1] as Number).toDouble(), (it[0] as Number).toDouble()) } } })
        }
    }.getOrNull()

    private fun q(s: String?): String = if (s == null) "null" else buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\""); c == '\\' -> append("\\\\"); c == '\n' -> append("\\n"); c == '\r' -> append("\\r"); c == '\t' -> append("\\t")
            c < ' ' -> append(String.format(java.util.Locale.ROOT, "\\u%04x", c.code))
            else -> append(c)
        }
        append('"')
    }

    /** 0 inside the ring, else the distance to its edge. Flat maths round [p]: fine within the tens of km kept. */
    fun distanceM(p: LatLon, ring: List<LatLon>): Double {
        val xy = ring.map { Geo.toEastNorth(p, it) }
        var inside = false
        var best = Double.MAX_VALUE
        for (i in xy.indices) {
            val (x1, y1) = xy[i]; val (x2, y2) = xy[(i + 1) % xy.size]
            if ((y1 > 0) != (y2 > 0) && 0 < x1 + (0 - y1) * (x2 - x1) / (y2 - y1)) inside = !inside
            val dx = x2 - x1; val dy = y2 - y1
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-x1 * dx - y1 * dy) / len2).coerceIn(0.0, 1.0)
            best = minOf(best, hypot(x1 + t * dx, y1 + t * dy))
        }
        return if (inside) 0.0 else best
    }

    /** TFRs within [withinM] of [p], closest first. */
    fun hits(list: List<Tfr>, p: LatLon, withinM: Double = NEAR_M): List<TfrHit> =
        list.map { t -> t.rings.minOf { distanceM(p, it) }.let { d -> TfrHit(t, d == 0.0, d) } }.filter { it.distanceM <= withinM }.sortedBy { it.distanceM }

    private fun name(t: Tfr) = t.id + (t.type?.let { " (${it.lowercase()})" } ?: "")

    /** The first line is the short answer; the rest explain it. */
    fun lines(saved: Saved<List<Tfr>>?, here: LatLon?, nowMs: Long): List<String> {
        if (saved == null) return listOf("Unknown. Not checked yet.")
        if (here == null) return listOf("Unknown. No position yet.")
        if (!saved.current(here, nowMs, MAX_AGE_MS, MAX_MOVE_M))
            return listOf("Unknown here. The last check is old or for another place (checked ${saved.ageText(here, nowMs, MAX_MOVE_M)}).")
        val hits = hits(saved.value, here)
        val first = when {
            hits.any { it.inside } -> "Inside a temporary flight restriction: ${name(hits.first().tfr)}."
            hits.isNotEmpty() -> "Near a temporary flight restriction: ${name(hits.first().tfr)}, ${Units.distance(hits.first().distanceM)} away."
            else -> "No temporary flight restriction published within a mile."
        }
        return listOf(first) + hits.mapNotNull { h -> h.tfr.text?.let { "${h.tfr.id}: $it" } } +
            if (hits.isEmpty()) "${saved.value.size.takeIf { it > 0 } ?: "None"} published within 30 miles. New ones can appear at short notice: check again before you fly."
            else "The FAA map shows it but not its times: it may be active now or later. Read it on the FAA page before you fly."
    }

    /** For the warning banner while flying or about to: inside or near a published TFR, from a current answer only. */
    fun warning(saved: Saved<List<Tfr>>?, at: LatLon?, nowMs: Long): Warning? {
        val p = at?.takeIf { it.valid } ?: return null
        if (saved == null || !saved.current(p, nowMs, MAX_AGE_MS, MAX_MOVE_M)) return null
        val h = hits(saved.value, p).firstOrNull() ?: return null
        val marks = setOf("tfr:" + h.tfr.id)
        return if (h.inside) Warning("tfr", Severity.DANGER, "Inside temporary flight restriction ${name(h.tfr)}. It may be active now: check it on the FAA page.", marks)
        else Warning("tfr", Severity.CAUTION, "Temporary flight restriction ${name(h.tfr)} ${Units.distance(h.distanceM)} away. Don't fly into it.", marks)
    }
}
