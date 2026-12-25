package com.dronesurvey.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dronesurvey.app.data.KmlFile
import com.dronesurvey.app.data.MapSettings
import com.dronesurvey.core.FlyZone
import com.dronesurvey.core.FlyZones
import com.dronesurvey.core.Footprint
import com.dronesurvey.core.KmlGeometry
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MapLayers
import com.dronesurvey.core.Telemetry
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource

private const val GLYPHS = "https://demotiles.maplibre.org/font/{fontstack}/{range}.pbf"
private const val FONT = "Open Sans Semibold"
private const val FALLBACK_CENTER_LAT = 39.5
private const val FALLBACK_CENTER_LON = -98.35

/**
 * The map: one background, any lidar layers, KML shapes, the flight track, the camera's footprint and the drone.
 * All picture layers are in the style from the start and only switch on and off, so changing layers never reloads the map.
 */
@Composable
fun MapPanel(
    modifier: Modifier,
    settings: MapSettings,
    telemetry: Telemetry,
    footprint: Footprint?,
    track: List<LatLon>,
    kml: List<KmlFile>,
    onUserMovedMap: () -> Unit,
    interactive: Boolean = true,
    /** Where the drone was last seen, shown faded with a label while the remote is handed to DJI Fly (pack 01, frame 12). */
    lastKnown: LatLon? = null,
    lastKnownYaw: Double? = null,
    /** Feature fork: the ground each photo of this flight covered, and the pilot's phone. */
    coverage: List<List<LatLon>> = emptyList(),
    pilot: LatLon? = null,
    /** The pin picked as a target: a line is drawn to it from the drone. */
    target: LatLon? = null,
    /** A KML or My spots pin was tapped on the full-screen map. */
    onPinTapped: (String, LatLon) -> Unit = { _, _ -> },
    /** Feature fork (pack 03 K): points being measured, whether the shape is closed. */
    measure: List<LatLon> = emptyList(),
    measureClosed: Boolean = false,
    /** Feature fork, guided scan: the area and its photo spots. */
    scan: com.dronesurvey.app.fork.ScanMapData? = null,
    /** Feature fork: while drawing a scan area, every tap on the map adds a corner here; while measuring, a measuring point (and no pin is picked). */
    onMapTap: ((LatLon) -> Unit)? = null,
    /** Feature fork (pack 03 S): a replayed track split at gaps in the log, drawn in place of [track] when not null. */
    trackParts: List<List<LatLon>>? = null,
    /** Feature fork (pack 03 N): the sun's direction from the chosen site. */
    sun: com.dronesurvey.app.fork.SunMapData? = null,
    /** DJI fly zones to draw (shown unless switched off in Map layers). */
    zones: List<FlyZone> = emptyList(),
    /** A fly zone was tapped on the full-screen map. */
    onZoneTapped: (Int) -> Unit = {},
    // which way the camera faces, drawn under the footprint (also on the ground, or looking at the horizon)
    viewCone: List<LatLon> = emptyList(),
    /** The phone's own GPS position and accuracy in metres, drawn as a blue dot; the map centres on it until a drone appears. */
    phone: LatLon? = null,
    phoneAccuracyM: Float? = null,
    /** A long press on the full-screen map: drop a pin there. */
    onLongPress: (LatLon) -> Unit = {},
    /** Feature fork (pack 03 O): mesh nodes from the pilot's radio, with their age at [meshNowMs]. */
    meshNodes: List<com.dronesurvey.core.mesh.MeshNode> = emptyList(),
    meshNowMs: Long = 0,
) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // TextureView mode so the small corner map stacks correctly over and under the video
    val mapView = remember { MapLibre.getInstance(ctx); MapView(ctx, MapLibreMapOptions.createFromAttributes(ctx, null).textureMode(true)).apply { onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var centred by remember { mutableStateOf(false) }
    val movedCb by rememberUpdatedState(onUserMovedMap)
    val tapCb by rememberUpdatedState(onPinTapped)
    val mapTapCb by rememberUpdatedState(onMapTap)
    val zoneTapCb by rememberUpdatedState(onZoneTapped)
    val canTap by rememberUpdatedState(interactive)
    val longCb by rememberUpdatedState(onLongPress)

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart(); Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause(); Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStart()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onResume()
        onDispose { lifecycle.removeObserver(obs); runCatching { mapView.onStop(); mapView.onDestroy() } }
    }

    LaunchedEffect(Unit) {
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isCompassEnabled = true
            m.uiSettings.isAttributionEnabled = true
            m.uiSettings.isLogoEnabled = false
            m.addOnCameraMoveStartedListener { reason -> if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) movedCb() }
            // tap a pin to make it the target; a tap anywhere else does nothing
            m.addOnMapClickListener { ll ->
                // feature fork: while measuring or drawing a scan area, every tap on the big map goes to that tool
                mapTapCb?.let { cb -> cb(LatLon(ll.latitude, ll.longitude)); return@addOnMapClickListener true }
                if (!canTap) return@addOnMapClickListener false
                val pt = m.projection.toScreenLocation(ll)
                val f = runCatching { m.queryRenderedFeatures(pt, "kml-point", "kml-label") }.getOrNull()?.firstOrNull()
                val g = f?.geometry() as? org.maplibre.geojson.Point
                if (f == null || g == null) {
                    // not a pin: a fly zone opens its details
                    val z = runCatching { m.queryRenderedFeatures(pt, "zone-fill") }.getOrNull()?.firstOrNull()
                    val id = z?.let { runCatching { it.getNumberProperty("id")?.toInt() }.getOrNull() } ?: return@addOnMapClickListener false
                    zoneTapCb(id)
                    return@addOnMapClickListener true
                }
                tapCb(f.getStringProperty("name") ?: "Pin", LatLon(g.latitude(), g.longitude()))
                true
            }
            // a long press drops a pin where the finger is (full-screen map only)
            m.addOnMapLongClickListener { ll -> if (canTap && mapTapCb == null) { longCb(LatLon(ll.latitude, ll.longitude)); true } else false }
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(FALLBACK_CENTER_LAT, FALLBACK_CENTER_LON), 3.0))
            m.setStyle(Style.Builder().fromJson(styleJson())) { st ->
                st.addImage("drone", droneIcon())
                st.addImage("pilot", pilotIcon())
                for ((id, d) in com.dronesurvey.app.fork.ForkIcons.SITE_PATHS) st.addImage("site-$id", siteIcon(d))
                style = st
            }
        }
    }

    // picture layers: switch on what the settings say
    LaunchedEffect(style, settings.baseId, settings.lidarOn) {
        val st = style ?: return@LaunchedEffect
        for (l in MapLayers.all) {
            val on = l.id == settings.baseId || settings.lidarOn.containsKey(l.id)
            val op = settings.lidarOn[l.id] ?: 1f
            runCatching { st.getLayer(l.id)?.setProperties(PropertyFactory.visibility(if (on) Property.VISIBLE else Property.NONE), PropertyFactory.rasterOpacity(op)) }
        }
    }

    LaunchedEffect(style, zones, settings.showZones) {
        val st = style ?: return@LaunchedEffect
        setData(st, "zones", if (settings.showZones) zonesGeoJson(zones) else empty())
    }
    LaunchedEffect(style, kml, settings.showKml) {
        val st = style ?: return@LaunchedEffect
        setData(st, "kml", if (settings.showKml) kmlGeoJson(kml) else empty())
    }
    LaunchedEffect(style, track, trackParts, settings.showTrack) {
        val st = style ?: return@LaunchedEffect
        val parts = trackParts
        setData(st, "track", when {
            parts != null -> if (parts.isEmpty()) empty() else fc(listOf(feature(JSONObject().put("type", "MultiLineString")
                .put("coordinates", JSONArray(parts.map { seg -> JSONArray(seg.map { coord(it) }) })))))
            settings.showTrack && track.size >= 2 -> line(track)
            else -> empty()
        })
    }
    LaunchedEffect(style, meshNodes, meshNowMs) {
        val st = style ?: return@LaunchedEffect
        setData(st, "mesh", if (meshNodes.isEmpty()) empty() else com.dronesurvey.app.fork.meshGeoJson(meshNodes, meshNowMs))
    }
    LaunchedEffect(style, sun) {
        val st = style ?: return@LaunchedEffect
        setData(st, "sun", sun?.let { com.dronesurvey.app.fork.sunGeoJson(it) } ?: empty())
    }
    LaunchedEffect(style, footprint, settings.showFootprint, telemetry.position) {
        val st = style ?: return@LaunchedEffect
        val f = footprint
        setData(st, "footprint", if (settings.showFootprint && f != null && f.outline.size >= 3) footprintGeoJson(f, telemetry.position) else empty())
    }
    LaunchedEffect(style, viewCone, settings.showFootprint) {
        val st = style ?: return@LaunchedEffect
        setData(st, "cone", if (settings.showFootprint && viewCone.size >= 4)
            fc(listOf(feature(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(JSONArray(viewCone.map { coord(it) })))))) else empty())
    }
    LaunchedEffect(style, telemetry.position, telemetry.aircraftYawDeg, telemetry.home) {
        val st = style ?: return@LaunchedEffect
        val p = telemetry.position
        setData(st, "drone", if (p != null) point(p, JSONObject().put("yaw", telemetry.aircraftYawDeg ?: 0.0)) else empty())
        setData(st, "home", telemetry.home?.let { point(it, JSONObject().put("label", "H")) } ?: empty())
    }
    LaunchedEffect(style, target, telemetry.position) {
        val st = style ?: return@LaunchedEffect
        val tg = target; val p = telemetry.position
        setData(st, "target", when {
            tg == null -> empty()
            p == null -> point(tg, JSONObject())
            else -> fc(listOf(feature(JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(coord(p)).put(coord(tg))), JSONObject()),
                feature(JSONObject().put("type", "Point").put("coordinates", coord(tg)), JSONObject())))
        })
    }
    LaunchedEffect(style, lastKnown, telemetry.position) {
        val st = style ?: return@LaunchedEffect
        val k = lastKnown
        setData(st, "stale", if (k != null && telemetry.position == null) point(k, JSONObject().put("yaw", lastKnownYaw ?: 0.0)) else empty())
    }
    LaunchedEffect(style, coverage) {
        val st = style ?: return@LaunchedEffect
        setData(st, "coverage", fc(coverage.filter { it.size >= 3 }.mapIndexed { i, ring ->
            feature(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(JSONArray(ring.map { coord(it) }).put(coord(ring.first())))),
                JSONObject().put("newest", i == coverage.lastIndex))
        }))
    }
    LaunchedEffect(style, measure, measureClosed) {
        val st = style ?: return@LaunchedEffect
        val fs = ArrayList<JSONObject>()
        if (measure.size >= 2) {
            val ring = if (measureClosed && measure.size >= 3) measure + measure.first() else measure
            fs += feature(JSONObject().put("type", if (measureClosed && measure.size >= 3) "Polygon" else "LineString")
                .put("coordinates", if (measureClosed && measure.size >= 3) JSONArray().put(JSONArray(ring.map { coord(it) })) else JSONArray(ring.map { coord(it) })))
        }
        measure.forEachIndexed { i, p -> fs += feature(JSONObject().put("type", "Point").put("coordinates", coord(p)), JSONObject().put("n", (i + 1).toString())) }
        setData(st, "measure", fc(fs))
    }
    LaunchedEffect(style, scan) {
        val st = style ?: return@LaunchedEffect
        setData(st, "scan", scan?.let { com.dronesurvey.app.fork.scanGeoJson(it) } ?: empty())
    }
    LaunchedEffect(style, pilot) {
        val st = style ?: return@LaunchedEffect
        setData(st, "pilot", pilot?.let { point(it, JSONObject()) } ?: empty())
    }
    LaunchedEffect(style, phone, phoneAccuracyM) {
        val st = style ?: return@LaunchedEffect
        val ph = phone
        setData(st, "phone", if (ph != null) fc(listOfNotNull(
            phoneAccuracyM?.takeIf { it in 3f..2000f }?.let { feature(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(circleRing(ph, it.toDouble()))), JSONObject().put("kind", "acc")) },
            feature(JSONObject().put("type", "Point").put("coordinates", coord(ph)), JSONObject().put("kind", "dot")))) else empty())
    }
    // follow the drone (or jump to it once when it first appears); with no drone yet, the phone
    LaunchedEffect(map, telemetry.position, settings.follow, phone) {
        val m = map ?: return@LaunchedEffect
        val p = telemetry.position ?: telemetry.home ?: phone ?: return@LaunchedEffect
        if (!centred) { m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), 16.0)); centred = true }
        else if (settings.follow) m.easeCamera(CameraUpdateFactory.newLatLng(LatLng(p.lat, p.lon)), 300)
    }
    LaunchedEffect(map, interactive) {
        map?.uiSettings?.let { it.isScrollGesturesEnabled = interactive; it.isZoomGesturesEnabled = interactive; it.isRotateGesturesEnabled = interactive; it.isTiltGesturesEnabled = interactive }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun setData(st: Style, id: String, json: String) { runCatching { st.getSourceAs<GeoJsonSource>(id)?.setGeoJson(json) } }

/** A circle of [radiusM] round [c] as a closed GeoJSON ring. */
private fun circleRing(c: LatLon, radiusM: Double, steps: Int = 36): JSONArray =
    JSONArray((0..steps).map { i -> coord(com.dronesurvey.core.Geo.destination(c, 360.0 * (i % steps) / steps, radiusM)) })

private fun empty() = """{"type":"FeatureCollection","features":[]}"""
private fun coord(p: LatLon) = JSONArray().put(p.lon).put(p.lat)
private fun feature(geom: JSONObject, props: JSONObject = JSONObject()) = JSONObject().put("type", "Feature").put("geometry", geom).put("properties", props)
private fun fc(features: List<JSONObject>) = JSONObject().put("type", "FeatureCollection").put("features", JSONArray(features)).toString()
private fun point(p: LatLon, props: JSONObject) = fc(listOf(feature(JSONObject().put("type", "Point").put("coordinates", coord(p)), props)))
private fun line(ps: List<LatLon>) = fc(listOf(feature(JSONObject().put("type", "LineString").put("coordinates", JSONArray(ps.map { coord(it) })))))

private fun footprintGeoJson(f: Footprint, drone: LatLon?): String {
    val ring = JSONArray(f.outline.map { coord(it) }).put(coord(f.outline.first()))
    val list = mutableListOf(feature(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(ring)), JSONObject().put("kind", "area").put("clipped", f.clipped)))
    val c = f.center
    if (c != null && drone != null) {
        list += feature(JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(coord(drone)).put(coord(c))), JSONObject().put("kind", "aim"))
        list += feature(JSONObject().put("type", "Point").put("coordinates", coord(c)), JSONObject().put("kind", "centre"))
    }
    return fc(list)
}

