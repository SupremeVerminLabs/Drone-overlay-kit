package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The synthetic view (docs/SYNTHETIC_VIEW.md): the ground, the mission's power lines, the route and home drawn from map data
 * in the camera's own perspective, so the pilot can still see the shape of the land when the video shows nothing (fog, low
 * cloud, glare, a dropped picture). Pure geometry: the app supplies the heights and draws what comes back. It never sends
 * anything to the drone. Ground with no height data is never drawn as clear, flat ground: it is left out of the grid and
 * its screen columns are flagged so the app can mark them.
 */

/** Ground heights above sea level on a square east/north grid centred on [origin]; NaN = no data. */
class TerrainGrid(val origin: LatLon, val stepM: Double, val half: Int, val heights: FloatArray) {
    val n: Int get() = 2 * half + 1
    /** Half the grid's width, metres. */
    val extentM: Double get() = half * stepM

    init { require(half > 0 && stepM > 0 && heights.size == (2 * half + 1) * (2 * half + 1)) }

    fun at(i: Int, j: Int): Float = heights[j * n + i]

    /** Height at [e] metres east and [nn] north of [origin], bilinear; null outside the grid or next to missing data. */
    fun heightAt(e: Double, nn: Double): Double? {
        val gx = e / stepM + half; val gy = nn / stepM + half
        if (gx < 0 || gy < 0 || gx > n - 1 || gy > n - 1) return null
        val i0 = floor(gx).toInt().coerceAtMost(n - 2); val j0 = floor(gy).toInt().coerceAtMost(n - 2)
        val tx = gx - i0; val ty = gy - j0
        return bilinear(at(i0, j0), at(i0 + 1, j0), at(i0, j0 + 1), at(i0 + 1, j0 + 1), tx, ty)
    }

    /** Share of grid points with a height, 0..1. */
    val coverage: Double get() = heights.count { !it.isNaN() }.toDouble() / heights.size

    companion object {
        /** Samples [height] on the grid. Values that can't be ground (outside -500..9000 m) count as missing. */
        fun sample(origin: LatLon, stepM: Double, half: Int, height: (LatLon) -> Double?): TerrainGrid {
            val n = 2 * half + 1
            val out = FloatArray(n * n)
            for (j in 0 until n) for (i in 0 until n) {
                val p = Geo.fromEastNorth(origin, (i - half) * stepM, (j - half) * stepM)
                val h = height(p)
                out[j * n + i] = if (h != null && h.isFinite() && h in -500.0..9000.0) h.toFloat() else Float.NaN
            }
            return TerrainGrid(origin, stepM, half, out)
        }
    }
}

/**
 * Bilinear blend of four corners (a top left, b top right, c bottom left, d bottom right). A missing corner (NaN) that counts
 * toward the point makes the answer null; one with no weight (the point sits on the far edge) doesn't.
 */
internal fun bilinear(a: Float, b: Float, c: Float, d: Float, tx: Double, ty: Double): Double? {
    val wa = (1 - tx) * (1 - ty); val wb = tx * (1 - ty); val wc = (1 - tx) * ty; val wd = tx * ty
    var sum = 0.0
    for ((v, w) in arrayOf(a to wa, b to wb, c to wc, d to wd)) {
        if (w <= 1e-9) continue
        if (v.isNaN()) return null
        sum += v * w
    }
    return sum
}

/** The near (fine) and far (coarse) grids, sampled round the same point. */
class SyntheticTerrain(val fine: TerrainGrid, val coarse: TerrainGrid) {
    init { require(fine.origin == coarse.origin) }
    val origin: LatLon get() = fine.origin

    /**
     * Height at an east/north offset from [origin]: the fine grid where it reaches, the coarse one beyond. A hole in the fine
     * grid stays a hole (null), never filled from the coarse grid, so missing data is never drawn or checked as known ground.
     */
    fun heightAt(e: Double, n: Double): Double? =
        if (abs(e) < fine.extentM && abs(n) < fine.extentM) fine.heightAt(e, n) else coarse.heightAt(e, n)

