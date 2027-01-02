package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.dronesurvey.app.fork.QuickView
import com.dronesurvey.app.fork.StartRecord
import com.dronesurvey.app.ui.StartDiagnosticNote
import com.dronesurvey.app.ui.StartDiagnosticPage
import com.dronesurvey.app.ui.startClock
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.HoldBar
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.FlightFeel
import com.dronesurvey.core.HoldEvent
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.HoldRecord
import com.dronesurvey.core.MissionStartup
import com.dronesurvey.core.StartupFacts
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionQuickStart
import com.dronesurvey.core.MissionResume
import com.dronesurvey.core.MissionRoute
import com.dronesurvey.core.MissionProgress
import com.dronesurvey.core.QuickStartPlan
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.TakeoffCheck
import com.dronesurvey.core.TakeoffShift
import com.dronesurvey.core.TakeoffState
import com.dronesurvey.core.Units

/**
 * The card's numbers for the open [m]: from the running route when there is one, else from where a fresh run would start
 * (saved progress, a safe start first), with heights moved the way the takeoff check will move them.
 */
fun quickPlan(m: Mission, session: ScanSession?, running: Boolean, progress: MissionProgress?, shift: TakeoffShift?, takeoff: TakeoffState,
              t: Telemetry, topMs: Double, feel: FlightFeel): QuickStartPlan {
    val (spots, from) = if (running && session != null) session.plan.spots to (session.targetSpot?.index ?: session.total) else {
        // a run not started yet: the approach flies option A of the takeoff check for you, so heights follow a known ground difference
        val offset = if (shift != null && shift.needsDecision && takeoff.choice == com.dronesurvey.core.TakeoffChoice.NONE) shift.offsetM else TakeoffCheck.offsetM(takeoff, shift)
        MissionRoute.spots(m, offset) to MissionResume.plan(m, MissionResume.resumeFrom(progress), progress).target
    }
    val missionS = if (from < m.route.size) m.timeS(topMs, feel, from = from) else 0.0
    return MissionQuickStart.plan(spots, from, m.settings.safeStartM, t, missionS, topMs, feel)
}

/** "Start mission" over the flight screen: a mission is open and nothing is flying it yet. */
@Composable
fun QuickStartChip(modifier: Modifier, plan: QuickStartPlan, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.96f)).border(1.5.dp, p.accent, RoundedCornerShape(8.dp))
        .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp).testTag("quick-chip"), verticalAlignment = Alignment.CenterVertically) {
        Icon(MIcons.Play, null, Modifier.size(24.dp), tint = p.accent)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Start mission", color = p.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(if (plan.blockers.isEmpty()) "Start is ${Units.distance(plan.distanceM)} away · ${shortTime(plan.totalTimeS)}" else plan.blockers.first(),
                color = if (plan.blockers.isEmpty()) p.text else p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        }
        Icon(MIcons.Right, null, Modifier.size(20.dp), tint = p.text)
    }
}

/**
 * The one confirm card: mission name, distance to its start, the height it climbs to, speed, time and battery, every blocker and
 * warning folded in, then one hold. Holding accepts the warnings shown; a blocker keeps the hold off.
 */
