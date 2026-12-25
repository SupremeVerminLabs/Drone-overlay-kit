package com.dronesurvey.app.fork

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.DsSwitch
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.SightState
import com.dronesurvey.core.Units
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------- shared pieces (pack 03 components) ----------------

/** One cell of a two-column tool grid (pack 03 toolCell 216 x 52, pack 04 frame 01): icon, label, and a switch or a chevron. The label wraps with large fonts. */
@Composable
fun ToolCell(icon: ImageVector, label: String, modifier: Modifier = Modifier, checked: Boolean? = null, enabled: Boolean = true,
             /** Pack 04 frame 01 tints the icon with the accent; null keeps the text colour. */
             iconTint: Color? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (!enabled) p.disabledText else iconTint ?: p.text)
        Text(label, color = if (enabled) p.text else p.disabledText, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (checked != null) DsSwitch(checked, enabled) { onClick() } else Icon(DsIcons.Right, null, Modifier.size(18.dp), tint = p.secondary)
    }
}

@Composable
private fun Pair2(a: @Composable (Modifier) -> Unit, b: (@Composable (Modifier) -> Unit)?) {
    // both cells take the taller one's height when a label wraps (large fonts)
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        a(Modifier.weight(1f).fillMaxHeight()); if (b != null) b(Modifier.weight(1f).fillMaxHeight()) else Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun ActionButton(label: String, modifier: Modifier = Modifier, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    // at least 48 dp tall; a long label (large fonts) wraps to a second line instead of being cut off
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (danger) p.danger else p.raised).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (enabled) p.text else p.disabledText, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

// ---------------- A: Tools ----------------

/**
 * Tools (pack 03 frames A02 / A03, pack 04 frame 01): the fork's tools as a two-column grid of row cards.
 * The six cards of frame 01 come first; every other fork tool follows under "More tools" (the panel scrolls).
 * Voice and Flight logs open their own panels.
 */
@Composable
fun ToolsPanel(modifier: Modifier, p: ForkPrefs, onChange: (ForkPrefs) -> Unit, onLogs: () -> Unit, onVoice: () -> Unit, onClose: () -> Unit,
    onMark: () -> Unit = {}, onMeasure: () -> Unit = {}, onChecklist: () -> Unit = {},
    /** Automated sticks (opens its own panel); null hides the cell. */
    onSticks: (() -> Unit)? = null, sticksOn: Boolean = false,
    onScan: () -> Unit = {}, onModels: () -> Unit = {}, scanning: Boolean = false,
    /** Pack 03 I: open the terrain-to-home sketch. */
    onReturn: () -> Unit = {},
    /** Pack 03 Q: open the repeater estimates. */
    onRepeater: () -> Unit = {},
    /** Pack 03 O/P: open the mesh nodes panel. */
    onMesh: () -> Unit = {},
    /** Planner missions (.dsmission): open the mission panel; [missionOpen] marks one as open. */
    onMission: () -> Unit = {}, missionOpen: Boolean = false,
    /** Field missions: make a mission on the phone in the planner's four modes. */
    onNewMission: () -> Unit = {}) {
    val pal = LocalPalette.current
    val a = pal.accent
    CenterPanel("Tools", onClose, modifier.testTag("tools-panel"), tag = "FEATURE FORK") {
        // pack 04 frame 01
        Pair2({ ToolCell(ForkIcons.Scan, if (scanning) "Scan an area · running" else "Scan an area", it.testTag("tool-scan"), iconTint = a, onClick = onScan) },
            { ToolCell(ForkIcons.Model3d, "3D results", it.testTag("tool-models"), iconTint = a, onClick = onModels) })
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.site("portal"), "Site marks", it.testTag("tool-marks"), iconTint = a, onClick = onMark) },
            { ToolCell(ForkIcons.Measure, "Measure on map", it.testTag("tool-measure"), iconTint = a, onClick = onMeasure) })
        Gap(6.dp)
        Pair2({ ToolCell(DsIcons.Check, "Daily checklist", it.testTag("tool-checklist-daily"), p.checklist, iconTint = a) { onChange(p.copy(checklist = !p.checklist)) } },
            { ToolCell(DsIcons.Check, "Open checklist", it.testTag("tool-checklist"), iconTint = a, onClick = onChecklist) })
        Gap(12.dp)
        Text("MORE TOOLS", color = pal.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.Log, "Flight logs", it, onClick = onLogs) }, { ToolCell(ForkIcons.Voice, "Voice call-outs", it, onClick = onVoice) })
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.Coverage, "Photo coverage", it, p.coverage) { onChange(p.copy(coverage = !p.coverage)) } },
            { ToolCell(ForkIcons.Grid, "Framing grid", it, p.grid) { onChange(p.copy(grid = !p.grid)) } })
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.Pilot, "Pilot marker", it, p.pilotMarker) { onChange(p.copy(pilotMarker = !p.pilotMarker)) } },
            { ToolCell(ForkIcons.Agl, "Above ground", it, p.aboveGround) { onChange(p.copy(aboveGround = !p.aboveGround)) } })
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.Los, "Sight to me", it, p.lineOfSight) { onChange(p.copy(lineOfSight = !p.lineOfSight)) } },
            { ToolCell(DsIcons.Time, "Save flights", it, p.logging) { onChange(p.copy(logging = !p.logging)) } })
        Gap(6.dp)
        // later frame N: sun times banner and the sun's direction on the map
        if (onSticks != null) Pair2({ ToolCell(ForkIcons.Sun, "Sun times", it.testTag("tool-sun"), p.sun) { onChange(p.copy(sun = !p.sun)) } },
            { ToolCell(DsIcons.Drone, if (sticksOn) "Auto sticks · ON" else "Auto sticks", it.testTag("tool-sticks"), onClick = onSticks) })
        else Pair2({ ToolCell(ForkIcons.Sun, "Sun times", it.testTag("tool-sun"), p.sun) { onChange(p.copy(sun = !p.sun)) } }, null)
        Gap(6.dp)
        // later frame I: ground along the line home against the return height (read only)
        Pair2({ ToolCell(DsIcons.Home, "Return check", it.testTag("tool-return-check"), p.returnCheck) { onChange(p.copy(returnCheck = !p.returnCheck)) } },
            { ToolCell(DsIcons.Home, "Terrain to home", it.testTag("tool-return"), onClick = onReturn) })
        Gap(6.dp)
        // later frame Q: hover-repeater estimates (geometry only, nothing sent to the radio)
        Pair2({ ToolCell(ForkIcons.Los, "Repeater estimates", it.testTag("tool-repeater"), onClick = onRepeater) },
            // later frame L: overlap with the last photo, prompting the next one (never takes a photo itself)
            { ToolCell(ForkIcons.Coverage, "Overlap prompt", it.testTag("tool-overlap"), p.overlap) { onChange(p.copy(overlap = !p.overlap)) } })
        Gap(6.dp)
        // later frames O and P: nodes from the pilot's Meshtastic radio (listen only; one position on Send)
        Pair2({ ToolCell(ForkIcons.Pilot, "Mesh nodes", it.testTag("tool-mesh"), onClick = onMesh) },
            // planner missions: open a .dsmission file, review it, use it as a guided route (opening flies nothing)
            { ToolCell(ForkIcons.Boundary, if (missionOpen) "Mission · open" else "Open mission", it.testTag("tool-mission"), onClick = onMission) })
        Gap(6.dp)
        // field missions: scan an area, orbit a pin, patrol an area or a waypoint mission, tapped out on the map (flies nothing)
        Pair2({ ToolCell(ForkIcons.Boundary, "New mission", it.testTag("tool-new-mission"), onClick = onNewMission) }, null)
        Gap(10.dp)
        Text("Tap the terrain badge to inspect the ridge profile.", color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Gap(4.dp)
        Text("Voice call-outs and framing grid start off. Heights, coverage and line of sight are estimates and haven't flown yet.", color = pal.secondary, fontSize = 12.sp)
    }
}

