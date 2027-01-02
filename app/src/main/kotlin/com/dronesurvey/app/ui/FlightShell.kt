package com.dronesurvey.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.drone.HandoffInfo
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CamLabels
import com.dronesurvey.core.CameraBook
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.FlightSafety
import com.dronesurvey.core.Geo
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import com.dronesurvey.core.VideoView
import com.dronesurvey.core.ZoomFlow

/*
 * The pack 07 flight shell (Astra pack 07, notes/01-flight.md, tokens-07.json): the pieces the flying screen is built from.
 * Nothing here sends anything to the drone by itself; every control hands its tap to the caller, which decides.
 */

enum class ActionStyle { NORMAL, STOP, CONFIRM }

/**
 * A flight action in the left column (136 dp wide): icon, the action and a short line under it ("Hold 1 s", "Tap to stop",
 * "Unavailable"). When the action's name needs two lines at the phone's font size, the short line gives way (TalkBack still
 * reads it) instead of either being cut off.
 */
@Composable
fun ActionButton(
    label: String, sub: String?, icon: ImageVector, height: Dp, modifier: Modifier = Modifier, style: ActionStyle = ActionStyle.NORMAL,
    enabled: Boolean = true, onClick: () -> Unit,
) = ChromeFont {
    val p = LocalPalette.current
    val (bg, fg, border) = when {
        !enabled -> Triple(p.surface.copy(alpha = 0.88f), p.disabledText, p.border.copy(alpha = 0.5f))
        style == ActionStyle.STOP -> Triple(p.stop, Color.White, Color(0xFFFF8A96))
        style == ActionStyle.CONFIRM -> Triple(p.danger, p.onDanger, Color(0xFFFF8A96))
        else -> Triple(p.surface.copy(alpha = 0.94f), p.text, p.border)
    }
    val shape = RoundedCornerShape(8.dp)
    BoxWithConstraints(modifier.width(Pack07.COLUMN_W).height(height).clip(shape).background(bg).border(p.emphasisedBorder + 0.3.dp, border, shape)
        .clickable(enabled = enabled, onClick = onClick).semantics(mergeDescendants = true) { if (sub != null) contentDescription = "$label, $sub" }) {
        val measurer = rememberTextMeasurer()
        val base = LocalTextStyle.current
        val textW = constraints.maxWidth - with(LocalDensity.current) { (8.dp + 22.dp + 7.dp + 4.dp).roundToPx() }
        val labelStyle0 = base.merge(TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold))
        val subStyle = base.merge(TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Bold))
        val fitsOneLine = { st: TextStyle -> measurer.measure(label, st, maxLines = 1, softWrap = false).size.width <= textW }
        // at large font, a label that only just wraps ("Return home") steps down (to 11 sp at most) so its "Hold 1 s" line still shows
        val labelStyle = listOf(14f, 13f, 12f, 11f).map { labelStyle0.merge(TextStyle(fontSize = it.sp)) }.firstOrNull(fitsOneLine) ?: labelStyle0
        val oneLine = fitsOneLine(labelStyle)
        val bothFit = oneLine && sub != null && with(LocalDensity.current) {
            measurer.measure(label, labelStyle, maxLines = 1).size.height + measurer.measure(sub, subStyle, maxLines = 1).size.height <= (height - 4.dp).toPx()
        }
        Row(Modifier.fillMaxSize().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp), tint = fg)
            Spacer(Modifier.width(7.dp))
            Column {
                com.dronesurvey.app.ui.CutText(label, style = labelStyle, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
                if (bothFit && sub != null) Text(sub, style = subStyle, color = if (!enabled) p.disabledText else if (style == ActionStyle.NORMAL) p.secondary else Color.White,
                    maxLines = 1, softWrap = false)
            }
        }
    }
}

