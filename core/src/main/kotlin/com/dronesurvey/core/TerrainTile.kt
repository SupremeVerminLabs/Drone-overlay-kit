package com.dronesurvey.core

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/*
 * AWS Terrain Tiles ("terrarium" PNG web-map tiles, https://registry.opendata.aws/terrain-tiles/): ground height above sea
 * level packed into each pixel's red, green and blue. In the US the source is USGS 3DEP; zoom 13 pixels are about 15 m
 * across at mid latitudes. Used by the synthetic view, which needs heights for a whole area at once. Pure maths here; the
 * app downloads, caches and decodes the PNGs.
 */

/** One tile's address. */
data class TileId(val z: Int, val x: Int, val y: Int) {
    val url: String get() = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/$z/$x/$y.png"
    val key: String get() = "$z/$x/$y"
}

/** One decoded tile: [size] x [size] heights in metres above sea level, row 0 at the north edge; NaN = no data. */
class HeightTile(val id: TileId, val size: Int, val heights: FloatArray) {
    init { require(size > 1 && heights.size == size * size) }

    /** Height at [p] (bilinear between the four pixel centres around it), or null outside the tile or next to missing data. */
    fun heightAt(p: LatLon): Double? {
        val (fx, fy) = Terrarium.tileXY(p, id.z)
        val px = (fx - id.x) * size - 0.5
        val py = (fy - id.y) * size - 0.5
        if (px < -0.5 || py < -0.5 || px > size - 0.5 || py > size - 0.5) return null
        // at the tile's outer half-pixel there is no neighbour inside the tile: use the edge pixel itself
        val cx = px.coerceIn(0.0, size - 1.0); val cy = py.coerceIn(0.0, size - 1.0)
        val x0 = floor(cx).toInt().coerceAtMost(size - 2); val y0 = floor(cy).toInt().coerceAtMost(size - 2)
        val tx = cx - x0; val ty = cy - y0
        val a = heights[y0 * size + x0]; val b = heights[y0 * size + x0 + 1]
        val c = heights[(y0 + 1) * size + x0]; val d = heights[(y0 + 1) * size + x0 + 1]
        if (a.isNaN() || b.isNaN() || c.isNaN() || d.isNaN()) return null
        val top = a + (b - a) * tx; val bottom = c + (d - c) * tx
        return top + (bottom - top) * ty
    }
}

object Terrarium {
    /** The zoom the synthetic view reads: about 15 m pixels at mid latitudes, 4 x 4 km per tile. */
    const val ZOOM = 13
    const val TILE_SIZE = 256

    /** Height in metres from one pixel's colour (0..255 each). */
    fun decode(r: Int, g: Int, b: Int): Double = r * 256.0 + g + b / 256.0 - 32768.0

    /** Height from an Android-style ARGB pixel; NaN for a transparent pixel (no data). */
    fun decodeArgb(argb: Int): Float {
        if ((argb ushr 24) == 0) return Float.NaN
        val h = decode((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
        // values outside anything on Earth are a broken tile, not ground
        return if (h < -12000.0 || h > 9000.0) Float.NaN else h.toFloat()
    }

    /** Fractional web-map tile coordinates of [p] at zoom [z]. */
    fun tileXY(p: LatLon, z: Int): Pair<Double, Double> {
        val n = (1 shl z).toDouble()
        val lat = p.lat.coerceIn(-85.05112878, 85.05112878)
        val x = (p.lon + 180.0) / 360.0 * n
        val latR = Geo.rad(lat)
        val y = (1.0 - ln(tan(latR) + 1.0 / cos(latR)) / PI) / 2.0 * n
        return x to y
    }

    fun tileOf(p: LatLon, z: Int = ZOOM): TileId {
        val (x, y) = tileXY(p, z)
        val n = 1 shl z
        return TileId(z, floor(x).toInt().coerceIn(0, n - 1), floor(y).toInt().coerceIn(0, n - 1))
    }

    /** North-west corner of a tile. */
    fun corner(id: TileId): LatLon {
        val n = (1 shl id.z).toDouble()
        val lon = id.x / n * 360.0 - 180.0
        val lat = Geo.deg(atan(sinh(PI * (1 - 2 * id.y / n))))
        return LatLon(lat, lon)
    }

    /** Every tile within [radiusM] of [center], nearest first (the order to fetch them in). */
    fun tilesAround(center: LatLon, radiusM: Double, z: Int = ZOOM): List<TileId> {
        val ne = Geo.destination(Geo.destination(center, 0.0, radiusM), 90.0, radiusM)
        val sw = Geo.destination(Geo.destination(center, 180.0, radiusM), 270.0, radiusM)
        val a = tileOf(LatLon(ne.lat, sw.lon), z); val b = tileOf(LatLon(sw.lat, ne.lon), z)
        val (cx, cy) = tileXY(center, z)
        val out = ArrayList<TileId>()
        for (x in minOf(a.x, b.x)..maxOf(a.x, b.x)) for (y in minOf(a.y, b.y)..maxOf(a.y, b.y)) out += TileId(z, x, y)
        return out.sortedBy { (it.x + 0.5 - cx) * (it.x + 0.5 - cx) + (it.y + 0.5 - cy) * (it.y + 0.5 - cy) }
    }
}
