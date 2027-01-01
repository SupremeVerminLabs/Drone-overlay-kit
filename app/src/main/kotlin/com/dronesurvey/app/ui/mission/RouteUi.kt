package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.fork.AutoSticksView
import com.dronesurvey.app.fork.statusLine
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.HoldBar
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.Authority
import com.dronesurvey.core.FirstSpotGuide
import com.dronesurvey.core.Geo
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Mission
import com.dronesurvey.core.Motion
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.ScanSpot
import com.dronesurvey.core.TakeoffCheck
import com.dronesurvey.core.TakeoffState
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import com.dronesurvey.core.isTurnSpot
import com.dronesurvey.core.partLabel
import com.dronesurvey.core.spotExtras
import com.dronesurvey.core.turnWords
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** One leg as the leg supervisor flies it: climb straight up first, across at the higher height, down only over the spot. */
data class LegShape(val upM: Double, val acrossM: Double, val downM: Double, val fromHeightM: Double, val toHeightM: Double) {
    val transitM: Double get() = max(fromHeightM, toHeightM)
    /** "Climb 52 ft · Across 310 ft · Down 24 ft", leaving out any part that is zero. */
    fun words(climbWord: String = "Climb"): String = listOfNotNull(
        if (upM >= 0.3) "$climbWord ${Units.ft(upM)}" else null,
        if (acrossM >= 0.5) "Across ${Units.ft(acrossM)}" else null,
        if (downM >= 0.3) "Down ${Units.ft(downM)}" else null,
    ).joinToString(" · ").ifEmpty { "Already there" }
    companion object {
        fun of(from: LatLon, fromH: Double, to: LatLon, toH: Double) =
            LegShape(max(0.0, toH - fromH), Geo.distanceM(from, to), max(0.0, fromH - toH), fromH, toH)
    }
}

/** The planned leg into spot [i]: from the spot before it, or from the takeoff (height 0) for the first. */
fun plannedLeg(session: ScanSession, i: Int, mission: Mission?): LegShape? {
    val spot = session.plan.spots.getOrNull(i) ?: return null
    val prev = session.plan.spots.getOrNull(i - 1)
    val from = prev?.position ?: mission?.takeoff?.position ?: return null
    return LegShape.of(from, prev?.heightM ?: 0.0, spot.position, spot.heightM)
}

/** What a spot asks for on arrival, short ("Photo", "Hover 3 s"), from the mission's own actions when there is one. */
fun arrivalWords(mission: Mission?, i: Int): String {
    val w = mission?.route?.getOrNull(i) ?: return "Photo"
    return w.actionsLabel.replaceFirstChar { it.uppercase() }
}

/** The next spot's AR tag on the video (frame 31): its number, distance across and the signed height to it. */
fun nextSpotTag(spot: ScanSpot, t: Telemetry): String {
    val pos = t.position?.takeIf { it.valid }
    val h = t.heightM?.takeIf { it.isFinite() }
    if (pos == null || h == null) return "${spot.index + 1}"
    return "${spot.index + 1}  ${Units.ft(Geo.distanceM(pos, spot.position))} · ${signedFt(spot.heightM - h)}"
}

/**
 * Frame 30-31: the route bar above the flight readings. Previous and Next change which spot is guided next (the drone is
 * not moved); the centre opens that spot's leg review; Close hides the guidance, the route stays. Numbers are the plan's.
 */
