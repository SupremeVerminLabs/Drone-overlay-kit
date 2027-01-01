package com.dronesurvey.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.core.Closeness
import com.dronesurvey.core.Cockpit
import com.dronesurvey.core.Obstacles
import com.dronesurvey.core.CockpitReadings
import com.dronesurvey.core.PfdState
import com.dronesurvey.core.Proximity
import com.dronesurvey.core.ProximityState
import com.dronesurvey.core.ProximityView
import com.dronesurvey.core.SensorState
import com.dronesurvey.core.Telemetry
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Sizes of the flight instruments (Astra pack 13, Cockpit 01 and components 40 and 42, scaled to the app's 780 x 360 dp flight
 * screen): a heading tape on top, speed and height tapes either side of the attitude, and the proximity ring on the right.
 */
object CockpitUi {
    val HEADING_H = 30.dp
    val TAPE_W = 44.dp
    val ATTITUDE_MIN_W = 90.dp
    val BODY_MIN_H = 80.dp
    val BODY_MAX_H = 150.dp
    val CAPTION_H = 22.dp
    val RING_MIN = 80.dp
    val RING_MAX = 118.dp
    val GAP = 5.dp
    val CHIP_H = 22.dp
    /** The middle layout (a round attitude beside three readouts) for the narrow room the flight screen leaves in flight. */
    val MID_MIN_W = 150.dp
    val MID_MIN_H = 84.dp
    val DISC_MIN = 64.dp
    val DISC_MAX = 112.dp
    /** The narrowest room the full instruments need; below it (or below [COMPACT_MIN_H] tall) one line of readings shows instead. */
    val FULL_MIN_W = TAPE_W * 2 + ATTITUDE_MIN_W + GAP * 2
    val COMPACT_MIN_H = HEADING_H + GAP + BODY_MIN_H
    /** How often the instruments re-check the data's age, so a reading that stops coming is removed even if nothing redraws. */
    const val TICK_MS = 250L
}

/**
 * The primary flight display over the video (Menu › Map & AR › Camera overlays › Flight instruments, off by default): the
 * aircraft's attitude and heading, ground speed and height above takeoff (H) from the flight controller, and the proximity
 * ring from the obstacle sensors. This is an aircraft instrument, independent of the gimbal. What shows comes from
 * [Cockpit.readings] and [Proximity.of]: a missing or stale value removes its part (never a level horizon or a zero), and a
 * drone without horizontal sensors shows "No sensing". It lays itself out in the room it is given, dropping to one line of
 * readings when that room is small. Drawing only: nothing here is sent to the drone.
 */
