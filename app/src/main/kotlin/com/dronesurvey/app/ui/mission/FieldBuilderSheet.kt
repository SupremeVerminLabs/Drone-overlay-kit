package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.fork.FieldMissionFeatures
import com.dronesurvey.app.fork.FieldTap
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.DroneSpecs
import com.dronesurvey.core.FieldDraft
import com.dronesurvey.core.FieldMode
import com.dronesurvey.core.FieldPlanner
import com.dronesurvey.core.FieldResult
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Units
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt

fun modeIcon(m: FieldMode): ImageVector = when (m) { FieldMode.SCAN -> MIcons.Scan; FieldMode.ORBIT -> MIcons.Orbit; FieldMode.PATROL -> MIcons.Patrol; FieldMode.WAYPOINTS -> MIcons.Waypoint }

private fun mph(ms: Double) = String.format(Locale.US, "%.0f mph", ms * 2.23694)
private fun compass(deg: Double): String = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(((Geo.norm360(deg) + 22.5) % 360) / 45).toInt()]

private fun ch(label: String, on: Boolean, act: () -> Unit): Triple<String, Boolean, () -> Unit> = Triple(label, on, act)

/** One whole-cell setting being edited: its value with the reference beside it, − and +, or a set of choices. */
private class CellSpec(
    val label: String, val value: String, val ref: String? = null,
    val minus: (() -> Unit)? = null, val plus: (() -> Unit)? = null, val canMinus: Boolean = true, val canPlus: Boolean = true,
    val choices: List<Triple<String, Boolean, () -> Unit>> = emptyList(), val note: String? = null,
    /** Choices per row; long names (the drones) take two. */
    val perRow: Int = 3,
)

/**
 * Pack 07 frames 21 and 25-29: the field mission builder in the centre sheet. First the four modes as tiles; then each
 * mode's settings as whole cells beside a mini map that reopens the point editor, with Start over (asks first), Save mission
 * file and Review (unsaved). Only the settings the builder already has are offered; building flies nothing.
 */
