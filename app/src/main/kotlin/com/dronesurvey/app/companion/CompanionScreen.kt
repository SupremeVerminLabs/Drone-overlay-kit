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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.MainActivity
import com.dronesurvey.app.fork.ScanMapData
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.MapPanel
import com.dronesurvey.app.ui.NoKeyboardWhile
import com.dronesurvey.app.ui.Pack07
import com.dronesurvey.app.ui.RailCell
import com.dronesurvey.app.ui.RailColumn
import com.dronesurvey.app.ui.RailDivider
import com.dronesurvey.app.ui.TiltScale
import com.dronesurvey.core.CameraHolder
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.GimbalLimits
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.CoPilot
import com.dronesurvey.core.MoveDir
import com.dronesurvey.core.PairInfo
import com.dronesurvey.core.PathRequest
import com.dronesurvey.core.Units
import kotlinx.coroutines.delay

/*
 * The second phone's screen (docs/COMPANION.md), after Astra's pack 08 companion frames S1-S8: join a main phone, then
 * watch, use the camera while the main pilot lets it, drop pins and suggest a path. There are no sticks on this screen. Two
 * things touch flight, both decided on the main phone: Stop (shown while an automated move runs there; it can only end that
 * move) and, when the pilot allows it, asking for one short move that flies only after the pilot's hold. Nothing here sends
 * anything until its button is tapped. Pieces are in SecondPhoneParts.kt.
 */

private enum class Page { WATCH, PIN, PATH, MOVE }