    fun heightAt(p: LatLon): Double? { val (e, n) = Geo.toEastNorth(origin, p); return heightAt(e, n) }

    companion object {
        const val FINE_STEP_M = 15.0
        const val FINE_HALF = 26          // +-390 m
        const val COARSE_STEP_M = 60.0
        const val COARSE_HALF = 34        // +-2040 m
        /** Sample again once the drone is this far from the grids' centre. */
        const val RESAMPLE_M = 150.0

        fun sample(origin: LatLon, height: (LatLon) -> Double?): SyntheticTerrain =
            SyntheticTerrain(TerrainGrid.sample(origin, FINE_STEP_M, FINE_HALF, height), TerrainGrid.sample(origin, COARSE_STEP_M, COARSE_HALF, height))
    }
}

enum class SynthKind { GRID_NEAR, GRID_FAR, ROUTE, WIRE_TOP, WIRE_BOTTOM, TOWER, BUBBLE_TOP, BUBBLE_BOTTOM }

/** One polyline on the picture: x,y pairs as fractions (0..1 from the top left, may lie outside), and how strong to draw it (0..1). */
class SynthPath(val kind: SynthKind, val xy: FloatArray, val strength: Float)

class SynthLabel(val x: Float, val y: Float, val text: String, val sub: String?, val warn: Boolean)

class SynthMarker(val x: Float, val y: Float, val inView: Boolean, val label: String? = null)

enum class SynthLevel { INFO, CAUTION, DANGER }

data class SynthNote(val level: SynthLevel, val text: String)

/** Everything to draw for one moment. [groundTop] is, per screen column, the highest ground's height on the picture (NaN: none known). */
class SyntheticFrame(
    val paths: List<SynthPath>,
    val groundTop: FloatArray,
    /** Per column: part of the ground along that direction has no height data, so the real ground may stand higher than drawn. */
    val groundUnknown: BooleanArray,
    val labels: List<SynthLabel>,
    val home: SynthMarker?,
    val pathMarker: SynthMarker?,
    val spots: List<SynthMarker>,
    val notes: List<SynthNote>,
    /** Height above the ground under the drone, from the terrain heights; null when unknown. */
    val aglM: Double?,
    /** False when the terrain can't be placed at all (no takeoff height, no grids): only the route, home and lines are drawn. */
    val terrainPlaced: Boolean,
)

class SyntheticInput(
    /** Camera pose; [CameraPose.heightM] is above the takeoff point, like the AR pins. */
    val pose: CameraPose,
    val fov: Fov,
    /** The takeoff point's height above sea level (its ground plus any deck it stood on); null = unknown, no terrain then. */
    val takeoffMslM: Double?,
    val terrain: SyntheticTerrain?,
    /** Velocity north, east and up, m/s (the drone's, for the flight path marker and the look ahead). */
    val velN: Double = 0.0, val velE: Double = 0.0, val velUp: Double = 0.0,
    val home: LatLon? = null,
    val lines: List<MissionPowerLine> = emptyList(),
    /** The open mission's spots: position and height above the takeoff. */
    val route: List<Pair<LatLon, Double>> = emptyList(),
    val rangeM: Double = 2000.0,
    val columns: Int = 96,
)

object SyntheticView {
    /** Ground closer below the drone's path than this is a danger note; [CAUTION_M] a caution. */
    const val DANGER_M = 15.0
    const val CAUTION_M = 30.0
    /** The look-ahead covers this many seconds at the current speed, at least [MIN_LOOK_M] and at most [MAX_LOOK_M]. */
    const val LOOK_S = 20.0
    const val MIN_LOOK_M = 150.0
    const val MAX_LOOK_M = 600.0
    /** Under this height above the ground (while in the air) a "low" caution shows. */
    const val LOW_AGL_M = 10.0
    /** A bypass crossing (under on an estimated wire height) this far past the keep-out half-width gets the danger label. */
    const val BYPASS_NEAR_M = 150.0
    /** A power line top within this height of the drone and this distance away gets a warning label. */
    const val WIRE_WARN_HEIGHT_M = 15.0
    const val WIRE_WARN_DIST_M = 250.0
    /** A power line whose top isn't in the file is drawn this high (labelled as assumed, with a caution that it may be higher). */
    const val ASSUMED_LINE_TOP_M = 30.0
    /** The terrain is bare ground (no trees, roofs or wires): every clearance from it says so. */
    const val BARE = "Bare ground; trees not included."
    /** A corner with no terrain takes a crossing's ground from the file only when the crossing is this close to it. */
    const val CROSS_GROUND_NEAR_M = 50.0

