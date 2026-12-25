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
    val path = listOfNotNull(d.takeoff) + d.route
    if (path.size >= 2) f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray(path.map { coord(it) })), "route")
    d.takeoff?.let { f += pt(it, "takeoff") }
    if (!d.closed) d.area.forEachIndexed { i, c -> f += numbered(c, "corner", i + 1) }
    for ((c, label) in d.labels) f += pt(c, "corner").also { it.getJSONObject("properties").put("n", label) }
    for (s in d.spots) if (s.index != d.target?.index) f += pt(s.position, if (s.index in d.done) "done" else "todo")
    val tg = d.target
    if (tg != null) {
        if (d.drone != null) f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(coord(d.drone)).put(coord(tg.position))), "aim")
        f += pt(tg.position, "target")
    }
    return JSONObject().put("type", "FeatureCollection").put("features", JSONArray(f)).toString()
}