@Composable
fun CompanionScreen(app: AppState) {
    val client = app.companionClient
    val v by client.view.collectAsState()
    val p = LocalPalette.current
    var everConnected by remember { mutableStateOf(false) }
    if (v.connected && !everConnected) everConnected = true
    BackHandler { client.leave() }
    Box(Modifier.fillMaxSize().background(p.base)) {
        when {
            v.connected -> WatchView(app, v)
            everConnected && (v.retrying > 0 || (!v.connecting && v.error != null)) -> LostView(app, v)
            else -> JoinView(app, v)
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------- join (S1)

@Composable
private fun JoinView(app: AppState, v: ClientView) {
    val client = app.companionClient
    val p = LocalPalette.current
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var local by remember { mutableStateOf<String?>(null) }
    val problem = local ?: v.error
    val kind = if (local != null) JoinProblem.OTHER else joinProblem(v.error)
    val scanner = QrScan.rememberScanner(onCode = { text ->
        val pair = PairInfo.fromQr(text)
        if (pair == null) local = if (PairInfo.olderVersion(text)) "That main phone's app is older than this one. Update the app on both phones." else "That QR code isn't a DroneSurvey main phone's code."
        else { local = null; address = pair.addresses.firstOrNull()?.let { "$it:${pair.port}" } ?: ""; code = pair.code; client.connect(pair) }
    }, onError = { local = it })
    // main phones nearby (same Wi-Fi or Bluetooth): looked for while this screen is open; Bluetooth needs its permissions
    val found by client.found.collectAsState()
    var btProblem by remember { mutableStateOf<String?>(null) }
    val btAsk = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) {
        client.stopLooking(); btProblem = client.startLooking()
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        val need = if (android.os.Build.VERSION.SDK_INT >= 31) listOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT)
            else listOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        if (need.all { androidx.core.content.ContextCompat.checkSelfPermission(ctx, it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) btProblem = client.startLooking()
        else { btProblem = client.startLooking(); runCatching { btAsk.launch(need.toTypedArray()) } }
        onDispose { client.stopLooking() }
    }
    // one main phone found that this phone joined before: join it straight away (once per visit to this screen)
    var autoJoined by remember { mutableStateOf(false) }
    LaunchedEffect(found) {
        val only = found.singleOrNull()
        if (!autoJoined && only != null && client.knows(only.pair) && !v.connecting && !v.connected && v.error == null) { autoJoined = true; client.connect(only.pair) }
    }
    Column(Modifier.fillMaxSize()) {
        // header: < Tools | Join a main phone | SECOND PHONE
        Row(Modifier.fillMaxWidth().height(56.dp).windowInsetsPadding(WindowInsets.displayCutout).padding(end = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.fillMaxHeight().clickable { client.leave() }.padding(start = 22.dp, end = 18.dp).testTag("companion-join-back"), verticalAlignment = Alignment.CenterVertically) {
                Icon(SpIcons.Back, null, Modifier.size(20.dp), tint = p.text)
                Text("Tools", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
            }
            Box(Modifier.width(1.dp).height(32.dp).background(p.divider))
            Text("Join a main phone", color = p.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(start = 18.dp), maxLines = 1)
            Text("SECOND PHONE", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.divider))
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 22.dp, vertical = 14.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SpLabel("Main phones nearby")
            if (found.isEmpty()) Text("Looking… On the main phone tap Start sharing. It shows up here on the same Wi-Fi, or over Bluetooth when there's no Wi-Fi." +
                (btProblem?.let { " Bluetooth isn't looking: $it." } ?: ""), color = p.secondary, fontSize = 13.sp, modifier = Modifier.testTag("companion-looking"))
            found.forEachIndexed { i, f ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.surface).border(1.dp, p.border, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("companion-found"), verticalAlignment = Alignment.CenterVertically) {
                    Icon(SpIcons.Phone, null, Modifier.size(20.dp), tint = p.accent)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(f.pair.name.ifBlank { "Main phone" }, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(f.via + (if (f.via == MainPhoneFinder.VIA_BT && f.pair.ssid != null) " · it opened its own Wi-Fi" else "") +
                            if (client.knows(f.pair)) " · joins straight away" else " · the pilot taps Allow", color = p.secondary, fontSize = 12.sp, maxLines = 2)
                    }
                    SpButton("Join", SpIcons.Wifi, Modifier.width(110.dp).testTag("companion-found-join-$i"), kind = SpKind.PRIMARY, enabled = !v.connecting) {
                        local = null; client.connect(f.pair)
                    }
                }
            }
            SpLabel("Or scan its QR, or type its address and code")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1.45f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpLabel("Address and port")
                    SpField(address, { address = it.filter { c -> c.isDigit() || c == '.' || c == ':' }.take(21) }, Modifier.fillMaxWidth().testTag("companion-address"),
                        placeholder = "192.168.43.1:47470", keyboard = KeyboardType.Uri, big = true,
                        highlight = if (kind == JoinProblem.UNREACHABLE) p.caution else null)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpLabel("Six-digit code")
                    SpField(code, { code = it.filter { c -> c.isDigit() }.take(6) }, Modifier.fillMaxWidth().testTag("companion-code-input"),
                        placeholder = "000 000", keyboard = KeyboardType.NumberPassword, big = true,
                        highlight = if (kind == JoinProblem.WRONG_CODE) p.caution else null)
                }
            }
            when {
                v.waiting -> SpCard("Waiting for the pilot", "Tap Allow on ${v.main ?: "the main phone"} to let this phone join. It's remembered after that.", SpIcons.Phone, p.accent,
                    Modifier.fillMaxWidth().testTag("companion-waiting"))
                v.connecting -> SpCard("Connecting…", v.step ?: "Trying ${address.ifBlank { "the main phone" }}.", SpIcons.Wifi, p.accent, Modifier.fillMaxWidth())
                problem != null -> SpCard(when (kind) {
                    JoinProblem.WRONG_CODE -> "Wrong code"
                    JoinProblem.UNREACHABLE -> "Can't reach the main phone"
                    JoinProblem.BUSY -> "Another phone is connected"
                    JoinProblem.STOPPED -> "The main phone stopped sharing"
                    JoinProblem.LOST -> "Lost the main phone"
                    else -> "Can't join"
                }, problem + if (kind == JoinProblem.STOPPED) " Ask the pilot to start sharing again for a new code." else "",
                    DsIcons.Warn, p.caution, Modifier.fillMaxWidth().testTag("companion-error"))
                else -> SpCard("Encrypted link", "Only one second phone at a time. The pilot allows each new phone once.", SpIcons.Wifi, p.accent, Modifier.fillMaxWidth())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SpButton("Scan QR", SpIcons.Qr, Modifier.weight(0.8f).testTag("companion-scan")) {
                    MainActivity.ownScreenOpen = true
                    scanner.launch(QrScan.options)
                }
                SpButton(if (v.error != null && local == null) "Try again" else "Join", SpIcons.Phone, Modifier.weight(1.2f).testTag("companion-connect"),
                    kind = SpKind.PRIMARY, enabled = !v.connecting) {
                    val pair = PairInfo.typed(address, code)
                    if (pair == null) local = "Type the address (like 192.168.43.1:47470) and the 6-digit code from the main phone." else { local = null; client.connect(pair) }
                }
            }
            Text("On the main phone: Menu › Share › Second phone › Start sharing. With no Wi-Fi it opens its own, and this phone joins it by itself. This phone can watch and, when the pilot allows, move the camera. It can't fly the drone, but the pilot can let it ask for short moves.",
                color = p.secondary, fontSize = 12.sp)
        }
    }
}

