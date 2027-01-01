package com.dronesurvey.core

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/*
 * Mission files from the Windows planner (feature fork): `.dsmission`, UTF-8 JSON, contract in docs/MISSION_FORMAT.md.
 *
 * The planner only plans. Opening a mission flies nothing: the app checks it, shows it, and turns its waypoints into the
 * spots of a guided route. Each spot is then either flown by hand with the Lead me card, or one reviewed leg at a time
 * through the automated-sticks supervisor (docs/AUTO_STICKS.md) with every lock unchanged. Nothing in a mission file can
 * switch a lock off, raise a limit or skip a review; a waypoint outside the app's limits is refused, never quietly moved.
 */

/** Something wrong with a mission file, worded for the pilot. */
class MissionException(message: String) : Exception(message)

/** What to do on arrival at a waypoint. The app shows these to the pilot; it never presses the shutter or record itself. */
enum class MissionActionType(val json: String, val label: String) {
    PHOTO("photo", "take a photo"),
    HOVER("hover", "hover"),
    VIDEO_START("videoStart", "start video"),
    VIDEO_STOP("videoStop", "stop video"),
    /** Tilt the gimbal before the next action (MISSION_FORMAT.md additions). Shown to the pilot like the others. */
    GIMBAL("gimbal", "tilt the camera"),
}

data class MissionAction(val type: MissionActionType, val seconds: Double? = null, val pitchDeg: Double? = null) {
    val label: String get() = when {
        type == MissionActionType.HOVER && seconds != null -> String.format(Locale.US, "hover %.0f s", seconds)
        type == MissionActionType.GIMBAL && pitchDeg != null -> String.format(Locale.US, "tilt the camera to %.0f°", pitchDeg)
        else -> type.label
    }
}

data class MissionTakeoff(val position: LatLon, val groundM: Double?)

data class MissionSettings(
    val speedMps: Double = 3.0,
    val terrainFollow: Boolean = false,
    val elevationSource: String? = null,
    /** "hover" (default) or "returnHome". The app always leaves the drone hovering for the pilot. */
    val finishAction: String = "hover",
    /** Longest straight leg the planner allowed (longer legs were split), or null when the file doesn't say. */
    val maxLegM: Double? = null,
    /** Safe start height above the takeoff, metres: spot 1 is a climb straight above the takeoff. Null: off or not said. */
    val safeStartM: Double? = null,
    /** True when the file (or the field builder) said what the safe start is, so null means off and is written as null. */
    val safeStartSaid: Boolean = false,
    /** Above-obstacles heights (core/SurfaceHeights.kt), or null when the file has none of those settings. Flying is unchanged. */
    val surface: MissionSurface? = null,
)

/** The planner's own estimate, for display only. */
data class MissionEstimate(val distanceM: Double? = null, val flightTimeS: Double? = null, val photos: Int? = null, val batteries: Int? = null)

/** One spot of the route. [altM] is above the planned takeoff point: what the drone measures and what the app flies. */
data class MissionWaypoint(
    val index: Int,
    val position: LatLon,
    val altM: Double,
    val aglM: Double? = null,
    val groundM: Double? = null,
    /** Speed for the leg that arrives here. */
    val speedMps: Double,
    /** Null: face the direction of travel. */
    val headingDeg: Double? = null,
    val gimbalPitchDeg: Double = -90.0,
    val actions: List<MissionAction> = emptyList(),
    val item: Int? = null,
    /** The POI this spot's heading and tilt were worked out to face (MISSION_FORMAT.md additions), or null. */
    val poiId: String? = null,
    /** Index into [Mission.parts], or null when the file doesn't say. */
    val part: Int? = null,
    /** One photo of a panorama, or null. */
    val pano: MissionPano? = null,
    /** Above-obstacles mode: highest surface near this spot, metres above sea level (null: unknown or not given), and its source id. */
    val surfaceM: Double? = null,
    val surfaceSource: String? = null,
    /** The planner's "Stop here": the drone stops at this waypoint even with nothing to do there (MISSION_FORMAT.md). */
    val stop: Boolean = false,
) {
    val takesPhoto: Boolean get() = actions.any { it.type == MissionActionType.PHOTO }
    val hoverSeconds: Double get() = actions.filter { it.type == MissionActionType.HOVER }.sumOf { it.seconds ?: 0.0 }
    val actionsLabel: String get() = if (actions.isEmpty()) "no action" else actions.joinToString(", ") { it.label }
}

/** A shape the route was built from. Kept whole so the planner can open the file again; the app only draws it. */
data class MissionItem(val type: String, val name: String, val raw: Map<String, Any?>)

/** Something to draw for a plan item. */
sealed class MissionShape(val itemName: String) {
    class Line(name: String, val points: List<LatLon>) : MissionShape(name)
    class Area(name: String, val ring: List<LatLon>) : MissionShape(name)
}

