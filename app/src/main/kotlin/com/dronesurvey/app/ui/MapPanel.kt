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
import com.dronesurvey.core.GoogleTiles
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
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.geometry.LatLngQuad
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.data.LocalData
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet

private const val PMAP_TAG = "DroneSurvey/PhoneMap"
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
    /** The pin picked as a target: a line is drawn to it from the drone. */
    target: LatLon? = null,
    /** A KML or My spots pin was tapped on the full-screen map. */
    onPinTapped: (String, LatLon) -> Unit = { _, _ -> },
    /** DJI fly zones to draw (shown unless switched off in Map layers). */
    zones: List<FlyZone> = emptyList(),
    /** A fly zone was tapped on the full-screen map: its ID and the index of the tapped part (null for a zone drawn as one circle). */
    onZoneTapped: (Int, Int?) -> Unit = { _, _ -> },
    /** The zone (and part, or null for all of it) picked on the map, outlined so the pilot sees which one the details are for. */
    selectedZone: Pair<Int, Int?>? = null,
    /** Move the map to this place once (a new value each time it should move again, e.g. View on map). */
    focus: Pair<Long, LatLon>? = null,
    // which way the camera faces, drawn under the footprint (also on the ground, or looking at the horizon)
    viewCone: List<LatLon> = emptyList(),
    /** The phone's own GPS position and accuracy in metres, drawn as a blue dot; the map centres on it until a drone appears. */
    phone: LatLon? = null,
    phoneAccuracyM: Float? = null,
    /** A long press on the full-screen map: drop a pin there. */
    onLongPress: (LatLon) -> Unit = {},
    /** Airport reference points to show (blue), and what to do when one is tapped (its id). Points only, never a zone. */
    airports: List<com.dronesurvey.core.NearbyAirport> = emptyList(),
    onAirportTapped: (String) -> Unit = {},
    /** A mission's route: its spots (to do, done, the next one), takeoff, the shapes it came from, or the field builder's points. */
    scan: com.dronesurvey.app.fork.ScanMapData? = null,
    /** While the field mission builder is tapping out points, every tap on the map goes there (and no pin is picked). */
    onMapTap: ((LatLon) -> Unit)? = null,
    /** With [onMapTap]: a tap on one of the builder's numbered points selects it (its label) instead of adding a point. */
    onPointTapped: ((String) -> Unit)? = null,
    /** Overhead pictures from the planner (docs/PHONE_MAP.md), drawn over the background and under everything else; hidden ones are skipped. */
    phoneMaps: List<com.dronesurvey.app.data.PhoneMap> = emptyList(),
    /** FAA temporary flight restrictions (orange, dashed) and manned aircraft from the online feed (dots with height). Drawing only. */
    tfrs: List<com.dronesurvey.core.Tfr> = emptyList(),
    planes: List<com.dronesurvey.core.Plane> = emptyList(),
    /** Other drones heard through their Remote ID (pink), each with a thin line to its pilot. Drawing only. */
    otherDrones: List<com.dronesurvey.core.RidDrone> = emptyList(),
    /** Threat colours for the rings round planes and drones, keyed "plane:<hex>" / "rid:<sender>" (core AirTraffic); black when missing. */
    trafficRings: Map<String, String> = emptyMap(),
    /** Full-screen map only: the screen px each edge is covered by controls (left, top, right, bottom), from ArLabels.sidePadding. */
    viewPadding: List<Float>? = null,
    /** Where earlier flights from the controller's place had a weak link; drawn only while [MapSettings.showWeakLink] is on. */
    radio: RadioLook? = null,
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
    val zoneTapCb by rememberUpdatedState(onZoneTapped)
    val canTap by rememberUpdatedState(interactive)
    val longCb by rememberUpdatedState(onLongPress)
    val airportCb by rememberUpdatedState(onAirportTapped)
    val mapTapCb by rememberUpdatedState(onMapTap)
    val pointTapCb by rememberUpdatedState(onPointTapped)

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
                // while the field mission builder is tapping out points, every tap on the big map goes there
                mapTapCb?.let { cb ->
                    // a marker tap selects that point before anything is edited (pack 07 frame 23)
                    val hit = pointTapCb?.let {
                        runCatching { m.queryRenderedFeatures(m.projection.toScreenLocation(ll), "scan-corner") }.getOrNull()?.firstOrNull()
                            ?.let { f -> runCatching { f.getStringProperty("n") }.getOrNull() }
                    }
                    if (hit != null) { pointTapCb?.invoke(hit); return@addOnMapClickListener true }
                    cb(LatLon(ll.latitude, ll.longitude)); return@addOnMapClickListener true
                }
                if (!canTap) return@addOnMapClickListener false
                val pt = m.projection.toScreenLocation(ll)
                val f = runCatching { m.queryRenderedFeatures(pt, "kml-point", "kml-label") }.getOrNull()?.firstOrNull()
                val g = f?.geometry() as? org.maplibre.geojson.Point
                if (f == null || g == null) {
                    // an airport point opens its details (checked before zones: an airport sits inside its zone)
                    val a = runCatching { m.queryRenderedFeatures(pt, "airport-dot", "airport-label") }.getOrNull()?.firstOrNull()
                    a?.getStringProperty("id")?.let { airportCb(it); return@addOnMapClickListener true }
                    // not a pin: a fly zone opens its details
                    val z = runCatching { m.queryRenderedFeatures(pt, "zone-fill") }.getOrNull()?.firstOrNull()
                    val id = z?.let { runCatching { it.getNumberProperty("id")?.toInt() }.getOrNull() } ?: return@addOnMapClickListener false
                    // the part keeps its own index, so the details show the part that was tapped (its own height limit)
                    val part = runCatching { z.getNumberProperty("part")?.toInt() }.getOrNull()?.takeIf { it >= 0 }
                    zoneTapCb(id, part)
                    return@addOnMapClickListener true
                }
                tapCb(f.getStringProperty("name") ?: "Pin", LatLon(g.latitude(), g.longitude()))
                true
            }
            // a long press drops a pin where the finger is (full-screen map only)
            m.addOnMapLongClickListener { ll -> if (canTap) { longCb(LatLon(ll.latitude, ll.longitude)); true } else false }
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(FALLBACK_CENTER_LAT, FALLBACK_CENTER_LON), 3.0))
            m.setStyle(Style.Builder().fromJson(styleJson())) { st ->
                st.addImage("drone", droneIcon())
                st.addImage("hatch", hatchTile())
                for (k in com.dronesurvey.core.ContactKind.entries) st.addImage(AirMarks.imageId(k), AirMarks.bitmap(k, (16 * ctx.resources.displayMetrics.density).toInt()))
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
        runCatching { st.getLayer(UNDER_IMAGERY)?.setProperties(PropertyFactory.visibility(if (settings.baseId == "base:imagery") Property.VISIBLE else Property.NONE)) }
    }

    // Google's satellite map with the pilot's own key: a session first (Map Tiles API), then one picture source and layer,
    // under the lidar layers like the other backgrounds. The line under the map is Google's copyright, or what went wrong.
    var google by remember { mutableStateOf<Pair<String, String>?>(null) }   // key to session
    var googleLine by remember { mutableStateOf<String?>(null) }
    var googleAdded by remember { mutableStateOf("") }
    var idle by remember { mutableStateOf(0) }
    val googleOn = settings.baseId == GoogleTiles.ID
    LaunchedEffect(style, googleOn, settings.googleKey) {
        val st = style ?: return@LaunchedEffect
        val key = settings.googleKey
        if (googleOn && key.isBlank()) googleLine = "Google map: add your key in Map layers"
        if (googleOn && key.isNotBlank() && google?.first != key) {
            val r = withContext(Dispatchers.IO) { runCatching { googleSession(key) } }
            r.onSuccess { google = key to it }.onFailure { googleLine = it.message ?: "Google map: no signal" }
        }
        withContext(Dispatchers.Main) {
            val g = google
            if (g != null && (st.getLayer(GoogleTiles.ID) == null || googleAdded != g.first)) {
                // a new key: the old session's source goes first
                st.getLayer(GoogleTiles.ID)?.let { st.removeLayer(it) }
                st.getSource(GoogleTiles.ID)?.let { st.removeSource(it) }
                googleAdded = g.first
                runCatching {
                    st.addSource(RasterSource(GoogleTiles.ID, TileSet("2.2.0", GoogleTiles.tiles(g.second, g.first)).apply {
                        maxZoom = GoogleTiles.MAX_ZOOM.toFloat(); attribution = GoogleTiles.ATTRIBUTION
                    }, 256))
                    val below = MapLayers.lidar.firstOrNull { st.getLayer(it.id) != null }?.id
                    if (below != null) st.addLayerBelow(RasterLayer(GoogleTiles.ID, GoogleTiles.ID), below) else st.addLayer(RasterLayer(GoogleTiles.ID, GoogleTiles.ID))
                }.onFailure { Log.w("DroneSurvey/Map", "Google map not added", it) }
            }
            runCatching { st.getLayer(GoogleTiles.ID)?.setProperties(PropertyFactory.visibility(if (googleOn && g?.first == key) Property.VISIBLE else Property.NONE)) }
        }
    }
    LaunchedEffect(map) { map?.addOnCameraIdleListener { idle++ } }
    LaunchedEffect(idle, google, googleOn) {
        val m = map ?: return@LaunchedEffect
        val g = google ?: return@LaunchedEffect
        if (!googleOn) return@LaunchedEffect
        delay(300)   // one look-up once the map stops, not one per frame
        val b = m.projection.visibleRegion.latLngBounds
        val z = m.cameraPosition.zoom.toInt()
        val line = withContext(Dispatchers.IO) {
            runCatching {
                LocalData.check("Google map")
                val c = URL(GoogleTiles.viewportUrl(g.second, g.first, z, b.latitudeNorth, b.latitudeSouth, b.longitudeEast, b.longitudeWest)).openConnection() as HttpURLConnection
                try { c.connectTimeout = 10_000; c.readTimeout = 10_000; GoogleTiles.parseCopyright(c.inputStream.bufferedReader().readText()) } finally { c.disconnect() }
            }.getOrNull()
        }
        googleLine = "Google" + (line?.let { " · $it" } ?: "")
    }

    LaunchedEffect(style, zones, settings.showZones) {
        val st = style ?: return@LaunchedEffect
        setData(st, "zones", if (settings.showZones) zonesGeoJson(zones) else empty())
    }
    // the picked zone stays outlined even with the zone drawing switched off, so the details always match the map
    LaunchedEffect(style, zones, selectedZone) {
        val st = style ?: return@LaunchedEffect
        val sel = selectedZone
        setData(st, "zone-sel", sel?.let { (id, part) -> zones.firstOrNull { it.id == id }?.let { zonesGeoJson(listOf(it), onlyPart = part, labels = false) } } ?: empty())
    }
    LaunchedEffect(map, focus) {
        val m = map ?: return@LaunchedEffect
        val f = focus ?: return@LaunchedEffect
        m.easeCamera(CameraUpdateFactory.newLatLng(LatLng(f.second.lat, f.second.lon)), 500)
    }
    // phone maps: one picture source and layer each, over the backgrounds and under the lidar layers
    LaunchedEffect(style, phoneMaps) {
        val st = style ?: return@LaunchedEffect
        val want = phoneMaps.filter { it.visible }.associateBy { "pmap:${it.id}" }
        val have = st.layers.map { it.id }.filter { it.startsWith("pmap:") }
        // pictures decode off the main thread
        val pictures = withContext(Dispatchers.IO) {
            want.filterKeys { it !in have }.mapValues { (id, m) ->
                runCatching { decodeCapped(m.picture.path) }.onFailure { Log.w(PMAP_TAG, "$id didn't decode", it) }.getOrNull()
            }
        }
        // the map only on the main thread: under the Compose test clock a coroutine can resume on the IO thread
        withContext(Dispatchers.Main) {
            for (id in have.filter { it !in want }) { st.getLayer(id)?.let { st.removeLayer(it) }; st.getSource(id)?.let { st.removeSource(it) } }
            for ((id, bmp) in pictures) {
                if (bmp == null || st.getLayer(id) != null) { if (bmp == null) Log.w(PMAP_TAG, "$id: no picture"); continue }
                val c = want.getValue(id).info.corners.map { LatLng(it.lat, it.lon) }
                try {
                    // a source left from an add that failed half way would block the next add
                    st.getSource(id)?.let { st.removeSource(it) }
                    st.addSource(ImageSource(id, LatLngQuad(c[0], c[1], c[2], c[3]), bmp))
                    val below = MapLayers.lidar.firstOrNull { st.getLayer(it.id) != null }?.id
                    if (below != null) st.addLayerBelow(RasterLayer(id, id), below) else st.addLayer(RasterLayer(id, id))
                    Log.i(PMAP_TAG, "$id on the map (${bmp.width} × ${bmp.height})")
                } catch (e: Exception) {
                    Log.w(PMAP_TAG, "$id couldn't be added to the map", e)
                }
            }
        }
    }
    // the map's own switches. A close aircraft, and a restriction the drone is in or near, are hazards: they stay drawn
    val here = telemetry.position?.takeIf { it.valid }
    val shownTfrs = if (settings.showTfrs) tfrs else here?.let { h -> com.dronesurvey.core.TfrCheck.hits(tfrs, h).map { it.tfr } }.orEmpty()
    fun close(key: String) = trafficRings[key] == com.dronesurvey.core.AirTraffic.DANGER
    val shownPlanes = planes.filter { settings.showPlanes || close("plane:" + it.hex) }
    // our own drone's broadcast is never another drone
    val shownDrones = com.dronesurvey.core.RemoteId.near(otherDrones, here, System.currentTimeMillis())
        .filter { !it.ours && (settings.showDrones || close("rid:" + it.drone.key)) }.map { it.drone }
    // marks fade as their reports age, so they are redrawn without new ones too
    val aging by androidx.compose.runtime.produceState(0, shownPlanes.isEmpty() && shownDrones.isEmpty()) { while (shownPlanes.isNotEmpty() || shownDrones.isNotEmpty()) { delay(3_000); value++ } }
    LaunchedEffect(style, shownTfrs) { style?.let { setData(it, "tfr", tfrGeoJson(shownTfrs)) } }
    LaunchedEffect(style, shownPlanes, trafficRings, aging) { style?.let { setData(it, "planes", planesGeoJson(shownPlanes, trafficRings, System.currentTimeMillis())) } }
    LaunchedEffect(style, shownDrones, trafficRings, aging) { style?.let { setData(it, "rid", ridGeoJson(shownDrones, trafficRings, System.currentTimeMillis())) } }
    val weak = radio?.takeIf { settings.showWeakLink && it.place != null }
    LaunchedEffect(style, weak?.place, weak?.history) {
        style?.let { setData(it, "weak", weak?.let { w -> weakGeoJson(w.place!!, w.history.sectors, System.currentTimeMillis()) } ?: empty()) }
    }
    LaunchedEffect(style, kml, settings.showKml) {
        val st = style ?: return@LaunchedEffect
        setData(st, "kml", if (settings.showKml) kmlGeoJson(kml) else empty())
    }
    LaunchedEffect(style, track, settings.showTrack) {
        val st = style ?: return@LaunchedEffect
        setData(st, "track", if (settings.showTrack && track.size >= 2) line(track) else empty())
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
    LaunchedEffect(style, scan) {
        val st = style ?: return@LaunchedEffect
        setData(st, "scan", scan?.let { com.dronesurvey.app.fork.scanGeoJson(it) } ?: empty())
    }
    LaunchedEffect(style, scan?.evidence, scan?.wires) {
        val st = style ?: return@LaunchedEffect
        setData(st, "evidence", scan?.let { com.dronesurvey.app.fork.evidenceGeoJson(it) } ?: empty())
    }
    LaunchedEffect(style, airports, settings.showAirports) {
        val st = style ?: return@LaunchedEffect
        setData(st, "airports", fc((if (settings.showAirports) airports else emptyList()).map { n ->
            feature(JSONObject().put("type", "Point").put("coordinates", coord(n.airport.position)),
                JSONObject().put("id", n.airport.id).put("name", n.airport.ident))
        }))
    }
    LaunchedEffect(style, phone, phoneAccuracyM) {
        val st = style ?: return@LaunchedEffect
        val ph = phone
        setData(st, "phone", if (ph != null) fc(listOfNotNull(
            phoneAccuracyM?.takeIf { it in 3f..2000f }?.let { feature(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(circleRing(ph, it.toDouble()))), JSONObject().put("kind", "acc")) },
            feature(JSONObject().put("type", "Point").put("coordinates", coord(ph)), JSONObject().put("kind", "dot")))) else empty())
    }
    // follow the drone (or jump to it once when it first appears); with no drone yet, the phone
    LaunchedEffect(map, telemetry.position, settings.follow, phone, shownDrones, viewPadding) {
        val m = map ?: return@LaunchedEffect
        val p = telemetry.position ?: telemetry.home ?: phone ?: return@LaunchedEffect
        // other drones (and their pilots) within 3 km are kept in the open part of a full-screen map, not under the buttons
        val near = shownDrones.flatMap { listOfNotNull(it.pos, it.operator) }.filter { com.dronesurvey.core.Geo.distanceM(p, it) < 3000.0 }
        val pad = viewPadding?.takeIf { it[0] + it[2] < mapView.width - 160 && it[1] + it[3] < mapView.height - 160 }
        if (!centred) { m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), 16.0)); centred = true }
        else if (settings.follow && interactive && near.isNotEmpty() && pad != null) {
            val b = org.maplibre.android.geometry.LatLngBounds.Builder().include(LatLng(p.lat, p.lon))
            near.forEach { b.include(LatLng(it.lat, it.lon)) }
            // at least 300 m across, so two drones side by side don't zoom the map right in
            for (bearing in listOf(0.0, 90.0, 180.0, 270.0)) com.dronesurvey.core.Geo.destination(p, bearing, 150.0).let { b.include(LatLng(it.lat, it.lon)) }
            val edge = 24 * ctx.resources.displayMetrics.density   // so a dot isn't drawn right on a button's edge
            m.easeCamera(CameraUpdateFactory.newLatLngBounds(b.build(), (pad[0] + edge).toInt(), (pad[1] + edge).toInt(), (pad[2] + edge).toInt(), (pad[3] + edge).toInt()), 300)
        }
        else if (settings.follow) m.easeCamera(CameraUpdateFactory.newLatLng(LatLng(p.lat, p.lon)), 300)
    }
    LaunchedEffect(map, interactive) {
        map?.uiSettings?.let { it.isScrollGesturesEnabled = interactive; it.isZoomGesturesEnabled = interactive; it.isRotateGesturesEnabled = interactive; it.isTiltGesturesEnabled = interactive }
    }

    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        if (googleOn) googleLine?.let {
            // top left, clear of the corner map's expand button (top right) and its label (bottom); the line wraps, never cut
            Text(it, color = Color(0xFF222222), fontSize = 10.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 4.dp, top = 4.dp, end = 56.dp).background(Color(0xC8FFFFFF)).padding(horizontal = 5.dp, vertical = 1.dp).testTag("google-credit"))
        }
    }
}