// --------------------------------------------------------------------------------------------------------------- lost (S8)

@Composable
private fun LostView(app: AppState, v: ClientView) {
    val client = app.companionClient
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout), contentAlignment = Alignment.Center) {
        Column(Modifier.width(456.dp).clip(RoundedCornerShape(10.dp)).background(p.surface).border(1.5.dp, p.caution, RoundedCornerShape(10.dp)).padding(16.dp)
            .testTag("companion-lost"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(DsIcons.Warn, null, Modifier.size(24.dp), tint = p.caution)
                Text("Lost the main phone", color = p.caution, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp))
            }
            // the title already says it when the reason is the plain drop
            (v.error ?: "The link dropped.").takeIf { it.trimEnd('.') != "Lost the main phone" }?.let { Text(it, color = p.text, fontSize = 14.sp) }
            if (v.retrying > 0) Text("Joining again by itself (try ${v.retrying})…", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("companion-rejoining"))
            Text("All control is back on the main phone. Reconnect joins the same main phone again without asking the pilot; the camera stays with the pilot until you ask again.",
                color = p.secondary, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SpButton("Leave", DsIcons.Close, Modifier.weight(1f)) { client.leave() }
                SpButton("Reconnect", SpIcons.Wifi, Modifier.weight(1f).testTag("companion-reconnect"), kind = SpKind.PRIMARY) { client.reconnect() }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------------- watch (S2-S5, S7b)

@Composable
private fun WatchView(app: AppState, v: ClientView) {
    val client = app.companionClient
    val p = LocalPalette.current
    val t = v.telemetry
    val settings by app.settings.settings.collectAsState()
    var page by remember { mutableStateOf(Page.WATCH) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(v.noteSeq) { if (v.note != null) { note = v.note; delay(4_000); if (note == v.note) note = null } }
    var now by remember { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = android.os.SystemClock.elapsedRealtime() } }

    when (page) {
        Page.PIN -> { PinPage(app, v) { sent -> page = Page.WATCH; if (sent) note = "Pin sent to the pilot. It stays on your map." }; return }
        Page.PATH -> { PathPage(app, v) { page = Page.WATCH }; return }
        Page.MOVE -> { MovePage(app, v) { page = Page.WATCH }; return }
        Page.WATCH -> {}
    }

    val hasCam = v.mode.camera && v.holder == CameraHolder.SECOND
    // while this phone has the sticks they take the bottom corners: the map, pin and path buttons and zoom wait
    val sticksUp = v.sticks.up
    // in a camera mode the controls always work: until the pilot gives the camera they reach the pilot as suggestions
    val canSend = v.mode.camera
    Box(Modifier.fillMaxSize()) {
        // ---- the video, behind everything ----
        Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
            val frame = v.frame
            val cropped = Modifier.fillMaxSize().graphicsLayer { scaleX = v.crop.toFloat(); scaleY = v.crop.toFloat() }
            val live = v.picture == com.dronesurvey.core.PictureMode.LIVE
            if (live) LiveSurface(client, cropped.testTag("companion-live-surface"))
            when {
                v.picture == null -> Text(v.pictureWhy ?: "The main phone has no picture to send right now.", color = p.secondary, fontSize = 14.sp)
                // the last light picture stays up until the live stream draws its first picture, so the screen never goes blank
                frame != null && (!live || !v.liveShowing) -> Image(frame.asImageBitmap(), "Video from the main phone", cropped, contentScale = ContentScale.Fit)
                live && v.liveShowing -> {}
                else -> Text("Waiting for video…", color = p.secondary, fontSize = 14.sp)
            }
        }
        val pictureAge = if (v.frameAtMs > 0) (maxOf(now, android.os.SystemClock.elapsedRealtime()) - v.frameAtMs).coerceAtLeast(0) / 1000.0 else null
        videoStatus(v, pictureAge)?.let { (text, warn) ->
            SpChip(text, if (warn) DsIcons.Warn else DsIcons.Info, Modifier.align(Alignment.Center).testTag("companion-video-status"),
                tint = if (warn) p.caution else p.text, border = if (warn) p.caution else null)
        }

        Column(Modifier.fillMaxSize()) {
            FlightStrip(t, v.delayMs, v.fps) { client.leave() }
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
                // ---- second row: mode, camera state, frame age ----
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SpChip("${v.mode.label} · Pilot set", SpIcons.Phone, Modifier.testTag("companion-mode"))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        when {
                            hasCam -> SpChip("You have the camera", DsIcons.Video, Modifier.width(248.dp).testTag("companion-has-camera"), tint = p.onLight, border = p.accent, fill = p.accent)
                            !v.mode.camera && !v.sticks.allowed -> SpChip("No flight controls", DsIcons.Info, tint = p.accent, border = p.accent)
                            // S4: one small button, not a card over the video; the pilot decides on the main phone
                            v.mode.camera -> SpButton("Ask pilot for camera", DsIcons.Camera, Modifier.width(236.dp).testTag("companion-take")) { client.takeCamera() }
                            else -> {}
                        }
                    }
                    val age = if (v.frameAtMs > 0) (maxOf(now, android.os.SystemClock.elapsedRealtime()) - v.frameAtMs).coerceAtLeast(0) / 1000.0 else null
                    val (ageText, stale) = frameAgeText(age).let { (text, old) ->
                        (when (v.picture) { null -> "No picture"; else -> v.picture.label + " · " + text }) to (old || v.picture == null)
                    }
                    SpChip(ageText, DsIcons.Video, Modifier.testTag("companion-frame-age"), tint = if (stale) p.caution else p.text, border = if (stale) p.caution else null)
                }
                if (canSend) SpChip(if (!hasCam) "Camera taps go to the pilot as suggestions" else if (v.mode.shutter) "Tilt, zoom, photo and video" else "Tilt and zoom only",
                    DsIcons.Info, Modifier.align(Alignment.TopCenter).padding(top = 58.dp).offset(x = 60.dp).testTag("companion-camera-hint"))

                // ---- left: mini map, Drop pin, Suggest path ----
                val scan = ScanMapData(area = emptyList(), closed = false, drone = t.position, route = v.path?.request?.points.orEmpty(),
                    labels = v.pins.map { it.first to "P" } + (v.path?.request?.points?.mapIndexed { i, ll -> ll to "${i + 1}" } ?: emptyList()))
                if (!sticksUp) Box(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 8.dp + Pack07.BOTTOM_H + 6.dp).size(179.dp, 122.dp)
                    .clip(RoundedCornerShape(8.dp)).border(1.5.dp, p.border, RoundedCornerShape(8.dp))) {
                    MapPanel(Modifier.fillMaxSize(), settings.map, t, null, emptyList(), emptyList(), onUserMovedMap = {}, interactive = false, scan = scan)
                    Box(Modifier.fillMaxSize().clickable { page = Page.PIN }.testTag("companion-map-small"))
                }
                if (!sticksUp) Row(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SpButton("Drop pin", DsIcons.Pin, Modifier.width(136.dp).testTag("companion-pin")) { page = Page.PIN }
                    SpButton("Suggest path", DsIcons.Route, Modifier.width(172.dp).testTag("companion-suggest")) { page = Page.PATH }
                    if (v.movesAllowed) SpButton("Move", DsIcons.Up, Modifier.width(112.dp).testTag("companion-move")) { page = Page.MOVE }
                    if (v.sticks.allowed) SpButton("Sticks", DsIcons.Hand, Modifier.width(120.dp).testTag("companion-sticks-ask")) { client.askSticks() }
                    val sp = v.path
                    if (sp != null) {
                        val (text, c) = when (sp.state) {
                            "sending", "received" -> "Path sent · waiting for the pilot" to SuggestPurple
                            "approved" -> "The pilot opened your path in mission review" to p.accent
                            else -> ("The pilot declined your path" + (sp.why?.let { ": $it" } ?: "")) to p.caution
                        }
                        SpChip(text, DsIcons.Route, Modifier.width(260.dp).testTag("companion-path-state"), tint = c, border = c, height = 44.dp, fontSp = 12f)
                    } else if (!v.mode.camera) SpChip("Main pilot has the camera", DsIcons.Lock, height = 44.dp)
                }

                // ---- right: tilt, (camera), zoom, give back ----
                if (v.mode.camera) {
                    Row(Modifier.align(Alignment.TopEnd).padding(top = 50.dp, end = 8.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Row(horizontalArrangement = Arrangement.spacedBy(Pack07.RAIL_GAP), modifier = Modifier.graphicsLayer { alpha = if (hasCam) 1f else 0.8f }) {
                                TiltScale(t.gimbalPitchDeg, t.gimbalPitchReported, t.gimbalUpLimitDeg)
                                val pitch = t.gimbalPitchDeg ?: 0.0
                                RailColumn(Pack07.TILT_KEYS_W) {
                                    RailCell(DsIcons.Up, null, "Tilt up", Pack07.TILT_KEYS_W, enabled = canSend) { client.tilt(GimbalLimits.clamp(pitch + 10, t.gimbalUpLimitDeg), force = true) }
                                    RailDivider()
                                    RailCell(DsIcons.Level, null, "Level", Pack07.TILT_KEYS_W, enabled = canSend) { client.tilt(0.0, force = true) }
                                    RailDivider()
                                    RailCell(DsIcons.Down, null, "Tilt down", Pack07.TILT_KEYS_W, enabled = canSend) { client.tilt(GimbalLimits.clamp(pitch - 10, t.gimbalUpLimitDeg), force = true) }
                                    RailDivider()
                                    RailCell(DsIcons.Nadir, null, "Point straight down", Pack07.TILT_KEYS_W, enabled = canSend) { client.tilt(-90.0, force = true) }
                                }
                                if (v.mode.shutter) {
                                    val photo = t.cameraMode == CameraMode.PHOTO
                                    CameraColumn(photo, t.recording, canSend, onShutter = { if (photo) client.shoot() else client.record(!t.recording) }, onSwitch = { client.cameraMode(!photo) })
                                }
                            }
                        }
                    }
                    if (!sticksUp) ZoomSteps(v.zoomSteps, v.zoom, canSend, Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 8.dp).width(156.dp)) { z -> client.zoom(z) }
                    if (hasCam && !sticksUp) SpButton("Give back", DsIcons.Hand, Modifier.align(Alignment.BottomEnd).padding(end = 176.dp, bottom = 8.dp).width(172.dp)
                        .testTag("companion-give-back"), kind = SpKind.TINTED) { client.giveBack() }
                }

                if (sticksUp) SecondPhoneSticksPad(client, v.sticks)

                note?.let {
                    Text(it, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopCenter).padding(top = 104.dp)
                        .clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.92f)).border(1.5.dp, p.caution, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp).testTag("companion-note"))
                }

                // while this phone's own sticks run, Give back sticks ends that run, so Stop isn't needed. While it only asks for
                // them (the pad is up, grey), Give back can't end another run: Stop shows, well above the pad. Last: nothing covers it
                val ownRun = v.sticks.state in listOf("warn", "live", "ending")
                if (!ownRun) v.auto?.let { StopAutoButton(it, Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 50.dp)) { client.stopAuto() } }
            }
        }
    }
}

