package com.dronesurvey.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Field missions (feature fork): the pilot makes a mission on the phone, in the field, with taps on the map, in one of the
 * Windows planner's four modes. The route is built here (pure maths, unit-tested) and saved as an ordinary `.dsmission`
 * (docs/MISSION_FORMAT.md), then opened in the same review as a planner file, so every warning and every lock applies the
 * same way. Building a mission flies nothing.
 *
 * Heights follow the contract: altM is above the planned takeoff point. With ground heights known for the takeoff and a
 * spot, altM = ground(spot) - ground(takeoff) + aglM (terrain follow); otherwise altM = aglM and the result says so.
 */

/** The four mission modes, the same as the Windows planner's. [itemType] is the plan item written to the file. */
enum class FieldMode(val label: String, val itemType: String, val hint: String) {
    SCAN("Scan an area", "grid", "Tap the corners of the area on the map, in order around the edge."),
    ORBIT("Orbit a pin", "orbit", "Tap the map to drop the pin to circle, or use the drone's or phone's position."),
    PATROL("Patrol an area", "patrol", "Tap the outline (it closes back to the first corner) or a path (flown out and back)."),
    WAYPOINTS("Waypoint mission", "waypoints", "Tap each point in the order to fly them."),
}

/** One tapped point of a waypoint mission, with its own settings. Null height: the mission's height. */
data class FieldPoint(
    val position: LatLon,
    val aglM: Double? = null,
    /** Null: face the direction of travel. */
    val headingDeg: Double? = null,
    val gimbalPitchDeg: Double = -90.0,
    val photo: Boolean = true,
    /** Hover on arrival, seconds (0 = none). */
    val hoverS: Double = 0.0,
    val target: MissionPoi? = null,
    val pano: MissionPano? = null,
)

/** Everything the pilot set in the builder. Distances and heights in metres, overlaps in percent. */
data class FieldDraft(
    val mode: FieldMode = FieldMode.SCAN,
    val name: String = "",
    val drone: DroneModel = DroneModel.MAVIC_AIR_2,
    /** Where the drone will take off; every height is measured from here. */
    val takeoff: LatLon? = null,
    /** Scan corners, or the patrol outline / path, in tap order. */
    val points: List<LatLon> = emptyList(),
    /** Waypoint mission points. */
    val waypoints: List<FieldPoint> = emptyList(),
    /** The orbit's pin. */
    val center: LatLon? = null,
    /** Height above the ground under each spot. */
    val aglM: Double = 40.0,
    val speedMps: Double = 3.0,
    val gimbalPitchDeg: Double = -90.0,
    // scan an area
    val frontPct: Double = 80.0,
    val sidePct: Double = 70.0,
    val angleDeg: Double = 0.0,
    val treeDensityPct: Double = 0.0,
    val photoWidthPx: Int = 4000,
    // orbit a pin
    val radiusM: Double = 30.0,
    val orbitPhotos: Int = 24,
    val clockwise: Boolean = true,
    /** Height of the thing being circled, for the camera tilt. */
    val targetHeightM: Double = 0.0,
    /** Null: start on the side nearest the takeoff. */
    val startAngleDeg: Double? = null,
    val autoGimbal: Boolean = true,
    // patrol
    val closed: Boolean = true,
    val laps: Int = 1,
    /** 0 = no photos, else a photo about every this many metres. */
    val photoEveryM: Double = 0.0,
    val video: Boolean = false,
    /**
     * Safe start: climb straight up over the takeoff to this height above it (metres) before moving toward the first spot,
     * so a launch from a clearing among trees clears them first. Null = off.
     */
    val safeStartM: Double? = FieldPlanner.DEFAULT_SAFE_START_M,
)

/** The result of building a draft: the mission (null when it can't be built yet), why not, and the live numbers. */
data class FieldResult(
    val mission: Mission?,
    val problem: String? = null,
    /** Plain-word notes (heights above takeoff only, long legs split, speed capped). */
    val notes: List<String> = emptyList(),
    val photos: Int = 0,
    val spots: Int = 0,
    /** Scan an area: the overlaps actually used after tree density, spacing between photos and lines, detail. */
    val frontUsedPct: Double? = null,
    val sideUsedPct: Double? = null,
    val photoSpacingM: Double? = null,
    val lineSpacingM: Double? = null,
    val gsdCmPerPx: Double? = null,
    /** Orbit: the camera tilt used. */
    val gimbalDeg: Double? = null,
    val distanceM: Double = 0.0,
    val terrainFollow: Boolean = false,
)

