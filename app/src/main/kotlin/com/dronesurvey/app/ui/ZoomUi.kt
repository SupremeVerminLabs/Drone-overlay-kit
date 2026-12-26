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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CamLabels
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.ZoomFlow

/*
 * Digital zoom on the flight screen (Astra pack 06, frames 01-07, 33 and 37): 1x / 2x / 4x buttons that stay on screen over
 * the picture, each one big target, with a line above them while the drone is checking a zoom or the app is cropping the
 * view. No factor is ever greyed: where the drone can't zoom itself the app crops the view instead, and says so.
 */

/**
 * The zoom line: what the drone is checking, that the view is cropped, or a refusal; a tap shows why. Shown left of the right
 * rail, above the camera readout. Nothing while the zoom is plain and confirmed.
 */
@Composable
fun ZoomNote(cam: CameraState, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val z = cam.zoom
    val shown = ZoomFlow.factor(cam)
    val pending = z.pending
    val line = when {
        pending != null -> "Checking ${CamLabels.label(CamKey.ZOOM, pending)} with the drone · map view and AR paused"
        z.refused != null -> z.refused!!
        shown == null -> "Zoom — · checking with the drone"
        ZoomFlow.cropping(cam) -> "View crop ${ZoomFlow.label(cam)} · the recording isn't zoomed"
        else -> null
    } ?: return
    var showWhy by remember { mutableStateOf(false) }
    LaunchedEffect(z.crop, z.note) { showWhy = false }
    val note = z.note
    Text(if (showWhy && note != null) note else line,
        color = if (pending != null || shown == null) p.caution else if (z.refused != null) p.danger else Color.White,
        fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.55f))
            .clickable(enabled = note != null) { showWhy = !showWhy }.padding(horizontal = 6.dp, vertical = 3.dp).testTag("zoom-note"))
}

/**
 * Width of the zoom buttons: the right rail's own width (pack 07 frame 01 puts them bottom right, under the rail), so the
 * numbers strip keeps its full width and still fits its values at the largest font size (U03).
 */
val ZOOM_BAR_W = 114.dp

/**
 * The 1x / 2x / 4x buttons, always on the flight screen (pack 07 frames 01 and 06): bottom right, beside the numbers, in
 * every video view and on the big map, with a panel open or not. Without a linked camera they are drawn dimmed, never hidden.
 * [onPick] gets a factor other than the one in use; taps while the drone checks send nothing.
 */
@Composable
fun ZoomBar(cam: CameraState, enabled: Boolean, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    val p = LocalPalette.current
    val shown = if (enabled) ZoomFlow.factor(cam) else null
    val pending = if (enabled) cam.zoom.pending else null
    Row(modifier.width(ZOOM_BAR_W).height(54.dp).clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.88f))
        .border(1.5.dp, p.border, RoundedCornerShape(8.dp)).padding(2.dp).testTag("zoom-bar"),
        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        ZoomFlow.FACTORS.forEach { f ->
            val v = f.toDouble()
            val isNow = shown != null && kotlin.math.abs(shown - v) < 0.05
            val isPending = pending?.toDoubleOrNull()?.let { kotlin.math.abs(it - v) < 0.05 } == true
            val crop = v > 1.0 && !ZoomFlow.nativeFor(cam, v)
            val fg = when { !enabled -> p.disabledText; isNow -> p.onLight; isPending -> p.caution; else -> p.text }
            Row(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(6.dp)).background(if (isNow) p.accent else p.surface)
                .border(1.5.dp, if (isPending) p.caution else Color.Transparent, RoundedCornerShape(6.dp))
                .clickable(enabled = enabled) { if (!isNow && pending == null) onPick(f) }
                .testTag("zoom-$f")
                .semantics { contentDescription = "Zoom ${f}x" + (if (crop) ", view crop" else "") +
                    when { !enabled -> ", no camera linked"; isNow -> ", in use"; isPending -> ", checking with the drone"; else -> "" } },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                if (isPending) Icon(DsIcons.Time, null, Modifier.size(14.dp), tint = fg)
                Text("${f}x", color = fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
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
