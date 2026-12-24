package com.dronesurvey.app.fork

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.PanelRow
import com.dronesurvey.app.ui.Caption
import com.dronesurvey.core.SightState
import com.dronesurvey.core.Terrain
import com.dronesurvey.core.Units
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Tools (feature fork): the switches for everything this test build adds. Plain look until Astra's pack 03 arrives. */
@Composable
fun ToolsPanel(modifier: Modifier, p: ForkPrefs, recording: Boolean, logCount: Int, onChange: (ForkPrefs) -> Unit, onLogs: () -> Unit, onTestVoice: () -> Unit, onClose: () -> Unit) {
    CenterPanel("Tools (test build)", onClose, modifier.testTag("tools-panel")) {
        PanelRow(DsIcons.File, "Flight logs", if (recording) "Recording this flight now" else "$logCount saved · export as GPX, KML or CSV", onClick = onLogs)
        Gap(6.dp)
        PanelRow(DsIcons.Time, "Save every flight", "Starts on take-off, stops on landing", checked = p.logging) { onChange(p.copy(logging = !p.logging)) }
        Gap(6.dp)
        PanelRow(DsIcons.Camera, "Photo coverage on map", "The ground each photo covered this flight", checked = p.coverage) { onChange(p.copy(coverage = !p.coverage)) }
        Gap(6.dp)
        PanelRow(DsIcons.Level, "Height above ground", "From USGS lidar under the drone (estimate)", checked = p.aboveGround) { onChange(p.copy(aboveGround = !p.aboveGround)) }
        Gap(6.dp)
        PanelRow(DsIcons.Signal, "Line of sight to me", "Warns when a ridge is between you and the drone (estimate)", checked = p.lineOfSight) { onChange(p.copy(lineOfSight = !p.lineOfSight)) }
        Gap(6.dp)
        PanelRow(DsIcons.Pin, "Pilot marker", "Your phone on the map and as a \"You\" pin on the video", checked = p.pilotMarker) { onChange(p.copy(pilotMarker = !p.pilotMarker)) }
        Gap(6.dp)
        PanelRow(DsIcons.Center, "Framing grid", "Thirds and a horizon line over the video", checked = p.grid) { onChange(p.copy(grid = !p.grid)) }
        Gap(6.dp)
        PanelRow(DsIcons.Info, "Voice call-outs", "Battery, height, 400 ft, weak signal, distance", checked = p.callouts) { onChange(p.copy(callouts = !p.callouts)) }
        if (p.callouts) {
            val c = p.calloutPrefs
            Gap(6.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Battery", c.battery, Modifier.weight(1f)) { onChange(p.copy(calloutPrefs = c.copy(battery = !c.battery))) }
                Chip("Height", c.height, Modifier.weight(1f)) { onChange(p.copy(calloutPrefs = c.copy(height = !c.height))) }
                Chip("400 ft", c.legalHeight, Modifier.weight(1f)) { onChange(p.copy(calloutPrefs = c.copy(legalHeight = !c.legalHeight))) }
            }
            Gap(6.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Signal", c.weakLink, Modifier.weight(1f)) { onChange(p.copy(calloutPrefs = c.copy(weakLink = !c.weakLink))) }
                Chip("Distance", c.distance, Modifier.weight(1f)) { onChange(p.copy(calloutPrefs = c.copy(distance = !c.distance))) }
                Chip("Test voice", null, Modifier.weight(1f), onTestVoice)
            }
        }
        Gap(10.dp)
        Caption("Test build: these tools are new and not tried on a real drone yet")
    }
}

