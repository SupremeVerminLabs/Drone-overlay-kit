package com.dronesurvey.app.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.FitText
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.Pack07
import com.dronesurvey.app.ui.RailDivider
import com.dronesurvey.app.ui.batteryColor
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import java.util.Locale
import kotlin.math.roundToInt

/*
 * Small pieces of the second phone's screen (CompanionScreen.kt), drawn after Astra's pack 08 companion frames (S1-S8,
 * C08, C09). Colours come from the palette (so bright sun works) except the suggestion purple, which is pack 08's own token.
 * Nothing here sends anything: every control hands its tap to the caller.
 */

/** tokens-08-companion.json "suggestion": the colour kept for a suggested path (and the second phone's pins) only. */
internal val SuggestPurple = Color(0xFFE3BCFF)

/** The pack 08 icons the base set (DsIcons) doesn't have; same 24 x 24 stroke style. */
internal object SpIcons {
    private fun icon(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), stroke = SolidColor(Color.White), strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()

    val Back: ImageVector by lazy { icon("back", "M15 5l-7 7 7 7") }
    val Wifi: ImageVector by lazy { icon("wifi", "M2 9q10-8 20 0M5 13q7-5.5 14 0M8.5 16.5q3.5-2.5 7 0M12 20v.1") }
    val Phone: ImageVector by lazy { icon("phone", "M7 2h10v20H7ZM11 18h2") }
    val Pencil: ImageVector by lazy { icon("pencil", "M4 20l1-5L16 4l4 4L9 19ZM14 6l4 4") }
    val Undo: ImageVector by lazy { icon("undo", "M9 5 4 10l5 5M4 10h10a6 6 0 0 1 0 12h-3") }
    val Trash: ImageVector by lazy { icon("trash", "M3 6h18M8 6V3h8v3M5 6l1 16h12l1-16M10 10v8m4-8v8") }
    val Send: ImageVector by lazy { icon("send", "M3 3l18 9-18 9 3-9ZM6 12h8") }
    val Sliders: ImageVector by lazy { icon("sliders", "M3 7h10M17 7h4M13 5v4h4V5ZM3 17h4M11 17h10M7 15v4h4v-4Z") }
    val Qr: ImageVector by lazy { icon("qr", "M3 3h7v7H3ZM14 3h7v7h-7ZM3 14h7v7H3ZM14 14h3v3h-3ZM20 14v3M14 20h3M20 20h1") }
}

// ------------------------------------------------------------------------------------------------------------ chips, buttons

/** A one-line chip (pack 08: mode, link, frame age, notes): icon and text in a 34 dp rounded box. */
@Composable
internal fun SpChip(
    text: String, icon: ImageVector?, modifier: Modifier = Modifier, tint: Color? = null, border: Color? = null, fill: Color? = null,
    height: Dp = 34.dp, fontSp: Float = 14f,
) {
    val p = LocalPalette.current
    val fg = tint ?: p.text
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.height(height).clip(shape).background(fill ?: p.base.copy(alpha = 0.92f)).border(p.controlBorder + 0.5.dp, border ?: p.border, shape)
        .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = fg)
        com.dronesurvey.app.ui.CutText(text, color = fg, fontSize = fontSp.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The link readout ("0.4 s delay · 4 fps"); a dash for a figure that hasn't been measured yet, never a made-up one. */
@Composable
internal fun LinkChip(delayMs: Long?, fps: Double?, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val delay = delayMs?.let { String.format(Locale.US, "%.1f s delay", it / 1000.0) } ?: "— delay"
    val rate = fps?.let { String.format(Locale.US, "%.0f fps", it) } ?: "— fps"
    SpChip("$delay · $rate", SpIcons.Wifi, modifier.testTag("companion-link"), tint = p.accent, border = p.accent, fill = p.base, height = 34.dp)
}

internal enum class SpKind { PRIMARY, NORMAL, TINTED }

/** A 48 dp button with its icon and label centred (pack 08's join, send and give-back buttons). */
@Composable
internal fun SpButton(
    text: String, icon: ImageVector?, modifier: Modifier = Modifier, kind: SpKind = SpKind.NORMAL, enabled: Boolean = true,
    height: Dp = 48.dp, onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val (bg, fg, edge) = when {
        !enabled -> Triple(p.surface.copy(alpha = 0.9f), p.disabledText, p.border.copy(alpha = 0.5f))
        kind == SpKind.PRIMARY -> Triple(p.accent, p.onLight, p.accent)
        kind == SpKind.TINTED -> Triple(p.selected, p.accent, p.accent)
        else -> Triple(p.surface.copy(alpha = 0.94f), p.text, p.border)
    }
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.heightIn(min = height).clip(shape).background(bg).border(p.controlBorder + 0.5.dp, edge, shape).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) Icon(icon, null, Modifier.padding(end = 10.dp).size(20.dp), tint = fg)
        com.dronesurvey.app.ui.CutText(text, color = fg, fontSize = 15.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** A notice card (S1a note, S1b errors, S4 camera card, S7b status): icon, a coloured title, one or two lines, and a slot. */
@Composable
internal fun SpCard(
    title: String, body: String?, icon: ImageVector, color: Color, modifier: Modifier = Modifier, tinted: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(10.dp)
    Row(modifier.clip(shape).background(p.base).background(if (tinted) color.copy(alpha = 0.16f) else Color.Transparent)
        .border(p.controlBorder + 0.5.dp, color, shape).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(24.dp), tint = color)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            com.dronesurvey.app.ui.CutText(title, color = color, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
            if (body != null) com.dronesurvey.app.ui.CutText(body, color = p.text, fontSize = 13.sp, lineHeight = 16.sp)
        }
        if (trailing != null) trailing()
    }
}

/** A field label: "ADDRESS AND PORT", "LABEL / OPTIONAL". */
@Composable
internal fun SpLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), color = LocalPalette.current.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = modifier)
}

