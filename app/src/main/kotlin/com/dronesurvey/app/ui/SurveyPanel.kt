package com.dronesurvey.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.MainActivity
import com.dronesurvey.app.data.SurveyLog
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CamLabels
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.ClipSample
import com.dronesurvey.core.ClipState
import com.dronesurvey.core.SurveyClip
import com.dronesurvey.core.SurveyClips
import com.dronesurvey.core.SurveyRecord
import com.dronesurvey.core.SurveyRecords
import com.dronesurvey.core.SurveyStripValues
import com.dronesurvey.core.Units
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

/** How many rows the list shows; exports always hold everything. */
private const val SHOWN = 200

/** Which part of the survey records panel is open. Each detail returns to the one before it. */
private sealed interface SurveyView {
    data object List : SurveyView
    data class Record(val id: String) : SurveyView
    data class Clip(val id: String, val cursorMs: Long = 0) : SurveyView
    data class Sample(val clipId: String, val offsetMs: Long, val cursorMs: Long) : SurveyView
    data class Export(val scope: SurveyLog.Scope, val label: String, val back: SurveyView) : SurveyView
    data object Check : SurveyView
}

private sealed interface ListItem { val epochMs: Long }
private data class RecordItem(val r: SurveyRecord, val number: Int) : ListItem { override val epochMs get() = r.epochMs }
private data class ClipItem(val c: SurveyClip, val number: Int) : ListItem { override val epochMs get() = c.startEpochMs }

/** "Save a copy": Android's own file picker (ACTION_CREATE_DOCUMENT) with a file name and type. Null when cancelled. */
private class SaveDocument : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(input.second).putExtra(Intent.EXTRA_TITLE, input.first)
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data?.takeIf { resultCode == Activity.RESULT_OK }
}

private data class PendingSave(val scope: SurveyLog.Scope, val format: SurveyLog.Format, val includeLocation: Boolean)

/**
 * Survey records (pack 06 frames 18, 20-23, 30, 32, 36): every photo and clip logged on this phone, newest first, with
 * badges for a missing fix or gaps. A photo opens its saved (frozen) reading; a clip opens a timeline to drag along, with
 * gaps hatched and no value inside them; a sample opens its details. Export writes CSV or JSON (and KML or GeoJSON with
 * location) for everything, one record or one clip. Location is off for every export until the pilot includes it for that
 * one copy. Everything here only reads the phone's own log; nothing is sent to the drone.
 */
