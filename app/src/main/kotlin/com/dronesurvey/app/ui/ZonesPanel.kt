package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.app.drone.DroneSource
import com.dronesurvey.core.FlySafeAlert
import com.dronesurvey.core.FlySafeLevel
import com.dronesurvey.core.FlyZone
import com.dronesurvey.core.FlyZones
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import com.dronesurvey.core.ZoneCategory

/** Map and list colour for each kind of DJI zone: restricted red, authorization amber, enhanced warning orange, warning yellow. */
fun zoneHex(c: ZoneCategory): String = when (c) {
    ZoneCategory.RESTRICTED -> "#FF3B3B"
    ZoneCategory.AUTHORIZATION -> "#FFB300"
    ZoneCategory.ENHANCED_WARNING -> "#FF7A1A"
    ZoneCategory.WARNING -> "#FFE14D"
    ZoneCategory.OTHER -> "#9FB3C4"
}

private fun zoneColor(c: ZoneCategory) = Color(android.graphics.Color.parseColor(zoneHex(c)))

/** What an unlock shows while and after it runs. */
private sealed interface UnlockState {
    data object Ready : UnlockState
    data object Sending : UnlockState
    data object Done : UnlockState
    data class Failed(val error: String) : UnlockState
}

/**
 * "DJI fly zones" (Menu): the pilot's DJI account, the zones nearby most serious first, and Unlock on authorization zones
 * the pilot may fly in. DJI's firmware enforces every zone; this panel only shows them and asks DJI for an unlock.
 */
