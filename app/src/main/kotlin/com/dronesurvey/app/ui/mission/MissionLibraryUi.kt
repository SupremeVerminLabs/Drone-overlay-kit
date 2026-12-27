package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.LibraryEntry
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionLibraryIndex
import com.dronesurvey.core.MissionProgress
import com.dronesurvey.core.MissionResume
import com.dronesurvey.core.extrasSummary
import com.dronesurvey.core.partTimeS
import com.dronesurvey.core.partWords
import kotlin.math.roundToInt

/**
 * The review's and the Missions sheet's extras (Dronelink-style features): the mission library, saved progress, starting from
 * a spot or a battery part. Screen only: every action goes to MissionFeatures, which keeps the logic and every check.
 */
data class MissionExtrasUi(
    val progress: MissionProgress? = null,
    val library: List<LibraryEntry> = emptyList(),
    val onStartFrom: (Int) -> Unit = {},
    val onClearProgress: () -> Unit = {},
    val onSaveToLibrary: () -> Unit = {},
    val onOpenLibrary: (String) -> Unit = {},
    val onRename: (String, String) -> Unit = { _, _ -> },
    val onSetSaved: (String, Boolean) -> Unit = { _, _ -> },
    val onDelete: (String) -> Unit = {},
)

/** The mission library: recent missions kept automatically, saved ones until deleted. Open, rename, save or delete each. */
@Composable
fun MissionLibrarySheet(modifier: Modifier, entries: List<LibraryEntry>, x: MissionExtrasUi, message: String?, onBack: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    var renaming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    MSheet("Mission library", onClose, modifier.testTag("mission-panel"), icon = MIcons.Missions, tag = "${entries.size} ON THIS PHONE",
        footer = { MButton("Back", Modifier.fillMaxWidth().testTag("library-back"), icon = MIcons.Left, onClick = onBack) }) {
        if (message != null) { MNote(message, tone = MTone.CAUTION, modifier = Modifier.testTag("mission-message")); Gap(6.dp) }
        if (entries.isEmpty()) Text("Missions you open, receive from the planner or make in the field are kept here.", color = p.secondary, fontSize = 13.sp)
        Text("The newest ${MissionLibraryIndex.MAX_RECENT} are kept automatically; saved missions stay until you delete them. Kept in this app's own storage.",
            color = p.secondary, fontSize = 11.sp)
        Gap(6.dp)
        Column(Modifier.testTag("library-list"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (e in entries) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (e.saved) MColors.selected else p.raised)
                    .border(1.dp, if (e.saved) p.accent else p.border, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp).testTag("library-entry")) {
                    if (renaming == e.id) {
                        var name by remember(e.id) { mutableStateOf(e.name) }
                        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().testTag("library-name"), singleLine = true,
                            label = { Text("Name") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { x.onRename(e.id, name); renaming = null }))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MButton("Cancel", Modifier.weight(1f)) { renaming = null }
                            MButton("Save name", Modifier.weight(1f).testTag("library-name-save"), kind = MKind.PRIMARY) { x.onRename(e.id, name); renaming = null }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(e.name, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (e.saved) Text("SAVED", color = p.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(e.sourceWords, color = if (e.checked) p.accent else p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("library-source"))
                        Text(MissionLibraryIndex.details(e), color = p.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Gap(4.dp)
                        if (deleting == e.id) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Delete from this phone?", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            MButton("Keep", Modifier.weight(0.7f)) { deleting = null }
                            MButton("Delete", Modifier.weight(0.7f).testTag("library-delete-yes"), kind = MKind.WARN) { x.onDelete(e.id); deleting = null }
                        } else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MButton("Open", Modifier.weight(1f).testTag("library-open"), kind = MKind.PRIMARY) { x.onOpenLibrary(e.id) }
                            MIconButton(MIcons.Edit, "Rename", Modifier.testTag("library-rename")) { renaming = e.id; deleting = null }
                            MIconButton(MIcons.Save, if (e.saved) "Stop keeping" else "Save", Modifier.testTag("library-save")) { x.onSetSaved(e.id, !e.saved) }
                            MIconButton(MIcons.Delete, "Delete", Modifier.testTag("library-delete")) { deleting = e.id; renaming = null }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The review's run choices: saved progress (with Clear), battery parts (each with its own estimate and Start), and Start from
 * spot. Only where the route starts changes; every check and lock is the same as a fresh start.
 */
@Composable
fun RunChoices(m: Mission, x: MissionExtrasUi, canStart: Boolean) {
    val p = LocalPalette.current
    MissionResume.progressWords(x.progress)?.let { words ->
        MNote(words, "Saved after each spot. A resume still goes through the takeoff check, the safe start climb and every lock.",
            tone = MTone.OK, icon = MIcons.Check, modifier = Modifier.testTag("plan-progress"),
            trailing = { MButton("Clear", Modifier.testTag("progress-clear"), kind = MKind.OUTLINE, enabled = canStart, onClick = x.onClearProgress) })
        Gap(6.dp)
    }
    if (m.parts.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().testTag("plan-parts"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (part in m.parts) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.partWords(part), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.testTag("part-words"))
                    Text("Est. ${shortTime(m.partTimeS(part))}" + (part.estimate?.flightTimeS?.let { " · planner's ${shortTime(it)}" } ?: "") +
                        (part.estimate?.photos?.let { " · $it photos" } ?: ""), color = p.secondary, fontSize = 12.sp, maxLines = 1)
                }
                MButton("Start", Modifier.testTag("part-start-${part.index}"), enabled = canStart) { x.onStartFrom(part.from) }
            }
        }
        Gap(6.dp)
    }
    m.extrasSummary()?.let {
        Text("$it. Planning zones are drawn on the map for planning only; they aren't drone geofences.", color = p.secondary, fontSize = 12.sp,
            modifier = Modifier.testTag("plan-extras"))
        Gap(6.dp)
    }
    if (m.route.size > 1) {
        var open by remember(m) { mutableStateOf(false) }
        var spot by remember(m) { mutableIntStateOf(MissionResume.resumeFrom(x.progress) + 1) }
        if (!open) Row(Modifier.fillMaxWidth()) {
            MButton("Start from spot…", Modifier.weight(1f).testTag("start-from"), kind = MKind.OUTLINE, enabled = canStart) { open = true }
        } else Column(Modifier.fillMaxWidth().testTag("start-from-row")) {
            val n = m.route.size
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MIconButton(MIcons.Left, "One spot earlier", Modifier.testTag("start-from-minus")) { spot = (spot - 1).coerceIn(1, n) }
            Text("Spot $spot of $n", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.testTag("start-from-value"))
            MIconButton(MIcons.Right, "One spot later", Modifier.testTag("start-from-plus")) { spot = (spot + 1).coerceIn(1, n) }
            Spacer(Modifier.width(2.dp))
            MButton("Start here", Modifier.weight(1f).testTag("start-from-go"), kind = MKind.PRIMARY, enabled = canStart) { x.onStartFrom(spot.coerceIn(1, n) - 1); open = false }
            }
            Slider(value = spot.toFloat(), onValueChange = { spot = it.roundToInt().coerceIn(1, n) }, valueRange = 1f..n.toFloat(),
                modifier = Modifier.fillMaxWidth().testTag("start-from-slider"))
        }
    }
}