/** A route spot before heights are set: [aglM] above the ground under it. */
data class FieldSpot(
    val position: LatLon,
    val aglM: Double,
    val speedMps: Double,
    val headingDeg: Double?,
    val gimbalPitchDeg: Double,
    val actions: List<MissionAction> = emptyList(),
    val target: MissionPoi? = null,
    val pano: MissionPano? = null,
)

object FieldPlanner {
    /** Longest straight leg the builder allows; longer legs get plain spots (the app's automated leg limit is 100 m). */
    const val MAX_LEG_M = 95.0
    const val MAX_SPOTS = MissionFormat.MAX_WAYPOINTS
    /** The automated-sticks ceiling (core/AutoSpeed.kt). */
    const val SPEED_CAP_MS = MissionCheck.SPEED_CAP_MS

    /** The fastest the app flies [d]'s drone by itself: its Sport mode or DJI's stick limit (core/AutoSpeed.kt). */
    fun speedCapMs(d: FieldDraft): Double = AutoSpeed.maxMs(d.drone)

    /** [d] planned for [model]: its photo size, and the speed kept under its top. */
    fun forDrone(d: FieldDraft, model: DroneModel): FieldDraft =
        d.copy(drone = model, photoWidthPx = model.photoWidthPx, speedMps = d.speedMps.coerceAtMost(AutoSpeed.maxMs(model)))
    const val MIN_AGL_M = 5.0
    const val MAX_AGL_M = 120.0
    /** Highest overlaps the tree density slider pushes toward (the planner's rule). */
    const val DENSE_FRONT_PCT = 90.0
    const val DENSE_SIDE_PCT = 85.0
    const val MAX_LAPS = 20
    const val MAX_ORBIT_PHOTOS = 360
    const val MIN_RADIUS_M = 5.0
    const val MAX_RADIUS_M = 500.0
    /** Default safe start height above the takeoff, metres (164 ft), as in the Windows planner. */
    const val DEFAULT_SAFE_START_M = 50.0
    const val MIN_SAFE_START_M = 5.0
    /** A first spot this close to the takeoff is already straight up: no climb spot. */
    const val STRAIGHT_UP_M = 2.0
    /** Rough flying per battery used for the estimate, minutes. */
    private const val BATTERY_MIN = 20.0

    /** Footprint of one straight-down photo from [aglM] up: across the long side and the short side. */
    fun footprintM(aglM: Double, drone: DroneModel): Pair<Double, Double> {
        val fov = CameraFov.of(if (drone.known) drone else DroneModel.MAVIC_AIR_2, CameraMode.PHOTO)
        val h = max(0.0, aglM)
        return (2 * h * fov.tanHalfH) to (2 * h * fov.tanHalfV)
    }

    /**
     * The overlap used once tree density is applied: base + (dense - base) * density / 100, the same rule as the planner.
     * 0 = open ground (as set), 100 = very dense trees (front 90 %, side 85 %). An overlap already above the dense value is
     * left alone. Kept between 0 and 95 %.
     */
    fun effectiveOverlap(frontPct: Double, sidePct: Double, treeDensityPct: Double): Pair<Double, Double> {
        val d = (if (treeDensityPct.isFinite()) treeDensityPct else 0.0).coerceIn(0.0, 100.0) / 100.0
        fun raise(base: Double, dense: Double) = if (base >= dense) base else base + (dense - base) * d
        return raise(frontPct, DENSE_FRONT_PCT).coerceIn(0.0, 95.0) to raise(sidePct, DENSE_SIDE_PCT).coerceIn(0.0, 95.0)
    }

    /** Photo spacing along a line and between lines for a straight-down grid (the photo's short side faces forward). */
    fun spacingM(d: FieldDraft): Pair<Double, Double> {
        val (w, h) = footprintM(d.aglM, d.drone)
        val (f, s) = effectiveOverlap(d.frontPct, d.sidePct, d.treeDensityPct)
        return h * (1 - f / 100) to w * (1 - s / 100)
    }