    private class Cam(input: SyntheticInput) {
        val a = CameraAxes.of(input.pose)
        val tanH = input.fov.tanHalfH
        val tanV = input.fov.tanHalfV
        val camU = input.pose.heightM
        // reused output of [proj]
        var x = 0f; var y = 0f; var inView = false

        /** Places a point [e] east, [n] north of the drone and [hAboveTakeoff] above the takeoff; false when behind the camera. */
        fun proj(e: Double, n: Double, hAboveTakeoff: Double): Boolean {
            val u = hAboveTakeoff - camU
            val f = a.forward; val r = a.right; val up = a.up
            val zc = e * f.e + n * f.n + u * f.u
            if (zc < 0.5) return false
            val xn = ((e * r.e + n * r.n + u * r.u) / zc) / tanH
            val yn = ((e * up.e + n * up.n + u * up.u) / zc) / tanV
            x = ((xn + 1) / 2).toFloat(); y = ((1 - yn) / 2).toFloat()
            inView = xn in -1.0..1.0 && yn in -1.0..1.0
            return true
        }
    }

    /** Builds one frame. Cheap enough to run for every telemetry update (the heights were sampled beforehand). */
    fun frame(input: SyntheticInput): SyntheticFrame {
        val pose = input.pose
        val cam = Cam(input)
        val paths = ArrayList<SynthPath>()
        val labels = ArrayList<SynthLabel>()
        val notes = ArrayList<SynthNote>()
        val cols = input.columns.coerceIn(8, 400)
        val groundTop = FloatArray(cols) { Float.NaN }
        val groundUnknown = BooleanArray(cols)
        val tk = input.takeoffMslM?.takeIf { it.isFinite() }
        val terrain = input.terrain
        val terrainPlaced = tk != null && terrain != null && pose.position.valid
        // drone position relative to the grids' centre
        var de = 0.0; var dn = 0.0
        if (terrain != null && pose.position.valid) { val (e, n) = Geo.toEastNorth(terrain.origin, pose.position); de = e; dn = n }
        val ground: (Double, Double) -> Double? = { e, n -> if (terrain == null) null else terrain.heightAt(e + de, n + dn) }
        val droneMsl = tk?.let { it + pose.heightM }
        var agl: Double? = null

        if (terrainPlaced && tk != null && terrain != null) {
            grid(terrain.fine, null, de, dn, tk, cam, input.rangeM, SynthKind.GRID_NEAR, paths)
            grid(terrain.coarse, terrain.fine.extentM, de, dn, tk, cam, input.rangeM, SynthKind.GRID_FAR, paths)
            silhouette(input, cam, ground, tk, groundTop, groundUnknown, min(input.rangeM, terrain.coarse.extentM - 1.0))
            agl = ground(0.0, 0.0)?.let { droneMsl!! - it }
            lookAhead(input, ground, droneMsl!!, agl, notes)
        } else {
            groundUnknown.fill(true)
            notes += SynthNote(SynthLevel.CAUTION, if (tk == null) "No ground height at the takeoff yet: the ground can't be drawn." else "Loading terrain…")
        }

        // power lines from the open mission
        for (line in input.lines) wires(line, input, cam, ground, tk, droneMsl, paths, labels, notes)

        // the open mission's route, 10 m pieces so a leg behind the camera is cut cleanly
        val spots = ArrayList<SynthMarker>()
        if (input.route.isNotEmpty() && pose.position.valid) {
            val rel = input.route.map { (p, h) -> val (e, n) = Geo.toEastNorth(pose.position, p); Triple(e, n, h) }
            for (k in 1 until rel.size) segment3d(rel[k - 1], rel[k], cam, SynthKind.ROUTE, 0.9f, paths)
            rel.forEachIndexed { k, (e, n, h) -> if (hypot(e, n) <= input.rangeM && cam.proj(e, n, h)) spots += SynthMarker(cam.x, cam.y, cam.inView, "${k + 1}") }
        }

        val home = input.home?.takeIf { it.valid && pose.position.valid }?.let { h ->
            val (e, n) = Geo.toEastNorth(pose.position, h)
            if (cam.proj(e, n, 0.0)) SynthMarker(cam.x, cam.y, cam.inView, "H") else null
        }
        val speed = hypot(input.velN, input.velE)
        val pathMarker = if (speed >= 1.0 && cam.proj(input.velE * 10, input.velN * 10, pose.heightM + input.velUp * 10)) SynthMarker(cam.x, cam.y, cam.inView) else null
        return SyntheticFrame(paths, groundTop, groundUnknown, labels, home, pathMarker, spots, notes, agl, terrainPlaced)
    }

