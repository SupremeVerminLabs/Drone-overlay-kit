package com.dronesurvey.app.fork

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.remember
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.HoldBar
import com.dronesurvey.core.FirstSpotGuide
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.TakeoffCheck
import com.dronesurvey.core.TakeoffChoice
import com.dronesurvey.core.TakeoffShift
import com.dronesurvey.core.TakeoffState
import kotlin.math.abs
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MissionCheck
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.Units
import java.util.Locale

@Composable
private fun MBtn(label: String, modifier: Modifier = Modifier, accent: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    val bg = when { !enabled -> p.surface; accent -> p.accent; else -> p.raised }
    val fg = when { !enabled -> p.disabledText; accent -> p.onLight; else -> p.text }
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, if (enabled) bg else p.border, RoundedCornerShape(8.dp))
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        com.dronesurvey.app.ui.CutText(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun MStat(label: String, value: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Text(label.uppercase(Locale.US), color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(value, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2)
    }
}

@Composable
private fun MRow(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        a(Modifier.weight(1f).fillMaxHeight()); b(Modifier.weight(1f).fillMaxHeight())
    }
}

private fun minutes(s: Double): String = if (s < 60) String.format(Locale.US, "%.0f s", s) else String.format(Locale.US, "%.0f min", s / 60.0)

private fun droneName(m: DroneModel?, raw: String) = when (m) { DroneModel.MINI_2 -> "DJI Mini 2"; DroneModel.MAVIC_AIR_2 -> "DJI Mavic Air 2"; else -> raw.ifEmpty { "Not named" } }

/**
 * Open mission (feature fork): pick a `.dsmission` file from the Windows planner, then review it before anything can fly:
 * name, drone, waypoints, distance, the planner's estimated time beside the app's own, and every warning. "Use as guided
 * route" hands the waypoints to Scan an area; flying them is by hand (Lead me) or one reviewed automated leg at a time.
 */
