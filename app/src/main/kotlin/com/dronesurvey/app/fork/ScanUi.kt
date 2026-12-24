package com.dronesurvey.app.fork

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.ScanCapture
import com.dronesurvey.core.ScanPass
import com.dronesurvey.core.ScanPattern
import com.dronesurvey.core.ScanPlan
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.ScanSettings
import com.dronesurvey.core.SpotGuide
import com.dronesurvey.core.Units
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val FT = 3.28084
private const val SQ_FT_PER_ACRE = 43_560.0

@Composable
private fun Two(a: @Composable (Modifier) -> Unit, b: (@Composable (Modifier) -> Unit)?) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { a(Modifier.weight(1f)); if (b != null) b(Modifier.weight(1f)) else Spacer(Modifier.weight(1f)) }
}

@Composable
private fun Btn(label: String, modifier: Modifier = Modifier, accent: Boolean = false, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    val bg = when { !enabled -> p.surface; danger -> p.danger; accent -> p.accent; else -> p.raised }
    val fg = when { !enabled -> p.disabledText; accent -> p.onLight; else -> p.text }
    Box(modifier.height(48.dp).clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, if (enabled) bg else p.border, RoundedCornerShape(8.dp))
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A labelled number with − and + (48 dp each), in feet. */
@Composable
private fun Stepper(label: String, valueM: Double, stepM: Double, minM: Double, maxM: Double, modifier: Modifier = Modifier, onChange: (Double) -> Unit) {
    val p = LocalPalette.current
    Row(modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text("${(valueM * FT).roundToInt()} ft", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        for ((sym, d) in listOf("−" to -stepM, "+" to stepM)) {
            val next = (valueM + d).coerceIn(minM, maxM)
            Box(Modifier.size(48.dp).clickable(enabled = next != valueM) { onChange(next) }.semantics { contentDescription = "$label ${if (d < 0) "lower" else "higher"}" },
                contentAlignment = Alignment.Center) {
                Text(sym, color = if (next != valueM) p.text else p.disabledText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun acres(m2: Double) = String.format(Locale.US, "%.2f acres", m2 * FT * FT / SQ_FT_PER_ACRE)
private fun ftv(m: Double) = "${(m * FT).roundToInt()}"
private fun dateTime(ms: Long) = SimpleDateFormat("MMM d · h:mm a", Locale.US).format(Date(ms))

/**
 * Scan an area (feature fork): draw the area, set the height above the treetops, see what the plan adds up to, start; or,
 * with a scan running, its progress, the lead-to-spot card, the hand-over files, and ending it.
 */
@Composable
fun ScanPanel(
    modifier: Modifier, settings: ScanSettings, draft: List<LatLon>, plan: ScanPlan?, terrainStatus: String?, session: ScanSession?,
    past: List<ScanSummary>, message: String?, shapes: List<Pair<String, List<LatLon>>>,
    onSettings: ((ScanSettings) -> ScanSettings) -> Unit, onDraw: () -> Unit, onShape: (List<LatLon>) -> Unit, onClear: () -> Unit,
    onStart: () -> Unit, onLead: () -> Unit, onExport: (String?) -> Unit, onEnd: () -> Unit, onDeletePast: (String) -> Unit, onClose: () -> Unit,
) {
    val pal = LocalPalette.current
    var showShapes by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    LaunchedEffect(confirmEnd) { if (confirmEnd) { delay(3000); confirmEnd = false } }
    CenterPanel("Scan an area", onClose, modifier.testTag("scan-panel"), tag = "TEST BUILD", footer = {
        if (session == null) Btn(if (plan?.spots?.isNotEmpty() == true) "Start guided scan · ${plan.spots.size} spots" else "Start guided scan",
            Modifier.fillMaxWidth().testTag("scan-start"), accent = true, enabled = plan?.spots?.isNotEmpty() == true, onClick = onStart)
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Lead me", Modifier.weight(1.2f).testTag("scan-lead"), accent = true, onClick = onLead)
            Btn("Save files", Modifier.weight(1f)) { onExport(null) }
            Btn(if (confirmEnd) "Tap again to end" else "End scan", Modifier.weight(1.2f), danger = confirmEnd) { if (confirmEnd) { confirmEnd = false; onEnd() } else confirmEnd = true }
        }
    }) {
        if (message != null) { Text(message, color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(8.dp) }
        if (session != null) {
            ScanProgress(session)
        } else {
            // ---- area ----
            Text(if (draft.size < 3) "Draw the area to scan: tap its corners on the map." else "Area: ${draft.size} corners · ${acres(com.dronesurvey.core.ScanPlanner.areaM2(draft))}",
                color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Gap(6.dp)
            val second: (@Composable (Modifier) -> Unit)? = when {
                shapes.isNotEmpty() -> { m -> ToolCell(DsIcons.Layers, "Use a KML shape", m, onClick = { showShapes = !showShapes }) }
                draft.isNotEmpty() -> { m -> ToolCell(DsIcons.Close, "Clear area", m, onClick = onClear) }
                else -> null
            }
            Two({ ToolCell(ForkIcons.Scan, if (draft.isEmpty()) "Draw on map" else "Change on map", it.testTag("scan-draw"), onClick = onDraw) }, second)
            if (showShapes) for ((name, ring) in shapes.take(8)) {
                Gap(4.dp)
                ToolCell(DsIcons.Layers, name.ifBlank { "Shape" } + " · " + acres(com.dronesurvey.core.ScanPlanner.areaM2(ring)), Modifier.fillMaxWidth()) { showShapes = false; onShape(ring) }
            }
            Gap(10.dp)
            // ---- settings ----
            Two({ Stepper("Height above treetops", settings.aboveTreesM, 5 / FT, ScanSettings.MIN_ABOVE_TREES_M, ScanSettings.MAX_ABOVE_TREES_M, it) { v -> onSettings { s -> s.copy(aboveTreesM = v) } } },
                { Stepper("Tallest tree", settings.treeHeightM, 5 / FT, 0.0, ScanSettings.MAX_TREE_M, it) { v -> onSettings { s -> s.copy(treeHeightM = v) } } })
            Gap(6.dp)
            Two({ ToolCell(ForkIcons.Model3d, "3D: add two 45° passes", it, settings.pattern == ScanPattern.THREE_D) {
                    onSettings { s -> s.copy(pattern = if (s.pattern == ScanPattern.THREE_D) ScanPattern.MAP else ScanPattern.THREE_D) } } },
                { ToolCell(ForkIcons.Coverage, "Dense trees: more overlap", it, settings.dense) { onSettings { s -> s.withDense(!s.dense) } } })
            Gap(6.dp)
            Two({ ToolCell(DsIcons.Video, "Video instead of photos", it, settings.capture == ScanCapture.VIDEO) {
                    onSettings { s -> s.copy(capture = if (s.capture == ScanCapture.VIDEO) ScanCapture.PHOTOS else ScanCapture.VIDEO) } } },
                { ToolCell(DsIcons.Drone, "Plan for " + if (settings.model == DroneModel.MINI_2) "Mini 2" else "Mavic Air 2", it) {
                    onSettings { s -> s.copy(model = if (s.model == DroneModel.MINI_2) DroneModel.MAVIC_AIR_2 else DroneModel.MINI_2) } } })
            Gap(10.dp)
            if (plan != null) PlanSummary(plan, terrainStatus)
            Gap(6.dp)
            Text("You fly every spot with the sticks. The app points the way, counts the photos and never moves the drone.", color = pal.secondary, fontSize = 12.sp)
        }
        if (past.isNotEmpty()) {
            Gap(12.dp)
            Text("Past scans", color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            for (s in past.take(6)) {
                Gap(4.dp)
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f)).padding(start = 12.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(dateTime(s.createdMs), color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text("${s.done} of ${s.total} spots · ${s.photos} photos", color = pal.secondary, fontSize = 11.sp, maxLines = 1)
                    }
                    Btn("Save files", Modifier.width(104.dp)) { onExport(s.id) }
                    PastDelete { onDeletePast(s.id) }
                }
            }
        }
    }
}

@Composable
private fun PastDelete(onDelete: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) { if (armed) { delay(3000); armed = false } }
    Btn(if (armed) "Tap again" else "Delete", Modifier.width(92.dp), danger = armed) { if (armed) { armed = false; onDelete() } else armed = true }
}

@Composable
private fun PlanSummary(plan: ScanPlan, terrainStatus: String?) {
    val pal = LocalPalette.current
    if (plan.spots.isEmpty()) {
        plan.warnings.forEach { Text(it, color = pal.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        return
    }
    val by = plan.countByPass
    val st = plan.settings
    Text("${plan.spots.size} photo spots", color = pal.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    Text(ScanPass.entries.mapNotNull { p -> by[p]?.let { "$it ${p.short.lowercase()}" } }.joinToString(" · "), color = pal.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    val n = plan.nadirSpacing
    Text("Straight down every ${ftv(n.forwardM)} ft along, lines ${ftv(n.sideM)} ft apart · " +
        String.format(Locale.US, "about %.2f in per pixel at the treetops", plan.detailCmPerPx / 2.54), color = pal.secondary, fontSize = 12.sp)
    Text("${ftv(st.aboveGroundM)} ft above the ground · about ${plan.minutes.roundToInt()} min of flying, ${plan.batteries} " +
        (if (plan.batteries == 1) "battery" else "batteries") + " (" + (if (st.model == DroneModel.MINI_2) "Mini 2" else "Air 2") +
        ", ~${com.dronesurvey.core.ScanPlanner.batteryMinutes(st.model).roundToInt()} min each)", color = pal.secondary, fontSize = 12.sp)
    if (plan.batteries > 1) Text("Battery changes before spots " + plan.batteryStarts.drop(1).joinToString(", "), color = pal.secondary, fontSize = 12.sp)
    val lo = plan.minHeightM; val hi = plan.maxHeightM
    if (lo != null && hi != null) Text(
        (if (plan.groundKnownCount > 0) "Lidar ground heights for ${plan.groundKnownCount} of ${plan.spots.size} spots · " else "") +
            if (abs(hi - lo) < 1) "${ftv(hi)} ft above take-off" else "${ftv(lo)} to ${ftv(hi)} ft above take-off", color = pal.secondary, fontSize = 12.sp)
    if (terrainStatus != null) Text(terrainStatus, color = pal.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    plan.warnings.forEach { Text(it, color = pal.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun ScanProgress(s: ScanSession) {
    val pal = LocalPalette.current
    val frac = if (s.total == 0) 0f else s.doneCount.toFloat() / s.total
    Text("${s.doneCount} of ${s.total} spots done" + if (s.plan.batteries > 1) " · battery ${s.battery} of ${s.plan.batteries}" else "",
        color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    Gap(6.dp)
    Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(pal.holdTrack)) {
        Box(Modifier.fillMaxWidth(frac).height(10.dp).background(pal.accent))
    }
    Gap(6.dp)
    val by = s.plan.countByPass
    Text(ScanPass.entries.mapNotNull { p -> by[p]?.let { "${p.short}: ${s.countDone(p)} of $it" } }.joinToString(" · "), color = pal.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    Text("${s.shots.size} photos in the log" + (s.shots.count { it.spot == null }.takeIf { it > 0 }?.let { " ($it away from any spot)" } ?: ""), color = pal.secondary, fontSize = 12.sp)
    s.targetSpot?.let { Text("Next: spot ${it.index + 1}, ${it.pass.label.lowercase()}, ${ftv(it.heightM)} ft above take-off", color = pal.secondary, fontSize = 12.sp) }
    if (s.finished) { Gap(4.dp); Text("Every spot is done. Save the files, land, then copy the photos from the SD card.", color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    Gap(6.dp)
    Text(if (s.plan.settings.capture == ScanCapture.VIDEO) "Record video and fly through each spot slowly; spots tick off as you pass them."
        else "Stop at each spot and take the photo with the shutter; a photo within about 13 ft of a spot counts for it.", color = pal.secondary, fontSize = 12.sp)
}

/** While drawing: how many corners, Undo, Clear and Done. Sits at the top of the full-screen map. */
@Composable
fun ScanDrawBar(modifier: Modifier, corners: Int, problem: String?, onUndo: () -> Unit, onClear: () -> Unit, onDone: () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.testTag("scan-draw-bar").clip(RoundedCornerShape(10.dp)).background(p.surface.copy(alpha = 0.96f)).border(1.5.dp, p.accent, RoundedCornerShape(10.dp))
        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.widthIn(max = 220.dp)) {
            Text("Tap the map to add corners", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(if (corners < 3) "$corners of at least 3 corners" else problem ?: "$corners corners", color = if (problem != null && corners >= 3) p.caution else p.secondary,
                fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        }
        Btn("Undo", Modifier.width(72.dp), enabled = corners > 0, onClick = onUndo)
        Btn("Clear", Modifier.width(72.dp), enabled = corners > 0, onClick = onClear)
        Btn("Done", Modifier.width(80.dp), accent = true, onClick = onDone)
    }
}

/**
 * The lead-to-spot card: which spot, which way and how far, then height, heading and tilt to fix, and "On spot" when all
 * match. Arrows and words only; it never moves the drone. [onTilt] sets the camera tilt the spot needs (a camera command).
 */
@Composable
fun ScanGuideCard(
    modifier: Modifier, session: ScanSession, guide: SpotGuide?, video: Boolean,
    onBack: () -> Unit, onSkip: () -> Unit, onTilt: (Double) -> Unit, onHide: () -> Unit, onOpen: () -> Unit,
) {
    val p = LocalPalette.current
    val spot = guide?.spot ?: session.targetSpot
    val on = guide?.onSpot == true
    val edge = if (on) p.accent else p.border
    Row(modifier.testTag("scan-guide").clip(RoundedCornerShape(10.dp)).background(p.base.copy(alpha = 0.92f)).border(if (on) 2.5.dp else 1.5.dp, edge, RoundedCornerShape(10.dp))
        .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (spot == null) {
            Text("All ${session.total} spots done", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).clickable(onClick = onOpen))
        } else {
            // the arrow turns with the direction to the spot, relative to the drone's nose
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                val rel = guide?.relBearingDeg
                if (on) Icon(DsIcons.Check, "On spot", Modifier.size(28.dp), tint = p.accent)
                else if (guide != null && rel != null && guide.distanceM > 1.0) Icon(DsIcons.Drone, null, Modifier.size(28.dp).rotate(rel.toFloat()), tint = p.text)
                else Icon(ForkIcons.Scan, null, Modifier.size(24.dp), tint = p.secondary)
            }
            Column(Modifier.weight(1f).clickable(onClick = onOpen)) {
                Text("Spot ${spot.index + 1} of ${session.total} · ${spot.pass.short}" + (guide?.let { " · " + Units.distance(it.distanceM) } ?: ""),
                    color = if (on) p.accent else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (on) Text(if (video) "On spot · keep recording, fly on" else "On spot · take the photo", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    else if (guide == null) Text("Waiting for the drone's position", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    else {
                        Hint(guide.climbM?.let { c -> if (guide.heightOk) "Height ✓" else if (c > 0) "↑ ${ftv(c)} ft" else "↓ ${ftv(-c)} ft" }, guide.heightOk)
                        if (spot.pass != ScanPass.NADIR) Hint(guide.turnDeg?.let { d -> if (guide.headingOk) "Heading ✓" else if (d > 0) "Turn right ${abs(d).roundToInt()}°" else "Turn left ${abs(d).roundToInt()}°" }, guide.headingOk)
                        if (guide.positionOk && guide.heightOk && !guide.steady) Hint("Hold still", false)
                    }
                }
            }
            // tilt: shows what's needed and sets it with one tap (a camera command, not a flight command)
            val tiltOk = guide?.tiltOk ?: false
            Box(Modifier.size(width = 64.dp, height = 44.dp).clip(RoundedCornerShape(8.dp)).background(if (tiltOk) p.raised else p.caution.copy(alpha = 0.9f))
                .clickable { onTilt(spot.pitchDeg) }.semantics { contentDescription = "Set camera tilt to ${spot.pitchDeg.roundToInt()} degrees" }, contentAlignment = Alignment.Center) {
                Text("Tilt ${spot.pitchDeg.roundToInt()}°", color = if (tiltOk) p.text else p.onLight, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Square(DsIcons.Up, "Previous spot", Modifier.rotate(-90f), onBack)
            Square(DsIcons.Up, "Skip to the next spot", Modifier.rotate(90f), onSkip)
        }
        Square(DsIcons.Close, "Hide the scan guide", Modifier, onHide)
    }
}

@Composable
private fun Hint(text: String?, ok: Boolean) {
    if (text == null) return
    val p = LocalPalette.current
    Text(text, color = if (ok) p.goingHome else p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
}

@Composable
private fun Square(icon: ImageVector, description: String, iconModifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Icon(icon, null, iconModifier.size(20.dp), tint = p.text)
    }
}

/** Map colours for the scan layers (colour-blind safe: yellow target, teal done, light grey to do). */
object ScanColors {
    const val AREA = "#19DFFF"
    const val TODO = "#C5D7E5"
    const val DONE = "#70F2DF"
    const val TARGET = "#FFDA47"
    const val EDGE = "#081522"
    val target = Color(0xFFFFDA47)
}