    fun gsdCmPerPx(aglM: Double, drone: DroneModel, widthPx: Int): Double = footprintM(aglM, drone).first * 100 / max(1, widthPx)

    /** Gimbal tilt that aims at a target [targetHeightM] tall from [radiusM] away at [aglM] up. 0 level, -90 down. */
    fun orbitGimbalDeg(aglM: Double, targetHeightM: Double, radiusM: Double): Double =
        (-Geo.deg(atan2(aglM - targetHeightM, max(0.0, radiusM)))).coerceIn(-90.0, 0.0)

    /** Bearing of the area's longest side, 0..180 (lines along it make the fewest turns). */
    fun longestSideDeg(points: List<LatLon>): Double = ScanPlanner.longestEdgeBearing(points)

    /** Why the draft can't be built yet, in plain words, or null. */
    fun problem(d: FieldDraft): String? {
        if (d.takeoff == null || !d.takeoff.valid) return "Set the takeoff point first."
        if (!d.aglM.isFinite() || d.aglM < MIN_AGL_M || d.aglM > MAX_AGL_M) return "Height above ground must be 16 to 394 ft (5 to 120 m)."
        if (!d.speedMps.isFinite() || d.speedMps <= 0) return "Speed must be above 0."
        return when (d.mode) {
            FieldMode.SCAN -> ScanPlanner.problem(d.points)
            FieldMode.ORBIT -> when {
                d.center == null || !d.center.valid -> "Drop the pin to circle."
                d.radiusM < MIN_RADIUS_M || d.radiusM > MAX_RADIUS_M -> "Radius must be 16 to 1640 ft (5 to 500 m)."
                d.orbitPhotos < 3 || d.orbitPhotos > MAX_ORBIT_PHOTOS -> "Number of photos must be 3 to $MAX_ORBIT_PHOTOS."
                else -> null
            }
            FieldMode.PATROL -> when {
                d.points.any { !it.valid } -> "One of the points isn't a valid position."
                d.closed && d.points.size < 3 -> "Tap at least 3 corners for an outline (or switch to a path)."
                d.points.size < 2 -> "Tap at least 2 points for a path."
                d.laps < 1 || d.laps > MAX_LAPS -> "Laps must be 1 to $MAX_LAPS."
                d.photoEveryM < 0 || (d.photoEveryM > 0 && d.photoEveryM < 2) -> "Photo spacing must be 0 (no photos) or at least 7 ft (2 m)."
                else -> null
            }
            FieldMode.WAYPOINTS -> when {
                d.waypoints.isEmpty() -> "Tap at least one point."
                d.waypoints.any { !it.position.valid } -> "One of the points isn't a valid position."
                d.waypoints.any { p -> p.aglM != null && (p.aglM < MIN_AGL_M || p.aglM > MAX_AGL_M) } -> "Each point's height must be 16 to 394 ft (5 to 120 m)."
                d.waypoints.any { p -> p.gimbalPitchDeg < -90 || p.gimbalPitchDeg > 0 } -> "Camera tilt must be -90 to 0."
                d.waypoints.any { p -> p.headingDeg != null && (p.headingDeg < 0 || p.headingDeg > 360) } -> "Facing must be 0 to 360."
                d.waypoints.any { p -> p.hoverS < 0 || p.hoverS > 600 } -> "Hover must be 0 to 600 s."
                else -> null
            }
        }
    }