@Composable
fun ZonesPanel(modifier: Modifier, source: DroneSource, t: Telemetry, demo: Boolean, onClose: () -> Unit, toast: (String?) -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val info by source.zones.collectAsState()
    // ask again every time the panel opens
    LaunchedEffect(source) { source.refreshZones() }
    var unlocking by remember { mutableStateOf<FlyZone?>(null) }
    var unlockSeq by remember { mutableStateOf(0) }
    var unlockState by remember { mutableStateOf<UnlockState>(UnlockState.Ready) }
    var signingIn by remember { mutableStateOf(false) }

    val u = unlocking
    if (u != null) {
        // ---- hold-to-confirm for one unlock ----
        val gate = remember(unlockSeq) { HoldGate() }
        val canNow = info.account.canUnlock && (t.connected || demo) && u.canUnlock
        val key = listOf(source, t.connected, info.account, u.id, demo, canNow)
        CenterPanel("Unlock ${u.name}?", onClose = { unlocking = null }, modifier = modifier, footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (unlockState is UnlockState.Done) {
                    DsButton("Done", DsIcons.Check, Modifier.weight(1f), style = BtnStyle.ACCENT, width = null) { unlocking = null }
                } else {
                    HoldBar(if (unlockState is UnlockState.Sending) "Asking DJI…" else "Hold to unlock · 1 s", gate, key,
                        Modifier.weight(1f).widthIn(max = 309.dp), enabled = canNow && unlockState !is UnlockState.Sending) {
                        unlockState = UnlockState.Sending
                        source.unlockZone(u.id) { e ->
                            gate.result(e)
                            unlockState = if (e == null) UnlockState.Done else UnlockState.Failed(e)
                        }
                    }
                    Box(Modifier.width(110.dp).height(50.dp).clip(RoundedCornerShape(8.dp)).background(p.raised).border(1.5.dp, p.border, RoundedCornerShape(8.dp))
                        .clickable { unlocking = null }, contentAlignment = Alignment.Center) {
                        Text("Cancel", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }) {
            Text("Only unlock this zone if you are allowed to fly there (for example you hold the authorization it needs). " +
                "The unlock is recorded on your DJI account and saved on the connected drone.", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            if (demo) { Gap(6.dp); Text("Demo mode: nothing is sent to DJI; the pretend zone changes here only.", color = p.demo, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
            Gap(8.dp)
            when (val st = unlockState) {
                is UnlockState.Done -> Text(if (demo) "Unlocked. Demo: nothing was sent to DJI." else "DJI unlocked it. Refreshing the list…",
                    color = p.goingHome, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                is UnlockState.Failed -> Text("DJI said no: ${st.error}\nNothing was retried.", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                is UnlockState.Sending -> Text("Sent. Waiting for DJI to answer…", color = p.secondary, fontSize = 13.sp)
                is UnlockState.Ready -> Text(when {
                    !info.account.canUnlock -> "Sign in to your DJI account first."
                    !t.connected && !demo -> "Connect the drone first: the unlock is saved on the aircraft."
                    !u.canUnlock -> "This zone can't be unlocked."
                    else -> "Release early to cancel the hold."
                }, color = if (canNow) p.accent else p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        return
    }

    CenterPanel("DJI fly zones", onClose, modifier.testTag("zones-panel")) {
        // ---- the DJI account ----
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Caption("DJI account" + if (info.demo) " (demo)" else "")
                Text(info.account.label, color = if (info.account.canUnlock) p.goingHome else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            if (!info.account.canUnlock) DsButton(if (signingIn) "Opening…" else "Sign in to DJI", DsIcons.Link, width = 150.dp, enabled = !signingIn) {
                signingIn = true
                source.signInToDji(ctx) { e -> signingIn = false; toast(e) }
            }
        }
        Text("DJI's own sign-in page opens. You type your password there; this app never sees it.", color = p.secondary, fontSize = 11.sp)
        Gap(8.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                info.loading -> "Loading…"
                info.zones.isEmpty() -> "No zones listed"
                else -> "${info.zones.size} zone" + (if (info.zones.size == 1) "" else "s") + " nearby"
            }, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            DsButton("Refresh", DsIcons.Switch, width = 120.dp, enabled = !info.loading) { source.refreshZones() }
        }
        info.message?.let { Gap(4.dp); Text(it, color = if (info.supported) p.secondary else p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        if (source is DemoDrone) {
            Gap(6.dp)
            PanelRow(DsIcons.Warn, "Show a pretend DJI warning", "Demo only: practise the warning panel. Nothing is sent.") { source.showPretendAlert(); onClose() }
        }
        Gap(8.dp)
        // ---- the zones, most serious first, then nearest ----
        val pos = t.position
        for (z in FlyZones.sorted(info.zones, pos)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(14.dp).clip(CircleShape).background(zoneColor(z.category)).border(1.dp, p.text, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(z.name, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(z.category.label + " · " + FlyZones.distanceText(pos, z) +
                        (z.heightLimitM?.takeIf { it > 0 }?.let { " · height limit " + Units.ft(it.toDouble()) } ?: ""),
                        color = zoneColor(z.category), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(z.category.meaning, color = p.secondary, fontSize = 11.sp)
                    z.unlockedUntil?.let { Text("Unlocked until $it", color = p.goingHome, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                }
                if (z.canUnlock) DsButton("Unlock", DsIcons.Check, width = 104.dp, enabled = info.account.canUnlock && (t.connected || demo)) {
                    unlockSeq++; unlockState = UnlockState.Ready; unlocking = z
                }
            }
        }
    }
}

/**
 * A DJI FlySafe notice that needs the pilot to read it: opens over the screen until "I understand". The notice stays in
 * the warnings list for as long as DJI reports it, whether or not it was acknowledged.
 */
@Composable
fun FlySafePanel(alert: FlySafeAlert, modifier: Modifier, onAcknowledge: () -> Unit) {
    val p = LocalPalette.current
    CenterPanel(alert.level.title, onClose = null, modifier = modifier.testTag("flysafe-panel"), footer = {
        DsButton("I understand", DsIcons.Check, Modifier.fillMaxWidth(), style = BtnStyle.ACCENT, width = null, onClick = onAcknowledge)
    }) {
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (alert.level == FlySafeLevel.WARNING) p.caution else p.danger).padding(8.dp)) {
            Text(alert.summary(), color = if (alert.level == FlySafeLevel.WARNING) p.onLight else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        if (alert.zoneNames.isNotEmpty()) {
            Gap(8.dp)
            Caption("Zones")
            for (n in alert.zoneNames) Text(n, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Gap(8.dp)
        Text("This comes from DJI and DJI enforces it on the drone. It stays in the warnings list at the top while it applies. " +
            "If DJI asks you to confirm before take-off and take-off is refused here, confirm it in DJI Fly.", color = p.secondary, fontSize = 12.sp)
    }
}
