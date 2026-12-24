package com.dronesurvey.app.fork

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.Palette
import com.dronesurvey.core.ReturnCheck
import com.dronesurvey.core.ReturnState
import com.dronesurvey.core.Units

/** The words and colour for each answer of the terrain-to-home sketch (pack 03 I). */
private fun look(p: Palette, s: ReturnState?): Pair<String, Color> = when (s) {
    ReturnState.CLEAR -> "Clear" to p.accent
    ReturnState.CLOSE -> "Close" to p.caution
    ReturnState.BELOW -> "Ridge above" to p.danger
    else -> "Unknown" to p.secondary
}

/** The caution line the app shows when the ridge is above the return height. Terrain estimate only. */
const val RETURN_CAUTION = "Return height may be below the ridge. Terrain estimate only."

/** "Return · Ridge above", in the badge row; tapping opens the sketch. */
@Composable
fun ReturnBadge(check: ReturnCheck?, onClick: () -> Unit) {
    val pal = LocalPalette.current
    val (word, color) = look(pal, check?.state)
    Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).semantics { contentDescription = "Terrain to home, $word" }
        .testTag("return-chip"), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.height(30.dp).clip(RoundedCornerShape(8.dp)).background(pal.surface.copy(alpha = 0.94f)).border(1.5.dp, color, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(DsIcons.Home, null, Modifier.size(16.dp), tint = color)
            Text("Return · $word", color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/**
 * "Terrain to home" (pack 03 I01): bare-earth ground from home to the drone and the one height it's compared with.
 * Read only: it sends nothing and changes no setting.
 */
@Composable
fun ReturnPanel(modifier: Modifier, check: ReturnCheck?, onClose: () -> Unit) {
    val pal = LocalPalette.current
    val fc = ForkColors.of(pal)
    val (word, color) = look(pal, check?.state)
    val density = LocalDensity.current.density
    val labelPaint = remember(density, color) { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb(); textSize = 13f * density; typeface = android.graphics.Typeface.DEFAULT_BOLD } }
    val endPaint = remember(density) { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFFC5D7E5.toInt(); textSize = 11f * density; typeface = android.graphics.Typeface.DEFAULT_BOLD } }
    val setting = check?.returnSettingM
    CenterPanel("Terrain to home", onClose, modifier.testTag("return-panel"),
        tag = if (setting != null) "≈ " + Units.ft(setting.toDouble()) + " RETURN SETTING" else "RETURN HEIGHT UNKNOWN", tagColor = if (setting != null) pal.caution else pal.secondary) {
        val c = check
        val ground = c?.profile.orEmpty().mapNotNull { (f, g) -> g?.let { f to it } }
        val home = c?.homeGroundM; val nominal = c?.nominalAboveHomeM
        if (c != null && home != null && ground.size >= 3) {
            val line = nominal?.let { home + it }
            val lo = minOf(ground.minOf { it.second }, home) - 8
            val hi = maxOf(ground.maxOf { it.second }, line ?: home) + 8
            Canvas(Modifier.fillMaxWidth().height(111.dp).clip(RoundedCornerShape(8.dp)).background(pal.base)) {
                val pad = 18f * density
                fun x(f: Double) = (pad + f * (size.width - 2 * pad)).toFloat()
                fun y(v: Double) = (size.height - 18f * density - (v - lo) / (hi - lo) * (size.height - 30f * density)).toFloat()
                val bottom = size.height - 18f * density
                drawPath(Path().apply { moveTo(x(ground.first().first), bottom); ground.forEach { (f, g) -> lineTo(x(f), y(g)) }; lineTo(x(ground.last().first), bottom); close() }, fc.profile)
                drawPath(Path().apply { ground.forEachIndexed { i, (f, g) -> if (i == 0) moveTo(x(f), y(g)) else lineTo(x(f), y(g)) } }, fc.profileStroke, style = Stroke(1.5f * density))
                if (line != null) {
                    // the nominal height: a straight line, dashed under "H" to show the drone climbs from home to it
                    drawLine(Color.White, Offset(x(0.0), y(home)), Offset(x(0.0), y(line)), 1.5f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                    drawLine(Color.White, Offset(x(0.0), y(line)), Offset(x(1.0), y(line)), 2.5f * density)
                    val wf = c.worstAt
                    if (wf != null) {
                        val wg = ground.minByOrNull { kotlin.math.abs(it.first - wf) }!!.second
                        drawLine(color, Offset(x(wf), y(wg)), Offset(x(wf), y(line)), 2f * density)
                        drawCircle(color, 4.5f * density, Offset(x(wf), y(wg)))
                        val gap = c.minClearanceM
                        if (gap != null) {
                            val text = if (gap >= 0) "≈" + Units.ft(gap) + " spare" else "Ridge above line"
                            val tw = labelPaint.measureText(text)
                            drawContext.canvas.nativeCanvas.drawText(text, (x(wf) - tw / 2).coerceIn(pad, (size.width - pad - tw).coerceAtLeast(pad)),
                                (minOf(y(line), y(wg)) - 10f * density).coerceAtLeast(14f * density), labelPaint)
                        }
                    }
                    drawCircle(pal.accent, 5f * density, Offset(x(1.0), y(line)))
                }
                drawCircle(fc.pilot, 5f * density, Offset(x(0.0), y(home)))
                val nc = drawContext.canvas.nativeCanvas
                nc.drawText("H", pad - 4f * density, size.height - 4f * density, endPaint)
                nc.drawText("Drone", size.width - pad - endPaint.measureText("Drone"), size.height - 4f * density, endPaint)
            }
            Gap(8.dp)
        }
        Text(when (c?.state) {
            ReturnState.CLEAR -> "Terrain below the return height along the straight line · trees excluded"
            ReturnState.CLOSE -> "Terrain close to the return height · trees excluded"
            ReturnState.BELOW -> RETURN_CAUTION
            else -> when {
                c == null -> "Shows while flying, once home and lidar heights are known"
                setting == null -> "Return height unknown: the drone didn't report it"
                else -> "No terrain profile yet (needs lidar heights here)"
            }
        }, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("Illustrative straight line only · no height change sent" + (c?.lengthM?.let { " · " + Units.distance(it) } ?: "") +
            (if (c?.partial == true) " · part of the line has no lidar" else ""), color = pal.secondary, fontSize = 12.sp)
    }
}