/** A Map Tiles API session for Google's satellite map (needs signal; honours Local data mode). Throws with plain words. */
private fun googleSession(key: String): String {
    LocalData.check("Google map")
    val c = URL(GoogleTiles.sessionUrl(key)).openConnection() as HttpURLConnection
    try {
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15_000; c.readTimeout = 15_000
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(GoogleTiles.SESSION_BODY.toByteArray()) }
        if (c.responseCode != 200) throw java.io.IOException(GoogleTiles.problem(c.responseCode))
        return GoogleTiles.parseSession(c.inputStream.bufferedReader().readText()) ?: throw java.io.IOException("Google map didn't start")
    } catch (e: java.net.UnknownHostException) {
        throw java.io.IOException("Google map: no signal")
    } finally { c.disconnect() }
}

private const val TFR_COLOR = "#FF8A00"
private const val WEAK_COLOR = "#FFB020"
private const val PLANE_COLOR = "#FFE14D"
private const val RID_COLOR = "#FF6FD8"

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

private fun tfrGeoJson(tfrs: List<com.dronesurvey.core.Tfr>): String = fc(tfrs.flatMap { t ->
    t.rings.map { r -> feature(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(JSONArray(r.map { coord(it) }).put(coord(r.first())))),
        JSONObject().put("name", "TFR " + t.id)) }
})

