package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.core.DjiAccount
import com.dronesurvey.core.FlyZone
import com.dronesurvey.core.FlyZoneView
import com.dronesurvey.core.FlyZones
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.NoticeKind
import com.dronesurvey.core.Units
import com.dronesurvey.core.ZoneCategory
import com.dronesurvey.core.ZoneNotice

/** Fly-zone colours, close to DJI Fly's own map: red restricted, blue authorization, orange enhanced warning, yellow warning. */
object ZoneColors {
    fun hex(c: ZoneCategory): String = when (c) {
        ZoneCategory.RESTRICTED -> "#E5383B"
        ZoneCategory.AUTHORIZATION -> "#3A86FF"
        ZoneCategory.ENHANCED_WARNING -> "#FF8C1A"
        ZoneCategory.WARNING -> "#FFD60A"
        ZoneCategory.UNKNOWN -> "#A0A8B8"
    }
    /** Height-limit areas (grey, like DJI Fly's altitude zones) and unlocked zones (green). */
    const val HEIGHT = "#8D99AE"
    const val UNLOCKED = "#2DC653"
    fun color(hex: String): Color = Color(android.graphics.Color.parseColor(hex))
}

private fun accountLine(v: FlyZoneView): String = when (v.account) {
    DjiAccount.SIGNED_IN, DjiAccount.SIGNED_IN_NOT_AUTHORIZED -> v.account.label + (v.accountName?.let { " as $it" } ?: "")
    else -> v.account.label
}

/**
 * Menu › Layers › Fly zones: DJI's zones round the drone, nearest first, the pilot's DJI account, and unlocks. Tap a zone that DJI lets
 * a pilot unlock to see DJI's statement; the unlock only happens when the pilot confirms it there.
 */
