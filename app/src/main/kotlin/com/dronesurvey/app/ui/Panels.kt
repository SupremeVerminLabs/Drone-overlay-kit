package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.data.KmlFile
import com.dronesurvey.app.data.MapSettings
import com.dronesurvey.core.GroundHeight
import com.dronesurvey.core.Units
import androidx.compose.foundation.layout.Spacer
import com.dronesurvey.core.ActionCheck
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.MapLayers
import com.dronesurvey.core.Severity

/** What a flight command's confirm panel shows after the hold: ready, waiting for the drone, or the drone's refusal. */
sealed interface CommandState {
    data object Ready : CommandState
    data object Sending : CommandState
    data class Failed(val error: String) : CommandState
}

/**
 * The confirm panel for every flight command (pack 01 frames 14, 15, 25; pack 02 hold rules). It opens over the centre of
 * the screen; the rails and the numbers stay visible around it. The hold bar is in the footer, which never scrolls.
 * [live] is the action checked again against the current telemetry: if it stops being allowed, the bar turns off and says why.
 */
@Composable
fun HoldPanel(
    check: ActionCheck, live: ActionCheck, gate: HoldGate, eligibilityKey: Any, state: CommandState, demo: Boolean,
    modifier: Modifier, onFire: () -> Unit, onCancel: () -> Unit,
) {
    val p = LocalPalette.current
    val verb = check.action.label.lowercase()
    CenterPanel(check.action.label + "?", onClose = onCancel, modifier = modifier, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            HoldBar(
                if (state is CommandState.Sending) "Sending…" else "Hold to $verb · 1 s", gate, eligibilityKey,
                Modifier.weight(1f).widthIn(max = 309.dp), enabled = live.allowed && state !is CommandState.Sending, onFire = onFire,
            )
            Box(
                Modifier.width(110.dp).height(50.dp).clip(RoundedCornerShape(8.dp)).background(p.raised).border(1.5.dp, p.border, RoundedCornerShape(8.dp))
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) { Text("Cancel", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        }
    }) {
        Text(check.confirmText, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        if (demo) { Gap(6.dp); Text("Demo mode: this goes to the pretend drone only.", color = p.demo, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        Gap(8.dp)
        when {
            state is CommandState.Failed -> Text("The drone said no: ${state.error}\nNothing was retried. Check the drone, then hold again if you still want this.",
                color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            state is CommandState.Sending -> Text("Sent. Waiting for the drone to answer…", color = p.secondary, fontSize = 13.sp)
            !live.allowed -> Text(live.reason ?: "Not available right now.", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            else -> Text("Release early to cancel the hold.", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Menu (pack 01 frame 16): a 2 x 3 grid, then the less used switches underneath. */
@Composable
fun MenuPanel(
    modifier: Modifier, demo: Boolean, arOn: Boolean, simulatorActive: Boolean, connected: Boolean, freeRemote: Boolean, brightSun: Boolean,
    offlineStatus: String? = null,
    onLayers: () -> Unit, onKml: () -> Unit, onToggleAr: () -> Unit, onToggleDemo: () -> Unit, onToggleFreeRemote: () -> Unit, onToggleSun: () -> Unit,
    onSimulator: () -> Unit, onSafety: () -> Unit, onAbout: () -> Unit, onClose: () -> Unit, onOffline: () -> Unit = {}, onFlyZones: () -> Unit = {}, zoneNote: String? = null,
    onSurvey: () -> Unit = {}, surveyCount: Int = 0, onSurveyLogging: () -> Unit = {}, surveyLoggingNote: String? = null, onArLayers: () -> Unit = {},
    onMission: () -> Unit = {}, missionNote: String? = null, onNewMission: () -> Unit = {}, onSticks: () -> Unit = {}, sticksOn: Boolean = false,
) {
    CenterPanel("Menu", onClose, modifier) {
        GridRow({ PanelRow(DsIcons.Layers, "Map layers", modifier = it, onClick = onLayers) }, { PanelRow(DsIcons.File, "KML / KMZ files", modifier = it, onClick = onKml) })
        Gap(6.dp)
        GridRow({ PanelRow(DsIcons.Pin, "AR pins on video", modifier = it, checked = arOn, onClick = onToggleAr) },
            { PanelRow(DsIcons.Video, "Demo mode", modifier = it, checked = demo, onClick = onToggleDemo) })
        Gap(6.dp)
        // airports and DJI zone lines over the video, each with its own switch (pack 06 frame 08)
        PanelRow(DsIcons.Airport, "Camera overlays", "Airports and DJI fly zones on the video", modifier = Modifier.testTag("menu-ar-layers"), onClick = onArLayers)
        Gap(6.dp)
        // missions from the Windows planner (.dsmission) or made here; reviewing flies nothing, legs fly only through automated sticks
        GridRow({ PanelRow(DsIcons.File, "Open mission", missionNote ?: "A .dsmission file from the planner", modifier = it.testTag("menu-mission"), onClick = onMission) },
            { PanelRow(DsIcons.Pin, "New mission", "Make one here: four modes", modifier = it.testTag("menu-new-mission"), onClick = onNewMission) })
        Gap(6.dp)
        PanelRow(DsIcons.Drone, "Automated sticks", if (sticksOn) "On · every move waits for your start" else "Off · arm, then start each move yourself",
            modifier = Modifier.testTag("menu-sticks"), onClick = onSticks)
        Gap(6.dp)
        GridRow({ PanelRow(DsIcons.Warn, "Safety notes", modifier = it, onClick = onSafety) }, { PanelRow(DsIcons.Info, "About", modifier = it, onClick = onAbout) })
        Gap(6.dp)
        // what is already saved (or downloading) sits right next to Going offline
        PanelRow(DsIcons.Down, "Going offline", offlineStatus ?: "Save lidar, maps and ground heights for an area before you lose signal", onClick = onOffline)
        Gap(6.dp)
        PanelRow(DsIcons.Warn, "Fly zones", zoneNote ?: "DJI's zones nearby, warnings, and unlocks with your DJI account", modifier = androidx.compose.ui.Modifier.testTag("menu-flyzones"), onClick = onFlyZones)
        Gap(6.dp)
        GridRow({ PanelRow(DsIcons.Camera, "Survey records", if (surveyCount == 0) "Where each photo and video was taken" else "$surveyCount logged · export",
            modifier = it.testTag("menu-survey"), onClick = onSurvey) },
            { PanelRow(DsIcons.File, "Survey logging", surveyLoggingNote, modifier = it.testTag("menu-survey-logging"), onClick = onSurveyLogging) })
        Gap(10.dp)
        PanelRow(DsIcons.Switch, "Free the remote for DJI Fly", "Let go of the remote when I switch to DJI Fly; take it back when I return",
            checked = freeRemote, onClick = onToggleFreeRemote)
        Gap(6.dp)
        PanelRow(DsIcons.Center, "Bright-sun colours", "Black panels and white text, easier to read in full sun", checked = brightSun, onClick = onToggleSun)
        if (connected && !demo) {
            Gap(6.dp)
            PanelRow(DsIcons.Drone, if (simulatorActive) "Stop DJI simulator" else "DJI simulator", "Bench test with the props off", onClick = onSimulator)
        }
    }
}

@Composable private fun GridRow(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { a(Modifier.weight(1f)); b(Modifier.weight(1f)) }
}

/**
 * Map layers (pack 01 frames 17 to 19, pack 06 frames 08 and 34): Background, Lidar and Map options tabs, using the app's
 * real layers. Tabs and rows are glove-sized (48 dp and up): a whole row switches its layer, and each lidar layer's opacity
 * has a full-width track, step buttons and its value. [offlineStatus] says what is saved for offline, next to Going offline.
 */
@Composable
fun LayersPanel(
    modifier: Modifier, s: MapSettings, onChange: (MapSettings) -> Unit,
    offlineStatus: String? = null, onOffline: (() -> Unit)? = null, onViewZones: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val p = LocalPalette.current
    var tab by remember { mutableStateOf(if (s.lidarOn.isEmpty()) 0 else 1) }
    CenterPanel("Map layers", onClose, modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Background", "Lidar", "Map options").forEachIndexed { i, label ->
                val on = tab == i
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.6f))
                        .selectable(selected = on, role = Role.Tab) { tab = i }.padding(horizontal = 4.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = if (on) p.onLight else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
            }
        }
        Gap(10.dp)
        when (tab) {
            0 -> for (b in MapLayers.bases) {
                PanelRow(null, b.label, checked = s.baseId == b.id) { onChange(s.copy(baseId = b.id)) }
                Gap(6.dp)
            }
            1 -> {
                Caption("USGS 3DEP · US only · needs signal")
                Text("1 m lidar shows once you zoom in close; further out it's the 10 m model.", color = p.secondary, fontSize = 11.sp)
                Gap(6.dp)
                // lidar needs signal, so what is saved for offline sits right here
                if (onOffline != null) { PanelRow(DsIcons.Down, "Going offline", offlineStatus, modifier = Modifier.testTag("layers-offline"), onClick = onOffline); Gap(6.dp) }
                for (l in MapLayers.lidar) {
                    val on = s.lidarOn.containsKey(l.id)
                    val op = s.lidarOn[l.id] ?: l.defaultOpacity
                    fun setOp(v: Float) = onChange(s.copy(lidarOn = s.lidarOn + (l.id to (Math.round(v.coerceIn(0.1f, 1f) * 100) / 100f))))
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f))) {
                        // the whole row is the switch
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .toggleable(on, role = Role.Switch) { onChange(s.copy(lidarOn = if (on) s.lidarOn - l.id else s.lidarOn + (l.id to l.defaultOpacity))) }
                            .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(l.label, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 2)
                            DsSwitch(on, onChange = null)
                        }
                        // opacity: step buttons either side of a full-width track, and the value
                        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SquareButton(DsIcons.Minus, null, enabled = on && op > 0.1f + 1e-3f, description = "Less opacity for ${l.label}") { setOp(op - 0.1f) }
                            Slider(op, { v -> setOp(v) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = on, valueRange = 0.1f..1f,
                                colors = SliderDefaults.colors(thumbColor = p.text, activeTrackColor = p.accent, inactiveTrackColor = p.base))
                            SquareButton(DsIcons.Plus, null, enabled = on && op < 1f - 1e-3f, description = "More opacity for ${l.label}") { setOp(op + 0.1f) }
                            Text("${Math.round(op * 100)}%", color = if (on) p.text else p.disabledText, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.widthIn(min = 44.dp), textAlign = TextAlign.End, maxLines = 1, softWrap = false)
                        }
                    }
                    Gap(6.dp)
                }
            }
            else -> {
                PanelRow(null, "Camera footprint", "What the camera sees, on the ground, and which way it faces", checked = s.showFootprint) { onChange(s.copy(showFootprint = !s.showFootprint)) }
                Gap(6.dp)
                // a deck or rooftop launch: GPS height is too rough to tell a few metres, so the pilot sets it
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Take-off spot above ground: " + Units.ft(s.takeoffAboveGroundM), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("For a deck or rooftop. Set before take-off; the footprint uses it with the ground height under the drone.", color = p.secondary, fontSize = 11.sp)
                    }
                    SquareButton(DsIcons.Down, null, description = "Lower the take-off height", enabled = s.takeoffAboveGroundM > 0.0) {
                        onChange(s.copy(takeoffAboveGroundM = GroundHeight.step(s.takeoffAboveGroundM, -1))) }
                    Spacer(Modifier.width(6.dp))
                    SquareButton(DsIcons.Up, null, description = "Raise the take-off height", enabled = s.takeoffAboveGroundM < GroundHeight.MAX_TAKEOFF_AGL_M) {
                        onChange(s.copy(takeoffAboveGroundM = GroundHeight.step(s.takeoffAboveGroundM, +1))) }
                }
                Gap(6.dp)
                PanelRow(null, "Flight track", checked = s.showTrack) { onChange(s.copy(showTrack = !s.showTrack)) }
                Gap(6.dp)
                PanelRow(null, "KML / KMZ shapes and pins", checked = s.showKml) { onChange(s.copy(showKml = !s.showKml)) }
                Gap(6.dp)
                PanelRow(null, "DJI fly zones", "Restricted, authorization, warning and height-limit zones", checked = s.showZones,
                    modifier = Modifier.testTag("layers-zones")) { onChange(s.copy(showZones = !s.showZones)) }
                // only the drawing is off: DJI's warnings and the drone's own limits carry on (pack 06 frame 38)
                if (!s.showZones) {
                    Gap(4.dp)
                    Text("Zone drawing on the map is off. DJI alerts and flight limits remain in effect.", color = p.caution, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.testTag("layers-zones-hidden"))
                    if (onViewZones != null) { Gap(4.dp); PanelRow(DsIcons.Warn, "View DJI zones", "The list of zones nearby and DJI's messages", onClick = onViewZones) }
                }
                Gap(6.dp)
                PanelRow(null, "Keep the drone in the middle", checked = s.follow) { onChange(s.copy(follow = !s.follow)) }
            }
        }
    }
}