    /**
     * Builds the mission for [d]. [groundM] gives the ground height above sea level at a place, or null when unknown; with
     * the takeoff's and a spot's known, the spot keeps its height above the ground under it. [createdBy] names the app.
     */
    fun build(d: FieldDraft, groundM: (LatLon) -> Double? = { null }, createdBy: String = "DroneSurvey app", nowMs: Long = System.currentTimeMillis()): FieldResult {
        problem(d)?.let { return FieldResult(null, it) }
        val takeoff = d.takeoff!!
        val cap = speedCapMs(d)
        val speed = min(d.speedMps, cap)
        val notes = ArrayList<String>()
        if (d.speedMps > cap + 1e-9) notes += "Speed kept at the ${d.drone.short}'s top of ${Units.mph(cap)} (${Units.ms(cap)})."
        var stats = FieldResult(null)
        val raw: List<FieldSpot> = try {
            when (d.mode) {
                FieldMode.SCAN -> {
                    val (ps, ls) = spacingM(d)
                    val (f, s) = effectiveOverlap(d.frontPct, d.sidePct, d.treeDensityPct)
                    stats = FieldResult(null, frontUsedPct = f, sideUsedPct = s, photoSpacingM = ps, lineSpacingM = ls, gsdCmPerPx = gsdCmPerPx(d.aglM, d.drone, d.photoWidthPx))
                    grid(d.points, d.angleDeg, ps, ls, takeoff) { p, heading -> FieldSpot(p, d.aglM, speed, heading, d.gimbalPitchDeg, listOf(MissionAction(MissionActionType.PHOTO))) }
                }
                FieldMode.ORBIT -> {
                    val g = if (d.autoGimbal) orbitGimbalDeg(d.aglM, d.targetHeightM, d.radiusM) else d.gimbalPitchDeg
                    stats = FieldResult(null, gimbalDeg = g)
                    orbit(d.center!!, d.radiusM, d.orbitPhotos, d.clockwise, startAngle(d)).map { (p, h) -> FieldSpot(p, d.aglM, speed, h, g, listOf(MissionAction(MissionActionType.PHOTO))) }
                }
                FieldMode.PATROL -> patrol(d.points, d.closed, d.laps, d.photoEveryM).let { pts ->
                    pts.mapIndexed { i, (p, photo) ->
                        val acts = ArrayList<MissionAction>()
                        if (d.video && i == 0) acts += MissionAction(MissionActionType.VIDEO_START)
                        if (photo) acts += MissionAction(MissionActionType.PHOTO)
                        if (d.video && i == pts.size - 1) acts += MissionAction(MissionActionType.VIDEO_STOP)
                        FieldSpot(p, d.aglM, speed, null, d.gimbalPitchDeg, acts)
                    }
                }
                FieldMode.WAYPOINTS -> d.waypoints.map { w ->
                    val acts = ArrayList<MissionAction>()
                    if (w.hoverS > 0) acts += MissionAction(MissionActionType.HOVER, w.hoverS)
                    if (w.photo) acts += MissionAction(MissionActionType.PHOTO)
                    FieldSpot(w.position, w.aglM ?: d.aglM, speed, w.headingDeg, w.gimbalPitchDeg, acts, w.target, w.pano)
                }
            }
        } catch (e: TooMany) {
            return stats.copy(problem = e.message)
        }
        if (raw.isEmpty()) return stats.copy(problem = "No spots: make the area larger or the spacing smaller.")
        val split = splitLongLegs(raw, MAX_LEG_M, takeoff)
        if (split.size > raw.size) notes += "${split.size - raw.size} plain spot${if (split.size - raw.size == 1) " was" else "s were"} added so no leg is longer than ${Units.ft(MAX_LEG_M)} (${MAX_LEG_M.toInt()} m)."
        if (split.size > MAX_SPOTS) return stats.copy(problem = "That needs ${split.size} spots; the app takes at most $MAX_SPOTS. Make it smaller, fly higher or lower the overlap.", spots = split.size)

        val tg = groundM(takeoff)?.takeIf { it.isFinite() }
        val grounds = split.map { s -> groundM(s.position)?.takeIf { it.isFinite() } }
        val terrain = tg != null && grounds.all { it != null }
        when {
            tg == null -> notes += "Ground height at the takeoff isn't known, so heights are above the takeoff point, not above the ground under each spot. Fly higher if the ground rises."
            !terrain -> notes += "Ground heights are missing for ${grounds.count { it == null }} of ${split.size} spots; those are above the takeoff point."
        }
        val planned = split.mapIndexed { i, s ->
            val g = grounds[i]
            val alt = if (tg != null && g != null) g - tg + s.aglM else s.aglM
            MissionWaypoint(i, s.position, round2(alt), s.aglM, g?.let(::round2), s.speedMps, s.headingDeg?.let { round2(Geo.norm360(it)) }, round2(s.gimbalPitchDeg), s.actions, 0, poiId = s.target?.id, pano = s.pano)
        }
        val route = safeStart(planned, takeoff, tg, d.safeStartM, split.indexOfFirst { it === raw[0] }.coerceAtLeast(0), notes)
        if (route.size > MAX_SPOTS) return stats.copy(problem = "That needs ${route.size} spots; the app takes at most $MAX_SPOTS. Make it smaller, fly higher or lower the overlap.", spots = route.size)
        val high = route.count { it.altM > MissionCheck.MAX_ALT_M }
        if (high > 0) notes += "$high spot${if (high == 1) " is" else "s are"} over ${Units.ft(MissionCheck.MAX_ALT_M)} above the takeoff (the ground rises): the review will refuse ${if (high == 1) "it" else "them"}."
        val low = route.count { it.altM < MissionCheck.MIN_ALT_M }
        if (low > 0) notes += "$low spot${if (low == 1) " is" else "s are"} under ${Units.ft(MissionCheck.MIN_ALT_M)} above the takeoff (the ground falls away): the review will refuse ${if (low == 1) "it" else "them"}."

        val name = d.name.trim().take(120).ifEmpty { "${d.mode.label} ${SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(nowMs))}" }
        val base = Mission(
            version = MissionFormat.VERSION, name = name, createdBy = createdBy, createdAt = iso(nowMs),
            drone = d.drone, droneName = d.drone.name, takeoff = MissionTakeoff(takeoff, tg?.let(::round2)),
            settings = MissionSettings(speed, terrain, if (tg != null) "Ground heights on the phone (USGS 3DEP in the US)" else null, "hover", MAX_LEG_M,
                d.safeStartM?.let { round2(it.coerceIn(MIN_SAFE_START_M, MissionCheck.MAX_ALT_M)) }, safeStartSaid = true),
            route = route, items = listOf(item(d, stats)),
            pois = raw.mapNotNull { it.target }.distinctBy { it.id }.map { it.copy(groundM = groundM(it.position)) },
        )
        val photos = route.count { it.takesPhoto }
        val timeS = base.appTimeS
        val m = base.copy(estimate = MissionEstimate(round2(base.distanceM), round2(timeS), photos, max(1, ceil(timeS / 60.0 / BATTERY_MIN).toInt())))
        return stats.copy(mission = m, notes = notes, photos = photos, spots = route.size, distanceM = m.distanceM, terrainFollow = terrain)
    }

