package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.core.CoordFormat
import com.dronesurvey.core.CoordMode
import com.dronesurvey.core.SurveyMode
import com.dronesurvey.core.format

/** The survey tools Full survey mode's Tools tab opens; the flying screen opens each one's own panel. */
enum class SurveyTool { MEASURE, RECORDS, FIELD_CHECK, INSPECT, LOGGING, VOICE, BY_DISTANCE,
    /** Pages inside Full survey mode itself. */
    GCP, NAV, SITES, PDF, TESTS }

/** Tools that open as a page inside the Full survey mode panel. */
private val INNER_PAGES = setOf(SurveyTool.GCP, SurveyTool.NAV, SurveyTool.SITES, SurveyTool.PDF, SurveyTool.TESTS)

/** The Full survey mode panel's tabs, in order. */
enum class FullSurveyTab(val label: String) { TOOLS("Tools"), JOB("Job"), TAGS("Tags"), PLACES("Places"), GUIDE("Revisit") }

/**
 * Full survey mode (Menu › Missions › Full survey mode): every survey tool in one place, plus FieldSurveyCamera's survey info
 * (project, job number, surveyor, organisation, with photo numbers P-001 and on), sticky field tags for the next captures
 * and the way places are written (decimal, DMS, DDM, UTM, MGRS / USNG, Maidenhead). Everything here is the phone's own
 * bookkeeping: nothing is sent to the drone, and the drone's own files are untouched.
 */
@Composable
fun FullSurveyPanel(modifier: Modifier, app: AppState, start: FullSurveyTab = FullSurveyTab.TOOLS, canMeasure: Boolean = false, grabbing: Boolean = false, toast: (String) -> Unit = {}, onOpen: (SurveyTool) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val s by app.surveyMode.state.collectAsState()
    var tab by remember { mutableStateOf(start) }
    // a page of its own inside the panel (control points, nav calculator); Back returns to the tabs
    var page by remember { mutableStateOf<SurveyTool?>(null) }
    androidx.activity.compose.BackHandler(enabled = page != null) { page = null }
    val pageNow = page
    if (pageNow != null) {
        val title = when (pageNow) {
            SurveyTool.GCP -> "Ground control points"; SurveyTool.SITES -> "Sites"; SurveyTool.PDF -> "Survey PDF"; SurveyTool.TESTS -> "Flight tests"
            else -> "Nav calculator"
        }
        CenterPanel(title, { page = null }, modifier.imePadding().testTag("fs-page-${pageNow.name.lowercase()}")) {
            when (pageNow) {
                SurveyTool.GCP -> GcpPage(app, toast); SurveyTool.SITES -> SitesPage(app, toast); SurveyTool.PDF -> PdfPage(app, toast)
                SurveyTool.TESTS -> FlightTestsPage(app, toast)
                else -> NavPage(app, toast)
            }
        }
        return
    }
    CenterPanel("Full survey mode", onClose, modifier.imePadding().testTag("full-survey"), tag = s.job.project.ifBlank { null }?.uppercase()?.take(22), pageKey = tab) {
        Row(Modifier.panelTop(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (t in FullSurveyTab.entries) {
                val on = tab == t
                Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.6f))
                    .selectable(selected = on, role = Role.Tab) { tab = t }.testTag("fs-tab-${t.name.lowercase()}").padding(4.dp),
                    contentAlignment = Alignment.Center) {
                    // shrinks first, so a one-word name isn't broken mid-word; only then wraps, never cut with "…"
                    FitText(t.label, if (on) p.onLight else p.text, 13f, align = TextAlign.Center, wrap = true)
                }
            }
        }
        Gap(10.dp)
        when (tab) {
            FullSurveyTab.TOOLS -> ToolsTab(app, canMeasure, grabbing) { t -> if (t in INNER_PAGES) page = t else onOpen(t) }
            FullSurveyTab.JOB -> JobTab(app)
            FullSurveyTab.TAGS -> TagsTab(app)
            FullSurveyTab.PLACES -> PlacesTab(app)
            FullSurveyTab.GUIDE -> GuideTab(app)
        }
    }
}

