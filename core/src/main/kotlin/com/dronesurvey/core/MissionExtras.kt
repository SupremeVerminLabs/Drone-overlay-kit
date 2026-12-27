package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs

/*
 * The optional mission-file additions (MISSION_FORMAT.md, "Additions for the Dronelink-style features"): points of interest,
 * the pilot's own planning zones, battery parts, panorama shots and turn-and-shoot spots. All read-only for the drone app:
 * nothing here lifts a lock or writes anything to the drone. Zones are planning areas only, never drone geofences.
 */

/** A point of interest. [heightM] is the aim point's height above the ground under it. */
data class MissionPoi(val id: String, val name: String, val position: LatLon, val groundM: Double?, val heightM: Double)

enum class ZoneKind(val json: String, val label: String) { NO_FLY("noFly", "No-fly"), KEEP_IN("keepIn", "Keep-in") }

/** One of the pilot's planning zones: a circle or a polygon, with an optional floor and ceiling above the ground. */
data class MissionZone(
    val id: String, val name: String, val kind: ZoneKind,
    val center: LatLon? = null, val radiusM: Double? = null, val polygon: List<LatLon> = emptyList(),
    val floorM: Double? = null, val ceilingM: Double? = null,
) {
    val circle: Boolean get() = center != null && radiusM != null
    /** The outline to draw: the polygon, or the circle as 48 corners. */
    fun ring(): List<LatLon> = if (circle) (0 until 48).map { Geo.destination(center!!, it * 7.5, radiusM!!) } else polygon
    /** Where its name goes on the map: the circle's centre, or the polygon's average corner. */
    fun labelAt(): LatLon? = center ?: polygon.takeIf { it.isNotEmpty() }?.let { p -> LatLon(p.sumOf { it.lat } / p.size, p.sumOf { it.lon } / p.size) }
    /** "Planning zone · No-fly: Adit" — always says it's a planning area, never a drone geofence. */
    val mapLabel: String get() = "Planning zone · ${kind.label}: $name"
}

data class MissionPartEstimate(val distanceM: Double? = null, val flightTimeS: Double? = null, val photos: Int? = null)

/** A battery part: route spots [from]..[to], inclusive (0-based). */
data class MissionPart(val index: Int, val name: String, val from: Int, val to: Int, val estimate: MissionPartEstimate? = null) {
    val spots: Int get() = to - from + 1
    operator fun contains(i: Int): Boolean = i in from..to
}

/** One photo of a panorama: shot [shot] of [of] in [group]. */
data class MissionPano(val group: String, val shot: Int, val of: Int)

object MissionExtras {
    /** A turn-and-shoot spot is within this across and up or down of the spot before it (MISSION_FORMAT.md). */
    const val TURN_SPOT_M = 0.5

    private fun str(v: Any?, max: Int = 80): String? = (v as? String)?.trim()?.take(max)?.ifEmpty { null }
    private fun dbl(v: Any?): Double? = (v as? Number)?.toDouble()?.takeIf { it.isFinite() }
    private fun ll(v: Any?): LatLon? = (v as? Map<*, *>)?.let { MissionFormat.position(it) }

    /** Reads `pois`; a POI without an id or a valid position is left out and noted in [skipped]. */
    fun pois(v: Any?, skipped: MutableList<String>): List<MissionPoi> = (v as? List<*>).orEmpty().mapIndexedNotNull { i, x ->
        val m = x as? Map<*, *>
        val id = str(m?.get("id"))
        val pos = m?.let { MissionFormat.position(it) }
        if (m == null || id == null || pos == null) { skipped += "Point of interest ${i + 1}: left out (no id or position)."; return@mapIndexedNotNull null }
        MissionPoi(id, str(m["name"]) ?: "Point ${i + 1}", pos, dbl(m["groundM"]), dbl(m["heightM"])?.coerceIn(-100.0, 500.0) ?: 0.0)
    }.take(500)