// --------------------------------------------------------------------------------------------------------------- pin (S6)

@Composable
private fun PinPage(app: AppState, v: ClientView, done: (sent: Boolean) -> Unit) {
    val client = app.companionClient
    val p = LocalPalette.current
    val settings by app.settings.settings.collectAsState()
    var at by remember { mutableStateOf<LatLon?>(null) }
    var label by remember { mutableStateOf("") }
    NoKeyboardWhile(v.auto != null)   // it could cover Stop; the field is off too, or clearing the focus could hand it straight back
    BackHandler { done(false) }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Drop a pin", v.delayMs, v.fps) { done(false) }
        Box(Modifier.fillMaxSize()) {
            val pinned = v.pins.map { it.first to "P" } + listOfNotNull(at?.let { it to "New" })
            MapPanel(Modifier.fillMaxSize(), settings.map, v.telemetry, null, emptyList(), emptyList(), onUserMovedMap = {}, interactive = true,
                scan = ScanMapData(area = emptyList(), closed = false, drone = v.telemetry.position, route = v.path?.request?.points.orEmpty(), labels = pinned),
                onMapTap = { ll: LatLon -> at = ll; Unit })
            Column(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.displayCutout).padding(10.dp).width(291.dp).clip(RoundedCornerShape(10.dp))
                .background(p.surface.copy(alpha = 0.96f)).border(1.5.dp, p.border, RoundedCornerShape(10.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (at == null) "Tap the map where the pin goes" else "Pin placed · tap again to move it", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                SpLabel("Label / optional")
                SpField(label, { label = it.take(40) }, Modifier.fillMaxWidth().testTag("companion-pin-label"), placeholder = "Mine portal", enabled = v.auto == null)
                Text("The pilot sees it on their map and over the video, with your phone's name, and can remove it from My spots.", color = p.secondary, fontSize = 11.sp)
                SpButton("Send pin", SpIcons.Send, Modifier.fillMaxWidth().testTag("companion-send-pin"), kind = SpKind.PRIMARY, enabled = at != null) {
                    at?.let { client.pin(it, label.trim()) }; done(true)
                }
            }
            // last, so it's over the map; at the top left, clear of the card
            v.auto?.let { StopAutoButton(it, Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.displayCutout).padding(start = 12.dp, top = 8.dp)) { client.stopAuto() } }
        }
    }
}