/** Standard / Survey / Clean (frame 01, C01): one tap each; switching views writes nothing to the drone. */
@Composable
fun ViewSwitch(view: VideoView, modifier: Modifier = Modifier, svs: Boolean = false, onScope: () -> Unit = {}, onPick: (VideoView) -> Unit) = ChromeFont {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    val widths = listOf(48f, 60f, 54f)
    Row(modifier.width(Pack07.VIEW_W).height(Pack07.BOTTOM_H).clip(shape).background(p.surface.copy(alpha = 0.94f)).border(p.controlBorder + 0.5.dp, p.border, shape)
        .testTag("view-switch").padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
        // Synthetic shows on the Survey segment (it is Survey plus the synthetic ground); it is picked in Camera overlays
        val shownView = if (view == VideoView.SYNTHETIC) VideoView.SURVEY else view
        VideoView.switchable.forEachIndexed { i, v ->
            val on = !svs && v == shownView
            if (i > 0 && !on && (svs || VideoView.switchable[i - 1] != shownView)) Box(Modifier.width(1.dp).height(26.dp).background(p.divider))
            Box(Modifier.weight(widths[i]).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(if (on) p.accent else Color.Transparent)
                .clickable { if (!on) onPick(v) }.testTag("video-view-${v.name}")
                .semantics { contentDescription = "${v.label} view" + if (on) ", in use" else "" }, contentAlignment = Alignment.Center) {
                FitText(if (v == VideoView.STANDARD) "Fly" else if (v == VideoView.SURVEY && view == VideoView.SYNTHETIC) "Fog" else v.label,
                    if (on) p.onLight else p.text, 13.5f, Modifier.padding(horizontal = 2.dp), minSp = 10f, align = TextAlign.Center)
            }
        }
        // a divider before SVS too, as between the other segments (at 1.3x "Clean" and "SVS" ran together)
        if (!svs && VideoView.switchable.last() != shownView) Box(Modifier.width(1.dp).height(26.dp).background(p.divider))
        Box(Modifier.weight(48f).fillMaxHeight().clip(RoundedCornerShape(6.dp))
            .background(if (svs) p.accent else Color.Transparent).clickable(onClick=onScope)
            .testTag("video-view-SVS").semantics { contentDescription = "Synthetic terrain and aircraft attitude" },
            contentAlignment=Alignment.Center) {
            FitText("SVS", if(svs) p.onLight else p.text, 13.5f)
        }
    }
}

/**
 * One reading in the bottom row: its label, a shorter label for when the full one doesn't fit, the value, and an optional arrow.
 * [tag] is the name its test tag uses, the same in both strips.
 */
internal class Reading(val label: String, val short: String, val value: String, val arrowDeg: Float? = null, val tag: String = label)

/** The five flight readings. [cockpit]: the height's datum is in its label and a climb carries its sign, as in the cockpit's strip. */
internal fun flightReadings(t: Telemetry, cockpit: Boolean = false): List<Reading> {
    val fresh = t.connected && t.stateFresh
    val d = t.distanceFromHomeM.takeIf { t.homeSet }
    val pos = t.position; val h = t.home; val yaw = t.aircraftYawDeg
    val homeArrow = if (fresh && d != null && d > 3.0 && pos != null && h != null && yaw != null) Geo.norm180(Geo.bearingDeg(pos, h) - yaw).toFloat() else null
    return listOf(
        Reading(if (cockpit) "Rel height" else "Height", "Ht", if (fresh) t.heightM?.let { Units.ft(it) } ?: "—" else "—", tag = "Height"),
        Reading("To home", "Home", if (fresh) d?.let { Units.distance(it) } ?: "—" else "—", homeArrow),
        Reading("Speed", "Spd", if (fresh) Units.mph(t.horizontalSpeedMs) else "—"),
        // round tiny values to zero so it never shows "-0.0"
        Reading("Climb", "Clb", if (fresh) (t.verticalSpeedMs * 3.28084).let { if (kotlin.math.abs(it) < 0.05) 0.0 else it }
            .let { (if (cockpit && it > 0) "+" else "") + "%.1f ft/s".format(it) } else "—"),
        Reading("Heading", "Hdg", if (fresh) t.aircraftYawDeg?.let { "%03.0f°".format(Geo.norm360(it)) } ?: "—" else "—"),
    )
}

/**
 * The five flight readings (frame 01: height, to home, speed, climb, heading). Values come only from live telemetry; unknown
 * or stale shows a dash. Each value is fitted to its cell (shrinking a little at a large font size rather than being cut off),
 * and a label shortens ("Hdg") when the full word doesn't fit.
 */
@Composable
fun TelemetryRow(t: Telemetry, modifier: Modifier) = ChromeFont {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.height(Pack07.BOTTOM_H).clip(shape).background(p.surface.copy(alpha = 0.94f)).border(p.controlBorder + 0.5.dp, p.border, shape)
        .testTag("telemetry-strip").padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) { ReadingCells(flightReadings(t)) }
}

