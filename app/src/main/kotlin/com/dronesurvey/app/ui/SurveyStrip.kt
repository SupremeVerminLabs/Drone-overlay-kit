package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.data.SurveyClipLog
import com.dronesurvey.core.SurveyGround
import com.dronesurvey.core.SurveyStripValues
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * The survey strip (pack 06 frames 16, 17, 19): read-only. Drone position and the ground height under it on the first row,
 * with a chevron that folds the rest away; heights and camera angles on the second; REC time and saved samples while a
 * clip is being logged. Values come only from this moment's live telemetry (core [SurveyStripValues]): no fix, no link or
 * stale data shows a dash or "unavailable", never 0, the phone's position or an old value. A tilt that is only the last
 * one asked for is marked with ≈. Hiding the strip doesn't change logging.
 */
@Composable
fun SurveyStrip(t: Telemetry, ageMs: () -> Long?, ground: SurveyGround, live: SurveyClipLog.Live?, saving: Boolean, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    var expanded by rememberSaveable { mutableStateOf(true) }
    // re-read twice a second, so values go to dashes when the telemetry stops coming (no new telemetry, no recomposition)
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { delay(500); tick++ } }
    // reading tick here is what makes this re-run every half second
    val v = SurveyStripValues.of(t, if (tick >= 0) ageMs() else null, ground)
    val shape = RoundedCornerShape(8.dp)
    Column(modifier.clip(shape).background(p.base.copy(alpha = 0.94f)).border(1.5.dp, p.border, shape).testTag("survey-strip")) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(DsIcons.Center, null, Modifier.size(18.dp), tint = p.accent)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Caption("Aircraft position")
                val pos = v.position
                com.dronesurvey.app.ui.CutText(
                    when { pos != null -> SurveyStripValues.latLon(pos); v.live -> "Position unavailable"; else -> "—" },
                    color = if (pos == null && v.live) p.caution else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("survey-strip-position"),
                )
            }
            Box(Modifier.width(1.dp).height(30.dp).background(p.border.copy(alpha = 0.7f)))
            Column(Modifier.width(112.dp).padding(start = 10.dp)) {
                Caption("Ground elev.")
                Text(v.groundBelowM?.let { "≈" + Units.ft(it) } ?: if (v.live && v.position != null) "Unknown" else "—",
                    color = if (v.groundBelowM != null) p.accent else p.secondary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Box(Modifier.size(48.dp).clickable { expanded = !expanded }.testTag("survey-strip-toggle")
                .semantics { contentDescription = if (expanded) "Fold the survey strip" else "Unfold the survey strip" }, contentAlignment = Alignment.Center) {
                Icon(DsIcons.Down, null, Modifier.size(20.dp).rotate(if (expanded) 180f else 0f), tint = p.text)
            }
        }
        if (expanded) {
            Box(Modifier.padding(horizontal = 8.dp).fillMaxWidth().height(1.dp).background(p.border.copy(alpha = 0.5f)))
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                StripCell("Takeoff", v.heightAboveTakeoffM?.let { (if (it >= 0) "+" else "") + Units.ft(it) } ?: "—")
                StripCell("AGL est.", v.heightAboveGroundM?.let { "≈" + Units.ft(it) } ?: if (v.live) "Unknown" else "—", warn = v.live && v.heightAboveGroundM == null)
                StripCell("Cam yaw", v.cameraHeadingDeg?.let { String.format(Locale.US, "%03.0f°", it) } ?: "—")
                StripCell("Cam pitch", v.gimbalPitchDeg?.let { (if (v.pitchApproximate) "≈ " else "") + String.format(Locale.US, "%.0f°", it) } ?: "—",
                    warn = v.pitchApproximate, tag = "survey-strip-pitch")
                StripCell("Cam roll", v.gimbalRollDeg?.let { String.format(Locale.US, "%.0f°", it) } ?: "—")
            }
        }
        // a clip being logged: REC time and samples already saved to the phone (independent numbers)
        if (t.connected && t.recording) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp).testTag("survey-strip-rec"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(p.rec))
                Text("REC " + Units.clock(t.recordingSec), color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(when {
                    !saving -> "Survey saving is off"
                    live == null -> "Waiting for live telemetry"
                    else -> "Logging · ${live.savedSamples} sample${if (live.savedSamples == 1) "" else "s"} saved" + if (live.partial) " · partial" else ""
                }, color = if (saving && live != null) p.accent else p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.testTag("survey-strip-samples"))
            }
        }
    }
}

@Composable
private fun RowScope.StripCell(label: String, value: String, warn: Boolean = false, tag: String? = null) {
    val p = LocalPalette.current
    Column(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 4.dp)) {
        Caption(label)
        com.dronesurvey.app.ui.CutText(value, color = if (warn) p.caution else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = if (tag != null) Modifier.testTag(tag) else Modifier)
    }
}
