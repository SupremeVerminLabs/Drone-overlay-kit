package com.dronesurvey.app.fork

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.HoldBar
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.Authority
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.Motion
import com.dronesurvey.core.RetracePath
import com.dronesurvey.core.Units
import java.util.Locale

/** The line that goes with every view of this feature: what it is, and that it can't be perfect. */
const val RETRACE_LABEL = "Flown with stick emulation (virtual sticks): it follows the recorded path as closely as it can, but it can't be perfect. " +
    "Watch the drone and be ready to take over."

/**
 * Return along my path (default off): opened from Return home's confirm. On, arm, then start, each its own hold; the usual 5-second
 * warning and STOP follow. A real drone in the air refuses it in this build.
 */
@Composable
fun RetracePanel(
    modifier: Modifier, v: AutoSticksView, demo: Boolean,
    onTurnOn: () -> Unit, onArm: () -> String?, onStart: () -> String?, onDisarm: () -> Unit, onClose: () -> Unit,
) {
    val p = LocalPalette.current
    CenterPanel("Return along my path", onClose, modifier.testTag("retrace-panel"), tag = "TEST", tagColor = p.caution, footer = {
        Column {
            val r = v.retrace
            when {
                v.active && v.motion is Motion.Retrace -> Text("Running. STOP is at the top of the screen.", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                !v.enabled -> Hold("Hold to turn on automated sticks · 1 s", listOf("on", v.supported), v.supported) { onTurnOn(); null }
                v.auth == Authority.ARMED -> {
                    r?.startBlock?.let { Text(it, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    Hold("Hold to return along my path · 1 s", listOf("go", r?.startBlock == null), r?.startBlock == null) { onStart() }
                    Gap(6.dp)
                    Text("Disarm", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("retrace-disarm").clickable(onClick = onDisarm).padding(vertical = 8.dp))
                }
                else -> {
                    r?.armBlock?.let { Text(it, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    Hold("Hold to arm the return · 1 s", listOf("arm", r?.armBlock == null), r?.armBlock == null) { onArm() }
                }
            }
        }
    }) {
        Text(RETRACE_LABEL, color = p.text, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("retrace-label"))
        Gap(6.dp)
        Text("Untested in real flight. This build flies it on the demo drone and in DJI's simulator only; a real drone in the air refuses it. " +
            "DJI's own Return home and signal-loss setting are unchanged.", color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Gap(8.dp)
        val r = v.retrace
        val s = r?.spec
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.45f)).padding(8.dp).testTag("retrace-summary")) {
            if (s == null) Text(r?.problems?.firstOrNull() ?: "Waiting for the drone's position.", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            else {
                Row2("Path back", "${Units.distance(s.lengthM)} · ${s.stretches} stretches · ${s.sharpTurns} sharp turns")
                Row2("Height", "at least the path's own, plus ${Units.ft(RetracePath.HEIGHT_MARGIN_M)} (highest ${Units.ft(s.highestM)})")
                Row2("Speed", "${Units.mph(RetracePath.SPEED_MS)}, ${Units.mph(RetracePath.TIGHT_SPEED_MS)} at sharp turns and where you flew slowly")
                r.timeS?.let { Row2("Time", "about ${Units.clock(it.toInt())}") }
                r.batteryNeedPct?.let { Row2("Battery", String.format(Locale.US, "about %.0f%%, keeping %d%% in reserve", it, RetracePath.RESERVE_PCT)) }
            }
        }
        Gap(8.dp)
        Text("It stops and hovers if you touch the sticks or press pause, the link or GPS gets weak, the battery can't cover the rest, " +
            "it drifts more than ${Units.ft(RetracePath.CORRIDOR_M)} off the path, or a front obstacle sensor sees something within ${Units.ft(RetracePath.OBSTACLE_STOP_M)} " +
            "(drones without front sensors, like the Mini 2, see nothing). It ends hovering over the start of the path: land by hand.",
            color = p.secondary, fontSize = 12.sp)
        r?.problems?.drop(if (s == null) 1 else 0)?.forEach { Gap(4.dp); Text(it, color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        if (demo) { Gap(6.dp); Text("Demo mode: this flies the pretend drone only.", color = p.demo, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun Row2(label: String, value: String) {
    val p = LocalPalette.current
    Text(buildString { append(label); append(": "); append(value) }, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 1.dp))
}

@Composable
private fun Hold(label: String, key: Any, enabled: Boolean, onFire: () -> String?) {
    val gate = remember(label) { HoldGate() }
    HoldBar(label, gate, key, Modifier.fillMaxWidth(), enabled = enabled) { gate.result(onFire()) }
}
