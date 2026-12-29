package com.dronesurvey.app.fork

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.mission.MButton
import com.dronesurvey.app.ui.mission.MIcons
import com.dronesurvey.app.ui.mission.MKind
import com.dronesurvey.core.LowBattery
import com.dronesurvey.core.LowBatteryAlert
import com.dronesurvey.core.Pack08

/**
 * The drone's own low-battery return home, at the top of the centre (never over Return home, Stop, Land or the battery).
 * Pack 08 frame 46: a ring counting down the seconds the drone reports, the title and the spoken line; then "returning home"
 * with Cancel return home, which is the flight column's Stop return home. The app never cancels DJI's countdown itself, so no
 * cancel shows while it runs (LowBattery.CANCEL_NOTE says so instead).
 */
@Composable
fun LowBatteryBanner(modifier: Modifier, a: LowBatteryAlert, onHide: () -> Unit = {}, onCancelReturn: () -> Unit) {
    val p = LocalPalette.current
    // the ring's full turn is the longest countdown seen for this alert (the drone doesn't say how long it started at)
    val sec = a.seconds
    val longest = remember(a.kind) { intArrayOf(0) }
    if (sec != null && sec > longest[0]) longest[0] = sec
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.97f)).border(2.dp, p.caution, RoundedCornerShape(8.dp))
        .padding(horizontal = 12.dp, vertical = 8.dp).testTag("low-battery"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            val frac = if (a.kind == LowBatteryAlert.Kind.COUNTDOWN) Pack08.countdownFraction(sec, longest[0]) else 1f
            Canvas(Modifier.fillMaxSize().padding(3.dp)) {
                val w = 6.dp.toPx()
                drawArc(p.border, 0f, 360f, false, style = Stroke(w))
                drawArc(p.caution, -90f, 360f * frac, false, style = Stroke(w, cap = StrokeCap.Round))
            }
            if (a.kind == LowBatteryAlert.Kind.COUNTDOWN && sec != null)
                Text("$sec s", color = p.caution, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.testTag("low-battery-seconds"))
            else Icon(DsIcons.Battery, null, Modifier.size(26.dp), tint = p.caution)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.title, color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.testTag("low-battery-title"))
            val said = if (a.kind == LowBatteryAlert.Kind.COUNTDOWN) "Returning home" + (sec?.let { " in $it seconds." } ?: " soon.") else "Returning home."
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(MIcons.Sound, null, Modifier.size(16.dp), tint = p.accent); Spacer(Modifier.width(6.dp))
                Text("\u201C$said\u201D", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            val detail = listOf(a.detail, if (a.canCancel) "" else LowBattery.CANCEL_NOTE).filter { it.isNotEmpty() }.joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        }
        if (a.canCancel) {
            Spacer(Modifier.width(8.dp))
            MButton("Cancel return home", Modifier.testTag("low-battery-cancel"), kind = MKind.WARN, icon = DsIcons.Close, onClick = onCancelReturn)
        }
        // hides this panel only: the drone's own countdown and return home carry on, and Stop return home stays in the flight column
        Spacer(Modifier.width(8.dp))
        MButton("Hide", Modifier.testTag("low-battery-hide"), kind = MKind.OUTLINE, onClick = onHide)
    }
}
