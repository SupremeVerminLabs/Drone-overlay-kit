package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.drone.HandoffInfo
import com.dronesurvey.core.FlightSafety
import com.dronesurvey.core.ReturnGauge
import com.dronesurvey.core.Severity
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units

/*
 * The cockpit's chrome (docs/COCKPIT.md): status strip, warning pill, telemetry strip with the Stop slot, view selector and
 * the map/camera thumbnail's frame. Sizes are in [Cockpit]. Nothing here sends anything to the drone or decides whether it may
 * be sent: every control hands its tap to the caller.
 */

/** [ChromeFont] with figures of equal width, so a changing number doesn't make its neighbours jiggle. */
@Composable
internal fun CockpitText(content: @Composable () -> Unit) = ChromeFont {
    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontFeatureSettings = "tnum"), content = content)
}

/** For a panel over the picture: a tap that misses its controls stops here instead of reaching the picture or map underneath. */
internal fun Modifier.swallowTaps(): Modifier = pointerInput(Unit) { detectTapGestures { } }

/** The status strip's items. [OPTIONAL] give way, last one first, when they don't all fit; the others always show. */
private enum class StripItem {
    IDENTITY, SATELLITES, LINK, BATTERY, TIME, MEDIA, LOCAL_DATA, REC, LIVE, MENU;
    companion object {
        /** Most important first. Controller battery belongs between TIME and MEDIA once telemetry carries one. */
        val OPTIONAL = listOf(SATELLITES, TIME, MEDIA, LOCAL_DATA)
        /** From the left edge. REC, LIVE and MENU are placed from the right, so starting a recording moves nothing else. */
        val LEFT = listOf(IDENTITY, SATELLITES, LINK, BATTERY, TIME, MEDIA, LOCAL_DATA)
        val RIGHT = listOf(MENU, LIVE, REC)
    }
}

/**
 * The 48 dp status strip: DEMO or the drone and its mode, satellites, link, battery with the charge to return at, flight time,
 * REC, LIVE and Menu. Unknown values show a dash. What doesn't fit is left out whole, never cut: first the local-data marker,
 * then the card's room, flight time and satellites.
 */
