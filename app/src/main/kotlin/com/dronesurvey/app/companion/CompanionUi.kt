package com.dronesurvey.app.companion

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.PagedSheet
import com.dronesurvey.app.ui.Palette
import com.dronesurvey.core.CameraHolder
import com.dronesurvey.core.CheckLine
import com.dronesurvey.core.CheckStatus
import com.dronesurvey.core.CompanionMode
import com.dronesurvey.core.CoPilot
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Units
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.util.Locale

/*
 * The main phone's side of the second phone (docs/COMPANION.md), after Astra's pack 08 companion frames: Menu > Share >
 * Second phone (M1, M2, M3b), the camera-holder chip on the flying screen (M4, M4b), and the card for a suggested path with
 * its checks (M6a-M6d), and the card for a short move it asked for. The second phone's own screen is CompanionScreen.kt.
 * Nothing here moves the drone except the move card's hold, which hands the move to automated sticks (core/CoPilot.kt).
 */

/** tokens-08-companion.json "Unknown": its own colour, so an unknown check never reads as OK. */
internal val UnknownPurple = Color(0xFFD5B6FF)

/** A QR code as a bitmap (black on white, with the quiet zone), or null if it can't be drawn. */
fun qrBitmap(text: String, px: Int = 360): Bitmap? = runCatching {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, px, px, mapOf(EncodeHintType.MARGIN to 2))
    val pixels = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888)
}.getOrNull()

// ---------------------------------------------------------------------------------------------------- Second phone (M1-M3b)

