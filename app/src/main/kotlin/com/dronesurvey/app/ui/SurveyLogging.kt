package com.dronesurvey.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.data.SurveyLog
import com.dronesurvey.core.SurveyClips
import com.dronesurvey.core.Warning
import com.dronesurvey.core.Severity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Survey logging (pack 06 frame 24): saving records and showing the strip are two separate switches, both kept on this
 * phone. Turning saving off stops new records and clip samples and deletes nothing. Nothing here talks to the drone.
 */
@Composable
fun SurveyLoggingPanel(modifier: Modifier, saving: Boolean, strip: Boolean, onSaving: (Boolean) -> Unit, onStrip: (Boolean) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    CenterPanel("Survey logging", onClose, modifier.testTag("survey-logging-panel")) {
        PanelRow(DsIcons.File, "Save survey records", "A record for each photo, one sample a second for each video",
            modifier = Modifier.testTag("survey-save-switch"), checked = saving) { onSaving(!saving) }
        Gap(6.dp)
        PanelRow(DsIcons.Center, "Show survey strip", "Position, heights and camera angles over the video",
            modifier = Modifier.testTag("survey-strip-switch"), checked = strip) { onStrip(!strip) }
        Gap(8.dp)
        Text("Location is stored on this phone only. Exporting is a separate step and leaves location out unless you include it.",
            color = p.secondary, fontSize = 12.sp)
        Text("Changing the display doesn't change logging. Turning saving off keeps everything already saved.",
            color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** The banner line while survey saving is paused by a storage error (frame 25). */
fun surveyStorageWarning(problem: SurveyLog.StorageProblem?): Warning? =
    problem?.let { Warning(SURVEY_STORAGE_WARNING, Severity.CAUTION, "Survey log can't save to this phone. Check camera recording separately.") }

const val SURVEY_STORAGE_WARNING = "survey-storage"

/**
 * Survey log interrupted (frame 25): when the last sample (or record) was saved, that the camera's own recording is
 * separate, and Retry logging, which only checks the phone's storage again. The gap stays in the clip.
 */
@Composable
fun SurveyStorageErrorPanel(modifier: Modifier, problem: SurveyLog.StorageProblem, cameraRecording: Boolean, busy: Boolean, onDismiss: () -> Unit, onRetry: () -> Unit) {
    val p = LocalPalette.current
    val time = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US).withZone(ZoneId.systemDefault())
    CenterPanel("Survey log interrupted", onDismiss, modifier.testTag("survey-storage-panel"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DsButton("Dismiss", null, Modifier.weight(1f), style = BtnStyle.QUIET, width = null, onClick = onDismiss)
            DsButton(if (busy) "Checking…" else "Retry logging", null, Modifier.weight(1f).testTag("survey-retry"), style = BtnStyle.ACCENT,
                enabled = !busy, width = null, onClick = onRetry)
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(DsIcons.Warn, null, Modifier.size(20.dp), tint = p.caution)
            val last = when {
                problem.lastSavedOffsetMs != null -> "Last saved sample / " + SurveyClips.clock(problem.lastSavedOffsetMs)
                problem.lastSavedMs != null -> "Last saved at " + time.format(Instant.ofEpochMilli(problem.lastSavedMs))
                else -> "Nothing saved since the app started"
            }
            Text(last, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("survey-last-saved"))
        }
        Gap(6.dp)
        Text(
            (if (cameraRecording) "The camera still reports REC; its recording is separate. " else "") +
                "Survey data after that is missing and stays marked as a gap. Retry logging only checks the phone's storage.",
            color = p.secondary, fontSize = 12.sp,
        )
        Text(problem.message, color = p.secondary, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
}
