package com.dronesurvey.app.fork

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.HoldBar
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.AutoStickGuard
import com.dronesurvey.core.AutoStickGuard.State
import com.dronesurvey.core.FailSafe
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.StickMove
import com.dronesurvey.core.StickPositions
import com.dronesurvey.core.TestMoves

/** How to take the sticks back if they don't respond (research spec finding 3 and S10). */
const val ESCAPE = "If the sticks don't respond, flip the remote's mode switch to Sport and straight back to Normal, then fly."

/** Demo-only buttons for trying the fallbacks with no drone. */
data class DemoStickControls(
    val weak: Boolean, val lost: Boolean,
    val onWeak: (Boolean) -> Unit, val onLost: (Boolean) -> Unit, val onNudge: () -> Unit,
)

/** Two stick boxes (Mode 2: left turns and climbs, right flies), a dot for each stick. */
@Composable
fun StickPair(label: String, sticks: StickPositions?, color: Color, modifier: Modifier = Modifier, note: String? = null) {
    val p = LocalPalette.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Gap(2.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StickBox(sticks?.leftX, sticks?.leftY, color)
            StickBox(sticks?.rightX, sticks?.rightY, color)
        }
        if (note != null) Text(note, color = p.secondary, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun StickBox(x: Double?, y: Double?, color: Color) {
    val p = LocalPalette.current
    Canvas(Modifier.size(46.dp).clip(RoundedCornerShape(6.dp)).background(p.raised.copy(alpha = 0.7f)).border(1.dp, p.border, RoundedCornerShape(6.dp))) {
        val c = Offset(size.width / 2, size.height / 2)
        drawLine(p.border, Offset(c.x, 4f), Offset(c.x, size.height - 4f), 1.5f)
        drawLine(p.border, Offset(4f, c.y), Offset(size.width - 4f, c.y), 1.5f)
        if (x == null || y == null) return@Canvas
        val r = size.width / 2 - 8f
        val d = Offset(c.x + (x.toFloat() * r), c.y - (y.toFloat() * r))
        if (x != 0.0 || y != 0.0) drawLine(color, c, d, 3f)
        drawCircle(color, 7f, d)
        drawCircle(p.base, 7f, d, style = Stroke(1.5f))
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, current: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(if (selected) p.accent else p.raised)
        .border(if (current) 2.dp else 1.dp, if (current) p.text else p.border, RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center) {
        Text(text + if (current) " ✓" else "", color = if (selected) p.onLight else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun BigStop(onStop: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier.height(52.dp).clip(RoundedCornerShape(8.dp)).background(p.danger).clickable(onClick = onStop).padding(horizontal = 14.dp)
        .testTag("sticks-stop").semantics { contentDescription = "Stop automated sticks" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(DsIcons.Stop, null, Modifier.size(22.dp), tint = p.text)
        Text("STOP · hover", color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun SmallButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.height(44.dp).clip(RoundedCornerShape(8.dp)).background(p.raised).border(1.dp, p.border, RoundedCornerShape(8.dp)).clickable(onClick = onClick)
        .padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** A hold bar for a local (screen-only) action: the gate is answered at once, so the next press can start. */
@Composable
private fun LocalHold(label: String, key: Any, enabled: Boolean = true, modifier: Modifier = Modifier.fillMaxWidth(), onFire: () -> String?) {
    val gate = remember(label) { HoldGate() }
    HoldBar(label, gate, key, modifier, enabled = enabled) { gate.result(onFire()) }
}

private fun stateLine(s: State, v: AutoSticksView): Pair<String, String?> = when (s) {
    State.Off -> "Off" to null
    is State.Disarmed -> "On, not armed" to s.note
    is State.Armed -> "Armed: you're flying, nothing moves until you start a move" to s.note
    is State.Countdown -> "Moving in ${v.countdownSec ?: 0} s" to s.move.label
    is State.Starting -> "Switching to virtual sticks" to s.move.label
    is State.Moving -> "Moving" to s.move.label
    is State.Braking -> "Stopping" to null
    is State.Holding -> "Weak link: hovering (${v.weakForSec ?: 0} of ${AutoStickGuard.WEAK_LINK_MS / 1000} s)" to "Locks if it stays weak."
    is State.Locked -> "Locked" to s.reason
}

/**
 * Automated sticks panel (feature fork). Off until the pilot holds to turn it on; then arm (hold), pick a move and start it
 * (hold). Every move waits 5 seconds with the preview before anything is sent. STOP is a plain tap.
 */
@Composable
fun SticksPanel(
    modifier: Modifier, v: AutoSticksView, demo: Boolean, demoControls: DemoStickControls?,
    onTurnOn: () -> Unit, onTurnOff: () -> Unit, onArm: () -> String?, onDisarm: () -> Unit, onStart: (StickMove) -> String?,
    onStop: () -> Unit, onClearLock: () -> String?, onSetFailSafe: (FailSafe) -> Unit, onClose: () -> Unit,
) {
    val p = LocalPalette.current
    CenterPanel("Automated sticks", onClose, modifier.testTag("sticks-panel"), tag = "PRE-ALPHA", tagColor = p.caution) {
        if (!v.on) {
            Text("The app moves the drone with DJI's virtual sticks, one short move at a time. For trying in demo mode and DJI's simulator before any real flight.",
                color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Gap(6.dp)
            Text("• It never arms, takes off or moves without your press, and only while the drone is already flying.\n" +
                "• Every move waits 5 seconds first, showing where it will push the sticks. Tap STOP any time; touching the sticks or pressing pause also stops it.\n" +
                "• If the remote's link is weak, it stops sending (the drone hovers); weak for 5 seconds locks it until you clear it and arm again.\n" +
                "• If the signal is lost completely, the app can't reach the drone; the drone's own signal-loss setting (below, once on) decides.\n" +
                "• Close DJI Fly fully first, so only this app is in charge.\n" +
                "• $ESCAPE Practise that flip before the first automated move.",
                color = p.secondary, fontSize = 12.sp)
            Gap(8.dp)
            if (!v.supported) Text("This drone can't take virtual sticks.", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            else LocalHold("Hold to turn on · 1 s", "on") { onTurnOn(); null }
        } else SticksPanelOn(v, demo, demoControls, onTurnOff, onArm, onDisarm, onStart, onStop, onClearLock, onSetFailSafe)
    }
}

@Composable
private fun SticksPanelOn(
    v: AutoSticksView, demo: Boolean, demoControls: DemoStickControls?,
    onTurnOff: () -> Unit, onArm: () -> String?, onDisarm: () -> Unit, onStart: (StickMove) -> String?,
    onStop: () -> Unit, onClearLock: () -> String?, onSetFailSafe: (FailSafe) -> Unit,
) {
    val p = LocalPalette.current
    val s = v.state
    var chosenMove by remember { mutableStateOf(TestMoves.all.first()) }
    var chosenFs by remember { mutableStateOf<FailSafe?>(null) }
    Column {
        // where things stand
        val (title, note) = stateLine(s, v)
        val locked = s is State.Locked
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (locked) p.danger else p.raised.copy(alpha = 0.55f)).padding(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("sticks-state"))
                if (note != null) Text(note, color = if (locked) p.text else p.secondary, fontSize = 12.sp)
                if (v.message != null && v.message != note) Text(v.message, color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (v.escapeHint || locked) {
            Gap(6.dp)
            Text(ESCAPE, color = if (v.escapeHint) p.danger else p.secondary, fontSize = if (v.escapeHint) 14.sp else 12.sp, fontWeight = FontWeight.Bold)
        }
        Gap(8.dp)

        // the main action for this state
        when {
            v.active -> BigStop(onStop, Modifier.fillMaxWidth())
            locked -> {
                if ((s as State.Locked).landFirst) Text("Land, then take off by hand before this can be cleared.", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                LocalHold("Hold to clear the lockout · 1 s", listOf("clear", s.landFirst), enabled = !s.landFirst) { onClearLock() }
            }
            s is State.Disarmed -> {
                if (v.armBlock != null) Text(v.armBlock, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                LocalHold("Hold to arm · 1 s", listOf("arm", v.armBlock == null), enabled = v.armBlock == null) { onArm() }
            }
            s is State.Armed -> {
                Text("Pick a test move. Each is a few feet at walking pace.", color = p.secondary, fontSize = 12.sp)
                Gap(4.dp)
                TestMoves.all.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { m -> Chip(m.label, m.id == chosenMove.id, false, Modifier.weight(1f)) { chosenMove = m } }
                    }
                    Gap(6.dp)
                }
                if (v.startBlock != null) Text(v.startBlock, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                LocalHold("Hold to start: ${chosenMove.label} · 1 s", listOf("start", chosenMove.id, v.startBlock == null), enabled = v.startBlock == null) { onStart(chosenMove) }
                Gap(6.dp)
                SmallButton("Disarm", Modifier.fillMaxWidth(), onDisarm)
            }
        }
        Gap(10.dp)

        // the sticks: what's coming, what's sent, what the pilot is doing
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            StickPair("Next move", v.preview?.asSticks() ?: StickPositions.CENTRE, p.caution)
            StickPair("Sent now", v.live.asSticks(), p.accent)
            StickPair("Your sticks", v.pilot.sticks, p.text, note = if (v.pilot.sticks == null) "not reported" else null)
        }
        Gap(10.dp)

        // the drone's own choice when the signal is lost completely (hidden mid-move, so the countdown, STOP and sticks fit)
        if (!v.active) {
        Text("If the signal is lost completely, the drone will:", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Gap(4.dp)
        val pick = chosenFs ?: v.failSafe
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(FailSafe.HOVER, FailSafe.LAND, FailSafe.RETURN_HOME).forEach { f ->
                Chip(f.label, f == pick, f == v.failSafe, Modifier.weight(1f)) { chosenFs = f }
            }
        }
        Gap(4.dp)
        Text(if (v.failSafe == FailSafe.UNKNOWN && chosenFs == null) FailSafe.UNKNOWN.explain else pick.explain, color = p.secondary, fontSize = 12.sp)
        if (pick == FailSafe.RETURN_HOME) v.returnHeightM?.let { h ->
            Text("Return height: ${com.dronesurvey.core.Units.ft(h.toDouble())} above takeoff. Trees upslope of takeoff can be taller than that.",
                color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        val fs = chosenFs
        if (fs != null && fs != v.failSafe) {
            Gap(6.dp)
            LocalHold("Hold to set the drone to: ${fs.label} · 1 s", listOf("fs", fs, v.active), enabled = !v.active) { onSetFailSafe(fs); chosenFs = null; null }
        }
        Gap(4.dp)
        Text("This is DJI's own setting on the drone; DJI Fly shows it too. The app can't run a hover timer after the signal is gone.",
            color = p.secondary, fontSize = 11.sp)
        }

        if (demo && demoControls != null) {
            Gap(10.dp)
            Text("Demo tests", color = p.demo, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Gap(4.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Weak link", demoControls.weak, false, Modifier.weight(1f).testTag("demo-weak")) { demoControls.onWeak(!demoControls.weak) }
                Chip("Lose link", demoControls.lost, false, Modifier.weight(1f)) { demoControls.onLost(!demoControls.lost) }
                Chip("Nudge sticks", false, false, Modifier.weight(1f)) { demoControls.onNudge() }
            }
        }

        if (!v.active) {
            Gap(10.dp)
            SmallButton("Turn automated sticks off", Modifier.fillMaxWidth(), onTurnOff)
        }
    }
}

/**
 * Always on top while automation is doing something: the countdown with the preview and live sticks, what it is doing,
 * and a big STOP. After a lockout, a short notice that opens the panel.
 */
@Composable
fun SticksOverlay(v: AutoSticksView, modifier: Modifier, onStop: () -> Unit, onOpen: () -> Unit) {
    val p = LocalPalette.current
    val s = v.state
    if (!v.active && s !is State.Locked && !v.escapeHint) return
    Column(modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(12.dp)).background(p.surface.copy(alpha = 0.96f))
        .border(2.dp, if (s is State.Locked || s is State.Holding) p.danger else p.caution, RoundedCornerShape(12.dp))
        .padding(10.dp).testTag("sticks-overlay"), horizontalAlignment = Alignment.CenterHorizontally) {
        if (s is State.Locked) {
            Row(Modifier.clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(DsIcons.Warn, null, Modifier.size(20.dp), tint = p.danger)
                Column(Modifier.weight(1f, fill = false)) {
                    Text("Automated sticks locked", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(s.reason, color = p.secondary, fontSize = 12.sp)
                    Text(ESCAPE, color = if (v.escapeHint) p.danger else p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Icon(DsIcons.Right, null, Modifier.size(18.dp), tint = p.secondary)
            }
        } else {
        when (s) {
            is State.Countdown -> Text("Moving in ${v.countdownSec ?: 0} s: ${s.move.label}", color = p.caution, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("sticks-countdown"))
            is State.Starting -> Text("Starting: ${s.move.label}", color = p.caution, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            is State.Moving -> Text("Moving: ${s.move.label}", color = p.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            is State.Braking -> Text("Stopping", color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            is State.Holding -> Text("Weak link: hovering (${v.weakForSec ?: 0} of ${AutoStickGuard.WEAK_LINK_MS / 1000} s)", color = p.danger, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            else -> {}
        }
        if (v.escapeHint) Text(ESCAPE, color = p.danger, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Gap(6.dp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            StickPair("Next move", v.preview?.asSticks() ?: StickPositions.CENTRE, p.caution)
            StickPair("Sent now", v.live.asSticks(), p.accent)
            Spacer(Modifier.width(4.dp))
            BigStop(onStop)
        }
        }
    }
}