@Composable
fun CompanionPanel(modifier: Modifier, v: HostView, onStart: () -> Unit, onStop: () -> Unit, onMode: (CompanionMode) -> Unit,
                   onCamera: () -> Unit, onReviewPath: () -> Unit, onJoin: () -> Unit, onClose: () -> Unit,
                   onPicture: (com.dronesurvey.core.PictureMode) -> Unit = {}, onMoves: (Boolean) -> Unit = {}, onReviewMove: () -> Unit = {},
                   onSticks: (Boolean) -> Unit = {}, onReviewSticks: () -> Unit = {},
                   onAnswer: (Boolean) -> Unit = {}, onForget: () -> Unit = {}, onRevoke: (() -> Unit)? = null) {
    val p = LocalPalette.current
    // Bluetooth (so phones nearby find this one) and Nearby devices (its own Wi-Fi) are asked for at Start sharing; a no
    // only turns that way off, the QR and code still work
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { onStart() }
    val startSharing = {
        val need = buildList {
            if (android.os.Build.VERSION.SDK_INT >= 31) { add(android.Manifest.permission.BLUETOOTH_ADVERTISE); add(android.Manifest.permission.BLUETOOTH_CONNECT) }
            if (android.os.Build.VERSION.SDK_INT >= 33) add(android.Manifest.permission.NEARBY_WIFI_DEVICES)
        }.filter { androidx.core.content.ContextCompat.checkSelfPermission(ctx, it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty() || runCatching { ask.launch(need.toTypedArray()) }.isFailure) onStart()
    }
    var picking by remember { mutableStateOf(false) }
    var pickingPicture by remember { mutableStateOf(false) }
    val title = when { v.peer != null -> "Second phone · ${v.peer}"; v.sharing -> "Waiting for 2nd phone"; else -> "Second phone" }
    PagedSheet(title, onClose, modifier.testTag("companion-panel"), icon = SpIcons.Phone,
        tag = when { v.peer != null -> "CONNECTED"; v.sharing -> "SHARING"; else -> "MENU / TOOLS" }, tagColor = p.accent,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    !v.sharing -> {
                        SpButton("Join a phone", null, Modifier.weight(1f).testTag("companion-join"), onClick = onJoin)
                        SpButton("Start sharing", SpIcons.Wifi, Modifier.weight(1.3f).testTag("companion-start"), kind = SpKind.PRIMARY, onClick = startSharing)
                    }
                    else -> {
                        if (v.holder == CameraHolder.SECOND) SpButton("Take camera back", DsIcons.Video, Modifier.weight(1f).testTag("companion-takeback"), kind = SpKind.PRIMARY, onClick = onCamera)
                        else if (v.peer != null && v.mode.camera) SpButton("Give camera control", DsIcons.Video, Modifier.weight(1f).testTag("companion-give"),
                            kind = if (v.cameraAsked) SpKind.PRIMARY else SpKind.NORMAL, onClick = onCamera)
                        StopButton(Modifier.weight(1f), onStop)
                    }
                }
            }
        }) {
        when {
            !v.sharing -> {
                // M1
                Text("Share video, pins and proposed paths.", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text("The pilot keeps all flight controls.", color = p.secondary, fontSize = 14.sp)
                Text("Encrypted link. Phones nearby find this one by themselves; you allow each new one once.", color = p.secondary, fontSize = 14.sp)
                if (v.remembered > 0) SpButton("Forget ${v.remembered} allowed phone" + if (v.remembered == 1) "" else "s", null, Modifier.fillMaxWidth().testTag("companion-forget"), onClick = onForget)
                for (m in com.dronesurvey.core.PictureMode.entries) PictureRow(p, m, m == v.picture) { onPicture(m) }
                v.note?.let { Text(it, color = p.secondary, fontSize = 12.sp) }
            }
            v.peer == null -> {
                // a phone that found this one nearby asks to join: Allow lets it in and remembers it
                if (v.asking != null) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.5.dp, p.accent, RoundedCornerShape(8.dp)).padding(10.dp)
                    .testTag("companion-ask"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${v.asking} wants to join as the second phone", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SpButton("Decline", null, Modifier.weight(1f).testTag("companion-ask-decline")) { onAnswer(false) }
                        SpButton("Allow", SpIcons.Phone, Modifier.weight(1.3f).testTag("companion-ask-allow"), kind = SpKind.PRIMARY) { onAnswer(true) }
                    }
                }
                // M2: QR and code on the left, the modes on the right; the address on its own line under them
                val pair = v.pair
                val pageH = com.dronesurvey.app.ui.LocalSheetPageHeight.current
                Row(Modifier.testTag("companion-pair-row"), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val bmp = remember(pair) { pair?.takeIf { it.addresses.isNotEmpty() }?.let { qrBitmap(it.toQr()) } }
                    // the QR takes what one page of the sheet leaves under the code (a fixed 100 dp QR and code overflowed
                    // the sheet by about 10%), at most 100 dp; before the sheet's first measure it starts small
                    androidx.compose.ui.layout.Layout({
                        if (bmp != null) Image(bmp.asImageBitmap(), "QR code for the second phone", Modifier.clip(RoundedCornerShape(6.dp)).testTag("companion-qr"),
                            filterQuality = FilterQuality.None)
                        else Box(Modifier.clip(RoundedCornerShape(6.dp)).background(p.raised), contentAlignment = Alignment.Center) {
                            Text("Turn on Wi-Fi or the hotspot", color = p.caution, fontSize = 11.sp, lineHeight = 13.sp, modifier = Modifier.padding(6.dp))
                        }
                        // shrinks rather than wrapping "123 456" at a large font
                        if (pair != null) com.dronesurvey.app.ui.FitText(pair.code.chunked(3).joinToString(" "), p.accent, 20f, minSp = 9f,
                            align = androidx.compose.ui.text.style.TextAlign.Center, textTag = "companion-code")
                    }, Modifier.width(104.dp)) { ms, c ->
                        val gap = 2.dp.roundToPx()
                        val code = ms.getOrNull(1)?.measure(androidx.compose.ui.unit.Constraints(maxWidth = c.maxWidth))
                        val under = code?.let { it.height + gap } ?: 0
                        val room = when {
                            pageH.value.isNaN() -> 72.dp.roundToPx()
                            pageH.value.isInfinite() -> Int.MAX_VALUE
                            else -> pageH.roundToPx() - under
                        }
                        val side = minOf(100.dp.roundToPx(), c.maxWidth, room).coerceAtLeast(48.dp.roundToPx())
                        val qr = ms[0].measure(androidx.compose.ui.unit.Constraints.fixed(side, side))
                        val w = c.maxWidth
                        layout(w, side + under) {
                            qr.placeRelative((w - side) / 2, 0)
                            if (code != null) code.placeRelative((w - code.width) / 2, side + gap)
                        }
                    }
                    // 32 dp rows so the three fit one page beside the QR
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (m in CompanionMode.entries) ModeRow(p, m, m == v.mode, minH = 32.dp) { onMode(m) }
                    }
                }
                if (pair != null) com.dronesurvey.app.ui.CutText((pair.addresses.firstOrNull()?.let { "$it:${pair.port}" } ?: "No address yet") +
                    (if (pair.ssid != null) " · its own Wi-Fi ${pair.ssid}, password ${pair.pass}" else " · phones nearby find it by themselves"),
                    color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("companion-pair-address"))
                MovesRow(v.movesAllowed, onMoves)
                SticksRows(v.sticksAllowed, onSticks)
            }
            else -> {
                // what the joined phone may do now, and the one way to end all of it
                val role = v.role()
                Text(role, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("companion-role"))
                if (onRevoke != null && role != WATCHING) SpButton("Revoke: back to watching only", DsIcons.Hand, Modifier.fillMaxWidth().testTag("companion-revoke"),
                    kind = SpKind.TINTED, onClick = onRevoke)
                // M3b: compact controls while connected (also in flight)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    com.dronesurvey.app.ui.CutText("Camera holder · " + if (v.holder == CameraHolder.SECOND) "Second phone · ${v.peer}" else "This phone",
                        color = if (v.holder == CameraHolder.SECOND) HOLDER_SECOND else p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).testTag("companion-holder"))
                    Text(listOf(v.delayMs?.let { String.format(Locale.US, "%.1f s delay", it / 1000.0) } ?: "— delay",
                        v.fps?.let { String.format(Locale.US, "%.0f fps", it) } ?: "— fps").joinToString(" · "), color = p.secondary, fontSize = 13.sp, maxLines = 1)
                }
                (if (v.holder == CameraHolder.MAIN && v.cameraAsked) "${v.peer} asks for the camera. It only gets it when you tap Give camera control."
                else v.suggestion?.takeIf { v.holder == CameraHolder.MAIN }?.let { "${v.peer} suggests: $it" } ?: v.why)?.let { Text(it, color = p.secondary, fontSize = 11.sp) }
                if (!picking) SpButton("Change mode  /  ${v.mode.label}", SpIcons.Sliders, Modifier.fillMaxWidth().testTag("companion-change-mode")) { picking = true }
                else for (m in CompanionMode.entries) ModeRow(p, m, m == v.mode) { onMode(m); picking = false }
                if (!pickingPicture) SpButton("Picture  /  ${v.picture.label}" + if (v.pictureNow != null && v.pictureNow != v.picture) " (sending ${v.pictureNow.label.lowercase()})" else "",
                    DsIcons.Video, Modifier.fillMaxWidth().testTag("companion-change-picture")) { pickingPicture = true }
                else for (m in com.dronesurvey.core.PictureMode.entries) PictureRow(p, m, m == v.picture) { onPicture(m); pickingPicture = false }
                v.pictureWhy?.let { if (v.picture == com.dronesurvey.core.PictureMode.LIVE) com.dronesurvey.app.ui.CutText(it, color = p.caution, fontSize = 11.sp) }
                MovesRow(v.movesAllowed, onMoves)
                SticksRows(v.sticksAllowed, onSticks)
                if (v.sticksAskAt != null) SpButton("Hand over or keep the sticks", DsIcons.Hand, Modifier.fillMaxWidth().testTag("companion-review-sticks"), kind = SpKind.TINTED, onClick = onReviewSticks)
                if (v.move != null) SpButton("Fly or decline: ${v.move.request.label}", DsIcons.Up, Modifier.fillMaxWidth().testTag("companion-review-move"), kind = SpKind.TINTED, onClick = onReviewMove)
                if (v.path != null) SpButton("Review the suggested path", DsIcons.Route, Modifier.fillMaxWidth(), kind = SpKind.TINTED, onClick = onReviewPath)
            }
        }
    }
}