data class Mission(
    val version: Int,
    val name: String,
    val createdBy: String? = null,
    val createdAt: String? = null,
    /** Null when the file names a drone this app doesn't know ([droneName] says which). */
    val drone: DroneModel?,
    val droneName: String,
    val takeoff: MissionTakeoff,
    val settings: MissionSettings = MissionSettings(),
    val estimate: MissionEstimate? = null,
    val route: List<MissionWaypoint>,
    val items: List<MissionItem> = emptyList(),
    /** One line per action the app didn't know and left out. */
    val skipped: List<String> = emptyList(),
    /** Points of interest, the pilot's own planning zones and the battery parts (MISSION_FORMAT.md additions). */
    val pois: List<MissionPoi> = emptyList(),
    val zones: List<MissionZone> = emptyList(),
    /** As the file gives them; [partsOrWhole] is what the screens use. */
    val parts: List<MissionPart> = emptyList(),
    val planningExceptions: List<String> = emptyList(),
    /** Power lines the route crosses, as the planner worked them out (docs/POWER_LINES.md). Shown only; flying is unchanged. */
    val powerLines: List<MissionPowerLine> = emptyList(),
    /**
     * What the path checks found wrong or didn't know when a second phone's path became this mission ([PathCheck.forReview]).
     * Words for the review only: nothing may be decided from them, and there is never an "OK" among them.
     */
    val pathChecks: List<String> = emptyList(),
) {
    /** Straight-line length from the planned takeoff through every waypoint in order, metres. */
    val distanceM: Double get() = (listOf(takeoff.position) + route.map { it.position }).zipWithNext { a, b -> Geo.distanceM(a, b) }.sum()

    /** The app's own time for flying it, at the pilot's Top speed and feel ([FlightPace]); see [timeS]. */
    val appTimeS: Double get() = timeS(FlightPace.topMs, FlightPace.feel)

    /**
     * The app's own time for flying waypoints [from]..[to] the way it does: fluid runs at [topMs] (or a waypoint's slower planned
     * speed), climbing or coming down on the way at the [feel]'s rate, and at each stop (a waypoint that asks for something, or
     * the end of a part) the slow-down and speed-up plus [MissionCheck.SECONDS_PER_STOP], and every hover.
     */
    fun timeS(topMs: Double = AutoSpeed.DEFAULT_MS, feel: FlightFeel = FlightFeel.NORMAL, from: Int = 0, to: Int = route.lastIndex): Double {
        if (route.isEmpty() || from > to) return 0.0
        val start = if (from == 0) takeoff.position to 0.0 else route[from - 1].let { it.position to it.altM }
        var s = 0.0
        var at = start
        for (i in from..to) {
            val w = route[i]
            val v = minOf(topMs, w.speedMps.takeIf { it > 0 } ?: topMs).coerceAtLeast(AutoSpeed.MIN_MS)
            s += maxOf(Geo.distanceM(at.first, w.position) / v, abs(w.altM - at.second) / feel.verticalMs)
            if (!MissionRoute.flyThrough(this, i)) s += v / feel.accelMs2 + MissionCheck.SECONDS_PER_STOP
            at = w.position to w.altM
        }
        return s + route.subList(from, to + 1).sumOf { it.hoverSeconds }
    }

    val photos: Int get() = route.count { it.takesPhoto }

    /** Every shape to draw: the plan items' own outlines. Items the app can't read are left out. */
    fun shapes(): List<MissionShape> = items.mapNotNull { MissionFormat.shapeOf(it) }
}

/** Reading and writing `.dsmission` files (docs/MISSION_FORMAT.md, version 1). */
object MissionFormat {
    const val FORMAT = "dronesurvey-mission"
    const val VERSION = 1
    const val EXTENSION = "dsmission"
    /** Big enough for a 2000-waypoint mission with its plan; anything larger is not a planner file. */
    const val MAX_BYTES = 10L * 1024 * 1024
    const val MAX_WAYPOINTS = ScanPlanner.MAX_SPOTS

