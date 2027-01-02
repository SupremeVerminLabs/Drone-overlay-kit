package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dronesurvey.app.data.GoingOffline
import com.dronesurvey.app.data.OfflineMaps
import com.dronesurvey.core.GeoBox
import com.dronesurvey.core.HeightPlan
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MapLayers
import com.dronesurvey.core.OfflineCatalog
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource

/** How far in from the map's edges the area frame sits. */
private val FRAME_INSET = 22.dp

/**
 * Going offline (Menu): pick an area on the map and how much detail, choose what to save, see the size, download, and look
 * after what's saved. The area is the frame drawn over the map: pan and zoom so it covers where you'll fly.
 */
@Composable
fun OfflinePanel(offline: GoingOffline, baseId: String, start: LatLon?, onClose: () -> Unit) {
    val p = LocalPalette.current
    val mapAreas by offline.maps.areas.collectAsState()
    val heightAreas by offline.heights.areas.collectAsState()
    val work by offline.work.collectAsState()

    var box by remember { mutableStateOf<GeoBox?>(null) }
    var chosen by remember { mutableStateOf(setOf("lidar:multi")) }
    var saveHeights by remember { mutableStateOf(true) }
    var savePins by remember { mutableStateOf(true) }
    var zMax by remember { mutableStateOf(17) }
    var zMin by remember { mutableStateOf(11) }
    var message by remember { mutableStateOf<String?>(null) }

    val b = box
    val est = b?.let { OfflineCatalog.estimate(it, chosen, zMin, zMax) }
    val cell = b?.let { HeightPlan.cellFor(it) }
    val heightBytes = if (b != null && saveHeights && cell != null) HeightPlan.bytes(b, cell) else 0L
    val pins = remember(b, savePins) { if (b != null && savePins) offline.pinsNeedingHeights(b).size else 0 }
    val running = mapAreas.any { it.running } || work?.running == true
    val tooBig = est?.tooMany == true
    val nothing = chosen.isEmpty() && !saveHeights && !(savePins && pins > 0)
    val free = remember(mapAreas, heightAreas) { offline.freeBytes() }
    val totalNeeded = (est?.bytes ?: 0L) + heightBytes
    val noRoom = totalNeeded > free * 0.9

    // four tabs, so each reads whole on a phone at large text; the size and the Download button stay under them
    var tab by remember { mutableStateOf(0) }
    val pages = rememberPanelPages(tab)
    Row(Modifier.fillMaxSize().background(p.base)) {
        // ---- the map with the area frame ----
        // the map gives the choices room for two columns on a phone in landscape
        Box(Modifier.weight(0.75f).fillMaxHeight()) {
            AreaMap(baseId, chosen.firstOrNull { it.startsWith("lidar:") }, start, mapAreas, heightAreas) { box = it }
            Box(Modifier.fillMaxSize().padding(FRAME_INSET).border(3.dp, p.accent, RoundedCornerShape(4.dp)))
            Text(b?.let { "Area: " + it.sizeText() } ?: "Move the map to the area", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopStart).padding(start = FRAME_INSET + 6.dp, top = FRAME_INSET + 6.dp)
                    .clip(RoundedCornerShape(6.dp)).background(p.surface.copy(alpha = 0.85f)).padding(horizontal = 8.dp, vertical = 4.dp))
            Text("Save an area before you lose signal: pan and zoom so the frame covers where you'll fly.", color = p.text, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = FRAME_INSET + 6.dp, end = FRAME_INSET + 6.dp, bottom = FRAME_INSET + 6.dp)
                    .clip(RoundedCornerShape(6.dp)).background(p.surface.copy(alpha = 0.85f)).padding(horizontal = 8.dp, vertical = 4.dp))
        }
        // ---- choices, size and saved areas ----
        Column(Modifier.weight(1f).fillMaxHeight().background(p.surface)) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Going offline", color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                pages.Turn()
                Box(Modifier.size(44.dp).clickable(onClick = onClose).semantics { contentDescription = "Close" }, contentAlignment = Alignment.Center) {
                    Icon(DsIcons.Close, null, Modifier.size(20.dp), tint = p.text)
                }
            }
            pages.Body(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 6.dp)) {
                Row(Modifier.panelTop(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Lidar", "Heights, maps", "Detail", "Saved").forEachIndexed { i, label ->
                        val on = tab == i
                        Box(
                            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.6f))
                                .selectable(selected = on, role = Role.Tab) { tab = i }.padding(horizontal = 4.dp, vertical = 4.dp).testTag("offline-tab-$i"),
                            contentAlignment = Alignment.Center,
                        ) { Text(label, color = if (on) p.onLight else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
                    }
                }
                Gap(8.dp)
                when (tab) {
                    0 -> {
                        Caption("Lidar (USGS 3DEP, US only)")
                        Gap(4.dp)
                        val lidar = MapLayers.lidar
                        PanelPairs(lidar.size) { i ->
                            val l = lidar[i]
                            ChoiceRow(l.label, chosen.contains(l.id), null, sub = est?.perItem?.get(l.id)?.takeIf { chosen.contains(l.id) }?.let { tilesText(it) },
                                modifier = Modifier.weight(1f)) { chosen = if (chosen.contains(l.id)) chosen - l.id else chosen + l.id }
                        }
                    }
                    1 -> {
                        Caption("Heights")
                        Gap(4.dp)
                        ChoiceRow("Ground heights (1 m lidar where flown)", saveHeights,
                            when { b == null -> null; cell == null -> "Area too big for saved heights"; else -> (if (cell > 1.0) "${cell.toInt()} m cells for an area this size, " else "") + "about ${mb(heightBytes)}" },
                            sub = "For height above ground and AR pin heights with no signal") { saveHeights = !saveHeights }
                        ChoiceRow("Heights for KML/KMZ pins in the area", savePins, if (b == null) null else if (pins == 0) "None missing" else "$pins pins") { savePins = !savePins }
                        Gap(8.dp)
                        Caption("Backgrounds")
                        Gap(4.dp)
                        val bases = OfflineCatalog.items.filter { it.id.startsWith("base:") && it.allowed }
                        PanelPairs(bases.size) { i ->
                            val item = bases[i]
                            ChoiceRow(item.label, chosen.contains(item.id), null, sub = est?.perItem?.get(item.id)?.takeIf { chosen.contains(item.id) }?.let { tilesText(it) },
                                modifier = Modifier.weight(1f)) {
                                chosen = if (chosen.contains(item.id)) chosen - item.id else chosen + item.id
                            }
                        }
                        // the ones that can't be saved, with each one's reason, as plain lines rather than switches that do nothing
                        for (item in OfflineCatalog.items.filter { it.id.startsWith("base:") && !it.allowed })
                            Text("${item.label}: ${item.notAllowed}", color = p.secondary, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                    2 -> {
                        Caption("Detail")
                        Gap(4.dp)
                        val lat = b?.centre?.lat ?: start?.lat ?: 39.0
                        Stepper("Most detail", OfflineCatalog.zoomText(zMax, lat) + if (zMax == 17) ", full lidar" else "", zMax > zMin, zMax < 17,
                            onMinus = { zMax-- }, onPlus = { zMax++ })
                        Stepper("Least detail", OfflineCatalog.zoomText(zMin, lat), zMin > OfflineCatalog.MIN_ZOOM, zMin < zMax,
                            onMinus = { zMin-- }, onPlus = { zMin++ })
                        Gap(6.dp)
                        Text("Lidar comes from USGS, which draws each piece on request, so big areas take a while.", color = p.secondary, fontSize = 11.sp)
                    }
                    else -> {
                        // ---- saved areas ----
                        Caption("Saved for offline · ${mb(offline.totalBytes)} on the phone")
                        Gap(4.dp)
                        if (mapAreas.isEmpty() && heightAreas.isEmpty()) Text("Nothing saved yet. Places you've looked at stay on the phone for a while too (up to 300 MB), but only saved areas are sure to be there.",
                            color = p.secondary, fontSize = 12.sp)
                        for (a in mapAreas.sortedByDescending { it.savedMs }) SavedMapRow(a, onPause = { offline.maps.pause(a.regionId) }, onResume = { offline.maps.resume(a.regionId) },
                            onDelete = { offline.maps.delete(a.regionId) })
                        for (h in heightAreas.sortedByDescending { it.savedMs }) SavedRow(
                            "Ground heights · " + h.name, "${h.box.sizeText()}, ${if (h.cellM <= 1.0) "1 m" else "${h.cellM.toInt()} m"} cells · ${mb(h.bytes)}" +
                                if (h.complete) "" else " · ${h.pieces.size} of ${h.expected} pieces (download the area again to finish)",
                            actions = listOf("Delete" to { offline.heights.delete(h.id) }))
                    }
                }
            }
            // ---- the estimate and the download, under every tab ----
            Column(Modifier.padding(horizontal = 14.dp)) {
                val estText = when {
                    b == null -> "Move the map to see the size."
                    else -> buildString {
                        append("About ${"%,d".format(Locale.US, est?.tiles ?: 0)} map pieces, ${mb(est?.bytes ?: 0)}")
                        if (heightBytes > 0) append(", plus ${mb(heightBytes)} of heights")
                        append(". The phone has ${mb(free)} free.")
                    }
                }
                Text(estText, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                if (tooBig) Text("That's more than one download can take (${"%,d".format(Locale.US, OfflineCatalog.MAX_TILES)} pieces). Zoom the map in, or lower Most detail.",
                    color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                if (noRoom) Text("Not enough free space on the phone for this.", color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                message?.let { Text(it, color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                work?.let { w ->
                    Text(w.text, color = if (w.running) p.text else p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    if (w.running && w.total > 0) LinearProgressIndicator({ w.done.toFloat() / w.total }, Modifier.fillMaxWidth().padding(top = 4.dp), color = p.accent, trackColor = p.raised)
                }
            }
            Box(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp, top = 4.dp)) {
                if (running) DsButton("Stop downloading", DsIcons.Stop, Modifier.fillMaxWidth(), style = BtnStyle.QUIET, width = null) { offline.stopAll() }
                else DsButton("Download this area", DsIcons.Download, Modifier.fillMaxWidth(), style = BtnStyle.ACCENT, width = null,
                    enabled = b != null && !tooBig && !nothing && !noRoom) {
                    val area = b ?: return@DsButton
                    message = null; offline.clearMessage()
                    val name = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date()) + " · " + area.sizeText()
                    offline.start(name, area, chosen.toList(), zMin, zMax, saveHeights && cell != null, savePins) { message = it }
                }
            }
        }
    }
}

/** Two rows to a line, so a list of short rows takes half the height; give each cell Modifier.weight(1f). */
@Composable
internal fun PanelPairs(n: Int, gap: Dp = 0.dp, cell: @Composable RowScope.(Int) -> Unit) {
    for (i in 0 until n step 2) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            cell(i)
            if (i + 1 < n) cell(i + 1) else Spacer(Modifier.weight(1f))
        }
        if (gap > 0.dp) Gap(gap)
    }
}

@Composable
private fun ChoiceRow(text: String, on: Boolean, right: String?, sub: String? = null, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.5f))
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        DsSwitch(on, enabled) { onClick() }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            CutText(text, Modifier.testTag("row-label"), color = if (enabled) p.text else p.disabledText, fontSize = 13.sp, fontWeight = FontWeight.Bold, lineHeight = 15.sp)
            if (sub != null) CutText(sub, color = p.secondary, fontSize = 11.sp, lineHeight = 13.sp)
        }
        if (right != null && on) Text(right, color = p.secondary, fontSize = 11.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun Stepper(label: String, value: String, canMinus: Boolean, canPlus: Boolean, onMinus: () -> Unit, onPlus: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            CutText(label, Modifier.testTag("row-label"), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(value, color = p.secondary, fontSize = 11.sp)
        }
        StepButton("−", "$label: less", canMinus, onMinus)
        StepButton("+", "$label: more", canPlus, onPlus)
    }
}