@Composable
fun SurveyPanel(modifier: Modifier, app: AppState, startOnCheck: Boolean = false, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val records by app.survey.records.collectAsState()
    val clips by app.survey.clips.clips.collectAsState()
    val mode = app.surveyMode.state.collectAsState().value.coordMode
    var query by remember { mutableStateOf("") }
    var view by remember { mutableStateOf<SurveyView>(if (startOnCheck) SurveyView.Check else SurveyView.List) }
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<PendingSave?>(null) }
    var busy by remember { mutableStateOf(false) }
    val toast: (String) -> Unit = { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show() }

    val saver = rememberLauncherForActivityResult(SaveDocument()) { uri ->
        val job = pending
        pending = null
        // cancelled in the picker: nothing is written
        if (uri == null || job == null) {
            if (job != null) toast("Nothing saved.")
        } else {
            busy = true
            scope.launch {
                runCatching { app.survey.saveTo(uri, job.scope, job.format, job.includeLocation) }
                    .onSuccess { toast("Saved a copy " + if (job.includeLocation) "with location." else "without location.") }
                    .onFailure { toast("Couldn't save the copy: ${it.message}") }
                busy = false
            }
        }
    }

    // numbers in the order taken ("Photo 018", "Clip 004"); video start and stop records that belong to a clip fold into it
    val items: List<ListItem> = run {
        val photos = records.filter { it.kind == CaptureKind.PHOTO }.sortedBy { it.epochMs }.mapIndexed { i, x -> RecordItem(x, i + 1) }
        val clipItems = clips.sortedBy { it.startEpochMs }.mapIndexed { i, c -> ClipItem(c, i + 1) }
        val loose = records.filter { r -> r.kind != CaptureKind.PHOTO && clips.none { c -> r.epochMs in (c.startEpochMs - 3_000)..(c.startEpochMs + c.durationMs + 5_000) } }
            .sortedBy { it.epochMs }.mapIndexed { i, x -> RecordItem(x, i + 1) }
        (photos + clipItems + loose).sortedByDescending { it.epochMs }
    }
    fun nameOf(id: String): String = items.firstOrNull { (it is RecordItem && it.r.id == id) || (it is ClipItem && it.c.id == id) }?.let { itemName(it) } ?: "Record"

    fun back() {
        view = when (val v = view) {
            SurveyView.List -> { onClose(); SurveyView.List }
            is SurveyView.Record, is SurveyView.Clip, SurveyView.Check -> SurveyView.List
            is SurveyView.Sample -> SurveyView.Clip(v.clipId, v.cursorMs)
            is SurveyView.Export -> v.back
        }
    }
    BackHandler(enabled = view != SurveyView.List) { back() }

    Box(modifier.testTag("survey-panel")) {
        when (val v = view) {
            SurveyView.List -> RecordsList(
                if (query.isBlank()) items else items.filter { it is RecordItem && com.dronesurvey.core.SurveyMode.matches(it.r, query) },
                // the search shows once any record has a number or tags, so plain logging looks as before
                search = if (records.any { it.photoNumber != null || it.tags.isNotEmpty() } || query.isNotEmpty()) query else null, onSearch = { query = it },
                onOpen = { item ->
                view = when (item) { is RecordItem -> SurveyView.Record(item.r.id); is ClipItem -> SurveyView.Clip(item.c.id) }
            }, onExportAll = { view = SurveyView.Export(SurveyLog.Scope.All, "ALL RECORDS", SurveyView.List) },
                onFieldCheck = { view = SurveyView.Check }, onClose = onClose)
            SurveyView.Check -> FieldCheckView(app, records, ::nameOf, onBack = ::back, toast = toast)
            is SurveyView.Record -> {
                val r = records.firstOrNull { it.id == v.id }
                if (r == null) LaunchedEffect(v) { view = SurveyView.List }
                else RecordDetail(r, nameOf(r.id), onBack = ::back, place = { if (mode == com.dronesurvey.core.CoordMode.DECIMAL) null else app.surveyMode.coords(it) },
                    onExport = { view = SurveyView.Export(SurveyLog.Scope.Record(r.id), nameOf(r.id).uppercase(Locale.US), v) })
            }
            is SurveyView.Clip -> {
                val c = clips.firstOrNull { it.id == v.id }
                if (c == null) LaunchedEffect(v) { view = SurveyView.List }
                else ClipDetail(c, nameOf(c.id), v.cursorMs, onCursor = { view = v.copy(cursorMs = it) }, onBack = ::back,
                    onSample = { s -> view = SurveyView.Sample(c.id, s.offsetMs, v.cursorMs) },
                    onExport = { view = SurveyView.Export(SurveyLog.Scope.Clip(c.id), nameOf(c.id).uppercase(Locale.US), v) })
            }
            is SurveyView.Sample -> {
                val c = clips.firstOrNull { it.id == v.clipId }
                val s = c?.samples?.firstOrNull { it.offsetMs == v.offsetMs }
                if (c == null || s == null) LaunchedEffect(v) { view = SurveyView.List }
                else SampleDetail(s, nameOf(c.id), onTimeline = ::back,
                    onExport = { view = SurveyView.Export(SurveyLog.Scope.Clip(c.id), nameOf(c.id).uppercase(Locale.US), v) })
            }
            is SurveyView.Export -> ExportView(app, v, busy, onCancel = ::back,
                onShare = { fmt, loc ->
                    busy = true
                    scope.launch {
                        runCatching { app.survey.export(v.scope, fmt, loc) }
                            .onSuccess { f ->
                                MainActivity.ownScreenOpen = true
                                runCatching { ctx.startActivity(app.survey.shareIntent(f, fmt)) }
                                    .onFailure { MainActivity.ownScreenOpen = false; toast("Couldn't open sharing: ${it.message}") }
                                view = v.back
                            }
                            .onFailure { toast("Couldn't write the ${fmt.label} file: ${it.message}") }
                        busy = false
                    }
                },
                onSave = { fmt, loc ->
                    pending = PendingSave(v.scope, fmt, loc)
                    MainActivity.ownScreenOpen = true
                    runCatching { saver.launch(app.survey.fileName(fmt, loc) to fmt.mime) }
                        .onFailure { pending = null; MainActivity.ownScreenOpen = false; toast("Couldn't open the file picker: ${it.message}") }
                    view = v.back
                })
        }
    }
}

