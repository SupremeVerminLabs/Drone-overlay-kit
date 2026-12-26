package com.dronesurvey.app.companion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.MainActivity
import com.dronesurvey.app.fork.ScanMapData
import com.dronesurvey.app.ui.BtnStyle
import com.dronesurvey.app.ui.DsButton
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.MapPanel
import com.dronesurvey.app.ui.SquareButton
import com.dronesurvey.core.CameraHolder
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CompanionMode
import com.dronesurvey.core.GimbalLimits
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.PairInfo
import com.dronesurvey.core.PathRequest
import com.dronesurvey.core.Units
import kotlinx.coroutines.delay
import java.util.Locale

/*
 * The second phone's screen (docs/COMPANION.md): join a main phone, then watch, use the camera when the main pilot lets
 * it, drop pins and suggest a path. There are no flight controls on this screen in any mode.
 */

private enum class MapTool { NONE, PIN, PATH }

@Composable
fun CompanionScreen(app: AppState) {
    val client = app.companionClient
    val v by client.view.collectAsState()
    val p = LocalPalette.current
    BackHandler { client.leave() }
    Box(Modifier.fillMaxSize().background(p.base)) {
        if (!v.connected) JoinView(app, v) else WatchView(app, v)
    }
}

@Composable
private fun JoinView(app: AppState, v: ClientView) {
    val client = app.companionClient
    val p = LocalPalette.current
    val ctx = LocalContext.current
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var local by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Join a main phone", color = p.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("On the main phone (the one plugged into the remote): Menu › Tools › Second phone › Start sharing. Both phones on the same Wi-Fi, or this phone on the main phone's hotspot. This phone can watch and, when the pilot allows, move the camera. It can't fly the drone.",
            color = p.secondary, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            DsButton("Scan the QR code", DsIcons.Camera, Modifier.testTag("companion-scan"), style = BtnStyle.ACCENT, width = 200.dp) {
                MainActivity.ownScreenOpen = true
                QrScan.scan(ctx, onCode = { text ->
                    val pair = PairInfo.fromQr(text)
                    if (pair == null) local = "That QR code isn't a DroneSurvey main phone's code." else { local = null; client.connect(pair) }
                }, onError = { local = it })
            }
            DsButton("Back to flying screen", DsIcons.Close, width = 200.dp) { client.leave() }
        }
        Text("Or type what the main phone shows:", color = p.text, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(address, { address = it.take(25) }, Modifier.width(220.dp).testTag("companion-address"), label = { Text("Address") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(code, { code = it.filter { c -> c.isDigit() }.take(6) }, Modifier.width(140.dp).testTag("companion-code-input"), label = { Text("Code") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            DsButton("Connect", DsIcons.Link, Modifier.testTag("companion-connect"), width = 120.dp, enabled = !v.connecting) {
                val pair = PairInfo.typed(address, code)
                if (pair == null) local = "Type the address (like 192.168.43.1) and the 6-digit code." else { local = null; client.connect(pair) }
            }
        }
        if (v.connecting) Text("Connecting…", color = p.caution, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        (local ?: v.error)?.let { Text(it, color = p.caution, fontSize = 13.sp, modifier = Modifier.testTag("companion-error")) }
        if (v.error != null && !v.connecting) DsButton("Try again", DsIcons.Switch, width = 160.dp) { client.reconnect() }
    }
}

@Composable
private fun WatchView(app: AppState, v: ClientView) {
    val client = app.companionClient
    val p = LocalPalette.current
    val t = v.telemetry
    val settings by app.settings.settings.collectAsState()
    var tool by remember { mutableStateOf(MapTool.NONE) }
    var bigMap by remember { mutableStateOf(false) }
    val draft = remember { mutableStateListOf<LatLon>() }
    var agl by remember { mutableStateOf(PathRequest.DEFAULT_AGL_M) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(v.noteSeq) { if (v.note != null) { note = v.note; delay(4_000); if (note == v.note) note = null } }
    var now by remember { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = android.os.SystemClock.elapsedRealtime() } }
    val hasCam = v.mode.camera && v.holder == CameraHolder.SECOND

    Box(Modifier.fillMaxSize()) {
        // ---- the video (or the map, when it's big) ----
        val frame = v.frame
        if (!bigMap) Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
            if (frame != null) Image(frame.asImageBitmap(), "Live video from the main phone", Modifier.fillMaxSize().graphicsLayer { scaleX = v.crop.toFloat(); scaleY = v.crop.toFloat() }, contentScale = ContentScale.Fit)
            else Text("Waiting for video…", color = p.secondary, fontSize = 14.sp)
        }
        val scan = ScanMapData(area = emptyList(), closed = false, drone = t.position,
            route = if (tool == MapTool.PATH) draft.toList() else v.path?.request?.points.orEmpty(),
            labels = v.pins.map { it.first to "P" } + (if (tool == MapTool.PATH) draft.mapIndexed { i, ll -> ll to "${i + 1}" } else emptyList()))
        val mapMod = if (bigMap) Modifier.fillMaxSize() else Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(start = 8.dp, bottom = 8.dp).size(220.dp, 130.dp)
            .clip(RoundedCornerShape(8.dp)).border(1.5.dp, p.border, RoundedCornerShape(8.dp))
        Box(mapMod.align(Alignment.BottomStart)) {
            MapPanel(Modifier.fillMaxSize(), settings.map, t, null, emptyList(), emptyList(), onUserMovedMap = {}, interactive = bigMap,
                scan = scan,
                onMapTap = if (bigMap && tool != MapTool.NONE) ({ ll: LatLon ->
                    when (tool) {
                        MapTool.PIN -> { client.pin(ll, ""); tool = MapTool.NONE }
                        MapTool.PATH -> if (draft.size < PathRequest.MAX_POINTS) draft.add(ll)
                        MapTool.NONE -> {}
                    }
                    Unit
                }) else null)
            if (!bigMap) Box(Modifier.fillMaxSize().clickable { bigMap = true }.testTag("companion-map-small"))
        }

        // ---- top: who, mode, link, flight numbers ----
        Column(Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.displayCutout).padding(8.dp).clip(RoundedCornerShape(8.dp))
            .background(p.base.copy(alpha = 0.8f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
            val age = if (v.frameAtMs > 0) (now - v.frameAtMs) / 1000.0 else null
            Text("Watching ${v.main ?: "the main phone"} · ${v.mode.label}, set by the pilot", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            val link = listOfNotNull(v.delayMs?.let { String.format(Locale.US, "link %.1f s", it / 1000.0) }, v.fps?.let { String.format(Locale.US, "%.0f fps", it) },
                age?.takeIf { it > 1.5 }?.let { String.format(Locale.US, "picture %.0f s old", it) })
            Text(link.joinToString(" · ").ifEmpty { "Linked" }, color = if ((age ?: 0.0) > 3) p.caution else p.secondary, fontSize = 11.sp)
            val nums = listOfNotNull(t.heightM?.let { "H " + Units.ft(it) }, t.distanceFromHomeM?.let { "D " + Units.distance(it) }, "S " + Units.mph(t.horizontalSpeedMs),
                t.batteryPct?.let { "Battery $it%" }, t.gpsLevel?.let { "GPS $it/5" }, if (t.recording) "● REC ${Units.clock(t.recordingSec)}" else null, if (t.flying) "Flying ${Units.clock(t.flightTimeSec)}" else "On the ground")
            Text(if (t.connected) nums.joinToString("  ·  ") else "The main phone has no drone linked", color = p.text, fontSize = 12.sp)
            Text("No flight controls on this phone.", color = p.secondary, fontSize = 10.sp)
        }

        // ---- right: camera, pins, path ----
        Column(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.displayCutout).padding(8.dp).width(176.dp).fillMaxHeight()
            .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
            if (v.mode.camera) {
                if (hasCam) {
                    Text("You have the camera", color = p.onLight, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.accent).padding(horizontal = 8.dp, vertical = 4.dp).testTag("companion-has-camera"))
                    DsButton("Give back", DsIcons.Close, width = 176.dp) { client.giveBack() }
                } else {
                    v.why?.let { Text(it, color = p.caution, fontSize = 11.sp) }
                    DsButton("Take camera", DsIcons.Camera, Modifier.testTag("companion-take"), style = BtnStyle.ACCENT, width = 176.dp) { client.takeCamera() }
                }
                val pitch = t.gimbalPitchDeg ?: 0.0
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SquareButton(DsIcons.Up, "Up", width = 42.dp, enabled = hasCam) { client.tilt(GimbalLimits.clamp(pitch + 10, t.gimbalUpLimitDeg), force = true) }
                    SquareButton(DsIcons.Down, "Down", width = 42.dp, enabled = hasCam) { client.tilt(GimbalLimits.clamp(pitch - 10, t.gimbalUpLimitDeg), force = true) }
                    SquareButton(DsIcons.Level, "0°", width = 42.dp, enabled = hasCam) { client.tilt(0.0, force = true) }
                    SquareButton(DsIcons.Nadir, "−90°", width = 42.dp, enabled = hasCam) { client.tilt(-90.0, force = true) }
                }
                Slider(value = pitch.toFloat().coerceIn(-90f, t.gimbalUpLimitDeg.toFloat().coerceAtLeast(0f)), onValueChange = { client.tilt(it.toDouble()) },
                    onValueChangeFinished = {}, valueRange = -90f..t.gimbalUpLimitDeg.toFloat().coerceAtLeast(0.1f), enabled = hasCam, modifier = Modifier.width(176.dp))
                Text("Tilt ${String.format(Locale.US, "%.0f°", pitch)}" + if (!t.gimbalPitchReported) " (asked, not reported)" else "", color = p.secondary, fontSize = 11.sp)
                if (v.zoomSteps.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (z in v.zoomSteps.take(4)) {
                        val on = z == v.zoom
                        Text("${z}x", color = if (on) p.onLight else p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(if (on) p.accent else p.raised).clickable(enabled = hasCam) { client.zoom(z) }
                                .padding(horizontal = 9.dp, vertical = 6.dp))
                    }
                }
                if (v.mode.shutter) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val photo = t.cameraMode == CameraMode.PHOTO
                    SquareButton(if (photo) DsIcons.Camera else DsIcons.Video, if (photo) "Photo" else "Video", width = 64.dp, enabled = hasCam && !t.recording) { client.cameraMode(!photo) }
                    SquareButton(if (photo) DsIcons.Camera else if (t.recording) DsIcons.Stop else DsIcons.Video, if (photo) "Shoot" else if (t.recording) "Stop" else "Record",
                        width = 88.dp, enabled = hasCam) { if (photo) client.shoot() else client.record(!t.recording) }
                }
            }
            Spacer(Modifier.height(4.dp))
            DsButton(if (tool == MapTool.PIN) "Tap the map…" else "Drop pin", DsIcons.Pin, Modifier.testTag("companion-pin"), width = 176.dp) { bigMap = true; tool = if (tool == MapTool.PIN) MapTool.NONE else MapTool.PIN }
            DsButton("Suggest path", DsIcons.Route, Modifier.testTag("companion-suggest"), width = 176.dp) { bigMap = true; tool = MapTool.PATH; draft.clear() }
            v.path?.let { sp ->
                Text(when (sp.state) {
                    "sending" -> "Path sent…"
                    "received" -> "Path waiting for the pilot"
                    "approved" -> "The pilot opened your path in the mission review"
                    else -> "The pilot didn't take the path" + (sp.why?.let { ": $it" } ?: "")
                }, color = p.secondary, fontSize = 11.sp)
            }
            DsButton("Leave", DsIcons.Close, width = 176.dp) { client.leave() }
        }

        // ---- the big map's tools ----
        if (bigMap) Column(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.displayCutout).padding(8.dp).clip(RoundedCornerShape(8.dp))
            .background(p.surface.copy(alpha = 0.95f)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (tool) {
                MapTool.PATH -> {
                    Text("Tap ${PathRequest.MIN_POINTS} to ${PathRequest.MAX_POINTS} points in order · ${draft.size} so far · ${Units.ft(agl)} above the ground",
                        color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Slider(agl.toFloat(), { agl = (it / 5).toInt() * 5.0 }, valueRange = PathRequest.MIN_AGL_M.toFloat()..PathRequest.MAX_AGL_M.toFloat(), modifier = Modifier.width(320.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DsButton("Undo", DsIcons.Minus, width = 96.dp, enabled = draft.isNotEmpty()) { if (draft.isNotEmpty()) draft.removeAt(draft.size - 1) }
                        DsButton("Cancel", DsIcons.Close, width = 96.dp) { tool = MapTool.NONE; draft.clear(); bigMap = false }
                        DsButton("Send to pilot", DsIcons.Right, Modifier.testTag("companion-send-path"), style = BtnStyle.ACCENT, width = 140.dp, enabled = draft.size >= PathRequest.MIN_POINTS) {
                            client.sendPath(draft.toList(), agl, ""); tool = MapTool.NONE; draft.clear(); bigMap = false
                        }
                    }
                }
                MapTool.PIN -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Tap the map to drop a pin for the pilot", color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    DsButton("Cancel", DsIcons.Close, width = 96.dp) { tool = MapTool.NONE }
                }
                MapTool.NONE -> {}
            }
            if (tool == MapTool.NONE) DsButton("Back to video", DsIcons.Video, width = 160.dp) { bigMap = false }
        }

        note?.let {
            Text(it, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(8.dp))
                .background(p.base.copy(alpha = 0.9f)).border(1.5.dp, p.caution, RoundedCornerShape(8.dp)).padding(12.dp).testTag("companion-note"))
        }
    }
}