/** A one-line text box with a pencil (S1a, S6, S7). [highlight] colours the border (an error points at its field). */
@Composable
internal fun SpField(
    value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "", keyboard: KeyboardType = KeyboardType.Text,
    highlight: Color? = null, big: Boolean = false, enabled: Boolean = true,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    BasicTextField(
        value = value, onValueChange = onChange, enabled = enabled, singleLine = true,
        textStyle = TextStyle(color = p.text, fontSize = if (big) 20.sp else 16.sp, fontWeight = FontWeight.Bold),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        cursorBrush = SolidColor(p.accent),
        modifier = modifier,
        decorationBox = { inner ->
            Row(Modifier.fillMaxWidth().height(if (big) 54.dp else 48.dp).clip(shape).background(p.surface).border(p.controlBorder + 0.5.dp, highlight ?: p.border, shape)
                .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, color = p.disabledText, fontSize = if (big) 18.sp else 15.sp, maxLines = 1)
                    inner()
                }
                Icon(SpIcons.Pencil, null, Modifier.padding(start = 8.dp).size(20.dp), tint = p.accent)
            }
        },
    )
}

/** The title row of the map pages (S6, S7): "< Watch", the page's name, and the link readout. */
@Composable
internal fun PageHeader(title: String, delayMs: Long?, fps: Double?, onBack: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxWidth().height(56.dp).background(p.base)) {
        Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.fillMaxHeight().clickable(onClick = onBack).padding(start = 22.dp, end = 18.dp).testTag("companion-back-to-watch")
                .semantics(mergeDescendants = true) { contentDescription = "Back to watching" }, verticalAlignment = Alignment.CenterVertically) {
                Icon(SpIcons.Back, null, Modifier.size(20.dp), tint = p.text)
                Text("Watch", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp), maxLines = 1)
            }
            com.dronesurvey.app.ui.CutText(title, color = p.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp))
            LinkChip(delayMs, fps, Modifier.padding(start = 8.dp))
        }
    }
}

// --------------------------------------------------------------------------------------------------------------- flight strip

private class Cell(val label: String, val value: String, val color: Color? = null)

/**
 * The second phone's flight strip (S2, 780 x 53): height, home, speed, battery, GPS, flight time, the recording state, the
 * link readout and the close button. Values are the main phone's telemetry; anything not reported shows a dash.
 */