@Composable
fun FlyZonesPanel(
    modifier: Modifier, v: FlyZoneView, at: LatLon?, connected: Boolean,
    onUnlock: (FlyZone) -> Unit, onSignIn: () -> Unit, onSignOut: () -> Unit, onRefresh: () -> Unit,
    onLoadCustom: () -> Unit, onSetCustom: (Int, Boolean) -> Unit, onSample: () -> Unit, onClose: () -> Unit,
) {
    val p = LocalPalette.current
    CenterPanel("Fly zones", onClose, modifier.testTag("flyzones-panel")) {
        if (v.demo) { Text("Demo mode: these zones are pretend, round the demo drone. Nothing is sent to DJI.", color = p.demo, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(6.dp) }
        if (!v.supported) {
            Text(v.error ?: "DJI's fly-zone data isn't available yet. It needs the DJI app key accepted (internet once), then it works offline.",
                color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Gap(6.dp)
            Text("The drone still enforces DJI's fly zones by itself.", color = p.secondary, fontSize = 12.sp)
            return@CenterPanel
        }
        v.stateText?.let { Text("DJI says: $it", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold); Gap(6.dp) }

        // DJI account: needed only for unlocking
        Caption("DJI account (for unlocks)")
        Gap(4.dp)
        val signedIn = v.account == DjiAccount.SIGNED_IN || v.account == DjiAccount.SIGNED_IN_NOT_AUTHORIZED
        PanelRow(DsIcons.Info, accountLine(v), if (signedIn) "Tap to sign out" else "Opens DJI's own sign-in page. Your password goes to DJI, not to this app.",
            enabled = v.account != DjiAccount.NOT_AVAILABLE, onClick = if (signedIn) onSignOut else onSignIn)
        Gap(10.dp)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption(if (at != null) "Zones within about 20 km" else "Zones (no position yet)", Modifier.weight(1f))
            Text(if (v.loading) "Reading…" else "Refresh", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable(enabled = !v.loading && at != null, onClick = onRefresh).padding(8.dp))
        }
        v.error?.let { Text(it, color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold); Gap(4.dp) }
        v.database?.let { Text("DJI fly-zone database: $it", color = p.secondary, fontSize = 11.sp); Gap(4.dp) }
        // nearest first; a zone with no shape to measure goes last
        val list = v.zones.sortedBy { z -> at?.let { z.distanceM(it) } ?: Double.MAX_VALUE }
        if (list.isEmpty() && !v.loading) Text(if (at == null) "Waiting for the drone's or phone's position." else "DJI lists no fly zones nearby.", color = p.secondary, fontSize = 13.sp)
        for (z in list.take(40)) {
            ZoneRow(z, at, connected || v.demo, onUnlock)
            Gap(6.dp)
        }
        Legend()

        if (v.customUnlockSupported || v.customUnlocks.isNotEmpty()) {
            Gap(10.dp)
            Caption("Custom unlocks (from DJI's unlock website)")
            Gap(4.dp)
            PanelRow(DsIcons.Download, "Load my custom unlocks onto the drone", "Fetches what DJI approved for this drone and account", enabled = connected && signedIn, onClick = onLoadCustom)
            for (c in v.customUnlocks) {
                Gap(6.dp)
                PanelRow(null, c.name, (if (c.expired) "Expired · " else "") + listOf(c.start, c.end).filter { it.isNotBlank() }.joinToString(" to "),
                    checked = c.enabled, enabled = !c.expired || c.enabled) { onSetCustom(c.id, !c.enabled) }
            }
        }
        if (v.demo) {
            Gap(10.dp)
            PanelRow(DsIcons.Warn, "Show a sample DJI warning", "Try the warning panel (demo only)", onClick = onSample)
        }
    }
}

@Composable
private fun ZoneRow(z: FlyZone, at: LatLon?, canUnlock: Boolean, onUnlock: (FlyZone) -> Unit) {
    val p = LocalPalette.current
    val c = ZoneColors.color(if (z.unlocked) ZoneColors.UNLOCKED else ZoneColors.hex(z.category))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f))
            .border(1.5.dp, c.copy(alpha = 0.8f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(c))
        Column(Modifier.weight(1f)) {
            Text(z.name, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            val bits = listOfNotNull(
                z.category.label + if (z.unlocked) " · unlocked" + (z.unlockedUntil?.takeIf { it != "unlocked" }?.let { " until $it" } ?: "") else "",
                z.reason.takeIf { it.isNotBlank() },
                z.lowestHeightLimitM?.let { "height limit " + FlyZones.feet(it) },
                at?.let { a -> z.distanceM(a)?.let { d -> if (d <= 0.0) "you're inside" else Units.distance(d) + " away" } ?: "distance —" },
                listOf(z.startTime, z.endTime).filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.joinToString(" to "),
            )
            Text(bits.joinToString(" · "), color = p.secondary, fontSize = 11.sp)
        }
        if (z.selfUnlockable && !z.unlocked) {
            Box(Modifier.clip(RoundedCornerShape(6.dp)).background(if (canUnlock) p.accent else p.raised).clickable(enabled = canUnlock) { onUnlock(z) }
                .padding(horizontal = 10.dp, vertical = 8.dp).testTag("unlock-${z.id}")) {
                Text("Unlock", color = if (canUnlock) p.onLight else p.disabledText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun Legend() {
    val p = LocalPalette.current
    Gap(4.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((hex, label) in listOf(ZoneColors.hex(ZoneCategory.RESTRICTED) to "Restricted", ZoneColors.hex(ZoneCategory.AUTHORIZATION) to "Authorization",
            ZoneColors.hex(ZoneCategory.ENHANCED_WARNING) to "Enhanced", ZoneColors.hex(ZoneCategory.WARNING) to "Warning", ZoneColors.HEIGHT to "Height limit", ZoneColors.UNLOCKED to "Unlocked")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(ZoneColors.color(hex)))
                Text(" $label", color = p.secondary, fontSize = 10.sp)
            }
        }
    }
}

/**
 * The unlock statement (as DJI Fly shows one). The pilot reads it and taps the button themselves; the app never confirms
 * for them. If they aren't signed in, the button opens DJI's sign-in instead.
 */
@Composable
fun UnlockPanel(
    modifier: Modifier, zone: FlyZone, v: FlyZoneView, connected: Boolean, busy: Boolean, error: String?,
    onConfirm: () -> Unit, onSignIn: () -> Unit, onCancel: () -> Unit,
) {
    val p = LocalPalette.current
    val signedIn = v.account == DjiAccount.SIGNED_IN || v.account == DjiAccount.SIGNED_IN_NOT_AUTHORIZED || v.demo
    CenterPanel("Unlock ${zone.name}?", onCancel, modifier.testTag("unlock-panel"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                !signedIn -> DsButton("Sign in to DJI first", DsIcons.Info, Modifier.weight(1f), style = BtnStyle.ACCENT, width = null, onClick = onSignIn)
                else -> DsButton(if (busy) "Unlocking…" else "I confirm. Unlock it", DsIcons.Check, Modifier.weight(1f).testTag("unlock-confirm"), style = BtnStyle.ACCENT,
                    enabled = !busy && (connected || v.demo), width = null, onClick = onConfirm)
            }
            DsButton("Cancel", null, width = 110.dp, style = BtnStyle.QUIET, onClick = onCancel)
        }
    }) {
        Text(zone.category.meaning, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Gap(8.dp)
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.6f)).padding(10.dp)) {
            Text(FlyZones.unlockStatement(zone), color = p.text, fontSize = 13.sp)
        }
        Gap(8.dp)
        Text(if (v.demo) "Demo: this only marks the pretend zone." else "DJI checks the unlock on its servers and on the drone, and may refuse. If the drone still refuses after an unlock, restart it so it reloads the unlock.",
            color = p.secondary, fontSize = 12.sp)
        if (!connected && !v.demo) { Gap(6.dp); Text("Connect the drone first: the unlock is loaded onto it.", color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        error?.let { Gap(6.dp); Text("DJI said: $it", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    }
}

/**
 * A DJI fly-zone message that needs the pilot to see it and tap "I understand", like DJI Fly's pop-ups. Acknowledging only
 * closes the panel; it changes nothing on the drone, and the message stays in the warning banner while DJI still sends it.
 */
@Composable
fun ZoneNoticePanel(modifier: Modifier, n: ZoneNotice, v: FlyZoneView, onUnderstood: () -> Unit, onOpenZones: () -> Unit) {
    val p = LocalPalette.current
    val zones = v.zones.filter { it.id in n.zoneIds }
    val tint = severityColor(p, FlyZones.severity(n))
    val canUnlock = zones.any { it.selfUnlockable && !it.unlocked }
    CenterPanel(when (n.kind) { NoticeKind.SERIOUS -> "DJI fly-zone alert"; NoticeKind.RETURN_HOME -> "Return home and fly zones"; else -> "DJI fly-zone warning" }, null,
        modifier.testTag("zone-notice"), footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DsButton("I understand", DsIcons.Check, Modifier.weight(1f).testTag("zone-notice-ok"), style = BtnStyle.ACCENT, width = null, onClick = onUnderstood)
                if (canUnlock || zones.isNotEmpty()) DsButton(if (canUnlock) "Unlock options" else "Show zones", DsIcons.Layers, width = 150.dp, style = BtnStyle.QUIET, onClick = onOpenZones)
            }
        }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.Icon(DsIcons.Warn, null, Modifier.size(22.dp), tint = tint)
            Text(FlyZones.headline(n), color = tint, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        n.countdownSec?.let { Gap(4.dp); Text("Countdown from DJI: $it s", color = p.danger, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        Gap(6.dp)
        Text(FlyZones.advice(n, v.zones), color = p.text, fontSize = 13.sp)
        if (n.djiText.isNotBlank()) { Gap(6.dp); Text("DJI's message: ${n.djiText}", color = p.secondary, fontSize = 12.sp) }
        for (z in zones.take(4)) {
            Gap(4.dp)
            Text("• ${z.name} (${z.category.label.lowercase()}${if (z.unlocked) ", unlocked" else ""})", color = p.text, fontSize = 12.sp)
        }
    }
}

/**
 * One fly zone picked on the map (pack 06 frame 13): its ID, the part that was tapped, the height limit as DJI gives it
 * ("Not supplied" when DJI gives none) and how far its real edge is. Read only: nothing here changes the zone, the DJI
 * account or the drone. [part] is the tapped part's index in [FlyZone.parts], or null for a zone drawn as one circle.
 * [zone] is null when DJI's list no longer has the zone that was tapped.
 */
@Composable
fun ZoneDetailPanel(
    modifier: Modifier, zone: FlyZone?, part: Int?, from: LatLon?, fromLabel: String,
    onViewOnMap: (() -> Unit)?, onFlyZones: () -> Unit, onClose: () -> Unit,
) {
    val p = LocalPalette.current
    CenterPanel(zone?.category?.label ?: "Fly zone", onClose, modifier.testTag("zone-detail"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onViewOnMap != null && zone != null) DsButton("View on map", DsIcons.Center, Modifier.weight(1f).testTag("zone-detail-map"), style = BtnStyle.ACCENT, width = null, onClick = onViewOnMap)
            DsButton("Fly zones", DsIcons.Warn, Modifier.weight(1f), style = BtnStyle.QUIET, width = null, onClick = onFlyZones)
        }
    }) {
        Caption("Read only · DJI's data, nothing is sent")
        Gap(6.dp)
        if (zone == null) {
            Text("DJI's list for this area no longer has this zone. Open Fly zones for the current list.", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            return@CenterPanel
        }
        val tint = ZoneColors.color(if (zone.unlocked) ZoneColors.UNLOCKED else ZoneColors.hex(zone.category))
        val sel = part?.let { zone.parts.getOrNull(it) }
        DetailRow("Zone", zone.name)
        DetailRow("Zone ID", zone.id.toString(), tint)
        DetailRow("Kind", listOfNotNull(zone.category.label, zone.reason.takeIf { it.isNotBlank() }, if (zone.unlocked) "unlocked" else null).joinToString(" · "))
        DetailRow("Part", when {
            zone.parts.isEmpty() -> "One circle"
            sel != null -> "Part ${(part ?: 0) + 1} of ${zone.parts.size} · " + if (sel.isPolygon) "polygon" else "circle"
            else -> "${zone.parts.size} part${if (zone.parts.size == 1) "" else "s"}"
        })
        // DJI gives a height limit only for some parts; a missing one is shown as missing, never as a number
        val limit = if (sel != null) sel.maxHeightM?.takeIf { it > 0 } else zone.lowestHeightLimitM
        DetailRow(if (sel != null) "Part height limit" else "Height limit", limit?.let { FlyZones.feet(it) } ?: "Not supplied")
        val d = from?.let { if (sel != null) sel.distanceM(it) else if (part == null) zone.distanceM(it) else null }
        DetailRow("Edge", when {
            from == null -> "— (no position yet)"
            d == null -> "—"
            d <= 0.0 -> "Inside"
            else -> Units.distance(d) + " " + fromLabel
        })
        listOf(zone.startTime, zone.endTime).filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { DetailRow("Applies", it.joinToString(" to ")) }
        Gap(4.dp)
        Text(zone.category.meaning, color = p.secondary, fontSize = 12.sp)
    }
}

@Composable
internal fun DetailRow(label: String, value: String, valueColor: Color? = null) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(value, color = valueColor ?: p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
    }
}
