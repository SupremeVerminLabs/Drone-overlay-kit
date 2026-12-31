package com.dronesurvey.app.ui

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.dronesurvey.core.Sighting
import com.dronesurvey.core.SpotKind
import com.dronesurvey.core.Spotting

private fun spotColor(k: SpotKind): Color = when (k) {
    SpotKind.PERSON -> Color(0xFFFFB020)
    SpotKind.VEHICLE -> Color(0xFF5CE1E6)
    SpotKind.BOAT -> Color(0xFF7FA8FF)
}

/**
 * Boxes round the people and vehicles the spotter found, as thin outlines with a small label, so they never cover the picture
 * the way a panel would. [crop] is the app's view crop of the live picture (1 = none).
 */
@Composable
fun SpotsOverlay(modifier: Modifier, spots: List<Sighting>, crop: Float = 1f) {
    if (spots.isEmpty()) return
    val d = LocalDensity.current.density
    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * d; typeface = Typeface.DEFAULT_BOLD; color = android.graphics.Color.BLACK }
    val chip = Paint(Paint.ANTI_ALIAS_FLAG)
    Canvas(modifier.testTag("spots").semantics { contentDescription = "Spotted: " + Spotting.summary(spots) }) {
        val w = size.width; val h = size.height
        for (s0 in spots) {
            val s = Spotting.inView(s0, crop)
            if (s.right <= 0f || s.left >= 1f || s.bottom <= 0f || s.top >= 1f) continue
            val c = spotColor(s.kind)
            val l = s.left.coerceIn(0f, 1f) * w; val t = s.top.coerceIn(0f, 1f) * h
            val r = s.right.coerceIn(0f, 1f) * w; val b = s.bottom.coerceIn(0f, 1f) * h
            // a tiny find far below still gets a box big enough to see
            val minPx = 14f * d
            val cx = (l + r) / 2; val cy = (t + b) / 2
            val bw = maxOf(r - l, minPx); val bh = maxOf(b - t, minPx)
            drawRect(Color.Black.copy(alpha = 0.6f), Offset(cx - bw / 2, cy - bh / 2), Size(bw, bh), style = Stroke(4f * d))
            drawRect(c, Offset(cx - bw / 2, cy - bh / 2), Size(bw, bh), style = Stroke(2f * d))
            val text = s.kind.label + " " + (s.score * 100).toInt() + "%"
            val tw = label.measureText(text) + 8f * d; val th = 16f * d
            val top = (cy - bh / 2 - th - 2f * d).let { if (it < 0f) cy + bh / 2 + 2f * d else it }
            val rect = RectF((cx - bw / 2).coerceIn(0f, maxOf(0f, w - tw)), top, 0f, top + th).also { it.right = it.left + tw }
            chip.color = c.toArgb()
            drawContext.canvas.nativeCanvas.drawRoundRect(rect, 4f * d, 4f * d, chip)
            drawContext.canvas.nativeCanvas.drawText(text, rect.left + 4f * d, rect.bottom - 4f * d, label)
        }
    }
}

/** The Camera overlays row's second line while spotting is on. */
fun spottingLine(on: Boolean, demo: Boolean, spots: List<Sighting>): String? = when {
    !on -> null
    demo -> "On · the demo drone has no camera, so nothing to spot"
    else -> "On · " + Spotting.summary(spots) + " · runs on the phone, nothing is sent"
}
