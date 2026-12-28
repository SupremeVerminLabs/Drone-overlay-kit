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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.DsSwitch
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.FieldDraft
import com.dronesurvey.core.FieldMode
import com.dronesurvey.core.FieldPlanner
import com.dronesurvey.core.FieldResult
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MissionShape
import com.dronesurvey.core.MissionRoute
import com.dronesurvey.core.Units
import java.util.Locale
import kotlin.math.roundToInt

private fun ftm(m: Double) = FieldPlanner.both(m)
private fun mphms(ms: Double) = String.format(Locale.US, "%.1f mph (%.1f m/s)", ms * 2.23694, ms)
private fun mins(s: Double) = if (s < 60) String.format(Locale.US, "%.0f s", s) else String.format(Locale.US, "%.0f min", s / 60)

@Composable
private fun FBtn(label: String, modifier: Modifier = Modifier, accent: Boolean = false, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    val bg = when { !enabled -> p.surface; accent || selected -> p.accent; else -> p.raised }
    val fg = when { !enabled -> p.disabledText; accent || selected -> p.onLight; else -> p.text }
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, if (enabled) bg else p.border, RoundedCornerShape(8.dp))
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        com.dronesurvey.app.ui.CutText(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun FCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(10.dp)) { content() }
}

@Composable
private fun FTitle(text: String) {
    val p = LocalPalette.current
    Text(text.uppercase(Locale.US), color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
}

/** A label over − value + with 48 dp buttons. */
@Composable
private fun FStep(label: String, value: String, modifier: Modifier = Modifier, tag: String? = null, canMinus: Boolean = true, canPlus: Boolean = true,
                  onMinus: () -> Unit, onPlus: () -> Unit) {
    val p = LocalPalette.current
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(label, color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        Row(verticalAlignment = Alignment.CenterVertically) {
            FSym("−", "$label lower", canMinus, onMinus)
            Text(value, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).let { if (tag != null) it.testTag(tag) else it })
            FSym("+", "$label higher", canPlus, onPlus)
        }
    }
}