/** The readings side by side, sharing the row's width. */
@Composable
internal fun RowScope.ReadingCells(cells: List<Reading>) {
    val p = LocalPalette.current
    val measurer = rememberTextMeasurer()
    val valueStyle = LocalTextStyle.current.merge(TextStyle(fontSize = p.flightValueSp.sp, fontWeight = FontWeight.Bold))
    val captionStyle = LocalTextStyle.current.merge(TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold))
    val density = LocalDensity.current
    val pad = 4.dp
    // each cell gets room in proportion to what its value (or full label) needs, so a long distance isn't squeezed by a short heading
    val needs = cells.map { c ->
        val value = measurer.measure(c.value, valueStyle, maxLines = 1, softWrap = false).size.width.toFloat() +
            with(density) { (if (c.arrowDeg != null) 20.dp else 0.dp).toPx() }
        val label = measurer.measure(c.label.uppercase(), captionStyle, maxLines = 1, softWrap = false).size.width.toFloat()
        maxOf(value, label) + with(density) { (pad * 2).toPx() }
    }
    cells.forEachIndexed { i, c ->
        if (i > 0) Box(Modifier.width(1.dp).height(30.dp).background(p.divider))
        Column(Modifier.weight(needs[i]).padding(horizontal = pad), horizontalAlignment = Alignment.CenterHorizontally) {
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val full = measurer.measure(c.label.uppercase(), captionStyle, maxLines = 1, softWrap = false).size.width <= constraints.maxWidth
                Caption(if (full) c.label else c.short)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                c.arrowDeg?.let { Icon(DsIcons.Drone, "Direction home", Modifier.padding(end = 3.dp).size(16.dp).rotate(it), tint = p.accent) }
                FitText(c.value, if (c.value == "—") p.secondary else p.text, p.flightValueSp, minSp = p.flightValueSp * 0.72f, textTag = "tele-${c.tag}")
            }
        }
    }
}

/**
 * 1x / 2x / 4x under the right rail (frame 01, C01): three 52 dp cells. [onPick] gets a factor other than the one in use; taps
 * while the drone is still checking a zoom send nothing. Where the drone can't zoom itself the app crops the view (said on the
 * zoom source tile above), so no factor is greyed while a camera is linked.
 */
@Composable
fun ZoomStrip(cam: CameraState, enabled: Boolean, modifier: Modifier = Modifier, width: Dp = Pack07.RAIL_W, onPick: (String) -> Unit) = ChromeFont {
    val p = LocalPalette.current
    val z = cam.zoom
    val shown = if (enabled) ZoomFlow.factor(cam) else null
    val pending = if (enabled) z.pending else null
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.width(width).height(Pack07.BOTTOM_H).clip(shape).background(p.surface.copy(alpha = 0.94f)).border(p.controlBorder + 0.5.dp, p.border, shape)
        .testTag("zoom-bar").padding(horizontal = 1.5.dp), verticalAlignment = Alignment.CenterVertically) {
        ZoomFlow.FACTORS.forEach { f ->
            val v = f.toDouble()
            val isNow = shown != null && kotlin.math.abs(shown - v) < 0.05
            val isPending = pending?.toDoubleOrNull()?.let { kotlin.math.abs(it - v) < 0.05 } == true
            val crop = enabled && v > 1.0 && !ZoomFlow.nativeFor(cam, v)
            val fg = when { !enabled -> p.disabledText; isNow -> p.onLight; isPending -> p.caution; else -> p.text }
            // the whole 48 dp of the strip's height takes the tap; the coloured cell is drawn 3 dp smaller inside it
            Row(Modifier.weight(1f).fillMaxHeight().clickable(enabled = enabled) { if (!isNow && pending == null) onPick(f) }
                .testTag("zoom-$f")
                .semantics { contentDescription = "Zoom ${f}x" + (if (crop) ", view crop" else "") + when { !enabled -> ", camera offline"; isNow -> ", in use"; isPending -> ", checking with the drone"; else -> "" } }
                .padding(horizontal = 1.5.dp, vertical = 3.dp).clip(RoundedCornerShape(6.dp)).background(if (isNow) p.accent else Color.Transparent)
                .border(1.5.dp, if (isPending) p.caution else Color.Transparent, RoundedCornerShape(6.dp)),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                if (isPending) Icon(DsIcons.Time, null, Modifier.size(14.dp), tint = fg)
                // shrinks rather than clips at the phone's largest font sizes (U03; main's #58 narrowed its zoom row for the same reason)
                FitText("${f}×", fg, 17f, minSp = 10f)
            }
        }
    }
}

/**
 * The zoom source tile above the zoom strip (frames 01, 04, 05, 09): what the picture is ("Full frame" over ISO and shutter,
 * "View crop" over "Recording stays 1x" on the Air 2, "Camera zoom" on the Mini 2 once the drone has confirmed it), or "Camera
 * offline · Waiting for video". [compact] is the one-line form used while a warning moves the rail down; it keeps the crop
 * warning. A tap shows the drone's own note about the zoom, when there is one.
 */
