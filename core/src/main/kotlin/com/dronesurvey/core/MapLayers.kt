package com.dronesurvey.core

import java.net.URLEncoder
import java.util.Locale

/** What kind of layer a [MapLayer] is, so the layer list can group them. */
enum class LayerGroup { BASE, LIDAR }

/**
 * One switchable picture layer on the map. [tiles] is a MapLibre tile address: {z}/{x}/{y} for ordinary tiles, or
 * {bbox-epsg-3857} for services that draw a picture for any box (the USGS lidar service). All are free and need no key.
 */
data class MapLayer(
    val id: String,
    val label: String,
    val group: LayerGroup,
    val tiles: String,
    val tileSize: Int,
    val minZoom: Int,
    val maxZoom: Int,
    val attribution: String,
    val defaultOpacity: Float,
)

/**
 * USGS 3D Elevation Program (3DEP) elevation service: pictures drawn on request from the best elevation USGS has. Where an
 * area was flown with lidar that is the 1 m bare-earth model (once the map is zoomed in to about 14); elsewhere the 10 m model.
 * United States only; public domain. The same service and drawing styles as Field Survey Camera and US Lidar Map.
 */
object Usgs3dep {
    const val HOST = "elevation.nationalmap.gov"
    const val EXPORT = "https://$HOST/arcgis/rest/services/3DEPElevation/ImageServer/exportImage"
    const val INDEX = "https://index.nationalmap.gov/arcgis/rest/services/3DEPElevationIndex/MapServer/export"
    const val ATTRIBUTION = "USGS 3D Elevation Program (public domain)"
    const val PIXELS = 512

    /** {"rasterFunction":"<name>"} URL-encoded, so the tile address has no braces or spaces apart from MapLibre's own token. */
    fun rule(rasterFunction: String): String =
        URLEncoder.encode("{\"rasterFunction\":\"$rasterFunction\"}", "UTF-8").replace("+", "%20")

    fun tiles(rasterFunction: String): String =
        "$EXPORT?bbox={bbox-epsg-3857}&bboxSR=3857&imageSR=3857&size=$PIXELS,$PIXELS&format=png32&renderingRule=${rule(rasterFunction)}&f=image"

    /** Filled where 1 m lidar has been flown (layer 1 of the 3DEP index). */
    val coverageTiles: String =
        "$INDEX?bbox={bbox-epsg-3857}&bboxSR=3857&imageSR=3857&size=$PIXELS,$PIXELS&format=png32&transparent=true&layers=show:1&f=image"

    /** USGS Elevation Point Query Service: ground height at one point, metres, from the same 3DEP elevation. */
    fun pointQueryUrl(p: LatLon): String =
        String.format(Locale.ROOT, "https://epqs.nationalmap.gov/v1/json?x=%.7f&y=%.7f&wkid=4326&units=Meters&includeDate=false", p.lon, p.lat)

    /** Height from an EPQS answer ({"value": 812.34, ...}), or null for "no data" or an error answer. */
    fun parsePointQuery(json: String): Double? {
        val m = Regex("\"value\"\\s*:\\s*\"?(-?[0-9]+(?:\\.[0-9]+)?)\"?").find(json) ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        return v.takeIf { it > -1000 && it < 9000 }   // the service answers -1000000 where it has no elevation
    }
}

/**
 * USGS NAIP Plus: NAIP and finer state aerial photos (about 0.3 m in many places, 1 m elsewhere), public domain, US only.
 * An ArcGIS ImageServer that draws a picture for any box, so each 256-px tile asks for a 512 px picture. Same service as the planner.
 */
object Naip {
    const val ATTRIBUTION = "USGS, USDA: NAIP orthoimagery (public domain)"
    const val TILES = "https://imagery.nationalmap.gov/arcgis/rest/services/USGSNAIPPlus/ImageServer/exportImage" +
        "?bbox={bbox-epsg-3857}&bboxSR=3857&imageSR=3857&size=512,512&format=jpgpng&transparent=false&f=image"
}

/**
 * Google's satellite map (Map Tiles API) with the pilot's own Google Maps Platform key: sharper and quicker than the free
 * maps, worldwide, to zoom 22. Not in [MapLayers.bases]: its address needs a session made at run time, and Google's terms
 * don't allow saving its tiles, so it never goes into an offline download. Same source as the planner's Google choice.
 */