    /**
     * Safe start: puts a climb spot straight above [takeoff] first, at [safeStartM] or the first spot's height if higher,
     * and raises the [lead] plain spots before the first real spot (long-leg spots) to at least that height, so the drone
     * climbs straight up, stays up on the way out, and comes down only at the first spot. Indexes are renumbered.
     * Nothing changes when it's off or the first spot is already straight above the takeoff.
     */
    fun safeStart(route: List<MissionWaypoint>, takeoff: LatLon, takeoffGroundM: Double?, safeStartM: Double?, lead: Int, notes: MutableList<String>? = null): List<MissionWaypoint> {
        val first = route.firstOrNull() ?: return route
        if (safeStartM == null) {
            notes?.add("Safe start is off: the drone heads for the first spot from wherever it is. Make sure it's above the trees first.")
            return route
        }
        if (Geo.distanceM(takeoff, first.position) < STRAIGHT_UP_M) return route
        val climbM = round2(min(MissionCheck.MAX_ALT_M, max(safeStartM.coerceAtLeast(MIN_SAFE_START_M), first.altM)))
        val raised = route.mapIndexed { i, w ->
            if (i < lead && w.altM < climbM) w.copy(altM = climbM, aglM = w.aglM?.let { round2(it + climbM - w.altM) }) else w
        }
        val climb = MissionWaypoint(0, takeoff, climbM, climbM, takeoffGroundM?.let(::round2), first.speedMps, null, first.gimbalPitchDeg, emptyList(), first.item)
        notes?.add("Safe start: the drone climbs straight up to ${both(climbM)} over the takeoff before it moves toward the first spot.")
        return (listOf(climb) + raised).mapIndexed { i, w -> w.copy(index = i) }
    }

