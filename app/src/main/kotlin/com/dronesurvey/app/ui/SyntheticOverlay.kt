package com.dronesurvey.app.ui

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.core.SynthKind
import com.dronesurvey.core.SynthLevel
import com.dronesurvey.core.SyntheticFrame
import com.dronesurvey.core.Units

private val SKY_FULL = Color(0xFF0E2233)
private val GROUND = Color(0xFF2E4A2A)
private val GRID = Color(0xFF9FE6A0)
private val RIDGE = Color(0xFFE4F7C8)
private val UNKNOWN = Color(0xFFFFB74D)
private val WIRE = Color(0xFFFF7043)
private val ROUTE = Color(0xFF70F2DF)
private val HOME = Color(0xFF66BB6A)
private val BUBBLE = Color(0xFFE040FB)

/**
 * The synthetic view (docs/SYNTHETIC_VIEW.md): the ground, power lines, route and home drawn from map data in the camera's
 * perspective. [opacityPct] is 40 or 70 over the video, or 100 to cover it completely (fog). Drawing only: nothing here
 * talks to the drone. Ground with no height data is never drawn as clear ground: it gets an orange hatch and a label.
 */
@Composable
fun SyntheticOverlay(modifier: Modifier, frame: SyntheticFrame?, opacityPct: Int) {
    val dens = androidx.compose.ui.platform.LocalDensity.current
    val density = dens.density
    // power line labels follow the phone's font size (up to 200%), and are shortened with "…" rather than run off screen
    val fs = dens.fontScale.coerceIn(1f, 2f)
    val k = (opacityPct.coerceIn(10, 100)) / 100f
    val full = opacityPct >= 100
    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 13f * density; typeface = Typeface.DEFAULT_BOLD }
    val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC5D7E5.toInt(); textSize = 11f * density; typeface = Typeface.DEFAULT_BOLD }
    val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEB081522.toInt() }
    val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF526D81.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.5f * density }
    val warnEdge = Paint(edge).apply { color = 0xFFFF5252.toInt(); strokeWidth = 2.5f * density }
    val wireLabel = android.text.TextPaint(label).apply { textSize = 13f * density * fs }
    val wireSub = android.text.TextPaint(small).apply { textSize = 11f * density * fs }
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            if (full) drawRect(SKY_FULL)
            val f = frame ?: return@Canvas
            val cols = f.groundTop.size
            val cw = w / cols
            // ground: from each column's highest ground down to the bottom of the picture
            for (c in 0 until cols) {
                val y = f.groundTop[c]
                if (y.isNaN()) continue
                val top = (y * h).coerceIn(0f, h)
                drawRect(GROUND.copy(alpha = if (full) 1f else 0.85f * k), topLeft = Offset(c * cw, top), size = androidx.compose.ui.geometry.Size(cw + 1f, h - top))
            }
            // the ridge line along the ground's top edge
            val ridge = Path(); var open = false
            for (c in 0 until cols) {
                val y = f.groundTop[c]
                if (y.isNaN() || y < -0.5f || y > 1.5f) { open = false; continue }
                val x = (c + 0.5f) * cw; val py = y * h
                if (!open) { ridge.moveTo(x, py); open = true } else ridge.lineTo(x, py)
            }
            drawPath(ridge, RIDGE.copy(alpha = 0.6f + 0.4f * k), style = Stroke(2f * density))
            // columns where part of the ground has no heights: an orange hatch, so missing data never reads as open ground
            val hatch = UNKNOWN.copy(alpha = 0.55f)
            for (c in 0 until cols) {
                if (!f.groundUnknown[c]) continue
                val y0 = f.groundTop[c].let { if (it.isNaN()) 0f else (it * h).coerceIn(0f, h) }
                val x0 = c * cw
                var yy = y0 - (y0 % (14f * density))
                while (yy < h) {
                    drawLine(hatch, Offset(x0, yy + cw), Offset(x0 + cw, yy), 1.5f * density)
                    yy += 14f * density
                }
            }
            // grid, wires, towers and the route
            for (p in f.paths) {
                if (p.xy.size < 4) continue
                val path = Path().apply {
                    moveTo(p.xy[0] * w, p.xy[1] * h)
                    var i = 2
                    while (i + 1 < p.xy.size) { lineTo(p.xy[i] * w, p.xy[i + 1] * h); i += 2 }
                }
                when (p.kind) {
                    SynthKind.GRID_NEAR -> drawPath(path, GRID.copy(alpha = (0.25f + 0.65f * k) * p.strength), style = Stroke((0.6f + 1.6f * p.strength) * density))
                    SynthKind.GRID_FAR -> drawPath(path, GRID.copy(alpha = (0.15f + 0.45f * k) * p.strength), style = Stroke((0.5f + 0.8f * p.strength) * density))
                    SynthKind.ROUTE -> drawPath(path, ROUTE, style = Stroke(2.5f * density, cap = StrokeCap.Round))
                    SynthKind.WIRE_TOP -> {
                        drawPath(path, Color(0xAA000000), style = Stroke(5f * density))
                        drawPath(path, WIRE, style = Stroke(2.5f * density))
                    }
                    SynthKind.WIRE_BOTTOM -> drawPath(path, WIRE, style = Stroke(2f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f * density, 7f * density))))
                    SynthKind.TOWER -> drawPath(path, WIRE.copy(alpha = 0.8f), style = Stroke(1.8f * density))
                    // the keep-out bubble round a power line: dashed magenta edges, distinct from the orange wires
                    SynthKind.BUBBLE_TOP -> drawPath(path, BUBBLE, style = Stroke(2f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f * density, 8f * density))))
                    SynthKind.BUBBLE_BOTTOM -> drawPath(path, BUBBLE.copy(alpha = 0.6f), style = Stroke(1.5f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * density, 6f * density))))
                }
            }
            val nc = drawContext.canvas.nativeCanvas
            // route spots (numbered), home, and the flight path marker (where the drone is heading)
            for (s in f.spots.filter { it.inView }.take(40)) {
                val x = s.x * w; val y = s.y * h
                drawCircle(ROUTE, 4f * density, Offset(x, y)); drawCircle(Color.Black, 4f * density, Offset(x, y), style = Stroke(1f * density))
                s.label?.let { nc.drawText(it, x + 6f * density, y - 4f * density, small) }
            }
            f.home?.takeIf { it.inView }?.let { m ->
                val x = m.x * w; val y = m.y * h
                drawCircle(HOME, 11f * density, Offset(x, y)); drawCircle(Color.White, 11f * density, Offset(x, y), style = Stroke(1.5f * density))
                val t = Paint(label).apply { textAlign = Paint.Align.CENTER }
                nc.drawText("H", x, y + 5f * density, t)
            }
            f.pathMarker?.takeIf { it.inView }?.let { m ->
                val x = m.x * w; val y = m.y * h
                val r = 7f * density
                drawCircle(ROUTE, r, Offset(x, y), style = Stroke(2f * density))
                drawLine(ROUTE, Offset(x - r * 2.4f, y), Offset(x - r, y), 2f * density)
                drawLine(ROUTE, Offset(x + r, y), Offset(x + r * 2.4f, y), 2f * density)
                drawLine(ROUTE, Offset(x, y - r), Offset(x, y - r * 1.8f), 2f * density)
            }
            // power line labels: how far the top is above or below the drone
            for (l in f.labels) {
                val x = l.x * w; val y = l.y * h
                if (x < -40 || x > w + 40 || y < -40 || y > h + 40) continue
                val fit = maxOf(40f * density, w - 28f * density)
                val text = android.text.TextUtils.ellipsize(l.text, wireLabel, fit, android.text.TextUtils.TruncateAt.END).toString()
                val sub = l.sub?.let { android.text.TextUtils.ellipsize(it, wireSub, fit, android.text.TextUtils.TruncateAt.END).toString() }
                val tw = maxOf(wireLabel.measureText(text), sub?.let { wireSub.measureText(it) } ?: 0f) + 20f * density
                val th = (if (sub == null) 26f else 40f) * density * fs
                val r = RectF((x - tw / 2).coerceIn(4f, maxOf(4f, w - tw - 4f)), (y - th - 14f * density).coerceIn(4f, maxOf(4f, h - th - 4f)), 0f, 0f)
                r.right = r.left + tw; r.bottom = r.top + th
                nc.drawRoundRect(r, 5f * density, 5f * density, box)
                nc.drawRoundRect(r, 5f * density, 5f * density, if (l.warn) warnEdge else edge)
                nc.drawText(text, r.left + 10f * density, r.top + 17f * density * fs, wireLabel)
                sub?.let { nc.drawText(it, r.left + 10f * density, r.top + 32f * density * fs, wireSub) }
            }
        }
    }
}

