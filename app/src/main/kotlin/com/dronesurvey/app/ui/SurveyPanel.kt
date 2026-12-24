package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.data.SurveyLog
import com.dronesurvey.core.SurveyRecord
import com.dronesurvey.core.Units
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How many captures the list shows; exports always hold every record. */
private const val SHOWN = 200

/**
 * Survey log: every photo and video taken from this app, newest first, with where the camera pointed, and buttons to share
 * the whole log as CSV, KML or GeoJSON. Times show in the phone's time zone here; the files hold UTC.
 */
@Composable
fun SurveyPanel(modifier: Modifier, records: List<SurveyRecord>, busy: Boolean, onExport: (SurveyLog.Format) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val time = DateTimeFormatter.ofPattern("MMM d HH:mm:ss", Locale.US).withZone(ZoneId.systemDefault())
    CenterPanel("Survey log", onClose, modifier.testTag("survey-panel"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in SurveyLog.Format.entries) {
                DsButton(if (busy) "…" else f.label, DsIcons.File, Modifier.weight(1f).testTag("survey-export-${f.ext}"), style = BtnStyle.ACCENT,
                    enabled = records.isNotEmpty() && !busy, width = null) { onExport(f) }
            }
        }
    }) {
        Text("Saved on this phone only. Photos and videos stay on the drone's card; this log says where each was taken and which way the camera pointed.",
            color = p.secondary, fontSize = 12.sp)
        Gap(8.dp)
        if (records.isEmpty()) Text("Nothing logged yet. Take a photo or start a video from this app and it shows here.", color = p.text, fontSize = 13.sp)
        for (r in records.take(SHOWN)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(r.kind.label, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(time.format(Instant.ofEpochMilli(r.epochMs)), color = p.secondary, fontSize = 12.sp)
                    if (r.demo) Text("DEMO", color = p.demo, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(r.droneFiles.joinToString(", ").ifEmpty { "no file name from the drone" }, color = if (r.droneFiles.isEmpty()) p.secondary else p.text,
                        fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
                }
                val heading = r.cameraHeadingDeg?.let { String.format(Locale.US, "%03.0f°", it) } ?: "?"
                val tilt = r.gimbalPitchDeg?.let { String.format(Locale.US, "%.0f°", it) } ?: "?"
                val height = r.heightAboveGroundM?.let { Units.ft(it) + " above ground" }
                    ?: r.heightAboveTakeoffM?.let { Units.ft(it) + " above take-off (ground unknown)" } ?: "height unknown"
                Text("Heading $heading · tilt $tilt · $height", color = p.text, fontSize = 12.sp)
                if (r.position == null) Text("No drone position", color = p.caution, fontSize = 11.sp)
            }
            Gap(6.dp)
        }
        if (records.size > SHOWN) Text("Showing the newest $SHOWN of ${records.size}. Exports hold all of them.", color = p.secondary, fontSize = 12.sp)
    }
}
