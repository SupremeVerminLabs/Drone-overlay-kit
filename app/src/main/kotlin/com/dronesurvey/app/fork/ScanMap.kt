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
    if (!d.closed) d.area.forEachIndexed { i, c -> f += numbered(c, "corner", i + 1) }
    for (s in d.spots) if (s.index != d.target?.index) f += pt(s.position, if (s.index in d.done) "done" else "todo")
    val tg = d.target
    if (tg != null) {
        if (d.drone != null) f += feat(JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(coord(d.drone)).put(coord(tg.position))), "aim")
        f += pt(tg.position, "target")
    }
    return JSONObject().put("type", "FeatureCollection").put("features", JSONArray(f)).toString()
}