    /** Reads a mission; throws [MissionException] with a plain reason when the file can't be used. */
    fun parse(text: String): Mission {
        if (text.length > MAX_BYTES) throw MissionException("That file is too big to be a mission.")
        val root = try { MissionJson.parse(text.removePrefix("\uFEFF")) } catch (e: MissionJson.JsonError) {
            throw MissionException("That file isn't a readable mission (${e.message}).")
        }
        val o = root as? Map<*, *> ?: throw MissionException("That file isn't a DroneSurvey mission.")
        if (o["format"] != FORMAT) throw MissionException("That file isn't a DroneSurvey mission (its format isn't \"$FORMAT\").")
        val v = o["version"] as? Number ?: throw MissionException("The mission has no version number.")
        val version = v.toDouble()
        if (version != Math.floor(version) || version < 1) throw MissionException("The mission's version number isn't valid.")
        if (version > VERSION) throw MissionException("This mission was saved by a newer planner (version ${version.toInt()}). Update the app to open it.")

        val name = (o["name"] as? String)?.trim()?.take(120)?.ifEmpty { null } ?: "Untitled mission"
        val droneName = (o["drone"] as? String) ?: ""
        val drone = DroneModel.entries.firstOrNull { it.known && it.name == droneName }

        val to = o["takeoff"] as? Map<*, *> ?: throw MissionException("The mission has no takeoff point.")
        val takeoff = MissionTakeoff(position(to) ?: throw MissionException("The mission's takeoff point has no valid position."), num(to, "groundM", "The takeoff point's ground height"))

        val st = o["settings"] as? Map<*, *>
        val defSpeed = st?.let { num(it, "speedMps", "The default speed") } ?: 3.0
        if (defSpeed <= 0) throw MissionException("The mission's default speed isn't valid.")
        val maxLeg = st?.let { num(it, "maxLegM", "The longest leg setting") }?.takeIf { it > 0 }
        val settings = MissionSettings(defSpeed, st?.get("terrainFollow") == true, st?.get("elevationSource") as? String,
            (st?.get("finishAction") as? String)?.takeIf { it == "returnHome" } ?: "hover", maxLeg,
            (st?.get("safeStartM") as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0 }, st?.containsKey("safeStartM") == true,
            surface = MissionSurface.read(st))

        val est = (o["estimate"] as? Map<*, *>)?.let { e ->
            MissionEstimate((e["distanceM"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 }, (e["flightTimeS"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 },
                (e["photos"] as? Number)?.toInt()?.takeIf { it >= 0 }, (e["batteries"] as? Number)?.toInt()?.takeIf { it >= 0 })
        }

        val r = o["route"] as? List<*> ?: throw MissionException("The mission has no route.")
        if (r.isEmpty()) throw MissionException("The mission's route is empty.")
        if (r.size > MAX_WAYPOINTS) throw MissionException("The mission has ${r.size} waypoints; the app takes at most $MAX_WAYPOINTS.")
        val skipped = ArrayList<String>()
        val route = r.mapIndexed { i, w -> waypoint(i, w, defSpeed, skipped) }

        val items = ((o["plan"] as? Map<*, *>)?.get("items") as? List<*>).orEmpty().mapIndexedNotNull { i, it ->
            val m = it as? Map<*, *> ?: return@mapIndexedNotNull null
            @Suppress("UNCHECKED_CAST")
            MissionItem(m["type"] as? String ?: "", (m["name"] as? String)?.take(80) ?: "Shape ${i + 1}", m.mapKeys { k -> k.key.toString() } as Map<String, Any?>)
        }
        val pois = MissionExtras.pois(o["pois"], skipped)
        val zones = MissionExtras.zones(o["zones"], skipped)
        val parts = MissionExtras.parts(o["parts"], route.size, skipped)
        val (powerLines, linesNote) = MissionPowerLines.readChecked(o["powerLines"], route.size)
        if (linesNote != null) skipped += linesNote
        return Mission(version.toInt(), name, o["createdBy"] as? String, o["createdAt"] as? String, drone, droneName, takeoff, settings, est, route, items, skipped,
            pois, zones, parts, planningExceptions(st, zones), powerLines = powerLines, pathChecks = pathChecks(o))
    }

    const val MAX_PATH_CHECKS = 12
    const val MAX_PATH_CHECK_CHARS = 300
    internal const val PATH_CHECKS_DAMAGED = "Unknown · Path checks: Some of the second phone's path checks couldn't be read. Check the ground along the route yourself."
    private val UNPRINTABLE = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]+")
    private val PATH_CHECK_STARTS = CheckStatus.entries.filter { it != CheckStatus.OK }.map { "${it.label} · " }

    /**
     * Reads `pathChecks`. No field: nothing to show. Anything else that isn't a clean list of problem, caution or unknown lines
     * shows what could be read plus [PATH_CHECKS_DAMAGED], so damage never reads as fine.
     */
    private fun pathChecks(o: Map<*, *>): List<String> {
        if (!o.containsKey("pathChecks")) return emptyList()
        val raw = (o["pathChecks"] as? List<*>).orEmpty()
        val lines = raw.take(MAX_PATH_CHECKS).mapNotNull { x ->
            (x as? String)?.replace(UNPRINTABLE, " ")?.trim()?.takeIf { s -> PATH_CHECK_STARTS.any { s.startsWith(it) } }
        }
        val whole = raw.isNotEmpty() && lines.size == raw.size && lines.all { it.length <= MAX_PATH_CHECK_CHARS }
        return (lines.map { it.take(MAX_PATH_CHECK_CHARS) } + if (whole) emptyList() else listOf(PATH_CHECKS_DAMAGED)).distinct()
    }

    /**
     * One line per planner override: what was overridden (a zone by its kind and name, else the planner's id), the note the
     * planner kept of what the route did there, and the pilot's own reason. Shown in the review; grants nothing.
     */
    internal fun planningExceptions(st: Map<*, *>?, zones: List<MissionZone>): List<String> =
        (st?.get("ignoredObstacles") as? List<*>)?.filterIsInstance<String>()?.distinct()?.map { id ->
            val note = ((st["obstacleOverrideNotes"] as? Map<*, *>)?.get(id) as? String)?.take(200)
            val reason = ((st["overrideReasons"] as? Map<*, *>)?.get(id) as? String)?.replace('\n', ' ')?.trim()?.take(200)?.ifEmpty { null }
            val zone = if (id.startsWith("zone:")) zones.firstOrNull { "zone:${it.id}" == id } else null
            // The planner's zone note already starts with the zone's kind and name.
            val head = when {
                zone != null && note?.startsWith("${zone.kind.label} zone") == true -> null
                zone != null -> "${zone.kind.label} zone \"${zone.name.take(60)}\""
                else -> id.take(100)
            }
            listOfNotNull(head, note, reason?.let { "Your reason: $it" }).joinToString(" · ")
        }.orEmpty()

    private fun waypoint(i: Int, w: Any?, defSpeed: Double, skipped: MutableList<String>): MissionWaypoint {
        val n = i + 1
        val m = w as? Map<*, *> ?: throw MissionException("Waypoint $n isn't readable.")
        if (m["lat"] == null || m["lon"] == null) throw MissionException("Waypoint $n has no position.")
        val pos = position(m) ?: throw MissionException("Waypoint $n's position is out of range.")
        val alt = num(m, "altM", "Waypoint $n's height") ?: throw MissionException("Waypoint $n has no height above takeoff (altM).")
        val speed = num(m, "speedMps", "Waypoint $n's speed") ?: defSpeed
        if (speed <= 0) throw MissionException("Waypoint $n's speed isn't valid.")
        val heading = num(m, "headingDeg", "Waypoint $n's heading")
        if (heading != null && (heading < 0 || heading > 360)) throw MissionException("Waypoint $n's heading is out of range (0 to 360).")
        val pitch = num(m, "gimbalPitchDeg", "Waypoint $n's gimbal tilt") ?: -90.0
        if (pitch < -90 || pitch > 0) throw MissionException("Waypoint $n's gimbal tilt is out of range (-90 to 0).")
        val actions = ArrayList<MissionAction>()
        (m["actions"] as? List<*>).orEmpty().forEach { a ->
            val am = a as? Map<*, *>
            val type = am?.get("type") as? String
            val known = MissionActionType.entries.firstOrNull { it.json == type }
            when {
                known == null -> skipped += "Waypoint $n: skipped an action the app doesn't know (${type?.let { "\"${it.take(30)}\"" } ?: "no type"})."
                known == MissionActionType.GIMBAL -> {
                    val pd = (am?.get("pitchDeg") as? Number)?.toDouble()
                    if (pd == null || !pd.isFinite() || pd < -90 || pd > 0) skipped += "Waypoint $n: skipped a camera tilt with no usable angle (-90 to 0)."
                    else actions += MissionAction(known, pitchDeg = pd)
                }
                known == MissionActionType.HOVER -> {
                    val s = (am?.get("seconds") as? Number)?.toDouble()
                    if (s == null || !s.isFinite() || s < 0 || s > 600) skipped += "Waypoint $n: skipped a hover with no usable time."
                    else actions += MissionAction(known, s)
                }
                else -> actions += MissionAction(known)
            }
        }
        val item = (m["item"] as? Number)?.toInt()
        val poiId = (m["poiId"] as? String)?.take(80)
        val part = (m["part"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 && it == Math.floor(it) }?.toInt()
        return MissionWaypoint(i, pos, alt, num(m, "aglM", "Waypoint $n's height above ground"), num(m, "groundM", "Waypoint $n's ground height"),
            speed, heading, pitch, actions, item, poiId, part, MissionExtras.pano(m["pano"]),
            surfaceM = MissionSurface.num(m["surfaceM"]), surfaceSource = (m["surfaceSource"] as? String)?.take(80), stop = m["stop"] == true)
    }

    internal fun position(m: Map<*, *>): LatLon? {
        val lat = (m["lat"] as? Number)?.toDouble() ?: return null
        val lon = (m["lon"] as? Number)?.toDouble() ?: return null
        if (!lat.isFinite() || !lon.isFinite() || lat < -90 || lat > 90 || lon < -180 || lon > 180) return null
        return LatLon(lat, lon)
    }

    /** A number field: null when absent or null; an error when present but not a finite number. */
    private fun num(m: Map<*, *>, key: String, what: String): Double? {
        val v = m[key] ?: return null
        val d = (v as? Number)?.toDouble() ?: throw MissionException("$what isn't a number.")
        if (!d.isFinite()) throw MissionException("$what isn't a usable number.")
        return d
    }

    /** Writes a mission back as JSON in the contract's layout. Plan items go back exactly as they were read. */
    fun write(m: Mission): String {
        fun ll(p: LatLon) = linkedMapOf<String, Any?>("lat" to p.lat, "lon" to p.lon)
        val root = linkedMapOf<String, Any?>(
            "format" to FORMAT, "version" to m.version, "name" to m.name,
        )
        m.createdBy?.let { root["createdBy"] = it }
        m.createdAt?.let { root["createdAt"] = it }
        root["drone"] = m.droneName
        root["takeoff"] = ll(m.takeoff.position).apply { put("groundM", m.takeoff.groundM) }
        root["settings"] = linkedMapOf<String, Any?>("speedMps" to m.settings.speedMps, "terrainFollow" to m.settings.terrainFollow,
            "elevationSource" to m.settings.elevationSource, "finishAction" to m.settings.finishAction).apply { m.settings.maxLegM?.let { put("maxLegM", it) }; if (m.settings.safeStartM != null || m.settings.safeStartSaid) put("safeStartM", m.settings.safeStartM); m.settings.surface?.let { putAll(it.raw) } }
        m.estimate?.let { e -> root["estimate"] = linkedMapOf<String, Any?>("distanceM" to e.distanceM, "flightTimeS" to e.flightTimeS, "photos" to e.photos, "batteries" to e.batteries) }
        root["route"] = m.route.map { w ->
            linkedMapOf<String, Any?>("index" to w.index, "lat" to w.position.lat, "lon" to w.position.lon, "altM" to w.altM, "aglM" to w.aglM, "groundM" to w.groundM,
                "speedMps" to w.speedMps, "headingDeg" to w.headingDeg, "gimbalPitchDeg" to w.gimbalPitchDeg,
                "actions" to w.actions.map { a -> linkedMapOf<String, Any?>("type" to a.type.json).apply {
                    if (a.type == MissionActionType.HOVER) put("seconds", a.seconds)
                    if (a.type == MissionActionType.GIMBAL) put("pitchDeg", a.pitchDeg)
                } },
                "item" to w.item).apply {
                w.poiId?.let { put("poiId", it) }
                w.part?.let { put("part", it) }
                if (w.stop) put("stop", true)
                w.pano?.let { put("pano", linkedMapOf<String, Any?>("group" to it.group, "shot" to it.shot, "of" to it.of)) }
                if (m.settings.surface != null || w.surfaceM != null) { put("surfaceM", w.surfaceM); put("surfaceSource", w.surfaceSource) }
            }
        }
        if (m.pois.isNotEmpty()) root["pois"] = m.pois.map { MissionExtras.write(it) }
        if (m.zones.isNotEmpty()) root["zones"] = m.zones.map { MissionExtras.write(it) }
        if (m.parts.isNotEmpty()) root["parts"] = m.parts.map { MissionExtras.write(it) }
        if (m.powerLines.isNotEmpty()) root["powerLines"] = m.powerLines.map { MissionPowerLines.write(it) }
        if (m.pathChecks.isNotEmpty()) root["pathChecks"] = m.pathChecks
        root["plan"] = linkedMapOf<String, Any?>("items" to m.items.map { it.raw })
        return MissionJson.write(root)
    }

    /** The outline to draw for one plan item, or null when its fields can't be read. */
    fun shapeOf(it: MissionItem): MissionShape? {
        fun pt(v: Any?): LatLon? = (v as? Map<*, *>)?.let { position(it) }
        fun pts(v: Any?): List<LatLon> = (v as? List<*>).orEmpty().mapNotNull { pt(it) }
        val r = it.raw
        return when (it.type) {
            "waypoints" -> pts(r["points"]).takeIf { p -> p.size >= 2 }?.let { p -> MissionShape.Line(it.name, p) }
            "grid" -> pts(r["polygon"]).takeIf { p -> p.size >= 3 }?.let { p -> MissionShape.Area(it.name, p) }
            "orbit" -> {
                val c = pt(r["center"]) ?: return null
                val rad = (r["radiusM"] as? Number)?.toDouble()?.takeIf { d -> d.isFinite() && d > 0 && d < 5000 } ?: return null
                MissionShape.Area(it.name, (0 until 48).map { k -> Geo.destination(c, k * 7.5, rad) })
            }
            "patrol" -> {
                val p = pts(r["path"])
                when {
                    p.size < 2 -> null
                    r["closed"] == true && p.size >= 3 -> MissionShape.Area(it.name, p)
                    else -> MissionShape.Line(it.name, p)
                }
            }
            "facade" -> {
                val a = pt(r["start"]) ?: return null
                val b = pt(r["end"]) ?: return null
                MissionShape.Line(it.name, listOf(a, b))
            }
            else -> null
        }
    }
}