/** What the joined phone may do now, in the pilot's words (core GuestAssist). */
internal fun HostView.role(): String = com.dronesurvey.core.GuestAssist.role(mode, holder, movesAllowed, sticksAllowed, false)
private val WATCHING = com.dronesurvey.core.GuestAssist.role(CompanionMode.VIEW, CameraHolder.MAIN, false, false, false)

/** The pilot's switch for co-pilot moves: off whenever sharing starts. */
@Composable
private fun MovesRow(on: Boolean, onChange: (Boolean) -> Unit) {
    com.dronesurvey.app.ui.PanelRow(DsIcons.Up, "Second phone can ask for short moves",
        "Off at each start. Each move flies only on your hold: ${Units.ft(CoPilot.MAX_ACROSS_M)} at most, slowly.",
        Modifier.testTag("companion-moves-switch"), checked = on) { onChange(!on) }
}

/** M2 / M3: a 52 dp mode row with a radio dot, its name and what it adds. */
@Composable
private fun ModeRow(p: Palette, m: CompanionMode, on: Boolean, minH: androidx.compose.ui.unit.Dp = 36.dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = minH).clip(shape).background(if (on) p.selected else p.raised)
        .border(1.5.dp, if (on) p.accent else p.border, shape).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp)
        .testTag("companion-mode-${m.wire}").semantics(mergeDescendants = true) { contentDescription = m.label + if (on) ", selected" else "" },
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(18.dp).clip(CircleShape).border(2.dp, if (on) p.accent else p.secondary, CircleShape), contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(10.dp).clip(CircleShape).background(p.accent))
        }
        // the note sits beside the name when it fits and drops under it when it doesn't, never cut with "…";
        // explicit line heights: the theme's 24 sp line made a row 39 dp at font scale 1.3
        FlowRow(Modifier.padding(start = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(m.label, color = if (on) p.accent else p.text, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.alignByBaseline())
            Text(when (m) {
                CompanionMode.VIEW -> "Video, map, pins, paths"
                CompanionMode.SHARED -> "Also tilt and zoom"
                CompanionMode.FULL -> "Also shutter"
            }, color = p.secondary, fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.alignByBaseline())
        }
    }
}