private fun itemName(item: ListItem): String = when (item) {
    is RecordItem -> item.r.kind.label + " " + String.format(Locale.US, "%03d", item.number)
    is ClipItem -> "Clip " + String.format(Locale.US, "%03d", item.number)
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
private val TIME_MS = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.US)
private fun localTime(ms: Long, f: DateTimeFormatter = TIME): String = f.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

private fun settingLabel(setting: String?, photo: Boolean): String? =
    setting?.let { runCatching { CamLabels.label(if (photo) CamKey.PHOTO_MODE else CamKey.VIDEO_MODE, it) }.getOrNull() }

private fun deg(d: Double?): String = d?.let { String.format(Locale.US, "%.0f°", it) } ?: "—"
/** "1x", "2x"; "Not confirmed" when the camera hadn't read the zoom back (no field of view or footprint was saved then). */
private fun zoom(z: Double?): String = z?.let { if (it % 1.0 == 0.0) String.format(Locale.US, "%.0fx", it) else String.format(Locale.US, "%.1fx", it) } ?: "Not confirmed"
private fun heading(d: Double?): String = d?.let { String.format(Locale.US, "%03.0f°", it) } ?: "—"
private fun heights(agl: Double?, takeoff: Double?): String =
    listOfNotNull(agl?.let { "AGL ≈" + Units.ft(it) }, takeoff?.let { "Takeoff +" + Units.ft(it) }).joinToString(" / ").ifEmpty { "Unavailable" }

@Composable
private fun PanelTag(text: String) {
    Text(text, color = LocalPalette.current.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
}

// ---------------------------------------------------------------- the list (frame 20)

@Composable
private fun RecordsList(items: List<ListItem>, search: String?, onSearch: (String) -> Unit, onOpen: (ListItem) -> Unit, onExportAll: () -> Unit, onFieldCheck: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    CenterPanel("Survey records", onClose, Modifier, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // after landing: blur and coverage gaps in today's photos (FieldCheckUi.kt)
            DsButton("Field check", DsIcons.Survey, Modifier.weight(1f).testTag("field-check-open"), style = BtnStyle.QUIET,
                enabled = items.any { it is RecordItem && it.r.kind == CaptureKind.PHOTO }, width = null, onClick = onFieldCheck)
            DsButton("Export…", DsIcons.File, Modifier.weight(1f).testTag("survey-export-all"), style = BtnStyle.ACCENT, enabled = items.isNotEmpty(),
                width = null, onClick = onExportAll)
        }
    }) {
        PanelTag("ON THIS PHONE")
        Text("Photos and videos stay on the drone's card; these records say where each was taken and which way the camera pointed.",
            color = p.secondary, fontSize = 12.sp)
        Gap(8.dp)
        if (search != null) {
            // above every page of the list, so the search box never moves to a page of its own while you type
            androidx.compose.material3.OutlinedTextField(search, { onSearch(it.take(60)) }, Modifier.fillMaxWidth().panelTop().testTag("survey-search"), singleLine = true,
                label = { Text("Search: P-012, a tag like roof, a file name") })
            Gap(6.dp)
        }
        if (items.isEmpty()) Text(if (!search.isNullOrBlank()) "No photo fits that search." else "Nothing logged yet. Take a photo or record a video and it shows here.", color = p.text, fontSize = 13.sp)
        for (item in items.take(SHOWN)) {
            ListRow(item, onClick = { onOpen(item) })
            Gap(6.dp)
        }
        if (items.size > SHOWN) Text("Showing the newest $SHOWN of ${items.size}. Exports hold all of them.", color = p.secondary, fontSize = 12.sp)
    }
}