@Composable
private fun StepButton(sign: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.padding(start = 6.dp).size(44.dp).clip(RoundedCornerShape(8.dp)).background(if (enabled) p.raised else p.raised.copy(alpha = 0.4f))
        .border(1.dp, p.border, RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center) {
        Text(sign, color = if (enabled) p.text else p.disabledText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SavedMapRow(a: OfflineMaps.Area, onPause: () -> Unit, onResume: () -> Unit, onDelete: () -> Unit) {
    val what = a.layers.mapNotNull { id -> MapLayers.byId(id)?.label?.substringBefore(",")?.substringBefore(" (") }.joinToString(", ")
    val state = when {
        a.complete -> "complete"
        a.running -> if (a.required > 0) "downloading ${a.done * 100 / a.required.coerceAtLeast(1)}%" else "starting"
        else -> if (a.required > 0) "paused at ${a.done * 100 / a.required.coerceAtLeast(1)}%" else "paused"
    }
    val sub = "$what · zoom ${a.zMin} to ${a.zMax} · ${mb(a.bytes)} · $state" + (a.error?.takeIf { a.running }?.let { " · waiting for signal ($it)" } ?: "")
    val actions = buildList {
        if (!a.complete) add(if (a.running) "Pause" to onPause else "Resume" to onResume)
        add("Delete" to onDelete)
    }
    SavedRow("Map · " + a.name, sub, actions, progress = if (a.running && a.required > 0) a.done.toFloat() / a.required else null)
}

@Composable
private fun SavedRow(title: String, sub: String, actions: List<Pair<String, () -> Unit>>, progress: Float? = null) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(sub, color = p.secondary, fontSize = 11.sp, lineHeight = 13.sp)
            }
            for ((label, act) in actions) Text(label, color = if (label == "Delete") p.caution else p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable(onClick = act).padding(horizontal = 8.dp, vertical = 10.dp))
        }
        if (progress != null) LinearProgressIndicator({ progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 2.dp), color = p.accent, trackColor = p.raised)
    }
}

