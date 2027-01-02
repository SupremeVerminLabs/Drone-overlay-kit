package com.dronesurvey.app.fork

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.dronesurvey.app.ui.Palette
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.ScanSpot
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.sqrt

/** What the map draws for the guided scan: the area (or the corners being drawn), the spots and the line to the next one. */
data class ScanMapData(
    val area: List<LatLon>,
    /** False while the corners are still being tapped. */
    val closed: Boolean,
    val spots: List<ScanSpot> = emptyList(),
    val done: Set<Int> = emptySet(),
    val target: ScanSpot? = null,
    val drone: LatLon? = null,
    /** A planner mission: the takeoff point, the route through every waypoint in order, and the shapes it was built from. */
    val takeoff: LatLon? = null,
    val route: List<LatLon> = emptyList(),
    val shapes: List<com.dronesurvey.core.MissionShape> = emptyList(),
    /** The field mission builder's tapped points, each with its label ("1", "2", "P" for an orbit's pin). */
    val labels: List<Pair<LatLon, String>> = emptyList(),
    /** Pack 07 frame 30: route spots as numbered circles, the next or browsed spot ringed. */
    val numbered: Boolean = false,
    val selectedSpot: Int? = null,
    /** "SAFE START · Climb 164 ft", written over the takeoff (a schematic label: the climb itself is straight up). */
    val safeStartLabel: String? = null,
    /** The builder's selected point (its label), its old place while moving (hollow) and the proposed place (solid). */
    val selectedLabel: String? = null,
    val ghost: LatLon? = null,
    val proposed: LatLon? = null,
    /** A mission's points of interest (place, name) and the pilot's planning zones (MISSION_FORMAT.md additions). */
    val pois: List<Pair<LatLon, String>> = emptyList(),
    val zones: List<com.dronesurvey.core.MissionZone> = emptyList(),
    /** Where photos with a reported file cover the ground, and where the planned area has none (ui/CockpitSurvey.kt). */
    val evidence: PhotoEvidence? = null,
    /** The open mission's mapped power lines. No map layer switch hides them. */
    val wires: List<List<LatLon>> = emptyList(),
) {
    companion object {
        fun of(session: ScanSession, drone: LatLon?) = ScanMapData(session.plan.area, true, session.plan.spots, session.done.keys, session.targetSpot, drone)
    }
}

private fun coord(p: LatLon) = JSONArray().put(p.lon).put(p.lat)
private fun feat(geom: JSONObject, kind: String) = JSONObject().put("type", "Feature").put("geometry", geom).put("properties", JSONObject().put("kind", kind))
private fun pt(p: LatLon, kind: String) = feat(JSONObject().put("type", "Point").put("coordinates", coord(p)), kind)
private fun numbered(p: LatLon, kind: String, n: Int) = pt(p, kind).also { it.getJSONObject("properties").put("n", n.toString()) }