@Composable
fun ZoomSource(cam: CameraState, connected: Boolean, videoSeen: Boolean, compact: Boolean, modifier: Modifier = Modifier, width: Dp = Pack07.RAIL_W) = ChromeFont {
    val p = LocalPalette.current
    val z = cam.zoom
    val linked = connected && cam.linked
    val shown = if (linked) ZoomFlow.factor(cam) else null
    var showWhy by remember(z.crop, z.note) { mutableStateOf(false) }
    val cropping = linked && ZoomFlow.cropping(cam)
    val nativeNow = linked && shown != null && shown > 1.0 && !cropping
    val l = when {
        !connected -> Lines("Camera offline", "Waiting for video", p.accent)
        !cam.linked -> Lines("Camera offline", "Waiting for the camera", p.accent)
        !videoSeen -> Lines("Waiting for video", CameraBook.readout(cam), p.pending)
        z.pending != null -> Lines("Checking ${CamLabels.label(CamKey.ZOOM, z.pending!!)}", "Map view and AR paused", p.caution, note = true)
        z.refused != null -> Lines("Zoom refused", z.refused, p.caution, note = true)
        shown == null -> Lines("Zoom —", "Checking with the drone", p.caution, note = true)
        cropping && (ZoomFlow.recordedFactor(cam) ?: 1.0) > 1.0 -> Lines("Camera zoom + view crop", "Recording at ${ZoomFlow.recordedFactor(cam)?.let { "%.0f".format(it) } ?: "—"}x", p.preview, note = true)
        cropping -> Lines("View crop · ${ZoomFlow.label(cam)}", "Recording stays 1x", p.preview, note = true)
        nativeNow -> Lines("Camera zoom · ${ZoomFlow.label(cam)}", CameraBook.readout(cam), p.accent)
        else -> Lines("Full frame", CameraBook.readout(cam), p.accent)
    }
    val note = z.note
    val shape = RoundedCornerShape(8.dp)
    // the tap target for the drone's note is a layer over the tile, not the tile itself, so the tile's lines keep their own
    // test tags and TalkBack reads them as they are
    Box(modifier.width(width).clip(shape).background(p.surface.copy(alpha = 0.94f)).border(p.controlBorder + 0.5.dp, p.border, shape).testTag("zoom-source")) {
        Column(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = if (compact) 0.dp else 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (showWhy && note != null && !compact) {
                com.dronesurvey.app.ui.CutText(note, color = p.text, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("zoom-note"))
            } else {
                // the crop warning stays even in the one-line form
                val top = if (compact && cropping) l.top + " · rec " + "%.0f".format(ZoomFlow.recordedFactor(cam) ?: 1.0) + "x" else l.top
                FitText(top, l.color, if (compact) 11f else 13.5f, minSp = 8.5f, align = TextAlign.Center, textTag = if (l.note) "zoom-note" else null)
                if (!compact && l.bottom != null) FitText(l.bottom, p.text, 11.5f, minSp = 9f, align = TextAlign.Center,
                    textTag = if (l.top == "Full frame" || l.top.startsWith("Camera zoom ·") || l.top == "Waiting for video") "camera-readout" else null)
            }
        }
        if (note != null && linked) Box(Modifier.matchParentSize().clickable { showWhy = !showWhy }
            .semantics { contentDescription = if (showWhy) "Hide the drone's note" else "Why: $note" })
    }
}

private class Lines(val top: String, val bottom: String?, val color: Color, val note: Boolean = false)

/**
 * The tilt scale (frame 01, C01): a fixed 0° mark for the connected aircraft, a moving dot, a short fill from zero to the dot
 * and the signed value. The scale runs from the gimbal's own upper limit (+24° Air 2, +20° Mini 2 with DJI's pitch extension,
 * 0 when the gimbal can't tilt up) to -90°. An unknown tilt shows a dash and no pointer. A tilt that is only the last one
 * asked for (the Mini 2 may not report one) is marked ≈.
 */
@Composable
fun TiltScale(pitchDeg: Double?, reported: Boolean, upLimitDeg: Double, modifier: Modifier = Modifier) = ChromeFont {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    TiltBody(pitchDeg, reported, upLimitDeg, modifier.width(Pack07.TILT_SCALE_W).height(Pack07.RAIL_H).clip(shape).background(p.surface.copy(alpha = 0.94f)).border(p.controlBorder + 0.5.dp, p.border, shape)
        .testTag("tilt-scale").semantics(mergeDescendants = true) {
            contentDescription = tiltSaid(pitchDeg, reported, upLimitDeg)
        })
}

/** The tilt for TalkBack: "Camera tilt -32 degrees, range +20 to -90". */
internal fun tiltSaid(pitchDeg: Double?, reported: Boolean, upLimitDeg: Double): String =
    "Camera tilt " + (pitchDeg?.let { (if (!reported) "about " else "") + "%.0f degrees".format(it) } ?: "unknown") +
        ", range +${upLimitDeg.coerceIn(0.0, 30.0).toInt()} to -90"