/**
 * What the fog view is, how much it covers the video (tap to change) and the height above the ground, in one line; under it only
 * the most serious look-ahead note, with how many more there are. Drawn above the AR layer, whose tap handling would otherwise
 * take the tap.
 */
@Composable
fun SyntheticBadge(modifier: Modifier, frame: SyntheticFrame?, opacityPct: Int, hudTop: Dp, tiltKnown: Boolean, onOpacity: () -> Unit) {
    Box(modifier) {
        val p = LocalPalette.current
        Column(Modifier.align(Alignment.TopCenter).padding(top = hudTop).widthIn(max = 380.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val strength = if (opacityPct >= 100) "Full" else "$opacityPct%"
            val agl = frame?.takeIf { it.terrainPlaced }?.aglM?.let { " · ${Units.ft(it)} above ground" } ?: ""
            Box(Modifier.heightIn(min = 48.dp).clickable(onClick = onOpacity).testTag("synthetic-label")
                .semantics(mergeDescendants = true) { contentDescription = "Fog view, drawn from map data, not the camera; trees not included, $strength$agl. Tap to change how much it covers the video." },
                contentAlignment = Alignment.TopCenter) {
                Text("Map data, no trees · $strength$agl", color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.85f)).padding(horizontal = 10.dp, vertical = 5.dp))
            }
            val notes = buildList {
                // dangers first, then "no terrain data" cautions (never pushed off by a clearance note), then the rest
                if (frame != null) addAll(frame.notes.filter { it.level != SynthLevel.INFO }
                    .sortedBy { if (it.level == SynthLevel.DANGER) 0 else if (it.text.startsWith("No terrain data") || it.text.contains("height unknown")) 1 else 2 })
                if (!tiltKnown) add(com.dronesurvey.core.SynthNote(SynthLevel.CAUTION, "The camera tilt isn't reported, so the drawing may sit too high or low."))
            }
            // every danger stays in words; cautions past the first are counted
            val shown = notes.filter { it.level == SynthLevel.DANGER }.ifEmpty { notes.take(1) }
            shown.forEachIndexed { i, n ->
                val more = if (i == shown.lastIndex && notes.size > shown.size) "  +${notes.size - shown.size} more" else ""
                Text(n.text + more, color = if (n.level == SynthLevel.DANGER) p.onStop else p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (n.level == SynthLevel.DANGER) p.stop.copy(alpha = 0.92f) else p.base.copy(alpha = 0.85f)).padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag("synthetic-note"))
            }
        }
    }
}