@Composable
private fun ListRow(item: ListItem, onClick: () -> Unit) {
    val p = LocalPalette.current
    val icon: ImageVector; val title: String; val sub: String
    when (item) {
        is RecordItem -> {
            icon = if (item.r.kind == CaptureKind.PHOTO) DsIcons.Camera else DsIcons.Video
            title = itemName(item)
            sub = listOfNotNull(item.r.photoNumber?.let { com.dronesurvey.core.SurveyMode.label(it) }, localTime(item.r.epochMs),
                settingLabel(item.r.cameraSetting, item.r.kind == CaptureKind.PHOTO), item.r.tags.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#$it" },
                if (item.r.demo) "demo" else null).joinToString(" · ")
        }
        is ClipItem -> {
            icon = DsIcons.Video
            title = itemName(item) + " / " + SurveyClips.clock(item.c.durationMs)
            sub = listOfNotNull(localTime(item.c.startEpochMs), settingLabel(item.c.cameraSetting, false), if (item.c.demo) "demo" else null).joinToString(" · ")
        }
    }
    val badges: List<Pair<String, Color>> = when (item) {
        is RecordItem -> listOf(if (item.r.position == null) "No fix" to p.caution else "Saved" to p.accent)
        is ClipItem -> buildList {
            val c = item.c
            if (c.state == ClipState.RECORDING) add("Recording" to p.accent)
            if (c.state == ClipState.UNFINISHED) add("Unfinished" to p.caution)
            if (c.partial) add("Partial" to p.caution)
            if (c.gaps.isNotEmpty()) add("${c.gaps.size} gap${if (c.gaps.size == 1) "" else "s"}" to p.caution)
            if (c.samples.isNotEmpty() && c.samples.all { it.position == null }) add("No fix" to p.caution)
            if (isEmpty()) add("Saved" to p.accent)
        }
    }
    val tag = when (item) { is RecordItem -> "survey-row-${item.r.kind.id}-${item.number}"; is ClipItem -> "survey-row-clip-${item.number}" }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).clickable(onClick = onClick)
        .testTag(tag).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(22.dp), tint = p.accent)
        Column(Modifier.weight(1f)) {
            Text(title, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            com.dronesurvey.app.ui.CutText(sub, color = p.secondary, fontSize = 12.sp)
        }
        Text(badges.joinToString(" · ") { it.first }, color = badges.first().second, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        Icon(DsIcons.Right, null, Modifier.size(18.dp), tint = p.secondary)
    }
}

// ---------------------------------------------------------------- details

@Composable
private fun InfoRow(icon: ImageVector?, label: String, value: String, color: Color = LocalPalette.current.text, tag: String? = null) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = p.secondary)
        // the label is measured first (capped), so a long value wraps on the right instead of squeezing the label
        Text(label, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(max = 150.dp))
        Text(value, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End,
            modifier = Modifier.weight(1f).let { if (tag != null) it.testTag(tag) else it })
    }
}

@Composable
private fun RowScope.ValueCell(label: String, value: String, color: Color = LocalPalette.current.text) {
    val p = LocalPalette.current
    Column(Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 6.dp)) {
        Caption(label)
        Text(value, color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun TwoButtons(left: String, leftTag: String, onLeft: () -> Unit, right: String, rightTag: String, onRight: () -> Unit, leftEnabled: Boolean = true) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DsButton(left, null, Modifier.weight(1f).testTag(leftTag), style = BtnStyle.QUIET, enabled = leftEnabled, width = null, onClick = onLeft)
        DsButton(right, null, Modifier.weight(1f).testTag(rightTag), style = BtnStyle.ACCENT, width = null, onClick = onRight)
    }
}

