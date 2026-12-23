package com.dronesurvey.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.data.KmlFile
import com.dronesurvey.app.data.MapSettings
import com.dronesurvey.core.ActionCheck
import com.dronesurvey.core.MapLayers
import kotlinx.coroutines.launch

val Amber = Color(0xFFFFB300)
val Danger = Color(0xFFD32F2F)
val Panel = Color(0xE6151A17)

/**
 * The confirm screen for every flight command. The button must be held for a moment, so a stray tap in a pocket or a bump
 * mid-flight can't send anything.
 */
@Composable
fun HoldToConfirmDialog(check: ActionCheck, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // The hold bar sits in the button row, which always stays on screen; the explanation above it scrolls on short screens.
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(check.action.label, fontWeight = FontWeight.Bold) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(check.confirmText) } },
        confirmButton = {
            Box(
                Modifier.width(230.dp).height(52.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF37474F))
                    .pointerInput(check.action) {
                        detectTapGestures(onPress = {
                            val job = scope.launch {
                                progress.animateTo(1f, tween(1000, easing = LinearEasing))
                                onConfirm()
                            }
                            tryAwaitRelease()
                            if (progress.value < 1f) { job.cancel(); scope.launch { progress.snapTo(0f) } }
                        })
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress.value).background(Amber))
                Text("Hold to ${check.action.label.lowercase()}", Modifier.align(Alignment.Center), color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
fun MenuDialog(
    demo: Boolean, arOn: Boolean, simulatorActive: Boolean, connected: Boolean, freeRemote: Boolean,
    onLayers: () -> Unit, onKml: () -> Unit, onToggleAr: () -> Unit, onToggleDemo: () -> Unit, onToggleFreeRemote: () -> Unit,
    onSimulator: () -> Unit, onSafety: () -> Unit, onAbout: () -> Unit, onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("Menu") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                MenuRow("Map layers (lidar, topo, satellite)", onLayers)
                MenuRow("KML / KMZ files", onKml)
                ToggleRow("AR pins on the video", arOn, onToggleAr)
                ToggleRow("Demo mode (pretend drone, sends nothing)", demo, onToggleDemo)
                ToggleRow("Free the remote for DJI Fly when I switch away", freeRemote, onToggleFreeRemote)
                if (connected && !demo) MenuRow(if (simulatorActive) "Stop DJI simulator" else "DJI simulator (bench test, props off)", onSimulator)
                MenuRow("Safety notes", onSafety)
                MenuRow("About and DJI app key", onAbout)
            }
        },
    )
}

@Composable private fun MenuRow(text: String, onClick: () -> Unit) {
    Text(text, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp), fontSize = 16.sp)
    HorizontalDivider()
}

@Composable private fun ToggleRow(text: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), fontSize = 16.sp); Switch(checked = on, onCheckedChange = { onClick() })
    }
    HorizontalDivider()
}

@Composable
fun LayersDialog(s: MapSettings, onChange: (MapSettings) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
        title = { Text("Map layers") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Background", fontWeight = FontWeight.Bold)
                for (b in MapLayers.bases) Row(Modifier.fillMaxWidth().clickable { onChange(s.copy(baseId = b.id)) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = s.baseId == b.id, onClick = { onChange(s.copy(baseId = b.id)) }); Text(b.label)
                }
                Spacer(Modifier.height(10.dp))
                Text("Lidar (USGS 3DEP, US only, needs signal)", fontWeight = FontWeight.Bold)
                Text("1 m lidar shows once you zoom in close; further out it's the 10 m model.", fontSize = 12.sp, color = Color.Gray)
                for (l in MapLayers.lidar) {
                    val on = s.lidarOn.containsKey(l.id)
                    Row(Modifier.fillMaxWidth().clickable {
                        onChange(s.copy(lidarOn = if (on) s.lidarOn - l.id else s.lidarOn + (l.id to l.defaultOpacity)))
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = on, onCheckedChange = { onChange(s.copy(lidarOn = if (on) s.lidarOn - l.id else s.lidarOn + (l.id to l.defaultOpacity))) })
                        Text(l.label)
                    }
                    if (on) Slider(value = s.lidarOn[l.id] ?: l.defaultOpacity, onValueChange = { v -> onChange(s.copy(lidarOn = s.lidarOn + (l.id to v))) },
                        valueRange = 0.1f..1f, modifier = Modifier.padding(start = 48.dp, end = 8.dp))
                }
                Spacer(Modifier.height(10.dp))
                Text("On the map", fontWeight = FontWeight.Bold)
                CheckRow("Camera footprint (what the camera sees)", s.showFootprint) { onChange(s.copy(showFootprint = it)) }
                CheckRow("Flight track", s.showTrack) { onChange(s.copy(showTrack = it)) }
                CheckRow("KML / KMZ shapes and pins", s.showKml) { onChange(s.copy(showKml = it)) }
                CheckRow("Keep the drone in the middle", s.follow) { onChange(s.copy(follow = it)) }
            }
        },
    )
}

