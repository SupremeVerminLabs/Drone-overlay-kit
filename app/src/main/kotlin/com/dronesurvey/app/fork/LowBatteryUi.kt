package com.dronesurvey.app.fork

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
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
import com.dronesurvey.app.ui.mission.MKind
import com.dronesurvey.core.LowBattery
import com.dronesurvey.core.LowBatteryAlert

/**
 * The drone's own low-battery return home, at the top of the centre (never over Return home, Stop, Land or the battery):
 * the countdown while it runs, then "returning home" with Cancel return home, which is the flight column's Stop return home.
 */
@Composable
fun LowBatteryBanner(modifier: Modifier, a: LowBatteryAlert, onCancelReturn: () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.97f)).border(2.dp, p.caution, RoundedCornerShape(8.dp))
        .padding(horizontal = 12.dp, vertical = 6.dp).testTag("low-battery"), verticalAlignment = Alignment.CenterVertically) {
        Icon(DsIcons.Battery, null, Modifier.size(24.dp), tint = p.caution)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(a.title, color = p.caution, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.testTag("low-battery-title"))
            val detail = listOf(a.detail, if (a.canCancel) "" else LowBattery.CANCEL_NOTE).filter { it.isNotEmpty() }.joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        }
        if (a.canCancel) {
            Spacer(Modifier.width(8.dp))
            MButton("Cancel return home", Modifier.testTag("low-battery-cancel"), kind = MKind.WARN, onClick = onCancelReturn)
        }
    }
}
