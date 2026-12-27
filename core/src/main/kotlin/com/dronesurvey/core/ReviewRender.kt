package com.dronesurvey.core

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Drawing for the phone's model review (A02-A04): a small software point renderer with a depth buffer, so the viewer needs
 * no GPU code and is unit-tested here, and the overhead pictures the swipe compares. Points are drawn as small squares;
 * empty places stay empty (holes are never filled). Pure maths and pixel arrays: the app only turns them into bitmaps.
 */
data class OrbitView(val yawDeg: Double = 30.0, val pitchDeg: Double = 40.0, val zoom: Double = 1.0, val panX: Double = 0.0, val panY: Double = 0.0) {
    /** One-finger drag: across turns round, up and down tilts (kept between nearly level and straight down). */
    fun orbit(dxPx: Float, dyPx: Float): OrbitView = copy(yawDeg = ((yawDeg - dxPx * 0.4) % 360 + 360) % 360,
        pitchDeg = (pitchDeg + dyPx * 0.3).coerceIn(MIN_PITCH, MAX_PITCH))
    fun zoomBy(f: Float): OrbitView = copy(zoom = (zoom * f).coerceIn(MIN_ZOOM, MAX_ZOOM))
    fun panBy(dxPx: Float, dyPx: Float): OrbitView = copy(panX = panX + dxPx, panY = panY + dyPx)

    companion object {
        const val MIN_PITCH = 5.0
        const val MAX_PITCH = 90.0
        const val MIN_ZOOM = 0.4
        const val MAX_ZOOM = 12.0
        val DEFAULT = OrbitView()
        /** Straight down, north up: the same angle as the overhead pictures. */
        val OVERHEAD = OrbitView(yawDeg = 0.0, pitchDeg = 90.0)
    }
}

/** Things to draw: [count] points, xyz packed 3 per point, ARGB colours. [worldSize] > 0 sizes each square in metres. */
class Splats(val xyz: FloatArray, val colors: IntArray, val count: Int, val worldSize: Float = 0f)

/** An ARGB picture; 0 is see-through. */
class Raster(val width: Int, val height: Int, val pixels: IntArray)

object ReviewColors {
    private val STOPS = intArrayOf(0x2A5BD7, 0x19DFFF, 0x3CCF6B, 0xF5D742, 0xF28C28, 0xFF5FA8)

    /** Blue is low, pink is high (A03). [t] from 0 to 1. */
    fun height(t: Double): Int {
        val u = (if (t.isNaN()) 0.0 else t.coerceIn(0.0, 1.0)) * (STOPS.size - 1)
        val i = min(STOPS.size - 2, floor(u).toInt()); val f = u - i
        return 0xFF shl 24 or mix(STOPS[i], STOPS[i + 1], f)
    }

    fun byHeight(xyz: FloatArray, count: Int, minZ: Float, maxZ: Float): IntArray {
        val span = max(1e-3f, maxZ - minZ)
        return IntArray(count) { height(((xyz[it * 3 + 2] - minZ) / span).toDouble()) }
    }