@Composable
fun CockpitOverlay(t: Telemetry, ageMs: () -> Long?, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(CockpitUi.TICK_MS); now = System.currentTimeMillis() } }
    // the clock ticking recomposes this, so the data's age is checked again every tick (the proximity ring reads it too)
    val r = Cockpit.readings(t, ageMs())
    val prox = Proximity.of(t.model, t.obstacles, t.connected, now)
    BoxWithConstraints(modifier.testTag("cockpit").semantics { contentDescription = describe(r, prox) }) {
        val w = maxWidth; val h = maxHeight
        val ringRoom = w >= CockpitUi.FULL_MIN_W + CockpitUi.GAP + CockpitUi.RING_MIN
        // without room for the ring, its state goes on a line under the instruments
        val chipH = if (ringRoom) 0.dp else CockpitUi.CHIP_H + 4.dp
        when {
            r.state == PfdState.NONE -> Row(horizontalArrangement = Arrangement.spacedBy(CockpitUi.GAP), verticalAlignment = Alignment.Top) {
                CockpitChip("No flight data · instruments off", p.caution, Modifier.testTag("cockpit-no-data"))
                if (h >= CockpitUi.RING_MIN && ringRoom) ProximityRing(prox, CockpitUi.RING_MIN) else ProximityChip(prox)
            }
            (w < CockpitUi.FULL_MIN_W || h < CockpitUi.COMPACT_MIN_H + chipH) && w >= CockpitUi.MID_MIN_W && h >= CockpitUi.MID_MIN_H ->
                MidInstruments(r, prox, w, h)
            w < CockpitUi.FULL_MIN_W || h < CockpitUi.COMPACT_MIN_H + chipH -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CockpitChip(compactLine(r), p.text, Modifier.testTag("cockpit-compact"), lines = 2)
                ProximityChip(prox)
            }
            else -> Column {
                val captionShown = r.attitude && h >= CockpitUi.COMPACT_MIN_H + chipH + CockpitUi.CAPTION_H + 4.dp
                val bodyH = minOf(CockpitUi.BODY_MAX_H, h - chipH - CockpitUi.HEADING_H - CockpitUi.GAP - if (captionShown) CockpitUi.CAPTION_H + 4.dp else 0.dp)
                val ringSize = if (ringRoom) minOf(CockpitUi.RING_MAX, bodyH + CockpitUi.HEADING_H - 16.dp, w - CockpitUi.FULL_MIN_W - CockpitUi.GAP) else 0.dp
                val instW = minOf(w - if (ringRoom) ringSize + CockpitUi.GAP else 0.dp, CockpitUi.TAPE_W * 2 + CockpitUi.GAP * 2 + bodyH * 1.6f)
                val attW = instW - CockpitUi.TAPE_W * 2 - CockpitUi.GAP * 2
                Row(horizontalArrangement = Arrangement.spacedBy(CockpitUi.GAP), verticalAlignment = Alignment.Top) {
                    Column(Modifier.width(instW), horizontalAlignment = Alignment.CenterHorizontally) {
                        val hdg = r.headingDeg
                        if (hdg != null) HeadingTape(hdg, Modifier.size(instW, CockpitUi.HEADING_H).testTag("cockpit-heading"))
                        else Spacer(Modifier.height(CockpitUi.HEADING_H))
                        Spacer(Modifier.height(CockpitUi.GAP))
                        Row(horizontalArrangement = Arrangement.spacedBy(CockpitUi.GAP)) {
                            val spd = r.speedMs
                            if (spd != null) VerticalTape(spd * 2.23694, 5.0, 2.0, Cockpit.mphValue(spd), "mph", Modifier.size(CockpitUi.TAPE_W, bodyH).testTag("cockpit-speed"))
                            else Spacer(Modifier.width(CockpitUi.TAPE_W))
                            AttitudeArea(r, Modifier.size(attW, bodyH))
                            val ht = r.heightM
                            if (ht != null) VerticalTape(ht * 3.28084, 25.0, 10.0, Cockpit.ftValue(ht), "ft H", Modifier.size(CockpitUi.TAPE_W, bodyH).testTag("cockpit-height"))
                            else Spacer(Modifier.width(CockpitUi.TAPE_W))
                        }
                        val pitch = r.pitchDeg
                        if (captionShown && pitch != null) {
                            Spacer(Modifier.height(4.dp))
                            CockpitChip("Aircraft attitude · " + Cockpit.pitchText(pitch), p.text, size = 11.sp)
                        }
                    }
                    if (ringRoom) ProximityRing(prox, ringSize)
                }
                if (!ringRoom) {
                    Spacer(Modifier.height(4.dp))
                    ProximityChip(prox)
                }
            }
        }
    }
}

/**
 * The narrow layout: the attitude in a round instrument with heading, speed and height readouts beside it, and the proximity
 * ring (or its line) underneath. Each readout shows a dash when its value is missing; the attitude follows [AttitudeArea].
 */
@Composable
private fun MidInstruments(r: CockpitReadings, prox: ProximityView, w: Dp, h: Dp) {
    val p = LocalPalette.current
    val disc = minOf(CockpitUi.DISC_MAX, h, w * 0.5f).coerceAtLeast(CockpitUi.DISC_MIN)
    val ringH = h - disc - CockpitUi.GAP - 16.dp
    Column(verticalArrangement = Arrangement.spacedBy(CockpitUi.GAP)) {
        Row(horizontalArrangement = Arrangement.spacedBy(CockpitUi.GAP), verticalAlignment = Alignment.CenterVertically) {
            AttitudeArea(r, Modifier.size(disc).clip(CircleShape).background(p.base.copy(alpha = 0.55f)).border(1.dp, p.border.copy(alpha = 0.7f), CircleShape))
            Column(Modifier.width(w - disc - CockpitUi.GAP), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Readout("HEADING", r.headingDeg?.let { Cockpit.headingText(it) }, "cockpit-heading")
                Readout("SPEED", r.speedMs?.let { Cockpit.mphValue(it) + " mph" }, "cockpit-speed")
                Readout("HEIGHT · H", r.heightM?.let { Cockpit.ftValue(it) + " ft" }, "cockpit-height")
            }
        }
        if (ringH >= CockpitUi.RING_MIN) ProximityRing(prox, minOf(CockpitUi.RING_MAX, ringH, w))
        else ProximityChip(prox)
    }
}