@Composable
fun QuickStartSheet(
    modifier: Modifier, m: Mission, plan: QuickStartPlan, flying: Boolean, feel: FlightFeel, topMs: Double,
    /** Reasons outside the plan that keep Start off: safety notes unread, the power line under-pass not accepted, arming checks. */
    blockers: List<String>,
    /** The mission's own warnings and the take-off's weather and airspace notes: shown, and accepted by the hold. */
    warnings: List<String>,
    onStart: () -> String?, onReview: () -> Unit, onClose: () -> Unit,
    /** The start timeline (fork/QuickStart.kt's record): shown as the persistent diagnostic. Null leaves it off. */
    record: StartRecord? = null,
    /** The mission's route is running (the pilot may be flying it by the guide). */
    routeRunning: Boolean = false,
    /** The hold bar's starts, fires and cancels, for the timeline. */
    onHold: ((HoldEvent) -> Unit)? = null,
    exportTimeline: () -> String = { "" },
) {
    val p = LocalPalette.current
    val all = (plan.blockers + blockers).distinct()
    val notes = plan.cautions + warnings
    var showNotes by remember(notes) { mutableStateOf(false) }
    val gate = remember { HoldGate() }
    // why the last hold didn't start it: stays until the next hold, a pop-up alone was missed on the real drone
    var refused by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf(false) }
    // the note above is sized by the last hold that ended, never by one under way: if it changed as a hold began, the bar would
    // move under the finger and the hold would end as "slid off" (seen in StartDiagnosticDemoTest's first run)
    val settled = remember { object { var hold: HoldRecord? = null } }
    record?.hold?.let { if (it.event != HoldEvent.Started) settled.hold = it }
    val diag = record?.let { r ->
        MissionStartup.diagnostic(StartupFacts(missionOpen = true, routeRunning = routeRunning, cardOpen = true, cardBlocker = all.firstOrNull(),
            observation = r.observation, attempt = r.attempt, lastHold = settled.hold), ::startClock)
    }
    // shown once there's something to say: a hold that ended, an attempt
    val diagShown = diag != null && record != null && (record.attempt != null || settled.hold?.event is HoldEvent.Cancelled)
    MSheet(if (details) "Start diagnostic" else "Start mission", if (details) ({ details = false }) else onClose, modifier.testTag("quick-panel"),
        icon = MIcons.Play, tag = if (flying) "IN FLIGHT" else "ON THE GROUND", pageKey = details,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (details) MButton("Back", Modifier.weight(1f).testTag("diag-back"), kind = MKind.OUTLINE, icon = MIcons.Left) { details = false }
                else {
                    MButton("Review", Modifier.weight(1f).testTag("quick-review"), kind = MKind.OUTLINE, icon = MIcons.Route, onClick = onReview)
                    HoldBar(if (flying) "Hold to start · 1 s" else "Hold to take off and start · 1 s", gate, all, Modifier.weight(2f).testTag("quick-start"),
                        enabled = all.isEmpty(), onHold = onHold) { onStart().let { refused = it; gate.result(it) } }
                }
            }
        }) {
        if (details && diag != null) StartDiagnosticPage(diag, record?.entries.orEmpty(), exportTimeline)
        else QuickStartBody(m, plan, flying, feel, topMs, all, notes, showNotes, { showNotes = it },
            note = {
                if (diagShown && diag != null) { StartDiagnosticNote(diag) { details = true }; Gap(6.dp) }
                else refused?.let { MNote("It didn't start. Nothing was sent to the drone.", it, Modifier.testTag("quick-refused"), tone = MTone.CAUTION, icon = MIcons.Triangle); Gap(6.dp) }
            })
    }
}