    internal fun mix(a: Int, b: Int, f: Double): Int {
        fun ch(s: Int) = (((a shr s) and 0xFF) * (1 - f) + ((b shr s) and 0xFF) * f).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    internal fun shade(rgb: Int, light: Double): Int {
        fun ch(s: Int) = (((rgb shr s) and 0xFF) * light).toInt().coerceIn(0, 255)
        return 0xFF shl 24 or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

object ReviewRender {
    private const val FOV_DEG = 50.0

    /**
     * Draws [s] seen from [view], orbiting the centre of [b], into a [w] × [h] picture over [background]. Fixed-size points
     * are [pointPx] wide; world-sized ones grow with nearness (so a ground grid reads as a surface where it has data).
     */
    fun render(s: Splats, b: ReviewBounds, view: OrbitView, w: Int, h: Int, pointPx: Int, background: Int,
               out: IntArray = IntArray(w * h), depth: FloatArray = FloatArray(w * h)): IntArray {
        out.fill(background); depth.fill(Float.POSITIVE_INFINITY)
        val cx = (b.minX + b.maxX) / 2; val cy = (b.minY + b.maxY) / 2; val cz = (b.minZ + b.maxZ) / 2
        val radius = max(1.0, 0.5 * sqrt(b.width * b.width + b.depth * b.depth + b.height * b.height))
        val f = 0.5 * min(w, h) / tan(FOV_DEG / 2 * PI / 180)
        val dist = radius / tan(FOV_DEG / 2 * PI / 180) * 1.1 / view.zoom
        val yaw = view.yawDeg * PI / 180; val pitch = view.pitchDeg * PI / 180
        val cyw = cos(yaw); val syw = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
        val halfW = w / 2.0 + view.panX; val halfH = h / 2.0 + view.panY
        val near = radius * 0.02
        for (i in 0 until s.count) {
            val x = s.xyz[i * 3] - cx; val y = s.xyz[i * 3 + 1] - cy; val z = s.xyz[i * 3 + 2] - cz
            // turn the world so the camera looks north from the south, then tilt it down by the pitch
            val x1 = x * cyw - y * syw; val y1 = x * syw + y * cyw
            val d = y1 * cp - z * sp + dist
            if (d < near) continue
            val up = y1 * sp + z * cp
            val sx = halfW + f * x1 / d; val sy = halfH - f * up / d
            val size = if (s.worldSize > 0f) ceil(f * s.worldSize / d).toInt().coerceIn(1, 12) else pointPx
            val x0 = (sx - size / 2.0).toInt(); val y0 = (sy - size / 2.0).toInt()
            if (x0 >= w || y0 >= h || x0 + size <= 0 || y0 + size <= 0) continue
            val dz = d.toFloat(); val c = s.colors[i]
            for (py in max(0, y0) until min(h, y0 + size)) {
                val row = py * w
                for (px in max(0, x0) until min(w, x0 + size)) {
                    val k = row + px
                    if (dz < depth[k]) { depth[k] = dz; out[k] = c }
                }
            }
        }
        return out
    }

    fun pointSplats(p: ReviewPoints, byHeight: Boolean): Splats =
        Splats(p.xyz, if (byHeight) ReviewColors.byHeight(p.xyz, p.count, p.minZ(), p.maxZ()) else p.colors, p.count)

    /** The ground grid as squares at its cell centres, shaded by slope and tinted by height. No-data cells are left out. */
    fun groundSplats(g: ReviewGround): Splats {
        val lo = g.minZ(); val span = max(1e-3f, g.maxZ() - lo)
        val n = g.dataCells
        val xyz = FloatArray(n * 3); val colors = IntArray(n)
        var k = 0
        for (r in 0 until g.rows) for (c in 0 until g.cols) {
            val z = g.at(c, r); if (z.isNaN()) continue
            xyz[k * 3] = g.originX + (c + 0.5f) * g.cellM
            xyz[k * 3 + 1] = g.originY - (r + 0.5f) * g.cellM
            xyz[k * 3 + 2] = z
            val tint = ReviewColors.mix(0xC9C2B0, ReviewColors.height(((z - lo) / span).toDouble()) and 0xFFFFFF, 0.35)
            colors[k] = ReviewColors.shade(tint, hill(g, c, r))
            k++
        }
        return Splats(xyz, colors, n, g.cellM)
    }

    /** Light from the north-west, 45° up; 0.25 to 1.0. A missing neighbour counts as level. */
    internal fun hill(g: ReviewGround, c: Int, r: Int): Double {
        val z = g.at(c, r)
        fun at(cc: Int, rr: Int): Float { if (cc !in 0 until g.cols || rr !in 0 until g.rows) return z; val v = g.at(cc, rr); return if (v.isNaN()) z else v }
        val dzdx = (at(c + 1, r) - at(c - 1, r)) / (2 * g.cellM)
        val dzdy = (at(c, r - 1) - at(c, r + 1)) / (2 * g.cellM)   // row 0 is north
        // normal (-dzdx, -dzdy, 1), light (-1, 1, sqrt2) normalised
        val nl = sqrt(dzdx * dzdx + dzdy * dzdy + 1.0)
        val dot = (dzdx * 1.0 - dzdy * 1.0 + sqrt(2.0)) / (nl * 2.0)
        return (0.25 + 0.75 * dot.coerceIn(0.0, 1.0))
    }

    /** Picture size for [b] with its longer side [maxSide] pixels. */
    fun overheadSize(b: ReviewBounds, maxSide: Int): Pair<Int, Int> =
        if (b.width >= b.depth) maxSide to max(1, (maxSide * b.depth / b.width).toInt())
        else max(1, (maxSide * b.width / b.depth).toInt()) to maxSide

    /** Points from straight above over [b] (north up): the highest point in each pixel; pixels with none stay see-through. */
    fun overheadPoints(p: ReviewPoints, b: ReviewBounds, maxSide: Int, byHeight: Boolean = false): Raster {
        val (w, h) = overheadSize(b, maxSide)
        val px = IntArray(w * h); val top = FloatArray(w * h) { Float.NEGATIVE_INFINITY }
        val colors = if (byHeight) ReviewColors.byHeight(p.xyz, p.count, p.minZ(), p.maxZ()) else p.colors
        val sx = w / b.width; val sy = h / b.depth
        for (i in 0 until p.count) {
            val c = ((p.xyz[i * 3] - b.minX) * sx).toInt(); val r = ((b.maxY - p.xyz[i * 3 + 1]) * sy).toInt()
            if (c !in 0 until w || r !in 0 until h) continue
            val k = r * w + c; val z = p.xyz[i * 3 + 2]
            if (z > top[k]) { top[k] = z; px[k] = colors[i] }
        }
        return Raster(w, h, px)
    }

    /**
     * Ground from straight above over [b]: shaded relief where there is data. No-data places are marked with grey stripes
     * (A07 / W11 "not supported"), never filled from around them; outside the grid stays see-through.
     */
    fun overheadGround(g: ReviewGround, b: ReviewBounds, maxSide: Int): Raster {
        val (w, h) = overheadSize(b, maxSide)
        val px = IntArray(w * h)
        val lo = g.minZ(); val span = max(1e-3f, g.maxZ() - lo)
        for (r in 0 until h) for (c in 0 until w) {
            val x = b.minX + (c + 0.5) * b.width / w; val y = b.maxY - (r + 0.5) * b.depth / h
            val gc = floor((x - g.originX) / g.cellM).toInt(); val gr = floor((g.originY - y) / g.cellM).toInt()
            if (gc !in 0 until g.cols || gr !in 0 until g.rows) continue
            val z = g.at(gc, gr)
            px[r * w + c] = if (z.isNaN()) (if (((c + r) / 4) % 2 == 0) NO_DATA_A else NO_DATA_B)
            else ReviewColors.shade(ReviewColors.mix(0xD8D2C4, ReviewColors.height(((z - lo) / span).toDouble()) and 0xFFFFFF, 0.25), hill(g, gc, gr))
        }
        return Raster(w, h, px)
    }

    const val NO_DATA_A = 0xCC5A6470.toInt()
    const val NO_DATA_B = 0xCC2E353D.toInt()

    /** The pixel column where a swipe divider at [fraction] (0 left, 1 right) splits a [w]-wide picture. */
    fun dividerColumn(fraction: Float, w: Int): Int = (fraction.coerceIn(0f, 1f) * w).toInt().coerceIn(0, w)
}