/** GeoJSON for the map's "scan" source. Spots are only drawn once, the target on top. */
fun scanGeoJson(d: ScanMapData): String {
    val f = ArrayList<JSONObject>()
    if (d.closed && d.area.size >= 3) {
        f += feat(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(JSONArray(d.area.map { coord(it) }).put(coord(d.area.first())))), "area")
    } else if (d.area.size >= 2) {
        f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray((d.area + if (d.area.size >= 3) listOf(d.area.first()) else emptyList()).map { coord(it) })), "draft-edge")
    }
    for (sh in d.shapes) when (sh) {
        is com.dronesurvey.core.MissionShape.Area -> if (sh.ring.size >= 3) f += feat(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(JSONArray((sh.ring + sh.ring.first()).map { coord(it) }))), "shape")
        is com.dronesurvey.core.MissionShape.Line -> if (sh.points.size >= 2) f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray(sh.points.map { coord(it) })), "shape")
    }
    // planning zones under the route: no-fly filled with a solid edge, keep-in a dashed outline (pack 08 frame 44), each named "Planning zone · No-fly: …"
    // so it reads by line style and words as well as colour, and never as a drone geofence
    for (z in d.zones) {
        val ring = z.ring()
        if (ring.size < 3) continue
        val k = if (z.kind == com.dronesurvey.core.ZoneKind.NO_FLY) "zone-nofly" else "zone-keepin"
        f += feat(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(JSONArray((ring + ring.first()).map { coord(it) }))), k)
        z.labelAt()?.let { at -> f += pt(at, "zone-label").also { it.getJSONObject("properties").put("label", z.mapLabel) } }
    }
    val path = listOfNotNull(d.takeoff) + d.route
    if (d.numbered && d.takeoff != null && d.route.isNotEmpty()) {
        // takeoff to spot 1 is drawn as planned: the track shows how the drone really got there
        f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(coord(d.takeoff)).put(coord(d.route.first()))), "route-first")
        // legs between two done spots solid, what's left dashed
        if (d.route.size >= 2) for ((legs, done) in com.dronesurvey.core.Pack08.routeRuns(d.route.size, d.done))
            f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray((legs.first..legs.last + 1).map { coord(d.route[it]) })), if (done) "route-done" else "route")
    } else if (path.size >= 2) f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray(path.map { coord(it) })), "route")
    d.takeoff?.let { f += pt(it, "takeoff") }
    for ((at, name) in d.pois) f += pt(at, "poi").also { it.getJSONObject("properties").put("label", "POI · $name") }
    if (d.takeoff != null && d.safeStartLabel != null) f += pt(d.takeoff, "safe").also { it.getJSONObject("properties").put("label", d.safeStartLabel) }
    if (!d.closed) d.area.forEachIndexed { i, c -> f += numbered(c, "corner", i + 1) }
    d.ghost?.let { f += pt(it, "ghost") }
    for ((c, label) in d.labels) {
        f += pt(c, "corner").also { it.getJSONObject("properties").put("n", label) }
        if (label == d.selectedLabel) f += pt(c, "ring")
    }
    d.proposed?.let { f += pt(it, "proposed"); f += pt(it, "ring") }
    val tg = d.target
    if (d.numbered) {
        if (tg != null && d.drone != null) f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(coord(d.drone)).put(coord(tg.position))), "aim")
        for (s in d.spots) {
            val k = when { s.index in d.done -> "spot-done"; s.index == tg?.index -> "spot-next"; else -> "spot" }
            f += numbered(s.position, k, s.index + 1)
        }
        val ring = d.selectedSpot ?: tg?.index
        d.spots.firstOrNull { it.index == ring }?.let { f += pt(it.position, "ring") }
    } else {
        for (s in d.spots) if (s.index != d.target?.index) f += pt(s.position, if (s.index in d.done) "done" else "todo")
        if (tg != null) {
            if (d.drone != null) f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(coord(d.drone)).put(coord(tg.position))), "aim")
            f += pt(tg.position, "target")
        }
    }
    return JSONObject().put("type", "FeatureCollection").put("features", JSONArray(f)).toString()
}

/**
 * The Survey map's colours, shared with its legend. The map's own pictures don't follow the night or contrast colours, so these
 * don't either. Each also has its own line style or pattern: planned dashed, flown solid, confirmed a plain tint, unknown hatched.
 */
object SurveyMapLook {
    val planned: Color = Palette.Outdoor.text
    val flown: Color = Palette.Outdoor.accent
    val confirmed: Color = Palette.Outdoor.survey
    val unknown: Color = Palette.Outdoor.secondary
    val wire: Color = Palette.Outdoor.caution
    const val CONFIRMED_ALPHA = 0.42f
    const val UNKNOWN_ALPHA = 0.5f
    fun hex(c: Color): String = String.format(java.util.Locale.US, "#%06X", c.toArgb() and 0xFFFFFF)
}

/** Rings to fill: [covered] by a confirmed photo, and [unknown], planned ground without one. One grid makes both, so no place is in both. */
class PhotoEvidence(val covered: List<List<LatLon>>, val unknown: List<List<LatLon>>)

/** About this many squares, each 1 to 10 m: coarser would tint ground well outside a photo. */
private const val EVIDENCE_CELLS = 20_000
private const val EVIDENCE_MAX_CELLS = 2_000_000.0

/**
 * Lays a grid over the planned [areas] and the photos' ground [footprints]. A square counts by its centre, as in the after-landing
 * field check (core FieldCheck), but one photo is enough here: this says a photo is there, not that a model can be made of it.
 */