/** Live stream or Light picture: a 36 dp row with a radio dot, its name and one line on what it does. */
@Composable
private fun PictureRow(p: Palette, m: com.dronesurvey.core.PictureMode, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(shape).background(if (on) p.selected else p.raised)
        .border(1.5.dp, if (on) p.accent else p.border, shape).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp)
        .testTag("companion-picture-${m.wire}").semantics(mergeDescendants = true) { contentDescription = m.label + if (on) ", selected" else "" },
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(18.dp).clip(CircleShape).border(2.dp, if (on) p.accent else p.secondary, CircleShape), contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(10.dp).clip(CircleShape).background(p.accent))
        }
        // the note beside the name when it fits, under it when it doesn't, never cut with "…"
        FlowRow(Modifier.padding(start = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(m.label, color = if (on) p.accent else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.alignByBaseline())
            Text(when (m) {
                com.dronesurvey.core.PictureMode.LIVE -> "Smooth video, needs strong Wi-Fi"
                com.dronesurvey.core.PictureMode.LIGHT -> "4 pictures a second, weak Wi-Fi OK"
            }, color = p.secondary, fontSize = 11.sp, modifier = Modifier.alignByBaseline())
        }
    }
}

@Composable
private fun StopButton(modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.height(48.dp).clip(shape).background(p.stop).border(1.5.dp, p.stop, shape).clickable(onClick = onClick).testTag("companion-stop"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Icon(DsIcons.StopSign, null, Modifier.size(20.dp), tint = Color.White)
        Text("Stop sharing", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp))
    }
}

/** tokens-08-companion.json: the camera-holder colours. */
private val HOLDER_SECOND = Color(0xFFFFDA47)

// ------------------------------------------------------------------------------------------------- suggested path (M6a-M6d)