/** KML / KMZ files (pack 01 frame 20). */
@Composable
fun KmlPanel(
    modifier: Modifier, files: List<KmlFile>, message: String?, onImport: () -> Unit, onVisible: (String, Boolean) -> Unit, onRemove: (String) -> Unit,
    onClose: () -> Unit, spotCount: Int = 0, canMarkDrone: Boolean = false, canMarkCentre: Boolean = false,
    onMarkDrone: () -> Unit = {}, onMarkCentre: () -> Unit = {}, onExportSpots: () -> Unit = {},
    canMarkPhone: Boolean = false, onMarkPhone: () -> Unit = {},
) {
    val p = LocalPalette.current
    CenterPanel("KML / KMZ files", onClose, modifier, footer = {
        DsButton("Add a KML or KMZ", DsIcons.Plus, Modifier.fillMaxWidth(), style = BtnStyle.ACCENT, width = null, onClick = onImport)
    }) {
        message?.let { Text(it, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(8.dp) }
        // My spots: mark where the drone is, or where the middle of the picture meets the ground, for later or for DJI Fly
        Caption("My spots")
        Gap(4.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelRow(DsIcons.Drone, "Mark drone", if (canMarkDrone) null else "No drone position", modifier = Modifier.weight(1f), enabled = canMarkDrone, onClick = onMarkDrone)
            PanelRow(DsIcons.Center, "Mark camera centre", if (canMarkCentre) null else "Camera not on the ground", modifier = Modifier.weight(1f), enabled = canMarkCentre, onClick = onMarkCentre)
        }
        Gap(6.dp)
        // works with no drone: the phone's own GPS, or a long press on the full-screen map
        PanelRow(DsIcons.Pin, "Mark where I'm standing", if (canMarkPhone) "Uses the phone's GPS; a long press on the big map drops a pin too" else "Waiting for the phone's GPS",
            enabled = canMarkPhone, onClick = onMarkPhone)
        if (spotCount > 0) {
            Gap(6.dp)
            PanelRow(DsIcons.File, "Save My spots as a KML file", "$spotCount spot${if (spotCount == 1) "" else "s"}", onClick = onExportSpots)
        }
        Gap(10.dp)
        Caption("Files")
        Gap(4.dp)
        if (files.isEmpty()) Text("No files yet. Points become AR pins on the video and pins on the map; lines and shapes show on the map. " +
            "Google Earth, Google My Maps and CalTopo exports all work.", color = p.secondary, fontSize = 13.sp)
        for (f in files) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DsSwitch(f.visible) { onVisible(f.id, it) }
                Column(Modifier.weight(1f)) {
                    Text(f.name, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text("${f.doc.placemarks.size} places, ${f.doc.pointCount} pins", color = p.secondary, fontSize = 11.sp)
                }
                Text("Remove", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onRemove(f.id) }.padding(10.dp))
            }
            Gap(6.dp)
        }
    }
}