    /** One grid's east-west and north-south lines, broken where a height is missing, behind the camera or out of range. */
    private fun grid(g: TerrainGrid, skipInsideM: Double?, de: Double, dn: Double, tk: Double, cam: Cam, range: Double, kind: SynthKind, out: MutableList<SynthPath>) {
        val n = g.n
        for (dir in 0..1) for (line in 0 until n) {
            val buf = FloatArray(2 * 8)
            var cnt = 0; var distSum = 0.0
            fun flush() {
                if (cnt >= 2) out += SynthPath(kind, buf.copyOf(cnt * 2), (1.0 - distSum / cnt / range).coerceIn(0.08, 1.0).toFloat())
                cnt = 0; distSum = 0.0
            }
            for (k in 0 until n) {
                val i = if (dir == 0) k else line; val j = if (dir == 0) line else k
                val ge = (i - g.half) * g.stepM; val gn = (j - g.half) * g.stepM
                val e = ge - de; val nn = gn - dn
                val h = g.at(i, j)
                val dist = hypot(e, nn)
                val skip = skipInsideM != null && abs(ge) < skipInsideM && abs(gn) < skipInsideM
                if (h.isNaN() || skip || dist > range || !cam.proj(e, nn, h - tk)) { flush(); continue }
                if (cnt == 8) {
                    // a full piece: draw it, and start the next piece at its last point so the line has no gap
                    val lx = buf[14]; val ly = buf[15]; val lastDist = distSum / 8
                    flush(); buf[0] = lx; buf[1] = ly; cnt = 1; distSum = lastDist
                }
                buf[cnt * 2] = cam.x; buf[cnt * 2 + 1] = cam.y; cnt++; distSum += dist
            }
            flush()
        }
    }

    /** For each screen column, marches out along its direction and keeps the highest ground on the picture. */
    private fun silhouette(input: SyntheticInput, cam: Cam, ground: (Double, Double) -> Double?, tk: Double, top: FloatArray, unknown: BooleanArray, range: Double) {
        val a = cam.a
        for (c in top.indices) {
            val xn = -1.0 + 2.0 * (c + 0.5) / top.size
            var we = a.forward.e + a.right.e * xn * cam.tanH
            var wn = a.forward.n + a.right.n * xn * cam.tanH
            val len = hypot(we, wn)
            if (len < 1e-6) continue
            we /= len; wn /= len
            var best = Float.POSITIVE_INFINITY
            var d = 12.0
            var missing = false
            while (d <= range) {
                val e = we * d; val n = wn * d
                val h = ground(e, n)
                if (h == null) missing = true
                else if (cam.proj(e, n, h - tk) && cam.y < best) best = cam.y
                d += max(10.0, d * 0.04)
            }
            if (best.isFinite()) top[c] = best
            unknown[c] = missing
        }
    }

