package com.dronesurvey.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.core.Closeness
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.Geo
import com.dronesurvey.core.ObstacleScan
import com.dronesurvey.core.ObstacleSensor
import com.dronesurvey.core.Obstacles
import com.dronesurvey.core.Orbit
import com.dronesurvey.core.SensorDir
import com.dronesurvey.core.SensorState
import com.dronesurvey.core.Telemetry
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

object ObstacleUi {
    val CARD_W = 168.dp
    val CARD_H = 118.dp
}

/** Readings show on the 3D drone only while the drone is linked and has obstacle sensors the app knows. */
fun obstacleCardShown(on: Boolean, t: Telemetry): Boolean = on && t.connected && Obstacles.sensors(t.model).isNotEmpty()

// Distances are drawn on a square-root scale, so 1 m and 20 m both fit round a drone that is drawn far bigger than life.
private const val BODY_R = 0.42
private const val SCALE_R = 2.0
private fun hr(m: Double) = BODY_R + SCALE_R * sqrt(m.coerceIn(0.0, 25.0) / 25.0)
private fun dr(m: Double) = 0.16 + 1.1 * sqrt(m.coerceIn(0.0, 8.0) / 8.0)

@Composable
private fun closenessColor(c: Closeness?): Color {
    val p = LocalPalette.current
    return when (c) {
        Closeness.CLOSE -> Color(0xFFFF4144)
        Closeness.NEAR -> p.caution
        Closeness.CLEAR -> Color(0xFF84F4A6)
        null -> p.secondary
    }
}

/**
 * A drawn drone (nose away from you to start) with its obstacle sensors' views as cones and what each sees: a coloured slice at
 * each bearing's distance, as tall as that sensor's view there (the height of the thing isn't known), and a disc under the drone
 * for the ground below. Red under 3 m, amber under 8 m, green beyond. Each sensor is judged on its own: one with no recent reading
 * is drawn grey (its cone too), never green. [downM] is the down sensor's usable reading (Obstacles.downReading), null for any kind
 * of no reading, which draws a faint grey disc. Drag turns it when [turnable].
 */
