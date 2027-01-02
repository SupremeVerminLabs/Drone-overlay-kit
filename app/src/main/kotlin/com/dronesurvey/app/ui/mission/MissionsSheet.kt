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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.fork.OpenMission
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.HoldBar
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionCheck
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.SurfaceLine
import com.dronesurvey.core.SurfaceReview
import com.dronesurvey.core.SurfaceTone
import com.dronesurvey.core.TakeoffCheck
import com.dronesurvey.core.TakeoffChoice
import com.dronesurvey.core.TakeoffShift
import com.dronesurvey.core.TakeoffState
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import com.dronesurvey.core.partLabel
import java.util.Locale
import kotlin.math.abs

/** "Air 2", "Mini 2", or "Unknown" for a plan whose drone this app doesn't know. */
fun shortDrone(m: DroneModel?): String = m?.takeIf { it.known }?.short ?: "Unknown"

fun shortTime(s: Double): String = if (s < 60) String.format(Locale.US, "%.0f s", s) else String.format(Locale.US, "%dm %02ds", (s / 60).toInt(), (s % 60).toInt())

/** The plan's opening climb in plain words, from its own safe start setting (never an assumed height). */
fun safeStartLine(m: Mission): String {
    val safe = m.settings.safeStartM
    val first = m.route.firstOrNull()
    return when {
        safe != null -> "Start with a ${Units.ft(safe)} climb over the launch point."
        first == null -> "The plan has no spots."
        else -> "No safe start climb in this plan: spot 1 is ${Units.ft(first.altM)} above takeoff."
    }
}

/**
 * Pack 07 frames 17-20 and 32-33, 47: the Missions sheet. With nothing open it offers the Windows plan import first, then a
 * new field mission, the demo sample and the last file. With a mission open it is the review: seven estimates in one row,
 * the opening climb, every warning (paged, with a count) and the takeoff check. Nothing here sends anything to the drone:
 * Use as guided route only draws the route, Close mission only clears it from the screen.
 */