@Composable
private fun ToolsTab(app: AppState, canMeasure: Boolean, grabbing: Boolean, onOpen: (SurveyTool) -> Unit) {
    val s by app.surveyMode.state.collectAsState()
    val records by app.survey.records.collectAsState()
    val inspect by app.inspections.notes.collectAsState()
    val photos = records.count { it.kind == com.dronesurvey.core.CaptureKind.PHOTO }
    val line = listOfNotNull(s.job.summary().ifBlank { null }, s.stickyTags.takeIf { it.isNotEmpty() }?.joinToString(", ") { "#$it" })
        .joinToString(" · ").ifBlank { "No job or tags set: photos are logged as usual." }
    Text(line, color = LocalPalette.current.secondary, fontSize = 12.sp, modifier = Modifier.testTag("fs-summary"))
    Gap(8.dp)
    val first by app.surveyMode.firstView.collectAsState()
    val night = app.surveyMode.night.collectAsState().value && !app.settings.settings.collectAsState().value.brightSun
    data class ToolRow(val icon: ImageVector?, val title: String, val sub: String, val tag: String, val enabled: Boolean = true, val checked: Boolean? = null, val onClick: () -> Unit)
    val rows = listOf(
        ToolRow(DsIcons.Camera, "Measure on picture", when {
            grabbing -> "Taking the picture…"
            !canMeasure -> "Needs the live picture"
            first != null -> "First view saved · freeze the second"
            else -> "Freeze the picture: height, distance, two-view fix"
        }, "fs-tool-measure", enabled = canMeasure) { onOpen(SurveyTool.MEASURE) },
    ) + listOf(
        Triple(SurveyTool.RECORDS, "Survey records", if (photos == 0) "Where each photo was taken; search by number or tag" else "$photos photos · search by number or tag"),
        Triple(SurveyTool.FIELD_CHECK, "Field check", "After landing: blur and coverage gaps"),
        Triple(SurveyTool.SITES, "Sites", app.sites.sites.value.size.let { if (it == 0) "Group a place's photos over visits; mine form" else "$it site${if (it == 1) "" else "s"}" }),
        Triple(SurveyTool.PDF, "Survey PDF", "Cover, plan of photo spots, index, sheets, sites"),
        Triple(SurveyTool.GCP, "Ground control points", app.controlPoints.points.value.size.let { if (it == 0) "Stand on each marker: phone GPS averaged" else "$it saved · share points.txt" }),
        Triple(SurveyTool.NAV, "Nav calculator", "Distance, bearing and slope between places"),
        Triple(SurveyTool.INSPECT, "Inspection notes", if (inspect.isEmpty()) "Box problems on a still, share a report" else "${inspect.size} marked · report"),
        Triple(SurveyTool.LOGGING, "Survey logging", "What is saved for each photo and clip"),
        Triple(SurveyTool.VOICE, "Voice notes", "Hold Note on the flying screen; play them in KML / KMZ files"),
        Triple(SurveyTool.BY_DISTANCE, "Photos by distance", "Fly a scan's lines by hand: the camera button on its route bar"),
    ).map { (tool, title, sub) -> ToolRow(null, title, sub, "fs-tool-${tool.name.lowercase()}") { onOpen(tool) } } + listOf(
        // also in Menu › Settings, beside Bright-sun colours; turning it on turns Bright-sun off
        ToolRow(DsIcons.Sun, "Night colours", "Red on black for the whole app", "fs-night", checked = night) { setNightColours(app, !night) },
        ToolRow(DsIcons.Checklist, "Flight tests", "Tick off FLIGHT_TESTS.md's checks, share the results", "fs-tool-tests") { onOpen(SurveyTool.TESTS) },
    )
    // two to a line, so the thirteen tools read in a few pages at large text (Vermin, Jan 1: no scrolling to see a module)
    PanelPairs(rows.size, gap = 6.dp) { i ->
        val r = rows[i]
        PanelRow(r.icon, r.title, r.sub, Modifier.weight(1f).testTag(r.tag), checked = r.checked, enabled = r.enabled, onClick = r.onClick)
    }
    Text("Tap to locate: press and hold a spot on the live picture to pin it in My spots.", color = LocalPalette.current.secondary, fontSize = 12.sp)
}

