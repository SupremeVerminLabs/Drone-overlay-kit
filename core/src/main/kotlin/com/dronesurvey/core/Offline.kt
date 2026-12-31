package com.dronesurvey.core

import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/** A box on the ground in degrees: south, west, north, east. */
data class GeoBox(val s: Double, val w: Double, val n: Double, val e: Double) {
    val valid: Boolean get() = listOf(s, w, n, e).all { it.isFinite() } && n > s && e > w && s >= -85.0 && n <= 85.0 && w >= -180.0 && e <= 180.0
    val centre: LatLon get() = LatLon((s + n) / 2, (w + e) / 2)
    fun contains(p: LatLon): Boolean = p.lat in s..n && p.lon in w..e
    fun overlaps(o: GeoBox): Boolean = o.s < n && o.n > s && o.w < e && o.e > w
    /** East-west size through the middle, metres. */
    val widthM: Double get() = Geo.distanceM(LatLon(centre.lat, w), LatLon(centre.lat, e))
    /** North-south size, metres. */
    val heightM: Double get() = Geo.distanceM(LatLon(s, centre.lon), LatLon(n, centre.lon))

    /** "1.2 × 0.8 km" or "650 × 400 m". */
    fun sizeText(): String {
        val wM = widthM; val hM = heightM
        return if (max(wM, hM) >= 1000) String.format(Locale.ROOT, "%.1f × %.1f km", wM / 1000, hM / 1000)
        else String.format(Locale.ROOT, "%.0f × %.0f m", wM, hM)
    }
}

/** Web Mercator tile numbers (z/x/y, y counted from the north): the grid every map tile service uses. */
object TileMath {
    private const val MAX_LAT = 85.05112878

    fun x(lon: Double, z: Int): Int { val n = 1 shl z; return floor((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1) }

    fun y(lat: Double, z: Int): Int {
        val n = 1 shl z; val r = Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))
        return floor((1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
    }

    /** Tiles covering [b] at zoom [z]. */
    fun count(b: GeoBox, z: Int): Long = (x(b.e, z) - x(b.w, z) + 1).toLong() * (y(b.s, z) - y(b.n, z) + 1)

    /** Tiles covering [b] at zooms [zMin]..[zMax] (an empty range counts nothing). */
    fun count(b: GeoBox, zMin: Int, zMax: Int): Long = if (zMax < zMin) 0 else (zMin..zMax).sumOf { count(b, it) }

    /** Ground size of one tile pixel in metres at [lat], for a [tilePx] wide tile. */
    fun metresPerPixel(z: Int, lat: Double, tilePx: Int = 256): Double = 2 * PI * 6378137.0 * cos(Math.toRadians(lat)) / ((1 shl z) * tilePx)
}

/** One thing the Going offline tab can save, and whether its server allows saving it ahead of time. */
data class OfflineItem(
    val id: String,
    val label: String,
    /** Lowest and highest zoom the server draws. */
    val minZoom: Int,
    val maxZoom: Int,
    /** A rough average size of one saved tile, for the estimate before downloading (the real size is shown afterwards). */
    val bytesPerTile: Long,
    /** Null when it can be saved; otherwise why not, in plain words. */
    val notAllowed: String? = null,
) {
    val allowed: Boolean get() = notAllowed == null
}

/**
 * What can be saved for offline use, and the limits on one download. Only map layers whose providers allow saving areas
 * ahead of time are offered: the USGS lidar drawings and USGS basemaps (public domain, The National Map). OpenStreetMap's tile
 * policy forbids bulk downloads for offline use, and OpenTopoMap runs on donated servers and asks for no bulk downloads, so
 * those two are listed but switched off; tiles you've looked at stay in the phone's map cache either way.
 */
object OfflineCatalog {
    /** Most map pieces in one download. Keeps each download to something USGS's servers draw in reasonable time. */
    const val MAX_TILES = 25_000L
    /** Lowest zoom offered: anything coarser is a few tiles and comes with the next zoom anyway. */
    const val MIN_ZOOM = 8

