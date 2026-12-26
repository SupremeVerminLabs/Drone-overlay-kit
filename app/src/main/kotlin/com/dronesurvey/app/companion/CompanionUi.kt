package com.dronesurvey.app.companion

import android.graphics.Bitmap
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.BtnStyle
import com.dronesurvey.app.ui.DsButton
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.PagedSheet
import com.dronesurvey.app.ui.Palette
import com.dronesurvey.core.CameraHolder
import com.dronesurvey.core.CheckLine
import com.dronesurvey.core.CheckStatus
import com.dronesurvey.core.CompanionMode
import com.dronesurvey.core.PathCheck
import com.dronesurvey.core.Units
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/*
 * The main phone's side of the second phone (docs/COMPANION.md): Menu > Tools > Second phone, the review card for a
 * suggested path, and the small chip that says the camera is shared. The second phone's own screen is CompanionScreen.kt.
 */

/** A QR code as a bitmap (black on white, with the quiet zone), or null if it can't be drawn. */
fun qrBitmap(text: String, px: Int = 360): Bitmap? = runCatching {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, px, px, mapOf(EncodeHintType.MARGIN to 2))
    val pixels = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888)
}.getOrNull()

@Composable
fun CompanionPanel(modifier: Modifier, v: HostView, onStart: () -> Unit, onStop: () -> Unit, onMode: (CompanionMode) -> Unit,
                   onTakeBack: () -> Unit, onReviewPath: () -> Unit, onJoin: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    PagedSheet("Second phone", onClose, modifier.testTag("companion-panel"), icon = DsIcons.Link,
        tag = when { v.peer != null -> "CONNECTED"; v.sharing -> "SHARING"; else -> null }, tagColor = p.accent,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!v.sharing) {
                    DsButton("Start sharing", DsIcons.Link, Modifier.weight(1f).testTag("companion-start"), style = BtnStyle.ACCENT, width = null, onClick = onStart)
                    DsButton("Use this phone as the second phone", DsIcons.Video, Modifier.weight(1f).testTag("companion-join"), width = null, onClick = onJoin)
                } else {
                    if (v.holder == CameraHolder.SECOND) DsButton("Take camera back", DsIcons.Camera, Modifier.weight(1f).testTag("companion-takeback"), style = BtnStyle.ACCENT, width = null, onClick = onTakeBack)
                    DsButton("Stop sharing", DsIcons.Stop, Modifier.weight(1f).testTag("companion-stop"), width = null, onClick = onStop)
                }
            }
        }) {
        if (!v.sharing) {
            Text("A second phone with DroneSurvey can watch this flight over Wi-Fi, take the camera when you let it, drop pins and suggest a path. It can never fly the drone.",
                color = p.text, fontSize = 13.sp)
            Text("This phone and the remote always win: any camera or flight control you touch takes the camera back at once, and a lost link gives everything back to this phone.",
                color = p.secondary, fontSize = 12.sp)
            v.note?.let { Text(it, color = p.caution, fontSize = 12.sp) }
        } else {
            val pair = v.pair
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (v.peer == null && pair != null && pair.addresses.isNotEmpty()) {
                    val bmp = remember(pair) { qrBitmap(pair.toQr()) }
                    if (bmp != null) Image(bmp.asImageBitmap(), "QR code to join", Modifier.size(132.dp).clip(RoundedCornerShape(6.dp)).testTag("companion-qr"),
                        filterQuality = FilterQuality.None)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (v.peer != null) {
                        Text("${v.peer} is connected", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        val link = listOfNotNull(v.delayMs?.let { String.format(java.util.Locale.US, "%.1f s behind", it / 1000.0) }, v.fps?.let { String.format(java.util.Locale.US, "%.0f fps", it) })
                        if (link.isNotEmpty()) Text(link.joinToString(" · "), color = p.secondary, fontSize = 12.sp)
                        Text(if (v.holder == CameraHolder.SECOND) "${v.peer} has the camera." else "This phone has the camera.",
                            color = if (v.holder == CameraHolder.SECOND) p.caution else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        v.why?.let { Text(it, color = p.secondary, fontSize = 11.sp) }
                    } else if (pair != null) {
                        Text("Scan with the second phone (Menu › Tools › Second phone), or type:", color = p.text, fontSize = 12.sp)
                        Text(if (pair.addresses.isEmpty()) "No Wi-Fi or hotspot address yet" else pair.addresses.joinToString(" or ") { "$it:${pair.port}" },
                            color = p.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("Code ${pair.code.chunked(3).joinToString(" ")}", color = p.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("companion-code"))
                        Text("Both phones on the same Wi-Fi, or the second phone on this phone's hotspot.", color = p.secondary, fontSize = 11.sp)
                    }
                }
            }
            Text("What the second phone may do", color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (m in CompanionMode.entries) ModeChip(p, m, m == v.mode, Modifier.weight(1f)) { onMode(m) }
            }
            if (v.path != null) DsButton("Review the suggested path", DsIcons.Route, Modifier.fillMaxWidth(), width = null, onClick = onReviewPath)
        }
    }
}

@Composable
private fun ModeChip(p: Palette, m: CompanionMode, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.selected else p.raised)
        .border(1.5.dp, if (on) p.accent else p.border, RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(6.dp).testTag("companion-mode-${m.wire}")) {
        Text((if (on) "● " else "") + m.label, color = if (on) p.accent else p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(m.sub, color = p.secondary, fontSize = 10.sp, maxLines = 2, lineHeight = 12.sp)
    }
}

/** The review card for a path the second phone suggested. Nothing here moves the drone. */
@Composable
fun PathReviewPanel(modifier: Modifier, r: PathReview, onDecline: () -> Unit, onReview: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val req = r.request
    val lines = r.checks
    val worst = lines?.let { PathCheck.worst(it) }
    PagedSheet("${req.from} asked for a flight path", onClose, modifier.testTag("companion-path"), icon = DsIcons.Route,
        tag = worst?.label?.uppercase(), tagColor = statusColor(p, worst ?: CheckStatus.UNKNOWN),
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DsButton("Decline", DsIcons.Close, Modifier.weight(1f).testTag("companion-path-decline"), width = null, onClick = onDecline)
                DsButton("Review as mission", DsIcons.Route, Modifier.weight(1f).testTag("companion-path-review"), style = BtnStyle.ACCENT, width = null, onClick = onReview)
            }
        }) {
        Text("${req.points.size} points · ${Units.distance(req.lengthM)} · ${Units.ft(req.aglM)} above the ground" + if (req.note.isNotBlank()) " · “${req.note}”" else "",
            color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("Review as mission opens it in the normal mission review. Nothing moves until you start a leg there with automated sticks, the usual way.",
            color = p.secondary, fontSize = 11.sp)
        if (lines == null) Text(r.progress ?: "Checking…", color = p.caution, fontSize = 12.sp)
        else for (l in lines) CheckRow(p, l)
    }
}