@Composable
fun RouteBar(modifier: Modifier, session: ScanSession, mission: Mission?, onPrev: () -> Unit, onNext: () -> Unit, onReview: () -> Unit, onClose: () -> Unit,
             /** Set for a grid of lines: switches to photos by distance (fly the lines by hand, the app shoots). */
             onByDistance: (() -> Unit)? = null,
             /** Set while nothing is flying the route: opens the one-tap Start mission card (core/MissionQuickStart.kt). */
             onStart: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val spot = session.targetSpot
    Row(modifier.height(52.dp).clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.96f)).border(1.dp, p.border, RoundedCornerShape(8.dp))
        .padding(horizontal = 2.dp).testTag("route-bar"), verticalAlignment = Alignment.CenterVertically) {
        MIconButton(MIcons.Left, "Previous spot", Modifier.testTag("route-prev"), enabled = session.total > 1, onClick = onPrev)
        Column(Modifier.weight(1f).fillMaxHeight().clickable(enabled = spot != null, onClick = onReview).padding(horizontal = 8.dp).testTag("route-review"),
            verticalArrangement = Arrangement.Center) {
            if (spot == null) Text("All ${session.total} spots done", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Spot ${spot.index + 1} of ${session.total}", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.width(14.dp))
                    com.dronesurvey.app.ui.CutText("Tilt ${spot.pitchDeg.roundToInt()}° · ${arrivalWords(mission, spot.index)}" + (mission?.spotExtras(spot.index)?.let { " · $it" } ?: ""),
                        color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // battery part first, then how the leg goes (a turn-and-shoot spot only turns)
                com.dronesurvey.app.ui.CutText(listOfNotNull(mission?.partLabel(spot.index), mission?.turnWords(spot.index) ?: plannedLeg(session, spot.index, mission)?.words() ?: "Unknown")
                    .joinToString(" · "), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("route-leg"))
            }
        }
        if (onStart != null) MButton("Start", Modifier.padding(horizontal = 4.dp).testTag("route-quick"), kind = MKind.PRIMARY, icon = MIcons.Play, onClick = onStart)
        Box(Modifier.width(1.dp).height(32.dp).background(MColors.divider))
        MIconButton(MIcons.Right, "Next spot", Modifier.testTag("route-next"), enabled = session.total > 1, onClick = onNext)
        if (onByDistance != null) MIconButton(com.dronesurvey.app.ui.DsIcons.Camera, "Photos by distance", Modifier.testTag("route-by-distance"), onClick = onByDistance)
        MIconButton(com.dronesurvey.app.ui.DsIcons.Close, "Close guidance", Modifier.testTag("route-close"), onClick = onClose)
    }
}

/** "Guided · manual" over the video while a route is guided by hand (frame 31). */
@Composable
fun GuidedChip(modifier: Modifier, automated: Boolean) {
    val p = LocalPalette.current
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.92f)).border(1.dp, p.border, RoundedCornerShape(8.dp))
        .padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(MIcons.Hand, null, Modifier.size(18.dp), tint = p.text)
        Spacer(Modifier.width(8.dp))
        Text(if (automated) "Guided · one leg" else "Guided · manual", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Frames 34-36: flying by hand to spot 1 after the takeoff moved. Across and up or down to it, and the continuous time in
 * range (2 s, reset on leaving it). Settled offers View route only: nothing starts by itself.
 */
@Composable
fun ApproachCard(modifier: Modifier, first: FirstSpotGuide?, st: TakeoffState, onViewRoute: () -> Unit, startIndex: Int = 0) {
    // a resumed or started-from run checks the takeoff against the spot it starts at (core/MissionResume.kt)
    val spotWord = "spot ${startIndex + 1}"
    val p = LocalPalette.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val since = st.withinSinceMs
    LaunchedEffect(since, st.confirmed) {
        if (since == null || st.confirmed) return@LaunchedEffect
        while (true) { withFrameMillis { }; now = System.currentTimeMillis() }
    }
    val held = if (st.confirmed) TakeoffCheck.HOLD_MS else since?.let { (now - it).coerceIn(0L, TakeoffCheck.HOLD_MS) } ?: 0L
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.96f)).border(1.dp, if (st.confirmed) p.accent else p.border, RoundedCornerShape(8.dp))
        .padding(horizontal = 14.dp, vertical = 8.dp).testTag("approach-card")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (st.confirmed) MIcons.Check else MIcons.Hand, null, Modifier.size(22.dp), tint = if (st.confirmed) p.accent else p.text)
            Spacer(Modifier.width(10.dp))
            Text(if (st.confirmed) "Settled at $spotWord" else "Fly by hand to $spotWord", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(String.format(java.util.Locale.US, "%.1f / %.1f s", held / 1000.0, TakeoffCheck.HOLD_MS / 1000.0), color = if (st.confirmed) p.accent else p.caution,
                fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Gap(2.dp)
        val line = when {
            st.confirmed -> "Nothing starts by itself. Later legs are measured from here."
            first == null -> "Waiting for the drone's position and height…"
            first.within -> "In range · stay within tolerance for 2 s"
            else -> {
                val e = first.heightErrorM
                val v = when { abs(e) <= TakeoffCheck.SPOT_VERTICAL_M -> "height OK"; e < 0 -> "Up ${Units.ft(-e)}"; else -> "Down ${Units.ft(e)}" }
                "${spotWord.replaceFirstChar { it.uppercase() }}: ${Units.ft(first.horizontalM)} across · $v · target ${Units.ft(first.targetHeightM)} above takeoff"
            }
        }
        Text(line, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, modifier = Modifier.testTag("takeoff-readout"))
        Gap(6.dp)
        if (st.confirmed) MButton("View route", Modifier.fillMaxWidth().testTag("approach-view"), kind = MKind.PRIMARY, icon = MIcons.Route, onClick = onViewRoute)
        else Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(p.holdTrack)) {
            Box(Modifier.fillMaxWidth(held.toFloat() / TakeoffCheck.HOLD_MS).fillMaxHeight().background(p.accent))
        }
    }
}

