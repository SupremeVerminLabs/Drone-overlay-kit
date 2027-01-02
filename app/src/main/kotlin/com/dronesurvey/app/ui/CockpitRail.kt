package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CamLabels
import com.dronesurvey.core.CameraBook
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.ZoomFlow

/*
 * The cockpit's camera rail (docs/COCKPIT.md): a tilt reading and one column of camera keys, and the adjust flyout that holds
 * what the old rail showed all the time (tilt keys, zoom choices, zoom source, camera settings). Every tap goes to the caller.
 */

/** The rail is at most this tall, however much room there is. */
private val RAIL_MAX_H = 240.dp

/**
 * The tilt reading (42 dp drawn, 48 dp to tap) and the camera keys (60 dp): photo or video, shutter, zoom, exposure. Cells share
 * [maxH] but never go under 48 dp: with too little height the exposure key goes first, then photo or video (both are also in
 * Camera settings, one tap further in the flyout). The shutter and the zoom always stay.
 */
@Composable
fun CameraRail(
    t: Telemetry, cam: CameraState, fresh: Boolean, tiltDeg: Double?, upLimit: Double, adjustOpen: Boolean, modifier: Modifier, maxH: Dp,
    onAdjust: () -> Unit, onMode: () -> Unit, onShutter: () -> Unit, onExposure: () -> Unit,
) = CockpitText {
    val p = LocalPalette.current
    val on = t.connected
    val room = minOf(maxH, RAIL_MAX_H)
    // n cells and the 1 dp lines between them
    val cells = ((room + 1.dp) / (Cockpit.HIT + 1.dp)).toInt().coerceIn(2, 4)
    val cell = maxOf(Cockpit.HIT, (room - 1.dp * (cells - 1)) / cells)
    val height = cell * cells + 1.dp * (cells - 1)
    val shape = RoundedCornerShape(12.dp)
    val line = if (adjustOpen) p.accent else p.border
    Row(modifier) {
        // the 6 dp gap to the keys belongs to this target, which makes it 48 wide
        val tilt = tiltDeg.takeIf { on && fresh }
        Box(Modifier.width(Cockpit.TILT_W + Cockpit.GAP).height(height).clickable(role = Role.Button, onClick = onAdjust).testTag("tilt-scale")
            .semantics { contentDescription = tiltSaid(tilt, t.gimbalPitchReported, upLimit) + adjustSaid(adjustOpen) }) {
            TiltBody(tilt, t.gimbalPitchReported, upLimit, Modifier.width(Cockpit.TILT_W).fillMaxHeight().clip(shape).background(p.surface.copy(alpha = 0.9f))
                .border(p.controlBorder, line, shape), markAbove = true)
        }
        Column(Modifier.width(Cockpit.KEYS_W).height(height).clip(shape).background(p.surface.copy(alpha = 0.94f)).border(p.controlBorder, line, shape),
            horizontalAlignment = Alignment.CenterHorizontally) {
            val photo = t.cameraMode == CameraMode.PHOTO
            if (cells >= 3) {
                RailCell(if (photo) DsIcons.Camera else DsIcons.Video, if (!on) "—" else if (photo) "Photo" else "Video",
                    if (photo) "Photo mode, tap for video" else "Video mode, tap for photo", Cockpit.KEYS_W, Modifier.height(cell), enabled = on && !t.recording && !t.shootingTimed, onClick = onMode)
                RailDivider()
            }
            Box(Modifier.height(cell), propagateMinConstraints = true) { RailShutter(photo, t.recording || (photo && t.shootingTimed), on, onShutter) }
            RailDivider()
            ZoomNow(cam, on && cam.linked, adjustOpen, Modifier.height(cell), onAdjust)
            if (cells >= 4) {
                RailDivider()
                val ev = (cam.live?.ev ?: cam[CamKey.EV])?.let { "EV " + CamLabels.ev(it) }
                RailCell(DsIcons.Exposure, if (!on) "—" else ev ?: "EV —", "Exposure" + (ev?.let { ", $it" } ?: "") + ", opens exposure settings",
                    Cockpit.KEYS_W, Modifier.height(cell).testTag("camera-exposure"), enabled = on, onClick = onExposure)
            }
        }
    }
}

private fun adjustSaid(open: Boolean) = if (open) ", close tilt and zoom" else ", open tilt and zoom"

/**
 * The zoom in use, over a word that says what kind it is: "Crop" when the app only crops the view (the recording stays as it
 * is), "Checking" while the drone hasn't confirmed a zoom, "Refused" after it turned one down. Opens the flyout.
 */