@Composable
private fun FSym(sym: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(p.raised).clickable(enabled = enabled, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Text(sym, color = if (enabled) p.text else p.disabledText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FTwo(a: @Composable (Modifier) -> Unit, b: (@Composable (Modifier) -> Unit)?) {
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        a(Modifier.weight(1f).fillMaxHeight())
        if (b != null) b(Modifier.weight(1f).fillMaxHeight()) else Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun FSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).clickable { onChange(!checked) }
        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        DsSwitch(checked) { onChange(it) }
    }
}

/**
 * Field mission builder (feature fork): make a mission on the phone in one of the Windows planner's four modes. The pilot
 * picks a mode, taps the shape on the map (the panel steps aside while tapping), sets the numbers and sees the route, its
 * photo count, spacing and detail as they go. Save writes a `.dsmission` and opens it in the same review as a planner file.
 * Building a mission flies nothing.
 */
@Composable
fun FieldBuilderPanel(modifier: Modifier, f: FieldMissionFeatures, onSave: () -> Unit, onReview: () -> Unit, onClose: () -> Unit) {
    val pal = LocalPalette.current
    val d by f.draft.collectAsState()
    val r by f.result.collectAsState()
    val started by f.started.collectAsState()
    val ground by f.groundStatus.collectAsState()
    val from by f.takeoffFrom.collectAsState()
    val message by f.message.collectAsState()
    val selected by f.selected.collectAsState()
    val res = r
    val ok = res?.mission != null
    CenterPanel(if (started) d.mode.label else "New mission", onClose, modifier.testTag("field-panel"), tag = "FIELD MISSION",
        footer = {
            if (started) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FBtn("Save mission file", Modifier.weight(1f).testTag("field-save"), accent = true, enabled = ok, onClick = onSave)
                FBtn("Review now (not saved)", Modifier.weight(1f).testTag("field-review"), enabled = ok, onClick = onReview)
                FBtn("Start over", Modifier.width(110.dp).testTag("field-reset"), onClick = { f.reset() })
            }
        }) {
        if (message != null) { Text(message!!, color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("field-message")); Gap(6.dp) }
        if (!started) {
            Text("Pick what to fly. You tap it out on the map; nothing flies until you review it and start each leg yourself.", color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Gap(8.dp)
            FTwo({ FBtn("Scan an area\n(mapping grid)", it.testTag("field-mode-scan"), onClick = { f.newMission(FieldMode.SCAN) }) },
                { FBtn("Orbit a pin\n(constant height)", it.testTag("field-mode-orbit"), onClick = { f.newMission(FieldMode.ORBIT) }) })
            Gap(8.dp)
            FTwo({ FBtn("Patrol an area\n(laps)", it.testTag("field-mode-patrol"), onClick = { f.newMission(FieldMode.PATROL) }) },
                { FBtn("Waypoint mission\n(tap each point)", it.testTag("field-mode-waypoints"), onClick = { f.newMission(FieldMode.WAYPOINTS) }) })
            Gap(8.dp)
            Text("It's saved as a .dsmission file, the same as the Windows planner's, and opens in the same review with every warning and lock.",
                color = pal.secondary, fontSize = 12.sp)
            return@CenterPanel
        }

        // ---- mode ----
        FTitle("Mode")
        Gap(4.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (m in FieldMode.entries) FBtn(m.label, Modifier.weight(1f), selected = m == d.mode) { f.setMode(m) }
        }
        Gap(10.dp)

        // ---- takeoff ----
        FCard {
            Column {
                FTitle("Takeoff point (every height is measured from here)")
                Text(if (d.takeoff == null) "Not set yet" else "From $from", color = if (d.takeoff == null) pal.caution else pal.text, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.testTag("field-takeoff"))
                Gap(6.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FBtn("Drone", Modifier.weight(1f)) { f.useDrone(false) }
                    FBtn("Phone", Modifier.weight(1f)) { f.usePhone(false) }
                    FBtn("Tap on map", Modifier.weight(1f).testTag("field-takeoff-tap")) { f.startTapping(FieldTap.TAKEOFF) }
                }
            }
        }
        Gap(8.dp)

        // ---- shape ----
        FCard {
            Column {
                when (d.mode) {
                    FieldMode.ORBIT -> {
                        FTitle("Pin to circle")
                        Text(d.center?.let { c -> d.takeoff?.let { "Set · ${Units.distance(Geo.distanceM(it, c))} from takeoff" } ?: "Set" } ?: "Not set yet",
                            color = if (d.center == null) pal.caution else pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Gap(6.dp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FBtn("Drone", Modifier.weight(1f)) { f.useDrone(true) }
                            FBtn("Phone", Modifier.weight(1f)) { f.usePhone(true) }
                            FBtn("Tap on map", Modifier.weight(1f).testTag("field-pin-tap"), accent = d.center == null) { f.startTapping(FieldTap.PIN) }
                        }
                        if (d.center != null) { Gap(6.dp); Nudge("Fine-tune the pin") { e, n -> f.nudge(FieldMissionFeatures.PIN, e, n) } }
                    }
                    else -> {
                        val n = f.shapeCount()
                        val what = when (d.mode) { FieldMode.SCAN -> "corners"; FieldMode.PATROL -> if (d.closed) "outline corners" else "path points"; else -> "points" }
                        FTitle("${n} $what")
                        Gap(4.dp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FBtn(if (n == 0) "Tap $what on map" else "Add more on map", Modifier.weight(2f).testTag("field-points-tap"), accent = n == 0) { f.startTapping(FieldTap.POINTS) }
                            FBtn("Undo", Modifier.weight(1f), enabled = n > 0) { f.undo() }
                            FBtn("Clear", Modifier.weight(1f), enabled = n > 0) { f.clearShape() }
                        }
                        if (n > 0) {
                            Gap(6.dp)
                            val pts: List<LatLon> = if (d.mode == FieldMode.WAYPOINTS) d.waypoints.map { it.position } else d.points
                            pts.forEachIndexed { i, pt ->
                                val sel = selected == i
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(6.dp))
                                    .background(if (sel) pal.accent.copy(alpha = 0.18f) else pal.surface.copy(alpha = 0.0f)).clickable { f.select(if (sel) null else i) }
                                    .padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("${i + 1}", color = pal.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(26.dp))
                                    Text(d.takeoff?.let { Units.distance(Geo.distanceM(it, pt)) + " from takeoff" } ?: "", color = pal.text, fontSize = 13.sp,
                                        modifier = Modifier.weight(1f), maxLines = 1)
                                    FBtn(if (sel) "Close" else "Edit", Modifier.width(72.dp).testTag("field-point-$i")) { f.select(if (sel) null else i) }
                                }
                                if (sel) {
                                    PointEditor(d, i, f)
                                }
                            }
                        }
                    }
                }
            }
        }
        Gap(8.dp)

        // ---- numbers ----
        FTitle("Settings")
        Gap(4.dp)
        FTwo({ FStep("Height above ground", ftm(d.aglM), it, tag = "field-height", canMinus = d.aglM > FieldPlanner.MIN_AGL_M, canPlus = d.aglM < FieldPlanner.MAX_AGL_M,
                onMinus = { f.update { x -> x.copy(aglM = (x.aglM - 5).coerceAtLeast(FieldPlanner.MIN_AGL_M)) } },
                onPlus = { f.update { x -> x.copy(aglM = (x.aglM + 5).coerceAtMost(FieldPlanner.MAX_AGL_M)) } }) },
            { FStep("Speed (at most 3 m/s)", mphms(d.speedMps), it, canMinus = d.speedMps > 0.5, canPlus = d.speedMps < FieldPlanner.SPEED_CAP_MS,
                onMinus = { f.update { x -> x.copy(speedMps = (x.speedMps - 0.5).coerceAtLeast(0.5)) } },
                onPlus = { f.update { x -> x.copy(speedMps = (x.speedMps + 0.5).coerceAtMost(FieldPlanner.SPEED_CAP_MS)) } }) })
        Gap(8.dp)
        // Safe start: climb straight up over the takeoff before moving toward the first spot (clear the trees first).
        Box(Modifier.testTag("field-safe-start")) {
            FSwitchRow("Climb straight up first (safe start)", d.safeStartM != null) { on ->
                f.update { x -> x.copy(safeStartM = if (on) FieldPlanner.DEFAULT_SAFE_START_M else null) }
            }
        }
        d.safeStartM?.let { safe ->
            Gap(6.dp)
            FTwo({ FStep("Safe start height", ftm(safe), it, tag = "field-safe-height", canMinus = safe > FieldPlanner.MIN_SAFE_START_M, canPlus = safe < FieldPlanner.MAX_AGL_M,
                    onMinus = { f.update { x -> x.copy(safeStartM = ((x.safeStartM ?: safe) - 5).coerceAtLeast(FieldPlanner.MIN_SAFE_START_M)) } },
                    onPlus = { f.update { x -> x.copy(safeStartM = ((x.safeStartM ?: safe) + 5).coerceAtMost(FieldPlanner.MAX_AGL_M)) } }) }, null)
            Text("Above the takeoff. Pick it above the tallest trees around you.", color = pal.secondary, fontSize = 12.sp)
        }
        Gap(8.dp)
        when (d.mode) {
            FieldMode.SCAN -> FieldScanSettings(d, f)
            FieldMode.ORBIT -> OrbitSettings(d, f, res)
            FieldMode.PATROL -> PatrolSettings(d, f)
            FieldMode.WAYPOINTS -> Text("Tap a point's Edit for its own height, facing, camera tilt, photo and hover.", color = pal.secondary, fontSize = 12.sp)
        }
        Gap(10.dp)

        // ---- the result ----
        FCard(Modifier.testTag("field-result")) {
            Column {
                FTitle("The route")
                val m = res?.mission
                if (res == null || m == null) {
                    Text(res?.problem ?: "Tap the shape on the map.", color = pal.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("field-problem"))
                } else {
                    Text("${res.spots} spots · ${res.photos} photos · ${Units.distance(res.distanceM)} · about ${mins(m.appTimeS)} as legs",
                        color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("field-summary"))
                    if (res.photoSpacingM != null && res.lineSpacingM != null) {
                        Text("Photos every ${ftm(res.photoSpacingM!!)}, lines ${ftm(res.lineSpacingM!!)} apart · overlap used ${res.frontUsedPct!!.roundToInt()} % / ${res.sideUsedPct!!.roundToInt()} %",
                            color = pal.text, fontSize = 12.sp)
                    }
                    res.gsdCmPerPx?.let { Text(String.format(Locale.US, "Detail (GSD) %.1f cm (%.2f in) per pixel", it, it / 2.54), color = pal.text, fontSize = 12.sp) }
                    Text("Highest spot ${ftm(m.route.maxOf { it.altM })} above the takeoff" + if (res.terrainFollow) " · follows the ground" else " · ground not followed",
                        color = pal.text, fontSize = 12.sp)
                }
                if (ground != null) Text(ground!!, color = pal.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                res?.notes?.forEach { Text("• $it", color = pal.secondary, fontSize = 12.sp) }
            }
        }
    }
}

/** Fine adjustment by a metre (3 ft) or 5 m (16 ft), for after a tap. */
@Composable
private fun Nudge(label: String, onMove: (Double, Double) -> Unit) {
    val p = LocalPalette.current
    Column {
        Text("$label (3 ft or 16 ft steps)", color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FBtn("N 3 ft", Modifier.weight(1f)) { onMove(0.0, 1.0) }
            FBtn("S 3 ft", Modifier.weight(1f)) { onMove(0.0, -1.0) }
            FBtn("E 3 ft", Modifier.weight(1f)) { onMove(1.0, 0.0) }
            FBtn("W 3 ft", Modifier.weight(1f)) { onMove(-1.0, 0.0) }
        }
        Gap(4.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FBtn("N 16 ft", Modifier.weight(1f)) { onMove(0.0, 5.0) }
            FBtn("S 16 ft", Modifier.weight(1f)) { onMove(0.0, -5.0) }
            FBtn("E 16 ft", Modifier.weight(1f)) { onMove(5.0, 0.0) }
            FBtn("W 16 ft", Modifier.weight(1f)) { onMove(-5.0, 0.0) }
        }
    }
}

/** A selected point: move it (tap or nudge), delete it, and for a waypoint mission its own settings. */
@Composable
private fun PointEditor(d: FieldDraft, i: Int, f: FieldMissionFeatures) {
    val pal = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp, bottom = 6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FBtn("Move: tap new place", Modifier.weight(2f)) { f.startTapping(FieldTap.MOVE, i) }
            FBtn("Delete point", Modifier.weight(1f)) { f.removePoint(i) }
        }
        Gap(6.dp)
        Nudge("Fine-tune point ${i + 1}") { e, n -> f.nudge(i, e, n) }
        val w = d.waypoints.getOrNull(i)
        if (d.mode == FieldMode.WAYPOINTS && w != null) {
            Gap(8.dp)
            val h = w.aglM ?: d.aglM
            FTwo({ FStep("Height above ground", ftm(h) + if (w.aglM == null) " (mission's)" else "", it, canMinus = h > FieldPlanner.MIN_AGL_M, canPlus = h < FieldPlanner.MAX_AGL_M,
                    onMinus = { f.updatePoint(i) { p -> p.copy(aglM = (h - 5).coerceAtLeast(FieldPlanner.MIN_AGL_M)) } },
                    onPlus = { f.updatePoint(i) { p -> p.copy(aglM = (h + 5).coerceAtMost(FieldPlanner.MAX_AGL_M)) } }) },
                { FStep("Camera tilt", "${w.gimbalPitchDeg.roundToInt()}°" + if (w.gimbalPitchDeg <= -89.5) " (straight down)" else if (w.gimbalPitchDeg >= -0.5) " (level)" else "", it,
                    canMinus = w.gimbalPitchDeg > -90, canPlus = w.gimbalPitchDeg < 0,
                    onMinus = { f.updatePoint(i) { p -> p.copy(gimbalPitchDeg = (p.gimbalPitchDeg - 5).coerceAtLeast(-90.0)) } },
                    onPlus = { f.updatePoint(i) { p -> p.copy(gimbalPitchDeg = (p.gimbalPitchDeg + 5).coerceAtMost(0.0)) } }) })
            Gap(6.dp)
            FSwitchRow("Face the way it's flying (follow path)", w.headingDeg == null) { on -> f.updatePoint(i) { p -> p.copy(headingDeg = if (on) null else 0.0) } }
            if (w.headingDeg != null) {
                Gap(6.dp)
                FStep("Facing (true north = 0°)", "${w.headingDeg!!.roundToInt()}° ${compass(w.headingDeg!!)}", Modifier.fillMaxWidth(),
                    onMinus = { f.updatePoint(i) { p -> p.copy(headingDeg = Geo.norm360((p.headingDeg ?: 0.0) - 15)) } },
                    onPlus = { f.updatePoint(i) { p -> p.copy(headingDeg = Geo.norm360((p.headingDeg ?: 0.0) + 15)) } })
            }
            Gap(6.dp)
            FTwo({ FSwitchRow("Take a photo", w.photo) { on -> f.updatePoint(i) { p -> p.copy(photo = on) } } },
                { FStep("Hover", "${w.hoverS.roundToInt()} s", it, canMinus = w.hoverS > 0, canPlus = w.hoverS < 60,
                    onMinus = { f.updatePoint(i) { p -> p.copy(hoverS = (p.hoverS - 1).coerceAtLeast(0.0)) } },
                    onPlus = { f.updatePoint(i) { p -> p.copy(hoverS = (p.hoverS + 1).coerceAtMost(60.0)) } }) })
            Gap(4.dp)
            Text("The app shows each point's actions on arrival; it never presses the shutter or record for you.", color = pal.secondary, fontSize = 11.sp)
        }
    }
}