    private fun lookAhead(input: SyntheticInput, ground: (Double, Double) -> Double?, droneMsl: Double, agl: Double?, notes: MutableList<SynthNote>) {
        val speed = hypot(input.velN, input.velE)
        val track = if (speed >= 1.0) Geo.deg(atan2(input.velE, input.velN)) else input.pose.yawDeg
        val look = (speed * LOOK_S).coerceIn(MIN_LOOK_M, MAX_LOOK_M)
        val se = sin(Geo.rad(track)); val sn = cos(Geo.rad(track))
        var worst = Double.POSITIVE_INFINITY; var worstAt = 0.0; var missing = 0
        var d = 15.0
        while (d <= look) {
            val h = ground(se * d, sn * d)
            if (h == null) missing++
            else {
                val alt = droneMsl + if (speed >= 1.0) input.velUp * (d / speed) else 0.0
                val clear = alt - h
                if (clear < worst) { worst = clear; worstAt = d }
            }
            d += 15.0
        }
        val ahead = if (speed >= 1.0) "ahead" else "in front"
        when {
            worst < 0 -> notes += SynthNote(SynthLevel.DANGER, "Ground rises above the drone ${Units.distance(worstAt)} $ahead: climb or turn. $BARE")
            worst < DANGER_M -> notes += SynthNote(SynthLevel.DANGER, "Ground only ${Units.ft(worst)} below the drone ${Units.distance(worstAt)} $ahead. $BARE")
            worst < CAUTION_M -> notes += SynthNote(SynthLevel.CAUTION, "Ground ${Units.ft(worst)} below the drone ${Units.distance(worstAt)} $ahead. $BARE")
        }
        if (missing > 0) notes += SynthNote(SynthLevel.CAUTION, "No terrain data for part of the way $ahead: the ground there isn't drawn.")
        if (agl == null) notes += SynthNote(SynthLevel.CAUTION, "No terrain data under the drone.")
        else if (agl < LOW_AGL_M && input.pose.heightM > 2.0) notes += SynthNote(SynthLevel.CAUTION, "Low: ${Units.ft(agl)} above the ground. $BARE")
    }

    /** A straight 3D segment cut into 10 m pieces; pieces behind the camera break the line. */
    private fun segment3d(a: Triple<Double, Double, Double>, b: Triple<Double, Double, Double>, cam: Cam, kind: SynthKind, strength: Float, out: MutableList<SynthPath>, range: Double = Double.MAX_VALUE) {
        val len = hypot(b.first - a.first, b.second - a.second)
        if (min(hypot(a.first, a.second), hypot(b.first, b.second)) > range && len < range) return
        val steps = max(1, (len / 10.0).toInt().coerceAtMost(400))
        val pts = ArrayList<Float>()
        fun flush() { if (pts.size >= 4) out += SynthPath(kind, pts.toFloatArray(), strength); pts.clear() }
        for (s in 0..steps) {
            val t = s.toDouble() / steps
            val e = a.first + (b.first - a.first) * t; val n = a.second + (b.second - a.second) * t; val h = a.third + (b.third - a.third) * t
            if (cam.proj(e, n, h)) { pts += cam.x; pts += cam.y } else flush()
        }
        flush()
    }