/** Every zone part as a filled shape (height-limit parts grey, unlocked zones green), plus a label point per zone. */
private fun zonesGeoJson(zones: List<FlyZone>): String {
    val out = ArrayList<JSONObject>()
    fun ring(ps: List<LatLon>) = JSONArray().put(JSONArray(ps.map { coord(it) }).put(coord(ps.first())))
    // big zones first, so smaller ones (drawn later) stay on top and tappable
    for (z in zones.sortedByDescending { it.radiusM }) {
        val base = if (z.unlocked) ZoneColors.UNLOCKED else ZoneColors.hex(z.category)
        fun props(color: String) = JSONObject().put("id", z.id).put("color", color).put("name", z.name)
            .put("strong", if (z.category == com.dronesurvey.core.ZoneCategory.RESTRICTED && !z.unlocked) 1 else 0)
        val shapes = if (z.parts.isEmpty()) listOfNotNull(z.center?.takeIf { z.radiusM > 0 }?.let { FlyZones.circle(it, z.radiusM) to null })
        else z.parts.mapNotNull { part ->
            val ps = if (part.isPolygon) part.polygon else part.center?.takeIf { part.radiusM > 0 }?.let { FlyZones.circle(it, part.radiusM) }
            ps?.let { it to part.maxHeightM }
        }
        for ((ps, h) in shapes) if (ps.size >= 3) {
            val color = if (h != null && h > 0 && !z.unlocked) ZoneColors.HEIGHT else base
            out += feature(JSONObject().put("type", "Polygon").put("coordinates", ring(ps)), props(color).put("height", h?.let { FlyZones.feet(it) } ?: ""))
        }
        val c = z.center ?: z.parts.firstOrNull()?.let { it.center ?: FlyZones.centroid(it.polygon) }
        if (c != null) out += feature(JSONObject().put("type", "Point").put("coordinates", coord(c)), props(base))
        if (out.size > 5_000) break
    }
    return fc(out)
}

