package com.dronesurvey.app.fork

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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

/** One cell of a two-column tool grid (pack 03 toolCell 216 x 52): icon, label, and a switch or a chevron. */
@Composable
fun ToolCell(icon: ImageVector, label: String, modifier: Modifier = Modifier, checked: Boolean? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (enabled) p.text else p.disabledText)
        Text(label, color = if (enabled) p.text else p.disabledText, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (checked != null) DsSwitch(checked, enabled) { onClick() } else Icon(DsIcons.Right, null, Modifier.size(18.dp), tint = p.secondary)
    }
}

@Composable
private fun Pair2(a: @Composable (Modifier) -> Unit, b: (@Composable (Modifier) -> Unit)?) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { a(Modifier.weight(1f)); if (b != null) b(Modifier.weight(1f)) else Spacer(Modifier.weight(1f)) }
}

@Composable
private fun ActionButton(label: String, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.height(48.dp).clip(RoundedCornerShape(8.dp)).background(if (danger) p.danger else p.raised).clickable(onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

// ---------------- A: Tools ----------------

/** Tools (pack 03 frames A02 / A03): the fork's switches as a two-column grid. Voice and Flight logs open their own panels. */
@Composable
fun ToolsPanel(modifier: Modifier, p: ForkPrefs, onChange: (ForkPrefs) -> Unit, onLogs: () -> Unit, onVoice: () -> Unit, onClose: () -> Unit,
    onMark: () -> Unit = {}, onMeasure: () -> Unit = {}, onChecklist: () -> Unit = {},
    /** Automated sticks (opens its own panel); null hides the cell. */
    onSticks: (() -> Unit)? = null, sticksOn: Boolean = false,
    onScan: () -> Unit = {}, onModels: () -> Unit = {}, scanning: Boolean = false,
    /** Pack 03 I: open the terrain-to-home sketch. */
    onReturn: () -> Unit = {},
    /** Pack 03 Q: open the repeater estimates. */
    onRepeater: () -> Unit = {}) {
    val pal = LocalPalette.current
    CenterPanel("Tools", onClose, modifier.testTag("tools-panel"), tag = "TEST BUILD") {
        Pair2({ ToolCell(ForkIcons.Scan, if (scanning) "Scan an area · running" else "Scan an area", it.testTag("tool-scan"), onClick = onScan) },
            { ToolCell(ForkIcons.Model3d, "3D results", it.testTag("tool-models"), onClick = onModels) })
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.Log, "Flight logs", it, onClick = onLogs) }, { ToolCell(ForkIcons.Coverage, "Photo coverage", it, p.coverage) { onChange(p.copy(coverage = !p.coverage)) } })
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.Grid, "Framing grid", it, p.grid) { onChange(p.copy(grid = !p.grid)) } }, { ToolCell(ForkIcons.Voice, "Voice call-outs", it, onClick = onVoice) })
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.Pilot, "Pilot marker", it, p.pilotMarker) { onChange(p.copy(pilotMarker = !p.pilotMarker)) } },
            { ToolCell(ForkIcons.Agl, "Above ground", it, p.aboveGround) { onChange(p.copy(aboveGround = !p.aboveGround)) } })
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.Los, "Sight to me", it, p.lineOfSight) { onChange(p.copy(lineOfSight = !p.lineOfSight)) } },
            { ToolCell(DsIcons.Time, "Save flights", it, p.logging) { onChange(p.copy(logging = !p.logging)) } })
        Gap(6.dp)
        // later frames (pack 03 J, K, R)
        Pair2({ ToolCell(ForkIcons.site("portal"), "Site marks", it, onClick = onMark) }, { ToolCell(ForkIcons.Measure, "Measure on map", it, onClick = onMeasure) })
        Gap(6.dp)
        Pair2({ ToolCell(ForkIcons.Checklist, "Daily checklist", it, p.checklist) { onChange(p.copy(checklist = !p.checklist)) } },
            { ToolCell(ForkIcons.Checklist, "Open checklist", it, onClick = onChecklist) })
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
        Pair2({ ToolCell(ForkIcons.Los, "Repeater estimates", it.testTag("tool-repeater"), onClick = onRepeater) }, null)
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

