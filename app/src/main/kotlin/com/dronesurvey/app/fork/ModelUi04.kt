package com.dronesurvey.app.fork

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.LocalPalette
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Astra pack 04 (frames 18-24): icons and small overlays for the 3D results library and viewer.
 * Icons follow the pack's 24 x 24, 2.2 stroke, round caps; white strokes, tinted where drawn.
 */
internal object ModelIcons04 {
    private fun icon(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), stroke = SolidColor(Color.White), strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()

    /** cube.svg: a textured mesh. */
    val Cube by lazy { icon("cube04", "M12 2 22 7v10l-10 5-10-5V7zM2 7l10 5 10-5M12 12v10") }
    /** cloud3d.svg: a point cloud. */
    val Cloud by lazy { icon("cloud3d04", "M4 7h.5m5-4h.5m5 4h.5m4 4h.5M4 14h.5m5-4h.5m5 4h.5M9 18h.5m5 3h.5m4-4h.5") }
    /** import3d.svg. */
    val Import by lazy { icon("import3d04", "M3 10v11h18V10M12 2v13m-5-5 5 5 5-5") }
    /** reset.svg. */
    val Reset by lazy { icon("reset04", "M4 10a8 8 0 1 1 1 7M4 4v6h6") }
}

/** Formatted with thousands separators: 3,251,470. Always the real count, never rounded. */
internal fun fullCount(n: Long): String = String.format(Locale.US, "%,d", n)

/** The relative-height colours the viewer's shaders use (viridis, from 0.15 to 1.0 of the ramp), low to high. */
private val RAMP = listOf(
    floatArrayOf(0.267f, 0.005f, 0.329f), floatArrayOf(0.231f, 0.322f, 0.545f), floatArrayOf(0.129f, 0.569f, 0.549f),
    floatArrayOf(0.369f, 0.788f, 0.384f), floatArrayOf(0.992f, 0.906f, 0.145f),
)

private fun rampColour(t: Float): Color {
    val s = (t.coerceIn(0f, 1f) * 4f).coerceAtMost(3.9999f)
    val i = s.toInt()
    val f = s - i
    val a = RAMP[i]; val b = RAMP[i + 1]
    return Color(a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f)
}

/** Vertical legend for height colouring: High at the top, Low at the bottom (words, so it reads without colour). */
@Composable
internal fun HeightLegend(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    // top of the bar is the highest ground
    val stops = remember { List(9) { i -> rampColour(0.15f + 0.85f * (1f - i / 8f)) } }
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.75f)).padding(horizontal = 8.dp, vertical = 6.dp).semantics { contentDescription = "Colour by relative height: yellow is high, purple is low" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.height(112.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
            Text("High", color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text("Low", color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Box(Modifier.width(10.dp).height(104.dp).clip(RoundedCornerShape(3.dp)).background(Brush.verticalGradient(stops)))
    }
}

/** Five dots with one lit, moving along while something loads (frame 24). */
@Composable
internal fun LoadingDots(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    var lit by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(350); lit = (lit + 1) % 5 } }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (i in 0 until 5) Box(Modifier.size(8.dp).clip(CircleShape).background(if (i == lit) p.accent else p.border))
    }
}

private val AXIS_X = Color(0xFFFFAE49)
private val AXIS_Y = Color(0xFF6FB7FF)
private val AXIS_Z = Color(0xFF19DFFF)

/**
 * The file's X, Y and Z axes as the camera sees them (proposed overlay). [view] is the camera's 4 x 4 view matrix
 * (column-major, as android.opengl.Matrix makes it); only its rotation is used. Each axis carries its letter, so it
 * reads without colour. [version] changes whenever the camera moves, so the triad redraws.
 */
@Composable
internal fun AxisTriad(view: FloatArray?, version: Int, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val labelPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER } }
    Canvas(modifier.size(72.dp).semantics { contentDescription = "Axis directions" }) {
        val m = view ?: return@Canvas
        if (m.size < 16 || version < 0) return@Canvas
        val c = Offset(size.width / 2f, size.height / 2f + 4f * density)
        val len = size.minDimension * 0.36f
        labelPaint.textSize = 12f * density
        // Column-major: element (row, col) = m[col * 4 + row], so world axis i points along column i in eye space.
        val axes = listOf(Triple("X", AXIS_X, 0), Triple("Y", AXIS_Y, 1), Triple("Z", AXIS_Z, 2))
            .map { (name, col, i) -> Triple(name, col, floatArrayOf(m[i * 4], m[i * 4 + 1], m[i * 4 + 2])) }
            .sortedBy { it.third[2] } // farthest (most negative eye z) first, so nearer axes draw on top
        for ((name, col, v) in axes) {
            val end = Offset(c.x + v[0] * len, c.y - v[1] * len)
            drawLine(p.base.copy(alpha = 0.8f), c, end, 5f * density, cap = StrokeCap.Round)
            drawLine(col, c, end, 2.5f * density, cap = StrokeCap.Round)
            val lx = c.x + v[0] * (len + 9f * density)
            val ly = c.y - v[1] * (len + 9f * density) + 4f * density
            labelPaint.color = col.toArgb()
            drawContext.canvas.nativeCanvas.drawText(name, lx, ly, labelPaint)
        }
    }
}