/** Safety notes (pack 01 frame 21). The first time, the only way out is "I understand". */
@Composable
fun SafetyPanel(modifier: Modifier, firstTime: Boolean, onOk: () -> Unit) {
    val p = LocalPalette.current
    CenterPanel("Before you fly", if (firstTime) null else onOk, modifier, footer = if (firstTime) ({
        DsButton("I understand", DsIcons.Check, Modifier.fillMaxWidth(), style = BtnStyle.ACCENT, width = null, onClick = onOk)
    }) else null) {
        for (line in SAFETY_NOTES) {
            Row(Modifier.padding(vertical = 3.dp)) {
                Box(Modifier.padding(top = 7.dp, end = 8.dp).size(6.dp).clip(RoundedCornerShape(3.dp)).background(p.accent))
                Text(line, color = p.text, fontSize = 13.sp)
            }
        }
    }
}

val SAFETY_NOTES = listOf(
    "This is a new, untested app. Fly the first flights low, slow and close, with the DJI Fly app installed as a backup.",
    "You fly with the remote's sticks, as usual. The app only adds takeoff, landing and return home, each behind a hold-to-confirm.",
    "Return home and the remote's pause button always work. If anything looks wrong in this app, pause with the remote and fly back with the sticks.",
    "DJI's fly-zone limits (geofencing) stay on and the app shows DJI's zones and warnings. It unlocks a zone only when you ask, signed in to your own DJI account, for zones DJI lets pilots unlock.",
    "Keep the drone where you can see it, under 400 ft, and away from people and airports. In the US, recreational flights need the TRUST certificate and FAA rules apply.",
    "The camera footprint and AR pins are calculated from GPS, compass and gimbal angle. They can be off by several metres or degrees; never use them to fly near obstacles.",
    "Lidar layers come from USGS over the internet and only cover the US.",
)