@Composable
fun MissionsSheet(
    modifier: Modifier, open: OpenMission?, message: String?, recent: String?, demo: Boolean,
    home: LatLon?, connected: DroneModel?, running: Boolean, session: ScanSession?, sticksActive: Boolean,
    shift: TakeoffShift?, takeoff: TakeoffState,
    onImport: () -> Unit, onNew: () -> Unit, onSample: () -> Unit, onRecent: () -> Unit,
    onUse: () -> Unit, onCloseMission: () -> Unit, onShowRoute: () -> Unit, onEndRoute: () -> Unit, onReviewLeg: () -> Unit,
    onFlyByHand: () -> Unit, onOverride: () -> Unit, onClose: () -> Unit,
    /** Scan from planner: scan the QR code in the planner's Send to phone window (docs/MISSION_TRANSFER.md). */
    onScan: () -> Unit = {},
    /** Models: open a review copy made on the PC (looking only, on the ground). */
    onReview: () -> Unit = {},
    /** The mission library, saved progress and where a run starts (Dronelink-style features). */
    extras: MissionExtrasUi = MissionExtrasUi(),
    /** On the ground (no motors, not landing or going home, fresh state): the scanner and the library open only then (pack 08). */
    grounded: Boolean = true,
    /** The one-tap Start mission card (core/MissionQuickStart.kt): take off if needed, fly to the start and fly it all. */
    onQuick: (() -> Unit)? = null,
    /**
     * Live telemetry for the battery swap walkthrough (pack 13 r2b 13-18). Null where the flight screen doesn't pass it: the
     * walkthrough then shows "unknown" rows from [connected], [grounded] and [home].
     */
    telemetry: Telemetry? = null,
) {
    val m = open?.mission
    // the landed pack for the swap walkthrough, kept while the app runs (cleared in flight, kept through the swap)
    LaunchedEffect(telemetry, open?.progressKey) { open?.let { SwapMemo.update(it.progressKey, telemetry) } }
    // the library list replaces the Missions home until Back; opening a mission from it shows the review
    var showLibrary by remember(m == null) { mutableStateOf(false) }
    // the library is a ground-only screen too: it closes back to the Missions home if the drone takes off
    if (m == null && showLibrary && grounded) {
        MissionLibrarySheet(modifier, extras.library, extras, message, onBack = { showLibrary = false }, onClose = { showLibrary = false; onClose() }, onImport = onImport)
        return
    }
    if (m == null) { MissionsHome(modifier, message, recent, demo, grounded, onImport, onScan, onNew, onSample, onRecent, onClose, extras.library.size, { showLibrary = true }, onReview); return }
    val needsChoice = shift != null && shift.needsDecision && takeoff.choice == TakeoffChoice.NONE
    // kept by mission, not by [open]: that changes when ground heights arrive, and the pilot must stay on the page
    var showPlan by remember(m) { mutableStateOf(false) }
    // pack 08 frames 25 and 54: Start from spot is its own page; it closes if the route starts running some other way
    var startPage by remember(m) { mutableStateOf(false) }
    if (startPage && !running) {
        StartFromSheet(modifier, m, extras.progress, canStart = session == null, onStart = { i -> startPage = false; extras.onStartFrom(i) },
            onBack = { startPage = false }, onClose = { startPage = false; onClose() })
        return
    }
    // pack 13 r2b frames 12-18: the battery swap walkthrough and the coverage review are their own pages, back to the review
    var swapPage by remember(m) { mutableStateOf(false) }
    var coveragePage by remember(m) { mutableStateOf(false) }
    if (swapPage) {
        SwapSheet(modifier, m, open.progressKey, extras.progress, telemetry, connected = connected != null, grounded = grounded, home = home,
            shift = shift, takeoff = takeoff, running = running, session = session,
            onStartFrom = { i -> swapPage = false; extras.onStartFrom(i) }, onShowRoute = { swapPage = false; onShowRoute() },
            onBack = { swapPage = false }, onClose = { swapPage = false; onClose() })
        return
    }
    if (coveragePage) {
        CoverageSheet(modifier, m, extras.progress, canStart = session == null && grounded,
            onStartFrom = { i -> coveragePage = false; extras.onStartFrom(i) }, onBack = { coveragePage = false }, onClose = { coveragePage = false; onClose() })
        return
    }
    // pack 08 frame 15: a mission that just arrived from the planner (checked) and isn't saved yet asks first: open once, or save
    val entry = extras.library.firstOrNull { it.id == open.libraryId }
    if (open.checked && entry?.saved != true && !running && open.progressKey !in ReceivedSeen.keys) {
        ReceivedSheet(modifier, open, home, connected, onOpenOnce = { ReceivedSeen.keys.add(open.progressKey) },
            onSave = { ReceivedSeen.keys.add(open.progressKey); extras.onSaveToLibrary() }, onClose = onClose)
        return
    }
    if (needsChoice && !showPlan) TakeoffMovedSheet(modifier, shift!!, onFlyByHand, onOverride, onPlan = { showPlan = true }, onClose = onClose)
    else PlanReview(modifier, open, message, home, connected, running, session, sticksActive, shift, takeoff,
        onUse, onCloseMission, onShowRoute, onEndRoute, onReviewLeg, onTakeoff = { showPlan = false }, onClose = onClose, x = extras,
        onStartFromPage = { startPage = true }, onQuick = onQuick, onSwapPage = { swapPage = true }, onCoveragePage = { coveragePage = true })
}

/** Received missions already past their first step this session (Open once or Save), so reopening Missions goes to the review. */
private object ReceivedSeen { val keys = androidx.compose.runtime.mutableStateListOf<String>() }