@Composable
internal fun FlightStrip(t: Telemetry, delayMs: Long?, fps: Double?, onClose: () -> Unit) {
    val p = LocalPalette.current
    val on = t.connected
    val bat = if (on) t.batteryPct else null
    val bc = batteryColor(p, bat)
    val cells = listOf(
        Cell("Height", if (on) t.heightM?.let { Units.ft(it) } ?: "—" else "—"),
        Cell("Home", if (on) t.distanceFromHomeM?.let { Units.distance(it) } ?: "—" else "—"),
        Cell("Speed", if (on) Units.mph(t.horizontalSpeedMs) else "—"),
        Cell("Battery", bat?.let { "$it%" } ?: "—", if (bat == null || bc == p.accent) null else bc),
        Cell("GPS", if (on) t.gpsLevel?.let { "$it/5 · ${t.satellites?.toString() ?: "—"}" } ?: "—" else "—"),
        Cell("Flight", if (on) Units.clock(t.flightTimeSec) else "—"),
    )
    Box(Modifier.fillMaxWidth().height(53.dp).background(p.base.copy(alpha = 0.96f)).testTag("companion-flight-strip")) {
        Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                cells.forEachIndexed { i, c ->
                    if (i > 0) Box(Modifier.width(1.dp).height(34.dp).background(p.divider))
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        FitText(c.label.uppercase(), p.secondary, 11f, minSp = 8f, align = TextAlign.Center)
                        FitText(c.value, c.color ?: if (c.value == "—") p.secondary else p.text, 16f, minSp = 10f, align = TextAlign.Center, textTag = "companion-tele-${c.label}")
                    }
                }
                Box(Modifier.width(1.dp).height(34.dp).background(p.divider))
            }
            // recording state from the main phone (or that the main phone has no drone linked)
            val (dot, word) = when {
                !on -> p.caution to "NO DRONE"
                t.recording -> p.rec to "REC"
                else -> p.secondary to "IDLE"
            }
            Row(Modifier.padding(horizontal = 12.dp).testTag("companion-rec"), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                Text(word, color = if (!on) p.caution else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
            }
            LinkChip(delayMs, fps)
            Box(Modifier.size(48.dp).clickable(onClick = onClose).testTag("companion-close").semantics { contentDescription = "Leave the main phone" },
                contentAlignment = Alignment.Center) {
                Icon(DsIcons.Close, null, Modifier.size(22.dp), tint = p.text)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------- camera parts

/** 1x / 2x / 4x (S3), from the zoom steps the main phone offers; the main phone decides and clamps. */
@Composable
internal fun ZoomSteps(steps: List<String>, current: String?, enabled: Boolean, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.height(Pack07.BOTTOM_H).clip(shape).background(p.surface.copy(alpha = 0.94f)).border(p.controlBorder + 0.5.dp, p.border.copy(alpha = if (enabled) 1f else 0.5f), shape)
        .padding(3.dp).testTag("companion-zoom"), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (steps.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { Text("Zoom —", color = p.disabledText, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        }
        steps.take(4).forEach { z ->
            val isNow = z == current
            val fg = when { !enabled -> p.disabledText; isNow -> p.onLight; else -> p.text }
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(if (isNow && enabled) p.accent else Color.Transparent)
                .clickable(enabled = enabled && !isNow) { onPick(z) }.testTag("companion-zoom-$z")
                .semantics { contentDescription = "Zoom ${z}x" + if (isNow) ", in use" else "" }, contentAlignment = Alignment.Center) {
                FitText("${z}×", fg, 17f, minSp = 10f)
            }
        }
    }
}

/** Full remote camera's column (S5, S5b): the mode now, the shutter (or Stop rec), and Switch. 51 x 192. */
@Composable
internal fun CameraColumn(photo: Boolean, recording: Boolean, enabled: Boolean, onShutter: () -> Unit, onSwitch: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.width(51.dp).height(Pack07.RAIL_H).clip(shape).background(p.surface.copy(alpha = 0.94f)).border(p.controlBorder + 0.5.dp, p.border, shape),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val fg = if (enabled) p.text else p.disabledText
        Column(Modifier.fillMaxWidth().height(52.dp).semantics(mergeDescendants = true) { contentDescription = if (photo) "Photo mode" else "Video mode" },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(if (photo) DsIcons.Camera else DsIcons.Video, null, Modifier.size(19.dp), tint = fg)
            FitText(if (photo) "Photo" else "Video", fg, 12f, Modifier.padding(horizontal = 2.dp), minSp = 9f, align = TextAlign.Center)
        }
        RailDivider()
        val label = when { photo -> "Shoot"; recording -> "Stop rec"; else -> "Record" }
        Column(Modifier.fillMaxWidth().height(86.dp).clickable(enabled = enabled, onClick = onShutter).testTag("companion-shutter")
            .semantics(mergeDescendants = true) { contentDescription = when { photo -> "Take a photo"; recording -> "Stop recording"; else -> "Start recording" } },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(40.dp).clip(CircleShape).border(3.dp, fg, CircleShape), contentAlignment = Alignment.Center) {
                val c = if (!enabled) p.disabledText else if (photo) p.text else p.rec
                if (recording) Box(Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(c)) else Box(Modifier.size(28.dp).clip(CircleShape).background(c))
            }
            FitText(label, fg, 12f, Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp), minSp = 8.5f, align = TextAlign.Center)
        }
        RailDivider()
        val canSwitch = enabled && !recording
        val sw = if (canSwitch) p.accent else p.disabledText
        Column(Modifier.fillMaxWidth().weight(1f).clickable(enabled = canSwitch, onClick = onSwitch).testTag("companion-cammode")
            .semantics(mergeDescendants = true) { contentDescription = if (photo) "Switch to video" else "Switch to photo" },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(DsIcons.Switch, null, Modifier.size(19.dp), tint = sw)
            FitText("Switch", sw, 12f, Modifier.padding(horizontal = 2.dp), minSp = 8.5f, align = TextAlign.Center)
        }
    }
}