/** About (pack 01 frame 22). */
@Composable
fun AboutPanel(
    modifier: Modifier, status: String, onClose: () -> Unit,
    update: com.dronesurvey.app.update.Updater.State = com.dronesurvey.app.update.Updater.State.Idle, flying: Boolean = false,
    onUpdate: () -> Unit = {},
) {
    val p = LocalPalette.current
    CenterPanel("About DroneSurvey", onClose, modifier) {
        UpdateRow(update, flying, onUpdate)
        Gap()
        Text("Build ${BuildConfig.VERSION_CODE} (version ${BuildConfig.VERSION_NAME})", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("For DJI Mini 2 and Mavic Air 2, using DJI Mobile SDK 4.18.", color = p.secondary, fontSize = 13.sp)
        Gap()
        Text("DJI app key: " + if (BuildConfig.DJI_KEY_SET) "included in this build" else "MISSING. The app can't connect to the drone until a key is added (see the repo's docs/DJI_APP_KEY.md).",
            color = if (BuildConfig.DJI_KEY_SET) p.text else p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("Package name for DJI: ${BuildConfig.APPLICATION_ID}", color = p.secondary, fontSize = 13.sp)
        Gap()
        Text("Status: $status", color = p.secondary, fontSize = 13.sp)
        Gap()
        Text("Map data: OpenStreetMap contributors, USGS The National Map, USGS 3DEP lidar (public domain), OpenTopoMap.", color = p.secondary, fontSize = 11.sp)
    }
}

/** No drone yet (pack 01 frame 23). */
@Composable
fun Placeholder(text: String) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().background(p.base), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp).widthIn(max = 440.dp)) {
            Icon(DsIcons.Link, null, Modifier.size(36.dp), tint = p.secondary)
            Gap(10.dp)
            Text(text, color = p.secondary, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
    }
}