@Composable
private fun JobTab(app: AppState) {
    val p = LocalPalette.current
    val s by app.surveyMode.state.collectAsState()
    val records by app.survey.records.collectAsState()
    // typed text is kept here and saved tidied, so trailing spaces don't vanish while typing
    var project by remember { mutableStateOf(s.job.project) }
    var job by remember { mutableStateOf(s.job.jobNumber) }
    var surveyor by remember { mutableStateOf(s.job.surveyor) }
    var org by remember { mutableStateOf(s.job.organisation) }
    fun save() = app.surveyMode.setJob(com.dronesurvey.core.SurveyJob(project, job, surveyor, org))
    Text(if (s.job.isEmpty) "Fill in a project and each new photo is numbered P-001, P-002... and carries these lines into the survey records and exports."
        else "Next photo: " + SurveyMode.label(SurveyMode.nextNumber(records, s.job.project)) + " in " + s.job.project.ifBlank { "this job" },
        color = if (s.job.isEmpty) p.secondary else p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("fs-next-number"))
    Gap(6.dp)
    val fields = listOf<Triple<String, String, (String) -> Unit>>(
        Triple("Project", project, { v: String -> project = v }), Triple("Job number", job, { v: String -> job = v }),
        Triple("Surveyor", surveyor, { v: String -> surveyor = v }), Triple("Organisation", org, { v: String -> org = v }),
    )
    PanelPairs(fields.size, gap = 4.dp) { i ->
        val (label, value, set) = fields[i]
        OutlinedTextField(value, { set(it.take(com.dronesurvey.core.SurveyJob.MAX)); save() }, Modifier.weight(1f).testTag("fs-job-" + label.lowercase().replace(' ', '-')),
            singleLine = true, label = { Text(label) })
    }
    Text("Numbers count up per project and are never reused. Videos and clips get the lines but no number.", color = p.secondary, fontSize = 12.sp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagsTab(app: AppState) {
    val p = LocalPalette.current
    val s by app.surveyMode.state.collectAsState()
    val records by app.survey.records.collectAsState()
    val used = remember(records) { SurveyMode.tagCounts(records).toMap() }
    var typed by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf(false) }
    Text(if (s.stickyTags.isEmpty()) "Tap a tag to stick it on: every photo and video taken while it's lit carries it."
        else "On for the next captures: " + s.stickyTags.joinToString(", ") { "#$it" },
        color = if (s.stickyTags.isEmpty()) p.secondary else p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("fs-sticky"))
    Gap(8.dp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (t in s.tags) {
            val on = t in s.stickyTags
            val n = used[t]
            Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.6f))
                .border(1.dp, if (removing) p.caution else p.border, RoundedCornerShape(22.dp))
                .clickable { if (removing) app.surveyMode.removeTag(t) else app.surveyMode.toggleSticky(t) }
                .semantics { contentDescription = (if (removing) "Remove tag " else if (on) "Tag on: " else "Tag off: ") + t }
                .testTag("fs-tag-$t").padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                Text("#$t" + (n?.let { " · $it" } ?: ""), color = if (on) p.onLight else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
    Gap(8.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(typed, { typed = it.take(SurveyMode.TAG_MAX) }, Modifier.weight(1f).testTag("fs-tag-new"), singleLine = true, label = { Text("New tag") })
        DsButton("Add", DsIcons.Plus, Modifier.testTag("fs-tag-add"), enabled = SurveyMode.normTag(typed) != null, width = null) {
            if (app.surveyMode.addTag(typed)) typed = ""
        }
    }
    Gap(6.dp)
    Text(if (removing) "Tap a tag to remove it from the chips (photos keep theirs). Tap here when done." else "Remove tags…",
        color = if (removing) p.caution else p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clickable { removing = !removing }.padding(vertical = 8.dp).testTag("fs-tag-remove"))
}

@Composable
private fun PlacesTab(app: AppState) {
    val p = LocalPalette.current
    val s by app.surveyMode.state.collectAsState()
    val t by app.telemetry.collectAsState()
    val phone by app.phoneGps.fix.collectAsState()
    val here = t.position?.takeIf { it.valid } ?: phone?.position
    Text("How places are written in the survey records, tap to locate and inspection notes. Exports keep decimal degrees.",
        color = p.secondary, fontSize = 12.sp)
    Gap(6.dp)
    val modes = CoordMode.entries
    PanelPairs(modes.size, gap = 6.dp) { i ->
        val m = modes[i]
        PanelRow(null, m.label, here?.let { CoordFormat.format(m, it) } ?: "Example: " + CoordFormat.format(m, 38.9071, -120.8388),
            Modifier.weight(1f).testTag("fs-coord-${m.id}"), checked = s.coordMode == m) { app.surveyMode.setCoordMode(m) }
    }
    Text("UTM and MGRS use the standard zones and switch to decimal degrees near the poles (beyond 84° N and 80° S).",
        color = p.secondary, fontSize = 12.sp)
}
