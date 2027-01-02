package com.dronesurvey.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.core.Flight
import com.dronesurvey.core.PowerDraw
import com.dronesurvey.core.PowerSummary
import com.dronesurvey.core.Units
import java.util.Locale

private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
private fun f2(v: Double) = String.format(Locale.US, "%.2f", v)

/**
 * Menu > Aircraft > Battery power (opt-in, off by default): live watts from the battery's own voltage and current, a graph over
 * the flight, and energy per minute and per km. Read only: it never changes how the drone flies.
 */
@Composable
fun PowerPanel(modifier: Modifier, app: AppState, onClose: () -> Unit) {
    val p = LocalPalette.current
    val on = app.settings.settings.collectAsState().value.powerTab
    val t by app.telemetry.collectAsState()
    val live by app.liveFlight.collectAsState()
    val flights by app.flightLog.flights.collectAsState()
    CenterPanel("Battery power", onClose, modifier.testTag("power-panel"), footer = {
        if (on) DsButton("Turn off", null, Modifier.fillMaxWidth().testTag("power-off"), style = BtnStyle.QUIET, width = null) { app.settings.update { it.copy(powerTab = false) } }
        else DsButton("Turn on", null, Modifier.fillMaxWidth().testTag("power-on"), style = BtnStyle.ACCENT, width = null) { app.settings.update { it.copy(powerTab = true) } }
    }) {
        if (!on) {
            Text("Shows the watts the drone draws from its battery while you fly, a graph of the flight, and how much battery each minute and each mile takes.",
                color = p.text, fontSize = 13.sp)
            Gap(6.dp)
            Text(SOURCE_NOTE, color = p.secondary, fontSize = 12.sp)
            return@CenterPanel
        }
        // only a fresh link counts: when the drone's updates stop, the last figures stay in Telemetry and must not read as live
        val fresh = t.connected && t.stateFresh
        val w = PowerDraw.watts(t).takeIf { fresh }
        // a plain holder, not state: the 1 s clock below and new telemetry already redraw the panel
        val last = remember { arrayOfNulls<Pair<Long, Double>>(1) }
        if (w != null) last[0] = System.currentTimeMillis() to w
        val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); kotlinx.coroutines.delay(1_000) } }
        val seen = last[0]
        when {
            !fresh && seen != null -> {
                Text("-- W", color = p.secondary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text("No reading for ${Units.clock(((now - seen.first) / 1000).toInt().coerceAtLeast(0))}: ${if (t.connected) "the link to the drone dropped" else "the drone disconnected"}. " +
                    "Last reading ${seen.second.toInt()} W.", color = p.caution, fontSize = 13.sp, modifier = Modifier.testTag("power-stale"))
            }
            !t.connected -> Text("No drone connected.", color = p.secondary, fontSize = 13.sp)
            !fresh -> Text("Waiting for the drone's readings.", color = p.secondary, fontSize = 13.sp, modifier = Modifier.testTag("power-stale"))
            w == null -> Text("This drone isn't sending its battery current, so watts can't be shown." +
                (t.batteryVoltageMv?.let { " Pack voltage: ${f2(it / 1000.0)} V." } ?: ""), color = p.caution, fontSize = 13.sp, modifier = Modifier.testTag("power-no-current"))
            else -> {
                Text("${w.toInt()} W", color = p.accent, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("power-live"))
                Text("${f2(t.batteryVoltageMv!! / 1000.0)} V × ${f1(PowerDraw.amps(t)!!)} A" + (t.batteryCellsMv?.let { c -> " · cells ${c.joinToString(" / ") { f2(it / 1000.0) }} V" } ?: ""),
                    color = p.text, fontSize = 13.sp)
            }
        }
        Gap(8.dp)
        val f: Flight? = live ?: flights.firstOrNull { it.power.isNotEmpty() }
        if (f == null || f.power.isEmpty()) {
            Text(if (live != null) "The graph starts once the drone sends its current." else "No flight with power readings yet.", color = p.secondary, fontSize = 13.sp)
        } else {
            Text(if (f === live) "This flight" else "Last flight with power readings", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            PowerGraph(f)
            PowerSummary.of(f)?.let { s ->
                val lines = listOf(
                    "Energy used: ${f2(s.energyWh)} Wh over ${Units.clock(s.poweredSec)}",
                    "Average: ${s.avgW.toInt()} W · peak ${s.peakW.toInt()} W",
                    "Per minute: ${f2(s.whPerMin)} Wh",
                    "Per mile: " + (s.whPerKm?.let { "${f1(it * 1.609344)} Wh, ${f1(it)} Wh per km (${f.flownM?.let(Units::distance)} flown)" } ?: "after ${Units.ft(PowerSummary.MIN_KM_M)} of flying"),
                )
                for (l in lines) Text(l, color = p.text, fontSize = 13.sp, modifier = Modifier.testTag("power-stat"))
            }
        }
        Gap(6.dp)
        Text(SOURCE_NOTE, color = p.secondary, fontSize = 12.sp)
    }
}

private const val SOURCE_NOTE = "From the battery's own voltage and current, so it's the whole drone: motors, camera and radio together. " +
    "DJI's SDK sends nothing per motor, so motor power isn't shown. Kept in the flight log and its CSV."

@Composable
private fun PowerGraph(f: Flight) {
    val p = LocalPalette.current
    val pts = f.power
    val top = maxOf(10.0, (pts.maxOf { it.watts } * 1.15))
    val end = maxOf(1, pts.last().sec)
    Text("0 to ${top.toInt()} W across ${Units.clock(end)}", color = p.secondary, fontSize = 11.sp)
    Canvas(Modifier.fillMaxWidth().height(110.dp).testTag("power-graph")) {
        val first = pts.first().sec
        val span = maxOf(1, end - first).toFloat()
        fun at(i: Int) = Offset((pts[i].sec - first) / span * size.width, size.height * (1 - (pts[i].watts / top).toFloat()))
        for (k in 0..4) { val y = size.height * k / 4f; drawLine(p.border.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1f) }
        if (pts.size == 1) { drawCircle(p.accent, 4.dp.toPx(), at(0)); return@Canvas }
        val path = Path().apply { moveTo(at(0).x, at(0).y); for (i in 1 until pts.size) lineTo(at(i).x, at(i).y) }
        drawPath(path, p.accent, style = Stroke(2.dp.toPx()))
    }
}
