package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.FlightIcons
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.CoverMark
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionProgress
import com.dronesurvey.core.SwapWalk
import com.dronesurvey.core.partLabel

/**
 * Astra pack 13 r2b frame 12: the coverage review. One bar over the whole route: counted spots, gaps (spots not counted before
 * the furthest counted one) and spots still to fly, then each gap with a Start from spot action, the same one the review's
 * battery parts use. "Counted" is what the saved progress says: the camera confirmed a photo there, the drone passed it while
 * recording, or it held a spot that asks for no photo. The app doesn't open the photo files, so nothing here says verified.
 */
@Composable
fun CoverageSheet(
    modifier: Modifier, m: Mission, progress: MissionProgress?, canStart: Boolean,
    onStartFrom: (Int) -> Unit, onBack: () -> Unit, onClose: () -> Unit,
) {
    val p = LocalPalette.current
    val c = remember(m, progress) { SwapWalk.coverage(m.route.size, progress) }
    MSheet("Coverage review", onClose, modifier.testTag("coverage-panel"), icon = FlightIcons.Coverage, tag = m.name.uppercase(),
        footer = { MButton("Back to review", Modifier.fillMaxWidth().testTag("coverage-back"), onClick = onBack) }) {
        Text(c.headline, color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("coverage-headline"))
        Gap(6.dp)
        // one bar, each run as wide as its share of the route; a run of one spot still shows (minimum width)
        Row(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, p.border, RoundedCornerShape(6.dp)).testTag("coverage-bar")) {
            for ((i, run) in c.runs.withIndex()) {
                val (range, mark) = run
                Box(Modifier.weight(range.count().toFloat()).fillMaxHeight().background(markColor(mark, p.accent, p.caution, p.surface))
                    .then(if (mark == CoverMark.LEFT) Modifier.border(0.5.dp, p.border) else Modifier).testTag("coverage-run-$i"))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            Text("1", color = p.secondary, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text("${c.total}", color = p.secondary, fontSize = 11.sp)
        }
        Gap(6.dp)
        Row(Modifier.fillMaxWidth().testTag("coverage-legend"), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Legend(p.accent, "Counted")
            Legend(p.caution, "Gap · not counted")
            Legend(p.surface, "Still to fly", outline = p.text)
        }
        Gap(8.dp)
        if (c.gaps.isEmpty()) MNote(if (c.counted == 0) "Nothing counted yet" else "No gaps before the furthest counted spot", tone = MTone.INFO,
            modifier = Modifier.testTag("coverage-no-gaps"))
        else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((i, g) in c.gaps.withIndex()) Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(MColors.overrideTrack.copy(alpha = 0.55f))
                .border(1.dp, p.caution, RoundedCornerShape(8.dp)).padding(start = 12.dp, end = 6.dp).testTag("coverage-gap-$i"), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(SwapWalk.gapWords(g) + " · not counted", color = p.caution, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    m.partLabel(g.first)?.let { Text(it, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                }
                MButton("Start from spot ${g.first + 1}", Modifier.testTag("coverage-gap-start-$i"), kind = MKind.OUTLINE, icon = MIcons.Route,
                    enabled = canStart) { onStartFrom(g.first) }
            }
        }
        Gap(6.dp)
        Text("Counted: the camera confirmed a photo there, the drone passed it while recording, or held a spot that asks for no photo. " +
            "The app doesn't open the photo files, so check them on the card before you leave the site. Starting from a gap never marks anything done; " +
            "takeoff, the takeoff check and every leg's review and hold still apply.",
            color = p.secondary, fontSize = 11.sp, modifier = Modifier.testTag("coverage-note"))
    }
}

private fun markColor(m: CoverMark, counted: Color, gap: Color, left: Color): Color = when (m) {
    CoverMark.COUNTED -> counted; CoverMark.GAP -> gap; CoverMark.LEFT -> left
}

@Composable
private fun Legend(fill: Color, label: String, outline: Color? = null) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(fill).then(if (outline != null) Modifier.border(1.dp, outline, RoundedCornerShape(3.dp)) else Modifier))
        Spacer(Modifier.width(6.dp))
        Text(label, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
