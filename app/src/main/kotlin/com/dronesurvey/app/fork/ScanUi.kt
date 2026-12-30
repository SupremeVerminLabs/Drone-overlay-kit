package com.dronesurvey.app.fork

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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.DsSwitch
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.ScanCapture
import com.dronesurvey.core.ScanPass
import com.dronesurvey.core.ScanPattern
import com.dronesurvey.core.ScanPlan
import com.dronesurvey.core.ScanPlanner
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

/** Two cells side by side; both take the taller one's height when a label wraps (large fonts). */
@Composable
private fun Two(a: @Composable (Modifier) -> Unit, b: (@Composable (Modifier) -> Unit)?) {
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        a(Modifier.weight(1f).fillMaxHeight())
        if (b != null) b(Modifier.weight(1f).fillMaxHeight()) else Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun Btn(label: String, modifier: Modifier = Modifier, accent: Boolean = false, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    val bg = when { !enabled -> p.surface; danger -> p.danger; accent -> p.accent; else -> p.raised }
    val fg = when { !enabled -> p.disabledText; danger -> p.onDanger; accent -> p.onLight; else -> p.text }
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, if (enabled) bg else p.border, RoundedCornerShape(8.dp))
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        com.dronesurvey.app.ui.CutText(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** A card (pack 04): the raised, rounded box each group of the scan panel sits in. */
@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f))) { content() }
}

/** A row card: icon, label, then a value and a switch (when [checked] is set) or a chevron. */
@Composable
private fun RowCard(icon: ImageVector, label: String, modifier: Modifier = Modifier, checked: Boolean? = null, value: String? = null,
                    enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (enabled) p.accent else p.disabledText)
        Text(label, color = if (enabled) p.text else p.disabledText, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (value != null) Text(value, color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        if (checked != null) DsSwitch(checked, enabled) { onClick() } else Icon(DsIcons.Right, null, Modifier.size(18.dp), tint = p.secondary)
    }
}

/** Pack 04 frame 06: a label over − value + (48 dp buttons), in feet. */
@Composable
private fun Stepper(label: String, valueM: Double, stepM: Double, minM: Double, maxM: Double, modifier: Modifier = Modifier, onChange: (Double) -> Unit) {
    val p = LocalPalette.current
    Card(modifier) {
        Column(Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)) {
            Text(label, color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Gap(4.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                StepButton("−", "$label lower", (valueM - stepM).coerceIn(minM, maxM), valueM, onChange)
                Text("${(valueM * FT).roundToInt()} ft", color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                StepButton("+", "$label higher", (valueM + stepM).coerceIn(minM, maxM), valueM, onChange)
            }
        }
    }
}

@Composable
private fun StepButton(sym: String, description: String, next: Double, now: Double, onChange: (Double) -> Unit) {
    val p = LocalPalette.current
    val ok = next != now
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(p.raised).clickable(enabled = ok) { onChange(next) }
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Text(sym, color = if (ok) p.text else p.disabledText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

/** Pack 04 frame 08: a small caption over a big value. */
@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    val p = LocalPalette.current
    Card(modifier) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(label.uppercase(Locale.US), color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(value, color = if (accent) p.accent else p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        }
    }
}

@Composable
private fun Bar(frac: Float, modifier: Modifier = Modifier, height: Int = 8) {
    val p = LocalPalette.current
    Box(modifier.height(height.dp).clip(RoundedCornerShape((height / 2).dp)).background(p.holdTrack)) {
        Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).height(height.dp).background(p.accent))
    }
}

