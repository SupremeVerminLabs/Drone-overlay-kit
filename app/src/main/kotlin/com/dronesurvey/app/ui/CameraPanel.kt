@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.dronesurvey.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.data.GRIDS
import com.dronesurvey.core.CamGroup
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CamSetting
import com.dronesurvey.core.CameraBook
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.Units

/**
 * Camera settings (DJI Fly's photo and video settings, as far as DJI's SDK goes on the Mini 2 and Mavic Air 2). Four tabs.
 * Every setting is listed: one this drone can't use is greyed with the reason, one that depends on another setting says which.
 * A tap on a greyed choice shows why in [onInfo]. [onSet] sends one change to the drone (or the demo drone).
 */
@Composable
fun CameraPanel(
    modifier: Modifier, cam: CameraState, recording: Boolean, demo: Boolean, grid: String,
    onSet: (CamKey, String) -> Unit, onGrid: (String) -> Unit, onPreview: (DroneModel) -> Unit, onRefresh: () -> Unit, onInfo: (String) -> Unit, onClose: () -> Unit,
    /** The tab it opens on: 0 photo, 1 video, 2 exposure, 3 more (the EV tile opens exposure). */
    initialTab: Int = 0,
) {
    val p = LocalPalette.current
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    // pack 07 frame 16: the tabs and the camera's state line stay at the top; the settings page at whole rows ("1 OF 2")
    PagedSheet("Camera settings", onClose, modifier.testTag("camera-panel"), icon = DsIcons.Settings, pageKey = tab,
        top = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CamGroup.entries.forEachIndexed { i, g ->
                        val on = tab == i
                        Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.6f))
                            .clickable { tab = i }.testTag("camtab-${g.name}"), contentAlignment = Alignment.Center) {
                            Text(g.label, color = if (on) p.onLight else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
                // what the camera is doing now, and where it saves, on one line
                val st = cam.storage
                val line = listOfNotNull(CameraBook.readout(cam), st?.problem ?: st?.remainingMb?.let { "%.1f GB free".format(it / 1024.0) },
                    st?.photosLeft?.let { "$it photos" }, st?.videoSecLeft?.let { Units.clock(it) + " video" }).joinToString(" · ")
                Text(line, color = if (st?.problem != null) p.caution else p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.padding(top = 4.dp))
            }
        }) {
        when {
            !demo && !cam.linked -> Text("No camera linked: these are DJI's listed settings; they fill in from the drone when it connects.",
                color = p.caution, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            !demo && cam.model == DroneModel.OTHER -> Text("This drone isn't one the app knows; it may refuse some settings.", color = p.caution, fontSize = 11.sp)
        }
        val group = CamGroup.entries[tab]
        for (s in CameraBook.view(cam, group, recording)) SettingRow(s, cam.linked || demo, onSet, onInfo)
        if (group == CamGroup.MORE && demo) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                Text("Demo camera: show the settings of", color = p.demo, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Gap(4.dp)
                // every drone the app knows; wraps onto a second line on a narrow screen
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in DroneModel.entries.filter { it.known }) {
                        val id = when (m) { DroneModel.MAVIC_AIR_2 -> "air2"; DroneModel.MINI_2 -> "mini2"; else -> m.name.lowercase() }
                        Chip(if (m == DroneModel.MAVIC_AIR_2) "Mavic Air 2" else m.short, cam.model == m || (m == DroneModel.MAVIC_AIR_2 && !cam.model.known), tag = "campreview-$id") { onPreview(m) }
                    }
                }
            }
        }
        if (group == CamGroup.MORE) {
            // drawn by the app over the video, so it works on both drones
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Grid lines", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text(GRIDS[grid] ?: "Off", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Gap(4.dp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((id, label) in GRIDS) Chip(label, grid == id) { onGrid(id) }
                }
            }
            Text("Not here, on purpose: Panorama, Hyperlapse, QuickShots and MasterShots (the drone moves by itself for those, and this app never moves it on its own), and formatting the card (it deletes footage). Use DJI Fly for them.",
                color = p.secondary, fontSize = 11.sp)
        }
        if (cam.linked && !demo) PanelRow(null, "Read the settings from the drone again", "Values marked • came from the drone on this connection", onClick = onRefresh)
    }
}