@Composable
fun MissionPanel(
    modifier: Modifier, open: OpenMission?, message: String?, home: LatLon?, connected: DroneModel?, running: Boolean, session: ScanSession?,
    demo: Boolean, onPick: () -> Unit, onSample: () -> Unit, onStart: () -> Unit, onLead: () -> Unit, onSticks: () -> Unit, onCloseMission: () -> Unit,
    onClose: () -> Unit,
    /** The takeoff shift decision (core/TakeoffShift.kt). */
    shift: TakeoffShift? = null, takeoff: TakeoffState = TakeoffState(), firstSpot: FirstSpotGuide? = null,
    onFlyToFirst: () -> Unit = {}, onOverride: () -> Unit = {},
    /** Opens the field mission builder. */
    onNew: () -> Unit = {},
) {
    val pal = LocalPalette.current
    val m = open?.mission
    CenterPanel(if (m == null) "Open mission" else m.name, onClose, modifier.testTag("mission-panel"), tag = if (running) "ROUTE RUNNING" else "PLANNER FILE",
        footer = {
            if (m == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MBtn("Open a mission file", Modifier.weight(1f).testTag("mission-pick"), accent = true, onClick = onPick)
                    MBtn("Make a new mission", Modifier.weight(1f).testTag("mission-new"), onClick = onNew)
                    if (demo) MBtn("Try the sample (demo)", Modifier.weight(1f).testTag("mission-sample"), onClick = onSample)
                }
            } else if (running) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MBtn("Lead me", Modifier.weight(1f), accent = true, onClick = onLead)
                    MBtn("Auto sticks · One leg", Modifier.weight(1f), onClick = onSticks)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MBtn("Use as guided route", Modifier.weight(1f).testTag("mission-start"), accent = true, enabled = session == null, onClick = onStart)
                    MBtn("Close mission", Modifier.weight(1f).testTag("mission-close"), onClick = onCloseMission)
                }
            }
        }) {
        if (message != null) { Text(message, color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("mission-message")); Gap(8.dp) }
        if (m == null) {
            Text("Open a mission saved by the DroneSurvey planner on Windows (.dsmission), or make one here in the field.", color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Gap(6.dp)
            Text("• Opening a mission flies nothing. You see its route and every warning first.\n" +
                "• Its waypoints become a guided route: fly to each by hand with Lead me, or, in demo mode, one reviewed automated leg at a time " +
                "from Auto sticks › One leg. On a real drone a leg is only shown, never sent, in this build.\n" +
                "• Every lock stays as it is: 7 mph top speed, the 16 ft floor and 400 ft ceiling, a hold and a 5-second warning before each leg. " +
                "A waypoint outside those limits is refused, never moved.",
                color = pal.secondary, fontSize = 12.sp)
            return@CenterPanel
        }
        val warnings = MissionCheck.warnings(m, home, connected)
        MRow({ MStat("Drone", droneName(m.drone, m.droneName), it) }, { MStat("Waypoints", "${m.route.size} · ${m.photos} photo${if (m.photos == 1) "" else "s"}", it) })
        Gap(8.dp)
        MRow({ MStat("Distance", Units.distance(m.distanceM), it) },
            { MStat("Planner's time", m.estimate?.flightTimeS?.let { s -> minutes(s) } ?: "Not given", it) })
        Gap(8.dp)
        MRow({ MStat("App's time (legs)", "about ${minutes(m.appTimeS)}", it) },
            { MStat("Highest", Units.ft(m.route.maxOf { it.altM }) + " above takeoff", it) })
        Gap(8.dp)
        Text("From ${open?.fileName ?: "a mission file"}" + (m.createdBy?.let { " · $it" } ?: ""), color = pal.secondary, fontSize = 11.sp, maxLines = 2)
        Gap(10.dp)
        Column(Modifier.fillMaxWidth().testTag("mission-warnings")) {
            if (warnings.isEmpty()) Text("No warnings. Each leg is still reviewed on its own before it can start.", color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            else {
                Text("${warnings.size} warning${if (warnings.size == 1) "" else "s"}", color = pal.caution, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Gap(4.dp)
                warnings.forEach { w ->
                    Text("⚠ $w", color = pal.text, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
        Gap(10.dp)
        if (shift != null && (shift.needsDecision || takeoff.choice == TakeoffChoice.FLY_TO_FIRST)) {
            TakeoffDecision(shift, takeoff, firstSpot, onFlyToFirst, onOverride)
            Gap(10.dp)
        } else if (shift == null) {
            Text("The takeoff can't be checked until the drone reports its home point or, on the ground, its position. Automated legs wait for it.",
                color = pal.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("takeoff-unknown"))
            Gap(10.dp)
        }
        if (running && session != null) {
            val next = session.targetSpot
            Text("${session.doneCount} of ${session.total} waypoints done", color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            if (next != null) {
                val w = m.route.getOrNull(next.index)
                Text("Next: waypoint ${next.index + 1} · ${Units.ft(next.heightM)} above takeoff" + (w?.let { " · ${it.actionsLabel}" } ?: ""),
                    color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Gap(4.dp)
            Text("A waypoint with a photo counts when you take the photo there; one without counts once the drone has held it (for its hover time). " +
                "End the route in Scan an area.", color = pal.secondary, fontSize = 12.sp)
        } else {
            Text(if (session != null) "A scan is running. End it in Scan an area before using this mission." else
                "Use as guided route puts the waypoints on the map as the guided scan's spots. Nothing flies until you start a leg yourself.",
                color = if (session != null) pal.caution else pal.secondary, fontSize = 12.sp, fontWeight = if (session != null) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

/**
 * The takeoff shift decision (core/TakeoffShift.kt): the drone isn't where the mission expects to take off. Option A keeps
 * automated legs off until the drone has been flown by hand to the first spot; option B, a hold, uses the heights as planned
 * and overrides only this check.
 */
@Composable
private fun TakeoffDecision(shift: TakeoffShift, st: TakeoffState, first: FirstSpotGuide?, onFlyToFirst: () -> Unit, onOverride: () -> Unit) {
    val pal = LocalPalette.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.5.dp, if (st.confirmed || st.choice == TakeoffChoice.OVERRIDE) pal.border else pal.caution, RoundedCornerShape(8.dp))
        .padding(10.dp).testTag("takeoff-decision")) {
        Text("TAKEOFF CHECK", color = pal.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Gap(4.dp)
        Text(TakeoffCheck.message(shift), color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("takeoff-message"))
        Gap(8.dp)
        when {
            st.choice == TakeoffChoice.OVERRIDE -> {
                Text("Overridden: heights used as planned. ${TakeoffCheck.overrideWarning(shift)}", color = pal.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("takeoff-overridden"))
                Gap(4.dp)
                Text(TakeoffCheck.OVERRIDE_SCOPE, color = pal.secondary, fontSize = 12.sp)
            }
            st.choice == TakeoffChoice.FLY_TO_FIRST && st.confirmed -> {
                Text("The drone reached the first spot by hand. Heights moved ${if (st.offsetM >= 0) "up" else "down"} ${Units.ft(abs(st.offsetM))} to match the ground; later legs are measured from here.",
                    color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("takeoff-confirmed"))
            }
            st.choice == TakeoffChoice.FLY_TO_FIRST -> {
                Text("Fly by hand to the first spot. Automated legs stay off until the drone is within ${Units.ft(TakeoffCheck.SPOT_HORIZONTAL_M)} across and ${Units.ft(TakeoffCheck.SPOT_VERTICAL_M)} up or down of it, for 2 seconds.",
                    color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Gap(6.dp)
                val line = if (first == null) "Waiting for the drone's position and height…" else {
                    val h = first.heightErrorM
                    val up = when { abs(h) <= TakeoffCheck.SPOT_VERTICAL_M -> "height OK"; h < 0 -> "climb ${Units.ft(-h)}"; else -> "descend ${Units.ft(h)}" }
                    "Spot 1: ${Units.ft(first.horizontalM)} (${String.format(Locale.US, "%.0f", first.horizontalM)} m) away · $up · target ${Units.ft(first.targetHeightM)} above takeoff" +
                        if (first.within) " · holding…" else ""
                }
                Text(line, color = if (first?.within == true) pal.accent else ScanColors.target, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("takeoff-readout"))
                Gap(8.dp)
                OverrideHold(shift, onOverride)
            }
            else -> {
                MBtn("Fly to the first spot by hand first", Modifier.fillMaxWidth().testTag("takeoff-fly-first"), accent = true, onClick = onFlyToFirst)
                Gap(8.dp)
                OverrideHold(shift, onOverride)
            }
        }
    }
}

@Composable
private fun OverrideHold(shift: TakeoffShift, onOverride: () -> Unit) {
    val pal = LocalPalette.current
    val gate = remember { HoldGate(1500L) }
    HoldBar("Hold: override, use heights as planned", gate, shift.ref, Modifier.fillMaxWidth().testTag("takeoff-override")) { onOverride(); gate.result(null) }
    Gap(4.dp)
    Text("⚠ ${TakeoffCheck.overrideWarning(shift)} It's written in the run log.", color = pal.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    Text(TakeoffCheck.OVERRIDE_SCOPE, color = pal.secondary, fontSize = 11.sp)
}