/** The card for a path the second phone suggested (M6a, M6b), and its checks two to a page (M6c). Nothing here moves the drone. */
@Composable
fun PathReviewPanel(modifier: Modifier, r: PathReview, onDecline: () -> Unit, onReview: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val req = r.request
    val lines = r.checks
    var page by remember(req.id) { mutableStateOf(-1) }   // -1 = the request; 0.. = check pages
    val pages = lines?.chunked(2).orEmpty()
    PagedSheet("${req.from} asked for a flight path", onClose, modifier.testTag("companion-path"), icon = null, tag = "SUGGESTION", tagColor = SuggestPurple,
        footer = {
            if (page < 0 || pages.isEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SpButton("Decline", null, Modifier.weight(1f).testTag("companion-path-decline"), onClick = onDecline)
                // only once every check has finished, so the pilot sees the ground and clearance results (unknowns included) first
                SpButton(if (lines == null || r.progress != null) "Checking…" else "Review as mission", DsIcons.Route,
                    Modifier.weight(1.8f).testTag("companion-path-review"), kind = SpKind.PRIMARY, enabled = lines != null && r.progress == null, onClick = onReview)
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SpButton("Request", SpIcons.Back, Modifier.weight(1.2f).testTag("companion-checks-back")) { page = -1 }
                SpButton("", SpIcons.Back, Modifier.weight(0.5f), enabled = page > 0) { page-- }
                Text("Checks  ${page + 1} / ${pages.size}", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
                SpButton("", DsIcons.Right, Modifier.weight(0.5f).testTag("companion-checks-next"), enabled = page < pages.size - 1) { page++ }
            }
        }) {
        if (page < 0 || pages.isEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PathThumb(req.points, Modifier.width(176.dp).height(94.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${Units.distance(req.lengthM)}  ·  ${req.points.size} points", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    com.dronesurvey.app.ui.CutText("${Units.ft(req.aglM)} above ground" + if (req.note.isNotBlank()) " · “${req.note}”" else "", color = p.secondary, fontSize = 12.sp)
                    ChecksSummary(lines, r.progress, Modifier.fillMaxWidth()) { if (pages.isNotEmpty()) page = 0 }
                }
            }
            Text("Review as mission opens it in the normal mission review. Nothing moves until you start a leg there, the usual way.", color = p.secondary, fontSize = 11.sp)
        } else for (l in pages[page]) CheckRow(p, l)
    }
}

/** "2 cautions · 2 unknown" (M6a) or "Checks · 1 problem" (M6b); a tap opens the checks. */
@Composable
private fun ChecksSummary(lines: List<CheckLine>?, progress: String?, modifier: Modifier, onOpen: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    if (lines == null) {
        Box(modifier.height(48.dp).clip(shape).border(1.5.dp, p.border, shape).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
            Text(progress ?: "Checking…", color = p.caution, fontSize = 12.sp, maxLines = 2)
        }
        return
    }
    val problems = lines.count { it.status == CheckStatus.PROBLEM }
    val cautions = lines.count { it.status == CheckStatus.CAUTION }
    val unknown = lines.count { it.status == CheckStatus.UNKNOWN }
    val (text, fill, fg, icon) = when {
        problems > 0 -> Quad("Checks · $problems problem" + if (problems > 1) "s" else "", p.caution, p.onLight, DsIcons.Warn)
        cautions > 0 || unknown > 0 -> Quad(listOfNotNull(cautions.takeIf { it > 0 }?.let { "$it caution" + if (it > 1) "s" else "" },
            unknown.takeIf { it > 0 }?.let { "$it unknown" }).joinToString(" · "), p.selected, p.accent, DsIcons.Info)
        else -> Quad("Checks · all OK", p.selected, p.accent, DsIcons.Check)
    }
    Row(modifier.height(48.dp).clip(shape).background(fill).border(1.5.dp, if (problems > 0) fill else p.accent, shape).clickable(onClick = onOpen)
        .testTag("companion-checks-open"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(20.dp), tint = fg)
        Text(text, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp), maxLines = 1)
    }
}

private data class Quad(val text: String, val fill: Color, val fg: Color, val icon: ImageVector)