private fun compass(deg: Double): String = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(((Geo.norm360(deg) + 22.5) % 360) / 45).toInt()]

@Composable
private fun FieldScanSettings(d: FieldDraft, f: FieldMissionFeatures) {
    val pal = LocalPalette.current
    FTwo({ FStep("Front overlap", "${d.frontPct.roundToInt()} %", it, canMinus = d.frontPct > 50, canPlus = d.frontPct < 90,
            onMinus = { f.update { x -> x.copy(frontPct = (x.frontPct - 5).coerceAtLeast(50.0)) } },
            onPlus = { f.update { x -> x.copy(frontPct = (x.frontPct + 5).coerceAtMost(90.0)) } }) },
        { FStep("Side overlap", "${d.sidePct.roundToInt()} %", it, canMinus = d.sidePct > 50, canPlus = d.sidePct < 90,
            onMinus = { f.update { x -> x.copy(sidePct = (x.sidePct - 5).coerceAtLeast(50.0)) } },
            onPlus = { f.update { x -> x.copy(sidePct = (x.sidePct + 5).coerceAtMost(90.0)) } }) })
    Gap(8.dp)
    FTwo({ FStep("Line direction", "${d.angleDeg.roundToInt()}° ${compass(d.angleDeg)}", it,
            onMinus = { f.update { x -> x.copy(angleDeg = Geo.norm360(x.angleDeg - 5)) } },
            onPlus = { f.update { x -> x.copy(angleDeg = Geo.norm360(x.angleDeg + 5)) } }) },
        { FBtn("Fit to longest side", it.testTag("field-fit"), enabled = d.points.size >= 2) { f.fitToLongestSide() } })
    Gap(8.dp)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
        val used = FieldPlanner.effectiveOverlap(d.frontPct, d.sidePct, d.treeDensityPct)
        Text("Tree density: ${d.treeDensityPct.roundToInt()} % (0 open ground, 100 very dense)", color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Slider(d.treeDensityPct.toFloat(), { v -> f.update { x -> x.copy(treeDensityPct = (v / 5f).roundToInt() * 5.0) } }, Modifier.fillMaxWidth().testTag("field-trees"),
            valueRange = 0f..100f)
        Text("More trees: photos and lines closer together for a better 3D model and more ground seen through gaps. Overlap used: front ${used.first.roundToInt()} %, side ${used.second.roundToInt()} %.",
            color = pal.secondary, fontSize = 12.sp)
    }
}

