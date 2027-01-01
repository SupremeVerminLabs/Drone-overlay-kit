package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.FlightIcons
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.Palette
import com.dronesurvey.core.AirState
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionProgress
import com.dronesurvey.core.PackSeen
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.SpotMark
import com.dronesurvey.core.SwapRow
import com.dronesurvey.core.SwapStep
import com.dronesurvey.core.SwapTone
import com.dronesurvey.core.SwapWalk
import com.dronesurvey.core.TakeoffShift
import com.dronesurvey.core.TakeoffState
import com.dronesurvey.core.Telemetry

/**
 * The pack the drone had when it was last seen landed, per mission progress key, for as long as the app runs
 * (core SwapWalk.keepPack: cleared in flight, kept through the swap). Only this walkthrough and the mission review feed it.
 */
internal object SwapMemo {
    val packs = mutableStateMapOf<String, PackSeen>()

    fun update(key: String, t: Telemetry?) {
        val next = SwapWalk.keepPack(packs[key], t)
        if (next == null) packs.remove(key) else if (packs[key] != next) packs[key] = next
    }
}

/**
 * Astra pack 13 r2b frames 13-18: the battery swap walkthrough. Five pages (return, landing, swap, check, resume point) built
 * on what the drone reports and the progress the phone already saves. Nothing here flies, returns, lands or starts a run:
 * step 1 points to the flight screen's own Home control, and the last page hands the chosen spot to the same Start from spot
 * action the review has (the route is drawn; takeoff, the takeoff check, the safe start climb and every leg's review and hold
 * stay as they are). [telemetry] is null where the flight screen doesn't pass it; the pages then show "unknown" from what
 * [connected], [grounded] and [home] say.
 */
@Composable
fun SwapSheet(
    modifier: Modifier, m: Mission, progressKey: String, progress: MissionProgress?, telemetry: Telemetry?,
    connected: Boolean, grounded: Boolean, home: LatLon?, shift: TakeoffShift?, takeoff: TakeoffState,
    running: Boolean, session: ScanSession?,
    onStartFrom: (Int) -> Unit, onShowRoute: () -> Unit, onBack: () -> Unit, onClose: () -> Unit,
) {
    val p = LocalPalette.current
    LaunchedEffect(telemetry, progressKey) { SwapMemo.update(progressKey, telemetry) }
    val seen = SwapMemo.packs[progressKey]
    val air = if (telemetry != null) SwapWalk.air(telemetry) else SwapWalk.air(connected, grounded)
    var step by remember(progressKey) { mutableStateOf(SwapWalk.suggest(air, seen, telemetry)) }
    // when the drone moves on (lands, a new pack connects) the page follows forward only, never back under the pilot's finger
    LaunchedEffect(air, SwapWalk.packChanged(seen, telemetry)) {
        val s = SwapWalk.suggest(air, seen, telemetry)
        if (s.ordinal > step.ordinal) step = s
    }
    var overlap by remember(progressKey) { mutableIntStateOf(0) }
    val preview = remember(m, progress, overlap) { SwapWalk.preview(m, progress, overlap) }
    val last = SwapStep.entries.last()
    MSheet(step.title, onClose, modifier.testTag("swap-panel"), icon = FlightIcons.Swap, tag = step.counter,
        footer = {
            val prev: () -> Unit = { if (step.ordinal == 0) onBack() else step = SwapStep.entries[step.ordinal - 1] }
            if (step != last) MPair(a = { md -> MButton(if (step.ordinal == 0) "Back to review" else "Back", md.testTag("swap-back"), onClick = prev) },
                b = { md -> MButton(nextLabel(step), md.testTag("swap-next"), kind = MKind.PRIMARY, icon = MIcons.Right) { step = SwapStep.entries[step.ordinal + 1] } })
            else MPair(a = { md -> MButton("Back", md.testTag("swap-back"), onClick = prev) },
                b = { md ->
                    when {
                        preview.finished -> MButton("Back to review", md.testTag("swap-done"), kind = MKind.PRIMARY, onClick = onBack)
                        running -> MButton("Show route", md.testTag("swap-show-route"), kind = MKind.PRIMARY, icon = MIcons.Route, onClick = onShowRoute)
                        !grounded -> MButton("Land first", md.testTag("swap-start"), enabled = false) {}
                        else -> MButton("Guided route from spot ${preview.from + 1}", md.testTag("swap-start"), kind = MKind.PRIMARY, icon = MIcons.Route,
                            enabled = session == null) { onStartFrom(preview.from) }
                    }
                })
        }) {
        when (step) {
            SwapStep.RETURN -> ReturnPage(air, progress, running, session)
            SwapStep.LAND -> LandPage(air)
            SwapStep.SWAP -> SwapPage(air, seen, telemetry, progress)
            SwapStep.CHECK -> CheckPage(SwapWalk.checkRows(seen, telemetry, home, shift, takeoff, progressKey, progress), m, progress)
            SwapStep.RESUME -> ResumePage(preview, overlap, running, session, onOverlap = { overlap = it })
        }
        Gap(6.dp)
        Text("Nothing on these pages flies the drone. STOP, the remote's sticks and every battery stop work as always.",
            color = p.secondary, fontSize = 11.sp, modifier = Modifier.testTag("swap-footnote"))
    }
}

