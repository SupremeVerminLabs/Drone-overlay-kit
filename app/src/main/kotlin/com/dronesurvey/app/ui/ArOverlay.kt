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
import com.dronesurvey.core.Airports
import com.dronesurvey.core.ZoneArLine
import com.dronesurvey.core.ZoneCategory
import com.dronesurvey.core.SurveyHud
import com.dronesurvey.core.VideoView
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.remember
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.toArgb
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
              target: com.dronesurvey.core.LatLon? = null,
              /** Airport reference pins: already limited to their own ranges, so [maxRangeM] doesn't apply to them. */
              extraPins: List<com.dronesurvey.core.ArPin> = emptyList(),
              /** DJI fly-zone boundaries already projected onto the picture (core ZoneAr). */
              zoneLines: List<ZoneArLine> = emptyList(),
              onPinTap: ((com.dronesurvey.core.ArPin) -> Unit)? = null,
              onZoneTap: ((Int, Int) -> Unit)? = null,
              /** Standard, Survey (adds the survey viewport) or Clean (nothing over the picture). */
              view: VideoView = VideoView.STANDARD,
              /** Where the survey compass tape may start, below the top bar and any warning line. */
              hudTop: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp(56f),
              /** For the survey readout: the gimbal's reported tilt (null: not reported), height above ground if known. */
              tiltDeg: Double? = null, tiltReported: Boolean = false, aglM: Double? = null) {
    val all: List<PlacedPin> = if (pose == null) emptyList()
        else (ArPins.place(pose, fov, pins, maxRangeM) + ArPins.place(pose, fov, extraPins, Double.MAX_VALUE)).sortedByDescending { it.screen.distanceM }
    // tap targets found while drawing (label boxes), newest last; a tap picks the topmost one it lands on
    val hits = remember { ArrayList<Pair<RectF, () -> Unit>>() }
    val tappable = onPinTap != null || onZoneTap != null
    val tapMod = if (tappable) Modifier.pointerInput(Unit) {
        detectTapGestures { pos -> hits.lastOrNull { it.first.contains(pos.x, pos.y) }?.second?.invoke() }
    } else Modifier
    // every pin in the picture, plus edge arrows for the 6 nearest just outside it (more would hide the picture)
    val edge = all.filter { !it.screen.inView }.sortedBy { it.screen.distanceM }.take(6).toSet()
    val placed = all.filter { it.screen.inView || it in edge }
    // pin labels per Astra pack 01: dark rounded label with a thin border, white stem, coloured dot with a white ring
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14f * density; typeface = Typeface.DEFAULT_BOLD }
    val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC5D7E5.toInt(); textSize = 11f * density; typeface = Typeface.DEFAULT_BOLD }
    val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEB081522.toInt() }
    val edgeLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF526D81.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.5f * density }
    val airportEdge = Paint(edgeLine).apply { color = 0xFF81CDFF.toInt(); strokeWidth = 2f * density }
    Canvas(modifier.then(tapMod)) {
        hits.clear()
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
        // a clean view draws nothing over the picture (the demo's pretend sky and ground above is the picture itself)
        if (view == VideoView.CLEAN) return@Canvas
        if (view == VideoView.SURVEY && pose != null && !compact) drawSurveyViewport(pose, fov, hudTop.toPx(), density, label, small, box, edgeLine, tiltDeg, tiltReported, aglM)
        // centre cross with a gap in the middle (pack 01)
        val c = 10f * density; val g = 4f * density; val cs = 2f * density
        drawLine(Color.White, Offset(w / 2 - c - g, h / 2), Offset(w / 2 - g, h / 2), cs); drawLine(Color.White, Offset(w / 2 + g, h / 2), Offset(w / 2 + c + g, h / 2), cs)
        drawLine(Color.White, Offset(w / 2, h / 2 - c - g), Offset(w / 2, h / 2 - g), cs); drawLine(Color.White, Offset(w / 2, h / 2 + g), Offset(w / 2, h / 2 + c + g), cs)

        val nc = drawContext.canvas.nativeCanvas
        // ---- DJI fly-zone boundaries (pack 06 frame 12): a dark under-stroke and a dashed coloured line, labelled "Approx." ----
        if (!compact) {
            val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14f * density, 8f * density))
            for (z in zoneLines) {
                val col = zoneColor(z.category)
                for (run in z.runs) {
                    val path = Path().apply { run.forEachIndexed { i, (x, y) -> val px = (x * w).toFloat(); val py = (y * h).toFloat(); if (i == 0) moveTo(px, py) else lineTo(px, py) } }
                    drawPath(path, Color(0x99000000), style = Stroke(6f * density))
                    drawPath(path, col, style = Stroke(3f * density, pathEffect = dash))
                }
            }
            // labels for the three nearest zones that have a point in the picture
            for (z in zoneLines.filter { it.labelAt != null }.takeLast(3)) {
                val (lx, ly) = z.labelAt!!
                val x = (lx * w).toFloat(); val y = (ly * h).toFloat()
                val t1 = z.category.label + " · Approx."
                val t2 = z.name.take(30)
                val tw = maxOf(label.measureText(t1), small.measureText(t2)) + 20f * density
                val r = RectF((x - tw / 2).coerceIn(4f, w - tw - 4f), y - 46f * density, 0f, y - 6f * density).also { it.right = it.left + tw }
                val border = Paint(edgeLine).apply { color = zoneColor(z.category).toArgbInt(); strokeWidth = 2f * density }
                nc.drawRoundRect(r, 5f * density, 5f * density, box)
                nc.drawRoundRect(r, 5f * density, 5f * density, border)
                nc.drawText(t1, r.left + 10f * density, r.top + 17f * density, label)
                nc.drawText(t2, r.left + 10f * density, r.top + 33f * density, small)
                onZoneTap?.let { cb -> hits += RectF(r).apply { inset(-6f * density, -6f * density) } to { cb(z.zoneId, z.partIndex) } }
            }
        }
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
                val airport = Airports.isAirportPin(p.pin)
                val title = (if (airport) "✈ " else "") + p.pin.name.take(32) + "  " + Units.distance(p.screen.distanceM)
                // an airport with no known height sits on the horizon at its true bearing: say so rather than imply a height
                val sub = if (p.pin.heightKnown) null else if (airport) "direction only" else "height guessed"
                val tw = maxOf(label.measureText(title), sub?.let { small.measureText(it) } ?: 0f) + 20f * d
                val th = (if (sub == null) 26f else 40f) * d
                val r = RectF(x - tw / 2, y - stem - th, x + tw / 2, y - stem)
                nc.drawRoundRect(r, 5f * d, 5f * d, box)
                nc.drawRoundRect(r, 5f * d, 5f * d, if (airport) airportEdge else edgeLine)
                nc.drawText(title, r.left + 10f * d, r.top + 18f * d, label)
                if (sub != null) nc.drawText(sub, r.left + 10f * d, r.top + 33f * d, small)
                onPinTap?.let { cb -> val pin = p.pin; hits += RectF(r).apply { inset(-6f * d, -6f * d) } to { cb(pin) } }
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
                onPinTap?.let { cb -> val pin = p.pin; hits += RectF(r).apply { inset(-4f * d, -10f * d) } to { cb(pin) } }
            }
        }
    }
}