@Composable
private fun OrbitSettings(d: FieldDraft, f: FieldMissionFeatures, r: FieldResult?) {
    val pal = LocalPalette.current
    FTwo({ FStep("Radius", ftm(d.radiusM), it, canMinus = d.radiusM > FieldPlanner.MIN_RADIUS_M, canPlus = d.radiusM < FieldPlanner.MAX_RADIUS_M,
            onMinus = { f.update { x -> x.copy(radiusM = (x.radiusM - 5).coerceAtLeast(FieldPlanner.MIN_RADIUS_M)) } },
            onPlus = { f.update { x -> x.copy(radiusM = (x.radiusM + 5).coerceAtMost(FieldPlanner.MAX_RADIUS_M)) } }) },
        { FStep("Number of photos", "${d.orbitPhotos}", it, canMinus = d.orbitPhotos > 3, canPlus = d.orbitPhotos < FieldPlanner.MAX_ORBIT_PHOTOS,
            onMinus = { f.update { x -> x.copy(orbitPhotos = (x.orbitPhotos - 2).coerceAtLeast(3)) } },
            onPlus = { f.update { x -> x.copy(orbitPhotos = (x.orbitPhotos + 2).coerceAtMost(FieldPlanner.MAX_ORBIT_PHOTOS)) } }) })
    Gap(8.dp)
    FTwo({ FStep("Height of what's circled", ftm(d.targetHeightM), it, canMinus = d.targetHeightM > 0, canPlus = d.targetHeightM < 100,
            onMinus = { f.update { x -> x.copy(targetHeightM = (x.targetHeightM - 1).coerceAtLeast(0.0)) } },
            onPlus = { f.update { x -> x.copy(targetHeightM = (x.targetHeightM + 1).coerceAtMost(100.0)) } }) },
        { Row(it, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FBtn("Clockwise", Modifier.weight(1f).fillMaxHeight(), selected = d.clockwise) { f.update { x -> x.copy(clockwise = true) } }
            FBtn("Counter-clockwise", Modifier.weight(1f).fillMaxHeight(), selected = !d.clockwise) { f.update { x -> x.copy(clockwise = false) } }
        } })
    Gap(6.dp)
    Text("The camera aims at the pin by itself" + (r?.gimbalDeg?.let { " (tilt ${it.roundToInt()}°)" } ?: "") +
        ". The height stays the same above the ground all the way round when ground heights are known. The first photo is on the takeoff side.",
        color = pal.secondary, fontSize = 12.sp)
}

