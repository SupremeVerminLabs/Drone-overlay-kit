package com.dronesurvey.app.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.dronesurvey.app.AppState
import com.dronesurvey.app.DjiSupport
import com.dronesurvey.core.ActionCheck
import com.dronesurvey.core.CameraFov
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.FlightSafety
import com.dronesurvey.core.FootprintCalc
import com.dronesurvey.core.Geo
import com.dronesurvey.core.Severity
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import com.dronesurvey.core.Warning
import com.dronesurvey.app.drone.HandoffInfo
import com.dronesurvey.app.drone.DjiDrone

private enum class Sheet { NONE, MENU, LAYERS, KML, SAFETY, ABOUT }

/** The one flying screen: video or map full screen with the other small in the corner, flight buttons left, camera right. */
@Composable
fun FlyScreen(app: AppState) {
    val ctx = LocalContext.current
    val settings by app.settings.settings.collectAsState()
    val source by app.source.collectAsState()
    val t by app.telemetry.collectAsState()
    val status by app.status.collectAsState()
    val track by app.track.collectAsState()
    val kmlFiles by app.kml.files.collectAsState()
    val pins by app.kml.pins.collectAsState()
    val kmlMessage by app.kml.message.collectAsState()
    val handoff by source.handoff.collectAsState()

    var mapMain by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(if (settings.safetyAcknowledged) Sheet.NONE else Sheet.SAFETY) }
    var confirm by remember { mutableStateOf<ActionCheck?>(null) }
    var videoAspect by remember { mutableStateOf(16f / 9f) }
    var showAllWarnings by remember { mutableStateOf(false) }
    // the Mini 2 may not report its gimbal angle, so the up/down buttons step from the last angle asked for
    var lastPitch by remember { mutableStateOf(0.0) }
    var lastBackMs by remember { mutableStateOf(0L) }
    val flash = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    val toast: (String?) -> Unit = { e -> if (e != null) Toast.makeText(ctx, e, Toast.LENGTH_LONG).show() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.kml.import(uri) }

    val model = if (t.model == DroneModel.OTHER) DroneModel.MINI_2 else t.model
    val fov = CameraFov.of(model, t.cameraMode)
    val pose = t.cameraPose()
    val footprint = pose?.let { FootprintCalc.compute(it, fov) }
    // while the remote is handed to DJI Fly or being taken back, that comes first in the banner
    val real by DjiDrone.telemetry.collectAsState()
    // the last warnings from the real drone, kept (labeled as not current) while the remote is handed off (pack 02)
    var lastKnownWarnings by remember { mutableStateOf<List<Warning>>(emptyList()) }
    val liveWarnings = FlightSafety.warnings(t)
    SideEffect { if (t.connected && t.stateFresh && !settings.demo) lastKnownWarnings = liveWarnings.filter { it.severity != Severity.INFO } }
    val staleWarnings = if (handoff != null && !t.connected) lastKnownWarnings.map { it.copy(text = it.text + " (before switching)") } else emptyList()
    val warnings = listOfNotNull(
        handoff?.let { Warning("handoff", if (it.slow) Severity.CAUTION else Severity.INFO, it.message) },
        // demo shows a pretend drone; say so if a real one is linked at the same time
        if (settings.demo && real.connected) Warning("realdrone", Severity.CAUTION, "A real drone is connected. Demo mode sends nothing to it; turn demo off to fly it.") else null,
    ) + staleWarnings + liveWarnings

    fun openDjiFly() {
        val i = ctx.packageManager.getLaunchIntentForPackage(DJI_FLY_PACKAGE)
        if (i == null) toast("DJI Fly isn't installed on this phone.")
        else runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { toast("Couldn't open DJI Fly: ${it.message}") }
    }

    fun pitchTo(deg: Double) { val d = deg.coerceIn(-90.0, 0.0); lastPitch = d; source.setGimbalPitch(d, toast) }
    val pitchNow = t.gimbalPitchDeg ?: lastPitch

    // a stray back press mustn't close the app mid-flight
    BackHandler(enabled = t.flying) {
        val now = System.currentTimeMillis()
        if (now - lastBackMs < 2500) (ctx as? Activity)?.finish()
        else { lastBackMs = now; toast(if (settings.demo) "Press back again to leave." else "The drone is still flying. Press back again to leave the app.") }
    }

    fun ask(action: FlightAction) {
        val c = FlightSafety.check(action, t)
        if (c.allowed) confirm = c else toast(c.reason)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val pipW = (maxWidth * 0.26f).coerceAtMost(300.dp)
            val pip = Modifier.padding(start = 10.dp, bottom = 10.dp).size(pipW, pipW * 9f / 16f).clip(RoundedCornerShape(10.dp))
                .border(2.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
            // Both views stay alive; only their size and stacking change when swapped, so the map and video don't restart.
            Box((if (mapMain) Modifier.fillMaxSize() else pip.align(Alignment.BottomStart)).zIndex(if (mapMain) 0f else 2f)) {
                MapPanel(Modifier.fillMaxSize(), settings.map, t, footprint, track, kmlFiles,
                    onUserMovedMap = { if (settings.map.follow) app.settings.update { it.copy(map = it.map.copy(follow = false)) } }, interactive = mapMain)
                if (!mapMain) Box(Modifier.fillMaxSize().testTag("pip-map").clickable { mapMain = true })
            }
            Box((if (mapMain) pip.align(Alignment.BottomStart) else Modifier.fillMaxSize()).zIndex(if (mapMain) 2f else 0f).background(Color.Black), contentAlignment = Alignment.Center) {
                VideoArea(t, status, source.hasLiveVideo, videoAspect, { w, h -> videoAspect = w.toFloat() / h }, pose, fov, pins,
                    settings.arPins, settings.arMaxRangeM, settings.demo)
                if (mapMain) Box(Modifier.fillMaxSize().testTag("pip-video").clickable { mapMain = false })
            }
        }

        // ---- top bar ----
        Column(Modifier.fillMaxWidth().align(Alignment.TopCenter).zIndex(5f)) {
            TopBar(t, status, settings.demo, handoff, onDjiFly = ::openDjiFly) { sheet = Sheet.MENU }
            val top = warnings.firstOrNull()
            if (top != null) {
                val col = when (top.severity) { Severity.DANGER -> Danger; Severity.CAUTION -> Color(0xFFF57C00); Severity.INFO -> Color(0xFF455A64) }
                Column(Modifier.fillMaxWidth().background(col.copy(alpha = 0.92f)).clickable { showAllWarnings = !showAllWarnings }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    (if (showAllWarnings) warnings else listOf(top)).forEach { Text(it.text, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                    if (!showAllWarnings && warnings.size > 1) Text("+${warnings.size - 1} more (tap)", color = Color.White, fontSize = 11.sp)
                }
            }
            // the controls sit below the bar and any warning banner, so a banner can never cover them
            Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                // ---- flight buttons (left) ----
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                  // after switching back from DJI Fly the buttons wait for the drone; Take off would be wrong if it's in the air
                  if (handoff != null && !t.connected) SmallButton("Reconnecting…", enabled = false) {}
                  // linked but the flight controller hasn't reported yet: the drone's state is unknown, so nothing is offered
                  else if (t.connected && !t.stateFresh) SmallButton("Waiting for drone state…", enabled = false) {}
                  else {
                    // Confirm landing shares a row with Land, so three buttons never reach down into the corner picture
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (t.landingConfirmationNeeded) SmallButton("Confirm landing", color = Danger) { ask(FlightAction.CONFIRM_LANDING) }
                        if (!t.flying) SmallButton("Take off", enabled = t.connected) { ask(FlightAction.TAKEOFF) }
                        else if (t.landing) SmallButton("Stop landing") { ask(FlightAction.CANCEL_LANDING) }
                        else SmallButton("Land") { ask(FlightAction.LAND) }
                    }
                    if (t.goingHome) SmallButton("Stop return home", color = Color(0xCC5D4037)) { ask(FlightAction.CANCEL_RETURN_HOME) }
                    else SmallButton("Return home", color = Color(0xCC1B5E20), enabled = t.flying) { ask(FlightAction.RETURN_HOME) }
                  }
                }

                // ---- camera and gimbal (top right): gimbal buttons beside the camera, clear of the numbers at the bottom ----
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 2 x 2, so the controls stay short enough to clear the numbers at the bottom on any phone
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallButton("▲", Modifier.width(72.dp), enabled = t.connected) { pitchTo(pitchNow + 10) }
                            SmallButton("Level", Modifier.width(72.dp), enabled = t.connected) { pitchTo(0.0) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallButton("▼", Modifier.width(72.dp), enabled = t.connected) { pitchTo(pitchNow - 10) }
                            SmallButton("Down", Modifier.width(72.dp), enabled = t.connected) { pitchTo(-90.0) }
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val photo = t.cameraMode == CameraMode.PHOTO
                        SmallButton(if (photo) "Photo mode" else "Video mode", enabled = t.connected && !t.recording) {
                            source.setCameraMode(if (photo) CameraMode.VIDEO else CameraMode.PHOTO, toast)
                        }
                        if (photo) ShutterButton(Color.White, enabled = t.connected) { source.shootPhoto { e -> if (e != null) toast(e) else scope.launch { flash.snapTo(0.8f); flash.animateTo(0f, tween(350)) } } }
                        else ShutterButton(if (t.recording) Danger else Color(0xFFEF9A9A), enabled = t.connected, label = if (t.recording) Units.clock(t.recordingSec) else "REC") {
                            source.setRecording(!t.recording, toast)
                        }
                        // on a dark pill so it stays readable over a light map
                        Text("Gimbal ${t.gimbalPitchDeg?.let { "%.0f°".format(it) } ?: "?"}", color = Color.White, fontSize = 12.sp,
                            modifier = Modifier.background(Panel, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
            }
        }

        // ---- telemetry strip ----
        BottomStrip(t, Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 10.dp).zIndex(5f))

        // after dragging the big map, one tap puts the drone back in the middle
        if (mapMain && !settings.map.follow && t.position != null) {
            SmallButton("Re-center on drone", Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 72.dp).zIndex(5f)) {
                app.settings.update { it.copy(map = it.map.copy(follow = true)) }
            }
        }

        // a quick white flash when a photo is taken
        if (flash.value > 0f) Box(Modifier.fillMaxSize().zIndex(8f).background(Color.White.copy(alpha = flash.value)))

        when (sheet) {
            Sheet.MENU -> MenuDialog(settings.demo, settings.arPins, t.simulatorActive, t.connected, settings.freeRemoteOnLeave,
                onLayers = { sheet = Sheet.LAYERS }, onKml = { sheet = Sheet.KML },
                onToggleFreeRemote = { app.settings.update { it.copy(freeRemoteOnLeave = !it.freeRemoteOnLeave) } },
                onToggleAr = { app.settings.update { it.copy(arPins = !it.arPins) } },
                onToggleDemo = {
                    // never swap the screen to (or away from) the pretend drone while a real one is in the air
                    if (DjiDrone.telemetry.value.flying) toast("Demo mode can't be switched while the real drone is flying.")
                    else { app.setDemo(!settings.demo); sheet = Sheet.NONE }
                },
                onSimulator = { sheet = Sheet.NONE; app.phoneLocation(); ask(if (t.simulatorActive) FlightAction.STOP_SIMULATOR else FlightAction.START_SIMULATOR) },
                onSafety = { sheet = Sheet.SAFETY }, onAbout = { sheet = Sheet.ABOUT }, onClose = { sheet = Sheet.NONE })
            Sheet.LAYERS -> LayersDialog(settings.map, { m -> app.settings.update { it.copy(map = m) } }) { sheet = Sheet.NONE }
            Sheet.KML -> KmlDialog(kmlFiles, kmlMessage, onImport = { app.kml.clearMessage(); picker.launch(arrayOf("*/*")) },
                onVisible = { id, v -> app.kml.setVisible(id, v) }, onRemove = { app.kml.remove(it) }, onClose = { app.kml.clearMessage(); sheet = Sheet.NONE })
            Sheet.SAFETY -> SafetyDialog(!settings.safetyAcknowledged) { app.settings.update { it.copy(safetyAcknowledged = true) }; sheet = Sheet.NONE }
            Sheet.ABOUT -> AboutDialog(status) { sheet = Sheet.NONE }
            Sheet.NONE -> {}
        }
        confirm?.let { c ->
            HoldToConfirmDialog(c, onConfirm = {
                confirm = null
                source.perform(c.action) { e -> toast(e?.let { "${c.action.label} failed: $it" } ?: "${c.action.label}: sent" + if (settings.demo) " to the demo drone" else "") }
            }, onCancel = { confirm = null })
        }
    }
}