@Composable
fun FieldBuilderSheet(modifier: Modifier, f: FieldMissionFeatures, ui: MissionUiState, onSave: () -> Unit, onReview: () -> Unit, onEditPoints: () -> Unit,
                      onClose: () -> Unit) {
    val p = LocalPalette.current
    val started by f.started.collectAsState()
    val d by f.draft.collectAsState()
    val r by f.result.collectAsState()
    val ground by f.groundStatus.collectAsState()
    val from by f.takeoffFrom.collectAsState()
    val message by f.message.collectAsState()
    var edit by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var shape by remember { mutableStateOf<String?>(null) }

    if (!started) {
        MSheet("New field mission", onClose, modifier.testTag("field-panel"), icon = MIcons.Plus, tag = "CHOOSE A MODE") {
            MPair(a = { MTile(MIcons.Scan, "Scan an area", "Parallel passes", it.heightIn(min = 74.dp).testTag("field-mode-scan")) { f.newMission(FieldMode.SCAN) } },
                b = { MTile(MIcons.Orbit, "Orbit a pin", "Circle one target", it.heightIn(min = 74.dp).testTag("field-mode-orbit")) { f.newMission(FieldMode.ORBIT) } })
            Gap(8.dp)
            MPair(a = { MTile(MIcons.Patrol, "Patrol an area", "Repeat a boundary", it.heightIn(min = 74.dp).testTag("field-mode-patrol")) { f.newMission(FieldMode.PATROL) } },
                b = { MTile(MIcons.Waypoint, "Waypoints", "Link individual spots", it.heightIn(min = 74.dp).testTag("field-mode-waypoints")) { f.newMission(FieldMode.WAYPOINTS) } })
            Gap(8.dp)
            MPair(a = { MTile(MIcons.Scan, "Corridor", "Draw or import a line", it.heightIn(min = 74.dp)) { shape = "Corridor"; f.newMission(FieldMode.WAYPOINTS) } },
                b = { MTile(MIcons.Orbit, "Face point", "Pick a target", it.heightIn(min = 74.dp)) { shape = "Face point"; f.newMission(FieldMode.WAYPOINTS) } })
            Text("Saved as a .dsmission file, the same as the Windows planner's, and opened in the same review with every warning and lock.",
                color = p.secondary, fontSize = 12.sp)
        }
        return
    }

    // Start over asks first: the draft is dropped only on Discard
    if (confirmReset) {
        MSheet("Start over?", { confirmReset = false }, modifier.testTag("field-panel"), icon = MIcons.Undo, tag = d.mode.label.uppercase(), footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MButton("Keep editing", Modifier.weight(1f).testTag("field-reset-keep"), kind = MKind.PRIMARY) { confirmReset = false }
                MButton("Discard draft", Modifier.weight(1f).testTag("field-reset-confirm"), kind = MKind.WARN) { confirmReset = false; edit = null; ui.pointSettings = null; shape = null; f.reset() }
            }
        }) {
            Text("This drops the draft: ${f.shapeCount()} point${if (f.shapeCount() == 1) "" else "s"} and its settings. A saved mission file isn't touched.",
                color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        return
    }

    // a waypoint's own settings (from the point editor's Settings)
    val pi = ui.pointSettings
    val ek = edit
    val spec = when {
        ek != null -> cellSpec(ek, d, r, f, pi, from)
        else -> null
    }
    if (spec != null) {
        MSheet(spec.label, { edit = null }, modifier.testTag("field-panel"), icon = modeIcon(d.mode), tag = "EDIT", footer = {
            MButton("Done", Modifier.fillMaxWidth().testTag("field-cell-done"), kind = MKind.PRIMARY, icon = MIcons.Check) { edit = null }
        }) { CellEditor(spec) }
        return
    }
    if (pi != null && d.mode == FieldMode.WAYPOINTS && pi < d.waypoints.size) {
        PointSettings(modifier, d, pi, onEdit = { edit = it }, onClose = { ui.pointSettings = null })
        return
    }

    val res = r
    val ok = res?.mission != null && shape == null
    MSheet(d.mode.label, onClose, modifier.testTag("field-panel"), icon = modeIcon(d.mode), tag = "FIELD SETTINGS", footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MButton("Start over", Modifier.weight(0.8f).testTag("field-reset")) { confirmReset = true }
            MButton("Save mission file", Modifier.weight(1.5f).testTag("field-save"), icon = MIcons.Save, enabled = ok, onClick = onSave)
            MButton("Review", Modifier.weight(0.9f).testTag("field-review"), kind = MKind.PRIMARY, icon = MIcons.Right, enabled = ok, onClick = onReview)
        }
    }) {
        if (message != null) { Text(message!!, color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("field-message")); Gap(6.dp) }
        if (d.mode == FieldMode.ORBIT || d.mode == FieldMode.WAYPOINTS) {
            FieldShapeTools(d, f, shape) { shape=it }
            Gap(8.dp)
        }
        val keys = cellKeys(d.mode)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniMap(d, res, Modifier.weight(0.8f).height(116.dp), onEditPoints)
            Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in keys.take(4).chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (k in row) SettingCell(k, d, res, f, from, Modifier.weight(1f)) { edit = k }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        Gap(8.dp)
        for (row in keys.drop(4).chunked(3)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in row) SettingCell(k, d, res, f, from, Modifier.weight(1f)) { edit = k }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Gap(8.dp)
        }
        // the route as built so far, or why it can't be built yet
        Column(Modifier.fillMaxWidth().testTag("field-result")) {
            val m = res?.mission
            if (res == null || m == null) Text(res?.problem ?: "Tap Edit points to set the shape on the map.", color = p.caution, fontSize = 13.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.testTag("field-problem"))
            else {
                Text("${res.spots} spots · ${res.photos} photos · ${Units.distance(res.distanceM)} · about ${shortTime(m.appTimeS)} as legs",
                    color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("field-summary"))
                res.gsdCmPerPx?.let { Text(String.format(Locale.US, "Detail %.1f cm (%.2f in) per pixel", it, it / 2.54), color = p.text, fontSize = 12.sp) }
                Text("Highest spot ${Units.ft(m.route.maxOf { it.altM })} above the takeoff" + if (res.terrainFollow) " · follows the ground" else " · ground not followed",
                    color = p.text, fontSize = 12.sp)
            }
            if (ground != null) Text(ground!!, color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            res?.notes?.forEach { Text("• $it", color = p.secondary, fontSize = 12.sp) }
        }
    }
}