/** The side profile of one leg (frames 37-40): up, across, down as the supervisor flies it, with the heights at each end. */
@Composable
fun LegProfile(leg: LegShape, fromLabel: String, toLabel: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MColors.soft).border(1.dp, p.border, RoundedCornerShape(8.dp))
        .padding(horizontal = 12.dp, vertical = 6.dp).testTag("leg-profile")) {
        Row(Modifier.fillMaxWidth()) {
            Text(if (leg.upM >= 0.3) "Up ${Units.ft(leg.upM)}" else "", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (leg.acrossM >= 0.5) "Across ${Units.ft(leg.acrossM)}" else "Straight up or down", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(if (leg.downM >= 0.3) "Down ${Units.ft(leg.downM)}" else "", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
        val accent = p.accent
        val edge = p.text
        Canvas(Modifier.fillMaxWidth().height(30.dp)) {
            val l = 20f; val r = size.width - 20f
            val top = 4f; val bottom = size.height - 6f
            val startY = if (leg.upM >= 0.3) bottom else top
            val endY = if (leg.downM >= 0.3) bottom else top
            val stroke = 4f
            if (leg.upM >= 0.3) drawLine(accent, Offset(l, bottom), Offset(l, top), stroke)
            if (leg.acrossM >= 0.5) drawLine(accent, Offset(l, top), Offset(r, top), stroke)
            if (leg.downM >= 0.3) drawLine(accent, Offset(r, top), Offset(r, bottom), stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
            drawCircle(edge, 6f, Offset(l, startY))
            drawCircle(MColors.preview, 6f, Offset(r, endY))
        }
        Row(Modifier.fillMaxWidth()) {
            Text("$fromLabel · ${Units.ft(leg.fromHeightM)}", color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${Units.ft(leg.transitM)} above takeoff across", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text("$toLabel · ${Units.ft(leg.toHeightM)}", color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

/** A hold bar for one of the automated-sticks steps; the gate is answered at once so a fresh press can start again. */
@Composable
private fun StepHold(label: String, key: Any, enabled: Boolean, tag: String, onFire: () -> String?) {
    val gate = remember(label) { HoldGate() }
    HoldBar(label, gate, key, Modifier.fillMaxWidth().testTag(tag), enabled = enabled) { gate.result(onFire()) }
}

/**
 * Frames 37-40: one leg, reviewed before anything can move. The automated-sticks steps are the same on the demo drone, in
 * DJI's simulator and on a real drone in the air (since Dec 31, untested in real flight), each with its own 1-second hold:
 * turn on, arm, then start this leg. The last hold really flies it. The controller's own checks decide; this sheet only shows them.
 */
@Composable
fun LegSheet(
    modifier: Modifier, v: AutoSticksView, session: ScanSession?, mission: Mission?, t: Telemetry,
    onTurnOn: () -> Unit, onArm: () -> String?, onDisarm: () -> Unit, onStartLeg: () -> String?, onClearLock: () -> String?, onOpenSticks: () -> Unit,
    onClose: () -> Unit,
) {
    val p = LocalPalette.current
    val spot = session?.targetSpot
    if (session == null || spot == null) {
        MSheet("No leg to review", onClose, modifier.testTag("leg-sheet"), icon = MIcons.Profile, footer = {
            MButton("Back to flight", Modifier.fillMaxWidth(), onClick = onClose)
        }) { Text(if (session == null) "Use a mission as a guided route first." else "Every spot of this route is done.", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        return
    }
    // a fluid run (core/RouteRun.kt) starts at this spot and stops at a later one: the sheet shows the run, to its stop
    val run = v.leg?.spec?.route?.takeIf { spot.index in it.spots }
    val stop = run?.let { session.plan.spots.getOrNull(it.stopSpot) } ?: spot
    val n = stop.index + 1
    // the leg as the controller would fly it from where the drone is now (its own review when it has one)
    val spec = v.leg?.spec?.takeIf { it.spotIndex == stop.index }
    val pos = t.position?.takeIf { it.valid }
    val h = t.heightM?.takeIf { it.isFinite() }
    val leg = when {
        spec != null -> LegShape.of(spec.start, spec.startHeightM, spec.target, spec.targetHeightM)
        pos != null && h != null -> LegShape.of(pos, h, spot.position, spot.heightM)
        else -> null
    }
    MSheet(if (run != null) "Fluid run to spot $n of ${session.total}" else "Leg to spot $n of ${session.total}", onClose, modifier.testTag("leg-sheet"), icon = MIcons.Waypoint,
        tag = if (v.real) "ONE LEG" else "DEMO / ONE LEG", tagColor = if (v.real) p.accent else p.demo,
        footer = { LegFooter(v, onTurnOn, onArm, onDisarm, onStartLeg, onClearLock, onOpenSticks, onClose) }) {
        if (spec?.turnInPlace == true || (spec == null && mission?.isTurnSpot(spot.index) == true && leg != null && leg.acrossM < 1.0))
            MNote(mission?.turnWords(spot.index) ?: "Turn in place", "Turn-and-shoot spot: the drone only turns, it doesn't move across or up and down.",
                icon = MIcons.Waypoint, modifier = Modifier.testTag("leg-turn"))
        else if (leg != null) LegProfile(leg, "Now", "Spot $n")
        else MNote("The drone's position or height isn't known", "The leg can't be measured until both are reported.", tone = MTone.CAUTION)
        Gap(6.dp)
        if (run != null) v.leg?.note?.let { Text(it, color = p.text, fontSize = 13.sp, modifier = Modifier.testTag("leg-run")); Gap(4.dp) }
        Text("Arrive at ${Units.ft(stop.heightM)} · Tilt ${stop.pitchDeg.roundToInt()}° · ${arrivalWords(mission, stop.index)}", color = p.text, fontSize = 14.sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.testTag("leg-arrival"))
        v.leg?.takeIf { it.spec.spotIndex == stop.index }?.problems?.forEach { Text("✗ $it", color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        if (v.locked) { Gap(6.dp); MNote("Locked: ${v.reason ?: v.auth.label}", tone = MTone.DANGER, modifier = Modifier.testTag("leg-locked")) }
    }
}

@Composable
private fun LegFooter(v: AutoSticksView, onTurnOn: () -> Unit, onArm: () -> String?, onDisarm: () -> Unit, onStartLeg: () -> String?,
                      onClearLock: () -> String?, onOpenSticks: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    Column {
        val (block, note) = when {
            v.auth == Authority.LAND_FIRST -> v.reason to "Land, then take off by hand before automation can be used again."
            v.auth == Authority.LOCKED -> null to null
            !v.on -> null to "Step 1 of 3 · then arm, then start the leg, each a hold"
            v.auth == Authority.DISARMED || v.auth == Authority.CAPTURED || v.auth == Authority.OFF -> v.armBlock to "Step 2 of 3 · nothing moves until you start the leg"
            v.auth == Authority.ARMED -> v.legBlock to "Step 3 of 3 · it won't stop for obstacles: keep the path clear"
            else -> null to statusLine(v).first
        }
        if (block != null) Text(block, color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("leg-block"))
        else if (note != null) com.dronesurvey.app.ui.CutText(note, color = p.secondary, fontSize = 12.sp)
        Gap(4.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            MButton(if (v.auth == Authority.ARMED) "Cancel" else "Checks", Modifier.weight(0.7f).testTag("leg-cancel")) {
                if (v.auth == Authority.ARMED) { onDisarm(); onClose() } else onOpenSticks()
            }
            Box(Modifier.weight(1.6f)) {
                when {
                    v.auth == Authority.LAND_FIRST -> MButton("Open automated sticks", Modifier.fillMaxWidth(), onClick = onOpenSticks)
                    v.auth == Authority.LOCKED -> StepHold("Hold to clear the lockout · 1 s", listOf("clear", v.reason), true, "leg-clear") { onClearLock() }
                    !v.on -> StepHold("Hold to turn on automated sticks · 1 s", "on", v.supported, "leg-turn-on") { onTurnOn(); null }
                    v.auth == Authority.DISARMED || v.auth == Authority.CAPTURED -> StepHold("Hold to arm · 1 s", listOf("arm", v.armBlock == null), v.armBlock == null, "leg-arm") { onArm() }
                    v.auth == Authority.ARMED -> {
                        val leg = v.leg
                        StepHold("Hold to start this leg · 1 s", listOf("leg", leg?.spec?.spotIndex, leg?.spec?.planRevision, v.legBlock == null), leg != null && v.legBlock == null,
                            "leg-hold") { onStartLeg() }
                    }
                    else -> MButton(statusLine(v).first, Modifier.fillMaxWidth(), enabled = false) {}
                }
            }
        }
    }
}

/**
 * Frame 41: a running leg. The phase, distance left and progress, and a big Stop that cancels at once (a tap, never a hold).
 * Browsing and Close are gone while it runs.
 */
@Composable
fun LegRunningBar(modifier: Modifier, v: AutoSticksView, session: ScanSession?, mission: Mission?, onStop: () -> Unit) {
    val p = LocalPalette.current
    val spec = (v.motion as? Motion.Leg)?.spec
    val step = v.legStep
    // a fluid run's remaining distance follows its route, so its progress does too
    val total = spec?.let { (it.route?.lengthM ?: it.distanceM) + abs(it.targetHeightM - it.startHeightM) } ?: 0.0
    val left = step?.let { s -> if (s.remainingM.isFinite()) s.remainingM + (if (s.heightErrorM.isFinite()) abs(s.heightErrorM) else 0.0) else null }
    val progress = if (left != null && total > 0.5) (1.0 - left / total).coerceIn(0.0, 1.0).toFloat() else 0f
    Row(modifier.heightIn(min = 75.dp).clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.97f)).border(1.dp, p.border, RoundedCornerShape(8.dp))
        .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).testTag("leg-running"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Spot ${spec?.spotLabel ?: "?"} of ${session?.total ?: "?"}", color = p.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                com.dronesurvey.app.ui.CutText((step?.phase?.ifBlank { null } ?: statusLine(v).first) + (step?.remainingM?.takeIf { it.isFinite() }?.let { " · ${Units.ft(it)} left" } ?: ""),
                    color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("leg-phase"))
            }
            Gap(5.dp)
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(p.holdTrack)) {
                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(p.accent))
            }
            Gap(5.dp)
            if (spec != null) com.dronesurvey.app.ui.CutText("Then · ${arrivalWords(mission, spec.spotIndex)} at ${Units.ft(spec.targetHeightM)}, tilt ${session?.plan?.spots?.getOrNull(spec.spotIndex)?.pitchDeg?.roundToInt() ?: 0}°",
                color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Row(Modifier.width(121.dp).height(57.dp).clip(RoundedCornerShape(8.dp)).background(MColors.stop).clickable(onClick = onStop)
            .semantics { contentDescription = "Stop the leg" }.testTag("leg-stop"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(MIcons.Stop, null, Modifier.size(22.dp), tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text("Stop", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** The left column's Stop leg while a leg may move (frame 41): the same cancellation as the bar's Stop, a plain tap. */
@Composable
fun StopLegButton(modifier: Modifier, onStop: () -> Unit) {
    Row(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(MColors.stop).clickable(onClick = onStop)
        .semantics { contentDescription = "Stop the leg" }.padding(horizontal = 10.dp, vertical = 4.dp).testTag("leg-stop-left"),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(MIcons.Stop, null, Modifier.size(24.dp), tint = Color.White)
        Spacer(Modifier.width(10.dp))
        Column {
            Text("Stop leg", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text("Tap to stop", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/**
 * Frames 42-46: how the leg ended. Arrived offers Review next leg (navigation only, no chaining); a stick takeover or Stop
 * says control is back with the pilot; a lockout keeps its reason in view with the existing clear hold; a finished route says
 * no return or landing was started.
 */
@Composable
fun LegResultSheet(modifier: Modifier, r: LegResult, v: AutoSticksView, onReviewNext: () -> Unit, onFinishRoute: () -> Unit, onClearLock: () -> String?,
                   onOpenSticks: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val (title, icon, tag) = when (r.kind) {
        LegResult.Kind.REACHED -> Triple("Spot ${r.spot} reached", MIcons.Check, "LEG COMPLETE")
        LegResult.Kind.TAKEOVER -> Triple("Sticks took over", MIcons.Hand, "LEG STOPPED")
        LegResult.Kind.STOPPED -> Triple("Leg stopped", MIcons.Stop, "${r.done} OF ${r.total} SPOTS")
        LegResult.Kind.LOCKED -> Triple("Leg stopped · locked", MIcons.Lock, "LOCKED")
        LegResult.Kind.FINISHED -> Triple("Mission finished", MIcons.Flag, "${r.done} OF ${r.total} SPOTS")
    }
    val tone = if (r.kind == LegResult.Kind.LOCKED) p.caution else p.accent
    MSheet(title, onClose, modifier.testTag("leg-result"), icon = icon, iconTint = tone, tag = tag, tagColor = tone, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MButton("Back to flight", Modifier.weight(1f).testTag("result-back"), onClick = onClose)
            when (r.kind) {
                LegResult.Kind.FINISHED -> MButton("End route", Modifier.weight(1f).testTag("result-finish"), kind = MKind.OUTLINE, icon = MIcons.Flag, onClick = onFinishRoute)
                LegResult.Kind.LOCKED -> Box(Modifier.weight(1.3f)) {
                    if (v.auth == Authority.LOCKED) StepHold("Hold to clear the lockout · 1 s", listOf("clear", v.reason), true, "result-clear") { onClearLock() }
                    else MButton("Open automated sticks", Modifier.fillMaxWidth(), onClick = onOpenSticks)
                }
                else -> MButton(if (r.kind == LegResult.Kind.REACHED) "Review next leg" else "Review leg", Modifier.weight(1f).testTag("result-next"),
                    kind = MKind.OUTLINE, icon = MIcons.Right, onClick = onReviewNext)
            }
        }
    }) {
        val (line1, line2) = when (r.kind) {
            LegResult.Kind.REACHED -> "The leg to spot ${r.spot} has ended and virtual sticks are off." to
                "Take the photo if the plan asks; the app never presses the shutter. The next leg needs its own review and hold."
            LegResult.Kind.TAKEOVER -> "You moved the sticks, so the leg stopped and the app let go." to
                "You have control. Another leg needs a fresh review and hold."
            LegResult.Kind.STOPPED -> "The leg stopped before spot ${r.spot}. ${r.done} of ${r.total} spots are recorded so far." to
                "You have control. Nothing resumes by itself."
            LegResult.Kind.LOCKED -> (r.detail ?: "A control check failed.") to
                "Further legs are locked. A restored link never resumes a leg."
            LegResult.Kind.FINISHED -> "All ${r.total} spots are recorded on this phone." to "You have control. No return or landing started."
        }
        Text(line1, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("result-text"))
        Gap(4.dp)
        Text(line2, color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        if (r.kind == LegResult.Kind.TAKEOVER && v.locked) { Gap(6.dp); Text("Automated sticks are locked until the lockout is cleared in Automated sticks.", color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
    }
}