/** M6c: status word with its icon, the check's name, one sentence, and its source. */
@Composable
private fun CheckRow(p: Palette, l: CheckLine) {
    val c = statusColor(p, l.status)
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(p.base.copy(alpha = 0.6f)).border(1.dp, p.border, shape).padding(horizontal = 10.dp, vertical = 6.dp)
        .testTag("companion-check-${l.title}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(statusIcon(l.status), null, Modifier.size(15.dp), tint = c)
            Text(l.status.label.uppercase(), color = c, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp).width(92.dp), maxLines = 1)
            Text(l.title, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Text(l.text, color = p.text, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold)
        com.dronesurvey.app.ui.CutText("Source · " + l.source, color = p.secondary, fontSize = 10.sp, lineHeight = 12.sp)
    }
}

fun statusColor(p: Palette, s: CheckStatus): Color = when (s) {
    CheckStatus.OK -> p.accent
    CheckStatus.CAUTION -> p.caution
    CheckStatus.PROBLEM -> p.danger
    CheckStatus.UNKNOWN -> UnknownPurple
}

private fun statusIcon(s: CheckStatus): ImageVector = when (s) {
    CheckStatus.OK -> DsIcons.Check
    CheckStatus.CAUTION -> DsIcons.Warn
    CheckStatus.PROBLEM -> DsIcons.StopSign
    CheckStatus.UNKNOWN -> DsIcons.Info
}

/** The suggested path drawn small, dashed purple with its points (no map under it: the main map stays as it is). */
@Composable
private fun PathThumb(points: List<LatLon>, modifier: Modifier) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Box(modifier.clip(shape).background(p.raised).border(1.dp, p.border, shape).semantics { contentDescription = "The suggested path, ${points.size} points" }) {
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            if (points.size < 2) return@Canvas
            val origin = points.first()
            val en = points.map { Geo.toEastNorth(origin, it) }
            val minE = en.minOf { it.first }; val maxE = en.maxOf { it.first }
            val minN = en.minOf { it.second }; val maxN = en.maxOf { it.second }
            val span = maxOf(maxE - minE, maxN - minN, 1.0)
            val sc = minOf(size.width, size.height) / span
            val ox = (size.width - (maxE - minE) * sc) / 2; val oy = (size.height - (maxN - minN) * sc) / 2
            val pts = en.map { (e, n) -> Offset((ox + (e - minE) * sc).toFloat(), (size.height - oy - (n - minN) * sc).toFloat()) }
            val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
            for (i in 0 until pts.size - 1) drawLine(SuggestPurple, pts[i], pts[i + 1], 3.dp.toPx(), pathEffect = dash)
            for (o in pts) drawCircle(SuggestPurple, 4.dp.toPx(), o)
        }
    }
}

// ------------------------------------------------------------------------------------------------- flying screen chip (M4)

/**
 * M4 / M4b: the sharing sign on the flying screen, up the whole time this phone shares: which phone watches and what it may do,
 * or what it asks for right now. Yellow while it holds the camera. A tap opens what it asks for, else the Second phone panel.
 * Beside it, one button: take the camera back, give it when asked, or Revoke ([onRevoke]) while it may do more than watch.
 * Nothing else of the second phone goes over the video. [onCamera] takes the camera back, or gives it.
 */
