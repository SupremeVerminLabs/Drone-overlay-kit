package com.dronesurvey.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.core.AboveGround
import com.dronesurvey.core.AboveGroundGauge
import com.dronesurvey.core.FootprintShape
import com.dronesurvey.core.GaugeLevel
import com.dronesurvey.core.HomeBattery
import com.dronesurvey.core.HudGauge
import com.dronesurvey.core.Overlap
import com.dronesurvey.core.TapFix
import com.dronesurvey.core.TapGround
import com.dronesurvey.core.OverlapGauge
import com.dronesurvey.core.Units
import com.dronesurvey.core.WindAloft
import com.dronesurvey.core.WindGaugeReading
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * What each gauge has to show right now; null where it has nothing (on the ground, no reading, not taking photos).
 * [ret]: the flagship return strip (ReturnGaugeUi.kt), set only while the Flight instruments are on; it takes the home
 * battery card's place and stays, empty and labelled, when there is no estimate in the air.
 */
data class GaugeValues(
    val home: HomeBattery? = null, val ground: AboveGround? = null, val footprint: FootprintShape? = null,
    val wind: WindGaugeReading? = null, val overlap: Overlap? = null, val range: TapFix? = null,
    val ret: com.dronesurvey.core.ReturnGauge? = null,
) {
    fun has(g: HudGauge): Boolean = when (g) {
        HudGauge.HOME_BATTERY -> home != null || ret != null
        HudGauge.ABOVE_GROUND -> ground != null
        HudGauge.FOOTPRINT -> footprint != null
        HudGauge.WIND -> wind != null
        HudGauge.OVERLAP -> overlap != null
        HudGauge.RANGE -> range != null
    }
}

object FlightGaugesUi {
    val W = 168.dp
    val H = 46.dp
    val GAP = 4.dp
    /** The font scale the cards stop growing at (title + value + bar fill the 46 dp card there). */
    const val FONT_MAX = 1.2f
    /** The left column (beside the flight buttons) and the right one (under the demo label and histogram). */
    val LEFT = listOf(HudGauge.HOME_BATTERY, HudGauge.ABOVE_GROUND)
    val RIGHT = listOf(HudGauge.WIND, HudGauge.FOOTPRINT, HudGauge.OVERLAP, HudGauge.RANGE)

    /** How many cards fit in [room]. */
    fun fit(room: Dp): Int = if (room < H) 0 else ((room - H) / (H + GAP)).toInt() + 1
}

/**
 * Which gauges go in each column: the ones turned on that have something to show, as many as fit. Right-side cards that don't
 * fit on the right (the voice note button can take its lower half) move to the bottom of the left column when it has room.
 */
fun splitGauges(off: Set<String>, v: GaugeValues, leftRoom: Dp, rightRoom: Dp): Pair<List<HudGauge>, List<HudGauge>> {
    fun on(l: List<HudGauge>) = l.filter { it.name !in off && v.has(it) }
    val right = on(FlightGaugesUi.RIGHT)
    val rightFit = right.take(FlightGaugesUi.fit(rightRoom))
    return (on(FlightGaugesUi.LEFT) + right.drop(rightFit.size)).take(FlightGaugesUi.fit(leftRoom)) to rightFit
}

/**
 * One column of gauges, top to bottom. [rank] 0 is the left column, 1 the right: when the open view would be more than half
 * covered (ViewCoverUi.kt) the right column's cards give way first, then the left column's, bottom card first.
 */
@Composable
fun GaugeColumn(shown: List<HudGauge>, v: GaugeValues, modifier: Modifier = Modifier, rank: Int = 0) {
    if (shown.isEmpty()) return
    // fixed-size cards over the video: text stops growing a little below the flight controls' cap, so a card's title, value
    // and bar all fit its 46 dp at a large font (at 1.3x the battery and overlap bars were pushed out of the card)
    ChromeFont(FlightGaugesUi.FONT_MAX) { Column(modifier, verticalArrangement = Arrangement.spacedBy(FlightGaugesUi.GAP)) {
        shown.forEachIndexed { i, g -> CoverOptional(10 + rank * 10 + i) {
            when (g) {
                HudGauge.HOME_BATTERY -> v.ret?.let { ReturnStripCard(it) } ?: HomeCard(v.home!!)
                HudGauge.ABOVE_GROUND -> GroundCard(v.ground!!)
                HudGauge.FOOTPRINT -> FootprintCard(v.footprint!!)
                HudGauge.WIND -> WindCard(v.wind!!)
                HudGauge.OVERLAP -> OverlapCard(v.overlap!!)
                HudGauge.RANGE -> RangeCard(v.range!!)
            }
        } }
    } }
}

@Composable
private fun levelColor(l: GaugeLevel): Color {
    val p = LocalPalette.current
    return when (l) { GaugeLevel.OK -> p.goingHome; GaugeLevel.CAUTION -> p.caution; GaugeLevel.DANGER -> p.rec }
}