fun photoEvidence(areas: List<List<LatLon>>, footprints: List<List<LatLon>>): PhotoEvidence {
    val first = (areas + footprints).firstOrNull { it.isNotEmpty() }?.first() ?: return PhotoEvidence(emptyList(), emptyList())
    fun local(ring: List<LatLon>) = ring.map { Geo.toEastNorth(first, it) }
    val plan = areas.filter { it.size >= 3 }.map(::local)
    val photos = footprints.filter { it.size >= 3 }.map(::local)
    val all = (plan + photos).flatten()
    if (all.isEmpty()) return PhotoEvidence(emptyList(), emptyList())
    val minE = all.minOf { it.first }; val maxE = all.maxOf { it.first }
    val minN = all.minOf { it.second }; val maxN = all.maxOf { it.second }
    val cell = sqrt((maxE - minE) * (maxN - minN) / EVIDENCE_CELLS).coerceIn(1.0, 10.0)
    // areas many miles apart (a bad position, more likely): nothing rather than a guess
    if ((maxE - minE) * (maxN - minN) / (cell * cell) > EVIDENCE_MAX_CELLS) return PhotoEvidence(emptyList(), emptyList())
    val cols = ceil((maxE - minE) / cell).toInt().coerceAtLeast(1)
    val rows = ceil((maxN - minN) / cell).toInt().coerceAtLeast(1)
    fun mark(rings: List<List<Pair<Double, Double>>>): BooleanArray {
        val on = BooleanArray(cols * rows)
        for (ring in rings) {
            val c0 = ((ring.minOf { it.first } - minE) / cell).toInt().coerceIn(0, cols - 1)
            val c1 = ((ring.maxOf { it.first } - minE) / cell).toInt().coerceIn(0, cols - 1)
            val r0 = ((ring.minOf { it.second } - minN) / cell).toInt().coerceIn(0, rows - 1)
            val r1 = ((ring.maxOf { it.second } - minN) / cell).toInt().coerceIn(0, rows - 1)
            for (r in r0..r1) for (c in c0..c1) {
                val i = r * cols + c
                if (!on[i] && inRing(ring, minE + (c + 0.5) * cell, minN + (r + 0.5) * cell)) on[i] = true
            }
        }
        return on
    }
    val inPlan = mark(plan)
    val covered = mark(photos)
    // squares side by side in a row become one rectangle
    fun rects(on: (Int) -> Boolean): List<List<LatLon>> {
        val out = ArrayList<List<LatLon>>()
        for (r in 0 until rows) {
            var c = 0
            while (c < cols) {
                if (!on(r * cols + c)) { c++; continue }
                val from = c
                while (c < cols && on(r * cols + c)) c++
                val w = minE + from * cell; val e = minE + c * cell
                val s = minN + r * cell; val n = s + cell
                out += listOf(w to s, e to s, e to n, w to n).map { (x, y) -> Geo.fromEastNorth(first, x, y) }
            }
        }
        return out
    }
    return PhotoEvidence(rects { covered[it] }, rects { inPlan[it] && !covered[it] })
}

private fun inRing(ring: List<Pair<Double, Double>>, x: Double, y: Double): Boolean {
    var inside = false
    var j = ring.size - 1
    for (i in ring.indices) {
        val (xi, yi) = ring[i]; val (xj, yj) = ring[j]
        if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}

/** GeoJSON for the map's "evidence" source: kept apart from the "scan" one, which is written again at every position. */
fun evidenceGeoJson(d: ScanMapData): String {
    fun area(rings: List<List<LatLon>>, kind: String) = if (rings.isEmpty()) null else
        feat(JSONObject().put("type", "MultiPolygon").put("coordinates", JSONArray(rings.map { r -> JSONArray().put(JSONArray((r + r.first()).map { coord(it) })) })), kind)
    val f = listOfNotNull(d.evidence?.let { area(it.unknown, "unknown") }, d.evidence?.let { area(it.covered, "covered") }) +
        d.wires.filter { it.size >= 2 }.map { w -> feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray(w.map { coord(it) })), "wire") }
    return JSONObject().put("type", "FeatureCollection").put("features", JSONArray(f)).toString()
}