/**
 * What a tilt reading draws: the upper limit, the track with its zero mark and dot, and the value. [markAbove] dashes the part
 * of the track above level, and leaves the upper limit out for a gimbal that stops at level (the zero mark says it already).
 */
@Composable
internal fun TiltBody(pitchDeg: Double?, reported: Boolean, upLimitDeg: Double, modifier: Modifier, markAbove: Boolean = false) {
    val p = LocalPalette.current
    val up = upLimitDeg.coerceIn(0.0, 30.0)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (!markAbove || up > 0.0) Text("+${up.toInt()}°", color = p.text, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 4.dp))
        // track: from the upper limit (top) to -90 (bottom)
        Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 4.dp)) {
            val accent = p.accent; val text = p.text; val sec = p.secondary
            Canvas(Modifier.fillMaxSize()) {
                val x = size.width * 0.62f
                val top = 2f; val bottom = size.height - 2f
                fun yOf(deg: Double) = (top + (up - deg) / (up + 90.0) * (bottom - top)).toFloat()
                val aboveEnd = if (markAbove) yOf(0.0) else top
                if (aboveEnd > top) drawLine(text, Offset(x, top), Offset(x, aboveEnd), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())))
                drawLine(sec, Offset(x, aboveEnd), Offset(x, bottom), 2.dp.toPx())
                // ticks every 30° below level, and the fixed zero mark across the track
                for (d in listOf(-30.0, -60.0, -90.0)) drawLine(sec, Offset(x - 5.dp.toPx(), yOf(d)), Offset(x, yOf(d)), 1.5.dp.toPx())
                val y0 = yOf(0.0)
                drawLine(text, Offset(x - 9.dp.toPx(), y0), Offset(x + 9.dp.toPx(), y0), 2.dp.toPx())
                if (pitchDeg != null) {
                    val yp = yOf(pitchDeg.coerceIn(-90.0, up))
                    drawLine(accent, Offset(x, y0), Offset(x, yp), 4.dp.toPx())
                    drawCircle(accent, 5.dp.toPx(), Offset(x, yp))
                }
            }
            Text("0°", color = p.text, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 3.dp).zeroOffset(up).testTag("tilt-zero"))
        }
        Text("−90°", color = p.text, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        Box(Modifier.padding(horizontal = 5.dp, vertical = 3.dp).fillMaxWidth().height(1.dp).background(p.divider))
        FitText(pitchDeg?.let { (if (!reported) "≈" else "") + (if (it > 0.5) "+" else if (it < -0.5) "−" else "") + "%.0f°".format(kotlin.math.abs(it)) } ?: "—",
            if (pitchDeg == null) p.secondary else p.accent, 16f, Modifier.padding(horizontal = 2.dp, vertical = 2.dp), minSp = 10f, align = TextAlign.Center, textTag = "tilt-value")
    }
}

/** Places its children left to right while each fits whole; the ones that don't fit are not placed (not drawn). */
@Composable
private fun WholeItemsRow(modifier: Modifier, gap: Dp, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier.clipToBounds()) { ms, c ->
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val ps = ms.map { it.measure(loose.copy(maxWidth = androidx.compose.ui.unit.Constraints.Infinity)) }
        val g = gap.roundToPx()
        val h = ps.maxOfOrNull { it.height } ?: 0
        val w = if (c.maxWidth != androidx.compose.ui.unit.Constraints.Infinity) c.maxWidth else ps.sumOf { it.width + g }
        layout(w, maxOf(h, c.minHeight)) {
            var x = 0
            for (pl in ps) {
                if (x + pl.width > w) break
                pl.placeRelative(x, (maxOf(h, c.minHeight) - pl.height) / 2)
                x += pl.width + g
            }
        }
    }
}

/** Moves the "0°" label down to the zero mark, which sits at up / (up + 90) of the track's height. */
private fun Modifier.zeroOffset(up: Double): Modifier = this.layout { m, c ->
    val pl = m.measure(c.copy(minHeight = 0))
    val trackH = c.maxHeight.takeIf { it != androidx.compose.ui.unit.Constraints.Infinity } ?: pl.height
    val y = ((2 + (up / (up + 90.0)) * (trackH - 4)) - pl.height - 1).toInt().coerceIn(0, (trackH - pl.height).coerceAtLeast(0))
    layout(pl.width, pl.height) { pl.placeRelative(0, y) }
}