// ----------------------------------------------------------------------------------------------------- suggest a path (S7)

@Composable
private fun PathPage(app: AppState, v: ClientView, done: () -> Unit) {
    val client = app.companionClient
    val p = LocalPalette.current
    val settings by app.settings.settings.collectAsState()
    val draft = remember { mutableStateListOf<LatLon>() }
    // stored in metres (default 40 m, shown as 131 ft); the steps move it in whole feet only when tapped
    var aglM by remember { mutableStateOf(PathRequest.DEFAULT_AGL_M) }
    var note by remember { mutableStateOf("") }
    val minFt = kotlin.math.ceil(PathRequest.MIN_AGL_M * FT_PER_M).toInt()
    val maxFt = kotlin.math.floor(PathRequest.MAX_AGL_M * FT_PER_M).toInt()
    NoKeyboardWhile(v.auto != null)   // it could cover Stop; the field is off too, or clearing the focus could hand it straight back
    BackHandler { done() }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Suggest a path", v.delayMs, v.fps, done)
        Box(Modifier.fillMaxSize()) {
            MapPanel(Modifier.fillMaxSize(), settings.map, v.telemetry, null, emptyList(), emptyList(), onUserMovedMap = {}, interactive = true,
                scan = ScanMapData(area = emptyList(), closed = false, drone = v.telemetry.position, route = draft.toList(),
                    labels = draft.mapIndexed { i, ll -> ll to "${i + 1}" } + v.pins.map { it.first to "P" }),
                onMapTap = { ll: LatLon -> if (draft.size < PathRequest.MAX_POINTS) draft.add(ll); Unit })
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
                // Stop above the count, clear of the card
                Column(Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = if (v.auto == null) 12.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    v.auto?.let { StopAutoButton(it, Modifier) { client.stopAuto() } }
                    SpChip("${draft.size} of ${PathRequest.MAX_POINTS} points · ${Units.distance(pathLengthM(draft))}", DsIcons.Route,
                        Modifier.testTag("companion-path-count"), tint = SuggestPurple, border = SuggestPurple)
                }
                Row(Modifier.align(Alignment.BottomStart).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SpButton("Undo", SpIcons.Undo, Modifier.width(118.dp), enabled = draft.isNotEmpty()) { if (draft.isNotEmpty()) draft.removeAt(draft.size - 1) }
                    SpButton("Clear", SpIcons.Trash, Modifier.width(112.dp), enabled = draft.isNotEmpty()) { draft.clear() }
                    SpChip("Tap ${PathRequest.MIN_POINTS} to ${PathRequest.MAX_POINTS} points", DsIcons.Pin, height = 44.dp)
                }
                Column(Modifier.align(Alignment.TopEnd).padding(10.dp).width(291.dp).clip(RoundedCornerShape(10.dp)).background(p.surface.copy(alpha = 0.96f))
                    .border(1.5.dp, p.border, RoundedCornerShape(10.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpLabel("Height above ground")
                    val ft = wholeFeet(aglM)
                    HeightStepper(ft, minFt, maxFt,
                        onMinus = { aglM = ((ft - AGL_STEP_FT).coerceAtLeast(minFt) / FT_PER_M).coerceIn(PathRequest.MIN_AGL_M, PathRequest.MAX_AGL_M) },
                        onPlus = { aglM = ((ft + AGL_STEP_FT).coerceAtMost(maxFt) / FT_PER_M).coerceIn(PathRequest.MIN_AGL_M, PathRequest.MAX_AGL_M) })
                    Text("$minFt–$maxFt ft · Whole feet", color = p.secondary, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
                    SpLabel("Note / optional")
                    SpField(note, { note = it.take(120) }, Modifier.fillMaxWidth().testTag("companion-path-note"), placeholder = "Follow the ridge", enabled = v.auto == null)
                    SpButton("Send suggestion", SpIcons.Send, Modifier.fillMaxWidth().testTag("companion-send-path"), kind = SpKind.PRIMARY, enabled = draft.size >= PathRequest.MIN_POINTS) {
                        client.sendPath(draft.toList(), aglM, note.trim()); done()
                    }
                    Text("Only a suggestion: it moves nothing until the pilot reviews it on the main phone.", color = p.secondary, fontSize = 11.sp)
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------- ask for a short move

/** Stop: shown while the main phone runs an automated move. It ends that move only; the pilot keeps the sticks. */
@Composable
private fun StopAutoButton(running: String, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.width(210.dp).clip(shape).background(p.stop).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp)
        .testTag("companion-stop-auto"), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(DsIcons.StopSign, null, Modifier.size(24.dp), tint = androidx.compose.ui.graphics.Color.White)
            Text("STOP", color = androidx.compose.ui.graphics.Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
        }
        Text("Ends: $running", color = androidx.compose.ui.graphics.Color.White, fontSize = 11.sp, maxLines = 2)
    }
}

@Composable
private fun MovePage(app: AppState, v: ClientView, done: () -> Unit) {
    val client = app.companionClient
    val p = LocalPalette.current
    var across by remember { mutableStateOf(CoPilot.ACROSS_STEPS_M[1]) }
    var updown by remember { mutableStateOf(CoPilot.UPDOWN_STEPS_M[0]) }
    var turn by remember { mutableStateOf(CoPilot.TURN_STEPS_DEG[0]) }
    BackHandler { done() }
    // the pilot turned moves off while this page was open: nothing here can be sent
    val allowed = v.movesAllowed
    val waiting = v.move?.state == "sending" || v.move?.state == "received"
    fun ask(d: MoveDir) = client.requestMove(d, when { d.turn -> turn; d.vertical -> updown; else -> across })
    Column(Modifier.fillMaxSize()) {
        PageHeader("Ask for a short move", v.delayMs, v.fps, done)
        Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SpLabel("Across, nose stays put")
                StepRow(CoPilot.ACROSS_STEPS_M, across, { Units.ft(it) }) { across = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (d in listOf(MoveDir.FORWARD, MoveDir.BACK, MoveDir.LEFT, MoveDir.RIGHT))
                        SpButton(d.label, null, Modifier.weight(1f).testTag("companion-move-${d.wire}"), enabled = allowed && !waiting) { ask(d) }
                }
                SpLabel("Up and down")
                StepRow(CoPilot.UPDOWN_STEPS_M, updown, { Units.ft(it) }) { updown = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (d in listOf(MoveDir.UP, MoveDir.DOWN))
                        SpButton(d.label, if (d == MoveDir.UP) DsIcons.Up else DsIcons.Down, Modifier.weight(1f).testTag("companion-move-${d.wire}"), enabled = allowed && !waiting) { ask(d) }
                }
                SpLabel("Turn in place")
                StepRow(CoPilot.TURN_STEPS_DEG, turn, { "${it.toInt()}°" }) { turn = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (d in listOf(MoveDir.TURN_LEFT, MoveDir.TURN_RIGHT))
                        SpButton(d.label, null, Modifier.weight(1f).testTag("companion-move-${d.wire}"), enabled = allowed && !waiting) { ask(d) }
                }
            }
            Column(Modifier.width(260.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // outside the scrolling parts, so it's always on screen
                v.auto?.let { StopAutoButton(it, Modifier.fillMaxWidth()) { client.stopAuto() } }
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val mv = v.move
                    when {
                        !allowed -> SpCard("Moves are off", "The pilot turned off moves from this phone.", DsIcons.Lock, p.caution, Modifier.fillMaxWidth())
                        mv == null -> {}
                        mv.state == "flying" -> SpCard("The pilot is flying it", mv.request.label + ". Stop ends it.", DsIcons.Info, p.accent, Modifier.fillMaxWidth())
                        mv.state == "declined" -> SpCard("Not flown", mv.request.label + (mv.why?.let { ": $it" } ?: "."), DsIcons.Warn, p.caution, Modifier.fillMaxWidth())
                        else -> SpCard("Waiting for the pilot", mv.request.label + ". The pilot holds to fly it.", DsIcons.Info, SuggestPurple, Modifier.fillMaxWidth().testTag("companion-move-state"))
                    }
                    Text("One move at a time, ${Units.ft(CoPilot.MAX_ACROSS_M)} at most, slowly. It flies only after the pilot holds Fly on the main phone, " +
                        "after a 5 second warning. The pilot's sticks or STOP end it at once.", color = p.secondary, fontSize = 11.sp)
                }
            }
        }
    }
}

/** The step sizes for one kind of move, as a row of choices. */
@Composable
private fun StepRow(steps: List<Double>, value: Double, label: (Double) -> String, onPick: (Double) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (s in steps) SpButton(label(s), null, Modifier.weight(1f), kind = if (s == value) SpKind.PRIMARY else SpKind.NORMAL, height = 40.dp) { onPick(s) }
    }
}

/** The live stream's picture: Android's decoder draws on this view's surface (LiveDecoder), 16:9 like the drone's. */
@Composable
private fun LiveSurface(client: CompanionClient, modifier: Modifier) {
    androidx.compose.foundation.layout.Box(modifier, contentAlignment = Alignment.Center) {
        androidx.compose.ui.viewinterop.AndroidView(modifier = Modifier.fillMaxSize().aspectRatio(16f / 9f, matchHeightConstraintsFirst = true), factory = { ctx ->
            android.view.TextureView(ctx).apply {
                surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                    private var surface: android.view.Surface? = null
                    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                        surface = android.view.Surface(st).also { client.attachSurface(it) }
                    }
                    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {}
                    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                        surface?.let { client.detachSurface(it); it.release() }; surface = null; return true
                    }
                    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
                }
            }
        })
    }
}