    private fun wires(
        line: MissionPowerLine, input: SyntheticInput, cam: Cam, ground: (Double, Double) -> Double?, tk: Double?, droneMsl: Double?,
        paths: MutableList<SynthPath>, labels: MutableList<SynthLabel>, notes: MutableList<SynthNote>,
    ) {
        val pos = input.pose.position
        if (!pos.valid || tk == null || droneMsl == null) return
        val rel = line.points.map { Geo.toEastNorth(pos, it) }
        if (rel.all { hypot(it.first, it.second) > input.rangeM * 1.5 }) return
        // ground under each corner: the terrain, else a crossing's ground from the file when that crossing is right beside it;
        // otherwise unknown, and the spans touching that corner aren't drawn (never at a guessed height)
        val crossGround = line.crossings.mapNotNull { c -> c.groundM?.let { Geo.toEastNorth(pos, c.position) to it } }
        val grounds = rel.map { (e, n) ->
            ground(e, n) ?: crossGround.map { (p, g) -> hypot(p.first - e, p.second - n) to g }
                .filter { it.first <= CROSS_GROUND_NEAR_M }.minByOrNull { it.first }?.second
        }
        if (grounds.any { it == null }) {
            notes += SynthNote(SynthLevel.CAUTION, "${line.name}: no ground height under part of it, so it isn't drawn there. Watch for it.")
        }
        val topAgl = line.topAglM ?: ASSUMED_LINE_TOP_M
        if (line.topAglM == null && rel.any { hypot(it.first, it.second) <= input.rangeM }) {
            notes += SynthNote(SynthLevel.CAUTION, "${line.name.take(32)}: height unknown, drawn at ${Units.ft(ASSUMED_LINE_TOP_M)}. It may be higher.")
        }
        // wires: straight between corners at each corner's top
        for (k in 1 until rel.size) {
            val ga = grounds[k - 1] ?: continue; val gb = grounds[k] ?: continue
            segment3d(Triple(rel[k - 1].first, rel[k - 1].second, ga + topAgl - tk), Triple(rel[k].first, rel[k].second, gb + topAgl - tk),
                cam, SynthKind.WIRE_TOP, 1f, paths, input.rangeM)
        }
        // towers at the corners in range
        rel.forEachIndexed { k, (e, n) ->
            val g = grounds[k] ?: return@forEachIndexed
            if (hypot(e, n) > input.rangeM) return@forEachIndexed
            segment3d(Triple(e, n, g - tk), Triple(e, n, g + topAgl - tk), cam, SynthKind.TOWER, 0.8f, paths)
        }
        // the measured lowest wire, drawn for 40 m either side of each crossing that has it
        for (c in line.crossings) {
            val b = c.bottomMslM ?: continue
            val (ce, cn) = Geo.toEastNorth(pos, c.position)
            val k = nearestSegment(rel, ce, cn) ?: continue
            val (ae, an) = rel[k]; val (be, bn) = rel[k + 1]
            val len = hypot(be - ae, bn - an).takeIf { it > 1e-6 } ?: continue
            val ue = (be - ae) / len; val un = (bn - an) / len
            segment3d(Triple(ce - ue * 40, cn - un * 40, b - tk), Triple(ce + ue * 40, cn + un * 40, b - tk), cam, SynthKind.WIRE_BOTTOM, 1f, paths)
        }
        // the keep-out bubble (docs/POWER_LINES.md): side edges at +-half-width, at the bubble's top (corner ground + top +
        // clearance) and along the ground (broken where the ground is unknown, never drawn at a guessed height)
        val half = line.bubbleWidthM
        val clearance = line.crossings.firstNotNullOfOrNull { c -> c.bubbleTopMslM?.let { bt -> c.topMslM?.let { bt - it } } }
            ?.takeIf { it in 0.0..200.0 } ?: PowerLineBubble.DEFAULT_CLEARANCE_M
        for (side in listOf(offset(rel, half), offset(rel, -half))) {
            for (k in 1 until side.size) {
                val ga = grounds[k - 1]; val gb = grounds[k]
                if (ga != null && gb != null) segment3d(Triple(side[k - 1].first, side[k - 1].second, ga + topAgl + clearance - tk),
                    Triple(side[k].first, side[k].second, gb + topAgl + clearance - tk), cam, SynthKind.BUBBLE_TOP, 0.9f, paths, input.rangeM)
                groundEdge(side[k - 1], side[k], ground, tk, cam, paths, input.rangeM)
            }
        }
        // a planned under-pass under a measured wire: the bubble's floor there, 40 m either side of the crossing
        for (c in line.crossings) {
            if (c.plan != PowerLinePlan.UNDER) continue
            val b = c.bubbleBottomMslM ?: continue
            val (ce, cn) = Geo.toEastNorth(pos, c.position)
            val k = nearestSegment(rel, ce, cn) ?: continue
            val (ae, an) = rel[k]; val (be, bn) = rel[k + 1]
            val len = hypot(be - ae, bn - an).takeIf { it > 1e-6 } ?: continue
            val ue = (be - ae) / len; val un = (bn - an) / len
            for (s in listOf(half, -half)) {
                val oe = -un * s; val on = ue * s
                segment3d(Triple(ce + oe - ue * 40, cn + on - un * 40, b - tk), Triple(ce + oe + ue * 40, cn + on + un * 40, b - tk), cam, SynthKind.BUBBLE_BOTTOM, 0.9f, paths)
            }
        }
        // is the drone inside it? within the half-width and below its top (unknown ground under it counts as inside)
        // the line's state for its label, most important first (kept short: the label must fit over the video)
        var state: String? = null
        var inside = false
        var bypassNear = false
        nearestSegment(rel, 0.0, 0.0)?.let { k ->
            val (ae, an) = rel[k]; val (be, bn) = rel[k + 1]
            val dx = be - ae; val dy = bn - an; val l2 = dx * dx + dy * dy
            val t = if (l2 > 0) ((-ae * dx - an * dy) / l2).coerceIn(0.0, 1.0) else 0.0
            val d = hypot(ae + dx * t, an + dy * t)
            val gMax = if (grounds[k] != null && grounds[k + 1] != null) max(grounds[k]!!, grounds[k + 1]!!) else null
            val bubbleTop = gMax?.let { it + topAgl + clearance }
            val underPass = line.crossings.any { c ->
                val b = c.bubbleBottomMslM
                c.plan == PowerLinePlan.UNDER && b != null && droneMsl <= b &&
                    Geo.toEastNorth(pos, c.position).let { (e, n) -> hypot(e, n) <= 40.0 + half }
            }
            inside = d < half && (bubbleTop == null || droneMsl < bubbleTop) && !underPass
            // a planned under-pass that stands on an estimated wire height (the planner's bypass) near the drone
            bypassNear = line.crossings.any { c -> c.bypass && Geo.toEastNorth(pos, c.position).let { (e, n) -> hypot(e, n) <= BYPASS_NEAR_M + half } }
            state = when {
                inside -> "INSIDE KEEP-OUT"
                bypassNear -> "BYPASS: est. wire"
                d < half && underPass -> when {
                    line.bottomSource == "manual" -> "under measured wire"
                    line.crossings.any { PowerLineReview.lidarMeasured(line, it) } -> "under lidar wire"
                    else -> "under est. wire"
                }
                d < half -> "above keep-out"
                else -> "keep out ±${Units.ft(half)}"
            }
            if (inside) notes += SynthNote(SynthLevel.DANGER, "Inside the keep-out bubble of ${line.name.take(32)}: " +
                (if (bubbleTop != null) "climb ${Units.ft(bubbleTop - droneMsl)} or " else "") + "move ${Units.ft(half - d)} away from the line.")
        }
        // one label at the nearest crossing in range, else the nearest corner
        val near = line.crossings.map { c -> Geo.toEastNorth(pos, c.position).let { Triple(it.first, it.second, c) } }
            .minByOrNull { hypot(it.first, it.second) }
        val (le, ln, topMsl) = if (near != null && hypot(near.first, near.second) <= input.rangeM)
            Triple(near.first, near.second, near.third.topMslM ?: near.third.groundM?.let { it + topAgl } ?: ground(near.first, near.second)?.let { it + topAgl })
        else {
            val k = rel.indices.minByOrNull { hypot(rel[it].first, rel[it].second) } ?: return
            Triple(rel[k].first, rel[k].second, grounds[k]?.let { it + topAgl })
        }
        if (topMsl == null) return
        val dist = hypot(le, ln)
        if (dist > input.rangeM || !cam.proj(le, ln, topMsl - tk)) return
        val diff = topMsl - droneMsl
        // "Power line (12 kV) · 656 ft" over "INSIDE KEEP-OUT · top 98 ft below": the state first, each line short
        val top = (if (abs(diff) < 1.0) "top level" else if (diff > 0) "top ${Units.ft(diff)} above" else "top ${Units.ft(-diff)} below") +
            if (line.topAglM == null) " (assumed)" else ""
        val sub = listOfNotNull(state, top).joinToString(" · ")
        labels += SynthLabel(cam.x, cam.y, "${line.name.take(24)} · ${Units.distance(dist)}", sub, inside || bypassNear || (abs(diff) < WIRE_WARN_HEIGHT_M && dist < WIRE_WARN_DIST_M))
    }