// ---------------- G: Voice ----------------

/** Voice call-outs (pack 03 frame G01). */
@Composable
fun VoicePanel(modifier: Modifier, p: ForkPrefs, speechProblem: String?, onChange: (ForkPrefs) -> Unit, onTest: () -> Unit, onClose: () -> Unit) {
    val pal = LocalPalette.current
    val c = p.calloutPrefs
    CenterPanel("Voice call-outs", onClose, modifier.testTag("voice-panel"), tag = "MEDIA VOLUME / PHONE") {
        Pair2({ ToolCell(ForkIcons.Voice, "Call-outs", it, p.callouts) { onChange(p.copy(callouts = !p.callouts)) } },
            { ToolCell(DsIcons.Battery, "Battery · 10%", it, c.battery, enabled = p.callouts) { onChange(p.copy(calloutPrefs = c.copy(battery = !c.battery))) } })
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.Agl, "Height · 100 ft", it, c.height, enabled = p.callouts) { onChange(p.copy(calloutPrefs = c.copy(height = !c.height))) } },
            { ToolCell(DsIcons.Warn, "400 ft reached", it, c.legalHeight, enabled = p.callouts) { onChange(p.copy(calloutPrefs = c.copy(legalHeight = !c.legalHeight))) } })
        Gap(6.dp)
        Pair2({ ToolCell(DsIcons.Signal, "Weak signal", it, c.weakLink, enabled = p.callouts) { onChange(p.copy(calloutPrefs = c.copy(weakLink = !c.weakLink))) } },
            { ToolCell(DsIcons.Home, "Range · 500 ft", it, c.distance, enabled = p.callouts) { onChange(p.copy(calloutPrefs = c.copy(distance = !c.distance))) } })
        Gap(6.dp)
        Pair2({ ToolCell(DsIcons.Info, "Test voice", it, enabled = p.callouts, onClick = onTest) }, null)
        Gap(8.dp)
        if (speechProblem != null) Text(speechProblem, color = pal.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        else Text("Spoken through the phone's media volume, once per step. Starts off.", color = pal.secondary, fontSize = 12.sp)
    }
}