/** A 48 dp cell of the rail: icon and a caption, or a dash caption when [enabled] is false because there is no live data. */
@Composable
fun RailCell(icon: ImageVector, caption: String?, description: String, width: Dp, modifier: Modifier = Modifier, enabled: Boolean = true,
             tint: Color? = null, onClick: () -> Unit) = ChromeFont {
    val p = LocalPalette.current
    val fg = if (enabled) tint ?: p.text else p.disabledText
    Column(modifier.width(width).height(Pack07.RAIL_CELL).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(if (caption == null) 24.dp else 19.dp), tint = fg)
        if (caption != null) FitText(caption, fg, 12f, Modifier.padding(horizontal = 2.dp), minSp = 9f, align = TextAlign.Center)
    }
}

/** A rail column: cells stacked in one rounded box with thin dividers (frame 01). */
@Composable
fun RailColumn(width: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Column(modifier.width(width).height(Pack07.RAIL_H).clip(shape).background(p.surface.copy(alpha = 0.94f)).border(p.controlBorder + 0.5.dp, p.border, shape),
        horizontalAlignment = Alignment.CenterHorizontally) { content() }
}

@Composable fun RailDivider() = Box(Modifier.padding(horizontal = 5.dp).fillMaxWidth().height(1.dp).background(LocalPalette.current.divider))

/** The shutter in a 48 dp rail cell: white ring; red dot for video, red square while recording, white dot for photo. */
@Composable
fun RailShutter(photo: Boolean, recording: Boolean, enabled: Boolean, onClick: () -> Unit) = ChromeFont {
    val p = LocalPalette.current
    val label = when { photo -> "Take photo"; recording -> "Stop recording"; else -> "Start recording" }
    Box(Modifier.fillMaxWidth().height(Pack07.RAIL_CELL).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(42.dp).clip(CircleShape).border(3.dp, if (enabled) p.text else p.disabledText, CircleShape), contentAlignment = Alignment.Center) {
            val c = if (!enabled) p.disabledText else if (photo) p.text else p.rec
            if (recording) Box(Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(c))
            else Box(Modifier.size(30.dp).clip(CircleShape).background(c))
        }
    }
}

/** Who is flying: DEMO or the drone's name (or why there is none), its flight mode or state, and the first one's colour. */
internal fun statusWords(p: Palette, t: Telemetry, status: String, demo: Boolean, handoff: HandoffInfo?): Triple<String, String, Color> = when {
    demo -> Triple("DEMO", t.flightMode ?: "Simulation", p.demo)
    t.connected -> Triple(t.modelName ?: t.model.label,
        when {
            t.simulatorActive -> "DJI simulator"; !t.stateFresh -> "No live data"; t.goingHome -> "Returning"; t.landing -> "Landing"
            else -> t.flightMode ?: if (t.flying) "In flight" else "On the ground"
        }, p.text)
    handoff != null -> Triple("Switching", "No live data", p.caution)
    else -> Triple("Not connected", status.ifEmpty { "No drone" }, p.caution)
}

/**
 * Top bar (frame 01): aircraft and state, battery, signal, GPS, flight time or REC, then DJI Fly, Missions and Menu.
 * Unknown values show a dash, never a guess or an old value.
 */