/** The cells for each mode: the first four sit beside the mini map, the rest follow in rows of three. */
private fun cellKeys(m: FieldMode): List<String> = when (m) {
    FieldMode.SCAN -> listOf("height", "speed", "side", "front", "angle", "trees", "safe", "takeoff", "drone")
    FieldMode.ORBIT -> listOf("height", "speed", "radius", "photos", "direction", "target", "safe", "takeoff", "drone")
    FieldMode.PATROL -> listOf("height", "speed", "laps", "closed", "photoEvery", "video", "safe", "takeoff", "drone")
    FieldMode.WAYPOINTS -> listOf("height", "speed", "tilt", "safe", "takeoff", "drone")
}

private fun heightRef(r: FieldResult?): String = if (r?.mission != null && r.terrainFollow == false) "takeoff" else "ground"

@Composable
private fun SettingCell(k: String, d: FieldDraft, r: FieldResult?, f: FieldMissionFeatures, from: String, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val (label, value) = when (k) {
        "height" -> "Height · ${heightRef(r)}" to Units.ft(d.aglM)
        "speed" -> "Speed" to mph(d.speedMps)
        "side" -> "Pass spacing" to (r?.lineSpacingM?.let { Units.ft(it) } ?: "${d.sidePct.roundToInt()} % side")
        "front" -> "Photo spacing" to (r?.photoSpacingM?.let { Units.ft(it) } ?: "${d.frontPct.roundToInt()} % front")
        "angle" -> "Pass direction" to "${d.angleDeg.roundToInt()}° ${compass(d.angleDeg)}"
        "trees" -> "Tree density" to "${d.treeDensityPct.roundToInt()} %"
        "radius" -> "Radius" to Units.ft(d.radiusM)
        "photos" -> "Photos around" to "${d.orbitPhotos}"
        "direction" -> "Direction" to if (d.clockwise) "Clockwise" else "Counter-clockwise"
        "target" -> "Target height" to Units.ft(d.targetHeightM)
        "laps" -> "Laps" to "${d.laps}"
        "closed" -> "Shape" to if (d.closed) "Outline" else "Path, out and back"
        "photoEvery" -> "Photo every" to if (d.photoEveryM <= 0) "No photos" else Units.ft(d.photoEveryM)
        "video" -> "Video" to if (d.video) "First to last spot" else "Off"
        "tilt" -> "New spot tilt" to "${d.gimbalPitchDeg.roundToInt()}°"
        "safe" -> "Safe start" to (d.safeStartM?.let { "Climb " + Units.ft(it) } ?: "Off")
        "takeoff" -> "Takeoff" to (if (d.takeoff == null) "Not set" else from.ifEmpty { "Set" })
        "drone" -> "Drone" to d.drone.short
        else -> k to ""
    }
    val warn = (k == "takeoff" && d.takeoff == null) || (k == "safe" && d.safeStartM == null)
    MCell(label, value, modifier.testTag("field-cell-$k"), valueColor = if (warn) p.caution else null, onClick = onClick)
}