    private fun startAngle(d: FieldDraft): Double =
        d.startAngleDeg ?: d.takeoff?.takeIf { d.center != null && Geo.distanceM(d.center, it) > 0.5 }?.let { Geo.bearingDeg(d.center!!, it) } ?: 0.0

    private fun round2(v: Double) = Math.round(v * 100.0) / 100.0
    private fun round7(v: Double) = Math.round(v * 1e7) / 1e7

    private fun iso(ms: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    /** The plan item written to the file (the contract's fields), so the planner can open it for editing. */
    private fun item(d: FieldDraft, stats: FieldResult): MissionItem {
        fun ll(p: LatLon) = linkedMapOf<String, Any?>("lat" to round7(p.lat), "lon" to round7(p.lon))
        val name = d.mode.label
        val m = linkedMapOf<String, Any?>("id" to "field-1", "type" to d.mode.itemType, "name" to name, "aglM" to d.aglM,
            "speedMps" to min(d.speedMps, speedCapMs(d)), "gimbalPitchDeg" to d.gimbalPitchDeg)
        when (d.mode) {
            FieldMode.SCAN -> {
                m["polygon"] = d.points.map(::ll); m["frontOverlapPct"] = d.frontPct; m["sideOverlapPct"] = d.sidePct
                m["angleDeg"] = d.angleDeg; m["marginM"] = 0.0; m["crosshatch"] = false; m["photoWidthPx"] = d.photoWidthPx.toLong()
                m["treeDensityPct"] = d.treeDensityPct
            }
            FieldMode.ORBIT -> {
                m["center"] = ll(d.center!!); m["radiusM"] = d.radiusM; m["points"] = d.orbitPhotos.toLong(); m["clockwise"] = d.clockwise
                m["targetHeightM"] = d.targetHeightM; m["startAngleDeg"] = round2(startAngle(d)); m["autoGimbal"] = d.autoGimbal
                stats.gimbalDeg?.let { m["gimbalPitchDeg"] = round2(it) }
            }
            FieldMode.PATROL -> {
                m["path"] = d.points.map(::ll); m["closed"] = d.closed; m["laps"] = d.laps.toLong(); m["photoEveryM"] = d.photoEveryM; m["video"] = d.video
            }
            FieldMode.WAYPOINTS -> {
                m["points"] = d.waypoints.map { w ->
                    ll(w.position).apply {
                        w.target?.let { put("poiId", it.id) }
                        put("aglM", w.aglM ?: d.aglM); put("headingDeg", w.headingDeg); put("gimbalPitchDeg", w.gimbalPitchDeg)
                        put("actions", buildList {
                            if (w.hoverS > 0) add(linkedMapOf<String, Any?>("type" to "hover", "seconds" to w.hoverS))
                            if (w.photo) add(linkedMapOf<String, Any?>("type" to "photo"))
                        })
                    }
                }
            }
        }
        return MissionItem(d.mode.itemType, name, m)
    }

    // ---------------------------------------------------------------- routes

    private class TooMany(n: String) : Exception(n)
    private fun tooMany(): Nothing = throw TooMany("That needs more than $MAX_SPOTS spots. Make it smaller, fly higher or lower the overlap.")

    /** One stretch of a flight line inside the polygon, in the turned frame (lines run along +y). */
    private data class Seg(val x: Double, var y1: Double, var y2: Double)

    /**
     * Lawnmower lines over a polygon (concave too): the outline is turned so the lines run "up", each line is crossed with
     * every edge, and the sorted crossings pair up into the stretches inside. Photos every [photoM] along each stretch, lines
     * [lineM] apart, centred on the area. Lines are flown in the directions that keep the empty legs between them shortest,
     * starting from [start] (the takeoff), and the pass may begin from its far line when that is shorter.
     */
    fun grid(poly: List<LatLon>, angleDeg: Double, photoM: Double, lineM: Double, start: LatLon?, spot: (LatLon, Double) -> FieldSpot): List<FieldSpot> {
        if (poly.size < 3) return emptyList()
        if (!(photoM > 0.1) || !(lineM > 0.1)) tooMany()
        val origin = ScanPlanner.centroid(poly)
        val a = Geo.rad(angleDeg)
        // turned frame: y along the line direction (angleDeg from north), x 90° to its right
        fun toRot(p: LatLon): Pair<Double, Double> { val (e, n) = Geo.toEastNorth(origin, p); return (e * cos(a) - n * sin(a)) to (e * sin(a) + n * cos(a)) }
        fun back(x: Double, y: Double): LatLon = Geo.fromEastNorth(origin, x * cos(a) + y * sin(a), -x * sin(a) + y * cos(a))
        val rot = poly.map(::toRot)
        val minX = rot.minOf { it.first }; val maxX = rot.maxOf { it.first }
        val w = maxX - minX
        val n = max(1, ceil(w / lineM - 1e-9).toInt())
        if (n > MAX_SPOTS) tooMany()
        val x0 = minX + (w - (n - 1) * lineM) / 2
        val lines = ArrayList<List<Seg>>()
        for (i in 0 until n) {
            val c = x0 + i * lineM
            val ys = ArrayList<Double>()
            for (k in rot.indices) {
                val p = rot[k]; val q = rot[(k + 1) % rot.size]
                if ((p.first > c) != (q.first > c)) ys += p.second + (c - p.first) * (q.second - p.second) / (q.first - p.first)
            }
            ys.sort()
            val segs = ArrayList<Seg>()
            var k = 0
            while (k + 1 < ys.size) { segs += Seg(c, ys[k], ys[k + 1]); k += 2 }
            if (segs.isNotEmpty()) lines += segs
        }
        if (lines.isEmpty()) return emptyList()
        val prev = start?.let(::toRot)
        var order = lines.toList()
        var plan = directions(order, prev)
        if (prev != null && order.size > 1) {
            val rev = order.reversed()
            val b = directions(rev, prev)
            if (b.first < plan.first - TIE_M) { order = rev; plan = b }
        }
        val out = ArrayList<FieldSpot>()
        order.forEachIndexed { i, segs ->
            val reverse = plan.second[i]
            val heading = Geo.norm360(if (reverse) angleDeg + 180 else angleDeg)
            for (s in if (reverse) segs.reversed() else segs) {
                val from = if (reverse) s.y2 else s.y1
                val to = if (reverse) s.y1 else s.y2
                val len = abs(to - from)
                val k = if (len < 1e-6) 0 else max(1, ceil(len / photoM - 1e-9).toInt())
                if (out.size + k + 1 > MAX_SPOTS) tooMany()
                for (j in 0..k) {
                    val y = if (k == 0) from else from + (to - from) * j / k
                    out += spot(back(s.x, y), heading)
                }
            }
        }
        return out
    }

    private const val TIE_M = 0.5

    /** Which way to fly each line (true = high end first) so the empty legs add up to the least; exact (two choices per line). */
    private fun directions(lines: List<List<Seg>>, prev: Pair<Double, Double>?): Pair<Double, List<Boolean>> {
        fun low(s: List<Seg>) = s.first().x to s.first().y1
        fun high(s: List<Seg>) = s.first().x to s.last().y2
        fun gap(p: Pair<Double, Double>, q: Pair<Double, Double>) = hypot(p.first - q.first, p.second - q.second)
        fun entry(i: Int, r: Int) = if (r == 1) high(lines[i]) else low(lines[i])
        fun exit(i: Int, r: Int) = if (r == 1) low(lines[i]) else high(lines[i])
        var cost = doubleArrayOf(if (prev != null) gap(prev, entry(0, 0)) else 0.0, if (prev != null) gap(prev, entry(0, 1)) else Double.POSITIVE_INFINITY)
        val from = ArrayList<IntArray>(); from += intArrayOf(0, 0)
        for (i in 1 until lines.size) {
            val next = DoubleArray(2); val pick = IntArray(2)
            for (r in 0..1) {
                val via0 = cost[0] + gap(exit(i - 1, 0), entry(i, r))
                val via1 = cost[1] + gap(exit(i - 1, 1), entry(i, r))
                pick[r] = if (via1 < via0 - TIE_M) 1 else 0
                next[r] = if (pick[r] == 1) via1 else via0
            }
            cost = next; from += pick
        }
        var r = if (cost[1] < cost[0] - TIE_M) 1 else 0
        val total = cost[r]
        val rev = BooleanArray(lines.size)
        for (i in lines.size - 1 downTo 0) { rev[i] = r == 1; r = from[i][r] }
        return total to rev.toList()
    }

    /** [n] spots on a circle round [center], facing it; the first at [startDeg] from the centre. Pairs of (spot, heading). */
    fun orbit(center: LatLon, radiusM: Double, n: Int, clockwise: Boolean, startDeg: Double): List<Pair<LatLon, Double>> {
        val dir = if (clockwise) 1 else -1
        return (0 until n).map { i ->
            val b = Geo.norm360(startDeg + dir * i * 360.0 / n)
            Geo.destination(center, b, radiusM) to Geo.norm360(b + 180)
        }
    }

    /**
     * The patrol's spots in order, with whether each takes a photo. An outline ([closed]) goes round and back to its first
     * corner each lap; a path goes to its end and back. With [photoEveryM] > 0 a photo spot is added about every that many
     * metres along the way (the corners stay plain spots unless a photo falls on them).
     */
    fun patrol(path: List<LatLon>, closed: Boolean, laps: Int, photoEveryM: Double): List<Pair<LatLon, Boolean>> {
        val lap = if (closed) path + path.first() else path + path.dropLast(1).reversed()
        val all = ArrayList<LatLon>()
        repeat(laps.coerceIn(1, MAX_LAPS)) { all += if (all.isEmpty()) lap else lap.drop(1) }
        if (photoEveryM <= 0) return all.map { it to false }
        val out = ArrayList<Pair<LatLon, Boolean>>()
        out += all.first() to false
        var s0 = 0.0          // distance flown at the start of the current stretch
        var next = 0.0        // distance of the next photo
        for ((a, b) in all.zipWithNext()) {
            val len = Geo.distanceM(a, b)
            val brg = Geo.bearingDeg(a, b)
            while (next <= s0 + len + PHOTO_SNAP_M) {
                val at = next - s0
                when {
                    // a photo falls on the corner just passed (or the start): that spot takes it
                    at <= PHOTO_SNAP_M -> out[out.size - 1] = out.last().first to true
                    // ...or on the corner ahead: added below with the photo
                    at >= len - PHOTO_SNAP_M -> break
                    else -> out += Geo.destination(a, brg, at) to true
                }
                next += photoEveryM
                if (out.size > MAX_SPOTS) tooMany()
            }
            val due = next - s0 - len <= PHOTO_SNAP_M
            out += b to due
            if (due) next += photoEveryM
            s0 += len
            if (out.size > MAX_SPOTS) tooMany()
        }
        return out
    }

    private const val PHOTO_SNAP_M = 0.5

    /**
     * Adds plain spots (no actions) so no straight leg is longer than [maxLegM], including the leg from [start] (the takeoff).
     * Each added spot copies the leg end's heading, tilt and speed; its height is blended between the leg's ends. On the leg
     * from the takeoff the added spots use the first spot's height, never a blend toward the ground.
     */
    fun splitLongLegs(spots: List<FieldSpot>, maxLegM: Double, start: LatLon?): List<FieldSpot> {
        val out = ArrayList<FieldSpot>()
        var prev: LatLon? = start
        var prevAgl: Double? = null
        for (s in spots) {
            val p = prev
            if (p != null) {
                val d = Geo.distanceM(p, s.position)
                val k = ceil(d / maxLegM - 1e-9).toInt()
                if (k > 1) {
                    val brg = Geo.bearingDeg(p, s.position)
                    for (j in 1 until k) {
                        val t = j.toDouble() / k
                        out += s.copy(position = Geo.destination(p, brg, d * t), aglM = prevAgl?.let { it + (s.aglM - it) * t } ?: s.aglM, actions = emptyList(), target = null, pano = null)
                        if (out.size > MAX_SPOTS * 2) tooMany()
                    }
                }
            }
            out += s
            prev = s.position; prevAgl = s.aglM
        }
        return out
    }

    /** Distance and height in both units, for the builder: "131 ft (40 m)". */
    fun both(m: Double): String = String.format(Locale.US, "%.0f ft (%.0f m)", m * 3.28084, m)

    /** Whole degrees for display. */
    fun deg(v: Double): String = "${v.roundToInt()}°"
}