/** A photo (or video start/stop) record as it was saved: frozen; later movement or ground lookups don't change it (frames 18, 30). */
@Composable
private fun RecordDetail(r: SurveyRecord, name: String, onBack: () -> Unit, onExport: () -> Unit, place: (com.dronesurvey.core.LatLon) -> String? = { null }) {
    val p = LocalPalette.current
    val partial = r.position == null || r.gimbalPitchSource != "reported" || r.cameraHeadingDeg == null
    CenterPanel(name, onBack, Modifier.testTag("survey-record-detail"), footer = { TwoButtons("Back", "survey-record-back", onBack, "Export", "survey-record-export", onExport) }) {
        PanelTag((if (partial) "PARTIAL" else name.uppercase(Locale.US)) + " / LOCAL" + if (r.demo) " / DEMO" else "")
        InfoRow(DsIcons.Time, "Capture received", localTime(r.epochMs, TIME_MS), p.accent)
        InfoRow(DsIcons.Gps, "Position", r.position?.let { place(it) ?: SurveyStripValues.latLon(it) } ?: "Missing", if (r.position == null) p.caution else p.text, tag = "survey-record-position")
        Gap(4.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val approx = r.gimbalPitchSource == "commanded"
            ValueCell("Pitch", r.gimbalPitchDeg?.let { (if (approx) "≈ " else "") + deg(it) } ?: "—", if (approx) p.caution else p.text)
            ValueCell("Cam yaw", heading(r.cameraHeadingDeg))
            // the camera's own roll isn't in photo records: shown as unknown
            ValueCell("Roll", "—")
            ValueCell("Heading", heading(r.aircraftYawDeg))
        }
        Gap(4.dp)
        InfoRow(DsIcons.Layers, "Ground elevation", r.groundBelowM?.let { "≈" + Units.ft(it) + " · USGS lidar" } ?: "Unavailable",
            if (r.groundBelowM != null) p.accent else p.secondary)
        InfoRow(DsIcons.Camera, "Height", heights(r.heightAboveGroundM, r.heightAboveTakeoffM))
        InfoRow(null, "Camera", listOfNotNull(settingLabel(r.cameraSetting, r.kind == CaptureKind.PHOTO), r.droneModel.ifEmpty { null }).joinToString(" · ").ifEmpty { "—" })
        InfoRow(null, "Zoom", zoom(r.zoomFactor), if (r.zoomFactor == null) p.caution else p.text, tag = "survey-record-zoom")
        InfoRow(null, "Drone file", r.droneFiles.joinToString(", ").ifEmpty { "No file name from the drone" })
        // Full survey mode's lines, when the record has them
        r.photoNumber?.let { InfoRow(null, "Photo number", com.dronesurvey.core.SurveyMode.label(it), p.accent, tag = "survey-record-number") }
        r.job?.let { InfoRow(null, "Survey", it.summary()) }
        if (r.tags.isNotEmpty()) InfoRow(null, "Tags", r.tags.joinToString(" ") { "#$it" }, tag = "survey-record-tags")
        if (r.gimbalPitchSource == "commanded") Text("Tilt is the last one asked for; the gimbal didn't report its own.", color = p.caution, fontSize = 12.sp)
        if (r.position == null) Text("No map pin was created for this capture.", color = p.secondary, fontSize = 12.sp)
    }
}