private fun cellSpec(k: String, d: FieldDraft, r: FieldResult?, f: FieldMissionFeatures, point: Int?, from: String): CellSpec? {
    fun up(g: (FieldDraft) -> FieldDraft) = { f.update(g) }
    return when (k) {
        "height" -> CellSpec("Height", Units.ft(d.aglM), if (heightRef(r) == "ground") "above the ground under each spot" else "above the takeoff: ground heights are missing here",
            up { it.copy(aglM = (it.aglM - 5).coerceAtLeast(FieldPlanner.MIN_AGL_M)) }, up { it.copy(aglM = (it.aglM + 5).coerceAtMost(FieldPlanner.MAX_AGL_M)) },
            d.aglM > FieldPlanner.MIN_AGL_M, d.aglM < FieldPlanner.MAX_AGL_M,
            note = "Ground heights come from USGS lidar. Where they're missing the route stays above the takeoff, and the review says so.")
        "speed" -> FieldPlanner.speedCapMs(d).let { cap ->
            CellSpec("Speed", mph(d.speedMps), "at most ${mph(cap)} (${Units.ms(cap)}) on the ${d.drone.short}",
                up { it.copy(speedMps = (it.speedMps - 0.5).coerceAtLeast(0.5)) }, up { it.copy(speedMps = (it.speedMps + 0.5).coerceAtMost(cap)) },
                d.speedMps > 0.5, d.speedMps < cap,
                note = "Each leg flies at this speed or your Top speed in Automated sticks, whichever is lower.")
        }
        // its limits first, so they show without scrolling; the drones below
        "drone" -> CellSpec("Drone", d.drone.short, DroneSpecs.limits(d.drone),
            choices = DroneModel.entries.filter { it.known }.map { m -> ch(m.short, d.drone == m) { f.update { FieldPlanner.forDrone(it, m) } } },
            note = "The mission's speed, flight time and photo spacing follow the drone you pick.", perRow = 2)
        "side" -> CellSpec("Pass spacing", "${d.sidePct.roundToInt()} % side overlap", r?.lineSpacingM?.let { "passes ${Units.ft(it)} apart" },
            up { it.copy(sidePct = (it.sidePct - 5).coerceAtLeast(50.0)) }, up { it.copy(sidePct = (it.sidePct + 5).coerceAtMost(90.0)) }, d.sidePct > 50, d.sidePct < 90)
        "front" -> CellSpec("Photo spacing", "${d.frontPct.roundToInt()} % front overlap", r?.photoSpacingM?.let { "a photo every ${Units.ft(it)}" },
            up { it.copy(frontPct = (it.frontPct - 5).coerceAtLeast(50.0)) }, up { it.copy(frontPct = (it.frontPct + 5).coerceAtMost(90.0)) }, d.frontPct > 50, d.frontPct < 90)
        "angle" -> CellSpec("Pass direction", "${d.angleDeg.roundToInt()}° ${compass(d.angleDeg)}", "true north = 0°",
            up { it.copy(angleDeg = Geo.norm360(it.angleDeg - 5)) }, up { it.copy(angleDeg = Geo.norm360(it.angleDeg + 5)) },
            choices = if (d.points.size >= 2) listOf(ch("Fit to longest side", false) { f.fitToLongestSide() }) else emptyList())
        "trees" -> CellSpec("Tree density", "${d.treeDensityPct.roundToInt()} %", "0 open ground, 100 very dense",
            up { it.copy(treeDensityPct = (it.treeDensityPct - 10).coerceAtLeast(0.0)) }, up { it.copy(treeDensityPct = (it.treeDensityPct + 10).coerceAtMost(100.0)) },
            d.treeDensityPct > 0, d.treeDensityPct < 100,
            note = FieldPlanner.effectiveOverlap(d.frontPct, d.sidePct, d.treeDensityPct).let { "More trees: photos and passes closer together. Overlap used: front ${it.first.roundToInt()} %, side ${it.second.roundToInt()} %." })
        "radius" -> CellSpec("Radius", Units.ft(d.radiusM), "from the pin",
            up { it.copy(radiusM = (it.radiusM - 5).coerceAtLeast(FieldPlanner.MIN_RADIUS_M)) }, up { it.copy(radiusM = (it.radiusM + 5).coerceAtMost(FieldPlanner.MAX_RADIUS_M)) },
            d.radiusM > FieldPlanner.MIN_RADIUS_M, d.radiusM < FieldPlanner.MAX_RADIUS_M)
        "photos" -> CellSpec("Photos around", "${d.orbitPhotos}", "spread evenly round the circle",
            up { it.copy(orbitPhotos = (it.orbitPhotos - 2).coerceAtLeast(3)) }, up { it.copy(orbitPhotos = (it.orbitPhotos + 2).coerceAtMost(FieldPlanner.MAX_ORBIT_PHOTOS)) },
            d.orbitPhotos > 3, d.orbitPhotos < FieldPlanner.MAX_ORBIT_PHOTOS)
        "direction" -> CellSpec("Direction", if (d.clockwise) "Clockwise" else "Counter-clockwise", choices = listOf(
            ch("Clockwise", d.clockwise) { f.update { it.copy(clockwise = true) } }, ch("Counter-clockwise", !d.clockwise) { f.update { it.copy(clockwise = false) } }))
        "target" -> CellSpec("Target height", Units.ft(d.targetHeightM), "height of what's circled, for the camera tilt" + (r?.gimbalDeg?.let { " (tilt ${it.roundToInt()}°)" } ?: ""),
            up { it.copy(targetHeightM = (it.targetHeightM - 1).coerceAtLeast(0.0)) }, up { it.copy(targetHeightM = (it.targetHeightM + 1).coerceAtMost(100.0)) },
            d.targetHeightM > 0, d.targetHeightM < 100)
        "laps" -> CellSpec("Laps", "${d.laps}", null, up { it.copy(laps = (it.laps - 1).coerceAtLeast(1)) }, up { it.copy(laps = (it.laps + 1).coerceAtMost(FieldPlanner.MAX_LAPS)) },
            d.laps > 1, d.laps < FieldPlanner.MAX_LAPS)
        "closed" -> CellSpec("Shape", if (d.closed) "Outline" else "Path, out and back", choices = listOf(
            ch("Outline (loop back)", d.closed) { f.update { it.copy(closed = true) } }, ch("Path (out and back)", !d.closed) { f.update { it.copy(closed = false) } }))
        "photoEvery" -> CellSpec("Photo every", if (d.photoEveryM <= 0) "No photos" else Units.ft(d.photoEveryM), "along the outline",
            up { it.copy(photoEveryM = (it.photoEveryM - 5).let { v -> if (v < 5) 0.0 else v }) }, up { it.copy(photoEveryM = (it.photoEveryM + 5).coerceAtMost(200.0)) },
            d.photoEveryM > 0, d.photoEveryM < 200)
        "video" -> CellSpec("Video", if (d.video) "First to last spot" else "Off", choices = listOf(
            ch("Off", !d.video) { f.update { it.copy(video = false) } }, ch("Start at the first spot, stop at the last", d.video) { f.update { it.copy(video = true) } }),
            note = "The app shows when to start and stop recording; it never presses record for you.")
        "tilt" -> CellSpec("Tilt · new spots", "${d.gimbalPitchDeg.roundToInt()}°", "for spots tapped from now on (each spot has its own)",
            up { it.copy(gimbalPitchDeg = (it.gimbalPitchDeg - 5).coerceAtLeast(-90.0)) }, up { it.copy(gimbalPitchDeg = (it.gimbalPitchDeg + 5).coerceAtMost(0.0)) },
            d.gimbalPitchDeg > -90, d.gimbalPitchDeg < 0)
        "safe" -> CellSpec("Safe start", d.safeStartM?.let { "Climb " + Units.ft(it) } ?: "Off", "straight up over the takeoff before moving",
            d.safeStartM?.let { s -> up { it.copy(safeStartM = ((it.safeStartM ?: s) - 5).coerceAtLeast(FieldPlanner.MIN_SAFE_START_M)) } },
            d.safeStartM?.let { s -> up { it.copy(safeStartM = ((it.safeStartM ?: s) + 5).coerceAtMost(FieldPlanner.MAX_AGL_M)) } },
            (d.safeStartM ?: 0.0) > FieldPlanner.MIN_SAFE_START_M, (d.safeStartM ?: Double.MAX_VALUE) < FieldPlanner.MAX_AGL_M,
            choices = listOf(ch("On", d.safeStartM != null) { f.update { it.copy(safeStartM = it.safeStartM ?: FieldPlanner.DEFAULT_SAFE_START_M) } },
                ch("Off", d.safeStartM == null) { f.update { it.copy(safeStartM = null) } }),
            note = "Pick it above the tallest trees around you.")
        "takeoff" -> CellSpec("Takeoff", if (d.takeoff == null) "Not set" else from.ifEmpty { "Set" }, "every height is measured from here", choices = listOf(
            ch("Drone", false) { f.useDrone(false) }, ch("Phone", false) { f.usePhone(false) }, ch("Tap on map", false) { f.startTapping(FieldTap.TAKEOFF) }))
        // a waypoint's own settings
        "p-height" -> point?.let { i -> d.waypoints.getOrNull(i)?.let { w -> val h = w.aglM ?: d.aglM
            CellSpec("Spot ${i + 1} height", Units.ft(h) + if (w.aglM == null) " (mission's)" else "", "above the ground under it",
                { f.updatePoint(i) { q -> q.copy(aglM = (h - 5).coerceAtLeast(FieldPlanner.MIN_AGL_M)) } }, { f.updatePoint(i) { q -> q.copy(aglM = (h + 5).coerceAtMost(FieldPlanner.MAX_AGL_M)) } },
                h > FieldPlanner.MIN_AGL_M, h < FieldPlanner.MAX_AGL_M) } }
        "p-tilt" -> point?.let { i -> d.waypoints.getOrNull(i)?.let { w ->
            CellSpec("Spot ${i + 1} tilt", "${w.gimbalPitchDeg.roundToInt()}°", if (w.gimbalPitchDeg <= -89.5) "straight down" else if (w.gimbalPitchDeg >= -0.5) "level" else null,
                { f.updatePoint(i) { q -> q.copy(gimbalPitchDeg = (q.gimbalPitchDeg - 5).coerceAtLeast(-90.0)) } }, { f.updatePoint(i) { q -> q.copy(gimbalPitchDeg = (q.gimbalPitchDeg + 5).coerceAtMost(0.0)) } },
                w.gimbalPitchDeg > -90, w.gimbalPitchDeg < 0) } }
        "p-action" -> point?.let { i -> d.waypoints.getOrNull(i)?.let { w ->
            CellSpec("Spot ${i + 1} arrival", if (w.photo) "Photo" else "No photo", "hover ${w.hoverS.roundToInt()} s",
                { f.updatePoint(i) { q -> q.copy(hoverS = (q.hoverS - 1).coerceAtLeast(0.0)) } }, { f.updatePoint(i) { q -> q.copy(hoverS = (q.hoverS + 1).coerceAtMost(60.0)) } },
                w.hoverS > 0, w.hoverS < 60,
                choices = listOf(ch("Take a photo", w.photo) { f.updatePoint(i) { q -> q.copy(photo = true) } }, ch("No photo", !w.photo) { f.updatePoint(i) { q -> q.copy(photo = false) } }),
                note = "− and + set the hover. The app shows each spot's action on arrival; it never presses the shutter for you.") } }
        "p-facing" -> point?.let { i -> d.waypoints.getOrNull(i)?.let { w ->
            CellSpec("Spot ${i + 1} facing", w.headingDeg?.let { "${it.roundToInt()}° ${compass(it)}" } ?: "Way it's flying", "true north = 0°",
                w.headingDeg?.let { { f.updatePoint(i) { q -> q.copy(headingDeg = Geo.norm360((q.headingDeg ?: 0.0) - 15)) } } },
                w.headingDeg?.let { { f.updatePoint(i) { q -> q.copy(headingDeg = Geo.norm360((q.headingDeg ?: 0.0) + 15)) } } },
                choices = listOf(ch("Way it's flying", w.headingDeg == null) { f.updatePoint(i) { q -> q.copy(headingDeg = null) } },
                    ch("Fixed direction", w.headingDeg != null) { f.updatePoint(i) { q -> q.copy(headingDeg = q.headingDeg ?: 0.0) } })) } }
        else -> null
    }
}

