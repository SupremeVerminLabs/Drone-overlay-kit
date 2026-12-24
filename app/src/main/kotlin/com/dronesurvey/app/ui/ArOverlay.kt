package com.dronesurvey.app.ui

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import com.dronesurvey.core.ArPins
import com.dronesurvey.core.CameraPose
import com.dronesurvey.core.Fov
import com.dronesurvey.core.Geo
import com.dronesurvey.core.PlacedPin
import com.dronesurvey.core.Units
import kotlin.math.tan

/**
 * KML pins drawn over the drone's live picture. Each pin is placed from the drone's GPS position, height, compass heading and
 * gimbal tilt, so it is only as good as those: expect it to be off by a few degrees, more right after takeoff while the
 * compass settles.
 */
@Composable
fun ArOverlay(modifier: Modifier, pose: CameraPose?, fov: Fov, pins: List<com.dronesurvey.core.ArPin>, maxRangeM: Double, drawSyntheticView: Boolean,
              target: com.dronesurvey.core.LatLon? = null) {
    val all: List<PlacedPin> = if (pose == null) emptyList() else ArPins.place(pose, fov, pins, maxRangeM)
    // every pin in the picture, plus edge arrows for the 6 nearest just outside it (more would hide the picture)
    val edge = all.filter { !it.screen.inView }.sortedBy { it.screen.distanceM }.take(6).toSet()
    val placed = all.filter { it.screen.inView || it in edge }
    // pin labels per Astra pack 01: dark rounded label with a thin border, white stem, coloured dot with a white ring
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14f * density; typeface = Typeface.DEFAULT_BOLD }
    val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC5D7E5.toInt(); textSize = 11f * density; typeface = Typeface.DEFAULT_BOLD }
    val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEB081522.toInt() }
    val edgeLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF526D81.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.5f * density }
    Canvas(modifier) {
        val w = size.width; val h = size.height
        // the small corner preview: dots only, no labels or chips (they would cover the whole preview)
        val compact = w < 320f * density
        if (drawSyntheticView && pose != null) {
            // demo mode has no camera: draw sky and ground split at the true horizon so the pins have something to sit on
            val yn = tan(Geo.rad(-pose.pitchDeg)) / fov.tanHalfV
            val hy = ((1 - yn) / 2 * h).toFloat().coerceIn(-1f, h + 1f)
            drawRect(Brush.verticalGradient(listOf(Color(0xFF3E5670), Color(0xFF4D6580))), size = size.copy(height = hy.coerceAtLeast(0f)))
            drawRect(Brush.verticalGradient(listOf(Color(0xFF34452C), Color(0xFF2A3824)), startY = hy, endY = h), topLeft = Offset(0f, hy.coerceAtLeast(0f)))
            drawLine(Color.White.copy(alpha = 0.5f), Offset(0f, hy), Offset(w, hy), 2f)
            if (!compact) small.measureText("Demo view: no camera, pretend horizon").let { tw -> drawContext.canvas.nativeCanvas.drawText("Demo view: no camera, pretend horizon", (w - tw) / 2, h * 0.62f, small) }   // below the centre cross, clear of the buttons at the top
        }
        // centre cross
        // centre cross with a gap in the middle (pack 01)
        val c = 10f * density; val g = 4f * density; val cs = 2f * density
        drawLine(Color.White, Offset(w / 2 - c - g, h / 2), Offset(w / 2 - g, h / 2), cs); drawLine(Color.White, Offset(w / 2 + g, h / 2), Offset(w / 2 + c + g, h / 2), cs)
        drawLine(Color.White, Offset(w / 2, h / 2 - c - g), Offset(w / 2, h / 2 - g), cs); drawLine(Color.White, Offset(w / 2, h / 2 + g), Offset(w / 2, h / 2 + c + g), cs)

        val nc = drawContext.canvas.nativeCanvas
        var leftCount = 0; var rightCount = 0
        for (p in placed) {
            val color = runCatching { Color(android.graphics.Color.parseColor(p.pin.colorHex ?: "#FF3D00")) }.getOrDefault(Color(0xFFFF3D00))
            if (p.screen.inView) {
                val x = (p.screen.x * w).toFloat(); val y = (p.screen.y * h).toFloat()
                val d = density
                if (compact) { drawCircle(color, 3f * d, Offset(x, y)); drawCircle(Color.White, 3f * d, Offset(x, y), style = Stroke(1f * d)); continue }
                // the picked target gets a mint ring so it stands out from the other pins
                if (target != null && Geo.distanceM(target, p.pin.position) < 1.0) drawCircle(Color(0xFF70F2DF), 11f * d, Offset(x, y), style = Stroke(2.5f * d))
                val stem = 18f * d
                drawLine(Color.White, Offset(x, y), Offset(x, y - stem), 2f * d)
                drawCircle(color, 5f * d, Offset(x, y)); drawCircle(Color.White, 5f * d, Offset(x, y), style = Stroke(1.5f * d))
                val title = p.pin.name.take(32) + "  " + Units.distance(p.screen.distanceM)
                val sub = if (p.pin.heightKnown) null else "height guessed"
                val tw = maxOf(label.measureText(title), sub?.let { small.measureText(it) } ?: 0f) + 20f * d
                val th = (if (sub == null) 26f else 40f) * d
                val r = RectF(x - tw / 2, y - stem - th, x + tw / 2, y - stem)
                nc.drawRoundRect(r, 5f * d, 5f * d, box)
                nc.drawRoundRect(r, 5f * d, 5f * d, edgeLine)
                nc.drawText(title, r.left + 10f * d, r.top + 18f * d, label)
                if (sub != null) nc.drawText(sub, r.left + 10f * d, r.top + 33f * d, small)
            } else if (!compact) {
                // just off the side: a chip with an arrow, the name and the distance (pack 01). Chips sit in a row above the
                // numbers strip, left of centre for pins to the left and right of centre for pins to the right, so they never
                // cover the flight or camera buttons on the rails.
                val d = density
                val left = p.screen.x < 0
                val i = if (left) leftCount++ else rightCount++
                if (i >= 2) continue
                val t = p.pin.name.take(18) + "  " + Units.distance(p.screen.distanceM)
                val cw = label.measureText(t) + 40f * d
                val ch = 28f * d
                val y = h - 80f * d - i * (ch + 6f * d)
                val cx = if (left) w / 2 - 6f * d - cw else w / 2 + 6f * d
                val r = RectF(cx, y - ch / 2, cx + cw, y + ch / 2)
                nc.drawRoundRect(r, 6f * d, 6f * d, box)
                nc.drawRoundRect(r, 6f * d, 6f * d, edgeLine)
                val ax = if (left) r.left + 14f * d else r.right - 14f * d
                val path = Path().apply {
                    if (left) { moveTo(ax - 5 * d, y); lineTo(ax + 4 * d, y - 7 * d); lineTo(ax + 4 * d, y + 7 * d) } else { moveTo(ax + 5 * d, y); lineTo(ax - 4 * d, y - 7 * d); lineTo(ax - 4 * d, y + 7 * d) }
                    close()
                }
                drawPath(path, color)
                nc.drawText(t, if (left) r.left + 26f * d else r.left + 12f * d, y + 5f * d, label)
            }
        }
    }
}
