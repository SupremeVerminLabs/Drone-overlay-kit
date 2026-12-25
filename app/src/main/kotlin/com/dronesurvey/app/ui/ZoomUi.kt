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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CamLabels
import com.dronesurvey.core.CameraBook
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.ZoomFlow

/*
 * Digital zoom on the flight screen (Astra pack 06, frames 01-07, 33 and 37): a chip over the picture that says where the zoom
 * stands and opens the quick 1x / 2x / 4x row. Each factor is one big target. A factor the current mode can't use stays in the
 * row, dimmed, and a tap on it explains why without sending anything.
 */

/** "Digital · 2x active", "Checking 4x · AR paused", the camera's refusal, or "Zoom — · checking". */
@Composable
fun ZoomChip(cam: CameraState, open: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val z = cam.zoom
    val pending = z.pending
    val label = ZoomFlow.label(cam)
    val (text, tint) = when {
        pending != null -> "Checking ${CamLabels.label(CamKey.ZOOM, pending)} · AR paused during change" to p.caution
        z.refused != null -> "${z.refused} · now $label" to p.danger
        label == "—" -> "Zoom — · checking with the camera" to p.caution
        ZoomFlow.factor(cam)?.let { it > 1.0 } == true -> "Digital · $label active" to p.accent
        else -> "Zoom $label" to p.text
    }
    Row(modifier.height(36.dp).widthIn(max = 340.dp).clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.92f))
        .border(1.5.dp, if (open) p.accent else tint.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
        .clickable(onClick = onClick).testTag("zoom-chip").semantics { contentDescription = "$text. Tap for zoom choices." }
        .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (pending != null) DsIcons.Time else DsIcons.Zoom, null, Modifier.size(18.dp), tint = tint)
        Text(text, color = tint, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The quick zoom row: "Zoom [1x] [2x] [4x] X". [onPick] is called once for a new allowed factor; the factor already confirmed,
 * a dimmed one and any tap while a request is in flight send nothing.
 */
@Composable
fun ZoomRow(cam: CameraState, recording: Boolean, modifier: Modifier = Modifier, onPick: (String) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val st = CameraBook.setting(cam, CamKey.ZOOM, recording)
    val confirmed = cam[CamKey.ZOOM]?.takeIf { CamKey.ZOOM in cam.confirmed }?.toDoubleOrNull()
    var why by remember { mutableStateOf<String?>(null) }
    // a new state (a read-back, a refusal, a mode change) replaces an old explanation
    LaunchedEffect(cam.zoom, confirmed) { why = null }
    val note = why ?: cam.zoom.refused ?: st.unavailable ?: st.locked
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.94f)).border(1.5.dp, p.border, RoundedCornerShape(8.dp))
        .padding(8.dp).testTag("zoom-row"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Zoom", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp))
            st.options.forEach { o ->
                val isNow = confirmed != null && confirmed == o.id.toDoubleOrNull()
                val isPending = cam.zoom.pending?.toDoubleOrNull() == o.id.toDoubleOrNull()
                val blocked = st.unavailable ?: o.unavailable
                val bg = when { isNow -> p.accent; else -> p.surface }
                val fg = when { isNow -> p.onLight; blocked != null -> p.disabledText; isPending -> p.caution; else -> p.text }
                Row(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(6.dp)).background(bg)
                    .border(1.5.dp, if (isPending) p.caution else p.border, RoundedCornerShape(6.dp))
                    .clickable {
                        when {
                            blocked != null -> why = "${o.label}: $blocked"
                            isNow || cam.zoom.pending != null || st.locked != null -> why = st.locked
                            else -> { why = null; onPick(o.id) }
                        }
                    }
                    .testTag("zoom-${o.id}")
                    .semantics { contentDescription = o.label + when { isNow -> ", in use"; isPending -> ", checking with the camera"; blocked != null -> ", not available: $blocked"; else -> "" } },
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    if (isNow) Icon(DsIcons.Check, null, Modifier.size(16.dp).padding(end = 2.dp), tint = fg)
                    if (isPending) Icon(DsIcons.Time, null, Modifier.size(16.dp).padding(end = 2.dp), tint = fg)
                    Text(o.label, color = fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = onClose).testTag("zoom-close")
                .semantics { contentDescription = "Close zoom choices" }, contentAlignment = Alignment.Center) {
                Icon(DsIcons.Close, null, Modifier.size(20.dp), tint = p.text)
            }
        }
        if (note != null) Text(note, color = if (note == cam.zoom.refused) p.danger else p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            maxLines = 2, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag("zoom-note"))
    }
}

/** The camera button's two lines: the zoom factor, and the format (or the recording time while recording). */
@Composable
fun CameraTileText(cam: CameraState, line2: String) {
    val p = LocalPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val z = ZoomFlow.label(cam)
        val zoomed = ZoomFlow.factor(cam)?.let { it > 1.0 } == true
        Text(if (cam.zoom.pending != null) "… " + CamLabels.label(CamKey.ZOOM, cam.zoom.pending!!) else z,
            color = if (cam.zoom.pending != null) p.caution else if (zoomed) p.accent else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(line2, color = p.text, fontSize = if (line2.length > 8) 9.sp else 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.width(56.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