/** One readout: a small label over the value; a dash (and no test tag) when the value is missing. */
@Composable
private fun Readout(label: String, value: String?, tag: String) {
    val p = LocalPalette.current
    val m = Modifier.clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.78f)).padding(horizontal = 7.dp, vertical = 2.dp)
    Column(if (value != null) m.testTag(tag) else m) {
        Text(label, color = p.secondary, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        CutText(value ?: "—", color = if (value != null) p.text else p.secondary, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun describe(r: CockpitReadings, prox: ProximityView): String = buildString {
    append("Flight instruments: ")
    append(listOfNotNull(
        r.headingDeg?.let { "heading " + Cockpit.headingText(it) },
        r.speedMs?.let { Cockpit.mphValue(it) + " mph" },
        r.heightM?.let { Cockpit.ftValue(it) + " ft above takeoff" },
        r.pitchDeg?.let { Cockpit.pitchText(it) } ?: "no attitude",
    ).joinToString(", "))
    append(". Obstacle sensing: ${prox.headline}, ${prox.detail}.")
}

private fun compactLine(r: CockpitReadings): String = listOf(
    r.headingDeg?.let { Cockpit.headingText(it) } ?: "HDG —",
    r.speedMs?.let { Cockpit.mphValue(it) + " mph" } ?: "— mph",
    r.heightM?.let { Cockpit.ftValue(it) + " ft H" } ?: "— ft H",
    r.pitchDeg?.let { Cockpit.pitchText(it) } ?: "no attitude",
).joinToString(" · ")

@Composable
private fun CockpitChip(text: String, colour: Color, modifier: Modifier = Modifier, size: TextUnit = 12.sp, lines: Int = 1) {
    val p = LocalPalette.current
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.82f)).padding(horizontal = 10.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center) {
        CutText(text, color = colour, fontSize = size, lineHeight = size * 1.2f, fontWeight = FontWeight.Bold, maxLines = lines, overflow = TextOverflow.Ellipsis)
    }
}

/** Text drawn on a canvas, centred on [x] with its baseline at [y]. */
private fun DrawScope.text(s: String, x: Float, y: Float, colour: Color, sizePx: Float, align: android.graphics.Paint.Align = android.graphics.Paint.Align.CENTER) {
    val paint = android.graphics.Paint().apply {
        isAntiAlias = true; color = colour.toArgb(); textSize = sizePx; textAlign = align
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    drawContext.canvas.nativeCanvas.drawText(s, x, y, paint)
}

/** The heading tape (component 42, 308 x 39 in the pack): marks every 10 degrees, the heading boxed in the middle. */
@Composable
private fun HeadingTape(headingDeg: Double, modifier: Modifier) {
    val p = LocalPalette.current
    val plate = p.base.copy(alpha = 0.78f)
    Canvas(modifier) {
        val radius = CornerRadius(8.dp.toPx())
        drawRoundRect(plate, cornerRadius = radius)
        val cx = size.width / 2
        val half = size.width / 2 - 10.dp.toPx()
        val boxW = 46.dp.toPx()
        val label = 11.sp.toPx()
        for ((deg, off) in Cockpit.headingMarks(headingDeg)) {
            val x = cx + (off * half).toFloat()
            drawLine(p.text, Offset(x, size.height - 7.dp.toPx()), Offset(x, size.height - 2.dp.toPx()), 1.5.dp.toPx())
            if (abs(x - cx) > boxW / 2 + 12.dp.toPx()) text(deg.toString(), x, size.height - 10.dp.toPx(), p.secondary, label)
        }
        for ((_, off) in Cockpit.headingMarks(headingDeg, stepDeg = 5)) {
            val x = cx + (off * half).toFloat()
            drawLine(p.text.copy(alpha = 0.6f), Offset(x, size.height - 4.dp.toPx()), Offset(x, size.height - 2.dp.toPx()), 1.dp.toPx())
        }
        drawRoundRect(p.accent, Offset(cx - boxW / 2, 2.dp.toPx()), Size(boxW, size.height - 4.dp.toPx()), CornerRadius(6.dp.toPx()))
        text(Cockpit.headingText(headingDeg), cx, size.height / 2 + 5.dp.toPx(), p.onBright, 14.sp.toPx())
    }
}

/** A speed or height tape (component 42, 62 x 144 in the pack): marks around the value, the value boxed, the unit at the foot. */
@Composable
private fun VerticalTape(value: Double, halfSpan: Double, step: Double, shown: String, unit: String, modifier: Modifier) {
    val p = LocalPalette.current
    val plate = p.base.copy(alpha = 0.72f)
    Canvas(modifier) {
        drawRoundRect(plate, cornerRadius = CornerRadius(8.dp.toPx()))
        val foot = 14.dp.toPx()
        val cy = (size.height - foot) / 2
        val half = cy - 8.dp.toPx()
        val boxH = 26.dp.toPx()
        val label = 11.sp.toPx()
        clipRect(bottom = size.height - foot) {
            for ((v, off) in Cockpit.tapeMarks(value, halfSpan, step)) {
                val y = cy - (off * half).toFloat()
                drawLine(p.text, Offset(size.width - 9.dp.toPx(), y), Offset(size.width - 3.dp.toPx(), y), 1.5.dp.toPx())
                if (abs(y - cy) > boxH / 2 + 5.dp.toPx()) text(String.format(java.util.Locale.US, "%.0f", v), size.width / 2 - 3.dp.toPx(), y + label / 3, p.secondary, label)
            }
        }
        drawRoundRect(p.text, Offset(2.dp.toPx(), cy - boxH / 2), Size(size.width - 4.dp.toPx(), boxH), CornerRadius(6.dp.toPx()))
        text(shown, size.width / 2, cy + 5.dp.toPx(), p.base, 14.sp.toPx())
        text(unit, size.width / 2, size.height - 3.dp.toPx(), p.accent, 10.sp.toPx())
    }
}

/**
 * The attitude: the horizon rolled round the middle and moved by pitch against the fixed aircraft symbol, with pitch marks every
 * 5 degrees. With no attitude from the drone there is no horizon and no aircraft symbol, only a note, so a missing reading
 * can never look like level flight.
 */
@Composable
private fun AttitudeArea(r: CockpitReadings, modifier: Modifier) {
    val p = LocalPalette.current
    val pitch = r.pitchDeg; val roll = r.rollDeg
    if (pitch == null || roll == null) {
        Box(modifier.testTag("cockpit-no-attitude"), contentAlignment = Alignment.Center) {
            CockpitChip("No attitude", p.caution, size = 11.sp, lines = 2)
        }
        return
    }
    val halo = Color.Black.copy(alpha = 0.55f)
    Canvas(modifier.testTag("cockpit-attitude")) {
        val c = Offset(size.width / 2, size.height / 2)
        val pxPerDeg = (size.height / 2 / Cockpit.PITCH_HALF_SPAN_DEG).toFloat()
        val line = 1.6.dp.toPx(); val haloW = line + 2.dp.toPx()
        fun seg(a: Offset, b: Offset, colour: Color, w: Float) { drawLine(halo, a, b, w + 2.dp.toPx(), StrokeCap.Round); drawLine(colour, a, b, w, StrokeCap.Round) }
        clipRect {
            rotate(-roll.toFloat(), c) {
                translate(0f, pitch.toFloat() * pxPerDeg) {
                    // the horizon, long enough to cross the area at any roll, with a gap round the aircraft symbol
                    val far = size.width * 1.5f; val gap = 24.dp.toPx()
                    seg(Offset(c.x - far, c.y), Offset(c.x - gap, c.y), p.text, line)
                    seg(Offset(c.x + gap, c.y), Offset(c.x + far, c.y), p.text, line)
                    for (k in Cockpit.pitchMarks(pitch)) {
                        val y = c.y - k * pxPerDeg
                        val major = k % 10 == 0
                        val outer = (if (major) 0.30f else 0.20f) * size.width; val inner = 0.08f * size.width
                        seg(Offset(c.x - outer, y), Offset(c.x - inner, y), p.text, if (major) line else line * 0.8f)
                        seg(Offset(c.x + inner, y), Offset(c.x + outer, y), p.text, if (major) line else line * 0.8f)
                    }
                }
            }
        }
        // the aircraft symbol stays put: wings and a centre mark
        val wing = min(size.width * 0.16f, 30.dp.toPx())
        seg(Offset(c.x - wing - 8.dp.toPx(), c.y), Offset(c.x - 8.dp.toPx(), c.y), p.caution, haloW)
        seg(Offset(c.x + 8.dp.toPx(), c.y), Offset(c.x + wing + 8.dp.toPx(), c.y), p.caution, haloW)
        drawCircle(halo, 4.dp.toPx(), c); drawCircle(p.caution, 2.5.dp.toPx(), c)
    }
}

/**
 * The proximity ring (component 40): the drone's own frame, nose up, with bands at 10, 26 and 79 ft on a square-root scale.
 * A sensor with a fresh reading shows what it sees at each bearing in red, amber or green (a sensor that freshly sees nothing
 * is lightly filled); a sensor with no recent reading, and every direction no sensor covers, is hatched as unknown. A drone
 * with no horizontal sensors shows "No sensing · Unsupported" and no bands.
 */
@Composable
private fun ProximityRing(v: ProximityView, size: Dp) {
    val p = LocalPalette.current
    Column(Modifier.width(size).testTag("cockpit-proximity"), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!v.showBands) {
            Box(Modifier.size(size).clip(CircleShape).background(p.base.copy(alpha = 0.82f)).border(1.5.dp, p.border, CircleShape)
                .testTag("cockpit-proximity-unsupported"), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(FlightIcons.Blind, null, Modifier.size(22.dp), tint = p.caution)
                    Text(v.headline, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(v.detail, color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            return@Column
        }
        val green = Color(0xFF84F4A6)
        val colourOf = { c: Closeness? -> when (c) { Closeness.CLOSE -> p.criticalText; Closeness.NEAR -> p.caution; Closeness.CLEAR -> green; null -> p.secondary } }
        val nearest = v.sectors.filter { it.nearestM != null }.minByOrNull { it.nearestM!! }
        Canvas(Modifier.size(size)) {
            val c = Offset(this.size.width / 2, this.size.height / 2)
            val outer = this.size.minDimension / 2
            val ringR = outer - 6.dp.toPx()
            fun rOf(m: Double) = (ringR * sqrt((m / Proximity.RING_M).coerceIn(0.0, 1.0))).toFloat()
            drawCircle(p.base.copy(alpha = 0.82f), outer, c)
            drawCircle(p.border, outer, c, style = Stroke(1.5.dp.toPx()))
            for (m in Proximity.BANDS_M) drawCircle(p.divider, rOf(m), c, style = Stroke(1.dp.toPx()))
            // unknown: every direction, then the sensors' views drawn over it
            val hatch = Stroke(4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
            drawCircle(p.secondary.copy(alpha = 0.35f), ringR, c, style = hatch)
            val tl = Offset(c.x - ringR, c.y - ringR); val box = Size(ringR * 2, ringR * 2)
            for (s in v.sectors) {
                // canvas angles start at 3 o'clock; bearings start at the nose (12 o'clock)
                val start = (s.sensor.bearingDeg - s.sensor.hFovDeg / 2 - 90).toFloat(); val sweep = s.sensor.hFovDeg.toFloat()
                if (s.state == SensorState.FRESH) {
                    drawArc(p.base, start, sweep, false, tl, box, style = Stroke(5.dp.toPx()))
                    drawArc(p.accent.copy(alpha = 0.16f), start, sweep, true, tl, box)
                    for ((b, m) in s.hits) {
                        val rr = rOf(m); val step = 2.5f
                        drawArc(colourOf(Obstacles.closeness(m)), (b - 90 - step / 2).toFloat(), step, false,
                            Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = Stroke(4.dp.toPx()))
                    }
                } else {
                    drawArc(p.secondary.copy(alpha = 0.6f), start, sweep, true, tl, box,
                        style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))))
                }
            }
            // the aircraft, nose up
            val a = 9.dp.toPx()
            val nose = Offset(c.x, c.y - a); val l = Offset(c.x - a * 0.7f, c.y + a * 0.8f); val rgt = Offset(c.x + a * 0.7f, c.y + a * 0.8f)
            drawLine(p.accent, nose, l, 2.dp.toPx(), StrokeCap.Round); drawLine(p.accent, nose, rgt, 2.dp.toPx(), StrokeCap.Round)
            drawLine(p.accent, l, c.copy(y = c.y + a * 0.35f), 2.dp.toPx(), StrokeCap.Round); drawLine(p.accent, rgt, c.copy(y = c.y + a * 0.35f), 2.dp.toPx(), StrokeCap.Round)
            // the nearest reading, or the state, across the top of the ring
            val top = c.y - ringR * 0.48f
            text(v.headline, c.x, top, if (nearest != null) colourOf(nearest.closeness) else p.text, 11.sp.toPx())
            text(Obstacles.fmt(Proximity.RING_M), c.x, c.y + ringR - 3.dp.toPx(), p.secondary, 9.sp.toPx())
        }
        Text(v.detail, color = if (v.state == ProximityState.ACTIVE) p.caution else p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = size + 40.dp))
    }
}

/** The proximity state on one line, for when there is no room for the ring. */
@Composable
private fun ProximityChip(v: ProximityView, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val colour = when (v.state) { ProximityState.UNSUPPORTED, ProximityState.NO_DATA, ProximityState.STALE -> p.caution; else -> p.text }
    CockpitChip("${v.headline} · ${v.detail}", colour, modifier.testTag(if (v.showBands) "cockpit-proximity" else "cockpit-proximity-unsupported"), size = 11.sp, lines = 2)
}