private fun nextLabel(s: SwapStep): String = when (s) {
    SwapStep.RETURN -> "Next: landing"
    SwapStep.LAND -> "Swap the battery"
    SwapStep.SWAP -> "Check the new pack"
    SwapStep.CHECK -> "Preview resume"
    SwapStep.RESUME -> "Done"
}

private fun airTone(a: AirState): MTone = when (a) {
    AirState.LANDED -> MTone.OK
    AirState.UNKNOWN -> MTone.CAUTION
    else -> MTone.INFO
}

private fun toneColor(p: Palette, t: SwapTone): Color = when (t) {
    SwapTone.OK -> p.accent
    SwapTone.LOOK -> p.caution
    SwapTone.UNKNOWN -> p.disabledText
    SwapTone.INFO -> p.text
}

/** Step 1 (frame 13): progress is already saved; the return is the flight screen's own control. */
@Composable
private fun ReturnPage(air: AirState, progress: MissionProgress?, running: Boolean, session: ScanSession?) {
    val p = LocalPalette.current
    MNote("Drone: ${air.words}", modifier = Modifier.testTag("swap-air"), tone = airTone(air), icon = FlightIcons.Aircraft)
    Gap(6.dp)
    if (running && session != null) {
        MNote("Route running · ${session.doneCount} of ${session.total} spots done", session.targetSpot?.let { "Next: spot ${it.index + 1}" },
            tone = MTone.OK, icon = MIcons.Route, modifier = Modifier.testTag("swap-running"))
        Gap(6.dp)
    }
    SwapWalk.returnLines(progress).forEachIndexed { i, l ->
        Text(l, color = if (i == 0) p.accent else p.text, fontSize = if (i == 0) 15.sp else 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(vertical = 2.dp).testTag("swap-return-$i"))
    }
}

/** Step 2 (frame 14): landing is the pilot's, with the drone's own controls; this page only reads the drone's state. */
@Composable
private fun LandPage(air: AirState) {
    val p = LocalPalette.current
    MNote("Drone: ${air.words}", modifier = Modifier.testTag("swap-air"), tone = airTone(air), icon = FlightIcons.Land)
    Gap(6.dp)
    if (air == AirState.UNKNOWN) {
        MNote("A lost link never means the drone has landed.", "Look at the drone before you walk up to it.", tone = MTone.CAUTION,
            modifier = Modifier.testTag("swap-unknown"))
        Gap(6.dp)
    }
    for ((i, l) in listOf(
        "Near home, check the landing area, then land with the flight screen's Land or the remote.",
        "Keep the flight screen until the drone reports landed and motors stopped.",
    ).withIndex()) Text(l, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 2.dp).testTag("swap-land-$i"))
}