/** The checks shown before anything can fly (contract, "What the drone app does with it", step 3). */
object MissionCheck {
    /** Takeoff this far from the drone's home point: heights would be off. */
    const val TAKEOFF_HOME_M = 30.0
    /** The highest a waypoint may be above takeoff: 120 m. Low waypoints are the pilot's call (no floor since Dec 31). */
    const val MAX_ALT_M = 120.0
    /** The automated-sticks ceiling; legs never fly faster (each flies at its planned speed or the pilot's top speed, whichever is lower). */
    const val SPEED_CAP_MS = StickCommand.CEILING_MS
    /** Hold, 5-second warning, turn, brake and settle, per leg (an estimate for the time shown). */
    const val SECONDS_PER_LEG = 15.0
    /** At a stop: settle, the photo, the next run's 1-second hold and 5-second warning (an estimate for the time shown). */
    const val SECONDS_PER_STOP = 8.0
    internal const val NO_HOME = "The drone hasn't recorded a home point yet, so the planned takeoff can't be checked. Every height in this mission is measured from the planned takeoff."

    /**
     * Every warning for [m], in order: takeoff against the drone's [home] point, a suggested path's failed checks, heights
     * outside the band, speeds over the cap, a different drone than planned ([connected]; null or the demo drone: not checked), legs too long for one
     * automated leg, a return-home finish, and every action that was skipped.
     */
    fun warnings(m: Mission, home: LatLon?, connected: DroneModel?): List<String> {
        val w = ArrayList<String>()
        for (exception in m.planningExceptions) {
            val look = if (exception.contains(" zone \"")) "Check the zone on site." else "Inspect the crossing."
            w += "Planning exception · $exception. $look This planner note grants no flight permission."
        }
        if (home == null || !home.valid) w += NO_HOME
        else {
            val d = Geo.distanceM(home, m.takeoff.position)
            if (d > TAKEOFF_HOME_M) w += "The planned takeoff is ${Units.ft(d)} from the drone's home point (more than ${Units.ft(TAKEOFF_HOME_M)}). " +
                "Heights are measured from the planned takeoff, so they would be off by the difference in ground height."
        }
        w += m.pathChecks.map { "Second phone's path, checked when it was suggested · $it" }
        val high = m.route.filter { it.altM > MAX_ALT_M }
        if (high.isNotEmpty()) w += "${spots(high)} above ${Units.ft(MAX_ALT_M)} (120 m) above takeoff. The app's ceiling is 400 ft: a leg above it is refused, never lowered."
        val fastest = (m.route.map { it.speedMps } + m.settings.speedMps).max()
        // the drone that will fly it: the connected one, else the one it was planned for
        val flyer = connected?.takeIf { it.known } ?: m.drone
        val cap = flyer?.let { AutoSpeed.maxMs(it) } ?: SPEED_CAP_MS
        val who = flyer?.let { "the ${it.short}'s top" } ?: "the app's cap"
        if (fastest > cap + 1e-9) w += "The mission asks for up to ${Units.mph(fastest)}. Automated legs are slowed to $who of ${Units.mph(cap)} (${Units.ms(cap)}), so it will take longer than planned."
        if (m.drone == null) w += "The mission was planned for a drone this app doesn't know (${m.droneName.ifEmpty { "none named" }.take(30)}). Photo spacing may not suit your camera."
        else if (connected != null && connected.known && connected != m.drone)
            w += "The mission was planned for a ${m.drone.label}, but a ${connected.label} is connected. Photo spacing, overlap and flight time were worked out for the other drone."
        val long = m.route.zipWithNext().filter { (a, b) -> Geo.distanceM(a.position, b.position) > LegSupervisor.MAX_LEG_M }
        if (long.isNotEmpty()) w += "${long.size} leg${if (long.size == 1) " is" else "s are"} longer than ${Units.ft(LegSupervisor.MAX_LEG_M)} (first: to waypoint ${long.first().second.index + 1}). " +
            "An automated leg is ${Units.ft(LegSupervisor.MAX_LEG_M)} at most in this build, so fly those by hand."
        if (m.settings.finishAction == "returnHome") w += "The plan asks to return home at the end. The app leaves the drone hovering after the last waypoint; you fly it home."
        w += m.skipped
        return w
    }