/** A clip's timeline (frames 21, 22): drag along the estimated height; gaps hatched with no value inside them. */
@Composable
private fun ClipDetail(c: SurveyClip, name: String, cursorMs: Long, onCursor: (Long) -> Unit, onBack: () -> Unit, onSample: (ClipSample) -> Unit, onExport: () -> Unit) {
    val p = LocalPalette.current
    val sample = SurveyClips.sampleAt(c, cursorMs)
    val gap = SurveyClips.gapAt(c, cursorMs)
    val useAgl = c.samples.any { it.heightAboveGroundM != null }
    CenterPanel(name, onBack, Modifier.testTag("survey-clip-detail"), footer = {
        TwoButtons("Sample details", "survey-sample-open", { sample?.let(onSample) }, "Export clip", "survey-clip-export", onExport, leftEnabled = sample != null)
    }) {
        PanelTag(SurveyClips.clock(c.durationMs) + " / SURVEY DATA" + when (c.state) {
            ClipState.RECORDING -> " / RECORDING"; ClipState.UNFINISHED -> " / UNFINISHED"; ClipState.DONE -> "" } + if (c.demo) " / DEMO" else "")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (useAgl) "Ground clearance · estimate" else "Height above take-off", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (c.gaps.isNotEmpty()) Text("${c.gaps.size} gap${if (c.gaps.size == 1) "" else "s"}", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Gap(4.dp)
        ClipTimeline(c, cursorMs, useAgl, onCursor)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("0:00", color = p.secondary, fontSize = 12.sp)
            val mid = SurveyClips.clock(cursorMs) + " · " + when {
                sample == null -> "No sample"
                useAgl -> sample.heightAboveGroundM?.let { "≈" + Units.ft(it) + " AGL" } ?: "AGL unknown"
                else -> sample.heightAboveTakeoffM?.let { "+" + Units.ft(it) } ?: "height unknown"
            }
            Text(mid, color = if (sample != null) p.accent else p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f).testTag("clip-cursor"))
            Text(SurveyClips.clock(c.durationMs), color = p.secondary, fontSize = 12.sp)
        }
        Gap(4.dp)
        when {
            sample != null -> Text("Pitch ${(if (sample.gimbalPitchSource == "commanded") "≈ " else "") + deg(sample.gimbalPitchDeg)} / Yaw ${heading(sample.cameraHeadingDeg)} / " +
                "Roll ${deg(sample.gimbalRollDeg)} / Heading ${heading(sample.aircraftYawDeg)}", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            gap != null -> Text(SurveyClips.clock(gap.startMs) + "–" + (gap.endMs?.let { SurveyClips.clock(it) } ?: "end") + " · " +
                SurveyClips.describe(gap.reason) + ". No interpolation.", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("clip-gap-reason"))
            else -> Text("No sample at this moment.", color = p.secondary, fontSize = 13.sp)
        }
        if (c.partial) Text("Partial: the camera was already recording when the log first saw it" +
            (c.cameraElapsedAtStartSec?.let { " (about ${SurveyClips.clock(it * 1000L)} in)" } ?: "") + ". 0:00 is when the log started.", color = p.caution, fontSize = 12.sp)
        if (c.state == ClipState.UNFINISHED) Text("Unfinished: the app stopped while this clip was being logged. It isn't joined to any other clip.", color = p.caution, fontSize = 12.sp)
        if (c.state == ClipState.DONE && c.endReason != SurveyClips.END_RECORDING_STOPPED) Text("Log ended: " + SurveyClips.describe(c.endReason) + ".", color = p.secondary, fontSize = 12.sp)
    }
}

@Composable
private fun ClipTimeline(c: SurveyClip, cursorMs: Long, useAgl: Boolean, onCursor: (Long) -> Unit) {
    val p = LocalPalette.current
    val dur = c.durationMs.coerceAtLeast(1_000L)
    fun value(s: ClipSample) = if (useAgl) s.heightAboveGroundM else s.heightAboveTakeoffM
    val vals = c.samples.mapNotNull { value(it) }
    val lo = vals.minOrNull() ?: 0.0
    val hi = (vals.maxOrNull() ?: 1.0).let { if (it - lo < 1.0) lo + 1.0 else it }
    Canvas(Modifier.fillMaxWidth().height(80.dp).clip(RoundedCornerShape(6.dp)).background(p.raised.copy(alpha = 0.55f)).testTag("clip-timeline")
        .semantics { contentDescription = "Clip timeline: drag to pick a moment" }
        .pointerInput(dur) { detectTapGestures { o -> onCursor((o.x / size.width * dur).toLong().coerceIn(0L, dur)) } }
        .pointerInput(dur) { detectHorizontalDragGestures { ch, _ -> onCursor((ch.position.x / size.width * dur).toLong().coerceIn(0L, dur)) } }) {
        val w = size.width; val h = size.height
        fun x(ms: Long) = ms.toFloat() / dur * w
        fun y(v: Double) = (h - 10f) - ((v - lo) / (hi - lo)).toFloat() * (h - 24f)
        // gaps: amber, hatched; no line through them
        for (g in c.gaps) {
            val x0 = x(g.startMs); val x1 = x(g.endMs ?: dur).coerceAtLeast(x0 + 3f)
            drawRect(p.caution.copy(alpha = 0.22f), Offset(x0, 0f), Size(x1 - x0, h))
            clipRect(x0, 0f, x1, h) {
                var hx = x0 - h
                while (hx < x1) { drawLine(p.caution, Offset(hx, h), Offset(hx + h * 0.5f, 0f), strokeWidth = 2f); hx += 10f }
            }
        }
        // the line joins neighbouring samples only: never across a gap or a missing second
        var prev: Pair<ClipSample, Double>? = null
        for (s in c.samples) {
            val v = value(s)
            if (v == null) { prev = null; continue }
            val pr = prev
            if (pr != null && s.offsetMs - pr.first.offsetMs <= SurveyClips.SAMPLE_MS + 600 &&
                c.gaps.none { g -> g.startMs < s.offsetMs && (g.endMs ?: Long.MAX_VALUE) > pr.first.offsetMs }) {
                drawLine(p.accent, Offset(x(pr.first.offsetMs), y(pr.second)), Offset(x(s.offsetMs), y(v)), strokeWidth = 4f)
            } else drawCircle(p.accent, 3.5f, Offset(x(s.offsetMs), y(v)))
            prev = s to v
        }
        val cx = x(cursorMs)
        drawLine(Color.White, Offset(cx, 0f), Offset(cx, h), strokeWidth = 3f)
        drawCircle(Color.White, 8f, Offset(cx, h - 8f))
    }
}