/** A report's age and how far its mark has faded, as map properties; null once it is too old to have a place. */
private fun airProps(name: String, kind: com.dronesurvey.core.ContactKind, atMs: Long?, drone: Boolean, ring: String?, nowMs: Long): JSONObject? {
    val age = atMs?.let { nowMs - it }?.takeIf { it >= 0 }
    val op = com.dronesurvey.core.AirTraffic.opacity(age, drone).takeIf { it > 0f } ?: return null
    return JSONObject().put("name", name + " · " + com.dronesurvey.core.AirTraffic.ageText(age)).put("icon", AirMarks.imageId(kind)).put("op", op.toDouble()).put("ring", ring ?: "#000000")
}

private fun planesGeoJson(planes: List<com.dronesurvey.core.Plane>, rings: Map<String, String>, nowMs: Long): String = fc(planes.filter { !it.onGround }.mapNotNull { p ->
    val height = when {
        p.altFt == null -> "height unknown"
        p.heightRef == com.dronesurvey.core.HeightRef.CONFLICT -> "height reports disagree"
        p.heightRef == com.dronesurvey.core.HeightRef.PRESSURE -> "pressure ${p.altFt} ft"
        else -> "${p.altFt} ft"
    }
    airProps(if (p.approx) "AirSense (rough place)" else listOfNotNull(p.callsign, height).joinToString(" "), com.dronesurvey.core.AirTraffic.kind(p), p.atMs, false, rings["plane:" + p.hex], nowMs)
        ?.let { feature(JSONObject().put("type", "Point").put("coordinates", coord(p.pos)), it) }
})