/** The editor for one cell: label and reference together, the value large, − and + as 48 dp targets, and any choices. */
@Composable
private fun CellEditor(s: CellSpec) {
    val p = LocalPalette.current
    if (s.minus != null || s.plus != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StepKey("−", "${s.label} lower", s.minus != null && s.canMinus, Modifier.testTag("field-cell-minus")) { s.minus?.invoke() }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.value, color = p.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.testTag("field-cell-value"))
                if (s.ref != null) Text(s.ref, color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
            StepKey("+", "${s.label} higher", s.plus != null && s.canPlus, Modifier.testTag("field-cell-plus")) { s.plus?.invoke() }
        }
    } else {
        Text(s.value, color = p.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        if (s.ref != null) Text(s.ref, color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
    if (s.choices.isNotEmpty()) {
        Gap(8.dp)
        for (row in s.choices.chunked(s.perRow)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, on, act) in row) MButton(label, Modifier.weight(1f), kind = if (on) MKind.OUTLINE else MKind.SECONDARY, icon = if (on) MIcons.Check else null, onClick = act)
            }
            Gap(6.dp)
        }
    }
    if (s.note != null) { Gap(6.dp); Text(s.note, color = p.secondary, fontSize = 12.sp) }
}

@Composable
private fun StepKey(sym: String, description: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(p.raised).border(1.dp, p.border, RoundedCornerShape(8.dp))
        .clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Text(sym, color = if (enabled) p.text else p.disabledText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    }
}