/** A card: [title] small on top, [value] below; [said] is the whole reading for screen readers. */
@Composable
private fun Card(g: HudGauge, title: String, value: String, valueColor: Color, said: String,
                 picture: (@Composable () -> Unit)? = null, under: (@Composable () -> Unit)? = null) {
    val p = LocalPalette.current
    Row(Modifier.width(FlightGaugesUi.W).height(FlightGaugesUi.H).clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.9f))
        .border(p.controlBorder, p.border, RoundedCornerShape(8.dp)).padding(horizontal = 7.dp, vertical = 2.dp)
        .testTag("hud-${g.name.lowercase()}").semantics(mergeDescendants = true) { contentDescription = said },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (picture != null) Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) { picture() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            // shrink to fit rather than cut a word or unit off ("FLAT", "ft") at large font
            FitText(title, p.secondary, 10f)
            FitText(value, valueColor, 13f)
            under?.invoke()
        }
    }
}

/** A thin bar filled to [fill] (0-1) with a tick at [mark]. */
@Composable
private fun Bar(fill: Float, color: Color, mark: Float?) {
    val p = LocalPalette.current
    Canvas(Modifier.fillMaxWidth().padding(top = 2.dp).height(4.dp)) {
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(p.raised, cornerRadius = r)
        drawRoundRect(color, size = size.copy(width = size.width * fill.coerceIn(0f, 1f)), cornerRadius = r)
        mark?.let { val x = size.width * it.coerceIn(0f, 1f); drawLine(p.text, Offset(x, -2f), Offset(x, size.height + 2f), 2.dp.toPx()) }
    }
}

@Composable
private fun HomeCard(h: HomeBattery) {
    val c = levelColor(h.level)
    val src = if (h.fromDji) "DJI" else "EST"
    val verdict = when (h.level) { GaugeLevel.DANGER -> "SHORT"; GaugeLevel.CAUTION -> "TIGHT"; GaugeLevel.OK -> src }
    val min = h.minutes?.let { " · %.0f min".format(java.util.Locale.US, max(1.0, it)) } ?: ""
    Card(HudGauge.HOME_BATTERY, "HOME BATTERY · $verdict", "Need ${h.neededPct}%$min", c,
        "Battery to get home, ${if (h.fromDji) "DJI's figure" else "estimate"}: needs ${h.neededPct} percent plus ${h.sparePct} spare, battery ${h.batteryPct} percent, ${verdict.lowercase()}") {
        Bar(h.batteryPct / 100f, c, (h.neededPct + h.sparePct) / 100f)
    }
}

@Composable
private fun GroundCard(a: AboveGround) {
    val p = LocalPalette.current
    val c = if (a.over400) p.caution else p.text
    val ft = "≈" + Units.ft(a.meters) + if (a.over400) " >400" else ""
    // without lidar ground heights it is only height over the take-off ground
    val title = if (a.terrainKnown) "ABOVE GROUND" else "ABOVE TAKE-OFF"
    Card(HudGauge.ABOVE_GROUND, title, ft, c, "${title.lowercase()} about ${Units.ft(a.meters)}", picture = {
        Canvas(Modifier.size(14.dp, 34.dp)) {
            val x = size.width / 2
            drawLine(p.border, Offset(x, 0f), Offset(x, size.height), 3.dp.toPx(), StrokeCap.Round)
            val y400 = size.height * (1 - (AboveGroundGauge.LIMIT_M / AboveGroundGauge.SCALE_M).toFloat())
            drawLine(p.caution, Offset(0f, y400), Offset(size.width, y400), 2.dp.toPx())
            val y = size.height * (1 - (a.meters / AboveGroundGauge.SCALE_M).coerceIn(0.0, 1.0).toFloat())
            drawCircle(if (a.over400) p.caution else p.area, 4.dp.toPx(), Offset(x, y))
        }
    })
}

@Composable
private fun FootprintCard(f: FootprintShape) {
    val p = LocalPalette.current
    val size = if (f.clipped) "to the horizon" else "≈" + Units.ft(f.widthM).removeSuffix(" ft") + " × " + Units.ft(f.depthM)
    Card(HudGauge.FOOTPRINT, "FOOTPRINT · FLAT", size, p.text, "Camera footprint about ${Units.ft(f.widthM)} across by ${Units.ft(f.depthM)} ahead", picture = {
        Canvas(Modifier.size(34.dp)) {
            val c = Offset(this.size.width / 2, this.size.height / 2)
            val reach = f.shape.maxOf { max(kotlin.math.abs(it.first), kotlin.math.abs(it.second)) }.coerceAtLeast(5.0)
            val k = (min(this.size.width, this.size.height) / 2 * 0.92f) / reach.toFloat()
            val path = Path().apply {
                f.shape.forEachIndexed { i, (x, y) -> val o = Offset(c.x + x.toFloat() * k, c.y - y.toFloat() * k); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }
                close()
            }
            drawPath(path, p.area.copy(alpha = 0.35f))
            drawPath(path, p.area, style = Stroke(1.5.dp.toPx()))
            drawCircle(p.text, 2.5.dp.toPx(), c)
            drawLine(p.text, c, Offset(c.x, c.y - 7.dp.toPx()), 1.5.dp.toPx())
        }
    })
}