@Composable
private fun PatrolSettings(d: FieldDraft, f: FieldMissionFeatures) {
    val pal = LocalPalette.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FBtn("Outline (loop back to start)", Modifier.weight(1f), selected = d.closed) { f.update { x -> x.copy(closed = true) } }
        FBtn("Path (out and back)", Modifier.weight(1f), selected = !d.closed) { f.update { x -> x.copy(closed = false) } }
    }
    Gap(8.dp)
    FTwo({ FStep("Laps", "${d.laps}", it, canMinus = d.laps > 1, canPlus = d.laps < FieldPlanner.MAX_LAPS,
            onMinus = { f.update { x -> x.copy(laps = (x.laps - 1).coerceAtLeast(1)) } },
            onPlus = { f.update { x -> x.copy(laps = (x.laps + 1).coerceAtMost(FieldPlanner.MAX_LAPS)) } }) },
        { FStep("Photo every", if (d.photoEveryM <= 0) "No photos" else ftm(d.photoEveryM), it, canMinus = d.photoEveryM > 0, canPlus = d.photoEveryM < 200,
            onMinus = { f.update { x -> x.copy(photoEveryM = (x.photoEveryM - 5).let { v -> if (v < 5) 0.0 else v }) } },
            onPlus = { f.update { x -> x.copy(photoEveryM = (x.photoEveryM + 5).coerceAtMost(200.0)) } }) })
    Gap(8.dp)
    FSwitchRow("Video: start at the first spot, stop at the last", d.video) { on -> f.update { x -> x.copy(video = on) } }
    Gap(4.dp)
    Text("The drone faces the way it's flying. The app shows when to start and stop recording; it never presses record for you.", color = pal.secondary, fontSize = 12.sp)
}