    private fun spots(list: List<MissionWaypoint>): String {
        val nums = list.take(6).joinToString(", ") { (it.index + 1).toString() } + if (list.size > 6) " and ${list.size - 6} more" else ""
        return if (list.size == 1) "Waypoint $nums is" else "Waypoints $nums are"
    }
}

/** Turns a mission into the spots of a guided route, so the scan guide and the One leg card can use it unchanged. */
object MissionRoute {
    /** How far the flight boundary reaches past the takeoff point and every waypoint. */
    const val BOUNDARY_M = 10.0

    /**
     * The flight boundary a leg must stay inside: the outline around the planned takeoff and every waypoint, widened by
     * [BOUNDARY_M] (more than a leg's braking room). Always a real polygon, even for a single waypoint.
     */
    fun boundary(m: Mission): List<LatLon> {
        val origin = m.takeoff.position
        val pts = ArrayList<Pair<Double, Double>>()
        for (p in listOf(origin) + m.route.map { it.position }) {
            val (e, n) = Geo.toEastNorth(origin, p)
            for (k in 0 until 12) { val a = k * PI / 6; pts += (e + BOUNDARY_M * cos(a)) to (n + BOUNDARY_M * sin(a)) }
        }
        return hull(pts).map { (e, n) -> Geo.fromEastNorth(origin, e, n) }
    }