/** The estimates in one row; "Unknown" where the file doesn't say (never zero). */
@Composable
private fun PlanStats(m: Mission, withBatteries: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        MStatCol("Drone", shortDrone(m.drone), Modifier.weight(1f), tag = "plan-drone")
        MStatCol("Spots", "${m.route.size}", Modifier.weight(0.8f), tag = "plan-spots")
        MStatCol("Photos", "${m.photos}", Modifier.weight(0.9f), tag = "plan-photos")
        MStatCol("Distance", Units.distance(m.distanceM), Modifier.weight(1.1f), tag = "plan-distance")
        MStatCol("Highest", m.route.maxOfOrNull { it.altM }?.let { Units.ft(it) } ?: "Unknown", Modifier.weight(1f), tag = "plan-highest")
        MStatCol("Est. time", shortTime(m.appTimeS), Modifier.weight(1.1f), tag = "plan-time")
        if (withBatteries) MStatCol("Batteries", m.estimate?.batteries?.toString() ?: "Unknown", Modifier.weight(1.1f), tag = "plan-batteries")
    }
}

/**
 * Pack 08 frame 15: a checked mission from the planner. Its estimates, "Received from planner · Checked", how many warnings wait
 * in the review, then Open once or Save to library. Both go on to the normal review; neither sends anything to the drone. The
 * check says the file arrived whole; the route's own checks still apply.
 */
@Composable
private fun ReceivedSheet(modifier: Modifier, open: OpenMission, home: LatLon?, connected: DroneModel?, onOpenOnce: () -> Unit, onSave: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val m = open.mission
    val warnings = remember(m, home, connected) { MissionCheck.warnings(m, home, connected) }
    MSheet(m.name, onClose, modifier.testTag("mission-panel"), icon = MIcons.Route, tag = "WINDOWS PLAN",
        footer = {
            MPair(a = { md -> MButton("Open once", md.testTag("received-open-once"), onClick = onOpenOnce) },
                b = { md -> MButton("Save to library", md.testTag("received-save"), kind = MKind.PRIMARY, icon = MIcons.Library, onClick = onSave) })
        }) {
        PlanStats(m, withBatteries = false)
        Gap(4.dp)
        Row(Modifier.testTag("received-checked"), verticalAlignment = Alignment.CenterVertically) {
            Icon(MIcons.Check, null, Modifier.size(20.dp), tint = p.accent)
            Spacer(Modifier.width(8.dp))
            Text("Received from planner · Checked", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("mission-source"))
        }
        // Only a Wi-Fi download keeps the planner's file byte for byte; a QR code's mission is rewritten (DSQ2), so its hash differs.
        val match = remember(open.sha256, open.wifiLink) { if (open.wifiLink) com.dronesurvey.core.MissionTransfer.matchCode(open.sha256) else "" }
        if (match.isNotEmpty()) {
            Gap(4.dp)
            Text("Match code $match · the planner's window shows the same digits for this file", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("received-match"))
        }
        Gap(6.dp)
        if (warnings.isNotEmpty()) Box(Modifier.clickable(onClick = onOpenOnce).testTag("received-warnings")) {
            MNote("${warnings.size} warning${if (warnings.size == 1) "" else "s"} · Review all warnings", tone = MTone.CAUTION)
        } else MNote("Heights above planned takeoff", safeStartLine(m), icon = MIcons.Profile)
        Gap(6.dp)
        Text("The file check passed. Every route check, the takeoff check and the safe start climb still apply in the review.", color = p.secondary, fontSize = 12.sp)
    }
}

/**
 * Pack 08 frames 01-02: the Missions home. On the ground the planner QR scan comes first, then the Windows plan import and a new
 * field mission, then the library and the demo sample. In flight the scanner and the library stay closed (ground-only screens);
 * the scan tile says so in amber and the library shows as locked. Nothing here sends anything to the drone.
 */