@Composable
private fun VideoArea(
    t: Telemetry, status: String, live: Boolean, aspect: Float, onSize: (Int, Int) -> Unit,
    pose: com.dronesurvey.core.CameraPose?, fov: com.dronesurvey.core.Fov, pins: List<com.dronesurvey.core.ArPin>, arOn: Boolean, arRange: Double, demo: Boolean,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true)) {
            when {
                demo -> ArOverlay(Modifier.fillMaxSize(), pose, fov, if (arOn) pins else emptyList(), arRange, drawSyntheticView = true)
                live && DjiSupport.available -> {
                    com.dronesurvey.app.video.DjiVideoView(Modifier.fillMaxSize(), onSize)
                    if (arOn) ArOverlay(Modifier.fillMaxSize(), pose, fov, pins, arRange, drawSyntheticView = false)
                }
                else -> Placeholder(status.ifEmpty { "Plug the remote into the phone and turn on the drone." } +
                    "\n\nNo drone? Menu › Demo mode shows a pretend flight with the map, camera footprint and AR pins.")
            }
        }
    }
}

@Composable
private fun TopBar(t: Telemetry, status: String, demo: Boolean, handoff: HandoffInfo?, onDjiFly: () -> Unit, onMenu: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        val name = when {
            demo -> "DEMO"
            t.connected -> (t.modelName ?: t.model.label) + if (t.simulatorActive) " (SIMULATOR)" else ""
            handoff != null -> "Switching"
            else -> "Not connected"
        }
        Text(name, color = when { t.connected -> Color.White; handoff != null -> Amber; else -> Color(0xFFFF8A80) }, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
        // most important first: on a narrow phone the rest can be swiped sideways instead of pushing Menu off the screen
        Row(Modifier.weight(1f).clipToBounds().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (t.connected) {
                Text("Battery ${t.batteryPct?.let { "$it%" } ?: "?"}", color = when { (t.batteryPct ?: 100) <= FlightSafety.CRITICAL_BATTERY -> Danger; (t.batteryPct ?: 100) <= FlightSafety.LOW_BATTERY -> Amber; else -> Color.White },
                    fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                val link = listOfNotNull(t.uplinkPct, t.downlinkPct).minOrNull()
                Text("Signal ${link?.let { "$it%" } ?: "?"}", color = if ((link ?: 100) >= FlightSafety.WEAK_LINK_PCT) Color.White else Amber, fontSize = 13.sp, maxLines = 1)
                Text("GPS ${t.gpsLevel ?: 0}/5 · ${t.satellites ?: 0} sats", color = if ((t.gpsLevel ?: 0) >= 3) Color.White else Amber, fontSize = 13.sp, maxLines = 1)
                if (t.flying) Text(Units.clock(t.flightTimeSec), color = Color.White, fontSize = 13.sp, maxLines = 1)
                Text(t.flightMode ?: "", color = Color.LightGray, fontSize = 13.sp, maxLines = 1)
            } else {
                Text(status, color = Color.LightGray, fontSize = 12.sp, maxLines = 1)
            }
        }
        // one tap to DJI Fly; this app lets go of the remote as it leaves the screen and takes it back on return
        SmallButton("DJI Fly ⇄", onClick = onDjiFly)
        SmallButton("Menu", onClick = onMenu)
    }
}

/** DJI Fly's Android package name. */
const val DJI_FLY_PACKAGE = "dji.go.v5"


@Composable
private fun BottomStrip(t: Telemetry, modifier: Modifier) {
    Row(modifier.background(Panel, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Stat("Height", t.heightM?.let { Units.ft(it) } ?: "—")
        HomeStat(t)
        Stat("Speed", if (t.connected) Units.mph(t.horizontalSpeedMs) else "—")
        // round tiny values to zero so it never shows "-0.0"
        Stat("Climb", if (t.connected) "%.1f ft/s".format((t.verticalSpeedMs * 3.28084).let { if (kotlin.math.abs(it) < 0.05) 0.0 else it }) else "—")
        Stat("Heading", t.aircraftYawDeg?.let { "%.0f°".format(com.dronesurvey.core.Geo.norm360(it)) } ?: "—")
    }
}

/** Distance home, with an arrow pointing the way home relative to the drone's nose (up = straight ahead). */
@Composable private fun HomeStat(t: Telemetry) {
    val d = t.distanceFromHomeM
    val p = t.position; val h = t.home; val yaw = t.aircraftYawDeg
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("To home", color = Color.LightGray, fontSize = 10.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (d != null && d > 3.0 && p != null && h != null && yaw != null) {
                Text("↑", color = Color(0xFF81C784), fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.rotate(Geo.norm180(Geo.bearingDeg(p, h) - yaw).toFloat()).padding(end = 2.dp))
            }
            Text(d?.let { Units.distance(it) } ?: "—", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Color.LightGray, fontSize = 10.sp)
        Text(value, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ShutterButton(color: Color, enabled: Boolean, label: String? = null, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).clip(RoundedCornerShape(28.dp)).border(3.dp, Color.White, RoundedCornerShape(28.dp))
        .background(if (enabled) color.copy(alpha = 0.85f) else Color.DarkGray).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        if (label != null) Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.width(54.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