    /**
     * One guided-route spot per waypoint: height above takeoff, heading (travel direction when the file has none), tilt.
     * [heightOffsetM] is added to every height: the difference between the planned takeoff's ground and the ground where the
     * drone really took off (core/TakeoffShift.kt), 0 when they're the same or unknown.
     */
    fun spots(m: Mission, heightOffsetM: Double = 0.0): List<ScanSpot> = m.route.mapIndexed { i, w ->
        val from = if (i == 0) m.takeoff.position else m.route[i - 1].position
        val travel = when {
            Geo.distanceM(from, w.position) >= 1.0 -> Geo.bearingDeg(from, w.position)
            i + 1 < m.route.size -> Geo.bearingDeg(w.position, m.route[i + 1].position)
            else -> 0.0
        }
        ScanSpot(
            index = i,
            // straight down, the heading only turns the picture, as in a scan's straight-down pass
            pass = if (w.gimbalPitchDeg <= -85.0) ScanPass.NADIR else ScanPass.WAYPOINT,
            line = w.item ?: 0, position = w.position, heightM = w.altM + heightOffsetM, aboveGroundM = w.aglM ?: w.altM,
            yawDeg = Geo.norm360(w.headingDeg ?: travel), pitchDeg = w.gimbalPitchDeg,
            groundKnown = w.groundM != null && m.takeoff.groundM != null, speedMs = w.speedMps, flyThrough = flyThrough(m, i),
        )
    }

    /**
     * Whether a fluid run flies through waypoint [i] without stopping: it asks for nothing (no action, no panorama, no "Stop
     * here"), and the next waypoint exists, is in the same battery part and isn't on the same spot (a turn-and-shoot there
     * needs the drone stopped first).
     */
    fun flyThrough(m: Mission, i: Int): Boolean {
        val w = m.route[i]
        val next = m.route.getOrNull(i + 1) ?: return false
        return !w.stop && w.actions.isEmpty() && w.pano == null && next.part == w.part &&
            Geo.distanceM(w.position, next.position) >= LegSupervisor.MIN_LEG_M
    }