private fun tilesText(n: Long) = "%,d".format(Locale.US, n) + " pieces"

/** One line to show next to "Going offline" (menu and Lidar tab): what is downloading now, or what is saved and how big. */
@Composable
fun rememberOfflineStatus(offline: GoingOffline): String {
    val maps by offline.maps.areas.collectAsState()
    val heights by offline.heights.areas.collectAsState()
    val work by offline.work.collectAsState()
    val running = maps.firstOrNull { it.running }
    val w = work
    return when {
        running != null -> "Saving ${running.name}" + (running.required.takeIf { it > 0 }?.let { " · ${running.done * 100 / it}%" } ?: "…")
        w != null && w.running -> w.text
        maps.isEmpty() && heights.isEmpty() -> "Nothing saved for offline yet"
        else -> {
            val n = maps.size + heights.size
            val unfinished = maps.count { !it.complete } + heights.count { !it.complete }
            "$n area${if (n == 1) "" else "s"} saved · ${mb(maps.sumOf { it.bytes } + heights.sumOf { it.bytes })}" + if (unfinished > 0) " · $unfinished unfinished" else ""
        }
    }
}

fun mb(bytes: Long): String = when {
    bytes < 1024 * 1024 -> "${(bytes + 1023) / 1024} KB"
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.0f MB", bytes / 1048576.0)
    else -> String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0)
}