    /** Reads `zones`; a zone whose shape can't be drawn is left out and noted. */
    fun zones(v: Any?, skipped: MutableList<String>): List<MissionZone> = (v as? List<*>).orEmpty().mapIndexedNotNull { i, x ->
        val m = x as? Map<*, *> ?: run { skipped += "Planning zone ${i + 1}: left out (not readable)."; return@mapIndexedNotNull null }
        val name = str(m["name"]) ?: "Zone ${i + 1}"
        val kind = ZoneKind.entries.firstOrNull { it.json == m["kind"] } ?: run { skipped += "Planning zone \"$name\": left out (unknown kind)."; return@mapIndexedNotNull null }
        val id = str(m["id"]) ?: "zone-${i + 1}"
        val floor = dbl(m["floorM"]); val ceil = dbl(m["ceilingM"])
        when (m["shape"]) {
            "circle" -> {
                val c = ll(m["center"]); val r = dbl(m["radiusM"])?.takeIf { it > 0 && it < 50_000 }
                if (c == null || r == null) { skipped += "Planning zone \"$name\": left out (circle without a centre or radius)."; null }
                else MissionZone(id, name, kind, center = c, radiusM = r, floorM = floor, ceilingM = ceil)
            }
            "polygon" -> {
                val poly = (m["polygon"] as? List<*>).orEmpty().mapNotNull { ll(it) }
                if (poly.size < 3) { skipped += "Planning zone \"$name\": left out (fewer than 3 corners)."; null }
                else MissionZone(id, name, kind, polygon = poly.take(500), floorM = floor, ceilingM = ceil)
            }
            else -> { skipped += "Planning zone \"$name\": left out (unknown shape)."; null }
        }
    }.take(200)

    /**
     * Reads `parts`. They must be in order and cover the whole route without gaps or overlaps; anything else is ignored as a
     * whole (noted in [skipped]) and the route counts as one part, so a bad split never hides spots.
     */
    fun parts(v: Any?, routeSize: Int, skipped: MutableList<String>): List<MissionPart> {
        val list = v as? List<*> ?: return emptyList()
        if (list.isEmpty()) return emptyList()
        val parts = list.mapIndexed { i, x ->
            val m = x as? Map<*, *> ?: run { skipped += "The battery parts aren't readable, so the route is shown as one part."; return emptyList() }
            val from = dbl(m["from"])?.toInt(); val to = dbl(m["to"])?.toInt()
            if (from == null || to == null) { skipped += "The battery parts aren't readable, so the route is shown as one part."; return emptyList() }
            val e = m["estimate"] as? Map<*, *>
            MissionPart(i, str(m["name"]) ?: "Part ${i + 1}", from, to,
                e?.let { MissionPartEstimate(dbl(it["distanceM"])?.takeIf { d -> d >= 0 }, dbl(it["flightTimeS"])?.takeIf { d -> d >= 0 }, dbl(it["photos"])?.toInt()?.takeIf { d -> d >= 0 }) })
        }
        var next = 0
        for (p in parts) {
            if (p.from != next || p.to < p.from) { skipped += "The battery parts don't cover the route in order, so it's shown as one part."; return emptyList() }
            next = p.to + 1
        }
        if (next != routeSize) { skipped += "The battery parts don't cover the whole route, so it's shown as one part."; return emptyList() }
        return parts
    }

    fun pano(v: Any?): MissionPano? {
        val m = v as? Map<*, *> ?: return null
        val g = str(m["group"]) ?: return null
        val shot = dbl(m["shot"])?.toInt() ?: return null
        val of = dbl(m["of"])?.toInt() ?: return null
        return if (of >= 1 && shot >= 1 && shot <= of) MissionPano(g, shot, of) else null
    }

    private fun pt(p: LatLon) = linkedMapOf<String, Any?>("lat" to p.lat, "lon" to p.lon)

    fun write(p: MissionPoi): Map<String, Any?> = linkedMapOf("id" to p.id, "name" to p.name, "lat" to p.position.lat, "lon" to p.position.lon, "groundM" to p.groundM, "heightM" to p.heightM)

    fun write(z: MissionZone): Map<String, Any?> = linkedMapOf<String, Any?>("id" to z.id, "name" to z.name, "kind" to z.kind.json, "shape" to if (z.circle) "circle" else "polygon").apply {
        if (z.circle) { put("center", pt(z.center!!)); put("radiusM", z.radiusM) } else put("polygon", z.polygon.map { pt(it) })
        put("floorM", z.floorM); put("ceilingM", z.ceilingM)
    }