/** One sample's details (frame 36). */
@Composable
private fun SampleDetail(s: ClipSample, name: String, onTimeline: () -> Unit, onExport: () -> Unit) {
    val p = LocalPalette.current
    CenterPanel("Survey records", onTimeline, Modifier.testTag("survey-sample-detail"),
        footer = { TwoButtons("Timeline", "survey-sample-timeline", onTimeline, "Export data", "survey-sample-export", onExport) }) {
        PanelTag(name.uppercase(Locale.US) + " / DATA")
        Text(SurveyClips.clock(s.offsetMs) + String.format(Locale.US, ".%03d", s.offsetMs % 1000) + " · " + (s.position?.let { SurveyStripValues.latLon(it) } ?: "Position missing"),
            color = if (s.position == null) p.caution else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Gap(4.dp)
        InfoRow(DsIcons.Camera, "Camera P / Y / R", (if (s.gimbalPitchSource == "commanded") "≈ " else "") + deg(s.gimbalPitchDeg) + " / " + heading(s.cameraHeadingDeg) + " / " + deg(s.gimbalRollDeg))
        InfoRow(DsIcons.Drone, "Aircraft heading", heading(s.aircraftYawDeg))
        InfoRow(DsIcons.Layers, "Ground elevation", s.groundBelowM?.let { "≈" + Units.ft(it) + " · USGS lidar" } ?: "Unavailable", if (s.groundBelowM != null) p.accent else p.secondary)
        InfoRow(null, "Height", heights(s.heightAboveGroundM, s.heightAboveTakeoffM))
        InfoRow(null, "Zoom", zoom(s.zoomFactor), if (s.zoomFactor == null) p.caution else p.text)
        InfoRow(null, "Time (UTC)", SurveyRecords.isoUtc(s.epochMs).substringAfter('T'))
        if (s.ageMs != null) InfoRow(null, "Telemetry age", "${s.ageMs} ms")
    }
}

// ---------------------------------------------------------------- export (frames 23, 32)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportView(app: AppState, v: SurveyView.Export, busy: Boolean, onCancel: () -> Unit,
                       onShare: (SurveyLog.Format, Boolean) -> Unit, onSave: (SurveyLog.Format, Boolean) -> Unit) {
    val p = LocalPalette.current
    // every export starts private: fresh state each time this view opens
    var format by remember(v) { mutableStateOf(SurveyLog.Format.CSV) }
    var includeLocation by remember(v) { mutableStateOf(false) }
    var asking by remember(v) { mutableStateOf(false) }
    BackHandler(enabled = asking) { asking = false; includeLocation = false }

    if (asking) {
        CenterPanel("Survey location", { asking = false; includeLocation = false }, Modifier.testTag("survey-location-confirm"), footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DsButton("Keep private", null, Modifier.weight(1f).testTag("location-keep-private"), style = BtnStyle.QUIET, width = null) { asking = false; includeLocation = false }
                DsButton("Include in this copy", null, Modifier.weight(1f).testTag("location-include"), style = BtnStyle.ACCENT, width = null) { asking = false; includeLocation = true }
            }
        }) {
            PanelTag("EXPORT / " + v.label)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(DsIcons.Warn, null, Modifier.size(22.dp), tint = p.caution)
                Text("Include aircraft coordinates?", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Gap(6.dp)
            Text("This copy can reveal the site and flight track.", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("Only share it with people you trust. The next export starts private again.", color = p.secondary, fontSize = 12.sp)
        }
        return
    }

    val why = app.survey.unavailable(v.scope, format, includeLocation)
    CenterPanel("Export survey data", onCancel, Modifier.testTag("survey-export"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DsButton("Cancel", null, Modifier.weight(1f).testTag("export-cancel"), style = BtnStyle.QUIET, width = null, onClick = onCancel)
            DsButton(if (busy) "…" else "Share", null, Modifier.weight(1f).testTag("export-share"), enabled = why == null && !busy, width = null) {
                val loc = includeLocation; includeLocation = false; onShare(format, loc)
            }
            DsButton("Save a copy", null, Modifier.weight(1.3f).testTag("export-save"), style = BtnStyle.ACCENT, enabled = why == null && !busy, width = null) {
                val loc = includeLocation; includeLocation = false; onSave(format, loc)
            }
        }
    }) {
        PanelTag(v.label)
        // a chip is as wide as its word and the row wraps, so at a large font "Subtitles" moves to a second row instead of
        // splitting mid-word
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (f in SurveyLog.Format.entries) {
                val off = app.survey.unavailable(v.scope, f, includeLocation) != null
                val on = f == format
                Box(Modifier.widthIn(min = 72.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                    .background(when { on -> p.accent; off -> p.surface; else -> p.raised })
                    .border(1.5.dp, if (on) p.accent else p.border.copy(alpha = if (off) 0.4f else 1f), RoundedCornerShape(8.dp))
                    .clickable(enabled = !off) { format = f }.testTag("export-format-${f.ext}")
                    .semantics { contentDescription = f.label + if (off) ", not available" else if (on) ", chosen" else "" },
                    contentAlignment = Alignment.Center) {
                    Text(f.label, color = when { on -> p.onLight; off -> p.disabledText; else -> p.text }, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        softWrap = false, maxLines = 1, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }
        Gap(8.dp)
        PanelRow(DsIcons.Gps, "Include precise location",
            if (includeLocation) "This copy only: coordinates, home, footprint and file paths" else "Off: no coordinates, home, footprint or file paths",
            modifier = Modifier.testTag("export-location"), checked = includeLocation) {
            if (includeLocation) {
                includeLocation = false
                // a map format can't be made without location
                if (format.needsLocation) format = SurveyLog.Format.CSV
            } else asking = true
        }
        Gap(6.dp)
        if (why != null) Text(why, color = p.caution, fontSize = 12.sp, modifier = Modifier.testTag("export-why"))
        else Text(when {
            format == SurveyLog.Format.ODM_GEO -> "Photo positions for WebODM or OpenDroneMap. Rename it geo.txt and add it with the photos."
            format == SurveyLog.Format.METASHAPE -> "Photo positions for Metashape: Reference pane, Import reference. Heights are above sea level."
            format.needsLocation -> "Map file of the photo and video records, with location."
            else -> "Data only. Original media stays on the aircraft."
        }, color = p.secondary, fontSize = 12.sp)
        val mapNote = when {
            v.scope is SurveyLog.Scope.Clip -> "KML and GeoJSON hold photo and video records; use CSV or JSON for a clip's samples."
            !includeLocation -> "KML and GeoJSON are map files, so they need precise location in the copy."
            else -> null
        }
        if (mapNote != null) Text(mapNote, color = p.secondary, fontSize = 11.sp, modifier = Modifier.testTag("export-map-note"))
    }
}