/**
 * The map behind the area frame: the current background, one lidar layer as a preview, and the outlines of areas already
 * saved. [onArea] gets the ground box under the frame whenever the map stops moving.
 */
@Composable
private fun AreaMap(baseId: String, lidarId: String?, start: LatLon?, saved: List<OfflineMaps.Area>, heights: List<com.dronesurvey.app.data.OfflineHeights.Area>, onArea: (GeoBox) -> Unit) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val insetPx = with(LocalDensity.current) { FRAME_INSET.toPx() }
    val mapView = remember { MapLibre.getInstance(ctx); MapView(ctx, MapLibreMapOptions.createFromAttributes(ctx, null).textureMode(true)).apply { onCreate(null) } }
    var style by remember { mutableStateOf<Style?>(null) }
    val areaCb by rememberUpdatedState(onArea)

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
        onDispose { lifecycle.removeObserver(obs); runCatching { mapView.onPause(); mapView.onStop(); mapView.onDestroy() } }
    }

    LaunchedEffect(Unit) {
        mapView.getMapAsync { m ->
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            val c = start ?: LatLon(38.9071, -120.8388)
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(c.lat, c.lon), 14.0))
            fun report() {
                val w = mapView.width.toFloat(); val h = mapView.height.toFloat()
                if (w <= 2 * insetPx || h <= 2 * insetPx) return
                val nw = m.projection.fromScreenLocation(android.graphics.PointF(insetPx, insetPx))
                val se = m.projection.fromScreenLocation(android.graphics.PointF(w - insetPx, h - insetPx))
                val b = GeoBox(minOf(nw.latitude, se.latitude), minOf(nw.longitude, se.longitude), maxOf(nw.latitude, se.latitude), maxOf(nw.longitude, se.longitude))
                if (b.valid) areaCb(b)
            }
            m.addOnCameraIdleListener { report() }
            m.setStyle(Style.Builder().fromJson(areaStyle())) { st -> style = st; mapView.post { report() } }
        }
    }

    LaunchedEffect(style, baseId, lidarId) {
        val st = style ?: return@LaunchedEffect
        for (l in MapLayers.all) runCatching {
            st.getLayer(l.id)?.setProperties(org.maplibre.android.style.layers.PropertyFactory.visibility(
                if (l.id == baseId || l.id == lidarId) org.maplibre.android.style.layers.Property.VISIBLE else org.maplibre.android.style.layers.Property.NONE))
        }
    }
    LaunchedEffect(style, saved, heights) {
        val st = style ?: return@LaunchedEffect
        val boxes = saved.map { it.box } + heights.map { it.box }
        val fc = JSONObject().put("type", "FeatureCollection").put("features", JSONArray(boxes.map { b ->
            val ring = JSONArray(listOf(b.w to b.s, b.e to b.s, b.e to b.n, b.w to b.n, b.w to b.s).map { JSONArray().put(it.first).put(it.second) })
            JSONObject().put("type", "Feature").put("properties", JSONObject()).put("geometry", JSONObject().put("type", "Polygon").put("coordinates", JSONArray().put(ring)))
        }))
        runCatching { st.getSourceAs<GeoJsonSource>("saved")?.setGeoJson(fc.toString()) }
    }

    AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
}