@Composable
fun CompanionChip(v: HostView, modifier: Modifier, onCamera: () -> Unit, onRevoke: (() -> Unit)? = null, onOpen: () -> Unit) {
    val p = LocalPalette.current
    if (!v.sharing && v.peer == null && v.asking == null) return
    val shape = RoundedCornerShape(8.dp)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val second = v.holder == CameraHolder.SECOND
        val dark = p.base.copy(alpha = 0.9f)
        val (text, fill, fg, border) = when {
            v.asking != null -> Quad4("${v.asking} asks to join", dark, p.accent, p.accent)
            v.peer == null -> Quad4("Nobody has joined", dark, p.text, p.border)
            v.sticksAskAt != null -> Quad4("Asks for the sticks", dark, SuggestPurple, SuggestPurple)
            v.move != null -> Quad4("Asks: ${v.move.request.label}", dark, SuggestPurple, SuggestPurple)
            second -> Quad4(v.role(), HOLDER_SECOND, p.onBright, HOLDER_SECOND)
            v.mode.camera && v.cameraAsked -> Quad4("Asks for the camera", dark, SuggestPurple, SuggestPurple)
            v.mode.camera && v.suggestion != null -> Quad4("Suggests: ${v.suggestion}", dark, SuggestPurple, SuggestPurple)
            v.path != null -> Quad4("Suggests a path", dark, SuggestPurple, SuggestPurple)
            else -> Quad4(v.role(), dark, p.accent, p.accent)
        }
        Row(Modifier.width(210.dp).height(48.dp).clip(shape).background(fill).border(1.5.dp, border, shape).clickable(onClick = onOpen).padding(horizontal = 10.dp)
            .testTag("companion-chip"), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (second) DsIcons.Video else SpIcons.Phone, null, Modifier.size(18.dp), tint = fg)
            Column(Modifier.padding(start = 8.dp)) {
                com.dronesurvey.app.ui.FitText("Sharing" + (v.peer?.let { " · $it" } ?: ""), if (second) fg else p.text, 12f, minSp = 8f)
                com.dronesurvey.app.ui.FitText(text, fg, 14f, minSp = 9f, wrap = true)
            }
        }
        val (word, tag, act) = when {
            v.peer == null -> Triple(null, "", {})
            !second && v.mode.camera && (v.cameraAsked || v.suggestion != null) -> Triple("Give camera control", "companion-chip-give", onCamera)
            // the camera is all it has: take just that back. With moves or sticks allowed too, Revoke ends everything at once
            second && !v.movesAllowed && !v.sticksAllowed -> Triple("Take camera back", "companion-chip-takeback", onCamera)
            onRevoke != null && v.role() != WATCHING -> Triple("Revoke", "companion-chip-revoke", onRevoke)
            second -> Triple("Take camera back", "companion-chip-takeback", onCamera)
            else -> Triple(null, "", {})
        }
        if (word != null) Row(Modifier.height(48.dp).clip(shape).background(dark).border(1.5.dp, if (tag == "companion-chip-give") SuggestPurple else p.border, shape)
            .clickable(onClick = act).padding(horizontal = 10.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (tag == "companion-chip-give") DsIcons.Video else DsIcons.Hand, null, Modifier.size(18.dp), tint = p.text)
            Text(word, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

private data class Quad4(val text: String, val fill: Color, val fg: Color, val border: Color)

// ------------------------------------------------------------------------------------------------------- asked-for move

/**
 * The card for a short move the second phone asked for: who, which way and how far with an arrow, and how long it stays valid.
 * Hold to fly: it's checked against where the drone is now, automated sticks arm if needed and start the usual 5 second warning;
 * the remote's sticks or STOP end it. Decline tells the second phone.
 */
@Composable
fun MoveAskPanel(modifier: Modifier, a: MoveAsk, onFly: () -> String?, onDecline: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val gate = remember(a.request.id) { HoldGate() }
    val left = (a.leftMs(rememberNow()) + 999) / 1000
    PagedSheet("${a.request.from} asks: ${a.request.label}", onClose, modifier.testTag("companion-move-card"), icon = null, tag = "MOVE", tagColor = SuggestPurple,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                SpButton("Decline", null, Modifier.weight(1f).testTag("companion-move-decline"), onClick = onDecline)
                com.dronesurvey.app.ui.HoldBar("Hold to fly", gate, a.request.id, Modifier.weight(1.8f).testTag("companion-move-fly"), enabled = left > 0) { gate.result(onFly()) }
            }
        }) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            MoveArrow(a.request.dir, Modifier.size(72.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(com.dronesurvey.core.GuestAssist.frame(a.request.dir) + ".", color = p.text, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold)
                Text(if (left > 0) "Valid for $left s, then it's gone." else "Too old to fly.", color = if (left > 5) p.text else p.caution, fontSize = 13.sp, lineHeight = 16.sp,
                    modifier = Modifier.testTag("companion-move-left"))
                Text("Needs automated sticks on.", color = p.caution, fontSize = 12.sp, lineHeight = 15.sp)
            }
        }
        Text(com.dronesurvey.app.fork.NO_BRAKE, color = p.caution, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold)
        Text("Worked out from where the drone is when you hold. Flies at ${Units.mph(CoPilot.SPEED_MS)} after the 5 second warning. Your sticks, STOP, or Stop on the second phone end it.",
            color = p.secondary, fontSize = 12.sp, lineHeight = 15.sp)
    }
}