@Composable
private fun MissionsHome(modifier: Modifier, message: String?, recent: String?, demo: Boolean, grounded: Boolean,
                         onImport: () -> Unit, onScan: () -> Unit, onNew: () -> Unit, onSample: () -> Unit, onRecent: () -> Unit, onClose: () -> Unit,
                         libraryCount: Int = 0, onLibrary: () -> Unit = {}, onReview: () -> Unit = {}) {
    val p = LocalPalette.current
    MSheet("Missions", onClose, modifier.testTag("mission-panel"), icon = MIcons.Missions, tag = if (grounded) "ON THIS PHONE" else "IN FLIGHT") {
        if (message != null) { MNote(message, tone = MTone.CAUTION, modifier = Modifier.testTag("mission-message")); Gap(8.dp) }
        if (grounded) MTile(MIcons.Qr, "Scan planner QR", "Use the phone camera. No internet required.", Modifier.fillMaxWidth().testTag("mission-scan"),
            accent = true, chevron = true, onClick = onScan)
        else Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(8.dp)).background(MColors.overrideTrack.copy(alpha = 0.55f))
            .border(1.5.dp, p.caution, RoundedCornerShape(8.dp)).clickable(onClick = onScan).padding(horizontal = 14.dp, vertical = 8.dp).testTag("mission-scan"),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(MIcons.Qr, null, Modifier.size(26.dp), tint = p.caution)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                com.dronesurvey.app.ui.CutText("Scan a planner QR on the ground", color = p.caution, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("The scanner and library stay closed during flight.", color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Gap(10.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MButton("Import plan", Modifier.weight(1f).testTag("mission-pick"), icon = MIcons.Import, onClick = onImport)
            MButton("New field mission", Modifier.weight(1f).testTag("mission-new"), icon = MIcons.Plus, onClick = onNew)
        }
        Gap(8.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (grounded) MButton("Mission library", Modifier.weight(1f).testTag("mission-library"), icon = MIcons.Library,
                sub = if (libraryCount > 0) "$libraryCount on this phone" else null, onClick = onLibrary)
            else MButton("Library locked", Modifier.weight(1f).testTag("mission-library-locked"), icon = MIcons.Lock, enabled = false) {}
            if (demo) MButton("Demo sample", Modifier.weight(1f).testTag("mission-sample"), icon = MIcons.Play, onClick = onSample)
        }
        Gap(8.dp)
        MTile(MIcons.Cube, "Models", "Open a review copy made on the PC to look at points and ground. Flies nothing.",
            Modifier.fillMaxWidth().testTag("mission-models"), chevron = true, onClick = onReview)
        if (recent != null) {
            Gap(6.dp)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onRecent).padding(horizontal = 6.dp)
                .testTag("mission-recent"), verticalAlignment = Alignment.CenterVertically) {
                Icon(MIcons.Clock, null, Modifier.size(20.dp), tint = p.secondary)
                Spacer(Modifier.width(10.dp))
                Text("Recent", color = p.secondary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(18.dp))
                com.dronesurvey.app.ui.CutText(recent, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Icon(MIcons.Right, null, Modifier.size(20.dp), tint = p.text)
            }
        }
    }
}