/** The lock over the greyed camera controls while the main pilot has the camera (S4). */
@Composable
internal fun LockBadge(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.size(46.dp).clip(CircleShape).background(p.base).border(p.controlBorder + 0.5.dp, p.border, CircleShape)
        .semantics { contentDescription = "Camera controls locked: the main pilot has the camera" }, contentAlignment = Alignment.Center) {
        Icon(DsIcons.Lock, null, Modifier.size(22.dp), tint = p.text)
    }
}

// ---------------------------------------------------------------------------------------------------------------- path bits

/** A suggested height in whole feet for the editor (S7: 66-393 ft inside 20-120 m). */
internal fun wholeFeet(m: Double): Int = (m * 3.28084).roundToInt()

internal const val FT_PER_M = 3.28084
internal const val AGL_STEP_FT = 10

/** Length of a tapped path, metres. */
internal fun pathLengthM(points: List<LatLon>): Double = points.zipWithNext().sumOf { (a, b) -> Geo.distanceM(a, b) }

/** − / height / + in whole feet (S7). Shows what is stored (40 m reads 131 ft) until a deliberate tap changes it. */
@Composable
internal fun HeightStepper(feet: Int, minFt: Int, maxFt: Int, onMinus: () -> Unit, onPlus: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StepKey(DsIcons.Minus, "Lower by $AGL_STEP_FT ft", feet > minFt, "companion-agl-minus", onMinus)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text("$feet ft", color = p.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.testTag("companion-agl-value"))
        }
        StepKey(DsIcons.Plus, "Higher by $AGL_STEP_FT ft", feet < maxFt, "companion-agl-plus", onPlus)
    }
}

@Composable
private fun StepKey(icon: ImageVector, description: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.size(52.dp, 48.dp).clip(shape).background(p.surface).border(p.controlBorder + 0.5.dp, if (enabled) p.border else p.border.copy(alpha = 0.5f), shape)
        .clickable(enabled = enabled, onClick = onClick).testTag(tag).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (enabled) p.text else p.disabledText)
    }
}

// --------------------------------------------------------------------------------------------------------------- join errors

/** Which S1b case an error from the main phone or the link is (the texts come from CompanionHost and CompanionClient). */
internal enum class JoinProblem { WRONG_CODE, UNREACHABLE, BUSY, STOPPED, LOST, OTHER }

internal fun joinProblem(e: String?): JoinProblem? = when {
    e == null -> null
    e.contains("Wrong code", ignoreCase = true) -> JoinProblem.WRONG_CODE
    e.startsWith("Couldn't reach") -> JoinProblem.UNREACHABLE
    e.contains("already has a second phone") -> JoinProblem.BUSY
    e.contains("stopped sharing", ignoreCase = true) || e.startsWith("Sharing stopped") -> JoinProblem.STOPPED
    e.startsWith("Lost the main phone") -> JoinProblem.LOST
    else -> JoinProblem.OTHER
}

/** The frame age readout's text and whether the picture counts as stale (older than [STALE_FRAME_S]). */
internal const val STALE_FRAME_S = 3.0

internal fun frameAgeText(ageS: Double?): Pair<String, Boolean> = when {
    ageS == null -> "Waiting for video" to false
    ageS > STALE_FRAME_S -> String.format(Locale.US, "%.0f s old · Stale picture", ageS) to true
    else -> String.format(Locale.US, "%.1f s old · Live view", ageS) to false
}

/**
 * What the second phone says over its video when something is off, and whether it's a warning; null while the picture
 * is fine (the top row already shows its age). [ageS] is how old the newest picture is.
 */
internal fun videoStatus(v: ClientView, ageS: Double?): Pair<String, Boolean>? = when {
    v.picture == null -> null // the main phone's reason is shown in place of the picture
    v.picture == com.dronesurvey.core.PictureMode.LIVE && !v.liveShowing -> "Starting the live video…" to false
    ageS == null -> null
    ageS > STALE_FRAME_S -> String.format(Locale.US, "No new picture for %.0f s: weak Wi-Fi or no drone video", ageS) to true
    else -> null
}

/** Keeps a spacer helper here so the screen file reads top to bottom. */
@Composable
internal fun HGap(w: Dp) = Spacer(Modifier.width(w))
