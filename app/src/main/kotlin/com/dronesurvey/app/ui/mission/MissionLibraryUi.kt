package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.dronesurvey.core.MissionSource
import com.dronesurvey.core.Pack08
import com.dronesurvey.core.PartState
import com.dronesurvey.core.extrasSummary
import com.dronesurvey.core.partLabel
import com.dronesurvey.core.partTimeS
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
    /** Hands the open mission's progress record to Android Share, for the planner's Load phone record. */
    val onShareProgress: () -> Unit = {},
    val onSaveToLibrary: () -> Unit = {},
    val onOpenLibrary: (String) -> Unit = {},
    val onRename: (String, String) -> Unit = { _, _ -> },
    val onSetSaved: (String, Boolean) -> Unit = { _, _ -> },
    val onDelete: (String) -> Unit = {},
    /** Pack 08 frame 23: save the library copy's original file somewhere the pilot picks, or hand it to Android Share. */
    val onSaveFile: (String) -> Unit = {},
    val onShareFile: (String) -> Unit = {},
    /** The phone's own acceptance of an under-pass of a wire the pilot didn't measure (MissionFeatures.wiresAccepted). */
    val wiresAccepted: Boolean = false,
    val onAcceptWires: () -> Unit = {},
)

private fun sourceIcon(s: MissionSource): ImageVector = when (s) {
    MissionSource.PLANNER -> MIcons.Qr; MissionSource.FIELD -> MIcons.Poi; MissionSource.FILE -> MIcons.File; MissionSource.SAMPLE -> MIcons.Play
}

private sealed interface LibPage {
    data object List : LibPage
    data class Details(val id: String) : LibPage
    data class Rename(val id: String) : LibPage
    data class Delete(val id: String) : LibPage
    data class Share(val id: String) : LibPage
}

/**
 * Pack 08 frames 18-23: the mission library. Recent and Saved tabs, search, rows with the source, date, drone, spots and size;
 * a row opens its details (open the review, rename, share the file, keep or stop keeping, delete), each its own page. Kept in
 * the centre sheet so the status strip, battery and flight actions stay in sight. Ground only (the Missions sheet closes it in
 * flight). Opening a mission goes through the same reader and review as the original file.
 */
@Composable
fun MissionLibrarySheet(modifier: Modifier, entries: List<LibraryEntry>, x: MissionExtrasUi, message: String?, onBack: () -> Unit, onClose: () -> Unit,
                        onImport: () -> Unit = {}) {
    var page by remember { mutableStateOf<LibPage>(LibPage.List) }
    val sel = when (val pg = page) { is LibPage.Details -> pg.id; is LibPage.Rename -> pg.id; is LibPage.Delete -> pg.id; is LibPage.Share -> pg.id; LibPage.List -> null }
    val e = sel?.let { id -> entries.firstOrNull { it.id == id } }
    // an entry that went away (deleted, or dropped as an old recent) goes back to the list
    if (sel != null && e == null) { LibraryList(modifier, entries, message, onBack, onClose, onImport) { page = LibPage.Details(it) }; return }
    when (page) {
        is LibPage.Details -> LibraryDetails(modifier, e!!, x, message, onBack = { page = LibPage.List }, onClose = onClose,
            onRename = { page = LibPage.Rename(e.id) }, onDelete = { page = LibPage.Delete(e.id) }, onShare = { page = LibPage.Share(e.id) })
        is LibPage.Rename -> LibraryRename(modifier, e!!, onDone = { n -> if (n != null) x.onRename(e.id, n); page = LibPage.Details(e.id) }, onClose = onClose)
        is LibPage.Delete -> LibraryDelete(modifier, e!!, onKeep = { page = LibPage.Details(e.id) }, onDelete = { x.onDelete(e.id); page = LibPage.List }, onClose = onClose)
        is LibPage.Share -> LibraryShare(modifier, e!!, x, onBack = { page = LibPage.Details(e.id) }, onClose = onClose)
        LibPage.List -> LibraryList(modifier, entries, message, onBack, onClose, onImport) { page = LibPage.Details(it) }
    }
}

