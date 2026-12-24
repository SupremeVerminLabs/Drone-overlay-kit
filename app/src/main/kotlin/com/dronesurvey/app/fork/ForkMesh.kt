package com.dronesurvey.app.fork

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Units
import com.dronesurvey.core.mesh.MeshBook
import com.dronesurvey.core.mesh.MeshNode
import java.util.Locale

/** Mesh node colours: live nodes in the pilot blue family, old ones muted grey (pack 03 O). */
object MeshColors {
    const val LIVE_HEX = "#B79CFF"
    const val STALE_HEX = "#7D8B96"
    val LIVE = Color(0xFFB79CFF)
}

/** "Mesh nodes" (pack 03 O01-O03, P01/P02): connect on press, the nodes heard, and Send my drone's position once. */
@Composable
fun MeshPanel(
    modifier: Modifier, view: MeshView, devices: List<MeshDevice>, bluetoothProblem: String?, drone: LatLon?, fixAgeMs: Long?, nowMs: Long,
    onConnect: (MeshDevice) -> Unit, onDisconnect: () -> Unit, onSend: () -> String?, onClose: () -> Unit,
) {
    val pal = LocalPalette.current
    var reviewing by remember { mutableStateOf(false) }
    var refusal by remember { mutableStateOf<String?>(null) }
    val live = view.state == MeshLinkState.LIVE
    val stateWord = when (view.state) {
        MeshLinkState.OFF -> "NOT CONNECTED"; MeshLinkState.CONNECTING -> "CONNECTING"; MeshLinkState.LIVE -> "LISTENING"
        MeshLinkState.LOST -> "LINK LOST"; MeshLinkState.FAILED -> "NOT CONNECTED"
    }
    CenterPanel("Mesh nodes", onClose, modifier.testTag("mesh-panel"), tag = stateWord + (view.radioName?.let { " / $it" } ?: ""),
        tagColor = if (live) pal.accent else if (view.state == MeshLinkState.LOST) pal.caution else pal.secondary) {
        view.message?.let { Text(it, color = if (view.state == MeshLinkState.FAILED || view.state == MeshLinkState.LOST) pal.caution else pal.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(6.dp) }

        if (reviewing) {
            // P01: review destination and the exact fix before the one send
            val ch = view.channelName?.let { if (it.isBlank()) "your radio's primary channel (preset name)" else "channel “$it”" } ?: "your radio's primary channel"
            Text("Send the drone's position once", color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Gap(4.dp)
            Text("To: everyone on $ch", color = pal.text, fontSize = 14.sp)
            Text("Fix: " + (drone?.let { String.format(Locale.US, "%.6f, %.6f", it.lat, it.lon) } ?: "none") +
                (fixAgeMs?.let { " · " + (it / 1000) + " s old" } ?: ""), color = pal.text, fontSize = 14.sp, modifier = Modifier.testTag("mesh-fix"))
            Text("One packet, no retries. Anyone on that channel sees where the drone is.", color = pal.secondary, fontSize = 12.sp)
            Gap(8.dp)
            refusal?.let { Text(it, color = pal.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(6.dp) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button("Cancel", Modifier.weight(1f)) { reviewing = false; refusal = null }
                Button(if (view.sending) "Sending…" else "Send once", Modifier.weight(1.4f).testTag("mesh-send"), primary = true, enabled = !view.sending) {
                    val why = onSend(); refusal = why; if (why == null) reviewing = false
                }
            }
            return@CenterPanel
        }

        if (!live && view.state != MeshLinkState.CONNECTING) {
            Text("Connect to your Meshtastic radio", color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("Paired radios only (pair it in Android's Bluetooth settings or the Meshtastic app). The app only listens; nothing on the radio changes.",
                color = pal.secondary, fontSize = 12.sp)
            Gap(6.dp)
            bluetoothProblem?.let { Text(it, color = pal.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
            if (bluetoothProblem == null && devices.isEmpty()) Text("No paired Bluetooth devices yet.", color = pal.secondary, fontSize = 13.sp)
            for (d in devices.take(5)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f)).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(d.name, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Button("Connect", Modifier.width(110.dp)) { onConnect(d) }
                }
                Gap(6.dp)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (live) "Listening to ${view.radioName ?: "your radio"}" else "Connecting…", color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Button("Disconnect", Modifier.width(130.dp)) { onDisconnect() }
            }
            Gap(6.dp)
        }

        Text("Nodes with a position (${view.nodes.size})", color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Gap(4.dp)
        if (view.nodes.isEmpty()) Text("None yet. Nodes show here once your radio has heard their position.", color = pal.secondary, fontSize = 13.sp)
        for (n in view.nodes.take(8)) {
            val stale = n.stale(nowMs)
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = if (stale) 0.25f else 0.55f))
                .padding(horizontal = 12.dp).semantics { contentDescription = "Node ${n.name}" }, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(10.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(if (stale) pal.secondary else MeshColors.LIVE))
                Text("  " + n.name, color = if (stale) pal.secondary else pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
                drone?.let { Text(Units.distance(Geo.distanceM(it, n.position)) + "  ", color = pal.secondary, fontSize = 12.sp) }
                Text(MeshBook.ageText(n.ageMs(nowMs)) + if (stale) " · old" else "", color = if (stale) pal.secondary else pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Gap(4.dp)
        }
        Gap(6.dp)
        Button("Share drone position…", Modifier.fillMaxWidth().testTag("mesh-share"), enabled = live) { refusal = null; reviewing = true }
        view.sendResult?.let { Gap(4.dp); Text(it, color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("mesh-result")) }
        if (!live) Text("Sharing needs a live link to your radio.", color = pal.secondary, fontSize = 12.sp)
    }
}

@Composable
private fun Button(label: String, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.height(48.dp).clip(RoundedCornerShape(8.dp)).background(if (!enabled) p.raised.copy(alpha = 0.4f) else if (primary) p.accent else p.raised)
        .border(1.dp, if (primary && enabled) p.accent else p.border, RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = if (!enabled) p.disabledText else if (primary) p.base else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** The map's mesh layer data: live nodes bright with name and age, old ones muted (they keep their age). */
fun meshGeoJson(nodes: List<MeshNode>, nowMs: Long): String {
    val fs = nodes.joinToString(",") { n ->
        val stale = n.stale(nowMs)
        """{"type":"Feature","geometry":{"type":"Point","coordinates":[${n.position.lon},${n.position.lat}]},"properties":{"label":${org.json.JSONObject.quote(n.name + " · " + MeshBook.ageText(n.ageMs(nowMs)))},"color":"${if (stale) MeshColors.STALE_HEX else MeshColors.LIVE_HEX}","stale":$stale}}"""
    }
    return """{"type":"FeatureCollection","features":[$fs]}"""
}

/** Demo mode's three sample nodes around [c]: one heard just now, one 6 minutes ago, one 40 minutes ago (old). */
fun demoMeshNodes(c: LatLon): List<com.dronesurvey.core.mesh.MeshNodeInfo> {
    val now = System.currentTimeMillis() / 1000
    fun node(num: Long, name: String, bearing: Double, distM: Double, agoS: Long): com.dronesurvey.core.mesh.MeshNodeInfo {
        val p = Geo.destination(c, bearing, distM)
        return com.dronesurvey.core.mesh.MeshNodeInfo(num, "Demo $name", name, com.dronesurvey.core.mesh.MeshPosition(p.lat, p.lon, null, now - agoS), now - agoS)
    }
    return listOf(node(0xde01, "RDG", 40.0, 900.0, 20), node(0xde02, "MIL", 150.0, 450.0, 360), node(0xde03, "CRK", 260.0, 1500.0, 2400))
}