@Composable private fun CheckRow(text: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { set(!on) }, verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = on, onCheckedChange = set); Text(text) }
}

@Composable
fun KmlDialog(files: List<KmlFile>, message: String?, onImport: () -> Unit, onVisible: (String, Boolean) -> Unit, onRemove: (String) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose, confirmButton = { TextButton(onClick = onImport) { Text("Add a KML or KMZ") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Done") } },
        title = { Text("KML / KMZ files") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                message?.let { Text(it, color = Amber); Spacer(Modifier.height(8.dp)) }
                if (files.isEmpty()) Text("No files yet. Points become AR pins on the video and pins on the map; lines and shapes show on the map. " +
                    "Google Earth, Google My Maps and CalTopo exports all work.")
                for (f in files) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = f.visible, onCheckedChange = { onVisible(f.id, it) })
                        Column(Modifier.weight(1f)) {
                            Text(f.name, fontWeight = FontWeight.Bold)
                            Text("${f.doc.placemarks.size} places, ${f.doc.pointCount} pins", fontSize = 12.sp, color = Color.Gray)
                        }
                        TextButton(onClick = { onRemove(f.id) }) { Text("Remove") }
                    }
                    HorizontalDivider()
                }
            }
        },
    )
}

@Composable
fun SafetyDialog(firstTime: Boolean, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (!firstTime) onOk() },
        confirmButton = { TextButton(onClick = onOk) { Text(if (firstTime) "I understand" else "Close") } },
        title = { Text("Before you fly") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (line in SAFETY_NOTES) { Text("• $line"); Spacer(Modifier.height(6.dp)) }
            }
        },
    )
}

val SAFETY_NOTES = listOf(
    "This is a new, untested app. Fly the first flights low, slow and close, with the DJI Fly app installed as a backup.",
    "You fly with the remote's sticks, as usual. The app only adds takeoff, landing and return home, each behind a hold-to-confirm.",
    "Return home and the remote's pause button always work. If anything looks wrong in this app, pause with the remote and fly back with the sticks.",
    "DJI's fly-zone limits (geofencing) stay on. This app never turns them off or unlocks zones.",
    "Keep the drone where you can see it, under 400 ft, and away from people and airports. In the US, recreational flights need the TRUST certificate and FAA rules apply.",
    "The camera footprint and AR pins are calculated from GPS, compass and gimbal angle. They can be off by several metres or degrees; never use them to fly near obstacles.",
    "Lidar layers come from USGS over the internet and only cover the US.",
)

@Composable
fun AboutDialog(status: String, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("About DroneSurvey") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Build ${BuildConfig.VERSION_CODE} (version ${BuildConfig.VERSION_NAME})")
                Text("For DJI Mini 2 and Mavic Air 2, using DJI Mobile SDK 4.18.")
                Spacer(Modifier.height(8.dp))
                Text("DJI app key: " + if (BuildConfig.DJI_KEY_SET) "included in this build" else "MISSING. The app can't connect to the drone until a key is added (see the repo's docs/DJI_APP_KEY.md).",
                    color = if (BuildConfig.DJI_KEY_SET) Color.Unspecified else Danger)
                Text("Package name for DJI: ${BuildConfig.APPLICATION_ID}")
                Spacer(Modifier.height(8.dp))
                Text("Status: $status")
                Spacer(Modifier.height(8.dp))
                Text("Map data: OpenStreetMap contributors, USGS The National Map, USGS 3DEP lidar (public domain), OpenTopoMap.", fontSize = 12.sp, color = Color.Gray)
            }
        },
    )
}

@Composable
fun SmallButton(text: String, modifier: Modifier = Modifier, color: Color = Color(0xCC263238), enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(if (enabled) color else Color(0x66263238)).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) Color.White else Color.Gray, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, softWrap = false) }
}

@Composable
fun Placeholder(text: String) {
    Box(Modifier.fillMaxSize().background(Color(0xFF101412)), contentAlignment = Alignment.Center) {
        Text(text, color = Color.LightGray, modifier = Modifier.padding(32.dp).width(420.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