/** A waypoint's own cells: height, tilt, arrival action and facing. */
@Composable
private fun PointSettings(modifier: Modifier, d: FieldDraft, i: Int, onEdit: (String) -> Unit, onClose: () -> Unit) {
    val w = d.waypoints[i]
    MSheet("Spot ${i + 1}", onClose, modifier.testTag("field-panel"), icon = MIcons.Waypoint, tag = "SPOT SETTINGS", footer = {
        MButton("Done", Modifier.fillMaxWidth(), kind = MKind.PRIMARY, icon = MIcons.Check, onClick = onClose)
    }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MCell("Height · ground", Units.ft(w.aglM ?: d.aglM) + if (w.aglM == null) " (mission's)" else "", Modifier.weight(1f)) { onEdit("p-height") }
            MCell("Tilt", "${w.gimbalPitchDeg.roundToInt()}°", Modifier.weight(1f)) { onEdit("p-tilt") }
        }
        Gap(8.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MCell("Arrival action", (if (w.photo) "Photo" else "No photo") + if (w.hoverS > 0) " · hover ${w.hoverS.roundToInt()} s" else "", Modifier.weight(1f)) { onEdit("p-action") }
            MCell("Facing", w.headingDeg?.let { "${it.roundToInt()}° ${compass(it)}" } ?: "Way it's flying", Modifier.weight(1f)) { onEdit("p-facing") }
        }
    }
}