    /**
     * The mission as a guided-route plan. Heights are never re-measured by the scan: the planner already measured them from its
     * takeoff. [heightOffsetM] moves them all only when the pilot's takeoff decision says so (core/TakeoffShift.kt).
     */
    fun plan(m: Mission, heightOffsetM: Double = 0.0): ScanPlan = ScanPlan(
        area = boundary(m),
        settings = ScanSettings(pattern = ScanPattern.MAP, model = m.drone ?: DroneModel.MAVIC_AIR_2),
        spots = spots(m, heightOffsetM),
        lineBearingDeg = 0.0,
        // no home point is passed here, so its line says nothing; the takeoff check covers it
        warnings = MissionCheck.warnings(m, null, null) - MissionCheck.NO_HOME,
        refGroundM = null,
    )

    /** Convex hull (monotone chain), counter-clockwise. */
    private fun hull(p: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        val s = p.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        if (s.size < 3) return s
        fun cross(o: Pair<Double, Double>, a: Pair<Double, Double>, b: Pair<Double, Double>) = (a.first - o.first) * (b.second - o.second) - (a.second - o.second) * (b.first - o.first)
        val lower = ArrayList<Pair<Double, Double>>()
        for (q in s) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), q) <= 0) lower.removeAt(lower.size - 1); lower += q }
        val upper = ArrayList<Pair<Double, Double>>()
        for (q in s.reversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), q) <= 0) upper.removeAt(upper.size - 1); upper += q }
        return lower.dropLast(1) + upper.dropLast(1)
    }
}

/**
 * A small JSON reader and writer, so core stays free of libraries. Objects read as maps (keys in file order), arrays as
 * lists, numbers as Double (or Long when whole and written without a fraction), plus String, Boolean and null.
 */
internal object MissionJson {
    class JsonError(message: String) : Exception(message)

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.ws()
        val v = p.value(0)
        p.ws()
        if (p.i != text.length) p.fail("extra text after the end")
        return v
    }

    private class Parser(val s: String) {
        var i = 0
        fun fail(why: String): Nothing = throw JsonError("$why at character ${i + 1}")
        fun ws() { while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++ }
        fun value(depth: Int): Any? {
            if (depth > 64) fail("nested too deeply")
            if (i >= s.length) fail("unexpected end")
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else fail("unexpected '$c'")
            }
        }
        fun lit(word: String, v: Any?): Any? { if (!s.startsWith(word, i)) fail("unexpected text"); i += word.length; return v }
        fun obj(depth: Int): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++; ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws(); if (i >= s.length || s[i] != '"') fail("expected a name")
                val k = str(); ws()
                if (i >= s.length || s[i] != ':') fail("expected ':'")
                i++; ws()
                m[k] = value(depth + 1); ws()
                if (i >= s.length) fail("unexpected end")
                when (s[i]) { ',' -> i++; '}' -> { i++; return m }; else -> fail("expected ',' or '}'") }
            }
        }
        fun arr(depth: Int): List<Any?> {
            val a = ArrayList<Any?>()
            i++; ws()
            if (i < s.length && s[i] == ']') { i++; return a }
            while (true) {
                ws(); a += value(depth + 1); ws()
                if (i >= s.length) fail("unexpected end")
                when (s[i]) { ',' -> i++; ']' -> { i++; return a }; else -> fail("expected ',' or ']'") }
            }
        }
        fun str(): String {
            val b = StringBuilder()
            i++
            while (true) {
                if (i >= s.length) fail("unfinished text")
                val c = s[i++]
                when {
                    c == '"' -> return b.toString()
                    c == '\\' -> {
                        if (i >= s.length) fail("unfinished text")
                        when (val e = s[i++]) {
                            '"' -> b.append('"'); '\\' -> b.append('\\'); '/' -> b.append('/')
                            'b' -> b.append('\b'); 'f' -> b.append('\u000C'); 'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t')
                            'u' -> { if (i + 4 > s.length) fail("bad escape"); b.append(s.substring(i, i + 4).toIntOrNull(16)?.toChar() ?: fail("bad escape")); i += 4 }
                            else -> fail("bad escape '\\$e'")
                        }
                    }
                    c < ' ' -> fail("control character in text")
                    else -> b.append(c)
                }
            }
        }
        fun number(): Any {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] == '.' || s[i] == 'e' || s[i] == 'E' || s[i] == '+' || s[i] == '-')) i++
            val t = s.substring(start, i)
            if (!Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?").matches(t)) { i = start; fail("bad number") }
            return if (t.none { it == '.' || it == 'e' || it == 'E' }) (t.toLongOrNull() ?: t.toDouble()) else t.toDouble()
        }
    }

    fun write(v: Any?): String = StringBuilder().also { write(v, it, 0) }.append('\n').toString()

    private fun write(v: Any?, b: StringBuilder, indent: Int) {
        val pad = "  ".repeat(indent + 1)
        when (v) {
            null -> b.append("null")
            is String -> quote(v, b)
            is Boolean -> b.append(v)
            is Int, is Long -> b.append(v)
            is Number -> { val d = v.toDouble(); if (!d.isFinite()) b.append("null") else if (d == Math.floor(d) && abs(d) < 1e15) b.append(d.toLong()).append(".0") else b.append(d) }
            is Map<*, *> -> {
                if (v.isEmpty()) { b.append("{}"); return }
                b.append("{\n")
                v.entries.forEachIndexed { k, e -> b.append(pad); quote(e.key.toString(), b); b.append(": "); write(e.value, b, indent + 1); if (k < v.size - 1) b.append(','); b.append('\n') }
                b.append("  ".repeat(indent)).append('}')
            }
            is List<*> -> {
                if (v.isEmpty()) { b.append("[]"); return }
                b.append("[\n")
                v.forEachIndexed { k, e -> b.append(pad); write(e, b, indent + 1); if (k < v.size - 1) b.append(','); b.append('\n') }
                b.append("  ".repeat(indent)).append(']')
            }
            else -> quote(v.toString(), b)
        }
    }

    private fun quote(s: String, b: StringBuilder) {
        b.append('"')
        for (c in s) when {
            c == '"' -> b.append("\\\""); c == '\\' -> b.append("\\\\"); c == '\n' -> b.append("\\n"); c == '\r' -> b.append("\\r"); c == '\t' -> b.append("\\t")
            c < ' ' -> b.append(String.format(Locale.ROOT, "\\u%04x", c.code))
            else -> b.append(c)
        }
        b.append('"')
    }
}