@Composable
fun StatusBar07(
    t: Telemetry, status: String, demo: Boolean, handoff: HandoffInfo?, menuOpen: Boolean, missionsOpen: Boolean,
    onDetails: () -> Unit = {}, media: String? = null, onDjiFly: () -> Unit, onMissions: () -> Unit, onMenu: () -> Unit,
) = ChromeFont {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().height(Pack07.STATUS_H).background(p.base.copy(alpha = 0.96f)).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        val (name, sub, nameColor) = statusWords(p, t, status, demo, handoff)
        // both lines are measured at the phone's real font size; if they can't both fit the bar, the second line gives way
        val measurer = rememberTextMeasurer()
        val base = LocalTextStyle.current
        val bothFit = with(LocalDensity.current) {
            measurer.measure(name, base.merge(TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold)), maxLines = 1).size.height +
                measurer.measure(sub, base.merge(TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold)), maxLines = 1).size.height <= (Pack07.STATUS_H - 4.dp).toPx()
        }
        // not the shown drone's stream: the real one keeps going if demo mode is switched on meanwhile
        val live = com.dronesurvey.app.drone.DjiDrone.liveStream.collectAsState().value.streaming
        // LIVE and REC together would push the battery off a narrow phone, so the drone's name gives way
        Column(Modifier.widthIn(max = if (live && t.recording) 70.dp else 124.dp).fillMaxHeight().clickable(onClick=onDetails).testTag("flight-details").padding(end = 8.dp).semantics(mergeDescendants = !bothFit) { if (!bothFit) contentDescription = "$name, $sub, open flight status" }, verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                com.dronesurvey.app.ui.CutText(name, modifier = Modifier.weight(1f, fill=false), color = nameColor, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(" ▾", color = p.accent, fontSize = 12.sp)
            }
            if (bothFit) com.dronesurvey.app.ui.CutText(sub, color = if (demo) p.demo else if (t.connected && t.stateFresh) p.accent else p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // on a narrow phone the pills scroll sideways instead of pushing DJI Fly, Missions and Menu off the screen
        // on a narrow phone (or at a large font size) the pills that don't fit whole are left out, last first, instead of being
        // cut in half or pushing DJI Fly, Missions and Menu off the screen; battery comes first so it always shows
        WholeItemsRow(Modifier.weight(1f), 5.dp) {
            val on = t.connected
            val bat = if (on) t.batteryPct else null
            StatusPill(DsIcons.Battery, bat?.let { "$it%" } ?: "—", batteryColor(p, bat))
            val link = if (on) listOfNotNull(t.uplinkPct, t.downlinkPct).minOrNull() else null
            StatusPill(DsIcons.Signal, link?.let { "$it%" } ?: "—", when { link == null -> p.secondary; link < FlightSafety.WEAK_LINK_PCT -> p.caution; else -> p.accent })
            val gps = if (on && t.stateFresh) t.gpsLevel else null
            StatusPill(DsIcons.Gps, when { gps == null -> "GPS —"; gps <= 0 -> "No GPS"; else -> "GPS $gps/5 · ${t.satellites?.toString() ?: "—"}" },
                when { gps == null -> p.secondary; gps <= 0 -> p.danger; gps < 3 -> p.caution; else -> p.accent })
            if (!(on && t.recording)) StatusPill(DsIcons.Time, if (on && t.stateFresh && t.flying) Units.clock(t.flightTimeSec) else "—", p.secondary, Modifier.testTag("status-time"))
            if (media != null) StatusPill(DsIcons.Camera, media, p.secondary, Modifier.clickable(onClick = onDetails))
            if (com.dronesurvey.app.data.LocalData.on.collectAsState().value)
                StatusPill(DsIcons.Shield, com.dronesurvey.core.LocalDataMode.MARKER, p.secondary, Modifier.testTag("status-local-data"))
        }
        // recording: the time stays in the top bar, outside the scrolling pills, so it is always in sight
        if (t.connected && t.recording) RecPill(t.recordingSec, Modifier.padding(start = 5.dp))
        if (live) LiveBadge(Modifier.padding(start = 5.dp))
        TopTarget(DsIcons.Switch, "DJI Fly", 97.dp, false, onDjiFly, "top-djifly")
        Box(Modifier.width(1.dp).height(26.dp).background(p.divider))
        TopTarget(DsIcons.Route, "Missions", 118.dp, missionsOpen, onMissions, "top-missions", accent = true)
        Box(Modifier.width(1.dp).height(26.dp).background(p.divider))
        TopTarget(DsIcons.Menu, "Menu", 90.dp, menuOpen, onMenu, "top-menu")
    }
}

fun batteryColor(p: Palette, bat: Int?): Color = when {
    bat == null -> p.secondary; bat <= FlightSafety.CRITICAL_BATTERY -> p.rec; bat <= FlightSafety.LOW_BATTERY -> p.caution; else -> p.accent
}