/** Zone line colours: the same colour per kind of zone as on the map and in Fly zones. */
private fun zoneColor(c: ZoneCategory): Color = ZoneColors.color(ZoneColors.hex(c))

private fun Color.toArgbInt(): Int = toArgb()

/**
 * The survey viewport (like the Field Survey Camera app): a compass tape across the top with the camera's heading, the
 * true horizon with a pitch ladder every 10 degrees, and a readout of tilt, heading and height above ground. Every mark is
 * placed from the camera's heading, tilt and field of view, so it sits where that direction really is in the picture.
 */
private fun DrawScope.drawSurveyViewport(
    pose: CameraPose, fov: Fov, topPx: Float, d: Float, label: Paint, small: Paint, box: Paint, edge: Paint,
    tiltDeg: Double?, tiltReported: Boolean, aglM: Double?,
) {
    val w = size.width; val h = size.height
    val nc = drawContext.canvas.nativeCanvas
    val shadow = Color(0x99000000)
    // ---- compass tape (drawn first so the ladder can keep clear of it) ----
    val tapeW = minOf(w * 0.5f, 420f * d); val tapeH = 34f * d
    val left = (w - tapeW) / 2; val top = topPx
    nc.drawRoundRect(android.graphics.RectF(left, top, left + tapeW, top + tapeH), 6f * d, 6f * d, box)
    nc.drawRoundRect(android.graphics.RectF(left, top, left + tapeW, top + tapeH), 6f * d, 6f * d, edge)
    val tickP = Paint(small).apply { textAlign = Paint.Align.CENTER; color = android.graphics.Color.WHITE }
    val cardinal = Paint(tickP).apply { color = 0xFFFFD54F.toInt() }
    for (k in SurveyHud.tape(pose.yawDeg, 90.0)) {
        val x = left + (k.xFrac * tapeW).toFloat()
        val len = (if (k.label != null) 10f else if (k.major) 7f else 4f) * d
        drawLine(Color.White, Offset(x, top + tapeH - len), Offset(x, top + tapeH), 1.5f * d)
        k.label?.let { nc.drawText(it, x, top + 15f * d, if (it.first().isLetter()) cardinal else tickP) }
    }
    // centre marker, then one box under it: heading, tilt (marked when only the last commanded tilt is known), height
    val cx = w / 2
    drawPath(Path().apply { moveTo(cx, top + tapeH - 2f * d); lineTo(cx - 6f * d, top + tapeH + 6f * d); lineTo(cx + 6f * d, top + tapeH + 6f * d); close() }, Color(0xFFFFD54F))
    val hdg = String.format(java.util.Locale.US, "%03.0f°", com.dronesurvey.core.Geo.norm360(pose.yawDeg))
    val tilt = tiltDeg?.let { String.format(java.util.Locale.US, "%+.0f°", it) + if (tiltReported) "" else " (set)" } ?: "—"
    val agl = aglM?.let { Units.ft(it) } ?: "—"
    val big = Paint(label).apply { textAlign = Paint.Align.LEFT }
    val rest = "   TILT $tilt   AGL $agl"
    val bw = big.measureText(hdg) + small.measureText(rest) + 20f * d
    val hb = android.graphics.RectF(cx - bw / 2, top + tapeH + 6f * d, cx + bw / 2, top + tapeH + 30f * d)
    nc.drawRoundRect(hb, 5f * d, 5f * d, box); nc.drawRoundRect(hb, 5f * d, 5f * d, edge)
    nc.drawText(hdg, hb.left + 10f * d, hb.bottom - 7f * d, big)
    nc.drawText(rest, hb.left + 10f * d + big.measureText(hdg), hb.bottom - 7f * d, Paint(small).apply { color = android.graphics.Color.WHITE })
    val clearBelow = hb.bottom + 8f * d
    // ---- horizon and pitch ladder, kept below the tape and readout ----
    val hy = (SurveyHud.horizonY(pose.pitchDeg, fov) * h).toFloat()
    if (hy in clearBelow..h) {
        val gap = 36f * d
        drawLine(shadow, Offset(0f, hy), Offset(w / 2 - gap, hy), 5f * d); drawLine(shadow, Offset(w / 2 + gap, hy), Offset(w, hy), 5f * d)
        drawLine(Color.White, Offset(0f, hy), Offset(w / 2 - gap, hy), 2f * d); drawLine(Color.White, Offset(w / 2 + gap, hy), Offset(w, hy), 2f * d)
    }
    val rung = Paint(small).apply { color = android.graphics.Color.WHITE; setShadowLayer(3f * d, 0f, 0f, android.graphics.Color.BLACK) }
    for (r in SurveyHud.ladder(pose.pitchDeg, fov)) {
        if (r.elevationDeg == 0) continue
        val y = (r.yFrac * h).toFloat()
        if (y < clearBelow) continue
        val half = (if (r.elevationDeg % 30 == 0) 46f else 30f) * d
        drawLine(shadow, Offset(w / 2 - half, y), Offset(w / 2 + half, y), 5f * d)
        drawLine(Color.White, Offset(w / 2 - half, y), Offset(w / 2 + half, y), 2f * d)
        val t = (if (r.elevationDeg > 0) "+" else "") + r.elevationDeg
        nc.drawText(t, w / 2 + half + 6f * d, y + 4f * d, rung)
    }
}