/** The builder's thumbnail: the shape, the route and the takeoff, drawn to fit. The whole thumbnail reopens point editing. */
@Composable
internal fun MiniMap(d: FieldDraft, r: FieldResult?, modifier: Modifier, onEdit: () -> Unit) {
    val p = LocalPalette.current
    val shape: List<LatLon> = when (d.mode) { FieldMode.WAYPOINTS -> d.waypoints.map { it.position }; FieldMode.ORBIT -> listOfNotNull(d.center); else -> d.points }
    val route = r?.mission?.route?.map { it.position }.orEmpty()
    val all = shape + route + listOfNotNull(d.takeoff)
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(MColors.soft).border(1.dp, p.border, RoundedCornerShape(8.dp)).clickable(onClick = onEdit)
        .testTag("field-edit-points")) {
        Canvas(Modifier.fillMaxWidth().weight(1f).padding(8.dp)) {
            if (all.isEmpty()) return@Canvas
            val o = all.first()
            val k = cos(Math.toRadians(o.lat))
            fun xy(q: LatLon) = Pair((q.lon - o.lon) * k, q.lat - o.lat)
            val pts = all.map(::xy)
            val minX = pts.minOf { it.first }; val maxX = pts.maxOf { it.first }
            val minY = pts.minOf { it.second }; val maxY = pts.maxOf { it.second }
            val span = maxOf(maxX - minX, maxY - minY, 1e-6)
            val s = minOf(size.width, size.height) / span.toFloat()
            val ox = (size.width - ((maxX - minX) * s).toFloat()) / 2f
            val oy = (size.height - ((maxY - minY) * s).toFloat()) / 2f
            fun off(q: LatLon): Offset { val (x, y) = xy(q); return Offset(ox + ((x - minX) * s).toFloat(), size.height - oy - ((y - minY) * s).toFloat()) }
            if (shape.size >= 2) {
                val path = Path().apply { moveTo(off(shape[0]).x, off(shape[0]).y); shape.drop(1).forEach { lineTo(off(it).x, off(it).y) }; if (d.mode != FieldMode.WAYPOINTS && d.closed) close() }
                drawPath(path, Color(0xFF19DFFF), style = Stroke(2.5f))
            }
            if (route.size >= 2) {
                val path = Path().apply { moveTo(off(route[0]).x, off(route[0]).y); route.drop(1).forEach { lineTo(off(it).x, off(it).y) } }
                drawPath(path, MColors.preview, style = Stroke(2.5f))
            }
            shape.forEach { drawCircle(Color(0xFF19DFFF), 4.5f, off(it)) }
            d.takeoff?.let { drawCircle(Color.White, 6f, off(it)); drawCircle(Color(0xFF081522), 6f, off(it), style = Stroke(2f)) }
        }
        Row(Modifier.fillMaxWidth().background(p.base.copy(alpha = 0.7f)).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(MIcons.Edit, null, Modifier.size(16.dp), tint = p.accent)
            Spacer(Modifier.width(6.dp))
            Text("Edit points", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** The line over the map while editing points (frames 22-24): what a tap does and how many points there are. */
@Composable
fun FieldTapHint(modifier: Modifier, f: FieldMissionFeatures, ui: MissionUiState) {
    val p = LocalPalette.current
    val tap by f.tap.collectAsState()
    val sel by f.selected.collectAsState()
    val d by f.draft.collectAsState()
    val r by f.result.collectAsState()
    val n = f.shapeCount()
    val text = when (tap) {
        FieldTap.POINTS -> if (sel != null) "Point ${sel!! + 1} selected · Move or Delete" else
            "Tap map to add · $n point${if (n == 1) "" else "s"}" + (r?.problem?.takeIf { n > 0 }?.let { " · $it" } ?: "")
        FieldTap.MOVE -> "Tap a new location · Point ${(sel ?: 0) + 1}"
        FieldTap.TAKEOFF -> "Tap the takeoff point · every height is measured from it"
        FieldTap.PIN -> "Tap the pin to circle"
        FieldTap.NONE -> return
    }
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.96f)).border(1.dp, p.border, RoundedCornerShape(8.dp))
        .heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (tap == FieldTap.MOVE) MIcons.Move else modeIcon(d.mode), null, Modifier.size(20.dp), tint = p.text)
        Spacer(Modifier.width(10.dp))
        Text(text, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, modifier = Modifier.testTag("field-tap-line"))
    }
}

