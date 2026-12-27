package com.dronesurvey.app.fork

import com.dronesurvey.core.LatLon
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.ScanSpot
import org.json.JSONArray
import org.json.JSONObject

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
    /** Pack 07 frame 30: route spots as numbered circles, the first leg dashed, the next or browsed spot ringed. */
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
        // the first leg dashed (takeoff to spot 1), the rest solid
        f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(coord(d.takeoff)).put(coord(d.route.first()))), "route-first")
        // pack 08 frames 24 and 29: legs between two done spots dashed white, what's left solid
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