private fun kmlGeoJson(files: List<KmlFile>): String {
    val out = ArrayList<JSONObject>()
    for (f in files) if (f.visible) for (pm in f.doc.placemarks) {
        val props = JSONObject().put("name", pm.name).put("color", pm.colorHex ?: "#FF3D00")
        // feature fork: site marks carry their type, drawn with their own icon
        pm.data["siteType"]?.takeIf { it in com.dronesurvey.app.fork.ForkIcons.SITE_PATHS }?.let { props.put("site", it) }
        for (g in pm.geometries) out += when (g) {
            is KmlGeometry.Point -> feature(JSONObject().put("type", "Point").put("coordinates", coord(g.coord.latLon)), props)
            is KmlGeometry.Line -> feature(JSONObject().put("type", "LineString").put("coordinates", JSONArray(g.coords.map { coord(it.latLon) })), props)
            is KmlGeometry.Polygon -> feature(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(JSONArray(g.outer.map { coord(it.latLon) }))), props)
        }
        if (out.size > 20_000) break   // keeps a huge file from freezing the map
    }
    return fc(out)
}

/** The style: every picture layer (hidden), then KML, track, footprint, home and drone on top. */
private fun styleJson(): String {
    val sources = JSONObject(); val layers = JSONArray()
    layers.put(JSONObject().put("id", "bg").put("type", "background").put("paint", JSONObject().put("background-color", "#102333")))
    for (l in MapLayers.all) {
        sources.put(l.id, JSONObject().put("type", "raster").put("tiles", JSONArray().put(l.tiles)).put("tileSize", l.tileSize)
            .put("minzoom", l.minZoom).put("maxzoom", l.maxZoom).put("attribution", l.attribution))
        layers.put(JSONObject().put("id", l.id).put("type", "raster").put("source", l.id).put("layout", JSONObject().put("visibility", "none"))
            .put("paint", JSONObject().put("raster-opacity", l.defaultOpacity)))
    }
    for (id in listOf("zones", "kml", "coverage", "scan", "track", "cone", "footprint", "target", "home", "pilot", "phone", "measure", "sun", "mesh", "stale", "drone")) sources.put(id, JSONObject().put("type", "geojson").put("data", JSONObject(empty())))
    fun layer(id: String, type: String, source: String, paint: JSONObject, filter: JSONArray? = null, layout: JSONObject? = null) =
        JSONObject().put("id", id).put("type", type).put("source", source).put("paint", paint).apply { filter?.let { put("filter", it) }; layout?.let { put("layout", it) } }
    fun eq(k: String, v: String) = JSONArray().put("==").put(JSONArray().put("get").put(k)).put(v)
    fun geom(t: String) = JSONArray().put("==").put(JSONArray().put("geometry-type")).put(t)
    val color = JSONArray().put("get").put("color")

    // DJI fly zones under everything else of ours
    layers.put(layer("zone-fill", "fill", "zones", JSONObject().put("fill-color", color)
        .put("fill-opacity", JSONArray().put("case").put(JSONArray().put("==").put(JSONArray().put("get").put("strong")).put(1)).put(0.28).put(0.16)), geom("Polygon")))
    layers.put(layer("zone-line", "line", "zones", JSONObject().put("line-color", color).put("line-width", 2).put("line-opacity", 0.9), geom("Polygon")))
    layers.put(layer("zone-label", "symbol", "zones", JSONObject().put("text-color", color).put("text-halo-color", "#000000").put("text-halo-width", 1.5), geom("Point"),
        JSONObject().put("text-field", JSONArray().put("get").put("name")).put("text-font", JSONArray().put(FONT)).put("text-size", 11).put("text-optional", true)))
    layers.put(layer("kml-fill", "fill", "kml", JSONObject().put("fill-color", color).put("fill-opacity", 0.18), geom("Polygon")))
    layers.put(layer("kml-line", "line", "kml", JSONObject().put("line-color", color).put("line-width", 2.5), JSONArray().put("!=").put(JSONArray().put("geometry-type")).put("Point")))
    val plainPoint = JSONArray().put("all").put(geom("Point")).put(JSONArray().put("!").put(JSONArray().put("has").put("site")))
    layers.put(layer("kml-point", "circle", "kml", JSONObject().put("circle-color", color).put("circle-radius", 6).put("circle-stroke-color", "#FFFFFF").put("circle-stroke-width", 2), plainPoint))
    layers.put(layer("kml-label", "symbol", "kml", JSONObject().put("text-color", "#FFFFFF").put("text-halo-color", "#000000").put("text-halo-width", 1.5), geom("Point"),
        JSONObject().put("text-field", JSONArray().put("get").put("name")).put("text-font", JSONArray().put(FONT)).put("text-size", 12)
            .put("text-anchor", "top").put("text-offset", JSONArray().put(0).put(0.8)).put("text-optional", true)))
    // feature fork (Astra pack 03 C): one patch per photo, oldest first, overlaps add up so gaps stand out; the newest gets a
    // dark casing and a white edge
    val newest = JSONArray().put("==").put(JSONArray().put("get").put("newest")).put(true)
    layers.put(layer("cov-fill", "fill", "coverage", JSONObject().put("fill-color", com.dronesurvey.app.fork.ForkColors.COVERAGE_HEX).put("fill-opacity", 0.36)))
    layers.put(layer("cov-line", "line", "coverage", JSONObject().put("line-color", com.dronesurvey.app.fork.ForkColors.COVERAGE_EDGE_HEX).put("line-width", 1.5)))
    layers.put(layer("cov-latest-casing", "line", "coverage", JSONObject().put("line-color", "#081522").put("line-width", 5), newest))
    layers.put(layer("cov-latest", "line", "coverage", JSONObject().put("line-color", "#FFFFFF").put("line-width", 2.5), newest))
    // feature fork, guided scan: the area, its spots (to do, done, the next one) and the line to the next spot; while drawing,
    // the corners and the outline so far
    val kind = { k: String -> JSONArray().put("==").put(JSONArray().put("get").put("kind")).put(k) }
    val sc = com.dronesurvey.app.fork.ScanColors
    layers.put(layer("scan-fill", "fill", "scan", JSONObject().put("fill-color", sc.AREA).put("fill-opacity", 0.10), kind("area")))
    layers.put(layer("scan-edge", "line", "scan", JSONObject().put("line-color", sc.AREA).put("line-width", 2.5).put("line-dasharray", JSONArray().put(3).put(1.5)),
        JSONArray().put("any").put(kind("area")).put(kind("draft-edge"))))
    // a planner mission (core/Mission.kt): the shapes it was built from (dotted, drawn only), the route in order over a dark
    // casing, and the planned takeoff as a white disc
    layers.put(layer("scan-shape", "line", "scan", JSONObject().put("line-color", sc.TODO).put("line-width", 1.5).put("line-dasharray", JSONArray().put(1).put(1.5)), kind("shape")))
    layers.put(layer("scan-route-casing", "line", "scan", JSONObject().put("line-color", sc.EDGE).put("line-width", 4.5), kind("route")))
    layers.put(layer("scan-route", "line", "scan", JSONObject().put("line-color", sc.TODO).put("line-width", 2), kind("route")))
    layers.put(layer("scan-takeoff", "circle", "scan", JSONObject().put("circle-color", "#FFFFFF").put("circle-radius", 6).put("circle-stroke-color", sc.EDGE).put("circle-stroke-width", 2.5), kind("takeoff")))
    // pack 04: to-do spots hollow (dark with a light ring), done spots filled teal, the next spot a yellow bullseye drawn last,
    // so the state reads by shape as well as colour; corners being drawn are numbered
    layers.put(layer("scan-todo", "circle", "scan", JSONObject().put("circle-color", sc.EDGE).put("circle-radius", 4.5).put("circle-stroke-color", sc.TODO).put("circle-stroke-width", 1.5), kind("todo")))
    layers.put(layer("scan-done", "circle", "scan", JSONObject().put("circle-color", sc.DONE).put("circle-radius", 5).put("circle-stroke-color", sc.EDGE).put("circle-stroke-width", 1.5), kind("done")))
    layers.put(layer("scan-done-dot", "circle", "scan", JSONObject().put("circle-color", sc.EDGE).put("circle-radius", 1.5), kind("done")))
    layers.put(layer("scan-aim", "line", "scan", JSONObject().put("line-color", sc.TARGET).put("line-width", 2.5).put("line-dasharray", JSONArray().put(2).put(1.5)), kind("aim")))
    layers.put(layer("scan-corner", "circle", "scan", JSONObject().put("circle-color", sc.EDGE).put("circle-radius", 11).put("circle-stroke-color", sc.AREA).put("circle-stroke-width", 2.5), kind("corner")))
    layers.put(layer("scan-corner-n", "symbol", "scan", JSONObject().put("text-color", "#FFFFFF"), kind("corner"),
        JSONObject().put("text-field", JSONArray().put("get").put("n")).put("text-font", JSONArray().put(FONT)).put("text-size", 12).put("text-allow-overlap", true)))
    layers.put(layer("scan-target", "circle", "scan", JSONObject().put("circle-color", sc.TARGET).put("circle-radius", 9).put("circle-stroke-color", sc.EDGE).put("circle-stroke-width", 2.5), kind("target")))
    layers.put(layer("scan-target-eye", "circle", "scan", JSONObject().put("circle-color", sc.EDGE).put("circle-radius", 3.5), kind("target")))
    layers.put(layer("track", "line", "track", JSONObject().put("line-color", MapColors.TRACK).put("line-width", 3).put("line-opacity", 0.9)))
    layers.put(layer("cone-fill", "fill", "cone", JSONObject().put("fill-color", MapColors.FOOTPRINT_FILL).put("fill-opacity", MapColors.FOOTPRINT_OPACITY * 0.6)))
    layers.put(layer("cone-line", "line", "cone", JSONObject().put("line-color", MapColors.FOOTPRINT_OUTLINE).put("line-width", 1.5).put("line-dasharray", JSONArray().put(3).put(2))))
    layers.put(layer("fp-fill", "fill", "footprint", JSONObject().put("fill-color", MapColors.FOOTPRINT_FILL).put("fill-opacity", MapColors.FOOTPRINT_OPACITY), eq("kind", "area")))
    layers.put(layer("fp-line", "line", "footprint", JSONObject().put("line-color", MapColors.FOOTPRINT_OUTLINE).put("line-width", 2.5), eq("kind", "area")))
    layers.put(layer("fp-aim", "line", "footprint", JSONObject().put("line-color", MapColors.AIM).put("line-width", 1.5).put("line-dasharray", JSONArray().put(2).put(2)), eq("kind", "aim")))
    layers.put(layer("fp-centre", "circle", "footprint", JSONObject().put("circle-color", MapColors.AIM).put("circle-radius", 4).put("circle-stroke-color", MapColors.FOOTPRINT_OUTLINE).put("circle-stroke-width", 1), eq("kind", "centre")))
    layers.put(layer("target-line", "line", "target", JSONObject().put("line-color", "#70F2DF").put("line-width", 2.5).put("line-dasharray", JSONArray().put(2).put(1.5)),
        JSONArray().put("==").put(JSONArray().put("geometry-type")).put("LineString")))
    layers.put(layer("target-ring", "circle", "target", JSONObject().put("circle-color", "rgba(0,0,0,0)").put("circle-radius", 13)
        .put("circle-stroke-color", "#70F2DF").put("circle-stroke-width", 3), JSONArray().put("==").put(JSONArray().put("geometry-type")).put("Point")))
    // the phone: a blue dot with a faint accuracy circle (under the home point and the drone)
    layers.put(layer("phone-acc", "fill", "phone", JSONObject().put("fill-color", "#2F80ED").put("fill-opacity", 0.15), eq("kind", "acc")))
    layers.put(layer("phone-dot", "circle", "phone", JSONObject().put("circle-color", "#2F80ED").put("circle-radius", 7).put("circle-stroke-color", "#FFFFFF").put("circle-stroke-width", 2.5), eq("kind", "dot")))
    layers.put(layer("home", "circle", "home", JSONObject().put("circle-color", MapColors.HOME).put("circle-radius", 10).put("circle-stroke-color", "#FFFFFF").put("circle-stroke-width", 2)))
    layers.put(layer("home-label", "symbol", "home", JSONObject().put("text-color", "#FFFFFF"),
        layout = JSONObject().put("text-field", "H").put("text-font", JSONArray().put(FONT)).put("text-size", 12).put("text-allow-overlap", true)))
    // feature fork (pack 03 F): the pilot's phone as a blue person, labelled You
    layers.put(layer("pilot", "symbol", "pilot", JSONObject().put("text-color", "#FFFFFF").put("text-halo-color", "#081522").put("text-halo-width", 2),
        layout = JSONObject().put("icon-image", "pilot").put("icon-allow-overlap", true).put("text-field", "You").put("text-font", JSONArray().put(FONT)).put("text-size", 12)
            .put("text-anchor", "top").put("text-offset", JSONArray().put(0).put(1.5)).put("text-allow-overlap", true)))
    // feature fork (pack 03 J02): site marks as yellow discs with their type's icon (the name comes from kml-label)
    layers.put(layer("kml-site", "symbol", "kml", JSONObject(), JSONArray().put("has").put("site"),
        JSONObject().put("icon-image", JSONArray().put("concat").put("site-").put(JSONArray().put("get").put("site"))).put("icon-allow-overlap", true)))
    // feature fork (pack 03 K): measure line or area, with numbered handles
    layers.put(layer("measure-fill", "fill", "measure", JSONObject().put("fill-color", com.dronesurvey.app.fork.ForkColors.PILOT_HEX).put("fill-opacity", 0.28), geom("Polygon")))
    layers.put(layer("measure-casing", "line", "measure", JSONObject().put("line-color", "#081522").put("line-width", 6), JSONArray().put("!=").put(JSONArray().put("geometry-type")).put("Point")))
    layers.put(layer("measure-line", "line", "measure", JSONObject().put("line-color", com.dronesurvey.app.fork.ForkColors.PILOT_HEX).put("line-width", 3), JSONArray().put("!=").put(JSONArray().put("geometry-type")).put("Point")))
    layers.put(layer("measure-handle", "circle", "measure", JSONObject().put("circle-color", "#081522").put("circle-radius", 12).put("circle-stroke-color", com.dronesurvey.app.fork.ForkColors.PILOT_HEX).put("circle-stroke-width", 3), geom("Point")))
    layers.put(layer("measure-num", "symbol", "measure", JSONObject().put("text-color", "#FFFFFF"), geom("Point"),
        JSONObject().put("text-field", JSONArray().put("get").put("n")).put("text-font", JSONArray().put(FONT)).put("text-size", 12).put("text-allow-overlap", true)))
    // feature fork (pack 03 O04): mesh nodes as purple dots with name and age; old fixes muted, never dropped
    val meshColor = JSONArray().put("get").put("color")
    val meshStale = JSONArray().put("==").put(JSONArray().put("get").put("stale")).put(true)
    layers.put(layer("mesh-dot", "circle", "mesh", JSONObject().put("circle-color", meshColor).put("circle-radius", 8).put("circle-stroke-color", "#081522").put("circle-stroke-width", 2.5)
        .put("circle-opacity", JSONArray().put("case").put(meshStale).put(0.55).put(1.0))))
    layers.put(layer("mesh-label", "symbol", "mesh", JSONObject().put("text-color", meshColor).put("text-halo-color", "#081522").put("text-halo-width", 2),
        layout = JSONObject().put("text-field", JSONArray().put("get").put("label")).put("text-font", JSONArray().put(FONT)).put("text-size", 12)
            .put("text-anchor", "left").put("text-offset", JSONArray().put(1.1).put(0)).put("text-optional", true)))
    // feature fork (pack 03 N01): a dashed yellow line from the site toward the sun, a sun disc and the bearing
    val sunHex = com.dronesurvey.app.fork.SunReplayColors.SUN_HEX
    layers.put(layer("sun-casing", "line", "sun", JSONObject().put("line-color", "#081522").put("line-width", 6), eq("kind", "line")))
    layers.put(layer("sun-line", "line", "sun", JSONObject().put("line-color", sunHex).put("line-width", 3).put("line-dasharray", JSONArray().put(2).put(1.2)), eq("kind", "line")))
    layers.put(layer("sun-disc", "circle", "sun", JSONObject().put("circle-color", sunHex).put("circle-radius", 13).put("circle-stroke-color", "#081522").put("circle-stroke-width", 3), eq("kind", "sun")))
    layers.put(layer("sun-label", "symbol", "sun", JSONObject().put("text-color", sunHex).put("text-halo-color", "#081522").put("text-halo-width", 2.5), eq("kind", "sun"),
        JSONObject().put("text-field", JSONArray().put("get").put("label")).put("text-font", JSONArray().put(FONT)).put("text-size", 14)
            .put("text-anchor", "left").put("text-offset", JSONArray().put(1.6).put(0)).put("text-allow-overlap", true)))
    layers.put(layer("stale", "symbol", "stale", JSONObject().put("icon-opacity", 0.6).put("text-color", "#FFFFFF").put("text-halo-color", "#081522").put("text-halo-width", 2),
        layout = JSONObject().put("icon-image", "drone").put("icon-rotate", JSONArray().put("get").put("yaw")).put("icon-rotation-alignment", "map")
            .put("icon-allow-overlap", true).put("text-field", "Last known position").put("text-font", JSONArray().put(FONT)).put("text-size", 13)
            .put("text-anchor", "bottom").put("text-offset", JSONArray().put(0).put(-1.6)).put("text-allow-overlap", true)))
    layers.put(layer("drone", "symbol", "drone", JSONObject(), layout = JSONObject().put("icon-image", "drone").put("icon-rotate", JSONArray().put("get").put("yaw"))
        .put("icon-rotation-alignment", "map").put("icon-allow-overlap", true).put("icon-ignore-placement", true).put("icon-size", 1.0)))
    return JSONObject().put("version", 8).put("glyphs", GLYPHS).put("sources", sources).put("layers", layers).toString()
}