@Composable
private fun ZoomNow(cam: CameraState, linked: Boolean, open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val pending = cam.zoom.pending.takeIf { linked }
    val value = if (!linked) "—" else if (pending != null) CamLabels.label(CamKey.ZOOM, pending) else ZoomFlow.label(cam)
    val (word, color) = when {
        !linked -> "Zoom" to p.disabledText
        pending != null -> "Checking" to p.caution
        cam.zoom.refused != null -> "Refused" to p.caution
        ZoomFlow.factor(cam) == null -> "Unknown" to p.caution
        ZoomFlow.cropping(cam) -> "Crop" to p.preview
        else -> "Zoom" to p.accent
    }
    val said = when {
        !linked -> "Zoom, camera offline"
        pending != null -> "Zoom $value, checking with the drone"
        cam.zoom.refused != null -> "Zoom refused, now " + if (value == "—") "unknown" else value
        value == "—" -> "Zoom unknown"
        ZoomFlow.cropping(cam) -> "Zoom $value, view crop, recording at " + (ZoomFlow.recordedFactor(cam)?.let { "%.0fx".format(it) } ?: "unknown zoom")
        else -> "Zoom $value"
    }
    Column(modifier.fillMaxWidth().background(if (open) p.selected else Color.Transparent).clickable(role = Role.Button, onClick = onClick).testTag("zoom-now")
        .semantics { contentDescription = said + adjustSaid(open) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        FitText(value.replace("x", "×"), color, 17f, Modifier.padding(horizontal = 3.dp), minSp = 11f, align = TextAlign.Center)
        FitText(word, if (word == "Zoom" && linked) p.text else color, 11f, Modifier.padding(horizontal = 3.dp), minSp = 9f, align = TextAlign.Center)
    }
}

/** A tap on one of the flyout's tilt keys: 10° up, level, 10° down, straight down. The caller turns it into an angle. */
enum class TiltStep { UP, LEVEL, DOWN, NADIR }

/** Tilt keys, what the picture is, the zoom choices and the way into the camera settings: 230 x 200 dp, beside the rail. */
@Composable
fun AdjustFlyout(
    t: Telemetry, cam: CameraState, videoSeen: Boolean, connected: Boolean, cameraOpen: Boolean, modifier: Modifier,
    onTilt: (TiltStep) -> Unit, onZoom: (String) -> Unit, onCamera: () -> Unit, onClose: () -> Unit,
) = CockpitText {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(12.dp)
    val inner = 218.dp
    // four 48 dp rows, 2 dp apart, in 200 dp; it scrolls only if the caller has even less room
    Column(modifier.width(230.dp).heightIn(max = 200.dp).clip(shape).background(p.surface.copy(alpha = 0.97f)).border(p.controlBorder, p.border, shape).swallowTaps()
        .testTag("rail-adjust").verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 1.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.width(inner)) {
            RailCell(DsIcons.Up, null, "Tilt camera up", Cockpit.HIT, Modifier.weight(1f), enabled = connected) { onTilt(TiltStep.UP) }
            RailCell(DsIcons.Level, "Level", "Level the camera", Cockpit.HIT, Modifier.weight(1f), enabled = connected) { onTilt(TiltStep.LEVEL) }
            RailCell(DsIcons.Down, null, "Tilt camera down", Cockpit.HIT, Modifier.weight(1f), enabled = connected) { onTilt(TiltStep.DOWN) }
            RailCell(DsIcons.Nadir, "−90°", "Point camera straight down", Cockpit.HIT, Modifier.weight(1f), enabled = connected) { onTilt(TiltStep.NADIR) }
        }
        ZoomSource(cam, connected, videoSeen, compact = false, Modifier.height(Cockpit.HIT), width = inner)
        ZoomStrip(cam, connected && cam.linked, width = inner, onPick = onZoom)
        Row(Modifier.width(inner), verticalAlignment = Alignment.CenterVertically) {
            val mode = when { t.shootingTimed -> "timed"; t.cameraMode == CameraMode.PHOTO -> "photo"; else -> "video" }
            val summary = CameraBook.summary(cam, t.cameraMode)
            val fg = if (connected) p.text else p.disabledText
            Row(Modifier.weight(1f).height(Cockpit.HIT).clip(RoundedCornerShape(8.dp)).background(if (cameraOpen) p.selected else p.raised)
                .border(p.controlBorder, if (cameraOpen) p.accent else Color.Transparent, RoundedCornerShape(8.dp))
                .clickable(enabled = connected, role = Role.Button, onClick = onCamera).testTag("camera-settings")
                .semantics { contentDescription = "Camera settings, $mode" + if (summary.isNotEmpty()) ", $summary" else "" }
                .padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(DsIcons.Settings, null, Modifier.size(20.dp), tint = if (connected) p.accent else p.disabledText)
                Column(Modifier.padding(start = 8.dp).weight(1f)) {
                    FitText("Camera settings", fg, 13f, minSp = 9f)
                    if (connected && summary.isNotEmpty()) FitText(summary, p.secondary, 11f, minSp = 9f)
                }
            }
            Box(Modifier.size(Cockpit.HIT).clickable(role = Role.Button, onClick = onClose).testTag("rail-adjust-close").semantics { contentDescription = "Close tilt and zoom" },
                contentAlignment = Alignment.Center) { Icon(DsIcons.Close, null, Modifier.size(18.dp), tint = p.accent) }
        }
    }
}