@Composable
private fun WindCard(w: WindGaugeReading) {
    val p = LocalPalette.current
    val c = if (w.stale) p.secondary else levelColor(w.level)
    val age = if (w.stale) " · ${w.ageMs / 60_000} min ago" else ""
    val over = if (w.level == GaugeLevel.DANGER) " · over limit" else ""
    val speed = if (w.speedMs < WindAloft.CALM_MS) "calm" else Units.mph(w.speedMs) + " from " + WindAloft.compass(w.fromDeg)
    val title = when { w.level == GaugeLevel.DANGER -> "WIND · OVER LIMIT"; w.stale -> "WIND · ${w.ageMs / 60_000} MIN AGO"; else -> "WIND · EST" }
    Card(HudGauge.WIND, title, speed, c,
        "Wind from the drone's lean, rough: $speed$over$age; the arrow points downwind${if (w.noseUp) ", nose up" else ", north up"}", picture = {
            Canvas(Modifier.size(34.dp)) {
                val ctr = Offset(size.width / 2, size.height / 2)
                drawCircle(p.border, size.minDimension / 2 - 1.dp.toPx(), ctr, style = Stroke(1.dp.toPx()))
                val a = Math.toRadians(w.arrowDeg).toFloat(); val dx = sin(a); val dy = -cos(a)
                val len = size.minDimension * 0.36f
                val tip = Offset(ctr.x + dx * len, ctr.y + dy * len)
                drawLine(c, Offset(ctr.x - dx * len, ctr.y - dy * len), tip, 3.dp.toPx(), StrokeCap.Round)
                val sx = -dy; val sy = dx; val head = 6.dp.toPx()
                drawPath(Path().apply {
                    moveTo(tip.x + dx * head * 0.6f, tip.y + dy * head * 0.6f)
                    lineTo(tip.x - dx * head * 0.6f + sx * head * 0.7f, tip.y - dy * head * 0.6f + sy * head * 0.7f)
                    lineTo(tip.x - dx * head * 0.6f - sx * head * 0.7f, tip.y - dy * head * 0.6f - sy * head * 0.7f); close()
                }, c)
                // a small tick at the top says what "up" is: the nose (or north without a heading)
                drawLine(p.text, Offset(ctr.x, 1.dp.toPx()), Offset(ctr.x, 5.dp.toPx()), 2.dp.toPx())
            }
        })
}

@Composable
private fun OverlapCard(o: Overlap) {
    val c = levelColor(o.level)
    val how = if (o.measured) "LAST 2 PHOTOS" else "AT THIS SPEED"
    val low = if (o.level == GaugeLevel.OK) "" else ", low"
    Card(HudGauge.OVERLAP, "OVERLAP · $how", "%.0f%% · aim %.0f%%".format(java.util.Locale.US, o.percent, OverlapGauge.TARGET_PCT), c,
        "Front photo overlap about ${o.percent.toInt()} percent, aim ${OverlapGauge.TARGET_PCT.toInt()}$low, photos ${Units.ft(o.spacingM)} apart") {
        Bar((o.percent / 100).toFloat(), c, (OverlapGauge.TARGET_PCT / 100).toFloat())
    }
}

/** The rangefinder card (Matrice-style RNG): straight-line distance to where the middle of the picture lands and that ground's height. */
@Composable
private fun RangeCard(f: TapFix) {
    val p = LocalPalette.current
    val src = if (f.ground == TapGround.LIDAR) "USGS" else "FLAT"
    val asl = f.spotMslM?.let { " · " + Units.ft(it) + " ASL" } ?: ""
    // no reticle picture (the centre cross on the video is the reticle): its width let the title and the value keep the
    // other cards' text size instead of shrinking ("RANGE · USGS ±30 ft", "470 ft · 759 ft ASL")
    Card(HudGauge.RANGE, "RANGE · $src ±" + Units.ft(f.likelyErrorM), Units.distance(f.slantRangeM) + asl, p.text,
        "Range to the middle of the picture about ${Units.distance(f.slantRangeM)}, ${Units.distance(f.groundRangeM)} across the ground" +
            (f.spotMslM?.let { ", ground there ${Units.ft(it)} above sea level" } ?: "") +
            ", likely within ${Units.ft(f.likelyErrorM)}" + if (f.ground == TapGround.FLAT) ", assumes level ground" else ", from USGS ground heights")
}