/** Banner colours by severity (pack 01 frame 11). */
fun severityColor(p: Palette, s: Severity): Color = when (s) {
    Severity.DANGER -> p.danger
    Severity.CAUTION -> p.caution
    Severity.INFO -> p.info
}

/** The update row in About: one button whose words follow the updater's state. Installing waits until the drone is down. */
@Composable
private fun UpdateRow(u: com.dronesurvey.app.update.Updater.State, flying: Boolean, onUpdate: () -> Unit) {
    val p = LocalPalette.current
    val (label, sub, enabled) = when (u) {
        is com.dronesurvey.app.update.Updater.State.Idle -> Triple("Check for updates", null, true)
        is com.dronesurvey.app.update.Updater.State.Checking -> Triple("Checking…", null, false)
        is com.dronesurvey.app.update.Updater.State.UpToDate -> Triple("Up to date", "Latest published build is ${u.latest}. Tap to check again.", true)
        is com.dronesurvey.app.update.Updater.State.Available -> Triple("Download build ${u.build}", "About 75 MB. Checked against its SHA-256 before install.", !flying)
        is com.dronesurvey.app.update.Updater.State.Downloading -> Triple("Downloading build ${u.build}… ${u.percent}%", null, false)
        is com.dronesurvey.app.update.Updater.State.Ready -> Triple("Install build ${u.build}", if (flying) "Land first: installing restarts the app." else "Android will ask you to confirm.", !flying)
        is com.dronesurvey.app.update.Updater.State.Failed -> Triple("Check for updates", u.message, true)
    }
    PanelRow(DsIcons.Down, label, sub, enabled = enabled, onClick = onUpdate)
}