@Composable
fun ObstacleView3d(model: DroneModel, scan: ObstacleScan?, downM: Double?, nowMs: Long, modifier: Modifier = Modifier, turnable: Boolean = false, labels: Boolean = true) {
    val p = LocalPalette.current
    var yaw by remember { mutableDoubleStateOf(-35.0) }
    var pitch by remember { mutableDoubleStateOf(28.0) }
    val sensors = Obstacles.sensors(model)
    val red = closenessColor(Closeness.CLOSE); val amber = closenessColor(Closeness.NEAR); val green = closenessColor(Closeness.CLEAR)
    val grey = closenessColor(null)
    fun col(m: Double) = when (Obstacles.closeness(m)) { Closeness.CLOSE -> red; Closeness.NEAR -> amber; Closeness.CLEAR -> green }
    val drag = if (turnable) Modifier.pointerInput(Unit) {
        detectDragGestures { _, d -> yaw -= d.x * 0.4; pitch = (pitch + d.y * 0.3).coerceIn(5.0, 88.0) }
    } else Modifier
    Canvas(modifier.then(drag).semantics { contentDescription = "Obstacle sensors on a drawn drone" }) {
        val o = Orbit(yaw, pitch)
        val half = min(size.width, size.height) / 2f
        val c = Offset(size.width / 2f, size.height / 2f + half * 0.08f)
        fun pt(x: Double, y: Double, z: Double): Offset { val (sx, sy, _) = o.project(x, y, z); return Offset(c.x + (sx * half).toFloat(), c.y + (sy * half).toFloat()) }
        fun depth(x: Double, y: Double, z: Double) = o.project(x, y, z).third
        // (right, forward) for a bearing clockwise from the nose at display radius r
        fun at(b: Double, r: Double) = Pair(r * sin(Geo.rad(b)), r * cos(Geo.rad(b)))

        // range rings at the drone's height: 3 m and 8 m (where the colours change) and 20 m
        for ((m, ringCol) in listOf(3.0 to red, 8.0 to amber, 20.0 to grey)) {
            val path = Path()
            for (i in 0..48) { val (x, y) = at(i * 7.5, hr(m)); val q = pt(x, y, 0.0); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
            drawPath(path, ringCol.copy(alpha = 0.35f), style = Stroke(1.2f))
            if (labels) label(Obstacles.fmt(m), pt(at(135.0, hr(m)).first, at(135.0, hr(m)).second, 0.0), p.secondary, half)
        }

        // what is drawn, far first, so near slices cover far ones and the drone sits among them
        val items = mutableListOf<Pair<Double, () -> Unit>>()
        for (s in sensors) when (s.dir) {
            SensorDir.DOWN -> {
                val m = downM
                val r = dr(m ?: s.maxM)
                val spread = r * tan(Geo.rad(s.vFovDeg / 2))
                val disc = (0..24).map { i -> val a = Geo.rad(i * 15.0); pt(spread * sin(a), spread * cos(a), -r) }
                items += depth(0.0, 0.0, -r) to {
                    val cone = Path().apply { disc.forEachIndexed { i, q -> if (i == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y) }; close() }
                    drawPath(cone, (if (m != null) col(m) else grey).copy(alpha = if (m != null) 0.45f else 0.12f))
                    drawPath(cone, (if (m != null) col(m) else grey).copy(alpha = 0.8f), style = Stroke(1.2f))
                    val top = pt(0.0, 0.0, -0.05)
                    for (k in 0 until 4) drawLine(grey.copy(alpha = 0.5f), top, disc[k * 6], 1f)
                }
            }
            else -> {
                val fresh = Obstacles.state(scan, s, nowMs) == SensorState.FRESH
                val coneColour = if (fresh) p.accent else grey
                items += depth(at(s.bearingDeg, hr(s.maxM)).first, at(s.bearingDeg, hr(s.maxM)).second, 0.0) to { drawCone(s, ::pt, ::at, coneColour) }
                // one slice per reading inside this sensor's view; neighbouring readings join up into a strip
                val hits = scan?.hits()?.filter { s.sees(it.first) }.orEmpty()
                for ((b, m) in hits) {
                    val r = hr(m); val zh = r * tan(Geo.rad(s.vFovDeg / 2))
                    val step = (scan?.stepDeg ?: 1.0) / 2 + 0.05
                    val (x1, y1) = at(b - step, r); val (x2, y2) = at(b + step, r)
                    val colour = if (fresh) col(m) else grey
                    items += depth((x1 + x2) / 2, (y1 + y2) / 2, 0.0) to {
                        val quad = Path().apply {
                            val a = pt(x1, y1, -zh); val bq = pt(x2, y2, -zh); val cq = pt(x2, y2, zh); val d = pt(x1, y1, zh)
                            moveTo(a.x, a.y); lineTo(bq.x, bq.y); lineTo(cq.x, cq.y); lineTo(d.x, d.y); close()
                        }
                        drawPath(quad, colour.copy(alpha = 0.75f))
                    }
                }
            }
        }
        items += depth(0.0, 0.0, 0.0) to { drawDrone(::pt, p.text, p.accent, p.base) }
        for ((_, draw) in items.sortedByDescending { it.first }) draw()
    }
}

private fun DrawScope.label(text: String, at: Offset, colour: Color, half: Float) {
    val paint = android.graphics.Paint().apply { isAntiAlias = true; color = android.graphics.Color.argb(200, (colour.red * 255).toInt(), (colour.green * 255).toInt(), (colour.blue * 255).toInt()); textSize = half * 0.11f }
    drawContext.canvas.nativeCanvas.drawText(text, at.x + 3f, at.y - 3f, paint)
}

/** A sensor's view out to its precise range: four edges and the far end, faintly filled. */
private fun DrawScope.drawCone(s: ObstacleSensor, pt: (Double, Double, Double) -> Offset, at: (Double, Double) -> Pair<Double, Double>, colour: Color) {
    val r = hr(s.maxM); val zh = r * tan(Geo.rad(s.vFovDeg / 2))
    val apex = at(s.bearingDeg, 0.18).let { pt(it.first, it.second, 0.0) }
    val arc = (0..12).map { i -> s.bearingDeg - s.hFovDeg / 2 + s.hFovDeg * i / 12 }
    val top = arc.map { b -> at(b, r).let { pt(it.first, it.second, zh) } }
    val bottom = arc.map { b -> at(b, r).let { pt(it.first, it.second, -zh) } }
    val far = Path().apply { top.forEachIndexed { i, q -> if (i == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y) }; bottom.reversed().forEach { lineTo(it.x, it.y) }; close() }
    drawPath(far, colour.copy(alpha = 0.07f))
    drawPath(far, colour.copy(alpha = 0.45f), style = Stroke(1f))
    for (q in listOf(top.first(), top.last(), bottom.first(), bottom.last())) drawLine(colour.copy(alpha = 0.45f), apex, q, 1f)
}

/** The drone: a body, four arms with rotors, and a pointed nose so you can tell which way is front. */
private fun DrawScope.drawDrone(pt: (Double, Double, Double) -> Offset, line: Color, nose: Color, fill: Color) {
    val w = 0.09; val l = 0.17; val h = 0.04
    val corners = listOf(-w to -l, w to -l, w to l, -w to l)
    val topFace = corners.map { (x, y) -> pt(x, y, h) }; val bottomFace = corners.map { (x, y) -> pt(x, y, -h) }
    fun poly(ps: List<Offset>) = Path().apply { ps.forEachIndexed { i, q -> if (i == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y) }; close() }
    drawPath(poly(bottomFace), fill.copy(alpha = 0.9f)); drawPath(poly(topFace), fill.copy(alpha = 0.95f))
    drawPath(poly(topFace), line, style = Stroke(1.4f))
    for (i in 0 until 4) drawLine(line.copy(alpha = 0.7f), topFace[i], bottomFace[i], 1f)
    for ((sx, sy) in listOf(1 to 1, -1 to 1, 1 to -1, -1 to -1)) {
        val hub = pt(0.28 * sx, 0.22 * sy, 0.02)
        drawLine(line, pt(0.06 * sx, 0.1 * sy, 0.0), hub, 2.2f)
        val ring = poly((0..16).map { i -> val a = Geo.rad(i * 22.5); pt(0.28 * sx + 0.12 * sin(a), 0.22 * sy + 0.12 * cos(a), 0.03) })
        drawPath(ring, line.copy(alpha = 0.15f)); drawPath(ring, line.copy(alpha = 0.8f), style = Stroke(1.2f))
    }
    drawPath(poly(listOf(pt(-0.06, l, h), pt(0.06, l, h), pt(0.0, l + 0.12, h))), nose)
}

/** The down sensor's usable reading from [t] at [nowMs]: null when not in use, in error, old or never sent. */
private fun downNow(t: Telemetry, nowMs: Long) = Obstacles.downReading(t.downTofM, t.downTof, t.downTofAtMs, nowMs)

/**
 * The small card on the flight screen: the 3D drone and two short lines of the nearest readings. Tapping it opens the panel.
 * It keeps its own 500 ms clock, so readings turn grey ("–") when telemetry stops even if nothing else redraws the screen.
 * The lines wrap (and are cut with "…", press and hold for the whole) at large font sizes; the drawing shrinks to make room.
 */
@Composable
fun ObstacleCard(t: Telemetry, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val p = LocalPalette.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }
    val lines = Obstacles.cardLines(t.model, t.obstacles, t.downTofM, t.downTof, t.downTofAtMs, now)
    val anyFresh = Obstacles.sensors(t.model).any { s ->
        if (s.dir == SensorDir.DOWN) t.downTofAtMs?.let { now - it in 0..Obstacles.STALE_MS } == true
        else Obstacles.state(t.obstacles, s, now) == SensorState.FRESH
    }
    // first in line for the open camera view (ViewCoverUi.kt): the pilot turned it on, and it is about what the drone may hit
    CoverOptional(0, modifier) { Column(Modifier.size(ObstacleUi.CARD_W, ObstacleUi.CARD_H).clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.72f))
        .border(1.dp, p.border.copy(alpha = 0.7f), RoundedCornerShape(8.dp)).clickable(onClick = onOpen).testTag("obstacle-card")
        .padding(start = 6.dp, end = 4.dp, bottom = 2.dp)) {
        ObstacleView3d(t.model, t.obstacles, downNow(t, now), now, Modifier.fillMaxWidth().weight(1f), labels = false)
        for (l in lines) CutText(l, color = if (anyFresh) p.text else p.secondary, fontSize = 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold,
            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    } }
}