/** The bar while the builder is on the map: what a tap does, how many points, Undo and Done. Outside the map's gestures. */
@Composable
fun FieldTapBar(modifier: Modifier, f: FieldMissionFeatures, onDone: () -> Unit) {
    val p = LocalPalette.current
    val tap by f.tap.collectAsState()
    val d by f.draft.collectAsState()
    val r by f.result.collectAsState()
    val n = f.shapeCount()
    Row(modifier.testTag("field-tap-bar").clip(RoundedCornerShape(10.dp)).background(p.surface.copy(alpha = 0.96f)).border(1.5.dp, p.accent, RoundedCornerShape(10.dp))
        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f)) {
            Text(tap.label, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            val line = when (tap) {
                FieldTap.POINTS -> "${d.mode.label}: $n point${if (n == 1) "" else "s"}" + (r?.mission?.let { " · ${r!!.spots} spots, ${r!!.photos} photos" } ?: r?.problem?.let { " · $it" } ?: "")
                FieldTap.TAKEOFF -> "Every height is measured from the takeoff."
                FieldTap.PIN -> "The drone circles this point, facing it."
                FieldTap.MOVE -> "Point ${(f.selected.value ?: 0) + 1} moves where you tap."
                FieldTap.NONE -> ""
            }
            Text(line, color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, modifier = Modifier.testTag("field-tap-line"))
        }
        if (tap == FieldTap.POINTS) FBtn("Undo", Modifier.width(76.dp), enabled = n > 0) { f.undo() }
        FBtn(if (tap == FieldTap.POINTS) "Done" else "Cancel", Modifier.width(88.dp).testTag("field-tap-done"), accent = tap == FieldTap.POINTS) { f.stopTapping(); onDone() }
    }
}