@Composable
private fun LibraryList(modifier: Modifier, entries: List<LibraryEntry>, message: String?, onBack: () -> Unit, onClose: () -> Unit, onImport: () -> Unit,
                        onOpen: (String) -> Unit) {
    val p = LocalPalette.current
    var savedTab by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val shown = Pack08.filter(entries, savedTab, if (searching) query else "")
    MSheet("Mission library", onClose, modifier.testTag("mission-panel"), icon = MIcons.Library, tag = "ON THIS PHONE",
        footer = { MButton("Missions", Modifier.fillMaxWidth().testTag("library-back"), icon = MIcons.Left, onClick = onBack) }) {
        if (message != null) { MNote(message, tone = MTone.CAUTION, modifier = Modifier.testTag("mission-message")); Gap(6.dp) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // Recent / Saved as one segmented control
            Row(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).border(1.dp, p.border, RoundedCornerShape(8.dp)).padding(3.dp)) {
                for ((label, saved) in listOf("Recent" to false, "Saved" to true)) {
                    val on = savedTab == saved
                    Box(Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(6.dp)).background(if (on) p.accent else p.surface)
                        .clickable { savedTab = saved }.testTag(if (saved) "library-tab-saved" else "library-tab-recent"), contentAlignment = Alignment.Center) {
                        Text(label, color = if (on) p.onLight else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            MIconButton(MIcons.Search, "Search", Modifier.testTag("library-search")) { searching = !searching; if (!searching) query = "" }
            MIconButton(MIcons.File, "Import file", Modifier.testTag("library-import"), onClick = onImport)
        }
        if (searching) {
            Gap(6.dp)
            OutlinedTextField(query, { query = it.take(60) }, Modifier.fillMaxWidth().testTag("library-query"), singleLine = true,
                label = { Text("Search by name") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
        }
        Gap(6.dp)
        if (shown.isEmpty()) Text(when {
            searching && query.isNotBlank() -> "No mission here matches \"${query.trim()}\"."
            savedTab -> "No saved missions yet. Open one and choose Save to library to keep it until you delete it."
            else -> "Missions you open, receive from the planner or make in the field are kept here."
        }, color = p.secondary, fontSize = 13.sp, modifier = Modifier.testTag("library-empty"))
        Column(Modifier.testTag("library-list"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (e in shown) LibraryRow(e) { onOpen(e.id) }
        }
        Gap(6.dp)
        Text("The newest ${MissionLibraryIndex.MAX_RECENT} are kept automatically; saved missions stay until you delete them. Kept in this app's own storage.",
            color = p.secondary, fontSize = 11.sp)
    }
}

/** Frame 18: one library row, the whole row a target: source icon, name, "Planner · Received Dec 26", drone, spots, size. */
@Composable
private fun LibraryRow(e: LibraryEntry, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(8.dp)).background(if (e.saved) p.selected else p.raised.copy(alpha = 0.7f))
        .border(1.dp, if (e.saved) p.accent else p.border, RoundedCornerShape(8.dp)).clickable(onClick = onClick)
        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp).testTag("library-entry"), verticalAlignment = Alignment.CenterVertically) {
        Icon(sourceIcon(e.source), null, Modifier.size(24.dp), tint = p.accent)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1.4f)) {
            com.dronesurvey.app.ui.CutText(e.name, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            com.dronesurvey.app.ui.CutText(Pack08.sourceLine(e) + if (e.checked) " · checked" else "", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("library-source"))
        }
        Column(Modifier.weight(1f)) {
            com.dronesurvey.app.ui.CutText(Pack08.droneWords(e.drone), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Pack08.spotsWords(e.spots), color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Text(Pack08.sizeWords(e.sizeBytes), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.width(62.dp))
        // saved missions carry the library mark (and say so to a screen reader)
        Box(Modifier.width(30.dp), contentAlignment = Alignment.Center) {
            if (e.saved) Icon(MIcons.Library, "Saved", Modifier.size(20.dp).testTag("library-saved-mark"), tint = p.accent)
        }
        Box(Modifier.height(36.dp).width(1.dp).background(p.divider))
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon(MIcons.Right, null, Modifier.size(20.dp), tint = p.text) }
    }
}

/** Frame 20: one mission's details and the local actions. Open goes to the normal review; nothing is sent to the drone. */
@Composable
private fun LibraryDetails(modifier: Modifier, e: LibraryEntry, x: MissionExtrasUi, message: String?, onBack: () -> Unit, onClose: () -> Unit,
                           onRename: () -> Unit, onDelete: () -> Unit, onShare: () -> Unit) {
    val p = LocalPalette.current
    MSheet(e.name, onClose, modifier.testTag("mission-panel"), icon = sourceIcon(e.source),
        tag = listOfNotNull(if (e.saved) "SAVED" else "RECENT", if (e.checked) "FILE CHECKED" else null).joinToString(" / "),
        footer = { MButton("Library", Modifier.fillMaxWidth().testTag("library-details-back"), icon = MIcons.Left, onClick = onBack) }) {
        if (message != null) { MNote(message, tone = MTone.CAUTION, modifier = Modifier.testTag("mission-message")); Gap(6.dp) }
        MButton("Open mission review", Modifier.fillMaxWidth().testTag("library-open"), kind = MKind.PRIMARY, icon = MIcons.Missions) { x.onOpenLibrary(e.id) }
        Gap(8.dp)
        MPair(a = { m -> MButton("Rename", m.testTag("library-rename"), icon = MIcons.Edit, onClick = onRename) },
            b = { m -> MButton("Share file", m.testTag("library-share"), icon = MIcons.Export, onClick = onShare) })
        Gap(8.dp)
        MPair(a = { m -> MButton(if (e.saved) "Stop keeping" else "Save to library", m.testTag("library-save"), icon = MIcons.Library) { x.onSetSaved(e.id, !e.saved) } },
            b = { m -> MButton("Delete from phone", m.testTag("library-delete"), icon = MIcons.Delete, onClick = onDelete) })
        Gap(8.dp)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).border(1.dp, p.border, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp).testTag("library-details")) {
            Text("${Pack08.droneWords(e.drone)} · ${Pack08.spotsWords(e.spots)} · ${Pack08.sizeWords(e.sizeBytes)}", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(Pack08.sourceLine(e).replace(" · ", " / "), color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            com.dronesurvey.app.ui.CutText(e.fileName, color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Gap(6.dp)
        Text("Opening it shows the full review again: every warning, the takeoff check and the safe start climb.", color = p.secondary, fontSize = 12.sp)
    }
}

/** Frame 21: rename the library entry. Only the name shown here changes; the original file and its checksum stay as they are. */
@Composable
private fun LibraryRename(modifier: Modifier, e: LibraryEntry, onDone: (String?) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    var name by remember(e.id) { mutableStateOf(e.name) }
    MSheet("Rename mission", onClose, modifier.testTag("mission-panel"), icon = MIcons.Edit, tag = "LOCAL NAME ONLY",
        footer = {
            MPair(a = { m -> MButton("Cancel", m.testTag("library-name-cancel")) { onDone(null) } },
                b = { m -> MButton("Save name", m.testTag("library-name-save"), kind = MKind.PRIMARY, icon = MIcons.Check, enabled = name.isNotBlank()) { onDone(name) } })
        }) {
        Text("DISPLAY NAME", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Gap(4.dp)
        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().testTag("library-name"), singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onDone(name) }))
        Gap(6.dp)
        Text("The original file and its checksum stay unchanged.", color = p.secondary, fontSize = 13.sp)
    }
}

/** Frame 22: delete needs its own page saying what goes. */
@Composable
private fun LibraryDelete(modifier: Modifier, e: LibraryEntry, onKeep: () -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    MSheet("Delete from phone", onClose, modifier.testTag("mission-panel"), icon = MIcons.Delete, iconTint = p.caution, tag = if (e.saved) "SAVED MISSION" else "RECENT MISSION",
        footer = {
            MPair(a = { m -> MButton("Keep mission", m.testTag("library-delete-keep"), onClick = onKeep) },
                b = { m -> MButton("Delete from phone", m.testTag("library-delete-yes"), kind = MKind.STOP, icon = MIcons.Delete, onClick = onDelete) })
        }) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(MIcons.Delete, null, Modifier.size(32.dp), tint = p.caution)
            Spacer(Modifier.width(16.dp))
            Column {
                Text("Delete ${e.name}?", color = p.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Gap(4.dp)
                Text("Removes this copy of the file from this phone. Saved progress for it stays until you clear it in the review.", color = p.secondary, fontSize = 13.sp)
                Text("The file on your PC stays unchanged.", color = p.secondary, fontSize = 13.sp)
            }
        }
    }
}

/** Frame 23: send a mission back to Windows as a file (save it, or Android Share). The planner opens it in its own review. */
@Composable
private fun LibraryShare(modifier: Modifier, e: LibraryEntry, x: MissionExtrasUi, onBack: () -> Unit, onClose: () -> Unit) {
    MSheet("Share ${e.name}", onClose, modifier.testTag("mission-panel"), icon = MIcons.Export,
        tag = when (e.source) { MissionSource.FIELD -> "FIELD MISSION"; MissionSource.PLANNER -> "WINDOWS PLAN"; else -> "MISSION FILE" },
        footer = { MButton("Library", Modifier.fillMaxWidth().testTag("library-share-back"), icon = MIcons.Left, onClick = onBack) }) {
        MTile(MIcons.Save, "Save mission file", "${Pack08.shareFileName(e.name)} · ${Pack08.spotsWords(e.spots)} · ${Pack08.sizeWords(e.sizeBytes)}",
            Modifier.fillMaxWidth().testTag("library-save-file"), accent = true, chevron = true) { x.onSaveFile(e.id) }
        Gap(8.dp)
        MTile(MIcons.Export, "Share a copy", "Choose a destination with Android Share.", Modifier.fillMaxWidth().testTag("library-share-copy"), chevron = true) { x.onShareFile(e.id) }
        Gap(8.dp)
        MNote("On the PC, choose File › Open mission", "The file holds the route's places and the takeoff point; check who you send it to.",
            tone = MTone.OK, icon = MIcons.Info)
    }
}

/**
 * The review's run choices (pack 08 frames 24 and 26): the saved progress as a resume card, the battery parts with their state
 * and estimate (a row starts the route at that part), and Start from spot, which opens its own page. Only where the route starts
 * changes; every check and lock is the same as a fresh start.
 */
@Composable
fun RunChoices(m: Mission, x: MissionExtrasUi, canStart: Boolean, onStartFromPage: () -> Unit = {}) {
    val p = LocalPalette.current
    val prog = x.progress
    if (prog != null && prog.doneCount > 0) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).border(1.dp, p.accent, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp).testTag("plan-progress"), verticalAlignment = Alignment.CenterVertically) {
            Icon(MIcons.Resume, null, Modifier.size(22.dp), tint = p.accent)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (prog.finished) "Done: all ${prog.total} spots" else (prog.words ?: ""), color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("progress-done"))
                MissionResume.resumeWords(prog)?.let { Text(it, color = p.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("progress-resume")) }
                Text("Dashed = done / Solid = left on the map. Takeoff and climb checks repeat.", color = p.secondary, fontSize = 12.sp)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MButton("Save", Modifier.testTag("progress-save"), kind = MKind.OUTLINE, onClick = x.onShareProgress)
                MButton("Clear", Modifier.testTag("progress-clear"), kind = MKind.OUTLINE, enabled = canStart, onClick = x.onClearProgress)
            }
        }
        Gap(6.dp)
    }
    if (m.parts.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().testTag("plan-parts"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (part in m.parts) {
                val state = Pack08.partState(part, prog)
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp))
                    .background(if (state == PartState.NEXT) p.selected else p.raised.copy(alpha = 0.55f))
                    .border(1.dp, if (state == PartState.NEXT) p.accent else p.border, RoundedCornerShape(8.dp))
                    .clickable(enabled = canStart) { x.onStartFrom(part.from) }.padding(start = 10.dp, end = 6.dp).testTag("part-start-${part.index}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    PartChip(part.index, m.parts.size, Modifier.testTag("part-words"))
                    Spacer(Modifier.width(10.dp))
                    Text("${part.from + 1}–${part.to + 1}", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.width(72.dp))
                    com.dronesurvey.app.ui.CutText("Est. ${shortTime(m.partTimeS(part))}" + (part.estimate?.photos?.let { " · $it photos" } ?: ""), color = p.secondary, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(state.label, color = if (state == PartState.NEXT) p.accent else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        modifier = Modifier.testTag("part-state-${part.index}"))
                    Icon(MIcons.Right, null, Modifier.padding(start = 6.dp).size(20.dp), tint = if (canStart) p.text else p.disabledText)
                }
            }
        }
        Gap(4.dp)
        Text("A part starts the route at its first spot. Finishing a part never starts the next one.", color = p.secondary, fontSize = 11.sp)
        Gap(6.dp)
    }
    m.extrasSummary()?.let {
        Text("$it. Planning zones are drawn on the map for planning only; they aren't drone geofences.", color = p.secondary, fontSize = 12.sp,
            modifier = Modifier.testTag("plan-extras"))
        Gap(6.dp)
    }
    if (m.route.size > 1) MButton("Start from spot…", Modifier.fillMaxWidth().testTag("start-from"), kind = MKind.OUTLINE, icon = MIcons.Search,
        enabled = canStart, onClick = onStartFromPage)
}