    /** The polyline moved [d] metres to its left (negative: right), with mitred corners (at most twice [d] out). */
    internal fun offset(rel: List<Pair<Double, Double>>, d: Double): List<Pair<Double, Double>> {
        if (rel.size < 2) return rel
        fun normal(k: Int): Pair<Double, Double>? {
            val (ae, an) = rel[k]; val (be, bn) = rel[k + 1]
            val len = hypot(be - ae, bn - an)
            return if (len < 1e-6) null else -(bn - an) / len to (be - ae) / len
        }
        val ns = (0 until rel.size - 1).map { normal(it) }
        return rel.indices.map { i ->
            val a = if (i > 0) ns[i - 1] else null
            val b = if (i < ns.size) ns[i] else null
            val n = when {
                a != null && b != null -> {
                    val se = a.first + b.first; val sn = a.second + b.second
                    val l = hypot(se, sn)
                    if (l < 1e-6) a else {
                        val me = se / l; val mn = sn / l
                        val scale = (1.0 / max(0.5, me * a.first + mn * a.second))
                        me * scale to mn * scale
                    }
                }
                else -> a ?: b ?: (0.0 to 0.0)
            }
            rel[i].first + n.first * d to rel[i].second + n.second * d
        }
    }

    /** A line along the ground between two points, 10 m pieces, broken where the ground is unknown or behind the camera. */
    private fun groundEdge(a: Pair<Double, Double>, b: Pair<Double, Double>, ground: (Double, Double) -> Double?, tk: Double, cam: Cam, out: MutableList<SynthPath>, range: Double) {
        val len = hypot(b.first - a.first, b.second - a.second)
        val steps = max(1, (len / 10.0).toInt().coerceAtMost(400))
        val pts = ArrayList<Float>()
        fun flush() { if (pts.size >= 4) out += SynthPath(SynthKind.BUBBLE_BOTTOM, pts.toFloatArray(), 0.7f); pts.clear() }
        for (s in 0..steps) {
            val t = s.toDouble() / steps
            val e = a.first + (b.first - a.first) * t; val n = a.second + (b.second - a.second) * t
            val g = if (hypot(e, n) <= range) ground(e, n) else null
            if (g != null && cam.proj(e, n, g - tk)) { pts += cam.x; pts += cam.y } else flush()
        }
        flush()
    }

    private fun nearestSegment(rel: List<Pair<Double, Double>>, e: Double, n: Double): Int? {
        var best: Int? = null; var bestD = Double.POSITIVE_INFINITY
        for (k in 0 until rel.size - 1) {
            val (ae, an) = rel[k]; val (be, bn) = rel[k + 1]
            val dx = be - ae; val dy = bn - an
            val l2 = dx * dx + dy * dy
            val t = if (l2 > 0) (((e - ae) * dx + (n - an) * dy) / l2).coerceIn(0.0, 1.0) else 0.0
            val d = hypot(e - (ae + dx * t), n - (an + dy * t))
            if (d < bestD) { bestD = d; best = k }
        }
        return best
    }

    /** "1,240 ft MSL"-style height words for the readout. */
    fun heightWords(m: Double): String = String.format(Locale.US, "%,.0f ft", m * 3.28084)

    /** Straight-line distance helper kept for tests. */
    internal fun dist3(e: Double, n: Double, u: Double) = sqrt(e * e + n * n + u * u)
}