/** What the map draws for the builder: the tapped points numbered, the takeoff, the pin, and the route as built so far. */
fun fieldMapData(d: FieldDraft, r: FieldResult?): ScanMapData {
    val m = r?.mission
    val labels = ArrayList<Pair<LatLon, String>>()
    when (d.mode) {
        FieldMode.WAYPOINTS -> d.waypoints.forEachIndexed { i, w -> labels += w.position to "${i + 1}" }
        FieldMode.ORBIT -> d.center?.let { labels += it to "P" }
        else -> d.points.forEachIndexed { i, p -> labels += p to "${i + 1}" }
    }
    val outline = when (d.mode) {
        FieldMode.SCAN -> if (d.points.size >= 3) listOf<MissionShape>(MissionShape.Area("area", d.points)) else if (d.points.size == 2) listOf(MissionShape.Line("area", d.points)) else emptyList()
        FieldMode.PATROL -> if (d.closed && d.points.size >= 3) listOf(MissionShape.Area("outline", d.points)) else if (d.points.size >= 2) listOf(MissionShape.Line("path", d.points)) else emptyList()
        else -> m?.shapes().orEmpty()
    }
    return ScanMapData(
        area = emptyList(), closed = true,
        spots = m?.let { MissionRoute.spots(it) }.orEmpty(),
        takeoff = d.takeoff, route = m?.route?.map { it.position }.orEmpty(), shapes = outline, labels = labels,
    )
}