/** Each weak sector's outline round the controller, and its words in the middle of it. */
private fun weakGeoJson(at: LatLon, sectors: List<com.dronesurvey.core.WeakSector>, nowMs: Long): String = fc(sectors.flatMap { s ->
    listOf(feature(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(JSONArray(s.outline(at).map { coord(it) })))),
        feature(JSONObject().put("type", "Point").put("coordinates", coord(com.dronesurvey.core.Geo.destination(at, s.midDeg, (s.nearM + s.farM) / 2))),
            JSONObject().put("name", "Weak here before · " + com.dronesurvey.core.WeakLink.words(s, nowMs))))
})

private fun ridGeoJson(drones: List<com.dronesurvey.core.RidDrone>, rings: Map<String, String>, nowMs: Long): String = fc(drones.flatMap { d ->
    val at = d.pos ?: return@flatMap emptyList<JSONObject>()
    val props = airProps(listOfNotNull("Drone", d.heightM?.let { com.dronesurvey.core.Units.ft(it) }).joinToString(" "), com.dronesurvey.core.AirTraffic.kind(d),
        d.posMs ?: d.lastMs, true, rings["rid:" + d.key], nowMs) ?: return@flatMap emptyList<JSONObject>()
    listOfNotNull(
        d.operator?.let { o -> feature(JSONObject().put("type", "LineString").put("coordinates", JSONArray().put(coord(at)).put(coord(o))), JSONObject().put("kind", "tie")) },
        d.operator?.let { o -> feature(JSONObject().put("type", "Point").put("coordinates", coord(o)), JSONObject().put("kind", "pilot").put("name", "pilot")) },
        feature(JSONObject().put("type", "Point").put("coordinates", coord(at)), props.put("kind", "drone")),
    )
})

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
private fun zonesGeoJson(zones: List<FlyZone>, onlyPart: Int? = null, labels: Boolean = true): String {
    val out = ArrayList<JSONObject>()
    fun ring(ps: List<LatLon>) = JSONArray().put(JSONArray(ps.map { coord(it) }).put(coord(ps.first())))
    // big zones first, so smaller ones (drawn later) stay on top and tappable
    for (z in zones.sortedByDescending { it.radiusM }) {
        val base = if (z.unlocked) ZoneColors.UNLOCKED else ZoneColors.hex(z.category)
        fun props(color: String) = JSONObject().put("id", z.id).put("color", color).put("name", z.name)
            .put("strong", if (z.category == com.dronesurvey.core.ZoneCategory.RESTRICTED && !z.unlocked) 1 else 0)
        // each shape keeps its part index (-1: the zone itself is one circle), so a tap knows which part it hit
        val shapes = if (z.parts.isEmpty()) listOfNotNull(z.center?.takeIf { z.radiusM > 0 }?.let { Triple(FlyZones.circle(it, z.radiusM), null, -1) })
        else z.parts.mapIndexedNotNull { i, part ->
            val ps = if (part.isPolygon) part.polygon else part.center?.takeIf { part.radiusM > 0 }?.let { FlyZones.circle(it, part.radiusM) }
            ps?.let { Triple(it, part.maxHeightM, i) }
        }
        for ((ps, h, i) in shapes) if (ps.size >= 3 && (onlyPart == null || onlyPart == i)) {
            val color = if (h != null && h > 0 && !z.unlocked) ZoneColors.HEIGHT else base
            out += feature(JSONObject().put("type", "Polygon").put("coordinates", ring(ps)), props(color).put("height", h?.let { FlyZones.feet(it) } ?: "").put("part", i))
        }
        val c = z.center ?: z.parts.firstOrNull()?.let { it.center ?: FlyZones.centroid(it.polygon) }
        if (labels && c != null) out += feature(JSONObject().put("type", "Point").put("coordinates", coord(c)), props(base))
        if (out.size > 5_000) break
    }
    return fc(out)
}