    private const val OSM_NO = "OpenStreetMap's tile rules don't allow saving areas for offline use. Places you've viewed stay in the map cache."
    private const val OTM_NO = "OpenTopoMap asks apps not to bulk download its tiles. Places you've viewed stay in the map cache."

    val items: List<OfflineItem> = MapLayers.lidar.map { l ->
        val bytes = when (l.id) {
            "lidar:c5", "lidar:c10" -> 25_000L                // mostly see-through lines
            "lidar:coverage" -> 4_000L
            "lidar:tinted" -> 260_000L                        // full colour
            else -> 170_000L                                  // grey hillshades, slope, aspect at 512 px
        }
        OfflineItem(l.id, l.label, l.minZoom, l.maxZoom, bytes)
    } + MapLayers.bases.map { b ->
        when (b.id) {
            "base:osm" -> OfflineItem(b.id, b.label, b.minZoom, b.maxZoom, 15_000L, OSM_NO)
            "base:opentopo" -> OfflineItem(b.id, b.label, b.minZoom, b.maxZoom, 30_000L, OTM_NO)
            "base:imagery" -> OfflineItem(b.id, b.label, b.minZoom, b.maxZoom, 90_000L)   // 512 px photos
            "base:imageryFast" -> OfflineItem(b.id, b.label, b.minZoom, b.maxZoom, 28_000L)
            else -> OfflineItem(b.id, b.label, b.minZoom, b.maxZoom, 22_000L)
        }
    }

    fun byId(id: String): OfflineItem? = items.firstOrNull { it.id == id }

    /** The zooms of [item] that fall inside [zMin]..[zMax] (lidar is drawn to zoom 17, the USGS basemaps to 16). */
    fun zooms(item: OfflineItem, zMin: Int, zMax: Int): IntRange = max(zMin, item.minZoom)..min(zMax, item.maxZoom)

    data class Estimate(val tiles: Long, val bytes: Long, val perItem: Map<String, Long>) {
        val tooMany: Boolean get() = tiles > MAX_TILES
    }

    fun estimate(box: GeoBox, ids: Collection<String>, zMin: Int, zMax: Int): Estimate {
        var tiles = 0L; var bytes = 0L; val per = LinkedHashMap<String, Long>()
        for (id in ids) {
            val it = byId(id) ?: continue
            if (!it.allowed) continue
            val r = zooms(it, zMin, zMax)
            val n = TileMath.count(box, r.first, r.last)
            per[id] = n; tiles += n; bytes += n * it.bytesPerTile
        }
        return Estimate(tiles, bytes, per)
    }

    /** "zoom 17 (about 0.6 m per pixel)": lidar pictures are 512 px for each 256 px map tile, so twice the detail. */
    fun zoomText(z: Int, lat: Double): String {
        val m = TileMath.metresPerPixel(z, lat, 512)
        return "zoom $z (about " + (if (m < 10) String.format(Locale.ROOT, "%.1f", m) else String.format(Locale.ROOT, "%.0f", m)) + " m per pixel)"
    }
}

/** Where a grid of heights sits: [cols] × [rows] cells, the top-left cell's outer corner at ([west], [north]), cells [dLon] × [dLat] degrees. */
data class GridPlace(val cols: Int, val rows: Int, val west: Double, val north: Double, val dLon: Double, val dLat: Double) {
    val east: Double get() = west + cols * dLon
    val south: Double get() = north - rows * dLat
    val box: GeoBox get() = GeoBox(south, west, north, east)
    fun contains(p: LatLon): Boolean = p.lat >= south && p.lat <= north && p.lon >= west && p.lon <= east