private fun areaStyle(): String {
    val sources = JSONObject(); val layers = JSONArray()
    layers.put(JSONObject().put("id", "bg").put("type", "background").put("paint", JSONObject().put("background-color", "#102333")))
    for (l in MapLayers.all) {
        sources.put(l.id, JSONObject().put("type", "raster").put("tiles", JSONArray().put(l.tiles)).put("tileSize", l.tileSize)
            .put("minzoom", l.minZoom).put("maxzoom", l.maxZoom).put("attribution", l.attribution))
        layers.put(JSONObject().put("id", l.id).put("type", "raster").put("source", l.id).put("layout", JSONObject().put("visibility", "none"))
            .put("paint", JSONObject().put("raster-opacity", if (l.id.startsWith("lidar:")) l.defaultOpacity else 1f)))
    }
    sources.put("saved", JSONObject().put("type", "geojson").put("data", JSONObject().put("type", "FeatureCollection").put("features", JSONArray())))
    layers.put(JSONObject().put("id", "saved-fill").put("type", "fill").put("source", "saved").put("paint", JSONObject().put("fill-color", "#70F2DF").put("fill-opacity", 0.12)))
    layers.put(JSONObject().put("id", "saved-line").put("type", "line").put("source", "saved").put("paint", JSONObject().put("line-color", "#70F2DF").put("line-width", 2)
        .put("line-dasharray", JSONArray().put(2).put(1.5))))
    return JSONObject().put("version", 8).put("sources", sources).put("layers", layers).toString()
}