@Composable
private fun Line(text: String, color: Color? = null, bold: Boolean = false, size: Int = 12) {
    val p = LocalPalette.current
    Text(text, color = color ?: p.secondary, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
}

private fun acres(m2: Double) = String.format(Locale.US, "%.2f acres", m2 * FT * FT / SQ_FT_PER_ACRE)
private fun acresShort(m2: Double) = String.format(Locale.US, "%.2f AC", m2 * FT * FT / SQ_FT_PER_ACRE)
private fun ftv(m: Double) = "${(m * FT).roundToInt()}"
private fun dateTime(ms: Long) = SimpleDateFormat("MMM d · h:mm a", Locale.US).format(Date(ms))
private fun modelName(m: DroneModel) = if (m.known) m.label.removePrefix("DJI ") else "Mavic Air 2"
private fun modelShort(m: DroneModel) = if (m.known) m.short else "Air 2"
/** The next drone to plan for, in the order the app lists them; the photo width follows the camera unless it was changed. */
private fun ScanSettings.nextModel(): ScanSettings {
    val all = DroneModel.entries.filter { it.known }
    val next = all[(all.indexOf(model) + 1) % all.size]
    return copy(model = next, imageWidthPx = if (imageWidthPx == model.photoWidthPx) next.photoWidthPx else imageWidthPx)
}

/** Which part of the scan panel is showing. */
private enum class ScanView { MAIN, SHAPES, PAST }

/**
 * Scan an area (feature fork, Astra pack 04 frames 02–09, 14–17, 33): pick or draw the area, set the height above the
 * treetops and the capture options, see what the plan adds up to, start; or, with a scan running, its progress, pass
 * breakdown, the hand-over files and ending it (second press). Past scans and the saved-files receipt are views of the
 * same panel. The footer stays pinned while the body scrolls.
 */
@Composable
fun ScanPanel(
    modifier: Modifier, settings: ScanSettings, draft: List<LatLon>, plan: ScanPlan?, terrainStatus: String?, session: ScanSession?,
    past: List<ScanSummary>, message: String?, shapes: List<Pair<String, List<LatLon>>>,
    onSettings: ((ScanSettings) -> ScanSettings) -> Unit, onDraw: () -> Unit, onShape: (List<LatLon>) -> Unit, onClear: () -> Unit,
    onStart: () -> Unit, onLead: () -> Unit, onExport: (String?) -> Unit, onEnd: () -> Unit, onDeletePast: (String) -> Unit, onClose: () -> Unit,
    /** Set only after a hand-over zip was really written; closing the receipt calls [onReceiptDone]. */
    receipt: ScanReceipt? = null, onReceiptDone: () -> Unit = {},
) {
    val pal = LocalPalette.current
    var wanted by remember { mutableStateOf(ScanView.MAIN) }
    var confirmEnd by remember { mutableStateOf(false) }
    LaunchedEffect(confirmEnd) { if (confirmEnd) { delay(3000); confirmEnd = false } }
    val view = when {
        wanted == ScanView.PAST && past.isEmpty() -> ScanView.MAIN
        wanted == ScanView.SHAPES && (shapes.isEmpty() || session != null) -> ScanView.MAIN
        else -> wanted
    }
    val panel = modifier.testTag("scan-panel")

    // ---- frame 17: the receipt after a successful save ----
    if (receipt != null) {
        CenterPanel("Scan files saved", onReceiptDone, panel, tag = "ZIP / ${receipt.photos} LOGGED") {
            for (row in receipt.files.chunked(2)) {
                val second = row.getOrNull(1)
                val b: (@Composable (Modifier) -> Unit)? = if (second != null) ({ m -> FileCell(second, m) }) else null
                Two({ FileCell(row[0], it) }, b)
                Gap(8.dp)
            }
            Gap(4.dp)
            Line("Copy photos separately from the SD card.", pal.caution, bold = true, size = 14)
            Gap(4.dp)
            Line("The ZIP includes locations and processing notes.")
        }
        return
    }

    // ---- frame 03: pick a KML shape ----
    if (view == ScanView.SHAPES) {
        CenterPanel("Use a KML shape", { wanted = ScanView.MAIN }, panel, tag = "SCAN AREA") {
            for ((name, ring) in shapes.take(20)) {
                RowCard(ForkIcons.Boundary, name.ifBlank { "Shape" }, Modifier.fillMaxWidth(), value = acres(ScanPlanner.areaM2(ring))) {
                    wanted = ScanView.MAIN; onShape(ring)
                }
                Gap(8.dp)
            }
        }
        return
    }

    // ---- frame 16: past scans ----
    if (view == ScanView.PAST) {
        CenterPanel("Past scans", { wanted = ScanView.MAIN }, panel, tag = "ON THIS PHONE") {
            if (message != null) { Line(message, pal.accent, bold = true, size = 13); Gap(8.dp) }
            for (s in past.take(20)) {
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.heightIn(min = 64.dp).padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(dateTime(s.createdMs), color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            Text("${s.done} / ${s.total} spots · ${s.photos} photos", color = pal.secondary, fontSize = 12.sp, maxLines = 2)
                        }
                        Btn("Save files", Modifier.width(104.dp)) { onExport(s.id) }
                        PastDelete { onDeletePast(s.id) }
                    }
                }
                Gap(8.dp)
            }
        }
        return
    }

    // ---- a scan running: frames 14, 15, 33 ----
    if (session != null) {
        CenterPanel("Scan in progress", onClose, panel, tag = "BATTERY ${session.battery} / ${session.plan.batteries}", footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Lead me", Modifier.weight(1f).testTag("scan-lead"), accent = true, onClick = onLead)
                Btn("Save files", Modifier.weight(0.9f)) { onExport(null) }
                Btn(if (confirmEnd) "Tap again to end" else "End scan", Modifier.weight(1.25f), danger = confirmEnd) {
                    if (confirmEnd) { confirmEnd = false; onEnd() } else confirmEnd = true
                }
            }
        }) {
            if (message != null) { Line(message, pal.accent, bold = true, size = 13); Gap(6.dp) }
            ScanProgress(session, confirmEnd)
            if (past.isNotEmpty()) {
                Gap(10.dp)
                RowCard(ForkIcons.Archive, "Past scans", Modifier.fillMaxWidth(), value = "${past.size}") { wanted = ScanView.PAST }
            }
        }
        return
    }

    // ---- planning: frames 02, 04–09 ----
    val area = draft.size >= 3
    val tag = if (area) "${draft.size} CORNERS / ${acresShort(ScanPlanner.areaM2(draft))}" else "MANUAL FLIGHT"
    val spots = plan?.spots?.size ?: 0
    CenterPanel("Scan an area", onClose, panel, tag = tag, footer = {
        Btn(if (spots > 0) "Start guided scan · $spots spots" else "Start guided scan", Modifier.fillMaxWidth().testTag("scan-start"),
            accent = true, enabled = spots > 0, onClick = onStart)
    }) {
        if (message != null) { Line(message, pal.accent, bold = true, size = 13); Gap(8.dp) }
        // the boundary
        if (draft.isEmpty()) {
            Line("Choose a boundary to plan your photo spots.", pal.text, bold = true, size = 14)
            Gap(8.dp)
            Two({ RowCard(ForkIcons.Boundary, "Draw on map", it.testTag("scan-draw"), onClick = onDraw) },
                { RowCard(DsIcons.Layers, "Use a KML shape", it, enabled = shapes.isNotEmpty()) { wanted = ScanView.SHAPES } })
            if (shapes.isEmpty()) { Gap(4.dp); Line("Turn on a KML file that has an area shape to pick it here.") }
        } else {
            Line(if (!area) "${draft.size} of at least 3 corners. Tap Change on map to add more."
                else "Area: ${draft.size} corners · ${acres(ScanPlanner.areaM2(draft))}", if (area) pal.text else pal.caution, bold = true, size = 14)
            Gap(8.dp)
            Two({ RowCard(ForkIcons.Boundary, "Change on map", it.testTag("scan-draw"), onClick = onDraw) },
                { RowCard(DsIcons.Close, "Clear area", it, onClick = onClear) })
            if (shapes.isNotEmpty()) { Gap(8.dp); RowCard(DsIcons.Layers, "Use a KML shape", Modifier.fillMaxWidth()) { wanted = ScanView.SHAPES } }
        }
        Gap(12.dp)
        // frame 06: heights
        Two({ Stepper("Height above treetops", settings.aboveTreesM, 5 / FT, ScanSettings.MIN_ABOVE_TREES_M, ScanSettings.MAX_ABOVE_TREES_M, it) { v -> onSettings { s -> s.copy(aboveTreesM = v) } } },
            { Stepper("Tallest tree", settings.treeHeightM, 5 / FT, 0.0, ScanSettings.MAX_TREE_M, it) { v -> onSettings { s -> s.copy(treeHeightM = v) } } })
        Gap(6.dp)
        Line("${ftv(settings.aboveGroundM)} ft above ground · You fly each spot manually.", pal.text)
        Gap(12.dp)
        // frame 07: capture options
        Two({ RowCard(ForkIcons.Pass, "3D · two 45° passes", it, checked = settings.pattern == ScanPattern.THREE_D) {
                onSettings { s -> s.copy(pattern = if (s.pattern == ScanPattern.THREE_D) ScanPattern.MAP else ScanPattern.THREE_D) } } },
            { RowCard(ForkIcons.Canopy, "Dense trees", it, checked = settings.dense) { onSettings { s -> s.withDense(!s.dense) } } })
        Gap(8.dp)
        Two({ RowCard(DsIcons.Video, "Video capture", it, checked = settings.capture == ScanCapture.VIDEO) {
                onSettings { s -> s.copy(capture = if (s.capture == ScanCapture.VIDEO) ScanCapture.PHOTOS else ScanCapture.VIDEO) } } },
            { RowCard(DsIcons.Drone, modelName(settings.model), it) {
                onSettings { s -> s.nextModel() } } })
        if (plan != null) { Gap(12.dp); PlanSummary(plan, terrainStatus) }
        Gap(8.dp)
        Line("You fly every spot with the sticks. The app points the way, counts the photos and never moves the drone.")
        if (past.isNotEmpty()) {
            Gap(10.dp)
            RowCard(ForkIcons.Archive, "Past scans", Modifier.fillMaxWidth(), value = "${past.size}") { wanted = ScanView.PAST }
        }
    }
}