object GoogleTiles {
    const val ID = "base:google"
    const val LABEL = "Satellite, Google (your own key)"
    const val ATTRIBUTION = "Google"
    const val MAX_ZOOM = 22
    const val SESSION_BODY = """{"mapType":"satellite","language":"en-US","region":"US"}"""

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    fun sessionUrl(key: String) = "https://tile.googleapis.com/v1/createSession?key=${enc(key)}"
    fun tiles(session: String, key: String) = "https://tile.googleapis.com/v1/2dtiles/{z}/{x}/{y}?session=${enc(session)}&key=${enc(key)}"

    /** Google's copyright lines for the box on screen, which must be shown with its map. */
    fun viewportUrl(session: String, key: String, zoom: Int, north: Double, south: Double, east: Double, west: Double): String =
        "https://tile.googleapis.com/tile/v1/viewport?session=${enc(session)}&key=${enc(key)}" +
            String.format(Locale.ROOT, "&zoom=%d&north=%.6f&south=%.6f&east=%.6f&west=%.6f", zoom.coerceIn(0, MAX_ZOOM), north, south, east, west)

    fun parseSession(json: String): String? = Regex("\"session\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.get(1)
    fun parseCopyright(json: String): String? = Regex("\"copyright\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    /** Plain words for a refused session (HTTP status), so the pilot knows what to fix. */
    fun problem(status: Int): String = if (status == 400 || status == 403)
        "Google turned the key down. Check that the Map Tiles API is on for it and its project has billing set up."
    else "Google's map didn't start (HTTP $status)."
}

object MapLayers {
    /** Backgrounds: exactly one shows at a time. */
    val bases: List<MapLayer> = listOf(
        MapLayer("base:osm", "Street map (OpenStreetMap)", LayerGroup.BASE, "https://tile.openstreetmap.org/{z}/{x}/{y}.png", 256, 0, 19,
            "© OpenStreetMap contributors", 1f),
        MapLayer("base:topo", "USGS topo (US only)", LayerGroup.BASE,
            "https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer/tile/{z}/{y}/{x}", 256, 0, 16, "USGS The National Map", 1f),
        // NAIP and state aerial photos, about 0.3-1 m per pixel, drawn per tile at 512 px so they stay sharp on phone screens.
        MapLayer("base:imagery", "Satellite, sharp (USGS aerial photos, US only)", LayerGroup.BASE, Naip.TILES, 256, 0, 19,
            Naip.ATTRIBUTION, 1f),
        // USGS's ready-made tiles: quick, but they stop at zoom 16 (about 2 m per pixel) and blur when zoomed in.
        MapLayer("base:imageryFast", "Satellite, quick (USGS, less detail, US only)", LayerGroup.BASE,
            "https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}", 256, 0, 16, "USGS The National Map", 1f),
        MapLayer("base:opentopo", "OpenTopoMap (contours and trails)", LayerGroup.BASE, "https://tile.opentopomap.org/{z}/{x}/{y}.png", 256, 0, 17,
            "© OpenStreetMap contributors, SRTM | © OpenTopoMap (CC-BY-SA)", 1f),
    )

    /** Lidar layers: any number can show over the background. */
    val lidar: List<MapLayer> = listOf(
        lidarLayer("lidar:multi", "Lidar shade, all sides", "Hillshade Multidirectional", 0.6f),
        lidarLayer("lidar:gray", "Lidar shade, from NW", "Hillshade Gray", 0.6f),
        lidarLayer("lidar:tinted", "Lidar shade, by height", "Hillshade Elevation Tinted", 0.6f),
        lidarLayer("lidar:slope", "Slope steepness", "Slope Map", 0.55f),
        lidarLayer("lidar:aspect", "Which way slopes face", "Aspect Map", 0.5f),
        lidarLayer("lidar:c5", "Contour lines every 5 ft", "Preset 5ft Contour Interval", 1f, minZoom = 15),
        lidarLayer("lidar:c10", "Contour lines every 10 ft", "Preset 10ft Contour Interval", 1f, minZoom = 14),
        MapLayer("lidar:coverage", "Where 1 m lidar exists (USGS index)", LayerGroup.LIDAR, Usgs3dep.coverageTiles, 256, 5, 17, Usgs3dep.ATTRIBUTION, 0.35f),
    )

    val all: List<MapLayer> get() = bases + lidar

    fun byId(id: String): MapLayer? = all.firstOrNull { it.id == id }

    private fun lidarLayer(id: String, label: String, fn: String, opacity: Float, minZoom: Int = 5) =
        // tileSize 256 with 512 px pictures: twice as sharp on a phone screen
        MapLayer(id, label, LayerGroup.LIDAR, Usgs3dep.tiles(fn), 256, minZoom, 17, Usgs3dep.ATTRIBUTION, opacity)
}