    fun write(p: MissionPart): Map<String, Any?> = linkedMapOf<String, Any?>("index" to p.index, "name" to p.name, "from" to p.from, "to" to p.to).apply {
        p.estimate?.let { e -> put("estimate", linkedMapOf<String, Any?>("distanceM" to e.distanceM, "flightTimeS" to e.flightTimeS, "photos" to e.photos)) }
    }

    /** True when [spot] is a turn-and-shoot spot after [prev]: within [TURN_SPOT_M] across and up or down. */
    fun isTurnSpot(prev: ScanSpot?, spot: ScanSpot): Boolean =
        prev != null && Geo.distanceM(prev.position, spot.position) <= TURN_SPOT_M && abs(prev.heightM - spot.heightM) <= TURN_SPOT_M

    fun isTurnSpot(prev: MissionWaypoint?, w: MissionWaypoint): Boolean =
        prev != null && Geo.distanceM(prev.position, w.position) <= TURN_SPOT_M && abs(prev.altM - w.altM) <= TURN_SPOT_M
}

/** Parts as the screens use them: the file's own, or the whole route as one part. */
val Mission.partsOrWhole: List<MissionPart>
    get() = parts.ifEmpty { listOf(MissionPart(0, "Whole route", 0, route.size - 1)) }

/** The part spot [i] (0-based) belongs to. */
fun Mission.partOf(i: Int): MissionPart = partsOrWhole.firstOrNull { i in it } ?: partsOrWhole.last()

/** The POI a spot faces, or null. */
fun Mission.poiOf(w: MissionWaypoint): MissionPoi? = w.poiId?.let { id -> pois.firstOrNull { it.id == id } }

/**
 * The app's own time for one part, flown as automated legs (the first leg from the spot before the part, or the takeoff).
 * Same pace and per-leg allowance as [Mission.appTimeS].
 */
fun Mission.partTimeS(p: MissionPart): Double {
    val start = if (p.from == 0) takeoff.position to 0.0 else route[p.from - 1].let { it.position to it.altM }
    val pts = listOf(start) + route.subList(p.from, p.to + 1).map { it.position to it.altM }
    var s = 0.0
    for ((a, b) in pts.zipWithNext()) {
        val across = Geo.distanceM(a.first, b.first) / LegSupervisor.SPEED_MS
        val dh = abs(b.second - a.second)
        s += if (dh > LegSupervisor.ARRIVE_HEIGHT_M) across + dh / LegSupervisor.CLIMB_MS else maxOf(across, dh / LegSupervisor.CLIMB_MS)
    }
    val spots = route.subList(p.from, p.to + 1)
    return s + spots.size * MissionCheck.SECONDS_PER_LEG + spots.sumOf { it.hoverSeconds }
}

/** "Part 2 of 3 · spots 42–80" or "One part · 120 spots". */
fun Mission.partWords(p: MissionPart): String =
    if (parts.isEmpty()) "One part · ${route.size} spots" else "Part ${p.index + 1} of ${parts.size} · spots ${p.from + 1}–${p.to + 1}"

object MissionPois {
    /**
     * POIs as AR pins. Their height above where the drone took off: from the POI's ground and the takeoff ground when both
     * are known (the planned takeoff's, moved by [offsetM] as the takeoff check decided), otherwise the aim height alone with
     * the pin marked as a guess.
     */
    fun arPins(m: Mission, offsetM: Double = 0.0, colorHex: String = "#FF8A3D"): List<ArPin> = m.pois.map { p ->
        val tg = m.takeoff.groundM
        val known = p.groundM != null && tg != null
        val h = if (known) p.groundM!! - tg!! + p.heightM + offsetM else p.heightM
        ArPin("poi-${p.id}", p.name, p.position, h, known, colorHex)
    } + m.zones.mapNotNull { zone ->
        zone.labelAt()?.let { ArPin("plan-zone-${zone.id}", zone.mapLabel, it, 0.0, false, "#FFAE49") }
    }

    /** "Faces Adit" for a spot that aims at a POI. */
    fun facing(m: Mission, i: Int): String? = m.route.getOrNull(i)?.let { m.poiOf(it) }?.let { "Faces ${it.name}" }
}

/** Short words for a pano shot. */
fun MissionPano.words(): String = String.format(Locale.US, "Panorama shot %d of %d", shot, of)
