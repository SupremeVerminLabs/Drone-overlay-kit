package com.dronesurvey.app.companion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dronesurvey.app.fork.ScreenStick
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.PagedSheet
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.RemoteSticks
import com.dronesurvey.core.StickPositions

/**
 * Second phone sticks (core/RemoteSticks.kt). On the second phone: the two sticks in the bottom corners of the video, a status
 * line and Give back. They're live only once the main phone's guard is flying them; before that they're greyed and centred.
 * Leaving the app gives the sticks back.
 */
@Composable
fun SecondPhoneSticksPad(client: CompanionClient, s: SticksView, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val owner = LocalLifecycleOwner.current
    val c by rememberUpdatedState(client)
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) c.endSticks() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val live = s.state == "live"
    var pos by remember { mutableStateOf(StickPositions.CENTRE) }
    Box(modifier.fillMaxSize()) {
        ScreenStick("TURN · CLIMB", live, Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 10.dp).testTag("companion-stick-left")) { x, y ->
            pos = pos.copy(leftX = x, leftY = y); client.padSticks(pos)
        }
        ScreenStick("FLY", live, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 10.dp).testTag("companion-stick-right")) { x, y ->
            pos = pos.copy(rightX = x, rightY = y); client.padSticks(pos)
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).width(300.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val pct = s.pct?.let { "link $it %" } ?: "link measuring"
            val (text, tint) = when (s.state) {
                "asked" -> "Waiting for the pilot's hold · $pct" to SuggestPurple
                "warn" -> ("5 second warning" + (s.countdownSec?.let { " · $it s" } ?: "") + " · $pct") to p.caution
                "live" -> "You're flying · $pct" to p.accent
                else -> "Handing back to the pilot" to p.caution
            }
            SpChip(text, DsIcons.Hand, Modifier.testTag("companion-sticks-state"), tint = tint, border = tint)
            s.limit?.takeIf { live }?.let { SpChip(it, DsIcons.Warn, Modifier.testTag("companion-sticks-limit"), tint = p.caution, border = p.caution, fontSp = 12f) }
            SpButton("Give back sticks", DsIcons.Hand, Modifier.width(220.dp).testTag("companion-sticks-give-back"), kind = SpKind.TINTED) { client.endSticks() }
        }
    }
}

/** The main phone's card for the second phone's ask: hold to hand over the sticks, or keep them. */
@Composable
fun SticksAskPanel(modifier: Modifier, from: String, askAt: Long, pct: Int?, real: Boolean, sticksOn: Boolean, onGive: () -> String?, onDecline: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val gate = remember(askAt) { HoldGate() }
    PagedSheet("$from asks for the sticks", onClose, modifier.testTag("companion-sticks-card"), icon = null, tag = "STICKS", tagColor = SuggestPurple,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                SpButton("Keep them", null, Modifier.weight(1f).testTag("companion-sticks-decline"), onClick = onDecline)
                com.dronesurvey.app.ui.HoldBar("Hold to hand over", gate, askAt, Modifier.weight(1.8f).testTag("companion-sticks-give")) { gate.result(onGive()) }
            }
        }) {
        Text("Link to $from: " + (pct?.let { "$it %" } ?: "measuring") + " (needs ${RemoteSticks.HANDBACK_PCT} % to start and to keep flying).",
            color = if (pct != null && pct >= RemoteSticks.HANDBACK_PCT) p.text else p.caution, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("After the 5 second warning $from flies with its two sticks, slowly, through the usual automated-sticks checks. " +
            "Your sticks, pause, STOP, Stop on the second phone, either app leaving the screen, or the link under ${RemoteSticks.HANDBACK_PCT} % " +
            "hand control straight back to your remote.", color = p.secondary, fontSize = 12.sp)
        if (!sticksOn) Text("Turn on automated sticks first: Menu › Flight › Automated sticks.", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(if (real) "Real drone: untested in real flight. Keep your thumbs on the sticks." else "Demo drone and DJI simulator only, unless you turn on real flight in the Second phone panel.",
            color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** The pilot's two switches in the Second phone panel: allow the ask (off at each start), and allow real flight (saved, off by default). */
@Composable
fun SticksRows(allowed: Boolean, onAllowed: (Boolean) -> Unit, real: Boolean, onReal: (Boolean) -> Unit) {
    com.dronesurvey.app.ui.PanelRow(DsIcons.Hand, "Second phone can ask for the sticks",
        "Off at each start. Starts on your hold; your sticks take over at any time.",
        Modifier.testTag("companion-sticks-switch"), checked = allowed) { onAllowed(!allowed) }
    if (allowed) com.dronesurvey.app.ui.PanelRow(DsIcons.Warn, "Second phone sticks on a real drone",
        "Untested in real flight. Off: demo drone and DJI simulator only.",
        Modifier.testTag("companion-sticks-real"), checked = real) { onReal(!real) }
}