/** A white arrow with a dark edge, pointing up (north) before rotation. */
private fun droneIcon(): Bitmap {
    val s = 72
    val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val path = Path().apply { moveTo(s / 2f, 4f); lineTo(s - 12f, s - 10f); lineTo(s / 2f, s - 24f); lineTo(12f, s - 10f); close() }
    // map.drone white with a map.droneCore edge (tokens.json)
    c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF007586.toInt(); style = Paint.Style.STROKE; strokeWidth = 7f; strokeJoin = Paint.Join.ROUND })
    c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL })
    return b
}

/** Feature fork (Astra pack 03 F): a blue disc (pilotMeasureOffline) with a dark ring and a dark person. */
private fun pilotIcon(): Bitmap {
    val s = 64
    val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val dark = 0xFF081522.toInt()
    c.drawCircle(s / 2f, s / 2f, s / 2f - 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF81CDFF.toInt() })
    c.drawCircle(s / 2f, s / 2f, s / 2f - 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dark; style = Paint.Style.STROKE; strokeWidth = 4f })
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dark }
    c.drawCircle(s / 2f, s * 0.36f, s * 0.12f, ink)
    c.drawPath(Path().apply { moveTo(s * 0.24f, s * 0.76f); quadTo(s * 0.26f, s * 0.52f, s / 2f, s * 0.52f); quadTo(s * 0.74f, s * 0.52f, s * 0.76f, s * 0.76f); close() }, ink)
    return b
}

/** Feature fork (pack 03 J02): a site mark as a yellow disc (01A demo colour) with a dark ring and its dark icon. */
private fun siteIcon(pathData: String): Bitmap {
    val s = 64
    val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val dark = 0xFF081522.toInt()
    c.drawCircle(s / 2f, s / 2f, s / 2f - 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFDA47.toInt() })
    c.drawCircle(s / 2f, s / 2f, s / 2f - 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dark; style = Paint.Style.STROKE; strokeWidth = 4f })
    runCatching {
        val path = androidx.core.graphics.PathParser.createPathFromPathData(pathData)
        c.save(); c.translate(s * 0.2f, s * 0.2f); c.scale(s * 0.6f / 24f, s * 0.6f / 24f)
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dark; style = Paint.Style.STROKE; strokeWidth = 2.4f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND })
        c.restore()
    }
    return b
}