/** The card's own content under its diagnostic [note]: name, numbers, what it will do, blockers and warnings. */
@Composable
private fun ColumnScope.QuickStartBody(m: Mission, plan: QuickStartPlan, flying: Boolean, feel: FlightFeel, topMs: Double, all: List<String>, notes: List<String>,
                           showNotes: Boolean, setShowNotes: (Boolean) -> Unit, note: @Composable () -> Unit) {
    val p = LocalPalette.current
    run {
        note()
        com.dronesurvey.app.ui.CutText(m.name, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("quick-name"))
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            MStatCol("To start", Units.distance(plan.distanceM), Modifier.weight(1f), tag = "quick-distance")
            MStatCol("Climbs to", Units.ft(plan.transitHeightM), Modifier.weight(1f), tag = "quick-climb")
            MStatCol("Speed", "${feel.label} ${Units.mph(topMs)}", Modifier.weight(1.2f), tag = "quick-speed")
            MStatCol("Est. time", shortTime(plan.totalTimeS), Modifier.weight(1f), tag = "quick-time")
            MStatCol("Battery", plan.batteryNeedPct?.let { "~$it%" } ?: "Unknown", Modifier.weight(0.9f), tag = "quick-battery")
        }
        val fromSpot = plan.from; val spots = plan.spotCount
        val first = if (fromSpot == 0) "spot 1" else "spot ${fromSpot + 1}"
        Text((if (flying) "Climbs" else "Takes off, then climbs") + " straight up to ${Units.ft(plan.transitHeightM)}, flies to above $first, comes down to " +
            "${Units.ft(plan.startHeightM)} and flies the ${if (fromSpot == 0) "whole mission" else "rest of the mission"} (${spots - fromSpot} spots), taking each planned photo.",
            color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("quick-what"))
        if (all.isNotEmpty()) {
            Gap(6.dp)
            MNote(all.first(), all.drop(1).joinToString("\n").ifEmpty { null }, Modifier.testTag("quick-blockers"), tone = MTone.CAUTION, icon = MIcons.Lock)
        }
        if (notes.isNotEmpty()) {
            Gap(6.dp)
            val more: (@Composable () -> Unit)? = if (notes.size > 1) { { MButton("Show all", Modifier.testTag("quick-warnings-all"), kind = MKind.OUTLINE) { setShowNotes(true) } } } else null
            if (!showNotes) MNote("${notes.size} warning${if (notes.size == 1) "" else "s"} · holding Start accepts ${if (notes.size == 1) "it" else "them"}", notes.first(),
                Modifier.testTag("quick-warnings"), tone = MTone.CAUTION, icon = MIcons.Triangle, trailing = more)
            else MNote("${notes.size} warnings", notes.joinToString("\n"), Modifier.testTag("quick-warnings"), tone = MTone.CAUTION, icon = MIcons.Triangle,
                trailing = { MButton("Less", Modifier.testTag("quick-warnings-less"), kind = MKind.OUTLINE) { setShowNotes(false) } })
        }
        Gap(6.dp)
        Text("STOP, any stick, pause or return home ends it and hands you control.", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** While a one-tap mission runs (and once after it ends): where it is and a big Stop. */
@Composable
fun QuickRunBar(modifier: Modifier, q: QuickView, session: ScanSession?, phaseLine: String?, onStop: () -> Unit, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.97f))
        .border(1.dp, if (q.phase == QuickView.Phase.STOPPED) p.caution else p.accent, RoundedCornerShape(8.dp))
        .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).testTag("quick-bar"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val head = when (q.phase) {
                QuickView.Phase.TAKING_OFF -> "Taking off"
                QuickView.Phase.GETTING_READY -> "Getting ready"
                QuickView.Phase.FLYING -> session?.let { s -> s.targetSpot?.let { "Mission · spot ${it.index + 1} of ${s.total}" } ?: "Mission · all ${s.total} spots done" } ?: "Mission"
                QuickView.Phase.DONE -> "Mission done"
                QuickView.Phase.STOPPED -> "Mission stopped"
                QuickView.Phase.IDLE -> ""
            }
            Text(head, color = if (q.phase == QuickView.Phase.STOPPED) p.caution else p.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("quick-bar-head"))
            val sub = when (q.phase) {
                QuickView.Phase.TAKING_OFF -> "DJI's take-off, then the climb"
                QuickView.Phase.GETTING_READY -> "Checking the link, GPS and signal-loss setting"
                QuickView.Phase.FLYING -> phaseLine ?: session?.let { "${it.doneCount} of ${it.total} done" }
                else -> q.line
            }
            if (sub != null) Text(sub, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, modifier = Modifier.testTag("quick-bar-line"))
        }
        Spacer(Modifier.width(8.dp))
        if (q.active) MButton("Stop", Modifier.testTag("quick-stop"), kind = MKind.STOP, icon = MIcons.Stop, onClick = onStop)
        else MButton("OK", Modifier.testTag("quick-ok"), kind = MKind.OUTLINE, onClick = onDismiss)
    }
}