/** "Part 2 of 3" with the split icon, in that part's colour (pack 08 part1/2/3 tokens). */
@Composable
fun PartChip(index: Int, of: Int, modifier: Modifier = Modifier) {
    val c = MColors.part(index)
    Row(modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(7.dp)).background(c.copy(alpha = 0.14f)).border(1.2.dp, c, RoundedCornerShape(7.dp))
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(MIcons.Split, null, Modifier.size(18.dp), tint = c)
        Spacer(Modifier.width(6.dp))
        Text("Part ${index + 1} of $of", color = c, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * Pack 08 frames 25 and 54: choose where the run starts. A row of nearby spot numbers, or Find spot for a number and a slider
 * over the whole route. Starting later never marks the spots before it done, and the run still goes through the takeoff check,
 * the safe start climb and every lock (MissionResume.plan).
 */
@Composable
fun StartFromSheet(modifier: Modifier, m: Mission, progress: MissionProgress?, canStart: Boolean, onStart: (Int) -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val n = m.route.size
    var spot by remember(m) { mutableIntStateOf((MissionResume.resumeFrom(progress) + 1).coerceIn(1, n.coerceAtLeast(1))) }
    var find by remember(m) { mutableStateOf(false) }
    MSheet(if (find) "Find a start" else "Start from spot", onClose, modifier.testTag("mission-panel"), icon = if (find) MIcons.Search else MIcons.Missions,
        tag = m.name.uppercase(),
        footer = {
            MPair(a = { md -> MButton("Back", md.testTag("start-from-back")) { if (find) find = false else onBack() } },
                b = { md -> MButton("Start at spot $spot", md.testTag("start-from-go"), kind = MKind.PRIMARY, icon = MIcons.Right, enabled = canStart && n > 0) { onStart(spot - 1) } })
        }) {
        Column(Modifier.testTag("start-from-row")) {
            if (!find) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (k in Pack08.nearby(spot, n)) {
                        val on = k == spot
                        Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(7.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.7f))
                            .border(1.dp, if (on) p.accent else p.border, RoundedCornerShape(7.dp)).clickable { spot = k }.testTag("start-chip-$k"),
                            contentAlignment = Alignment.Center) {
                            Text("$k", color = if (on) p.onLight else p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MButton("−", Modifier.width(56.dp).testTag("start-from-minus")) { spot = (spot - 1).coerceIn(1, n) }
                    Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(8.dp)).background(p.selected).border(1.dp, p.accent, RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center) {
                        Text("Spot $spot of $n", color = p.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("start-from-value"))
                    }
                    MButton("+", Modifier.width(56.dp).testTag("start-from-plus")) { spot = (spot + 1).coerceIn(1, n) }
                }
                if (n > 1) {
                    Slider(value = spot.toFloat(), onValueChange = { spot = it.roundToInt().coerceIn(1, n) }, valueRange = 1f..n.toFloat(),
                        modifier = Modifier.fillMaxWidth().testTag("start-from-slider"))
                    Row(Modifier.fillMaxWidth()) {
                        Text("1", color = p.secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("$n", color = p.secondary, fontSize = 12.sp)
                    }
                }
            }
            Gap(8.dp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Spot $spot" + (m.partLabel(spot - 1)?.let { " · $it" } ?: ""), color = p.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).testTag("start-from-spot"))
                if (!find) Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable { find = true }.padding(horizontal = 8.dp).testTag("start-from-find"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(MIcons.Search, null, Modifier.size(18.dp), tint = p.text); Spacer(Modifier.width(6.dp))
                    Text("Find spot", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(Pack08.skippedWords(spot - 1, progress) ?: "Takeoff and climb checks repeat before the first leg.", color = p.secondary, fontSize = 13.sp,
                modifier = Modifier.testTag("start-from-skipped"))
        }
    }
}