/**
 * The actions under the map while editing points: Undo and Done; with a point selected, Move, Delete (with Undo) and, for
 * a waypoint, its settings; while moving, Cancel and Set location (the old place hollow, the new one solid until set).
 */
@Composable
fun FieldPointBar(modifier: Modifier, f: FieldMissionFeatures, ui: MissionUiState, onDone: () -> Unit) {
    val tap by f.tap.collectAsState()
    val sel by f.selected.collectAsState()
    val d by f.draft.collectAsState()
    val n = f.shapeCount()
    Row(modifier.testTag("field-tap-bar"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        when {
            tap == FieldTap.MOVE -> {
                MButton("Cancel", Modifier.weight(1f).testTag("field-move-cancel")) { ui.pendingMove = null; f.startTapping(FieldTap.POINTS) }
                MButton("Set location", Modifier.weight(1.4f).testTag("field-move-set"), kind = MKind.PRIMARY, icon = MIcons.Check, enabled = ui.pendingMove != null) {
                    val q = ui.pendingMove ?: return@MButton
                    ui.pendingMove = null
                    f.onMapTap(q)               // commits the move (the builder's own MOVE tap)
                    f.startTapping(FieldTap.POINTS)
                }
            }
            tap == FieldTap.POINTS && sel != null -> {
                val i = sel!!
                MButton("Move", Modifier.weight(1f).testTag("field-point-move"), icon = MIcons.Move) { ui.pendingMove = null; f.startTapping(FieldTap.MOVE, i) }
                MButton("Delete", Modifier.weight(1f).testTag("field-point-delete"), kind = MKind.WARN, icon = MIcons.Delete) { ui.delete(f, i) }
                if (d.mode == FieldMode.WAYPOINTS) MButton("Settings", Modifier.weight(1f).testTag("field-point-settings")) {
                    ui.pointSettings = i; f.select(null); f.stopTapping(); onDone()
                }
                MButton("Done", Modifier.weight(0.8f).testTag("field-point-close"), kind = MKind.OUTLINE) { f.select(null) }
            }
            tap == FieldTap.POINTS -> {
                MButton(if (ui.lastDeleted != null) "Undo delete" else "Undo", Modifier.weight(1f).testTag("field-undo"), icon = MIcons.Undo,
                    enabled = n > 0 || ui.lastDeleted != null) { ui.undo(f) }
                Spacer(Modifier.weight(0.6f))
                MButton("Done", Modifier.weight(1f).testTag("field-tap-done"), kind = MKind.PRIMARY, icon = MIcons.Check) { ui.lastDeleted = null; f.stopTapping(); onDone() }
            }
            else -> {
                Spacer(Modifier.weight(1f))
                MButton("Cancel", Modifier.weight(1f).testTag("field-tap-done")) { f.stopTapping(); onDone() }
            }
        }
    }
}