@Composable
private fun SettingRow(s: CamSetting, linked: Boolean, onSet: (CamKey, String) -> Unit, onInfo: (String) -> Unit) {
    val p = LocalPalette.current
    val greyed = s.unavailable != null
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 6.dp)
        .testTag("camset-${s.key.name}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.key.label, color = if (greyed) p.disabledText else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (s.key.toggle && !greyed) {
                DsSwitch(s.value == CamKey.ON, enabled = s.usable && linked) { on -> onSet(s.key, if (on) CamKey.ON else CamKey.OFF) }
            } else {
                Text((if (s.confirmed) "• " else "") + s.valueLabel, color = if (greyed) p.disabledText else p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        val why = s.unavailable ?: s.locked
        if (why != null) Text(why, color = if (greyed) p.caution else p.secondary, fontSize = 11.sp)
        if (!greyed && !s.key.toggle) {
            Gap(4.dp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (o in s.options) {
                    val pickable = s.usable && o.unavailable == null && linked
                    val optWhy = o.unavailable
                    val locked = s.locked
                    Chip(o.label, o.id == s.value, dim = !pickable, tag = "camopt-${s.key.name}-${o.id}") {
                        when {
                            optWhy != null -> onInfo("${o.label}: $optWhy")
                            locked != null -> onInfo(locked)
                            !linked -> onInfo("Connect the drone to change camera settings.")
                            o.id != s.value -> onSet(s.key, o.id)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, dim: Boolean = false, tag: String? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    val bg = when { selected -> p.accent; else -> p.base.copy(alpha = 0.5f) }
    val fg = when { selected -> p.onLight; dim -> p.disabledText; else -> p.text }
    Box(Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(18.dp)).background(bg).border(1.dp, if (selected) p.accent else p.border.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
        .clickable(onClick = onClick).let { if (tag != null) it.testTag(tag) else it }.padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** The drone's histogram (dark on the left, bright on the right), drawn small over the video. */
@Composable
fun HistogramView(bins: IntArray, modifier: Modifier) {
    val p = LocalPalette.current
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.55f)).border(1.dp, p.border.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
        .padding(4.dp).semantics { contentDescription = "Histogram" }) {
        Canvas(Modifier.matchParentSize()) {
            if (bins.isEmpty()) return@Canvas
            val max = (bins.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
            val step = size.width / bins.size
            val path = Path().apply {
                moveTo(0f, size.height)
                bins.forEachIndexed { i, v -> lineTo(i * step + step / 2, size.height - size.height * (v / max)) }
                lineTo(size.width, size.height); close()
            }
            drawPath(path, Color.White.copy(alpha = 0.8f))
        }
    }
}

/** Framing lines over the video: thirds, thirds with diagonals, or a centre cross. Drawn by the app. */
@Composable
fun GridOverlay(grid: String, modifier: Modifier) {
    if (grid == "NONE") return
    Canvas(modifier) {
        val c = Color.White.copy(alpha = 0.55f)
        val w = size.width; val h = size.height; val sw = 1.5f
        when (grid) {
            "CENTER" -> {
                val l = minOf(w, h) * 0.06f
                drawLine(c, Offset(w / 2 - l, h / 2), Offset(w / 2 + l, h / 2), sw)
                drawLine(c, Offset(w / 2, h / 2 - l), Offset(w / 2, h / 2 + l), sw)
            }
            else -> {
                for (i in 1..2) {
                    drawLine(c, Offset(w * i / 3, 0f), Offset(w * i / 3, h), sw)
                    drawLine(c, Offset(0f, h * i / 3), Offset(w, h * i / 3), sw)
                }
                if (grid == "THIRDS_DIAG") { drawLine(c, Offset(0f, 0f), Offset(w, h), sw); drawLine(c, Offset(w, 0f), Offset(0f, h), sw) }
            }
        }
    }
}