// ---------------- B: Flight logs ----------------

private fun dateTime(ms: Long) = SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.US).format(Date(ms))
private fun shortDateTime(ms: Long) = SimpleDateFormat("MMM d · h:mm a", Locale.US).format(Date(ms))
private fun length(sec: Int) = if (sec >= 60) String.format(Locale.US, "%dm %02ds", sec / 60, sec % 60) else "${sec}s"

/** Saved flights (pack 03 frames B01 / B02). Export and Delete open their own panels (B03, B04). */
@Composable
fun LogsPanel(modifier: Modifier, logs: List<LogSummary>, recording: Boolean, message: String?, onExport: (LogSummary) -> Unit, onDelete: (LogSummary) -> Unit, onClose: () -> Unit,
    /** Pack 03 S: play the flight back (the app refuses while a flight is live). */
    onReplay: (LogSummary) -> Unit = {}) {
    val pal = LocalPalette.current
    CenterPanel("Flight logs", onClose, modifier.testTag("logs-panel"), tag = if (recording) "● Recording this flight" else null) {
        if (message != null) { Text(message, color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(8.dp) }
        if (logs.isEmpty()) {
            Gap(12.dp)
            Text("No saved flights yet", color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Gap(4.dp)
            Text(if (recording) "This flight shows here after landing." else "Each flight is saved from take-off to landing.",
                color = pal.secondary, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Gap(12.dp)
        }
        for (l in logs) {
            Row(Modifier.fillMaxWidth().heightIn(min = 78.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(dateTime(l.startMs) + if (l.demo) " · demo" else "", color = if (l.demo) pal.demo else pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(length(l.durationSec) + " / ${l.photos} photo" + if (l.photos == 1) "" else "s", color = pal.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(listOfNotNull(l.maxHeightM?.let { "Max height " + Units.ft(it) }, l.maxHomeDistM?.let { "Max range " + Units.distance(it) }).joinToString(" · "),
                        color = pal.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ActionButton("Replay", Modifier.width(78.dp).testTag("replay-${l.id}")) { onReplay(l) }
                ActionButton("Export", Modifier.width(78.dp)) { onExport(l) }
                ActionButton("Delete", Modifier.width(78.dp)) { onDelete(l) }
            }
            Gap(6.dp)
        }
    }
}

/** Export one flight (pack 03 frame B03): three big choices and the location warning. */
@Composable
fun ExportPanel(modifier: Modifier, log: LogSummary, message: String?, onPick: (ExportFormat) -> Unit, onClose: () -> Unit) {
    val pal = LocalPalette.current
    CenterPanel("Export flight", onClose, modifier.testTag("export-panel"), tag = shortDateTime(log.startMs).uppercase().replace(" · ", " / ")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((f, icon, sub) in listOf(Triple(ExportFormat.GPX, DsIcons.Pin, "Track"), Triple(ExportFormat.KML, DsIcons.Layers, "Track + patches"), Triple(ExportFormat.CSV, DsIcons.File, "Telemetry"))) {
                Column(Modifier.weight(1f).height(96.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f)).border(1.dp, pal.border, RoundedCornerShape(8.dp))
                    .clickable { onPick(f) }.semantics { contentDescription = "Export as ${f.name}" }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(icon, null, Modifier.size(24.dp), tint = pal.accent)
                    Gap(4.dp)
                    Text(f.name, color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(sub, color = pal.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Gap(12.dp)
        Text(message ?: "Exports include precise location data.", color = if (message != null) pal.accent else pal.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    }
}

/** Delete confirmation (pack 03 frame B04). Back or Cancel leaves the log as it is. */
@Composable
fun DeletePanel(modifier: Modifier, log: LogSummary, onDelete: () -> Unit, onCancel: () -> Unit) {
    val pal = LocalPalette.current
    CenterPanel("Delete saved flight?", onCancel, modifier.testTag("delete-panel"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Cancel", Modifier.weight(1f), onClick = onCancel)
            ActionButton("Delete log", Modifier.weight(1.4f), danger = true, onClick = onDelete)
        }
    }) {
        Text(shortDateTime(log.startMs) + " · " + length(log.durationSec), color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Gap(6.dp)
        Text("This permanently removes the saved log and its track.", color = pal.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

// ---------------- E: line of sight ----------------

private data class SightLook(val icon: ImageVector, val word: String, val color: Color)

@Composable
private fun look(s: SightState?): SightLook {
    val pal = LocalPalette.current
    return when (s) {
        SightState.CLEAR -> SightLook(DsIcons.Check, "Clear", pal.accent)
        SightState.CLOSE -> SightLook(ForkIcons.Los, "Close", pal.demo)
        SightState.BLOCKED -> SightLook(DsIcons.Warn, "Blocked", pal.caution)
        else -> SightLook(DsIcons.Info, "Unknown", pal.secondary)
    }
}

/** The badge at the top of the view (pack 03 frames E01 to E03, E14): 30 dp tall, 48 dp touch target. */
@Composable
fun SightBadge(info: TerrainInfo, onClick: () -> Unit) {
    val pal = LocalPalette.current
    val l = look(info.sight?.state)
    Box(Modifier.height(48.dp).testTag("sight-chip").clickable(onClick = onClick).semantics { contentDescription = "Line of sight: ${l.word}. Tap for the profile." },
        contentAlignment = Alignment.Center) {
        Row(Modifier.height(30.dp).clip(RoundedCornerShape(6.dp)).background(pal.base.copy(alpha = 0.92f)).border(1.5.dp, l.color, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (info.fromPilot) l.icon else DsIcons.Home, null, Modifier.size(18.dp), tint = l.color)
            Text(if (info.fromPilot) "≈ LOS · ${l.word}" else "Home → drone · ${l.word}",
                color = if (info.fromPilot) l.color else pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** Photo coverage badge (pack 03 frame C01). */
@Composable
fun CoverageBadge(count: Int) {
    val pal = LocalPalette.current
    Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.height(30.dp).clip(RoundedCornerShape(6.dp)).background(pal.base.copy(alpha = 0.92f)).border(1.5.dp, pal.accent, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(ForkIcons.Coverage, null, Modifier.size(18.dp), tint = pal.accent)
            Text("$count photo" + (if (count == 1) "" else "s") + " · estimated", color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** The side view behind the badge (pack 03 frames E10 to E12): bare-earth profile, the straight line, and the tightest spot. */
@Composable
fun SightPanel(modifier: Modifier, info: TerrainInfo, onClose: () -> Unit) {
    val pal = LocalPalette.current
    val fc = ForkColors.of(pal)
    val s = info.sight
    val l = look(s?.state)
    val density = LocalDensity.current.density
    val labelPaint = remember(density, l.color) { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = l.color.toArgb(); textSize = 13f * density; typeface = android.graphics.Typeface.DEFAULT_BOLD } }
    val endPaint = remember(density) { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC5D7E5.toInt(); textSize = 11f * density; typeface = android.graphics.Typeface.DEFAULT_BOLD } }
    CenterPanel(if (info.fromPilot) "Sight to me" else "Sight from home", onClose, modifier.testTag("sight-panel"), tag = "ESTIMATE / " + l.word.uppercase(), tagColor = l.color) {
        val ground = s?.profile.orEmpty().mapNotNull { (f, g) -> g?.let { f to it } }
        val a = info.startAltM; val b = info.endAltM
        val gap = s?.minClearanceM
        if (s != null && gap != null && ground.size >= 3 && a != null && b != null) {
            val worstF = s.worstAt ?: 0.5
            val worstG = ground.minByOrNull { kotlin.math.abs(it.first - worstF) }!!.second
            val lineAtWorst = a + worstF * (b - a)
            val lo = minOf(ground.minOf { it.second }, a, b) - 8
            val hi = maxOf(ground.maxOf { it.second }, a, b) + 8
            val spare = if (gap >= 0) "≈" + Units.ft(gap) + " spare" else "≈" + Units.ft(-gap) + " above the line"
            Canvas(Modifier.fillMaxWidth().height(111.dp).clip(RoundedCornerShape(8.dp)).background(pal.base)) {
                val pad = 18f * density
                fun x(f: Double) = (pad + f * (size.width - 2 * pad)).toFloat()
                fun y(v: Double) = (size.height - 18f * density - (v - lo) / (hi - lo) * (size.height - 30f * density)).toFloat()
                val bottom = size.height - 18f * density
                drawPath(Path().apply { moveTo(x(0.0), bottom); ground.forEach { (f, g) -> lineTo(x(f), y(g)) }; lineTo(x(1.0), bottom); close() }, fc.profile)
                drawPath(Path().apply { ground.forEachIndexed { i, (f, g) -> if (i == 0) moveTo(x(f), y(g)) else lineTo(x(f), y(g)) } }, fc.profileStroke, style = Stroke(1.5f * density))
                drawLine(Color.White, Offset(x(0.0), y(a)), Offset(x(1.0), y(b)), 2.5f * density)
                drawLine(l.color, Offset(x(worstF), y(worstG)), Offset(x(worstF), y(lineAtWorst)), 2f * density)
                drawCircle(l.color, 4.5f * density, Offset(x(worstF), y(worstG)))
                drawCircle(pal.accent, 5f * density, Offset(x(0.0), y(a))); drawCircle(pal.accent, 5f * density, Offset(x(1.0), y(b)))
                val nc = drawContext.canvas.nativeCanvas
                val tw = labelPaint.measureText(spare)
                nc.drawText(spare, (x(worstF) - tw / 2).coerceIn(pad, (size.width - pad - tw).coerceAtLeast(pad)),
                    (minOf(y(lineAtWorst), y(worstG)) - 10f * density).coerceAtLeast(14f * density), labelPaint)
                nc.drawText(if (info.fromPilot) "You" else "Home", pad, size.height - 4f * density, endPaint)
                nc.drawText("Drone", size.width - pad - endPaint.measureText("Drone"), size.height - 4f * density, endPaint)
            }
            Gap(8.dp)
        }
        Text(when (s?.state) {
            SightState.CLEAR -> "Terrain below line · trees excluded"
            SightState.CLOSE -> "Terrain close to the line · trees excluded"
            SightState.BLOCKED -> "Ridge above the line · the video may drop"
            else -> "No terrain profile yet (needs lidar heights here, and signal the first time)"
        }, color = l.color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text((if (info.fromPilot) "Phone to aircraft" else "Home to aircraft · phone GPS missing") + (info.lengthM?.let { " / " + Units.distance(it) } ?: "") + " / terrain only",
            color = pal.secondary, fontSize = 12.sp)
    }
}

// ---------------- H: framing grid ----------------

/** Thirds and a horizon with a gap for the centre cross (pack 03 grid tokens), dark halo under light lines. Draws under the pins. */
@Composable
fun GridOverlay(modifier: Modifier) {
    val density = LocalDensity.current.density
    Canvas(modifier.testTag("framing-grid")) {
        val w = size.width; val h = size.height
        val dark = Color(0xFF081522).copy(alpha = 0.6f); val light = Color.White.copy(alpha = 0.83f)
        fun line(a: Offset, b: Offset, stroke: Float, halo: Float) { drawLine(dark, a, b, (stroke + halo) * density); drawLine(light, a, b, stroke * density) }
        for (i in 1..2) { line(Offset(w * i / 3, 0f), Offset(w * i / 3, h), 0.9f, 2.2f); line(Offset(0f, h * i / 3), Offset(w, h * i / 3), 0.9f, 2.2f) }
        val gap = 35f * density
        line(Offset(w * 0.3f, h / 2), Offset(w / 2 - gap, h / 2), 2f, 4f)
        line(Offset(w / 2 + gap, h / 2), Offset(w * 0.7f, h / 2), 2f, 4f)
    }
}

// ---------------- F: pilot ----------------

/** "You · SW": the compass direction from the drone to the pilot, for the AR label. */
fun pilotLabel(drone: LatLon?, pilot: LatLon): String {
    if (drone == null || Geo.distanceM(drone, pilot) < 3) return "You"
    val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    return "You · " + dirs[((Geo.norm360(Geo.bearingDeg(drone, pilot)) + 22.5) / 45).toInt() % 8]
}

fun logFileName(l: LogSummary, f: ExportFormat): String =
    "DroneSurvey " + SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date(l.startMs)) + (if (l.demo) " demo" else "") + "." + f.ext

// ---------------- J: site marks ----------------

/** Where a site mark goes: the middle of the camera picture on the ground, or straight under the drone. */
enum class MarkAt(val label: String) { CAMERA("Camera centre"), DRONE("Under the drone") }

/**
 * Mark selected spot (pack 03 frame J01, pack 04 frames 28 / 29): pick where, then one press saves a typed point to My spots.
 * Camera centre is never swapped for Under the drone behind the pilot's back: when the camera centre is unavailable the types stay
 * off until Under the drone is picked on purpose. Undo is its own button and takes the last mark back.
 */
@Composable
fun MarkPanel(modifier: Modifier, at: MarkAt, cameraOk: Boolean, droneOk: Boolean, message: String?, canUndo: Boolean,
              onAt: (MarkAt) -> Unit, onMark: (com.dronesurvey.core.SiteType) -> Unit, onUndo: () -> Unit, onClose: () -> Unit) {
    val pal = LocalPalette.current
    val ready = if (at == MarkAt.CAMERA) cameraOk else droneOk
    val tag = when {
        !cameraOk && !droneOk -> "NO POSITION YET"
        !cameraOk -> "CAMERA UNAVAILABLE"
        else -> "SAVE TO KML"
    }
    CenterPanel("Mark selected spot", onClose, modifier.testTag("mark-panel"), tag = tag) {
        // the two real sources; selected = filled accent with a tick, unavailable = outline only with "unavailable" spoken
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (a in MarkAt.entries) {
                val ok = if (a == MarkAt.CAMERA) cameraOk else droneOk
                val on = a == at
                val shape = RoundedCornerShape(8.dp)
                Row(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(shape)
                    .background(if (on && ok) pal.accent else if (ok) pal.raised else Color.Transparent)
                    .border(1.5.dp, if (on && ok) pal.accent else if (on) pal.caution else pal.border, shape)
                    .clickable(enabled = ok) { onAt(a) }.padding(horizontal = 10.dp, vertical = 4.dp)
                    .semantics { if (!ok) contentDescription = a.label + ", unavailable" },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    if (on && ok) { Icon(DsIcons.Check, null, Modifier.size(18.dp), tint = pal.onLight); Spacer(Modifier.width(6.dp)) }
                    Text(a.label, color = if (on && ok) pal.onLight else if (ok) pal.text else pal.disabledText, fontSize = 14.sp, lineHeight = 16.sp,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
            }
        }
        Gap(8.dp)
        // seven types in a 4-wide grid; Undo takes the free slot but keeps its own (filled, borderless) look
        val types = com.dronesurvey.core.SiteType.entries
        val cells: List<com.dronesurvey.core.SiteType?> = types + listOf(null)
        for (row in cells.chunked(4)) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (t in row) {
                    if (t == null) {
                        Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = 56.dp).padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised)
                            .clickable(enabled = canUndo, onClick = onUndo).testTag("mark-undo")
                            .semantics { contentDescription = if (canUndo) "Undo last mark" else "Undo, nothing to undo" },
                            contentAlignment = Alignment.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(ForkIcons.Undo, null, Modifier.size(18.dp), tint = if (canUndo) pal.text else pal.disabledText)
                                Spacer(Modifier.width(6.dp))
                                Text("Undo", color = if (canUndo) pal.text else pal.disabledText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    } else Column(Modifier.weight(1f).fillMaxHeight().heightIn(min = 56.dp).clip(RoundedCornerShape(8.dp)).background(pal.base.copy(alpha = if (ready) 0.6f else 0.3f))
                        .border(1.dp, if (ready) pal.border else pal.border.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                        .clickable(enabled = ready) { onMark(t) }.padding(horizontal = 4.dp, vertical = 6.dp).semantics { contentDescription = "Mark ${t.label}" },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(ForkIcons.site(t.id), null, Modifier.size(24.dp), tint = if (ready) pal.demo else pal.disabledText)
                        Gap(4.dp)
                        Text(t.label, color = if (ready) pal.text else pal.disabledText, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Gap(6.dp)
        }
        val cameraMissing = at == MarkAt.CAMERA && !cameraOk
        Text(message ?: when {
                cameraMissing && droneOk -> "Camera centre isn't available. Pick Under the drone to mark the spot straight below the aircraft."
                cameraMissing -> "Camera centre isn't available, and the drone's position isn't either."
                !ready -> "Waiting for the drone's position."
                else -> "One press saves a point with its type to My spots (KML)."
            },
            color = if (message != null) pal.accent else if (cameraMissing) pal.caution else pal.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

// ---------------- K: measure ----------------

/** The badge at the top while measuring (pack 03 K01 / K02). */
@Composable
fun MeasureBadge(points: List<LatLon>, closed: Boolean) {
    val pal = LocalPalette.current
    val text = when {
        points.isEmpty() -> "Tap the map to add points"
        points.size == 1 -> "Tap the next point"
        closed -> "Area · " + com.dronesurvey.core.Measure.areaText(com.dronesurvey.core.Measure.areaM2(points)) + " · edge " + Units.distance(com.dronesurvey.core.Measure.lengthM(points, true))
        else -> com.dronesurvey.core.Measure.legs(points).last().let { "Last leg · " + Units.distance(it.distanceM) + " / " + String.format(Locale.US, "%.0f°", it.bearingDeg) } +
            if (points.size > 2) " · total " + Units.distance(com.dronesurvey.core.Measure.lengthM(points)) else ""
    }
    val pilot = ForkColors.of(pal).pilot
    // pack 04 frame 30: a wide bar with the ruler at the left; with large fonts the text wraps to a second line instead of being cut
    Box(Modifier.heightIn(min = 48.dp).testTag("measure-badge"), contentAlignment = Alignment.Center) {
        Row(Modifier.heightIn(min = 30.dp).clip(RoundedCornerShape(6.dp)).background(pal.base.copy(alpha = 0.92f)).border(1.5.dp, pilot, RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(ForkIcons.Measure, null, Modifier.size(18.dp), tint = pilot)
            Text(text, color = pilot, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false))
        }
    }
}

/**
 * Undo, Close shape and Done along the bottom while measuring (pack 03 K01, pack 04 frame 30). Undo and Close shape look
 * disabled (grey label) when they'd do nothing; the shape's state is in the label ("Close shape" / "Open shape"), not only colour.
 */
@Composable
fun MeasureControls(modifier: Modifier, count: Int, closed: Boolean, onUndo: () -> Unit, onClose: () -> Unit, onDone: () -> Unit) {
    val pal = LocalPalette.current
    val canUndo = count > 0
    val canClose = count >= 3 || closed
    Row(modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("Undo", Modifier.width(104.dp).fillMaxHeight().testTag("measure-undo"), enabled = canUndo, onClick = { if (canUndo) onUndo() })
        ActionButton(if (closed) "Open shape" else "Close shape", Modifier.width(164.dp).fillMaxHeight().testTag("measure-close"), enabled = canClose,
            onClick = { if (canClose) onClose() })
        Box(Modifier.width(160.dp).fillMaxHeight().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(pal.accent).clickable(onClick = onDone)
            .testTag("measure-done").padding(horizontal = 12.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
            Text("Done", color = pal.onLight, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

// ---------------- R: daily checklist ----------------

val CHECKLIST_ITEMS = listOf("Props checked", "Battery checked", "SD card ready", "Compass checked", "Home verified", "People clear")

/**
 * Daily checklist (pack 03 R01, pack 04 frame 37): six ticks; all ticked or Skip today closes it for the day. Take off still needs its own hold.
 * Skipping and finishing stay separate outcomes: onSkip is only ever called by Skip today or Close, never when the ticks are complete.
 */
@Composable
fun ChecklistPanel(modifier: Modifier, ticked: Set<Int>, onTick: (Int) -> Unit, onSkip: () -> Unit) {
    val pal = LocalPalette.current
    CenterPanel("Daily checklist", onSkip, modifier.testTag("checklist-panel"), tag = "${ticked.size} / ${CHECKLIST_ITEMS.size}") {
        for (pair in CHECKLIST_ITEMS.indices.chunked(2)) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in pair) {
                    val on = i in ticked
                    // ticked = filled box with a tick; not ticked = empty outlined box (shape, not only colour)
                    Row(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f))
                        .clickable { onTick(i) }.padding(horizontal = 12.dp, vertical = 4.dp)
                        .semantics { contentDescription = CHECKLIST_ITEMS[i] + if (on) ", checked" else ", not checked" },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(24.dp).clip(RoundedCornerShape(5.dp)).background(if (on) pal.accent else Color.Transparent).border(2.dp, if (on) pal.accent else pal.secondary, RoundedCornerShape(5.dp)),
                            contentAlignment = Alignment.Center) { if (on) Icon(DsIcons.Check, null, Modifier.size(16.dp), tint = pal.onLight) }
                        Text(CHECKLIST_ITEMS[i], color = pal.text, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    }
                }
            }
            Gap(6.dp)
        }
        Gap(2.dp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ticking all six closes this for today. Skipping is saved as skipped, never as checked.", color = pal.secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
            ActionButton("Skip today", Modifier.widthIn(min = 120.dp).testTag("checklist-skip"), onClick = onSkip)
        }
    }
}