@Composable
private fun PlanReview(
    modifier: Modifier, open: OpenMission, message: String?, home: LatLon?, connected: DroneModel?, running: Boolean, session: ScanSession?,
    sticksActive: Boolean, shift: TakeoffShift?, takeoff: TakeoffState,
    onUse: () -> Unit, onCloseMission: () -> Unit, onShowRoute: () -> Unit, onEndRoute: () -> Unit, onReviewLeg: () -> Unit,
    onTakeoff: () -> Unit, onClose: () -> Unit, x: MissionExtrasUi = MissionExtrasUi(), onStartFromPage: () -> Unit = {},
    onQuick: (() -> Unit)? = null, onSwapPage: () -> Unit = {}, onCoveragePage: () -> Unit = {},
) {
    val p = LocalPalette.current
    val m = open.mission
    val entry = x.library.firstOrNull { it.id == open.libraryId }
    val resume = com.dronesurvey.core.MissionResume.resumeWords(x.progress)
    val field = m.createdBy?.startsWith("DroneSurvey app") == true
    val warnings = remember(m, home, connected) { MissionCheck.warnings(m, home, connected) }
    MSheet(m.name, onClose, modifier.testTag("mission-panel"), icon = MIcons.Route,
        tag = if (running) "ROUTE RUNNING" else if (field) "FIELD MISSION" else "WINDOWS PLAN",
        footer = {
            if (running) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MButton("End route", Modifier.weight(1f).testTag("mission-end"), enabled = !sticksActive, onClick = onEndRoute)
                MButton("Review leg", Modifier.weight(1f).testTag("mission-leg"), kind = MKind.OUTLINE, icon = MIcons.Profile, onClick = onReviewLeg)
                MButton("Show route", Modifier.weight(1f).testTag("mission-show"), kind = MKind.PRIMARY, icon = MIcons.Route, onClick = onShowRoute)
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MButton(if (onQuick != null) "Close" else "Close mission", Modifier.weight(if (onQuick != null) 0.8f else 1f).testTag("mission-close"), onClick = onCloseMission)
                // with saved progress the guided route carries on from it; Start from spot and the parts are in the review
                MButton(resume ?: (if (onQuick != null) "Guided route" else "Use as guided route"), Modifier.weight(if (onQuick != null) 1.3f else 1.6f).testTag("mission-start"),
                    kind = if (onQuick != null) MKind.OUTLINE else MKind.PRIMARY, icon = MIcons.Route,
                    enabled = session == null && (x.wiresAccepted || !com.dronesurvey.core.PowerLineReview.needsAcceptance(m)), onClick = onUse)
                // one tap to the Start mission card: it takes off if needed, flies to the start and flies it all
                if (onQuick != null) MButton("Start mission", Modifier.weight(1.4f).testTag("mission-quick"), kind = MKind.PRIMARY, icon = MIcons.Play,
                    enabled = session == null, onClick = onQuick)
            }
        }) {
        // the seven estimates in one row; "Unknown" where the file doesn't say (never zero)
        PlanStats(m, withBatteries = true)
        Gap(6.dp)
        if (running && session != null) {
            MNote("${session.doneCount} of ${session.total} spots done", session.targetSpot?.let { s ->
                "Next: spot ${s.index + 1}" + (m.partLabel(s.index)?.let { " · $it" } ?: "") + " · ${Units.ft(s.heightM)} above takeoff" +
                    (m.route.getOrNull(s.index)?.let { " · ${it.actionsLabel}" } ?: "") },
                tone = MTone.OK, icon = MIcons.Route)
            Gap(6.dp)
        }
        // not one of the warnings: it can't be accepted
        open.groundProblem?.let { SurfaceNote(listOf(SurfaceLine(it, SurfaceTone.DANGER)), tag = "plan-ground", linePrefix = "ground-line"); Gap(6.dp) }
        if (warnings.isEmpty()) MNote("Heights above planned takeoff", safeStartLine(m), icon = MIcons.Profile, modifier = Modifier.testTag("plan-safe-start"))
        else {
            WarningPager(warnings)
            Gap(6.dp)
            MNote("Heights above planned takeoff", safeStartLine(m), icon = MIcons.Profile, modifier = Modifier.testTag("plan-safe-start"))
        }
        // above-obstacles plans: what the heights were set from, how old it is, and what it can miss (flying is unchanged)
        val surface = remember(m) { SurfaceReview.lines(m, java.time.LocalDate.now().year) }
        if (surface.isNotEmpty()) { Gap(6.dp); SurfaceNote(surface) }
        // power line crossings the planner worked out (over, under or not planned), read only (docs/POWER_LINES.md)
        val wires = remember(m) { com.dronesurvey.core.PowerLineReview.lines(m) }
        if (wires.isNotEmpty()) { Gap(6.dp); SurfaceNote(wires, tag = "plan-power-lines", linePrefix = "power-line") }
        val wiresNeedOk = remember(m) { com.dronesurvey.core.PowerLineReview.needsAcceptance(m) }
        // keyed on the mission so a half-filled tick and word never carry over to another one
        if (wiresNeedOk && !running) { Gap(6.dp); androidx.compose.runtime.key(m) { WireAcceptance(x.wiresAccepted, x.onAcceptWires) } }
        Gap(6.dp)
        TakeoffStatus(shift, takeoff, onTakeoff)
        // pack 13 r2b: battery swap walkthrough and coverage review, once something is counted (or the route runs)
        if (running || (x.progress?.doneCount ?: 0) > 0) {
            Gap(6.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MButton("Battery swap", Modifier.weight(1f).testTag("mission-swap"), kind = MKind.OUTLINE, icon = com.dronesurvey.app.ui.FlightIcons.Swap,
                    sub = "Land, swap, check, resume", onClick = onSwapPage)
                MButton("Coverage review", Modifier.weight(1f).testTag("mission-coverage"), kind = MKind.OUTLINE, icon = com.dronesurvey.app.ui.FlightIcons.Coverage,
                    sub = com.dronesurvey.core.SwapWalk.coverage(m.route.size, x.progress).headline, onClick = onCoveragePage)
            }
        }
        // under the warnings and the takeoff check: saved progress, parts, start from a spot, then where the file came from
        if (!running) { Gap(6.dp); RunChoices(m, x, canStart = session == null, onStartFromPage = onStartFromPage) }
        Gap(4.dp)
        // where the file came from ("Received from planner · checked") and whether it's kept in the library
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (open.checked || entry?.saved == true) { Icon(MIcons.Check, null, Modifier.size(18.dp), tint = p.accent); Spacer(Modifier.width(6.dp)) }
            Text(open.sourceWords + if (entry?.saved == true) " · saved in library" else "", color = if (open.checked) p.accent else p.secondary,
                fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).testTag("mission-source"))
            if (entry?.saved != true) MButton("Save to library", Modifier.testTag("mission-save-lib"), kind = MKind.OUTLINE, icon = MIcons.Library, onClick = x.onSaveToLibrary)
        }
        if (message != null) { Gap(6.dp); Text(message, color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("mission-message")) }
        if (session != null && !running) {
            Gap(6.dp)
            Text("A scan is running. End it in Scan an area before using this mission.", color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Gap(6.dp)
        Text("From ${open.fileName}" + (m.createdBy?.let { " · $it" } ?: "") +
            (m.estimate?.flightTimeS?.let { " · planner's time ${shortTime(it)}" } ?: "") + " · Est. time is this app's leg time at its own speeds.",
            color = p.secondary, fontSize = 11.sp, maxLines = 3)
    }
}