private fun kmlGeoJson(files: List<KmlFile>): String {
    val out = ArrayList<JSONObject>()
    for (f in files) if (f.visible) for (pm in f.doc.placemarks) {
        val props = JSONObject().put("name", pm.name).put("color", pm.colorHex ?: "#FF3D00")
        for (g in pm.geometries) out += when (g) {
            is KmlGeometry.Point -> feature(JSONObject().put("type", "Point").put("coordinates", coord(g.coord.latLon)), props)
            is KmlGeometry.Line -> feature(JSONObject().put("type", "LineString").put("coordinates", JSONArray(g.coords.map { coord(it.latLon) })), props)
            is KmlGeometry.Polygon -> feature(JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(JSONArray(g.outer.map { coord(it.latLon) }))), props)
        }
        if (out.size > 20_000) break   // keeps a huge file from freezing the map
    }
    return fc(out)
}

/**
 * USGS's quick cached imagery drawn just under the sharp NAIP background while that one is chosen: USGS draws each NAIP picture
 * on request (often 10 s, sometimes a timeout), so a square still on its way shows the blurrier picture instead of nothing.
 */
internal const val UNDER_IMAGERY = "under:imagery"

/** The style: every picture layer (hidden), then KML, track, footprint, home and drone on top. */
private fun styleJson(): String {
    val sources = JSONObject(); val layers = JSONArray()
    layers.put(JSONObject().put("id", "bg").put("type", "background").put("paint", JSONObject().put("background-color", "#102333")))
    for (l in MapLayers.all) {
        sources.put(l.id, JSONObject().put("type", "raster").put("tiles", JSONArray().put(l.tiles)).put("tileSize", l.tileSize)
            .put("minzoom", l.minZoom).put("maxzoom", l.maxZoom).put("attribution", l.attribution))
        if (l.id == "base:imagery") layers.put(JSONObject().put("id", UNDER_IMAGERY).put("type", "raster").put("source", "base:imageryFast")
            .put("layout", JSONObject().put("visibility", "none")))
        layers.put(JSONObject().put("id", l.id).put("type", "raster").put("source", l.id).put("layout", JSONObject().put("visibility", "none"))
            .put("paint", JSONObject().put("raster-opacity", l.defaultOpacity)))
    }
    for (id in listOf("weak", "tfr", "planes", "rid", "zones", "kml", "scan", "evidence", "track", "cone", "footprint", "target", "home", "phone", "stale", "drone", "airports")) sources.put(id, JSONObject().put("type", "geojson").put("data", JSONObject(empty())))
    sources.put("zone-sel", JSONObject().put("type", "geojson").put("data", JSONObject(empty())))
    fun layer(id: String, type: String, source: String, paint: JSONObject, filter: JSONArray? = null, layout: JSONObject? = null) =
        JSONObject().put("id", id).put("type", type).put("source", source).put("paint", paint).apply { filter?.let { put("filter", it) }; layout?.let { put("layout", it) } }
    fun eq(k: String, v: String) = JSONArray().put("==").put(JSONArray().put("get").put(k)).put(v)
    fun geom(t: String) = JSONArray().put("==").put(JSONArray().put("geometry-type")).put(t)
    val color = JSONArray().put("get").put("color")

    // where the link was weak before: a record, so dashed and faint, under everything else of ours
    layers.put(layer("weak-fill", "fill", "weak", JSONObject().put("fill-color", WEAK_COLOR).put("fill-opacity", 0.1), geom("Polygon")))
    layers.put(layer("weak-line", "line", "weak", JSONObject().put("line-color", WEAK_COLOR).put("line-width", 2).put("line-opacity", 0.6).put("line-dasharray", JSONArray().put(3).put(2)), geom("Polygon")))
    layers.put(layer("weak-label", "symbol", "weak", JSONObject().put("text-color", WEAK_COLOR).put("text-halo-color", "#000000").put("text-halo-width", 1.5), geom("Point"),
        JSONObject().put("text-field", JSONArray().put("get").put("name")).put("text-font", JSONArray().put(FONT)).put("text-size", 11).put("text-max-width", 14).put("text-optional", true)))
    // DJI fly zones
    layers.put(layer("zone-fill", "fill", "zones", JSONObject().put("fill-color", color)
        .put("fill-opacity", JSONArray().put("case").put(JSONArray().put("==").put(JSONArray().put("get").put("strong")).put(1)).put(0.28).put(0.16)), geom("Polygon")))
    layers.put(layer("zone-line", "line", "zones", JSONObject().put("line-color", color).put("line-width", 2).put("line-opacity", 0.9), geom("Polygon")))
    layers.put(layer("zone-label", "symbol", "zones", JSONObject().put("text-color", color).put("text-halo-color", "#000000").put("text-halo-width", 1.5), geom("Point"),
        JSONObject().put("text-field", JSONArray().put("get").put("name")).put("text-font", JSONArray().put(FONT)).put("text-size", 11).put("text-optional", true)))
    // FAA temporary flight restrictions: orange, dashed, over DJI's zones so they aren't lost under a red zone
    layers.put(layer("tfr-fill", "fill", "tfr", JSONObject().put("fill-color", TFR_COLOR).put("fill-opacity", 0.14)))
    layers.put(layer("tfr-line", "line", "tfr", JSONObject().put("line-color", TFR_COLOR).put("line-width", 2.5).put("line-dasharray", JSONArray().put(3).put(1.5))))
    layers.put(layer("tfr-label", "symbol", "tfr", JSONObject().put("text-color", TFR_COLOR).put("text-halo-color", "#000000").put("text-halo-width", 1.5),
        layout = JSONObject().put("text-field", JSONArray().put("get").put("name")).put("text-font", JSONArray().put(FONT)).put("text-size", 11)
            .put("symbol-placement", "line").put("text-optional", true)))
    // the zone part picked on the map: a thick white outline over its own colour
    layers.put(layer("zone-sel-line", "line", "zone-sel", JSONObject().put("line-color", "#FFFFFF").put("line-width", 4).put("line-dasharray", JSONArray().put(2).put(1)), geom("Polygon")))
    layers.put(layer("kml-fill", "fill", "kml", JSONObject().put("fill-color", color).put("fill-opacity", 0.18), geom("Polygon")))
    layers.put(layer("kml-line", "line", "kml", JSONObject().put("line-color", color).put("line-width", 2.5), JSONArray().put("!=").put(JSONArray().put("geometry-type")).put("Point")))
    layers.put(layer("kml-point", "circle", "kml", JSONObject().put("circle-color", color).put("circle-radius", 6).put("circle-stroke-color", "#FFFFFF").put("circle-stroke-width", 2), geom("Point")))
    layers.put(layer("kml-label", "symbol", "kml", JSONObject().put("text-color", "#FFFFFF").put("text-halo-color", "#000000").put("text-halo-width", 1.5), geom("Point"),
        JSONObject().put("text-field", JSONArray().put("get").put("name")).put("text-font", JSONArray().put(FONT)).put("text-size", 12)
            .put("text-anchor", "top").put("text-offset", JSONArray().put(0).put(0.8)).put("text-optional", true)))
    // a mission's route (from the feature fork): the area, its spots (to do, done, the next one) and the line to the next spot; while drawing,
    // the corners and the outline so far
    val kind = { k: String -> JSONArray().put("==").put(JSONArray().put("get").put("kind")).put(k) }
    val sc = com.dronesurvey.app.fork.ScanColors
    val look = com.dronesurvey.app.fork.SurveyMapLook
    // a tint on this map means confirmed photos, so the planned area itself has no fill: hatched where no confirmed photo is.
    // No antialiasing: the rectangles touch, and it would draw their seams
    layers.put(layer("evidence-unknown", "fill", "evidence", JSONObject().put("fill-pattern", "hatch").put("fill-opacity", look.UNKNOWN_ALPHA.toDouble()).put("fill-antialias", false), kind("unknown")))
    layers.put(layer("evidence-covered", "fill", "evidence", JSONObject().put("fill-color", look.hex(look.confirmed)).put("fill-opacity", look.CONFIRMED_ALPHA.toDouble()).put("fill-antialias", false), kind("covered")))
    layers.put(layer("scan-edge", "line", "scan", JSONObject().put("line-color", sc.AREA).put("line-width", 2.5).put("line-dasharray", JSONArray().put(3).put(1.5)),
        JSONArray().put("any").put(kind("area")).put(kind("draft-edge"))))
    // a planner mission (core/Mission.kt): the shapes it was built from (dotted, drawn only), the route in order over a dark
    // casing, and the planned takeoff as a white disc
    // a mission's planning zones (the pilot's own, from the planner; planning areas, not drone geofences), pack 08 colours: no-fly
    // amber filled with a solid edge, keep-in a cyan dashed edge with no fill (frame 44), both named on the map
    layers.put(layer("scan-zone-fill", "fill", "scan", JSONObject().put("fill-color", "#FFAE49").put("fill-opacity", 0.14), kind("zone-nofly")))
    layers.put(layer("scan-zone-nofly", "line", "scan", JSONObject().put("line-color", "#FFAE49").put("line-width", 2.5), kind("zone-nofly")))
    layers.put(layer("scan-zone-keepin", "line", "scan", JSONObject().put("line-color", "#19DFFF").put("line-width", 2.5).put("line-dasharray", JSONArray().put(3).put(1.5)), kind("zone-keepin")))
    layers.put(layer("scan-zone-label", "symbol", "scan", JSONObject().put("text-color", "#FFFFFF").put("text-halo-color", sc.EDGE).put("text-halo-width", 2), kind("zone-label"),
        JSONObject().put("text-field", JSONArray().put("get").put("label")).put("text-font", JSONArray().put(FONT)).put("text-size", 11).put("text-optional", true)))
    layers.put(layer("scan-shape", "line", "scan", JSONObject().put("line-color", sc.TODO).put("line-width", 1.5).put("line-dasharray", JSONArray().put(1).put(1.5)), kind("shape")))
    // planned: dashed over the dark casing; legs with both ends done: solid, so done reads by line style too
    val planned = JSONArray().put("any").put(kind("route")).put(kind("route-first"))
    layers.put(layer("scan-route-casing", "line", "scan", JSONObject().put("line-color", sc.EDGE).put("line-width", 4.5), planned))
    layers.put(layer("scan-route", "line", "scan", JSONObject().put("line-color", look.hex(look.planned)).put("line-width", 2.2).put("line-dasharray", JSONArray().put(3).put(2)), planned))
    layers.put(layer("scan-route-done-casing", "line", "scan", JSONObject().put("line-color", sc.EDGE).put("line-width", 4.5), kind("route-done")))
    layers.put(layer("scan-route-done", "line", "scan", JSONObject().put("line-color", look.hex(look.flown)).put("line-width", 2.6), kind("route-done")))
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
    // pack 07 frame 30: spots as numbered circles (to do yellow, done teal, next white-ringed teal), a
    // double ring on the selected spot, H on the takeoff with the safe start label over it; the builder's moved point hollow at
    // its old place and solid at the proposed one
    // points of interest (pack 08 poi token): a lilac dot with a white ring and "POI · name" beside it
    layers.put(layer("scan-poi", "circle", "scan", JSONObject().put("circle-color", "#D5B6FF").put("circle-radius", 7).put("circle-stroke-color", "#FFFFFF").put("circle-stroke-width", 2), kind("poi")))
    layers.put(layer("scan-poi-label", "symbol", "scan", JSONObject().put("text-color", "#FFFFFF").put("text-halo-color", sc.EDGE).put("text-halo-width", 2), kind("poi"),
        JSONObject().put("text-field", JSONArray().put("get").put("label")).put("text-font", JSONArray().put(FONT)).put("text-size", 12)
            .put("text-anchor", "left").put("text-offset", JSONArray().put(0.9).put(0)).put("text-optional", true)))
    layers.put(layer("scan-takeoff-h", "symbol", "scan", JSONObject().put("text-color", sc.EDGE), kind("takeoff"),
        JSONObject().put("text-field", "H").put("text-font", JSONArray().put(FONT)).put("text-size", 10).put("text-allow-overlap", true)))
    layers.put(layer("scan-safe", "symbol", "scan", JSONObject().put("text-color", "#FFFFFF").put("text-halo-color", sc.EDGE).put("text-halo-width", 2), kind("safe"),
        JSONObject().put("text-field", JSONArray().put("get").put("label")).put("text-font", JSONArray().put(FONT)).put("text-size", 12)
            .put("text-anchor", "bottom").put("text-offset", JSONArray().put(0).put(-1.1)).put("text-allow-overlap", true)))
    layers.put(layer("scan-ghost", "circle", "scan", JSONObject().put("circle-opacity", 0).put("circle-radius", 11).put("circle-stroke-color", "#FFFFFF").put("circle-stroke-width", 2), kind("ghost")))
    layers.put(layer("scan-proposed", "circle", "scan", JSONObject().put("circle-color", sc.DONE).put("circle-radius", 11).put("circle-stroke-color", sc.EDGE).put("circle-stroke-width", 2), kind("proposed")))
    layers.put(layer("scan-spot", "circle", "scan", JSONObject().put("circle-color", sc.TARGET).put("circle-radius", 12).put("circle-stroke-color", sc.EDGE).put("circle-stroke-width", 2), kind("spot")))
    layers.put(layer("scan-spot-done", "circle", "scan", JSONObject().put("circle-color", sc.DONE).put("circle-radius", 10).put("circle-stroke-color", sc.EDGE).put("circle-stroke-width", 2), kind("spot-done")))
    layers.put(layer("scan-spot-next", "circle", "scan", JSONObject().put("circle-color", sc.DONE).put("circle-radius", 12).put("circle-stroke-color", "#FFFFFF").put("circle-stroke-width", 2.5), kind("spot-next")))
    layers.put(layer("scan-ring", "circle", "scan", JSONObject().put("circle-opacity", 0).put("circle-radius", 18).put("circle-stroke-color", "#FFFFFF").put("circle-stroke-width", 2.5), kind("ring")))
    layers.put(layer("scan-spot-n", "symbol", "scan", JSONObject().put("text-color", sc.EDGE),
        JSONArray().put("any").put(kind("spot")).put(kind("spot-done")).put(kind("spot-next")),
        JSONObject().put("text-field", JSONArray().put("get").put("n")).put("text-font", JSONArray().put(FONT)).put("text-size", 12).put("text-allow-overlap", true)))
    layers.put(layer("scan-target", "circle", "scan", JSONObject().put("circle-color", sc.TARGET).put("circle-radius", 9).put("circle-stroke-color", sc.EDGE).put("circle-stroke-width", 2.5), kind("target")))
    layers.put(layer("scan-target-eye", "circle", "scan", JSONObject().put("circle-color", sc.EDGE).put("circle-radius", 3.5), kind("target")))
    layers.put(layer("track-casing", "line", "track", JSONObject().put("line-color", sc.EDGE).put("line-width", 5).put("line-opacity", 0.8)))
    layers.put(layer("track", "line", "track", JSONObject().put("line-color", look.hex(look.flown)).put("line-width", 3)))
    // the mission's power lines over the route, the track and the tints, named on the map
    layers.put(layer("wire-casing", "line", "evidence", JSONObject().put("line-color", "#000000").put("line-width", 6), kind("wire")))
    layers.put(layer("wire", "line", "evidence", JSONObject().put("line-color", look.hex(look.wire)).put("line-width", 3).put("line-dasharray", JSONArray().put(5).put(1)), kind("wire")))
    layers.put(layer("wire-label", "symbol", "evidence", JSONObject().put("text-color", look.hex(look.wire)).put("text-halo-color", "#000000").put("text-halo-width", 1.5), kind("wire"),
        JSONObject().put("text-field", "Power line").put("text-font", JSONArray().put(FONT)).put("text-size", 12).put("symbol-placement", "line")))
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
    // airport reference points (pack 06 frame 34): light blue dots with the airport's code, separate from DJI's zones
    layers.put(layer("airport-dot", "circle", "airports", JSONObject().put("circle-color", "#81CDFF").put("circle-radius", 6).put("circle-stroke-color", "#081522").put("circle-stroke-width", 2)))
    layers.put(layer("airport-label", "symbol", "airports", JSONObject().put("text-color", "#81CDFF").put("text-halo-color", "#081522").put("text-halo-width", 2),
        layout = JSONObject().put("text-field", JSONArray().put("get").put("name")).put("text-font", JSONArray().put(FONT)).put("text-size", 12)
            .put("text-anchor", "top").put("text-offset", JSONArray().put(0).put(0.8)).put("text-optional", true)))
    // the phone: a blue dot with a faint accuracy circle (under the home point and the drone)
    layers.put(layer("phone-acc", "fill", "phone", JSONObject().put("fill-color", "#2F80ED").put("fill-opacity", 0.15), eq("kind", "acc")))
    layers.put(layer("phone-dot", "circle", "phone", JSONObject().put("circle-color", "#2F80ED").put("circle-radius", 7).put("circle-stroke-color", "#FFFFFF").put("circle-stroke-width", 2.5), eq("kind", "dot")))
    // manned aircraft from the online feed, under the home point and the drone: a disc with the mark of what it is, fading with age
    val fade = JSONArray().put("get").put("op")
    fun airIcon() = JSONObject().put("icon-image", JSONArray().put("get").put("icon")).put("icon-allow-overlap", true).put("icon-ignore-placement", true)
    // the ring is the threat colour (red close, amber nearby), the same as the pin on the video
    layers.put(layer("plane-dot", "circle", "planes", JSONObject().put("circle-color", PLANE_COLOR).put("circle-opacity", fade).put("circle-stroke-opacity", fade).put("circle-radius", 11).put("circle-stroke-color", JSONArray().put("get").put("ring")).put("circle-stroke-width", 3)))
    layers.put(layer("plane-kind", "symbol", "planes", JSONObject().put("icon-opacity", fade), layout = airIcon()))
    layers.put(layer("plane-label", "symbol", "planes", JSONObject().put("text-color", PLANE_COLOR).put("text-halo-color", "#000000").put("text-halo-width", 2),
        layout = JSONObject().put("text-field", JSONArray().put("get").put("name")).put("text-font", JSONArray().put(FONT)).put("text-size", 12)
            .put("text-anchor", "top").put("text-offset", JSONArray().put(0).put(1.1)).put("text-allow-overlap", true)))
    // other drones from Remote ID, with their pilots, beside the planes
    layers.put(layer("rid-tie", "line", "rid", JSONObject().put("line-color", RID_COLOR).put("line-width", 1.5).put("line-dasharray", JSONArray().put(2).put(2)), eq("kind", "tie")))
    layers.put(layer("rid-pilot", "circle", "rid", JSONObject().put("circle-color", "#000000").put("circle-radius", 4).put("circle-stroke-color", RID_COLOR).put("circle-stroke-width", 2), eq("kind", "pilot")))
    layers.put(layer("rid-dot", "circle", "rid", JSONObject().put("circle-color", RID_COLOR).put("circle-opacity", fade).put("circle-stroke-opacity", fade).put("circle-radius", 11).put("circle-stroke-color", JSONArray().put("get").put("ring")).put("circle-stroke-width", 3), eq("kind", "drone")))
    layers.put(layer("rid-kind", "symbol", "rid", JSONObject().put("icon-opacity", fade), eq("kind", "drone"), airIcon()))
    layers.put(layer("rid-label", "symbol", "rid", JSONObject().put("text-color", RID_COLOR).put("text-halo-color", "#000000").put("text-halo-width", 2),
        layout = JSONObject().put("text-field", JSONArray().put("get").put("name")).put("text-font", JSONArray().put(FONT)).put("text-size", 12)
            .put("text-anchor", "top").put("text-offset", JSONArray().put(0).put(1.1)).put("text-allow-overlap", true)))
    layers.put(layer("home", "circle", "home", JSONObject().put("circle-color", MapColors.HOME).put("circle-radius", 10).put("circle-stroke-color", "#FFFFFF").put("circle-stroke-width", 2)))
    layers.put(layer("home-label", "symbol", "home", JSONObject().put("text-color", "#FFFFFF"),
        layout = JSONObject().put("text-field", "H").put("text-font", JSONArray().put(FONT)).put("text-size", 12).put("text-allow-overlap", true)))
    layers.put(layer("stale", "symbol", "stale", JSONObject().put("icon-opacity", 0.6).put("text-color", "#FFFFFF").put("text-halo-color", "#081522").put("text-halo-width", 2),
        layout = JSONObject().put("icon-image", "drone").put("icon-rotate", JSONArray().put("get").put("yaw")).put("icon-rotation-alignment", "map")
            .put("icon-allow-overlap", true).put("text-field", "Last known position").put("text-font", JSONArray().put(FONT)).put("text-size", 13)
            .put("text-anchor", "bottom").put("text-offset", JSONArray().put(0).put(-1.6)).put("text-allow-overlap", true)))
    layers.put(layer("drone", "symbol", "drone", JSONObject(), layout = JSONObject().put("icon-image", "drone").put("icon-rotate", JSONArray().put("get").put("yaw"))
        .put("icon-rotation-alignment", "map").put("icon-allow-overlap", true).put("icon-ignore-placement", true).put("icon-size", 1.0)))
    return JSONObject().put("version", 8).put("glyphs", GLYPHS).put("sources", sources).put("layers", layers).toString()
}

/** A white arrow with a dark edge, pointing up (north) before rotation. */
/** One tile of the "no confirmed photo" hatch: a slanted line that meets itself at the tile's edges. */
private fun hatchTile(): Bitmap {
    val s = 24f
    val b = Bitmap.createBitmap(s.toInt(), s.toInt(), Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = com.dronesurvey.app.fork.SurveyMapLook.unknown.toArgb(); strokeWidth = 3f }
    for (k in listOf(-s, 0f, s)) c.drawLine(k - 2f, s + 2f, k + s + 2f, -2f, paint)
    return b
}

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

/** Phone maps may be up to 8192 px a side (core PhoneMap.MAX_SIDE), but a full 8192 px decode needs ~256 MB and fails: halve to ≤ 4096. */
internal fun decodeCapped(path: String, maxSide: Int = 4096): android.graphics.Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, o)
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / sample > maxSide) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}