/** Mark selected spot (pack 03 frame J01): pick where, then one press saves a typed point to My spots. Undo takes the last one back. */
@Composable
fun MarkPanel(modifier: Modifier, at: MarkAt, cameraOk: Boolean, droneOk: Boolean, message: String?, canUndo: Boolean,
              onAt: (MarkAt) -> Unit, onMark: (com.dronesurvey.core.SiteType) -> Unit, onUndo: () -> Unit, onClose: () -> Unit) {
    val pal = LocalPalette.current
    CenterPanel("Mark selected spot", onClose, modifier.testTag("mark-panel"), tag = "SAVE TO KML") {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (a in MarkAt.entries) {
                val ok = if (a == MarkAt.CAMERA) cameraOk else droneOk
                val on = a == at
                Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(8.dp)).background(if (on) pal.accent else pal.raised.copy(alpha = 0.6f))
                    .clickable(enabled = ok) { onAt(a) }, contentAlignment = Alignment.Center) {
                    Text(a.label, color = if (on) pal.onLight else if (ok) pal.text else pal.disabledText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Gap(8.dp)
        val types = com.dronesurvey.core.SiteType.entries
        val ready = if (at == MarkAt.CAMERA) cameraOk else droneOk
        for (row in types.chunked(4)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (t in row) {
                    Column(Modifier.weight(1f).height(79.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f)).border(1.dp, pal.border, RoundedCornerShape(8.dp))
                        .clickable(enabled = ready) { onMark(t) }.semantics { contentDescription = "Mark ${t.label}" },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(ForkIcons.site(t.id), null, Modifier.size(26.dp), tint = if (ready) pal.demo else pal.disabledText)
                        Gap(6.dp)
                        Text(t.label, color = if (ready) pal.text else pal.disabledText, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Gap(6.dp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(message ?: if (ready) "One press saves a point with its type to My spots (KML)." else "Waiting for the drone's position.",
                color = if (message != null) pal.accent else pal.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (canUndo) ActionButton("Undo", Modifier.width(96.dp), onClick = onUndo)
        }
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
    Box(Modifier.height(48.dp).testTag("measure-badge"), contentAlignment = Alignment.Center) {
        Row(Modifier.height(30.dp).clip(RoundedCornerShape(6.dp)).background(pal.base.copy(alpha = 0.92f)).border(1.5.dp, ForkColors.of(pal).pilot, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(ForkIcons.Measure, null, Modifier.size(18.dp), tint = ForkColors.of(pal).pilot)
            Text(text, color = ForkColors.of(pal).pilot, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** Undo, Close shape and Done along the bottom while measuring (pack 03 K01). */
@Composable
fun MeasureControls(modifier: Modifier, count: Int, closed: Boolean, onUndo: () -> Unit, onClose: () -> Unit, onDone: () -> Unit) {
    val pal = LocalPalette.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionButton("Undo", Modifier.width(110.dp).testTag("measure-undo"), onClick = { if (count > 0) onUndo() })
        ActionButton(if (closed) "Open shape" else "Close shape", Modifier.width(130.dp), onClick = { if (count >= 3 || closed) onClose() })
        Box(Modifier.width(130.dp).height(48.dp).clip(RoundedCornerShape(8.dp)).background(pal.accent).clickable(onClick = onDone).testTag("measure-done"), contentAlignment = Alignment.Center) {
            Text("Done", color = pal.onLight, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ---------------- R: daily checklist ----------------

val CHECKLIST_ITEMS = listOf("Props checked", "Battery checked", "SD card ready", "Compass checked", "Home verified", "People clear")

/** Daily checklist (pack 03 R01): six ticks; all ticked or Skip today closes it for the day. Take off still needs its own hold. */
@Composable
fun ChecklistPanel(modifier: Modifier, ticked: Set<Int>, onTick: (Int) -> Unit, onSkip: () -> Unit) {
    val pal = LocalPalette.current
    CenterPanel("Daily checklist", onSkip, modifier.testTag("checklist-panel"), tag = "${ticked.size} / ${CHECKLIST_ITEMS.size}") {
        for (pair in CHECKLIST_ITEMS.indices.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in pair) {
                    val on = i in ticked
                    Row(Modifier.weight(1f).height(49.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f)).clickable { onTick(i) }.padding(horizontal = 12.dp)
                        .semantics { contentDescription = CHECKLIST_ITEMS[i] + if (on) ", checked" else ", not checked" },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(24.dp).clip(RoundedCornerShape(5.dp)).background(if (on) pal.accent else Color.Transparent).border(2.dp, if (on) pal.accent else pal.secondary, RoundedCornerShape(5.dp)),
                            contentAlignment = Alignment.Center) { if (on) Icon(DsIcons.Check, null, Modifier.size(16.dp), tint = pal.onLight) }
                        Text(CHECKLIST_ITEMS[i], color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Gap(6.dp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ticking all six closes this for today. Skipping is saved as skipped, never as checked.", color = pal.secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
            ActionButton("Skip today", Modifier.width(120.dp).testTag("checklist-skip"), onClick = onSkip)
        }
    }
}