/**
 * An above-obstacles plan's heights: the first line is the headline, then one line per source, cautions and the limits
 * line. Unknown or assumed heights get their own "?" badge and word, never the OK (green) look.
 */
@Composable
private fun SurfaceNote(lines: List<SurfaceLine>, tag: String = "plan-surface", linePrefix: String = "surface-line") {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f))
        .border(1.dp, p.caution, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp).testTag(tag)) {
        lines.forEachIndexed { i, l ->
            // A danger line (a power line bypass) sits on the darkest panel colour with a red edge, so its red text keeps
            // at least 4.5:1 contrast (rec on base: 5.3:1 by day, 6.1:1 in bright sun and at night).
            val danger = l.tone == SurfaceTone.DANGER
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)
                .then(if (danger) Modifier.clip(RoundedCornerShape(6.dp)).background(p.base).border(1.dp, p.rec, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 4.dp) else Modifier)
                .testTag("$linePrefix-$i"), verticalAlignment = Alignment.Top) {
                when (l.tone) {
                    SurfaceTone.UNKNOWN -> Box(Modifier.size(18.dp).clip(RoundedCornerShape(9.dp)).border(1.5.dp, p.caution, RoundedCornerShape(9.dp)),
                        contentAlignment = Alignment.Center) { Text("?", color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    SurfaceTone.CAUTION -> Icon(MIcons.Triangle, null, Modifier.size(18.dp), tint = p.caution)
                    SurfaceTone.DANGER -> Icon(MIcons.Triangle, null, Modifier.size(18.dp), tint = p.rec)
                    SurfaceTone.INFO -> Icon(MIcons.Profile, null, Modifier.size(18.dp), tint = if (i == 0) p.text else p.secondary)
                }
                Spacer(Modifier.width(8.dp))
                Text(if (l.tone == SurfaceTone.UNKNOWN) "Unknown · ${l.text}" else l.text,
                    color = when (l.tone) { SurfaceTone.INFO -> p.text; SurfaceTone.DANGER -> p.rec; else -> p.caution },
                    fontSize = if (i == 0) 14.sp else 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Every warning, one page at a time with a visible count, so none is hidden behind another (frame 20). */
@Composable
private fun WarningPager(warnings: List<String>) {
    val p = LocalPalette.current
    var page by remember(warnings) { mutableIntStateOf(0) }
    // accepted: folded to one line until the plan's warnings change (another file, or the drone's home point moved)
    var accepted by remember(warnings) { mutableStateOf(false) }
    if (accepted) {
        MNote("${warnings.size} warning${if (warnings.size == 1) "" else "s"} accepted", "Tap Show to read them again.", Modifier.testTag("mission-warnings-accepted"),
            tone = MTone.INFO, icon = MIcons.Triangle, trailing = { MButton("Show", Modifier.testTag("warn-show"), kind = MKind.OUTLINE) { accepted = false } })
        return
    }
    val i = page.coerceIn(0, warnings.size - 1)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MColors.overrideTrack.copy(alpha = 0.55f))
        .border(1.dp, p.caution, RoundedCornerShape(8.dp)).padding(start = 12.dp, top = 6.dp, bottom = 6.dp).testTag("mission-warnings"),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(MIcons.Triangle, null, Modifier.size(20.dp), tint = p.caution)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("${warnings.size} warning${if (warnings.size == 1) "" else "s"}" + if (warnings.size > 1) " · ${i + 1} of ${warnings.size}" else "",
                color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("warn-count"))
            Text(warnings[i], color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("warn-text"))
        }
        if (warnings.size > 1) Column {
            MIconButton(DsIcons.Up, "Previous warning", Modifier.testTag("warn-prev"), enabled = i > 0) { page = i - 1 }
            MIconButton(DsIcons.Down, "Next warning", Modifier.testTag("warn-next"), enabled = i < warnings.size - 1) { page = i + 1 }
        }
        MButton(if (warnings.size == 1) "Accept" else "Accept all", Modifier.padding(horizontal = 6.dp).testTag("warn-accept"), kind = MKind.OUTLINE) { accepted = true }
    }
}

/** Where the takeoff check stands, under the plan (the decision itself is its own page). */
@Composable
private fun TakeoffStatus(shift: TakeoffShift?, st: TakeoffState, onTakeoff: () -> Unit) {
    val p = LocalPalette.current
    when {
        shift == null -> Text("The takeoff can't be checked until the drone reports its home point or, on the ground, its position. Automated legs wait for it.",
            color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("takeoff-unknown"))
        st.choice == TakeoffChoice.OVERRIDE -> MNote("Takeoff check overridden", "Heights used as planned. ${TakeoffCheck.overrideWarning(shift)} " +
            "Each leg still needs its own review and hold.", tone = MTone.CAUTION, modifier = Modifier.testTag("takeoff-overridden"))
        st.choice == TakeoffChoice.FLY_TO_FIRST && st.confirmed -> MNote("Reached spot 1 by hand",
            "Heights moved ${if (st.offsetM >= 0) "up" else "down"} ${Units.ft(abs(st.offsetM))} to match the ground; later legs are measured from here.",
            tone = MTone.OK, modifier = Modifier.testTag("takeoff-confirmed"))
        st.choice == TakeoffChoice.FLY_TO_FIRST -> MNote("Fly by hand to spot 1", "Automated legs stay locked until the drone has held spot 1 for 2 seconds.",
            icon = MIcons.Hand, tone = MTone.CAUTION)
        shift.needsDecision -> Box(Modifier.clickable(onClick = onTakeoff).testTag("takeoff-open")) {
            MNote("Takeoff moved · legs locked", "Choose: fly by hand to spot 1, or override the check.", tone = MTone.CAUTION, icon = MIcons.Lock,
                trailing = { Icon(MIcons.Right, null, Modifier.size(20.dp), tint = p.text) })
        }
        else -> {}
    }
}

/** Frame 32-33: the takeoff isn't where the plan expects. Fly by hand to spot 1, or a deliberate hold to override this one check. */
@Composable
private fun TakeoffMovedSheet(modifier: Modifier, shift: TakeoffShift, onFlyByHand: () -> Unit, onOverride: () -> Unit, onPlan: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val gd = shift.groundDiffM
    val headline = when {
        gd != null && abs(gd) >= 0.5 -> "You took off ${Units.ft(abs(gd))} ${if (gd < 0) "lower" else "higher"} than planned."
        else -> "You took off ${Units.ft(shift.horizontalM)} from the planned takeoff."
    }
    val sub = when {
        gd == null -> "The ground height difference isn't known, so the route's real height can't be worked out."
        abs(gd) >= 0.5 -> "The same relative heights put the route ${Units.ft(abs(gd))} ${if (gd < 0) "lower" else "higher"}."
        else -> "Same ground height, ${Units.ft(shift.horizontalM)} away."
    }
    MSheet("Takeoff moved", onClose, modifier.testTag("mission-panel"), icon = MIcons.Lock, tag = "LEGS LOCKED", tagColor = p.accent) {
        Column(Modifier.fillMaxWidth().testTag("takeoff-decision")) {
            Text(headline, color = p.caution, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Gap(8.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // option A: fly by hand, nothing is sent
                Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(MColors.selected).border(1.5.dp, p.accent, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(MIcons.Hand, null, Modifier.size(20.dp), tint = p.accent); Spacer(Modifier.width(8.dp))
                        Text("Fly by hand", color = p.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("Go to spot 1 manually", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Gap(4.dp)
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.accent.copy(alpha = 0.5f)))
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onFlyByHand).testTag("takeoff-fly-first"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Text("Show guidance", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(6.dp)); Icon(MIcons.Right, null, Modifier.size(18.dp), tint = p.accent)
                    }
                }
                // option B: a deliberate hold (release cancels); the existing 1.5 s gate. Not offered under a power line.
                if (shift.underWire) Text(TakeoffCheck.UNDER_WIRE_NO_OVERRIDE, Modifier.weight(1f).testTag("takeoff-no-override"), color = p.caution, fontSize = 12.sp)
                else Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(MColors.overrideTrack.copy(alpha = 0.7f)).border(1.5.dp, p.caution, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(MIcons.Triangle, null, Modifier.size(20.dp), tint = p.caution); Spacer(Modifier.width(8.dp))
                        Text("Override check", color = p.caution, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("Use heights as planned", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Gap(4.dp)
                    val gate = remember { HoldGate(1500L) }
                    HoldBar("Hold 1.5 s to override", gate, shift.ref, Modifier.fillMaxWidth().testTag("takeoff-override")) { onOverride(); gate.result(null) }
                }
            }
            Gap(8.dp)
            Text(TakeoffCheck.message(shift), color = p.secondary, fontSize = 12.sp, modifier = Modifier.testTag("takeoff-message"))
            Gap(4.dp)
            Text("Override: ${TakeoffCheck.overrideWarning(shift)} It's written in the run log. ${TakeoffCheck.OVERRIDE_SCOPE}", color = p.secondary, fontSize = 11.sp)
            Gap(4.dp)
            Row(Modifier.heightIn(min = 48.dp).clickable(onClick = onPlan).padding(end = 12.dp).testTag("takeoff-plan"), verticalAlignment = Alignment.CenterVertically) {
                Icon(MIcons.Left, null, Modifier.size(18.dp), tint = p.accent); Spacer(Modifier.width(6.dp))
                Text("See the plan", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