@Composable
private fun Chip(label: String, on: Boolean?, modifier: Modifier, onClick: () -> Unit) {
    val pal = LocalPalette.current
    Box(modifier.height(44.dp).clip(RoundedCornerShape(8.dp)).background(if (on == true) pal.accent else pal.raised.copy(alpha = 0.6f))
        .border(1.dp, pal.border, RoundedCornerShape(8.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = if (on == true) pal.onLight else pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** Saved flights, newest first, each with Export and Delete (Delete asks for a second tap). */
@Composable
fun LogsPanel(modifier: Modifier, logs: List<LogSummary>, recording: Boolean, message: String?, onExport: (LogSummary, ExportFormat) -> Unit, onDelete: (LogSummary) -> Unit, onClose: () -> Unit) {
    val pal = LocalPalette.current
    var armed by remember { mutableStateOf<String?>(null) }
    CenterPanel("Flight logs", onClose, modifier.testTag("logs-panel")) {
        if (message != null) { Text(message, color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(8.dp) }
        if (recording) { Text("● Recording this flight. It shows here after landing.", color = pal.rec, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(8.dp) }
        if (logs.isEmpty()) Text("No flights saved yet. Each flight is saved from take-off to landing.", color = pal.secondary, fontSize = 13.sp)
        for (l in logs) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f)).padding(10.dp)) {
                Text(l.title, color = if (l.demo) pal.demo else pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                val bits = listOfNotNull(
                    Units.clock(l.durationSec), l.maxHeightM?.let { "up to " + Units.ft(it) }, l.maxHomeDistM?.let { Units.distance(it) + " out" },
                    if (l.photos > 0) "${l.photos} photo" + (if (l.photos == 1) "" else "s") else null,
                )
                Text(bits.joinToString(" · "), color = pal.secondary, fontSize = 11.sp)
                Gap(6.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (f in ExportFormat.entries) Chip(f.name, null, Modifier.weight(1f)) { onExport(l, f) }
                    Chip(if (armed == l.id) "Sure?" else "Delete", armed == l.id, Modifier.weight(1f)) {
                        if (armed == l.id) { armed = null; onDelete(l) } else armed = l.id
                    }
                }
            }
            Gap(6.dp)
        }
    }
}

/** A small chip above the numbers strip: height above ground, line of sight, and the flight log's red dot. */
@Composable
fun TerrainChips(info: TerrainInfo, p: ForkPrefs, recording: Boolean, flying: Boolean, modifier: Modifier, onSight: () -> Unit) {
    val pal = LocalPalette.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (recording) ChipBox(Modifier.testTag("log-chip")) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(pal.rec)); Text("LOG", color = pal.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        if (p.aboveGround && flying) ChipBox(Modifier.testTag("agl-chip")) {
            Text("Above ground", color = pal.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(info.aboveGroundM?.let { "≈ " + Units.ft(it) } ?: "—", color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        if (p.lineOfSight && flying) {
            val s = info.sight
            val (text, color) = when (s?.state) {
                SightState.CLEAR -> "Clear" to pal.accent
                SightState.CLOSE -> "Close" to pal.caution
                SightState.BLOCKED -> "Blocked" to pal.rec
                else -> "—" to pal.secondary
            }
            ChipBox(Modifier.testTag("sight-chip").clickable(onClick = onSight)) {
                Text(if (info.fromPilot) "Sight to me" else "Sight to home", color = pal.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                // a shape as well as a colour, so it reads without telling red from green
                Text(when (s?.state) { SightState.CLEAR -> "✓ "; SightState.CLOSE -> "! "; SightState.BLOCKED -> "✕ "; else -> "" } + text,
                    color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ChipBox(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val pal = LocalPalette.current
    Row(modifier.height(32.dp).clip(RoundedCornerShape(6.dp)).background(pal.surface.copy(alpha = 0.94f)).border(1.dp, pal.border, RoundedCornerShape(6.dp))
        .padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

/** The side view behind the line-of-sight chip: ground from lidar, the straight line, and where it's tightest. */
@Composable
fun SightPanel(modifier: Modifier, info: TerrainInfo, onClose: () -> Unit) {
    val pal = LocalPalette.current
    CenterPanel("Line of sight", onClose, modifier.testTag("sight-panel")) {
        val s = info.sight
        Text(s?.let { Terrain.describe(it) } ?: "Line of sight shows while flying, once lidar heights load (needs signal the first time here).",
            color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Gap(4.dp)
        Text((if (info.fromPilot) "From your phone" else "From the home point (your phone's position isn't known)") +
            (info.lengthM?.let { " to the drone, " + Units.distance(it) } ?: "") + ". USGS lidar is bare ground: trees and buildings aren't counted.",
            color = pal.secondary, fontSize = 12.sp)
        val ground = s?.profile.orEmpty().mapNotNull { (f, g) -> g?.let { f to it } }
        val lineStart = info.startAltM; val lineEnd = info.endAltM
        if (s != null && s.minClearanceM != null && ground.size >= 3 && lineStart != null && lineEnd != null) {
            Gap(8.dp)
            val worstF = s.worstAt ?: 0.5
            val worstG = ground.minByOrNull { kotlin.math.abs(it.first - worstF) }!!.second
            val lo = minOf(ground.minOf { it.second }, lineStart, lineEnd) - 5
            val hi = maxOf(ground.maxOf { it.second }, lineStart, lineEnd) + 5
            val groundColor = pal.secondary; val lineColor = if (s.state == SightState.CLEAR) pal.accent else if (s.state == SightState.CLOSE) pal.caution else pal.rec
            Canvas(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(8.dp)).background(pal.base)) {
                fun x(f: Double) = (f * size.width).toFloat()
                fun y(v: Double) = (size.height - (v - lo) / (hi - lo) * size.height).toFloat()
                val path = Path().apply { moveTo(0f, size.height); ground.forEach { (f, g) -> lineTo(x(f), y(g)) }; lineTo(size.width, size.height); close() }
                drawPath(path, groundColor.copy(alpha = 0.35f))
                drawPath(Path().apply { ground.forEachIndexed { i, (f, g) -> if (i == 0) moveTo(x(f), y(g)) else lineTo(x(f), y(g)) } }, groundColor, style = Stroke(2.dp.toPx()))
                drawLine(lineColor, Offset(0f, y(lineStart)), Offset(size.width, y(lineEnd)), 3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f)))
                drawCircle(Color.White, 5.dp.toPx(), Offset(x(worstF), y(worstG)))
                drawCircle(lineColor, 6.dp.toPx(), Offset(size.width - 6.dp.toPx(), y(lineEnd)))
            }
            Row(Modifier.fillMaxWidth()) {
                Caption(if (info.fromPilot) "You" else "Home", Modifier.weight(1f)); Caption("Drone")
            }
        }
    }
}

/** Thirds and a horizon line, thin and with a dark edge so they show on sky and rock. */
@Composable
fun GridOverlay(modifier: Modifier) {
    Canvas(modifier.testTag("framing-grid")) {
        val w = size.width; val h = size.height
        val dark = Color.Black.copy(alpha = 0.45f); val light = Color.White.copy(alpha = 0.7f)
        fun line(a: Offset, b: Offset, width: Float) { drawLine(dark, a, b, width + 2f); drawLine(light, a, b, width) }
        for (i in 1..2) { line(Offset(w * i / 3, 0f), Offset(w * i / 3, h), 1.5f); line(Offset(0f, h * i / 3), Offset(w, h * i / 3), 1.5f) }
        // horizon line across the middle, shorter and a little thicker
        line(Offset(w * 0.35f, h / 2), Offset(w * 0.65f, h / 2), 2.5f)
    }
}

fun logFileName(l: LogSummary, f: ExportFormat): String =
    "DroneSurvey " + SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date(l.startMs)) + (if (l.demo) " demo" else "") + "." + f.ext