@Composable
fun CockpitStatus(
    t: Telemetry, status: String, demo: Boolean, handoff: HandoffInfo?, returnGauge: ReturnGauge?, media: String?, menuOpen: Boolean,
    edgeStart: Dp, edgeEnd: Dp, onDetails: () -> Unit, onMenu: () -> Unit,
) = CockpitText {
    val p = LocalPalette.current
    // not the shown drone's stream: the real one keeps going if demo mode is switched on meanwhile
    val live = com.dronesurvey.app.drone.DjiDrone.liveStream.collectAsState().value.streaming
    val localData = com.dronesurvey.app.data.LocalData.on.collectAsState().value
    StripLayout(Modifier.fillMaxWidth().height(Cockpit.STATUS_H).background(p.base.copy(alpha = 0.96f)).padding(start = edgeStart, end = edgeEnd)) {
        Identity(t, status, demo, handoff, Modifier.layoutId(StripItem.IDENTITY), onDetails)
        val gps = if (t.connected && t.stateFresh) t.gpsLevel else null
        val sats = if (t.connected && t.stateFresh) t.satellites else null
        StripValue(DsIcons.Gps, when { gps != null && gps <= 0 -> "No GPS"; sats != null -> "$sats"; gps != null -> "GPS $gps/5"; else -> "—" },
            when { gps == null -> p.secondary; gps <= 0 -> p.criticalText; gps < 3 -> p.caution; else -> p.accent },
            "Satellites ${sats ?: "unknown"}, GPS " + (gps?.let { "$it of 5" } ?: "unknown"), Modifier.layoutId(StripItem.SATELLITES).testTag("status-gps"))
        val link = if (t.connected) listOfNotNull(t.uplinkPct, t.downlinkPct).minOrNull() else null
        StripValue(DsIcons.Signal, link?.let { "$it%" } ?: "—", when { link == null -> p.secondary; link < FlightSafety.WEAK_LINK_PCT -> p.caution; else -> p.accent },
            "Link " + (link?.let { "$it percent" } ?: "unknown"), Modifier.layoutId(StripItem.LINK).testTag("status-link"))
        BatteryReturn(t, returnGauge, Modifier.layoutId(StripItem.BATTERY))
        val time = if (t.connected && t.stateFresh && t.flying) Units.clock(t.flightTimeSec) else "—"
        StripValue(DsIcons.Time, time, p.secondary, "Flight time " + if (time == "—") "not running" else time, Modifier.layoutId(StripItem.TIME).testTag("status-time"))
        if (media != null) Box(Modifier.layoutId(StripItem.MEDIA).fillMaxHeight().widthIn(min = Cockpit.HIT).clickable(onClickLabel = "Open flight details", onClick = onDetails)
            .testTag("status-media"), contentAlignment = Alignment.Center) { StripValue(DsIcons.Camera, media, p.secondary, null) }
        if (localData) StripValue(DsIcons.Shield, com.dronesurvey.core.LocalDataMode.MARKER, p.secondary, null, Modifier.layoutId(StripItem.LOCAL_DATA).testTag("status-local-data"))
        if (t.connected && t.recording) RecPill(t.recordingSec, Modifier.layoutId(StripItem.REC))
        if (live) LiveBadge(Modifier.layoutId(StripItem.LIVE))
        Row(Modifier.layoutId(StripItem.MENU).widthIn(min = 96.dp).height(Cockpit.STATUS_H).clip(RoundedCornerShape(8.dp)).background(if (menuOpen) p.selected else Color.Transparent)
            .drawBehind { if (!menuOpen) drawLine(p.divider, Offset(0f, size.height * 0.23f), Offset(0f, size.height * 0.77f), 1.dp.toPx()) }
            .clickable(role = Role.Button, onClick = onMenu).testTag("top-menu").semantics { contentDescription = if (menuOpen) "Close" else "Menu" }
            .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(if (menuOpen) DsIcons.Close else DsIcons.Menu, null, Modifier.size(20.dp), tint = p.accent)
            Text(if (menuOpen) "Close" else "Menu", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** Places the strip's items (each with its [StripItem] as layout id): see [CockpitStatus] for what gives way. */
@Composable
private fun StripLayout(modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { all, c ->
    val items = all.associateBy { it.layoutId as StripItem }
    val w = c.maxWidth; val h = c.maxHeight
    val gap = 12.dp.roundToPx()
    val loose = Constraints(maxHeight = h)
    val identity = items.getValue(StripItem.IDENTITY)
    val placed = (items.keys - StripItem.OPTIONAL.toSet() - StripItem.IDENTITY).associateWith { items.getValue(it).measure(loose) }.toMutableMap()
    // the room left for the identity and what may give way
    var room = w - placed.values.sumOf { it.width + gap }
    val wanted = identity.maxIntrinsicWidth(h)
    // the flight time and the rest come before a long mode's last letters, which its "…" chip shows in full
    val least = minOf(wanted, 176.dp.roundToPx())
    room -= least
    for (o in StripItem.OPTIONAL) {
        val pl = (items[o] ?: continue).measure(loose)
        // in order: once one doesn't fit, the less important ones after it don't slip in either
        if (pl.width + gap > room) break
        placed[o] = pl; room -= pl.width + gap
    }
    // still too long with nothing left to drop: the drone's name shortens (readable in full by its "…" chip)
    placed[StripItem.IDENTITY] = identity.measure(Constraints(maxWidth = minOf(wanted, least + room).coerceAtLeast(Cockpit.HIT.roundToPx()), maxHeight = h))
    layout(w, h) {
        var x = 0
        for (i in StripItem.LEFT) placed[i]?.let { it.placeRelative(x, (h - it.height) / 2); x += it.width + gap }
        x = w
        for (i in StripItem.RIGHT) placed[i]?.let { x -= it.width; it.placeRelative(x, (h - it.height) / 2); x -= gap }
    }
}

/** The strip's left end: a filled DEMO tag and the mode, or the drone's name over its mode or state. Opens the flight details. */
@Composable
private fun Identity(t: Telemetry, status: String, demo: Boolean, handoff: HandoffInfo?, modifier: Modifier, onDetails: () -> Unit) {
    val p = LocalPalette.current
    val (name, sub, nameColor) = statusWords(p, t, status, demo, handoff)
    Row(modifier.widthIn(min = Cockpit.HIT, max = 240.dp).fillMaxHeight().clickable(onClickLabel = "Open flight details", onClick = onDetails).testTag("flight-details"),
        verticalAlignment = Alignment.CenterVertically) {
        if (demo) {
            Box(Modifier.height(30.dp).clip(RoundedCornerShape(6.dp)).background(p.demo).padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
                Text(name, color = p.onBright, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
            CutText(sub, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false))
        } else Column(Modifier.weight(1f, fill = false)) {
            CutText(name, color = nameColor, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            CutText(sub, color = if (t.connected && t.stateFresh) p.accent else p.secondary, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Icon(DsIcons.Down, null, Modifier.padding(start = 5.dp).size(11.dp), tint = p.accent)
    }
}

/** An icon and its value in the status strip. [said] replaces the bare value for TalkBack. */
@Composable
private fun StripValue(icon: ImageVector, text: String, tint: Color, said: String?, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier.semantics(mergeDescendants = true) { if (said != null) contentDescription = said }, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = tint)
        // an ordinary reading stays white; only a caution or worse colours the words too
        Text(text, color = if (tint == p.secondary || tint == p.accent) p.text else tint, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
            modifier = Modifier.padding(start = 5.dp))
    }
}

/** What Clean view keeps in sight: the battery with the charge to return at, REC and LIVE. */
@Composable
fun CleanStatus(t: Telemetry, returnGauge: ReturnGauge?, live: Boolean, modifier: Modifier) = CockpitText {
    val p = LocalPalette.current
    Row(modifier.testTag("clean-status"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        BatteryReturn(t, returnGauge, Modifier.clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.9f)).padding(horizontal = 9.dp, vertical = 5.dp))
        if (t.connected && t.recording) RecPill(t.recordingSec)
        if (live) LiveBadge()
    }
}

/**
 * The top warning, as a 48 dp pill over the picture: its level's colour and shape (octagon danger, triangle caution, circle
 * info), the words, and what a tap shows. A tap anywhere opens or closes the full list, where warnings are accepted. Nothing
 * fades or slides, so a danger shows on the frame it appears.
 */
@Composable
fun WarningPill(text: String, severity: Severity, action: String, expanded: Boolean, modifier: Modifier, onToggle: () -> Unit) = CockpitText {
    val p = LocalPalette.current
    val bg = severityColor(p, severity)
    val fg = when (severity) { Severity.DANGER -> p.onDanger; Severity.CAUTION -> p.onLight; Severity.INFO -> p.text }
    val icon = when (severity) { Severity.DANGER -> FlightIcons.Emergency; Severity.CAUTION -> DsIcons.Warn; Severity.INFO -> DsIcons.Info }
    val level = severity.name.lowercase().replaceFirstChar { it.uppercase() }
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.height(Cockpit.HIT).clip(shape).background(bg).border(p.controlBorder, p.base, shape).clickable(role = Role.Button, onClick = onToggle).testTag("warning-pill")
        .semantics {
            contentDescription = if (expanded) "Hide the warning list" else "Show every warning and its action"
            // the description names the tap, so the warning itself goes here: TalkBack reads both
            stateDescription = "$level: $text"
        }.padding(start = 12.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp), tint = fg)
            CutText(text, color = fg, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, modifier = Modifier.padding(horizontal = 9.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (action.isNotEmpty()) {
                Box(Modifier.width(1.dp).height(24.dp).background(fg.copy(alpha = 0.45f)))
                Text(action, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 9.dp))
            }
            Icon(if (expanded) DsIcons.Up else DsIcons.Down, null, Modifier.padding(start = 8.dp).size(16.dp), tint = fg)
        }
    }
}

/** What the Stop slot stops right now: [label] names the real operation ("Stop leg"), [tag] goes on the button itself. */
class StopSlotState(val label: String, val sub: String, val enabled: Boolean, val tag: String)

/**
 * The fixed place for stopping whatever the app is flying: one tap, no hold. With nothing automated running ([s] null) it keeps
 * its size and place but is only a quiet outline that can't be tapped, so it never sends an unrelated command. Its words never
 * use [CutText] or [FitText]: their "…" chip takes taps and holds for itself, and every touch here has to stop.
 */
@Composable
fun StopSlot(s: StopSlotState?, modifier: Modifier, onStop: () -> Unit) = CockpitText {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    val fg = if (s != null) p.onStop else p.disabledText
    Box(modifier.width(Cockpit.STOP_W).height(Cockpit.HIT).testTag("stop-slot")) {
        Row(Modifier.fillMaxSize().clip(shape).then(
            if (s != null) Modifier.background(p.stop.copy(alpha = if (s.enabled) 1f else 0.7f)).border(p.emphasisedBorder, fg.copy(alpha = 0.6f), shape)
                .clickable(enabled = s.enabled, role = Role.Button, onClick = onStop).testTag(s.tag)
                .semantics { contentDescription = "${s.label}, ${s.sub}" }
            else Modifier.border(p.controlBorder, p.border.copy(alpha = 0.6f), shape).semantics(mergeDescendants = true) { contentDescription = "Nothing automated is running" })
            .padding(start = 8.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s != null) Icon(DsIcons.StopSign, null, Modifier.padding(end = 7.dp).size(24.dp), tint = fg)
            BoxWithConstraints(Modifier.weight(1f)) {
                val measurer = rememberTextMeasurer()
                val base = LocalTextStyle.current.merge(TextStyle(fontWeight = FontWeight.Bold))
                val label = s?.label ?: "Stop"; val sub = s?.sub ?: "Nothing running"
                fun lines(text: String, sp: Float) = measurer.measure(text, base.merge(TextStyle(fontSize = sp.sp)), constraints = Constraints(maxWidth = constraints.maxWidth)).lineCount
                val one = listOf(15f, 14f, 13f, 12f, 11f).firstOrNull { lines(label, it) == 1 }
                // a longer name ("Stop return home" at a large font) wraps and takes the second line's room; TalkBack still has both
                val labelSp = one ?: listOf(13f, 12f, 11f, 10f).firstOrNull { lines(label, it) <= 2 } ?: 9f
                val subSp = if (one == null) null else listOf(11f, 10f, 9f).firstOrNull { lines(sub, it) == 1 }
                Column {
                    Text(label, color = fg, fontSize = labelSp.sp, style = base)
                    if (subSp != null) Text(sub, color = fg, fontSize = subSp.sp, style = base)
                }
            }
        }
    }
}

/**
 * The 58 dp band along the bottom: the Stop slot, the five flight readings and the view selector. The readings follow the same
 * rules as [TelemetryRow]: live values only, a dash when unknown or stale.
 */
@Composable
fun TelemetryStrip(t: Telemetry, stop: @Composable () -> Unit, view: @Composable () -> Unit, edgeStart: Dp, edgeEnd: Dp, modifier: Modifier) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().height(Cockpit.TELEMETRY_H).background(p.base.copy(alpha = 0.96f))
        .drawBehind { drawLine(p.divider, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
        .testTag("telemetry-strip").padding(start = edgeStart, end = edgeEnd), verticalAlignment = Alignment.CenterVertically) {
        stop()
        CockpitText {
            Row(Modifier.weight(1f).padding(horizontal = Cockpit.GAP), verticalAlignment = Alignment.CenterVertically) { ReadingCells(flightReadings(t, cockpit = true)) }
        }
        view()
    }
}

/** The view in use, at the strip's right end; a tap opens [ViewChoices]. Sage for the camera views, tan for [survey]. */
@Composable
fun ViewSelector(label: String, icon: ImageVector, survey: Boolean, open: Boolean, modifier: Modifier, onToggle: () -> Unit) = CockpitText {
    val p = LocalPalette.current
    val fg = if (survey) p.survey else p.accent
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.width(Cockpit.VIEW_W).height(Cockpit.HIT).clip(shape).background(if (survey) p.surveyFill else p.selected)
        .border(if (open) p.emphasisedBorder + 1.dp else p.emphasisedBorder, fg, shape).clickable(role = Role.Button, onClick = onToggle).testTag("view-selector")
        .semantics { contentDescription = "$label view, " + if (open) "close the list of views" else "choose another view" }
        .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = fg)
        FitText(label, fg, 15f, Modifier.padding(horizontal = 8.dp).weight(1f), minSp = 10f)
        // the list opens upward from here
        Icon(if (open) DsIcons.Down else DsIcons.Up, null, Modifier.size(15.dp), tint = fg)
    }
}

/** One view in the list: [note] says in a few words what it shows, [tag] goes on the row's button. */
class ViewChoice(val label: String, val note: String, val icon: ImageVector, val on: Boolean, val tag: String, val onPick: () -> Unit)

/** The views to choose from, drawn in the flight screen's own window so the Stop slot beside it stays tappable. */
@Composable
fun ViewChoices(items: List<ViewChoice>, modifier: Modifier, onClose: () -> Unit) = CockpitText {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.width(344.dp).clip(shape).background(p.surface.copy(alpha = 0.97f)).border(p.controlBorder, p.border, shape).swallowTaps().testTag("view-choices")
        .padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in items.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (v in row) {
                val fg = if (v.on) p.accent else p.text
                Row(Modifier.weight(1f).heightIn(min = Cockpit.HIT).clip(RoundedCornerShape(8.dp)).background(if (v.on) p.selected else Color.Transparent)
                    .clickable { v.onPick(); onClose() }.testTag(v.tag).semantics { role = Role.RadioButton; selected = v.on }
                    .padding(horizontal = 9.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(v.icon, null, Modifier.size(20.dp), tint = fg)
                    Column(Modifier.padding(start = 9.dp).weight(1f)) {
                        Text(v.label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        if (v.note.isNotEmpty()) Text(v.note, color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    if (v.on) Icon(DsIcons.Check, null, Modifier.size(16.dp), tint = fg)
                }
            }
        }
    }
}

/** Laid over the small map or camera picture: its outline, its name, and the tap that swaps it with the big one. */
@Composable
fun ThumbFrame(label: String, tag: String, description: String, onClick: () -> Unit) = CockpitText {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.fillMaxSize().clip(shape).clickable(role = Role.Button, onClick = onClick).testTag(tag).semantics { contentDescription = description }
        .border(1.5.dp, p.text, shape)) {
        Row(Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.88f)).padding(horizontal = 7.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(DsIcons.Switch, null, Modifier.size(15.dp), tint = p.text)
            Text(label, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 6.dp))
        }
    }
}
