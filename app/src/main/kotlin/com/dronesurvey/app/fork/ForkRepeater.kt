package com.dronesurvey.app.fork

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Repeater
import com.dronesurvey.core.SightState
import com.dronesurvey.core.Units

/**
 * "Repeater estimates" (pack 03 Q01/Q02): hover time, radio horizon and bare-earth links from the drone to chosen KML sites.
 * Hover time stays Unknown: there is no tested endurance model for these drones carrying a payload. Nothing is sent to the
 * drone or the repeater.
 */
@Composable
fun RepeaterPanel(
    modifier: Modifier, payloadG: Int?, onPayload: (Int?) -> Unit, aboveGroundM: Double?, flying: Boolean,
    candidates: List<Pair<String, LatLon>>, chosen: Set<String>, onToggle: (String) -> Unit,
    links: Map<String, ForkFeatures.SiteLink>, onClose: () -> Unit,
) {
    val pal = LocalPalette.current
    CenterPanel("Repeater estimates", onClose, modifier.testTag("repeater-panel"), tag = payloadG?.let { "PAYLOAD / $it g" } ?: "PAYLOAD NOT SET",
        tagColor = if (payloadG != null) pal.accent else pal.secondary) {
        val horizon = if (flying) Repeater.horizonM(aboveGroundM) else null
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile("Hover left", "Unknown", pal.secondary, "No tested model with a payload", Modifier.weight(1f))
            Tile("Radio horizon", horizon?.let { "≈ " + Units.distance(it) } ?: "Unknown", if (horizon != null) pal.accent else pal.secondary,
                "Geometry only, not range", Modifier.weight(1f).testTag("repeater-horizon"))
            Tile("Terrain", if (flying && aboveGroundM != null) "Bare earth" else "Unknown", if (flying && aboveGroundM != null) pal.accent else pal.secondary,
                "Lidar, trees excluded", Modifier.weight(1f))
        }
        Gap(10.dp)
        // the payload, as weighed: only the pilot's number, never a guess
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Payload", color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Step("−", "Less payload") { onPayload(payloadG?.let { (it - 5).takeIf { v -> v > 0 } }) }
            Text(payloadG?.let { "$it g" } ?: "Not set", color = if (payloadG != null) pal.text else pal.secondary, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.width(72.dp).testTag("repeater-payload"))
            Step("+", "More payload") { onPayload((payloadG ?: 0) + 5) }
        }
        Gap(10.dp)
        Text("KML sites", color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Gap(6.dp)
        if (candidates.isEmpty()) {
            Text("No KML or My spots points nearby. Load a KML or save site marks to check links to them.", color = pal.secondary, fontSize = 13.sp)
        }
        for ((name, _) in candidates) {
            val on = name in chosen
            val link = links[name]
            val (word, color) = when (link?.sight?.state) {
                SightState.CLEAR -> "≈ Clear" to pal.accent
                SightState.CLOSE -> "≈ Close" to pal.caution
                SightState.BLOCKED -> "≈ Blocked" to pal.danger
                else -> (if (on) "Unknown" else "Tap to check") to pal.secondary
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = if (on) 0.8f else 0.4f))
                .border(1.dp, if (on) pal.border else Color.Transparent, RoundedCornerShape(8.dp)).clickable { onToggle(name) }
                .semantics { contentDescription = "$name, ${if (on) "checked" else "not checked"}" }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    link?.takeIf { it.distanceM > 0 }?.let { Text(Units.distance(it.distanceM) + " from the drone", color = pal.secondary, fontSize = 11.sp) }
                }
                Text(if (on) word else "Tap to check", color = if (on) color else pal.secondary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Gap(6.dp)
        }
        Text("Radio horizon is a flat-earth estimate, never a promised range. Site links use bare-earth lidar from the drone's height now to an antenna " +
            Units.ft(Repeater.SITE_ANTENNA_M) + " up. Nothing is sent to the drone or the repeater.", color = pal.secondary, fontSize = 12.sp)
    }
}

@Composable
private fun Tile(label: String, value: String, color: Color, note: String, modifier: Modifier) {
    val pal = LocalPalette.current
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(label, color = pal.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(value, color = color, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(note, color = pal.secondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Step(label: String, description: String, onClick: () -> Unit) {
    val pal = LocalPalette.current
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised).clickable(onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center) {
        Text(label, color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}