@Composable
fun RecPill(sec: Int, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier.height(32.dp).clip(RoundedCornerShape(6.dp)).background(p.rec).padding(horizontal = 8.dp).testTag("rec-pill"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White))
        Text("REC " + Units.clock(sec), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun TopTarget(icon: ImageVector, label: String, width: Dp, open: Boolean, onClick: () -> Unit, tag: String, accent: Boolean = false) {
    val p = LocalPalette.current
    val fg = if (accent || open) p.accent else p.text
    // at a large font size the three top buttons drop their icons and fit their words, so the status pills (flight time
    // included) keep their room; they stay full height and at least 48 dp wide
    val large = LocalDensity.current.fontScale > 1.15f
    Row((if (large) Modifier.widthIn(min = 48.dp) else Modifier.width(width)).fillMaxHeight().padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp))
        .background(if (open) p.selected else Color.Transparent).clickable(onClick = onClick).testTag(tag).let { if (large) it.padding(horizontal = 6.dp) else it },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (!large) Icon(icon, null, Modifier.padding(end = 7.dp).size(20.dp), tint = fg)
        Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

/** A routine message in the toast lane (frame 07, C04): no button, an icon and one or two lines. */
@Composable
fun ToastLane(text: String, modifier: Modifier = Modifier) = ChromeFont {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    // a lane over the video like the gauges: its text stops growing at the tested large font, and it counts against the open view
    Row(modifier.coverAlways().widthIn(min = Pack07.TOAST_W).heightIn(min = Pack07.TOAST_H).clip(shape).background(p.base.copy(alpha = 0.95f))
        .border(p.emphasisedBorder + 0.3.dp, p.accent, shape).testTag("notice-lane").padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(DsIcons.Check, null, Modifier.size(18.dp), tint = p.accent)
        com.dronesurvey.app.ui.CutText(text, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Clean view's way back (frame 03): a tap on the left half of the bare picture goes to Standard, the right half to Survey.
 * Sits under every control, so a flight action, a warning or a panel always takes its own tap first. Also offered to TalkBack
 * as two named actions. Switching views sends nothing to the drone.
 */
@Composable
fun CleanExitLayer(modifier: Modifier, onStandard: () -> Unit, onSurvey: () -> Unit) {
    Row(modifier.semantics {
        customActions = listOf(CustomAccessibilityAction("Show Standard view") { onStandard(); true }, CustomAccessibilityAction("Show Survey view") { onSurvey(); true })
    }) {
        Box(Modifier.weight(1f).fillMaxHeight().clickable(onClick = onStandard).testTag("clean-exit-left").semantics { contentDescription = "Back to Standard view" })
        Box(Modifier.weight(1f).fillMaxHeight().clickable(onClick = onSurvey).testTag("clean-exit-right").semantics { contentDescription = "Back to Survey view" })
    }
}

/** The steps of handing the remote back from DJI Fly (frames 10-13, 49). */
enum class HandoffStep(val number: Int?) { RELEASE(1), ALLOW(2), RECONNECTING(3), RESTORED(4), RETRY(null) }

/**
 * The remote handoff sheet (frames 10-13 and 49): which step the hand-back is at, what the pilot does next, and the one button
 * for it. Driven only by what the app already watches (DJI Fly holding the remote, Android's permission, the link, a decoded
 * frame); a permission result alone never shows "Picture back". Nothing here moves the aircraft; the sticks keep flying it.
 */
@Composable
fun HandoffSheet(step: HandoffStep, hasVideo: Boolean, modifier: Modifier, onCloseDjiFly: () -> Unit, onUseRemote: () -> Unit, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    val (title, lines, action) = when (step) {
        HandoffStep.RELEASE -> Triple("DJI Fly has the remote", listOf("Open DJI Fly's app info. Tap Force stop, then return to DroneSurvey."),
            Triple("Close DJI Fly", DsIcons.Switch, onCloseDjiFly))
        HandoffStep.ALLOW -> Triple("Give DroneSurvey access", listOf("Tap Use remote here, then Allow in Android's prompt."),
            Triple("Use remote here", DsIcons.Remote, onUseRemote))
        HandoffStep.RECONNECTING -> Triple("Reconnecting", listOf("Remote detected. Waiting for current flight data" + if (hasVideo) " and a fresh camera frame." else "."), null)
        HandoffStep.RESTORED -> Triple("Picture back", listOf(if (hasVideo) "Live video and current flight data are back." else "Current flight data is back. This build shows no live video.",
            "Nothing was resumed: you are flying with the sticks."), null)
        HandoffStep.RETRY -> Triple("Still waiting for permission", listOf("No live video or current flight data.", "Try again when you can use the Android prompt."),
            Triple("Use remote here", DsIcons.Remote, onUseRemote))
    }
    PagedSheet("Remote handoff", onDismiss, modifier.testTag("handoff-sheet"), icon = DsIcons.Switch,
        tag = step.number?.let { "STEP $it OF 4" } ?: "WAITING", pageKey = step,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DsButton(if (step == HandoffStep.RESTORED) "Done" else "Dismiss", null, Modifier.weight(1f), style = BtnStyle.QUIET, width = null, onClick = onDismiss)
                if (action != null) DsButton(action.first, action.second, Modifier.weight(1.6f).testTag("handoff-action"), style = BtnStyle.ACCENT, width = null, onClick = action.third)
            }
        }) {
        if (step.number != null) Row(Modifier.fillMaxWidth().testTag("handoff-progress"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 1..4) Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (i <= step.number) p.accent else p.divider))
        }
        Text(title, color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        for (l in lines) Text(l, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(DsIcons.Remote, null, Modifier.size(16.dp), tint = p.secondary)
            Text("Keep flying with the controller sticks.", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** The text size the flight screen's fixed-size controls are laid out for: the large font the app is tested at (U03). */
const val CHROME_FONT_MAX = 1.3f

/**
 * The top bar, flight column, rails and bottom row have fixed sizes, so their text grows with the phone's font up to
 * [CHROME_FONT_MAX] and no further: at Android's 200% Land, Return home, the bar's buttons and the numbers would be cut off.
 * Panels scroll, so they keep the phone's full size.
 */
@Composable
fun ChromeFont(max: Float = CHROME_FONT_MAX, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    if (d.fontScale <= max) content()
    else androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(d.density, max), content = content)
}