@Composable
private fun CheckRow(p: Palette, l: CheckLine) {
    val c = statusColor(p, l.status)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 2.dp).width(74.dp).clip(RoundedCornerShape(4.dp)).border(1.dp, c, RoundedCornerShape(4.dp))
            .background(if (l.status == CheckStatus.UNKNOWN) Color.Transparent else c.copy(alpha = 0.18f)).padding(vertical = 2.dp), contentAlignment = Alignment.Center) {
            Text(l.status.label.uppercase(), color = c, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Column(Modifier.padding(start = 8.dp).weight(1f)) {
            Text(l.title + ": " + l.text, color = p.text, fontSize = 12.sp, lineHeight = 15.sp)
            Text("Source: " + l.source, color = p.secondary, fontSize = 10.sp, lineHeight = 12.sp)
        }
    }
}

fun statusColor(p: Palette, s: CheckStatus): Color = when (s) {
    CheckStatus.OK -> p.accent
    CheckStatus.CAUTION -> p.caution
    CheckStatus.PROBLEM -> p.danger
    CheckStatus.UNKNOWN -> p.secondary
}

/** The small chip on the flying screen while a second phone is joined. A path waiting for review makes it a button. */
@Composable
fun CompanionChip(v: HostView, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val peer = v.peer ?: return
    val (text, color) = when {
        v.path != null -> "$peer suggested a path · Review" to p.accent
        v.holder == CameraHolder.SECOND -> "$peer has the camera" to p.caution
        else -> "$peer watching" to p.secondary
    }
    Row(modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).background(p.base.copy(alpha = 0.85f)).border(1.5.dp, color, RoundedCornerShape(15.dp))
        .clickable(onClick = onClick).padding(horizontal = 10.dp).testTag("companion-chip"), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (v.holder == CameraHolder.SECOND) DsIcons.Camera else DsIcons.Link, null, Modifier.size(15.dp), tint = color)
        Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
    }
}