    /**
     * Height at [p] by bilinear interpolation between the four nearest cell centres; null outside the grid or where any of
     * the four is missing (NaN). [at] reads one cell (col, row from the top-left).
     */
    fun sample(p: LatLon, at: (Int, Int) -> Float): Double? {
        if (!contains(p) || cols < 1 || rows < 1) return null
        val fc = (p.lon - west) / dLon - 0.5; val fr = (north - p.lat) / dLat - 0.5
        val c0 = floor(fc).toInt().coerceIn(0, max(0, cols - 2)); val r0 = floor(fr).toInt().coerceIn(0, max(0, rows - 2))
        val c1 = min(c0 + 1, cols - 1); val r1 = min(r0 + 1, rows - 1)
        val tx = (fc - c0).coerceIn(0.0, 1.0); val ty = (fr - r0).coerceIn(0.0, 1.0)
        val a = at(c0, r0); val b = at(c1, r0); val c = at(c0, r1); val d = at(c1, r1)
        if (a.isNaN() || b.isNaN() || c.isNaN() || d.isNaN()) return null
        return a * (1 - tx) * (1 - ty) + b * tx * (1 - ty) + c * (1 - tx) * ty + d * tx * ty
    }
}

/** One request for raw heights: a piece of the area small enough for one answer from USGS. */
data class HeightPiece(val place: GridPlace) {
    /** USGS 3DEP exportImage for this piece: 32-bit float heights in metres, WGS84 degrees, Deflate-compressed GeoTIFF. */
    val url: String get() {
        val p = place
        val bbox = String.format(Locale.ROOT, "%.8f,%.8f,%.8f,%.8f", p.west, p.south, p.east, p.north)
        return "${Usgs3dep.EXPORT}?bbox=$bbox&bboxSR=4326&imageSR=4326&size=${p.cols},${p.rows}&format=tiff&pixelType=F32" +
            "&noData=-9999&noDataInterpretation=esriNoDataMatchAny&interpolation=RSP_BilinearInterpolation&compression=LZ77" +
            "&renderingRule=${Usgs3dep.rule("None")}&f=image"
    }
    val cells: Long get() = place.cols.toLong() * place.rows
}

/**
 * Plans saving raw ground heights (not pictures) for an area: 1 m cells where USGS has lidar, split into pieces of at most
 * [PIECE_PX] × [PIECE_PX] cells. Big areas get coarser cells so one download stays under [MAX_CELLS].
 */
object HeightPlan {
    const val PIECE_PX = 1500
    /** About 120 MB of saved heights. */
    const val MAX_CELLS = 30_000_000L
    val CELL_STEPS = listOf(1.0, 2.0, 3.0, 5.0, 10.0)

    fun cells(box: GeoBox, cellM: Double): Long = ceil(box.widthM / cellM).toLong().coerceAtLeast(1) * ceil(box.heightM / cellM).toLong().coerceAtLeast(1)

    /** The finest cell size (metres) that keeps [box] under [MAX_CELLS]; null if even 10 m cells are too many. */
    fun cellFor(box: GeoBox): Double? = CELL_STEPS.firstOrNull { cells(box, it) <= MAX_CELLS }

    /** Saved size on the phone: 4 bytes a cell. */
    fun bytes(box: GeoBox, cellM: Double): Long = cells(box, cellM) * 4

    fun pieces(box: GeoBox, cellM: Double): List<HeightPiece> {
        if (!box.valid) return emptyList()
        val lat = box.centre.lat
        val dLat = cellM / 110_574.0
        val dLon = cellM / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        val cols = ceil((box.e - box.w) / dLon).toInt().coerceAtLeast(1)
        val rows = ceil((box.n - box.s) / dLat).toInt().coerceAtLeast(1)
        val out = ArrayList<HeightPiece>()
        var r = 0
        while (r < rows) {
            val h = min(PIECE_PX, rows - r)
            var c = 0
            while (c < cols) {
                val w = min(PIECE_PX, cols - c)
                out += HeightPiece(GridPlace(w, h, box.w + c * dLon, box.n - r * dLat, dLon, dLat))
                c += w
            }
            r += h
        }
        return out
    }
}
