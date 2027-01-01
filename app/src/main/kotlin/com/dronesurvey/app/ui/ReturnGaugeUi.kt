package com.dronesurvey.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dronesurvey.core.HudGauge
import com.dronesurvey.core.ReturnGauge
import com.dronesurvey.core.ReturnState

/**
 * The flagship return strip (Astra pack 13, r1 section 2 and frames 01, 05, 06), in the home battery gauge's place when the
 * Flight instruments are on: 0 to 100 % battery left to right, amber up to the start-return threshold (battery needed to get
 * home plus the spare), green for the spare above it, a white mark at the current charge. RETURN NOW in red at or under the
 * threshold. With no estimate it stays on screen as an empty dashed track with the reason ("No home point", "Flight data
 * stale"). It draws [ReturnGauge], which only repeats HomeBatteryGauge's figures: it sends nothing and starts no return.
 */
@Composable
fun ReturnStripCard(g: ReturnGauge) {
    val p = LocalPalette.current
    val headColor = when (g.state) {
        ReturnState.RETURN_NOW -> p.rec
        ReturnState.TIGHT, ReturnState.UNKNOWN -> p.caution
        ReturnState.OK -> p.goingHome
    }
    val title = "HOME · " + g.sourceText.uppercase() + (g.minutes?.takeIf { g.state != ReturnState.UNKNOWN }?.let { " · %.0f MIN".format(java.util.Locale.US, maxOf(1.0, it)) } ?: "")
    Column(Modifier.width(FlightGaugesUi.W).height(FlightGaugesUi.H).clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.9f))
        .border(if (g.state == ReturnState.RETURN_NOW) 2.dp else p.controlBorder, if (g.state == ReturnState.RETURN_NOW) p.rec else p.border, RoundedCornerShape(8.dp))
        .padding(horizontal = 7.dp, vertical = 2.dp)
        .testTag("hud-${HudGauge.HOME_BATTERY.name.lowercase()}").semantics(mergeDescendants = true) { contentDescription = g.said }, verticalArrangement = Arrangement.Center) {
        FitText(title, p.secondary, 10f)
        ReturnStrip(g, Modifier.fillMaxWidth().padding(vertical = 1.dp).height(6.dp).testTag("return-strip-" + g.state.name.lowercase()))
        FitText(g.headline, headColor, 12f)
    }
}

/** The strip itself. Unknown: an empty dashed track, never a guessed fill. */
@Composable
fun ReturnStrip(g: ReturnGauge, modifier: Modifier) {
    val p = LocalPalette.current
    Canvas(modifier) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(p.raised, cornerRadius = r)
        val charge = g.chargeAt
        val threshold = g.thresholdAt
        if (g.state == ReturnState.UNKNOWN || charge == null || threshold == null) {
            drawRoundRect(p.caution, cornerRadius = r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
            return@Canvas
        }
        val w = size.width
        // amber to the start-return threshold, red instead once the charge is at or under it
        val amberEnd = w * threshold
        drawRoundRect(if (g.state == ReturnState.RETURN_NOW) p.rec else p.caution, size = Size(amberEnd, size.height), cornerRadius = r)
        // green: the spare between the threshold and the charge
        if (charge > threshold) drawRect(p.goingHome, topLeft = Offset(amberEnd, 0f), size = Size(w * (charge - threshold), size.height))
        val x = w * charge
        drawLine(p.text, Offset(x, -3f), Offset(x, size.height + 3f), 3.dp.toPx())
    }
}
