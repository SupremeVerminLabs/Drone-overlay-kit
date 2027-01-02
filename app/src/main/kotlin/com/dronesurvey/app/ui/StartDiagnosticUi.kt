package com.dronesurvey.app.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.mission.MButton
import com.dronesurvey.app.ui.mission.MIcons
import com.dronesurvey.app.ui.mission.MKind
import com.dronesurvey.app.ui.mission.MNote
import com.dronesurvey.app.ui.mission.MTone
import com.dronesurvey.core.StartDiagnostic
import com.dronesurvey.core.StartEntry
import com.dronesurvey.core.StartupState

/**
 * The persistent start diagnostic (docs/START_DIAGNOSTIC.md): what the last Start mission hold and attempt did, kept on the
 * card until the next one, never only a pop-up. It shows what core/MissionStartup.kt worked out; it decides nothing.
 */

/** Time of day in the phone's own format, with seconds. */
fun startClock(wallMs: Long): String = java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(wallMs))

/** The card's one-line summary of the last attempt, with Details. Nothing when there's been no hold or attempt yet. */
@Composable
fun StartDiagnosticNote(d: StartDiagnostic, modifier: Modifier = Modifier, onDetails: () -> Unit) {
    val s = d.status
    val bad = d.explanation != null
    val title = when {
        bad && d.request == "None yet" -> "The hold didn't start it"
        bad -> "It didn't start" + if (s?.state == StartupState.STOPPING || s?.state == StartupState.FAILED || s?.state == StartupState.PILOT_CONTROL) " or finish" else ""
        s != null -> "Last start: ${s.state.label}"
        else -> "Last start"
    }
    MNote(title, d.explanation ?: s?.detail, modifier.testTag("start-diag"), tone = if (bad) MTone.CAUTION else MTone.INFO,
        icon = if (bad) MIcons.Triangle else MIcons.Clock,
        trailing = { MButton("Details", Modifier.testTag("start-diag-details"), kind = MKind.OUTLINE, onClick = onDetails) })
}

/** The diagnostic page: the seven lines Vermin asked for, the explanation, then the time-stamped timeline and a redacted copy. */
@Composable
fun ColumnScope.StartDiagnosticPage(d: StartDiagnostic, entries: List<StartEntry>, exportText: () -> String) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    // whole rows as the sheet's own children, so a long timeline pages like any panel instead of hiding
    run {
        Text("What the last Start mission hold and attempt did.", color = p.secondary, fontSize = 12.sp, modifier = Modifier.testTag("start-diag-page"))
        d.explanation?.let { MNote(it, null, Modifier.testTag("start-diag-why"), tone = MTone.CAUTION, icon = MIcons.Triangle); Gap(6.dp) }
        DiagRow("Hold", d.hold, "diag-hold")
        DiagRow("Blocking", d.blocker ?: "Nothing", "diag-blocker")
        DiagRow("Start request", d.request, "diag-request")
        DiagRow("Countdown", d.countdown, "diag-countdown")
        DiagRow("Drone's answers", d.sdk, "diag-sdk")
        DiagRow("Control", d.authority, "diag-authority")
        DiagRow("Mission", d.execution, "diag-execution")
        Gap(8.dp)
        Caption("Timeline, on this phone only")
        Gap(4.dp)
        if (entries.isEmpty()) Text("Nothing yet.", color = p.secondary, fontSize = 12.sp)
        // newest first, the last 40: the copy below has every line
        entries.takeLast(40).asReversed().forEach { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                Text(startClock(e.wallMs), color = p.secondary, fontSize = 11.sp, modifier = Modifier.width(84.dp))
                Text(e.text, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).testTag("diag-line"))
            }
        }
        Gap(8.dp)
        MButton(if (copied) "Copied" else "Copy timeline (no places or times of day)", Modifier.fillMaxWidth().testTag("diag-copy"), kind = MKind.OUTLINE) {
            // the phone's own clipboard: nothing goes online, so it works in Local data mode too
            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Start timeline", exportText())); copied = cm != null
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String, tag: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = p.secondary, fontSize = 12.sp, modifier = Modifier.width(112.dp))
        Text(value, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).testTag(tag))
    }
}
