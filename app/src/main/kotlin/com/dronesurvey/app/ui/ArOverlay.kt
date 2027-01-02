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
import com.dronesurvey.core.ArDeclutter
import com.dronesurvey.core.ArLabels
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.composed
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
 * compass settles. Near the reticle at most two pins get a label and the rest are counted (core ArDeclutter); aircraft are drawn
 * with the mark for what their report says they are, and fade as that report ages.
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
              tiltDeg: Double? = null, tiltReported: Boolean = false, aglM: Double? = null,
              /** Labels keep out of these (root px): flight gauges, the Note button, an open panel, the route card. */
              keepOut: Collection<androidx.compose.ui.geometry.Rect> = emptyList(),
              /** Labels stay inside this (root px): the centre between the flight column and the rail. Null: the whole picture. */
              labelArea: androidx.compose.ui.geometry.Rect? = null) {
    val details = view == VideoView.DETAILS || view == VideoView.SURVEY
    val all: List<PlacedPin> = if (pose == null) emptyList()
        else (ArPins.place(pose, fov, pins, maxRangeM) + ArPins.place(pose, fov, extraPins, Double.MAX_VALUE)).sortedByDescending { it.screen.distanceM }
    // tap targets found while drawing (label boxes), newest last; a tap picks the topmost one it lands on
    val hits = remember { ArrayList<Pair<RectF, () -> Unit>>() }
    val tappable = onPinTap != null || onZoneTap != null
    val tapMod = if (tappable) Modifier.pointerInput(Unit) {
        detectTapGestures { pos -> hits.lastOrNull { it.first.contains(pos.x, pos.y) }?.second?.invoke() }
    } else Modifier
    // every pin in the picture, plus edge arrows for the 6 nearest just outside it (more would hide the picture)
    // the plain camera view points only at a close aircraft and the pin the pilot picked
    val edge = ArDeclutter.order(all.filter { !it.screen.inView && (details || it.pin.urgency != com.dronesurvey.core.Urgency.CALM ||
        target != null && com.dronesurvey.core.Geo.distanceM(target, it.pin.position) < 1.0) }, target).take(if (details) 6 else 2).toSet()
    val behind = pose?.let { c -> ArPins.behind(c, fov, extraPins.filter { it.kind != null }) } ?: 0
    val placed = all.filter { it.screen.inView || it in edge }
    // pin labels per Astra pack 01: dark rounded label with a thin border, white stem, coloured dot with a white ring
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 14f * density; typeface = Typeface.DEFAULT_BOLD }
    val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC5D7E5.toInt(); textSize = 11f * density; typeface = Typeface.DEFAULT_BOLD }
    val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEB081522.toInt() }
    val edgeLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF526D81.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.5f * density }
    val airportEdge = Paint(edgeLine).apply { color = 0xFF81CDFF.toInt(); strokeWidth = 2f * density }
    // where this drawing sits on the screen, to turn the root-px keep-out areas into its own
    val origin = remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
    Canvas(modifier.then(tapMod).onGloballyPositioned { origin.value = it.positionInRoot() }) {
        hits.clear()
        val w = size.width; val h = size.height
        val o = origin.value
        val blocks = keepOut.map { ArLabels.Box(it.left - o.x, it.top - o.y, it.right - o.x, it.bottom - o.y) }
        val area = labelArea?.let { ArLabels.Box(it.left - o.x, it.top - o.y, it.right - o.x, it.bottom - o.y) } ?: ArLabels.Box(4f, 0f, w - 4f, h)
        // a label is drawn only where it covers no control or panel, so it never hides one or peeks out from under it
        // labels already placed count as blocks too, so labels never sit on each other
        val taken = ArrayList<ArLabels.Box>(blocks)
        // nor does any sit on the centre cross
        (16f * density).let { r -> taken += ArLabels.Box(w / 2 - r, h / 2 - r, w / 2 + r, h / 2 + r) }
        fun free(r: RectF) = ArLabels.free(ArLabels.Box(r.left, r.top, r.right, r.bottom), area, taken)
        // the small corner preview: dots only, no labels or chips (they would cover the whole preview)
        val compact = w < 320f * density
        if (drawSyntheticView && pose != null) {
            // demo mode has no camera: draw sky and ground split at the true horizon so the pins have something to sit on
            val yn = tan(Geo.rad(-pose.pitchDeg)) / fov.tanHalfV
            val hy = ((1 - yn) / 2 * h).toFloat().coerceIn(-1f, h + 1f)
            drawRect(Brush.verticalGradient(listOf(Color(0xFF3E5670), Color(0xFF4D6580))), size = size.copy(height = hy.coerceAtLeast(0f)))
            drawRect(Brush.verticalGradient(listOf(Color(0xFF34452C), Color(0xFF2A3824)), startY = hy, endY = h), topLeft = Offset(0f, hy.coerceAtLeast(0f)))
            drawLine(Color.White.copy(alpha = 0.5f), Offset(0f, hy), Offset(w, hy), 2f)
            // below the centre cross, clear of the buttons at the top; left out where a gauge card or the strip would cover part of it
            if (!compact && details) small.measureText("Demo view: no camera, pretend horizon").let { tw ->
                val y = h * 0.62f
                if (free(RectF((w - tw) / 2, y - small.textSize, (w + tw) / 2, y + small.descent()))) drawContext.canvas.nativeCanvas.drawText("Demo view: no camera, pretend horizon", (w - tw) / 2, y, small)
            }
        }
        // a clean view draws nothing over the picture (the demo's pretend sky and ground above is the picture itself)
        if (view == VideoView.CLEAN) return@Canvas
        // the fog view has its own horizon and ground; the tape and ladder on top of them only hid its warnings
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
                // DJI's own limit, never to be read as the law's
                val t1 = "DJI " + z.category.label.replaceFirstChar { it.lowercase() } + " · Approx."
                val t2 = z.name.take(30)
                val tw = maxOf(label.measureText(t1), small.measureText(t2)) + 20f * density
                val r = RectF((x - tw / 2).coerceIn(area.left, maxOf(area.left, area.right - tw)), y - 46f * density, 0f, y - 6f * density).also { it.right = it.left + tw }
                if (!free(r)) continue
                taken += ArLabels.Box(r.left, r.top, r.right, r.bottom)
                val border = Paint(edgeLine).apply { color = zoneColor(z.category).toArgbInt(); strokeWidth = 2f * density }
                nc.drawRoundRect(r, 5f * density, 5f * density, box)
                nc.drawRoundRect(r, 5f * density, 5f * density, border)
                nc.drawText(t1, r.left + 10f * density, r.top + 17f * density, label)
                nc.drawText(t2, r.left + 10f * density, r.top + 33f * density, small)
                onZoneTap?.let { cb -> hits += RectF(r).apply { inset(-6f * density, -6f * density) } to { cb(z.zoneId, z.partIndex) } }
            }
        }
        // pin labels are placed in order of urgency, the pilot's pick, then distance, so that one keeps its label when two would
        // overlap (drawn far first, below); near the reticle only the first two get one
        val d0 = density
        val titles = HashMap<PlacedPin, Pair<String, String?>>()
        val boxes = HashMap<PlacedPin, RectF>()
        val plan = ArDeclutter.plan(placed.filter { it.screen.inView }, target, (w / h).toDouble())
        if (!compact) for (p in plan.labelled) {
            val airport = Airports.isAirportPin(p.pin)
            val title = (if (airport) "✈ " else "") + p.pin.name.take(32) + if (p.pin.rangeKnown) "  " + Units.distance(p.screen.distanceM) else ""
            // an airport with no known height sits on the horizon at its true bearing: say so rather than imply a height
            val sub = p.pin.detail ?: if (p.pin.heightKnown) null else if (airport) "direction only" else "height guessed"
            titles[p] = title to sub
            val tw = maxOf(label.measureText(title), sub?.let { small.measureText(it) } ?: 0f) + 20f * d0
            val th = (if (sub == null) 26f else 40f) * d0
            // above the pin, slid sideways to stay in the centre, else below it; with no room the dot is drawn alone
            ArLabels.place((p.screen.x * w).toFloat(), (p.screen.y * h).toFloat(), tw, th, 18f * d0, area, taken)?.let {
                taken += it; boxes[p] = RectF(it.left, it.top, it.right, it.bottom)
            }
        }
        plan.note?.takeIf { !compact }?.let { t ->
            val tw = small.measureText(t) + 16f * d0
            ArLabels.place(w / 2, h / 2, tw, 22f * d0, 24f * d0, area, taken)?.let {
                taken += it
                nc.drawRoundRect(RectF(it.left, it.top, it.right, it.bottom), 5f * d0, 5f * d0, box)
                nc.drawText(t, it.left + 8f * d0, it.top + 15f * d0, small)
            }
        }
        var leftCount = 0; var rightCount = 0
        for (p in placed) {
            val color = runCatching { Color(android.graphics.Color.parseColor(p.pin.colorHex ?: "#FF3D00")) }.getOrDefault(Color(0xFFFF3D00))
            if (p.screen.inView) {
                val x = (p.screen.x * w).toFloat(); val y = (p.screen.y * h).toFloat()
                val d = density
                if (compact) { drawCircle(color.copy(alpha = p.pin.opacity), 3f * d, Offset(x, y)); drawCircle(Color.White, 3f * d, Offset(x, y), style = Stroke(1f * d)); continue }
                // the picked target gets a mint ring so it stands out from the other pins
                if (target != null && Geo.distanceM(target, p.pin.position) < 1.0) drawCircle(Color(0xFF70F2DF), 11f * d, Offset(x, y), style = Stroke(2.5f * d))
                val airport = Airports.isAirportPin(p.pin)
                val (title, sub) = titles[p] ?: ("" to null)
                val r = boxes[p]
                val kind = p.pin.kind
                if (r != null) {
                    val above = r.bottom <= y
                    drawLine(Color.White, Offset(x, y), Offset(x.coerceIn(r.left + 6f * d, r.right - 6f * d), if (above) r.bottom else r.top), 2f * d)
                }
                if (kind != null) {
                    // the mark fades with the report's age; its label keeps the age in words at full strength
                    val a = p.pin.opacity
                    drawCircle(Color(0xFF081522).copy(alpha = 0.8f * a), 12f * d, Offset(x, y)); drawCircle(color.copy(alpha = a), 12f * d, Offset(x, y), style = Stroke(1.5f * d))
                    AirMarks.draw(nc, kind, x, y, 16f * d, color.copy(alpha = a).toArgb())
                } else { drawCircle(color, 5f * d, Offset(x, y)); drawCircle(Color.White, 5f * d, Offset(x, y), style = Stroke(1.5f * d)) }
                if (r == null) continue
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
                val left = p.screen.x < 0.5
                // over or under the picture rather than beside it: the arrow points up or down
                val tall = if (p.screen.x in 0.0..1.0) (if (p.screen.y < 0) -1 else 1) else 0
                val i = if (left) leftCount++ else rightCount++
                if (i >= 2) continue
                val t = p.pin.name.take(18) + if (p.pin.rangeKnown) "  " + Units.distance(p.screen.distanceM) else ""
                val cw = label.measureText(t) + 40f * d
                val ch = 28f * d
                val y = h - 80f * d - i * (ch + 6f * d)
                val cx = if (left) w / 2 - 6f * d - cw else w / 2 + 6f * d
                val r = RectF(cx, y - ch / 2, cx + cw, y + ch / 2)
                if (!free(r)) continue
                taken += ArLabels.Box(r.left, r.top, r.right, r.bottom)
                nc.drawRoundRect(r, 6f * d, 6f * d, box)
                nc.drawRoundRect(r, 6f * d, 6f * d, edgeLine)
                val ax = if (left) r.left + 14f * d else r.right - 14f * d
                val path = Path().apply {
                    if (tall != 0) { moveTo(ax, y + tall * 6 * d); lineTo(ax - 6 * d, y - tall * 4 * d); lineTo(ax + 6 * d, y - tall * 4 * d) }
                    else if (left) { moveTo(ax - 5 * d, y); lineTo(ax + 4 * d, y - 7 * d); lineTo(ax + 4 * d, y + 7 * d) } else { moveTo(ax + 5 * d, y); lineTo(ax - 4 * d, y - 7 * d); lineTo(ax - 4 * d, y + 7 * d) }
                    close()
                }
                drawPath(path, color.copy(alpha = p.pin.opacity))
                nc.drawText(t, if (left) r.left + 26f * d else r.left + 12f * d, y + 5f * d, label)
                onPinTap?.let { cb -> val pin = p.pin; hits += RectF(r).apply { inset(-4f * d, -10f * d) } to { cb(pin) } }
            }
        }
        // nothing can point at what is behind the camera, so it is said: a picture with no marks isn't an empty sky
        if (behind > 0 && !compact && details) {
            val t = "$behind aircraft behind the camera"
            val tw = small.measureText(t) + 20f * d0
            for (i in 0..3) {
                val y = h - 80f * d0 - (maxOf(leftCount, rightCount).coerceAtMost(2) + i) * 34f * d0
                val r = RectF((w - tw) / 2, y - 12f * d0, (w + tw) / 2, y + 12f * d0)
                if (!free(r)) continue
                nc.drawRoundRect(r, 6f * d0, 6f * d0, box); nc.drawText(t, r.left + 10f * d0, y + 4f * d0, small)
                break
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
    // pack 07 frame 02: a narrow tape at the top; the readings sit in the lower centre (the survey strip), the tilt on the rail
    val tapeW = minOf(w * 0.4f, 270f * d); val tapeH = 34f * d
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
    // the heading in a filled box at the centre of the tape (tilt is on the rail scale, height above ground on the survey strip)
    val cx = w / 2
    val hdg = String.format(java.util.Locale.US, "%03.0f°", com.dronesurvey.core.Geo.norm360(pose.yawDeg))
    val big = Paint(label).apply { textAlign = Paint.Align.CENTER; color = 0xFF06141D.toInt() }
    val bw = big.measureText(hdg) + 16f * d
    val hb = android.graphics.RectF(cx - bw / 2, top + 3f * d, cx + bw / 2, top + tapeH - 3f * d)
    nc.drawRoundRect(hb, 5f * d, 5f * d, Paint().apply { isAntiAlias = true; color = 0xFF70F2DF.toInt() })
    nc.drawText(hdg, cx, hb.bottom - 8f * d, big)
    if (tiltDeg != null && !tiltReported) {
        // a tilt that is only the last one asked for is said once, small, under the tape
        nc.drawText("tilt ≈" + String.format(java.util.Locale.US, "%+.0f°", tiltDeg) + " (set)", cx, top + tapeH + 14f * d, Paint(small).apply { textAlign = Paint.Align.CENTER; color = android.graphics.Color.WHITE })
    }
    val clearBelow = top + tapeH + 18f * d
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

/** Marks this element as a place AR pin labels keep out of ([map] feeds [ArOverlay]'s keepOut), for as long as it is shown. */
fun Modifier.arKeepOut(map: MutableMap<Any, androidx.compose.ui.geometry.Rect>): Modifier = composed {
    val key = remember { Any() }
    DisposableEffect(key) { onDispose { map.remove(key) } }
    onGloballyPositioned { val r = it.boundsInRoot(); if (map[key] != r) map[key] = r }
}
