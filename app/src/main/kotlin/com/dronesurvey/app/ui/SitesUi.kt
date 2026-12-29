package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.MainActivity
import com.dronesurvey.app.data.PhotoPreviews
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.MineCondition
import com.dronesurvey.core.MineHazard
import com.dronesurvey.core.MineOpening
import com.dronesurvey.core.MineSite
import com.dronesurvey.core.Paper
import com.dronesurvey.core.PdfInput
import com.dronesurvey.core.SurveyMode
import com.dronesurvey.core.SurveySite
import com.dronesurvey.core.Sites
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
private fun Chip(text: String, on: Boolean, tag: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.6f))
        .border(1.dp, p.border, RoundedCornerShape(20.dp)).clickable(onClick = onClick).testTag(tag).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (on) p.onLight else p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** A number typed in feet (or degrees), kept in metres; blank clears it. */
@Composable
private fun NumberField(label: String, value: Double?, feet: Boolean, tag: String, modifier: Modifier, onChange: (Double?) -> Unit) {
    var text by remember { mutableStateOf(value?.let { String.format(Locale.US, "%.1f", if (feet) it / 0.3048 else it).removeSuffix(".0") } ?: "") }
    OutlinedTextField(text, { t -> text = t.filter { it.isDigit() || it == '.' }.take(7); onChange(text.toDoubleOrNull()?.let { if (feet) it * 0.3048 else it }) },
        modifier.testTag(tag), singleLine = true, label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

/**
 * Sites (Full survey mode › Tools, from FieldSurveyCamera's features): a place surveyed over several visits, with what it is,
 * notes, its photos and, for a mine, the mine site form. Photos near the site's middle are offered to add. Phone only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SitesPage(app: AppState, toast: (String) -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val sites by app.sites.sites.collectAsState()
    val records by app.survey.records.collectAsState()
    var openId by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }
    val open = sites.firstOrNull { it.id == openId }
    androidx.activity.compose.BackHandler(enabled = open != null) { openId = null }
    if (open == null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(newName, { newName = it.take(60) }, Modifier.weight(1f).testTag("site-new-name"), singleLine = true, label = { Text("New site's name") })
            DsButton("Add", DsIcons.Plus, Modifier.testTag("site-add"), enabled = newName.isNotBlank(), width = null) {
                val s = SurveySite("s" + System.currentTimeMillis(), newName.trim(), createdMs = System.currentTimeMillis())
                scope.launch { app.sites.put(s); openId = s.id; newName = "" }
            }
        }
        Gap(8.dp)
        if (sites.isEmpty()) Text("A site gathers the photos of one place over several visits, with notes and, for a mine, the mine site form.", color = p.secondary, fontSize = 12.sp)
        for (s in sites) { PanelRow(DsIcons.Pin, s.name, Sites.summary(s, records), Modifier.testTag("site-row-${s.name}")) { openId = s.id }; Gap(6.dp) }
        return
    }
    fun save(s: SurveySite) = scope.launch {
        // a full phone mustn't crash the app; the site stays on screen as typed
        runCatching { app.sites.put(s) }.onFailure { toast("Couldn't save the site: the phone's storage may be full.") }
    }
    var name by remember(open.id) { mutableStateOf(open.name) }
    var desc by remember(open.id) { mutableStateOf(open.description) }
    var notes by remember(open.id) { mutableStateOf(open.notes) }
    var confirmDelete by remember(open.id) { mutableStateOf(false) }
    Text(Sites.summary(open, records), color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("site-summary"))
    Gap(4.dp)
    OutlinedTextField(name, { name = it.take(60); save(open.copy(name = name.trim().ifEmpty { open.name })) }, Modifier.fillMaxWidth().testTag("site-name"), singleLine = true, label = { Text("Name") })
    OutlinedTextField(desc, { desc = it.take(Sites.TEXT_MAX); save(open.copy(description = desc)) }, Modifier.fillMaxWidth().testTag("site-description"), maxLines = 3, label = { Text("What it is") })
    OutlinedTextField(notes, { notes = it.take(Sites.TEXT_MAX); save(open.copy(notes = notes)) }, Modifier.fillMaxWidth().testTag("site-notes"), maxLines = 3, label = { Text("Notes") })
    Gap(8.dp)
    // removing the form takes a second tap: one stray tap would throw away everything filled in
    var confirmRemove by remember(open.id) { mutableStateOf(false) }
    PanelRow(null, if (confirmRemove) "Tap again to remove the mine form" else "Mine opening",
        if (confirmRemove) "Everything filled in on it goes" else open.mine?.let { Sites.mineLines(it).firstOrNull() } ?: "Add the mine site form", Modifier.testTag("site-mine"),
        checked = open.mine != null) {
        when {
            open.mine == null -> save(open.copy(mine = MineSite()))
            confirmRemove -> { confirmRemove = false; save(open.copy(mine = null)) }
            else -> confirmRemove = true
        }
    }
    open.mine?.let { m ->
        fun set(n: MineSite) = save(open.copy(mine = n))
        Gap(6.dp); Caption("Opening")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (o in MineOpening.entries) Chip(o.label, m.opening == o, "mine-opening-${o.name.lowercase()}") { set(m.copy(opening = if (m.opening == o) null else o)) }
        }
        Gap(6.dp); Caption("Condition")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in MineCondition.entries) Chip(c.label, m.condition == c, "mine-condition-${c.name.lowercase()}") { set(m.copy(condition = if (m.condition == c) null else c)) }
        }
        Gap(6.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NumberField("Runs °", m.bearingDeg, false, "mine-bearing", Modifier.weight(1f)) { set(m.copy(bearingDeg = it?.takeIf { v -> v <= 360 })) }
            NumberField("Dip °", m.dipDeg, false, "mine-dip", Modifier.weight(1f)) { set(m.copy(dipDeg = it?.takeIf { v -> v <= 90 })) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NumberField("Width ft", m.widthM, true, "mine-width", Modifier.weight(1f)) { set(m.copy(widthM = it)) }
            NumberField("Height ft", m.heightM, true, "mine-height", Modifier.weight(1f)) { set(m.copy(heightM = it)) }
            NumberField("Depth ft", m.depthM, true, "mine-depth", Modifier.weight(1f)) { set(m.copy(depthM = it)) }
        }
        Gap(6.dp); Caption("Hazards")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (h in MineHazard.entries) Chip(h.label, h in m.hazards, "mine-hazard-${h.name.lowercase()}") { set(m.copy(hazards = if (h in m.hazards) m.hazards - h else m.hazards + h)) }
        }
        var access by remember(open.id) { mutableStateOf(m.access ?: "") }
        OutlinedTextField(access, { access = it.take(120); set(m.copy(access = access.ifBlank { null })) }, Modifier.fillMaxWidth().testTag("mine-access"), singleLine = true, label = { Text("Access") })
    }
    Gap(8.dp)
    Caption("Photos in this site")
    val inSite = Sites.photos(open, records)
    if (inSite.isEmpty()) Text("None yet: add some below.", color = p.secondary, fontSize = 12.sp)
    for (r in inSite.asReversed().take(12)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(photoLine(r), color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box(Modifier.size(44.dp).clickable { save(open.copy(recordIds = open.recordIds - r.id)) }.semantics { contentDescription = "Take it out of the site" },
                contentAlignment = Alignment.Center) { Icon(DsIcons.Close, null, Modifier.size(16.dp), tint = p.secondary) }
        }
        Gap(4.dp)
    }
    Gap(6.dp)
    val near = Sites.nearby(open, records)
    Caption(if (near.isNotEmpty()) "Add: photos within 330 ft of the site first, then the newest" else "Add: newest photos")
    val offer = (near + records.filter { it.kind == CaptureKind.PHOTO && it.id !in open.recordIds }).distinctBy { it.id }.take(8)
    if (offer.isEmpty()) Text("No other photos logged.", color = p.secondary, fontSize = 12.sp)
    for (r in offer) { PanelRow(DsIcons.Plus, photoLine(r), null, Modifier.testTag("site-offer-${r.id}")) { save(open.copy(recordIds = open.recordIds + r.id)) }; Gap(4.dp) }
    Gap(8.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DsButton("Pin the site", DsIcons.Pin, Modifier.weight(1f).testTag("site-pin"), style = BtnStyle.QUIET, enabled = Sites.centre(open, records) != null, width = null) {
            Sites.centre(open, records)?.let { c -> scope.launch { app.kml.addSpot(c, "Site: ${open.name}").join(); toast("Pinned ${open.name} in My spots.") } }
        }
        DsButton(if (confirmDelete) "Tap again to delete" else "Delete site", DsIcons.Close, Modifier.weight(1f).testTag("site-delete"), style = if (confirmDelete) BtnStyle.DANGER else BtnStyle.QUIET, width = null) {
            if (confirmDelete) scope.launch { if (runCatching { app.sites.remove(open.id) }.isSuccess) openId = null else toast("Couldn't delete the site: the phone's storage may be full.") } else confirmDelete = true
        }
    }
    Text("Deleting a site keeps its photos in the survey records.", color = p.secondary, fontSize = 11.sp)
}

private fun photoLine(r: com.dronesurvey.core.SurveyRecord): String =
    listOfNotNull(r.photoNumber?.let { SurveyMode.label(it) }, java.time.format.DateTimeFormatter.ofPattern("MMM d HH:mm", Locale.US)
        .withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(r.epochMs)),
        r.droneFiles.firstOrNull()?.let { com.dronesurvey.core.SurveyRecords.baseName(it) }).joinToString(" · ")

/**
 * Survey PDF (Full survey mode › Tools, from FieldSurveyCamera): a cover with the job and a plan of the photo spots, an
 * index, two photo sheets to a page and a page per site. Made on the phone and shared with Android's share sheet.
 */
@Composable
fun PdfPage(app: AppState, toast: (String) -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val records by app.survey.records.collectAsState()
    val sites by app.sites.sites.collectAsState()
    val mode by app.surveyMode.state.collectAsState()
    // oldest first, as the PDF lays them out (sorted by time, not left to the log's order)
    val photos = records.filter { it.kind == CaptureKind.PHOTO }.sortedBy { it.epochMs }
    // which photos: all, or one site's
    val scopes = listOf<Pair<String, SurveySite?>>("All photos (${photos.size})" to null) + sites.map { "Site: ${it.name} (${Sites.photos(it, photos).size})" to it }
    var which by remember { mutableStateOf(0) }
    var paper by remember { mutableStateOf(Paper.LETTER) }
    var title by remember { mutableStateOf(mode.job.project.ifBlank { "Drone survey" }) }
    var busy by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    val chosen = scopes[which.coerceIn(scopes.indices)]
    val list = chosen.second?.let { Sites.photos(it, photos) } ?: photos
    OutlinedTextField(title, { title = it.take(60) }, Modifier.fillMaxWidth().testTag("pdf-title"), singleLine = true, label = { Text("Title") })
    Gap(6.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).clickable { which = (which + 1) % scopes.size }
        .padding(horizontal = 10.dp).testTag("pdf-scope"), verticalAlignment = Alignment.CenterVertically) {
        Text("Photos", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 10.dp))
        Text(chosen.first, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (scopes.size > 1) Text("Next", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
    Gap(6.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (pp in Paper.entries) Chip(pp.label, paper == pp, "pdf-paper-${pp.name.lowercase()}") { paper = pp } }
    Gap(6.dp)
    Text("A cover with the job and a plan of the photo spots, an index, two photo sheets to a page (the saved preview where the field check read one) and a page per site.",
        color = p.secondary, fontSize = 12.sp)
    Gap(6.dp)
    DsButton(if (busy) "Cancel" else "Make PDF", DsIcons.File, Modifier.fillMaxWidth().testTag("pdf-make"), style = if (busy) BtnStyle.QUIET else BtnStyle.ACCENT,
        enabled = busy || list.isNotEmpty(), width = null) {
        if (busy) { cancel = true; return@DsButton }
        busy = true; cancel = false
        val input = PdfInput(list, mode.job.takeUnless { it.isEmpty }, chosen.second?.let { listOf(it) } ?: sites, title.trim().ifEmpty { "Drone survey" },
            place = { app.surveyMode.coords(it) },
            preview = { r -> PhotoPreviews.load(r.droneFiles.firstOrNull())?.let { b -> java.io.ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray() } },
            madeMs = System.currentTimeMillis(), appVersion = BuildConfig.VERSION_NAME)
        scope.launch {
            runCatching { app.sites.writePdf(input, paper) { cancel } }
                .onSuccess { (f, pages) ->
                    app.sites.lastPdf.value = f
                    if (cancel) toast("Stopped.") else {
                        toast("PDF ready: $pages pages.")
                        if (!app.sites.noShareForTest) MainActivity.ownScreenOpen = true
                        if (!app.sites.noShareForTest) runCatching { ctx.startActivity(app.sites.shareIntent(f)) }.onFailure { MainActivity.ownScreenOpen = false; toast("Couldn't open sharing: ${it.message}") }
                    }
                }
                .onFailure { toast("Couldn't make the PDF: ${it.message}") }
            busy = false
        }
    }
}