@Composable
private fun FileCell(name: String, modifier: Modifier) {
    val p = LocalPalette.current
    Row(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(DsIcons.File, null, Modifier.size(20.dp), tint = p.accent)
        com.dronesurvey.app.ui.CutText(name, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PastDelete(onDelete: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) { if (armed) { delay(3000); armed = false } }
    Btn(if (armed) "Tap again" else "Delete", Modifier.width(96.dp), danger = armed) { if (armed) { armed = false; onDelete() } else armed = true }
}

/** Frames 08 and 09: the estimate tiles, the pass split, detail and spacing, then the lidar ground coverage. */
@Composable
private fun PlanSummary(plan: ScanPlan, terrainStatus: String?) {
    val pal = LocalPalette.current
    if (plan.spots.isEmpty()) {
        plan.warnings.forEach { Line(it, pal.caution, bold = true, size = 13) }
        return
    }
    val st = plan.settings
    val by = plan.countByPass
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Stat("Photo spots", "${plan.spots.size}", Modifier.weight(1f).fillMaxHeight(), accent = true)
        Stat("Flight time", "≈ ${plan.minutes.roundToInt()} min", Modifier.weight(1f).fillMaxHeight())
        Stat("Batteries", "${plan.batteries} · ${modelShort(st.model)}", Modifier.weight(1f).fillMaxHeight())
    }
    Gap(8.dp)
    Line(ScanPass.entries.mapNotNull { ps -> by[ps]?.let { n -> if (ps == ScanPass.NADIR) "$n down" else "$n at ${ps.short}" } }.joinToString(" / "),
        pal.text, bold = true, size = 13)
    val n = plan.nadirSpacing
    Line(String.format(Locale.US, "≈ %.2f in/px", plan.detailCmPerPx / 2.54) + " · ${ftv(n.forwardM)} ft along · ${ftv(n.sideM)} ft between lines")
    Line("About ${ScanPlanner.batteryMinutes(st.model).roundToInt()} min of flying per ${modelShort(st.model)} battery")
    if (plan.batteries > 1) Line("Estimated battery change before spot " + plan.batteryStarts.drop(1).joinToString(", ") + ".")
    val lo = plan.minHeightM
    val hi = plan.maxHeightM
    if (lo != null && hi != null) Line(if (abs(hi - lo) < 1) "${ftv(hi)} ft above take-off" else "${ftv(lo)} to ${ftv(hi)} ft above take-off")
    // frame 09: how many spots have lidar ground heights
    Gap(10.dp)
    val known = plan.groundKnownCount
    val total = plan.spots.size
    Line("Lidar heights for $known of $total spots", pal.text, bold = true, size = 14)
    Gap(6.dp)
    Bar(if (total == 0) 0f else known.toFloat() / total, Modifier.fillMaxWidth(), height = 6)
    Gap(6.dp)
    val missing = total - known
    if (missing > 0) Line(if (missing == 1) "1 spot lacks ground data. Check its height." else "$missing spots lack ground data. Check those heights.",
        pal.caution, bold = true, size = 13)
    if (terrainStatus != null) Line(terrainStatus, pal.secondary, bold = true)
    plan.warnings.forEach { Line(it, pal.caution, bold = true) }
}

/** Frames 14, 15 and 33: spots done, photos, the next spot, off-plan photos kept apart, and each pass's own bar. */
@Composable
private fun ScanProgress(s: ScanSession, confirmEnd: Boolean) {
    val pal = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${s.doneCount} of ${s.total} spots done", color = pal.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text("${s.shots.size} photos", color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
    Gap(6.dp)
    Bar(if (s.total == 0) 0f else s.doneCount.toFloat() / s.total, Modifier.fillMaxWidth())
    Gap(8.dp)
    s.targetSpot?.let { Line("Next / Spot ${it.index + 1} · ${it.pass.short} · ${ftv(it.heightM)} ft above takeoff", pal.text, bold = true, size = 13) }
    if (confirmEnd) {
        Gap(4.dp)
        Line("End this scan? It stays available under Past scans.", pal.caution, bold = true, size = 13)
    } else {
        val off = s.shots.count { it.spot == null }
        if (off > 0) Line(if (off == 1) "1 photo away from planned spots" else "$off photos away from planned spots")
    }
    if (s.finished) { Gap(4.dp); Line("Every spot is done. Save the files, land, then copy the photos from the SD card.", pal.accent, bold = true, size = 13) }
    // frame 33: each pass's own progress
    val by = s.plan.countByPass
    if (by.size > 1) {
        Gap(10.dp)
        for (ps in ScanPass.entries) {
            val total = by[ps] ?: continue
            val done = s.countDone(ps)
            Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(ps.short, color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 56.dp))
                Bar(if (total == 0) 0f else done.toFloat() / total, Modifier.weight(1f))
                Text("$done / $total", color = pal.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
    Gap(6.dp)
    Line(if (s.plan.settings.capture == ScanCapture.VIDEO) "Record video and fly through each spot slowly; spots tick off as you pass them."
        else "Stop at each spot and take the photo with the shutter; a photo within about 13 ft of a spot counts for it.")
}

/**
 * Frames 04 and 05: while drawing, how many corners (and the area once there are three), Undo, Clear and Done. It sits in
 * the bottom centre slot, outside the map's gesture layer, so taps on it never add a corner.
 */
@Composable
fun ScanDrawBar(modifier: Modifier, corners: Int, problem: String?, onUndo: () -> Unit, onClear: () -> Unit, onDone: () -> Unit, areaM2: Double? = null) {
    val p = LocalPalette.current
    Row(modifier.testTag("scan-draw-bar").clip(RoundedCornerShape(10.dp)).background(p.surface.copy(alpha = 0.96f)).border(1.5.dp, p.accent, RoundedCornerShape(10.dp))
        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Tap to add corners", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            val short = corners < 3
            val line = when {
                short -> "$corners of at least 3 corners"
                problem != null -> problem
                areaM2 != null -> "$corners corners · ${acres(areaM2)}"
                else -> "$corners corners"
            }
            Text(line, color = if (short || problem != null) p.caution else p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        }
        Btn("Undo", Modifier.width(76.dp), enabled = corners > 0, onClick = onUndo)
        Btn("Clear", Modifier.width(76.dp), enabled = corners > 0, onClick = onClear)
        Btn("Done", Modifier.width(88.dp), accent = true, onClick = onDone)
    }
}

/**
 * The lead-to-spot card (frames 10–13, 31, 35, 36): which spot, how far, then height, heading and tilt to fix, and "On
 * spot" when all match. Yellow edge and arrow while leading, teal with a tick on the spot, grey with an info mark while the
 * position is unknown. Arrows and words only; it never moves the drone. [onTilt] asks the gimbal for the spot's tilt.
 * The arrow follows the direction to the spot relative to the reported yaw; the turn text is the photo heading wanted.
 */
@Composable
fun ScanGuideCard(
    modifier: Modifier, session: ScanSession, guide: SpotGuide?, video: Boolean,
    onBack: () -> Unit, onSkip: () -> Unit, onTilt: (Double) -> Unit, onHide: () -> Unit, onOpen: () -> Unit,
) {
    val p = LocalPalette.current
    val spot = guide?.spot ?: session.targetSpot
    val on = guide?.onSpot == true
    val waiting = spot != null && guide == null
    val edge = when { spot == null || on -> p.accent; waiting -> p.secondary; else -> ScanColors.target }
    val title = when { on -> p.accent; waiting -> p.text; else -> ScanColors.target }
    Row(modifier.testTag("scan-guide").clip(RoundedCornerShape(9.dp)).background(p.base.copy(alpha = 0.94f)).border(if (on) 2.5.dp else 1.5.dp, edge, RoundedCornerShape(9.dp))
        .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (spot == null) {
            Icon(DsIcons.Check, null, Modifier.size(26.dp), tint = p.accent)
            Text("All ${session.total} spots done", color = p.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).clickable(onClick = onOpen).padding(vertical = 12.dp))
        } else {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                val rel = guide?.relBearingDeg
                when {
                    on -> Icon(DsIcons.Check, "On spot", Modifier.size(26.dp), tint = p.accent)
                    guide == null -> Icon(DsIcons.Info, "Waiting for position", Modifier.size(24.dp), tint = p.text)
                    rel != null && guide.distanceM > 1.0 -> Icon(DsIcons.Drone, null, Modifier.size(26.dp).rotate(rel.toFloat()), tint = ScanColors.target)
                    else -> Icon(ForkIcons.Spot, null, Modifier.size(24.dp), tint = ScanColors.target)
                }
            }
            Column(Modifier.weight(1f).clickable(onClick = onOpen)) {
                com.dronesurvey.app.ui.CutText("${spot.index + 1} / ${session.total} · ${spot.pass.short}" + (guide?.let { " · " + Units.distance(it.distanceM) } ?: ""),
                    color = title, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                com.dronesurvey.app.ui.CutText(hints(guide, spot.pass, spot.pitchDeg, video), color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // tilt: what the spot needs, sent with one tap (a gimbal request only); unavailable while the position is unknown
            val tiltOk = guide?.tiltOk ?: false
            val tiltBg = when { guide == null -> Color.Transparent; tiltOk -> p.raised; else -> p.accent }
            Box(Modifier.size(width = 80.dp, height = 48.dp).clip(RoundedCornerShape(8.dp)).background(tiltBg)
                .border(1.dp, if (guide == null) p.border else tiltBg, RoundedCornerShape(8.dp))
                .clickable(enabled = guide != null) { onTilt(spot.pitchDeg) }
                .semantics { contentDescription = if (guide == null) "Camera tilt unavailable" else "Set camera tilt to ${spot.pitchDeg.roundToInt()} degrees" },
                contentAlignment = Alignment.Center) {
                Text(if (guide == null) "Tilt —" else "Tilt ${spot.pitchDeg.roundToInt()}°",
                    color = when { guide == null -> p.disabledText; tiltOk -> p.text; else -> p.onLight }, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Square(DsIcons.Right, "Previous spot", Modifier.rotate(180f), onBack)
            Square(DsIcons.Right, "Skip to the next spot", Modifier, onSkip)
        }
        Square(DsIcons.Close, "Hide the scan guide", Modifier, onHide)
    }
}

/** The second line of the guide card (frame 36): what's left to fix, in the order a pilot fixes it. */
private fun hints(g: SpotGuide?, pass: ScanPass, pitchDeg: Double, video: Boolean): String {
    if (g == null) return "Waiting for position"
    if (g.onSpot) return if (video) "On spot · keep recording" else "On spot · take the photo"
    if (g.positionOk && g.heightOk && g.headingOk && g.tiltOk && !g.steady) return "Height OK · Hold still"
    val c = g.climbM
    val height = when { g.heightOk -> "Height OK"; c == null -> "Height —"; c > 0 -> "↑ ${ftv(c)} ft"; else -> "↓ ${ftv(-c)} ft" }
    val second = if (pass != ScanPass.NADIR) {
        val d = g.turnDeg
        when { g.headingOk -> "Heading OK"; d == null -> "Heading —"; d > 0 -> "Turn right ${abs(d).roundToInt()}°"; else -> "Turn left ${abs(d).roundToInt()}°" }
    } else if (!g.tiltOk) "Tilt ${pitchDeg.roundToInt()}°" else null
    return listOfNotNull(height, second).joinToString(" · ")
}

@Composable
private fun Square(icon: ImageVector, description: String, iconModifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(p.raised).clickable(onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center) {
        Icon(icon, null, iconModifier.size(20.dp), tint = p.text)
    }
}

/**
 * Photos by distance (core/HandMapping.kt): the line being flown, how far off it the drone is and which way to steer, the
 * speed that keeps a photo every few feet, and the switch for the app's photos. The pilot flies; [onAuto] only lets the app
 * ask the camera for single photos while the drone is on the line. Next line moves the guide only.
 */
@Composable
fun HandMapCard(
    modifier: Modifier, session: ScanSession, guide: com.dronesurvey.core.LineGuide?, auto: Boolean,
    onAuto: (Boolean) -> Unit, onNextLine: () -> Unit, onSpots: () -> Unit, onOpen: () -> Unit,
    /** Tilts the camera to the line's planned tilt (the Tilt button, shown only while the card asks for that). */
    onTilt: (Double) -> Unit = {},
) {
    val p = LocalPalette.current
    val done = session.targetSpot == null
    val tiltAsked = guide != null && lineHints(guide).startsWith("Tilt camera")
    val on = guide?.onLine == true
    val warn = guide != null && (guide.tooFast || !guide.heightOk)
    val edge = when { done -> p.accent; guide == null -> p.secondary; warn -> p.caution; on -> p.accent; else -> ScanColors.target }
    Row(modifier.testTag("handmap-card").clip(RoundedCornerShape(9.dp)).background(p.base.copy(alpha = 0.94f)).border(if (on) 2.5.dp else 1.5.dp, edge, RoundedCornerShape(9.dp))
        .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            val rel = guide?.relBearingDeg
            when {
                done -> Icon(DsIcons.Check, null, Modifier.size(26.dp), tint = p.accent)
                guide == null -> Icon(DsIcons.Info, "Waiting for position", Modifier.size(24.dp), tint = p.text)
                rel != null -> Icon(DsIcons.Drone, null, Modifier.size(26.dp).rotate(rel.toFloat()), tint = edge)
                else -> Icon(ForkIcons.Spot, null, Modifier.size(24.dp), tint = edge)
            }
        }
        Column(Modifier.weight(1f).clickable(onClick = onOpen)) {
            val title = when {
                done -> "All ${session.total} spots done"
                guide == null -> "Photos by distance"
                else -> "Line ${guide.number}/${guide.lines} · ${Units.distance(guide.leftM)} left"
            }
            com.dronesurvey.app.ui.CutText(title, color = if (on || done) p.accent else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("handmap-title"))
            com.dronesurvey.app.ui.CutText(lineHints(guide), color = if (warn) p.caution else p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("handmap-hint"))
        }
        // a visible button for the tilt, so a tap on the card always does the same thing (opens the mission)
        if (tiltAsked && guide != null) {
            Box(Modifier.size(width = 56.dp, height = 48.dp).clip(RoundedCornerShape(8.dp)).background(p.raised).clickable { onTilt(guide.plannedPitchDeg) }
                .semantics { contentDescription = "Tilt the camera to the line's planned tilt" }.testTag("handmap-tilt"),
                contentAlignment = Alignment.Center) {
                Text("Tilt", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        val bg = if (auto) p.accent else p.raised
        Box(Modifier.size(width = 72.dp, height = 48.dp).clip(RoundedCornerShape(8.dp)).background(bg).clickable(enabled = !done) { onAuto(!auto) }
            .semantics { contentDescription = if (auto) "Stop the app's photos" else "Let the app take the photos" }.testTag("handmap-auto"),
            contentAlignment = Alignment.Center) {
            Text(if (auto) "Photos on" else "Photos off", color = if (auto) p.onLight else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        // Next line wraps round to the first line not done, so one button is enough on a phone
        Square(DsIcons.Right, "Next line", Modifier, onNextLine)
        Square(DsIcons.Close, "Back to spot by spot", Modifier, onSpots)
    }
}

/** The second line of the hand-mapping card, short enough for a phone: onto the line first, then height, then speed. */
private fun lineHints(g: com.dronesurvey.core.LineGuide?): String {
    if (g == null) return "Waiting for position"
    val c = g.climbM
    val turn = g.turnDeg
    val tilt = g.tiltDeg
    return when {
        g.alongM < -g.spacingM -> "To the start · ${Units.distance(-g.alongM)}"
        !g.onLine -> (if (g.crossM > 0) "← " else "→ ") + "${ftv(kotlin.math.abs(g.crossM))} ft to the line"
        !g.heightOk && c != null -> (if (c > 0) "↑ " else "↓ ") + "${ftv(kotlin.math.abs(c))} ft to line height"
        turn != null && kotlin.math.abs(turn) > 25 -> "Turn nose " + (if (turn > 0) "→ " else "← ") + "${kotlin.math.abs(turn).toInt()}° to face the planned way"
        tilt != null && kotlin.math.abs(tilt) > 10 -> "Tilt camera to " + (if (g.plannedPitchDeg > -5) "level" else "${-g.plannedPitchDeg.toInt()}° down")
        g.tooFast -> "Slow to ${Units.mph(g.maxSpeedMs)}"
        else -> "On line · under ${Units.mph(g.maxSpeedMs)}"
    }
}

/** Frame 34: a small chip while a landing prompt has the screen, so the scan's state stays visible without competing. */
@Composable
fun ScanPausedChip(modifier: Modifier, session: ScanSession) {
    val p = LocalPalette.current
    Row(modifier.testTag("scan-paused").clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.92f)).border(1.dp, p.border, RoundedCornerShape(8.dp))
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(ForkIcons.Scan, null, Modifier.size(18.dp), tint = p.text)
        Text("Scan paused · ${session.doneCount} of ${session.total} captured", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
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