/** Step 3 (frame 15): the landed pack, then power off, swap, power on. */
@Composable
private fun SwapPage(air: AirState, seen: PackSeen?, t: Telemetry?, progress: MissionProgress?) {
    val p = LocalPalette.current
    val changed = SwapWalk.packChanged(seen, t)
    TwoCols(1f, 1.3f, a = { md ->
        Column(md.clip(RoundedCornerShape(9.dp)).background(p.raised.copy(alpha = 0.55f)).border(1.dp, p.border, RoundedCornerShape(9.dp))
            .padding(12.dp).testTag("swap-pack"), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(FlightIcons.Battery, null, Modifier.size(40.dp), tint = p.caution)
            Gap(4.dp)
            val serial = seen?.serial?.let { if (it.length <= 4) it else "…" + it.takeLast(4) }
            Text(listOfNotNull(serial?.let { "Pack $it" } ?: "Pack not reported", seen?.pct?.let { "$it%" }).joinToString(" / "),
                color = p.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("swap-pack-seen"))
            Text(air.words, color = if (air == AirState.LANDED) p.accent else p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Gap(4.dp)
            Text(when {
                changed == true -> "Another pack is connected"
                t == null || !t.connected -> "Waiting for the drone"
                else -> "Waiting for the new pack"
            }, color = if (changed == true) p.accent else p.caution, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("swap-pack-state"))
        }
    }, b = { md ->
        Column(md) {
            SwapStepLine(1, SwapWalk.checkpointWords(progress)?.let { "Progress saved: $it" } ?: "Nothing counted yet on this mission", "swap-list-1")
            SwapStepLine(2, "Power off before swapping", "swap-list-2")
            SwapStepLine(3, "Power on, reconnect and check the new pack", "swap-list-3")
        }
    })
}

/** Two columns side by side on a wide sheet; stacked when the sheet is narrow (a large font or a small screen). */
@Composable
private fun TwoCols(aWeight: Float, bWeight: Float, a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 520.dp) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            a(Modifier.weight(aWeight)); b(Modifier.weight(bWeight))
        } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            a(Modifier.fillMaxWidth()); b(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SwapStepLine(n: Int, text: String, tag: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(p.raised), contentAlignment = Alignment.Center) {
            Text("$n", color = p.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    }
}

private fun rowIcon(key: String): ImageVector = when (key) {
    "battery" -> FlightIcons.Battery
    "link" -> FlightIcons.Signal
    "gps" -> FlightIcons.Gps
    "home" -> FlightIcons.Home
    "takeoff" -> FlightIcons.Takeoff
    "mission" -> FlightIcons.Route
    else -> FlightIcons.Checklist
}

/** Step 4 (frame 16): what the drone reports now, against the landed pack and the saved progress. Report only. */
@Composable
private fun CheckPage(rows: List<SwapRow>, m: Mission, progress: MissionProgress?) {
    val p = LocalPalette.current
    TwoCols(1.3f, 1f, a = { md ->
        Column(md, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (r in rows) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f))
                .padding(horizontal = 10.dp, vertical = 4.dp).testTag("swap-row-${r.key}"), verticalAlignment = Alignment.CenterVertically) {
                Icon(rowIcon(r.key), null, Modifier.size(20.dp), tint = p.accent)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.label, color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(if (r.tone == SwapTone.UNKNOWN && !r.value.startsWith("Unknown")) "Unknown · ${r.value}" else r.value,
                        color = toneColor(p, r.tone), fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("swap-value-${r.key}"))
                }
            }
        }
    }, b = { md ->
        Column(md.clip(RoundedCornerShape(9.dp)).background(p.raised.copy(alpha = 0.55f)).border(1.dp, p.border, RoundedCornerShape(9.dp))
            .padding(12.dp).testTag("swap-review")) {
            Text("Pre-flight review", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Gap(4.dp)
            Text("Look at the wind, the airspace and the launch area again for this flight (Pre-flight checklist).", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            val gaps = remember(m, progress) { SwapWalk.coverage(m.route.size, progress).gaps }
            if (gaps.isNotEmpty()) {
                Gap(6.dp)
                Text("${gaps.size} earlier gap${if (gaps.size == 1) "" else "s"} stay${if (gaps.size == 1) "s" else ""} open: " + gaps.take(3).joinToString(", ") { SwapWalk.gapWords(it).lowercase() } +
                    if (gaps.size > 3) " and ${gaps.size - 3} more." else ".", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("swap-gaps"))
            }
        }
    })
}

/** Step 5 (frame 17): where the run would start, with up to three counted spots flown again for overlap. */
@Composable
private fun ResumePage(r: com.dronesurvey.core.ResumePreview, overlap: Int, running: Boolean, session: ScanSession?, onOverlap: (Int) -> Unit) {
    val p = LocalPalette.current
    if (r.strip.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().testTag("swap-strip"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((i, mark) in r.strip) {
                val (bg, edge, fg) = when (mark) {
                    SpotMark.DONE -> Triple(p.raised, p.border, p.secondary)
                    SpotMark.OPEN -> Triple(p.raised, p.caution, p.caution)
                    SpotMark.REPEAT -> Triple(MColors.overrideTrack, p.caution, p.caution)
                    SpotMark.NEXT -> Triple(MColors.selected, p.accent, p.accent)
                    SpotMark.LATER -> Triple(p.surface, p.text, p.text)
                }
                Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(7.dp)).background(bg).border(1.5.dp, edge, RoundedCornerShape(7.dp))
                    .testTag("swap-spot-${i + 1}"), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            Text("Grey: counted · Amber: flown again or open · Teal: first new spot", color = p.secondary, fontSize = 11.sp)
        }
        Gap(6.dp)
    }
    Text(r.headline, color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("swap-headline"))
    r.lines.forEachIndexed { i, l ->
        Text(l, color = if (l.contains("incomplete")) p.caution else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(vertical = 1.dp).testTag("swap-line-$i"))
    }
    if (!r.finished && r.resume > 0 && !running) {
        Gap(6.dp)
        Row(Modifier.fillMaxWidth().testTag("swap-overlap"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Fly again", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            for (k in 0..minOf(SwapWalk.MAX_OVERLAP, r.resume)) {
                val on = k == overlap
                Box(Modifier.width(52.dp).height(48.dp).clip(RoundedCornerShape(7.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.7f))
                    .border(1.dp, if (on) p.accent else p.border, RoundedCornerShape(7.dp)).clickable { onOverlap(k) }.testTag("swap-overlap-$k"),
                    contentAlignment = Alignment.Center) {
                    Text(if (k == 0) "None" else "$k", color = if (on) p.onLight else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
    if (running && session != null) {
        Gap(6.dp)
        MNote("The route is still running", "It carries on at ${session.targetSpot?.let { "spot ${it.index + 1}" } ?: "its next spot"}. " +
            "To fly counted spots again, end the route first, then start from the spot you want.", tone = MTone.INFO, modifier = Modifier.testTag("swap-still-running"))
    } else if (session != null) {
        Gap(6.dp)
        Text("A scan is running. End it in Scan an area before starting this mission.", color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