/** Menu > Flight > Obstacle sensors: the 3D drone large enough to turn, a line per sensor, and the flight screen switch. */
@Composable
fun ObstaclePanel(modifier: Modifier, app: AppState, onClose: () -> Unit) {
    val p = LocalPalette.current
    val t by app.telemetry.collectAsState()
    val settings by app.settings.settings.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }
    CenterPanel("Obstacle sensors", onClose, modifier.testTag("obstacle-panel"), tag = "DISTANCES ONLY") {
        // the switch comes first, so it is never below the turnable drawing (whose drag would catch the scroll on the way down)
        PanelRow(DsIcons.Drone, "Show on the flight screen", "A small 3D drone above the left gauges", Modifier.testTag("obstacle-switch"),
            checked = settings.obstacles3d) { app.settings.update { it.copy(obstacles3d = !it.obstacles3d) } }
        Gap(6.dp)
        if (!t.connected) Text("Connect the drone, or turn on Demo mode, to see its sensors.", color = p.caution, fontSize = 13.sp)
        else {
            val note = Obstacles.sidesNote(t.obstacles)
            Obstacles.lines(t.model, t.obstacles, t.downTofM, t.downTof, t.downTofAtMs, now).forEachIndexed { i, l ->
                Text(l, color = when { l == note -> p.caution; i < Obstacles.sensors(t.model).size -> p.text; else -> p.secondary },
                    fontSize = 13.sp, fontWeight = if (i == 0) FontWeight.Bold else null)
            }
            Gap(4.dp)
            ObstacleView3d(t.model, t.obstacles, downNow(t, now), now, Modifier.fillMaxWidth().height(150.dp).testTag("obstacle-3d"), turnable = true)
            Text("Drag to turn the drone.", color = p.secondary, fontSize = 11.sp)
        }
        Gap(6.dp)
        Caption("Each sensor gives the nearest thing in each direction, not its shape or height, so a slice shows how close something is across the sensor's view. Coloured red under 10 ft, amber under 26 ft; grey when that sensor has no recent reading. The app only reads: DJI's own braking and avoidance are unchanged.")
    }
}
