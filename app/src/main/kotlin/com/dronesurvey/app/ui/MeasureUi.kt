package com.dronesurvey.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.core.FrameMeasure
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.TapGround
import com.dronesurvey.core.Units
import kotlinx.coroutines.launch

/** What Measure on picture works out from the taps. */
enum class MeasureMode(val label: String, val taps: Int) { HEIGHT("Height", 2), DISTANCE("Distance", 2), TWO_VIEWS("Two views", 1) }

/** A finished measurement: the line shown, and a spot to pin with its note (null when there is nothing to pin). */
private data class MeasureResult(val text: String, val pin: Pair<LatLon, String>? = null, val warn: Boolean = false)

/**
 * Measure on picture (Full survey mode › Tools): the picture on screen frozen with the drone's state at that moment, then
 * taps on it. Height: tap an upright thing's base, then its top. Distance: tap two spots on the ground. Two views: tap a
 * thing, fly round it, freeze again and tap the same thing; the lines of sight cross where it is (FieldSurveyCamera's
 * position from several photos). Uses the same ground placing as tap to locate; the figures are estimates with rough
 * error sizes. Reads only; nothing is sent to the drone.
 */
@Composable
fun MeasureView(modifier: Modifier, app: AppState, f: Freeze, onAgain: () -> Unit, toast: (String) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val first by app.surveyMode.firstView.collectAsState()
    var mode by remember { mutableStateOf(if (first != null) MeasureMode.TWO_VIEWS else MeasureMode.HEIGHT) }
    var taps by remember(f) { mutableStateOf(listOf<Offset>()) }
    var result by remember(f) { mutableStateOf<MeasureResult?>(null) }
    val pose = f.pose

    fun work(points: List<Offset>) {
        result = null
        if (pose == null || f.unplaced != null) { result = MeasureResult("This picture can't be measured: ${f.unplaced ?: "no drone position"}.", warn = true); return }
        scope.launch {
            suspend fun fix(o: Offset) = locatePoint(app, f.t, pose, true, f.fov, true, o.x.toDouble(), o.y.toDouble(), f.homeGroundM, f.takeoffAboveGroundM)
            result = when (mode) {
                MeasureMode.HEIGHT -> {
                    val (base, why) = fix(points[0])
                    if (base == null) MeasureResult(why ?: "That base can't be placed.", warn = true)
                    else FrameMeasure.height(base, FrameMeasure.lookDownDeg(pose, f.fov, points[1].x.toDouble(), points[1].y.toDouble()))?.let { m ->
                        val text = "Height ≈ " + Units.ft(m.heightM) + ", likely within " + Units.ft(m.likelyErrorM) + " · base " + Units.distance(m.baseRangeM) +
                            " away" + if (m.levelGround) " (level ground guess)" else ""
                        MeasureResult(text, base.position to "Height ${Units.ft(m.heightM)} ±${Units.ft(m.likelyErrorM)}, measured on the picture" + if (f.demo) " (demo)" else "")
                    } ?: MeasureResult("Tap the base first, then a top that is higher in the picture. Straight down, nothing can be measured upright.", warn = true)
                }
                MeasureMode.DISTANCE -> {
                    val (a, whyA) = fix(points[0]); val (b, whyB) = fix(points[1])
                    if (a == null || b == null) MeasureResult(whyA ?: whyB ?: "Those spots can't be placed.", warn = true)
                    else {
                        val g = FrameMeasure.ground(a, b, app.terrainTiles.heightAt(a.position), app.terrainTiles.heightAt(b.position))
                        MeasureResult("Distance ≈ " + Units.distance(g.distanceM) + ", likely within " + Units.distance(g.likelyErrorM) +
                            (g.climbM?.let { " · " + (if (it >= 0) "rises " else "drops ") + Units.ft(kotlin.math.abs(it)) } ?: "") +
                            if (a.ground == TapGround.FLAT || b.ground == TapGround.FLAT) " (level ground guess)" else "")
                    }
                }
                MeasureMode.TWO_VIEWS -> {
                    val h = f.t.heightM
                    val ray = h?.let { FrameMeasure.ray(pose, f.fov, points[0].x.toDouble(), points[0].y.toDouble(), it, f.t.gimbalPitchReported, f.atMs) }
                    val one = first
                    when {
                        ray == null -> MeasureResult("The drone's height wasn't known, so this view can't be used.", warn = true)
                        one == null -> { app.surveyMode.firstView.value = ray
                            MeasureResult("First view saved. Fly at least 15° round the thing, tap New picture and tap the same thing again.") }
                        else -> when (val c = FrameMeasure.cross(one, ray)) {
                            is FrameMeasure.Cross.Refused -> MeasureResult(c.reason, warn = true)
                            is FrameMeasure.Cross.Fix -> {
                                val x = c.fix
                                app.surveyMode.firstView.value = null
                                MeasureResult("Found at " + app.surveyMode.coords(x.position) + ", 95% within " + Units.distance(x.radius95M) + " · " +
                                    Units.ft(x.heightAboveTakeoffM) + " above take-off" + (if (x.heightSpreadM > 3) " (the views disagree by ${Units.ft(x.heightSpreadM)})" else ""),
                                    x.position to "Two-view fix, ${Units.ft(x.heightAboveTakeoffM)} above take-off, 95% within ${Units.distance(x.radius95M)}" + if (f.demo) " (demo)" else "")
                            }
                        }
                    }
                }
            }
        }
    }

    CenterPanel("Measure on picture", onClose, modifier.testTag("measure-view"), tag = if (f.demo) "DEMO STILL" else "FROZEN", pageKey = mode) {
        // full width above the picture: three tabs in the side column were too narrow for their names
        Row(Modifier.fillMaxWidth().panelTop(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (m in MeasureMode.entries) {
                val on = m == mode
                Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.6f))
                    .selectable(on, role = Role.Tab) { mode = m; taps = emptyList(); result = null }.testTag("measure-mode-${m.name.lowercase()}"),
                    contentAlignment = Alignment.Center) {
                    Text(m.label, color = if (on) p.onLight else p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
                }
            }
        }
        Gap(6.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val aspect = f.image.width.toFloat() / f.image.height.coerceAtLeast(1)
            Box(Modifier.height(150.dp).aspectRatio(aspect).clip(RoundedCornerShape(6.dp)).border(1.dp, p.border, RoundedCornerShape(6.dp))
                // keyed on the picture and the first view too: a tap handler kept from the last picture would write to its old state
                .testTag("measure-photo").pointerInput(mode, f, first) {
                    detectTapGestures { o ->
                        val at = Offset(o.x / size.width, o.y / size.height)
                        val next = if (taps.size >= mode.taps) listOf(at) else taps + at
                        taps = next
                        if (next.size == mode.taps) work(next) else result = null
                    }
                }) {
                Image(f.image, "Frozen still", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                Canvas(Modifier.fillMaxSize()) {
                    val pts = taps.map { Offset(it.x * size.width, it.y * size.height) }
                    if (pts.size == 2) drawLine(Color.White, pts[0], pts[1], strokeWidth = 4f)
                    pts.forEachIndexed { i, c ->
                        drawCircle(Color.White, 10f, c, style = Stroke(5f))
                        drawCircle(if (i == 0) Color(0xFFFF3B30) else Color(0xFF34C759), 10f, c, style = Stroke(3f))
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                val r = result
                Text(r?.text ?: when (mode) {
                    MeasureMode.HEIGHT -> if (taps.isEmpty()) "Tap the bottom of the thing where it meets the ground." else "Now tap its top."
                    MeasureMode.DISTANCE -> if (taps.isEmpty()) "Tap the first spot on the ground." else "Now tap the second spot."
                    MeasureMode.TWO_VIEWS -> if (first == null) "Tap the thing. Then fly round it and tap it again in a new picture." else "First view saved. Tap the same thing in this picture."
                }, color = if (r?.warn == true) p.caution else if (r != null) p.accent else p.text, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("measure-result"))
                Gap(6.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DsButton("New picture", DsIcons.Camera, Modifier.weight(1f).testTag("measure-again"), style = BtnStyle.QUIET, width = null, onClick = onAgain)
                    val pin = r?.pin
                    DsButton("Pin", DsIcons.Pin, Modifier.weight(1f).testTag("measure-pin"), style = BtnStyle.ACCENT, enabled = pin != null, width = null) {
                        pin?.let { (where, note) -> scope.launch { app.kml.addSpot(where, note).join(); toast("Pinned in My spots: $note") } }
                        result = r?.copy(pin = null)
                    }
                }
            }
        }
        if (mode == MeasureMode.TWO_VIEWS && first != null) Text("Start over", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 6.dp).clickable { app.surveyMode.firstView.value = null; result = null; taps = emptyList() }.padding(vertical = 8.dp).testTag("measure-restart"))
    }
}