/**
 * A small mission around [home] for demo mode and the emulator test: takeoff at home, five spots within about 130 ft,
 * with three things the review must warn about (one spot above 400 ft, a speed over the cap, an action the app doesn't know).
 */
object MissionDemo {
    fun sample(home: LatLon): String {
        fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)
        fun wp(i: Int, p: LatLon, alt: Double, speed: Double, heading: Double?, pitch: Double, actions: List<Map<String, Any?>>) = linkedMapOf<String, Any?>(
            "index" to i, "lat" to p.lat, "lon" to p.lon, "altM" to alt, "aglM" to alt, "groundM" to null, "speedMps" to speed,
            "headingDeg" to heading, "gimbalPitchDeg" to pitch, "actions" to actions, "item" to 0)
        val photo = listOf(linkedMapOf<String, Any?>("type" to "photo"))
        val corners = listOf(at(-20.0, 20.0), at(20.0, 20.0), at(20.0, 40.0), at(-20.0, 40.0))
        val route = listOf(
            wp(0, corners[0], 30.0, 2.0, null, -90.0, photo),
            wp(1, corners[1], 30.0, 5.0, null, -90.0, photo),
            wp(2, corners[2], 35.0, 2.0, 180.0, -45.0, listOf(linkedMapOf("type" to "hover", "seconds" to 3), linkedMapOf("type" to "photo"))),
            wp(3, corners[3], 35.0, 2.0, null, -90.0, listOf(linkedMapOf("type" to "panorama"))),
            wp(4, at(0.0, 30.0), 130.0, 2.0, null, -90.0, photo),
        )
        val root = linkedMapOf<String, Any?>(
            "format" to MissionFormat.FORMAT, "version" to 1, "name" to "Demo sample mission", "createdBy" to "DroneSurvey demo",
            "drone" to "MAVIC_AIR_2", "takeoff" to linkedMapOf<String, Any?>("lat" to home.lat, "lon" to home.lon, "groundM" to null),
            "settings" to linkedMapOf<String, Any?>("speedMps" to 2.0, "terrainFollow" to false, "finishAction" to "hover"),
            "estimate" to linkedMapOf<String, Any?>("distanceM" to 200, "flightTimeS" to 180, "photos" to 4, "batteries" to 1),
            "route" to route.mapIndexed { i, w -> w.apply { put("part", if (i < 3) 0 else 1); if (i == 2) put("poiId", "poi-1") } },
            // the format's additions (MISSION_FORMAT.md): a point of interest, a planning zone and two battery parts
            "pois" to listOf(linkedMapOf<String, Any?>("id" to "poi-1", "name" to "Demo adit", "lat" to at(0.0, 10.0).lat, "lon" to at(0.0, 10.0).lon, "groundM" to null, "heightM" to 2.0)),
            "zones" to listOf(linkedMapOf<String, Any?>("id" to "zone-1", "name" to "Demo houses", "kind" to "noFly", "shape" to "circle",
                "center" to linkedMapOf<String, Any?>("lat" to at(45.0, 0.0).lat, "lon" to at(45.0, 0.0).lon), "radiusM" to 15.0, "floorM" to null, "ceilingM" to null)),
            "parts" to listOf(linkedMapOf<String, Any?>("index" to 0, "name" to "Part 1", "from" to 0, "to" to 2), linkedMapOf<String, Any?>("index" to 1, "name" to "Part 2", "from" to 3, "to" to 4)),
            "plan" to linkedMapOf<String, Any?>("items" to listOf(linkedMapOf<String, Any?>("type" to "grid", "name" to "Demo square",
                "polygon" to corners.map { linkedMapOf<String, Any?>("lat" to it.lat, "lon" to it.lon) }))),
        )
        return MissionJson.write(root)
    }
}

/**
 * The pilot's Top speed and feel for automated flight, for the time estimates shown with a mission (the app sets them from its
 * settings). shortcut: a process-wide value rather than passed to every screen, fine while there is one pilot per phone.
 */
object FlightPace {
    @Volatile var topMs: Double = AutoSpeed.DEFAULT_MS
    @Volatile var feel: FlightFeel = FlightFeel.NORMAL
}
