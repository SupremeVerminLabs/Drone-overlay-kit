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
fun ArOverlay(modifier: Modifier, pose: CameraPose?, fov: Fov, pins: List<com.dronesurvey.core.ArPin>, maxRangeM: Double, drawSyntheticView: Boolean) {
    val all: List<PlacedPin> = if (pose == null) emptyList() else ArPins.place(pose, fov, pins, maxRangeM)
    // every pin in the picture, plus edge arrows for the 6 nearest just outside it (more would hide the picture)
    val edge = all.filter { !it.screen.inView }.sortedBy { it.screen.distanceM }.take(6).toSet()
    val placed = all.filter { it.screen.inView || it in edge }
    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 34f; typeface = Typeface.DEFAULT_BOLD }
    val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE0E0E0.toInt(); textSize = 26f }
    val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB0000000.toInt() }
    Canvas(modifier) {
        val w = size.width; val h = size.height
        if (drawSyntheticView && pose != null) {
            // demo mode has no camera: draw sky and ground split at the true horizon so the pins have something to sit on
            val yn = tan(Geo.rad(-pose.pitchDeg)) / fov.tanHalfV
            val hy = ((1 - yn) / 2 * h).toFloat().coerceIn(-1f, h + 1f)
            drawRect(Brush.verticalGradient(listOf(Color(0xFF2B4F73), Color(0xFF8DB3D6))), size = size.copy(height = hy.coerceAtLeast(0f)))
            drawRect(Brush.verticalGradient(listOf(Color(0xFF55683F), Color(0xFF2C3A22)), startY = hy, endY = h), topLeft = Offset(0f, hy.coerceAtLeast(0f)))
            drawLine(Color.White.copy(alpha = 0.5f), Offset(0f, hy), Offset(w, hy), 2f)
            small.measureText("Demo view: no camera, pretend horizon").let { tw -> drawContext.canvas.nativeCanvas.drawText("Demo view: no camera, pretend horizon", (w - tw) / 2, h * 0.62f, small) }   // below the centre cross, clear of the buttons at the top
        }
        // centre cross
        drawLine(Color.White.copy(alpha = 0.6f), Offset(w / 2 - 22, h / 2), Offset(w / 2 + 22, h / 2), 2f)
        drawLine(Color.White.copy(alpha = 0.6f), Offset(w / 2, h / 2 - 22), Offset(w / 2, h / 2 + 22), 2f)

        val nc = drawContext.canvas.nativeCanvas
        for (p in placed) {
            val color = runCatching { Color(android.graphics.Color.parseColor(p.pin.colorHex ?: "#FF3D00")) }.getOrDefault(Color(0xFFFF3D00))
            if (p.screen.inView) {
                val x = (p.screen.x * w).toFloat(); val y = (p.screen.y * h).toFloat()
                val stem = 46f
                drawLine(Color.White, Offset(x, y), Offset(x, y - stem), 3f)
                drawCircle(color, 9f, Offset(x, y)); drawCircle(Color.White, 9f, Offset(x, y), style = Stroke(2.5f))
                val title = p.pin.name.take(32)
                val sub = Units.distance(p.screen.distanceM) + if (p.pin.heightKnown) "" else " (height guessed)"
                val tw = maxOf(label.measureText(title), small.measureText(sub)) + 24f
                val r = RectF(x - tw / 2, y - stem - 78f, x + tw / 2, y - stem)
                nc.drawRoundRect(r, 12f, 12f, box)
                drawRect(color, Offset(r.left, r.bottom - 5f), androidx.compose.ui.geometry.Size(r.width(), 5f))
                nc.drawText(title, r.left + 12f, r.top + 36f, label)
                nc.drawText(sub, r.left + 12f, r.top + 66f, small)
            } else if (p.screen.y in -0.2..1.2) {
                // just off the side: a small arrow at the edge pointing to it
                val left = p.screen.x < 0
                val x = if (left) 18f else w - 18f; val y = (p.screen.y.coerceIn(0.1, 0.9) * h).toFloat()
                val path = Path().apply {
                    if (left) { moveTo(x - 10, y); lineTo(x + 14, y - 14); lineTo(x + 14, y + 14) } else { moveTo(x + 10, y); lineTo(x - 14, y - 14); lineTo(x - 14, y + 14) }
                    close()
                }
                drawPath(path, color)
                val t = p.pin.name.take(18)
                nc.drawText(t, if (left) x + 22f else x - 22f - small.measureText(t), y + 9f, small)
            }
        }
    }
}
