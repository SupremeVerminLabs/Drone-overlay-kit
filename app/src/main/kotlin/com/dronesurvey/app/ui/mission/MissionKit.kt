package com.dronesurvey.app.ui.mission

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import com.dronesurvey.app.ui.Body
import com.dronesurvey.app.ui.Turn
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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.data.Appearance
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.Palette
import com.dronesurvey.core.Units
import kotlin.math.abs

/**
 * Pack 07 mission pieces (Astra's tokens-07.json): the stroke icons the mission screens use, its added colours, and the
 * small building blocks every mission sheet is made of (sheet frame with a fixed title and a pinned footer, buttons, mode
 * tiles, whole setting cells, estimate columns, notes). Display only: nothing here talks to the drone.
 */
object MIcons {
    private fun icon(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), stroke = SolidColor(Color.White), strokeLineWidth = 2.1f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()

    val Scan: ImageVector by lazy { icon("scan", "M3 7V3H7M17 3H21V7M21 17V21H17M7 21H3V17M7 17V7H12V17H17V7") }
    val Orbit: ImageVector by lazy { icon("orbit", "M21 12C21 15.5 17 18 12 18S3 15.5 3 12S7 6 12 6C15 6 17 6.5 19 8M19 4V8H15M12 15V21M10 11A2 2 0 1 0 14 11A2 2 0 1 0 10 11") }
    val Patrol: ImageVector by lazy { icon("patrol", "M8 4H17L22 13L14 21L3 17L3 9M4 4H9L7 8M14 12L17 16L21 16") }
    val Waypoint: ImageVector by lazy { icon("waypoint", "M6 19L11 8M14 7L19 14M2 19A2.5 2.5 0 1 0 7 19A2.5 2.5 0 1 0 2 19M9 5A2.5 2.5 0 1 0 14 5A2.5 2.5 0 1 0 9 5M17 16A2.5 2.5 0 1 0 22 16A2.5 2.5 0 1 0 17 16") }
    val Import: ImageVector by lazy { icon("import", "M4 15V21H20V15M12 3V16M7 11L12 16L17 11") }
    val Route: ImageVector by lazy { icon("route", "M3 18A3 3 0 1 0 9 18A3 3 0 1 0 3 18M15 6A3 3 0 1 0 21 6A3 3 0 1 0 15 6M9 18H18A3 3 0 0 0 18 12H6A3 3 0 0 1 6 6H15") }
    val Hand: ImageVector by lazy { icon("hand", "M6 12V6A1.8 1.8 0 1 1 9.6 6V11V4A1.8 1.8 0 1 1 13.2 4V11V5.5A1.8 1.8 0 1 1 16.8 5.5V12V8A1.8 1.8 0 1 1 20.4 8V15Q20 22 14 22H11Q8 22 5 17L2 13Q2 9 6 12Z") }
    val Lock: ImageVector by lazy { icon("lock", "M5 10H19V21H5ZM8 10V7A4 4 0 1 1 16 7V10M12 14V17") }
    val Flag: ImageVector by lazy { icon("flag", "M5 22V3M5 4Q9 1 14 4Q18 6 21 4V14Q18 16 14 14Q9 11 5 14") }
    val Undo: ImageVector by lazy { icon("undo", "M3 11L9 5M3 11L9 17M3 11H14Q21 11 21 19") }
    val Move: ImageVector by lazy { icon("move", "M12 2V22M2 12H22M9 5L12 2L15 5M9 19L12 22L15 19M5 9L2 12L5 15M19 9L22 12L19 15") }
    val Delete: ImageVector by lazy { icon("delete", "M3 6H21M9 3H15M6 6L7 21H17L18 6M10 10V17M14 10V17") }
    val Save: ImageVector by lazy { icon("save", "M3 3H17L21 7V21H3ZM8 3V9H16V3M8 21V14H16V21") }
    val Edit: ImageVector by lazy { icon("edit", "M3 21L4 15L17 2L22 7L9 20ZM14 5L19 10") }
    val Profile: ImageVector by lazy { icon("profile", "M3 3V21H22M6 16L11 8L15 13L21 5") }
    val Play: ImageVector by lazy { icon("play", "M6 3L21 12L6 21Z") }
    val Triangle: ImageVector by lazy { icon("triangle", "M12 2L22 21H2ZM12 9V13M12 17V17.2") }
    val Plus: ImageVector by lazy { icon("plus", "M4 12H20M12 4V20") }
    val Stop: ImageVector by lazy { icon("stop", "M7 2H17L22 7V17L17 22H7L2 17V7ZM9 9H15V15H9Z") }
    val Left: ImageVector by lazy { icon("left", "M15 5L8 12L15 19") }
    val Right: ImageVector by lazy { icon("right", "M9 5L16 12L9 19") }
    val Check: ImageVector by lazy { icon("check", "M3 12L9 18L21 5") }
    val Clock: ImageVector by lazy { icon("clock", "M12 4a9 9 0 1 0 .01 0M12 8v5l4 2") }
    val Qr: ImageVector by lazy { icon("qr", "M3 3H9V9H3ZM15 3H21V9H15ZM3 15H9V21H3ZM14 14H17V17H14ZM20 14V14.2M14 20.5V20.7M17 20H21V17") }
    val Cube: ImageVector by lazy { icon("cube", "M12 2L21 7V17L12 22L3 17V7ZM3 7L12 12L21 7M12 12V22") }
    val Missions: ImageVector by lazy { icon("missions", "M3 6h4m4 0h10M3 12h10m4 0h4M3 18h4m4 0h10M9 4v4M15 10v4M9 16v4") }
    // pack 08 additions (Astra's icons/*.svg, same 24 grid and 2.1 stroke)
    val Library: ImageVector by lazy { icon("library", "M3 3H8V21H3ZM11 4V21M15 5L19 4L22 20L18 21Z") }
    val Torch: ImageVector by lazy { icon("torch", "M5 3H19L15 10V21H9V10ZM6 6H18M12 12V14") }
    val Series: ImageVector by lazy { icon("series", "M8 5V3H21V16H19M3 8H16V21H3ZM7 12H8V13H7ZM12 12V13M7 16V17M11 17H13") }
    val Split: ImageVector by lazy { icon("split", "M12 21V15L5 8V3M5 3L2 6M5 3L8 6M12 15L19 8V3M16 6L19 3L22 6") }
    val Poi: ImageVector by lazy { icon("poi", "M12 22Q4 13 4 10A8 8 0 1 1 20 10Q20 13 12 22ZM9 10A3 3 0 1 0 15 10A3 3 0 1 0 9 10") }
    val Zone: ImageVector by lazy { icon("zone", "M12 2L22 9L18 21H6L2 9ZM5 16L16 5M10 20L20 10") }
    val Resume: ImageVector by lazy { icon("resume", "M4 7Q7 2 12 2A10 10 0 1 1 2 13M3 3V8H8M10 8L16 12L10 16Z") }
    val Search: ImageVector by lazy { icon("search", "M3 10A7 7 0 1 0 17 10A7 7 0 1 0 3 10M15 15L22 22") }
    val File: ImageVector by lazy { icon("file", "M5 2H14L20 8V22H5ZM14 2V8H20M9 13H16M9 17H14") }
    val Export: ImageVector by lazy { icon("export", "M4 15V21H20V15M12 16V3M7 8L12 3L17 8") }
    val Info: ImageVector by lazy { icon("info", "M12 2A10 10 0 1 1 11.99 2M12 11V17M12 7V7.2") }
    val Phone: ImageVector by lazy { icon("phone", "M7 2H17Q19 2 19 4V20Q19 22 17 22H7Q5 22 5 20V4Q5 2 7 2M10 5H14M11 19H13") }
    val Sound: ImageVector by lazy { icon("sound", "M3 9H7L12 4V20L7 15H3ZM16 8Q20 12 16 16M19 5Q26 12 19 19") }
}

/** The mission screens' extra colours, from the appearance in use. */
object MColors {
    /** Read while drawing (a leg's profile, the builder's thumbnail), so it is the same in every appearance. */
    val preview = Palette.Outdoor.preview
    val stop: Color @Composable get() = LocalPalette.current.stop
    val selected: Color @Composable get() = LocalPalette.current.selected
    /** Behind a caution: a little of the caution colour over the panel. */
    val overrideTrack: Color @Composable get() = LocalPalette.current.let { it.caution.copy(alpha = 0.2f).compositeOver(it.surface) }
    val divider: Color @Composable get() = LocalPalette.current.divider
    val soft: Color @Composable get() = LocalPalette.current.soft
    /** A battery part's colour; they repeat after three. */
    @Composable
    fun part(index: Int): Color {
        val p = LocalPalette.current
        return when (Math.floorMod(index, 3)) {
            0 -> p.accent
            1 -> p.preview
            // Amber's text is too near its accent
            else -> if (p.appearance == Appearance.AMBER) p.demo else p.text
        }
    }
}

/** Feet with a sign: "+28 ft", "−24 ft", "0 ft". */
fun signedFt(m: Double): String = when {
    abs(m) < 0.15 -> "0 ft"
    m > 0 -> "+" + Units.ft(m)
    else -> "−" + Units.ft(-m)
}

/**
 * A pack 07 centre sheet: a 48 dp title row (icon, title, short tag, close), a body that flows into columns and pages
 * instead of scrolling (CenterPanel's body), and a footer pinned under it, so the title and the actions never move.
 */
@Composable
fun MSheet(
    title: String, onClose: (() -> Unit)?, modifier: Modifier = Modifier, icon: ImageVector? = null, iconTint: Color? = null,
    tag: String? = null, tagColor: Color? = null, onTag: (() -> Unit)? = null, footer: (@Composable () -> Unit)? = null,
    pageKey: Any? = null, body: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    val pg = com.dronesurvey.app.ui.rememberPanelPages(pageKey)
    // the same frame as the flight shell's PagedSheet (title row, divider, pinned footer)
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(p.surface.copy(alpha = 0.97f)).border(1.5.dp, p.border, RoundedCornerShape(10.dp))) {
        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(22.dp), tint = iconTint ?: p.accent); Spacer(Modifier.width(10.dp)) }
            com.dronesurvey.app.ui.CutText(title, color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (tag != null) Text(tag, color = tagColor ?: p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.padding(horizontal = 8.dp).let { if (onTag != null) it.clickable(onClick = onTag).padding(vertical = 12.dp) else it })
            pg.Turn()
            if (onClose != null) Box(Modifier.size(48.dp).clickable(onClick = onClose).semantics { contentDescription = "Close" }, contentAlignment = Alignment.Center) {
                Icon(DsIcons.Close, null, Modifier.size(20.dp), tint = p.text)
            }
        }
        Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(1.dp).background(p.divider))
        pg.Body(Modifier.weight(1f, fill = false).padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp), body)
        if (footer != null) Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) { footer() }
    }
}

enum class MKind { PRIMARY, SECONDARY, OUTLINE, STOP, WARN }

/** A 48 dp button: filled teal (primary), raised (secondary), teal outline, red Stop, or amber outline. */
@Composable
fun MButton(label: String, modifier: Modifier = Modifier, kind: MKind = MKind.SECONDARY, icon: ImageVector? = null, enabled: Boolean = true,
            sub: String? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    val bg = when { !enabled -> p.surface; kind == MKind.PRIMARY -> p.accent; kind == MKind.STOP -> MColors.stop; kind == MKind.OUTLINE -> MColors.selected
        kind == MKind.WARN -> MColors.overrideTrack; else -> p.raised }
    val fg = when { !enabled -> p.disabledText; kind == MKind.PRIMARY -> p.onLight; kind == MKind.STOP -> Color.White; kind == MKind.WARN -> p.caution; else -> p.text }
    val edge = when { !enabled -> p.border; kind == MKind.OUTLINE -> p.accent; kind == MKind.WARN -> p.caution; kind == MKind.SECONDARY -> p.border; else -> bg }
    Row(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, edge, RoundedCornerShape(8.dp))
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp), tint = fg); Spacer(Modifier.width(8.dp)) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            com.dronesurvey.app.ui.CutText(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            if (sub != null) Text(sub, color = fg.copy(alpha = 0.85f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** A square 48 dp icon button (previous, next, close in the route bar). */
@Composable
fun MIconButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.size(48.dp).clip(RoundedCornerShape(7.dp)).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (enabled) p.text else p.disabledText)
    }
}

/** A mode or source tile: icon, title and a short line, the whole tile one target (pack 07 modeTile 212 x 82). */
@Composable
fun MTile(icon: ImageVector, title: String, sub: String, modifier: Modifier = Modifier, accent: Boolean = false, chevron: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(8.dp)).background(if (accent) MColors.selected else p.raised.copy(alpha = 0.7f))
        .border(if (accent) 1.5.dp else 1.dp, if (accent) p.accent else p.border, RoundedCornerShape(8.dp)).clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(26.dp), tint = p.accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            com.dronesurvey.app.ui.CutText(title, color = if (accent) p.accent else p.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            com.dronesurvey.app.ui.CutText(sub, color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        if (chevron) Icon(MIcons.Right, null, Modifier.size(20.dp), tint = p.text)
    }
}

/** A whole setting cell (pack 07 settingCell 138 x 55): label over value, tapped as one target to edit. */
@Composable
fun MCell(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color? = null, chevron: Boolean = false, onClick: (() -> Unit)?) {
    val p = LocalPalette.current
    Row(modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.7f)).border(1.dp, p.border, RoundedCornerShape(8.dp))
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            com.dronesurvey.app.ui.CutText(label, color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            com.dronesurvey.app.ui.CutText(value, color = valueColor ?: p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        // the chevron only where the cell is wide enough to keep the words whole
        if (onClick != null && chevron) Icon(DsIcons.Down, null, Modifier.size(16.dp), tint = p.secondary)
    }
}

/** One estimate column: a small caps label over its value ("Unknown" where the file lacks it). */
@Composable
fun MStatCol(label: String, value: String, modifier: Modifier = Modifier, tag: String? = null) {
    val p = LocalPalette.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label.uppercase(), color = p.secondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        com.dronesurvey.app.ui.CutText(value, color = if (value == "Unknown") p.disabledText else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = if (tag != null) Modifier.testTag(tag) else Modifier)
    }
}

enum class MTone { INFO, CAUTION, DANGER, OK }

/** A boxed note: icon, a bold line and an optional second line. Caution and danger notes have an amber or red edge. */
@Composable
fun MNote(title: String, body: String? = null, modifier: Modifier = Modifier, tone: MTone = MTone.INFO, icon: ImageVector? = null,
          trailing: (@Composable () -> Unit)? = null) {
    val p = LocalPalette.current
    val edge = when (tone) { MTone.CAUTION -> p.caution; MTone.DANGER -> p.danger; MTone.OK -> p.accent; MTone.INFO -> p.border }
    val bg = when (tone) { MTone.CAUTION -> MColors.overrideTrack.copy(alpha = 0.55f); MTone.DANGER -> p.danger.copy(alpha = 0.35f); else -> p.raised.copy(alpha = 0.55f) }
    val head = when (tone) { MTone.CAUTION -> p.caution; MTone.OK -> p.accent; else -> p.text }
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, edge, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val ic = icon ?: when (tone) { MTone.CAUTION, MTone.DANGER -> MIcons.Triangle; MTone.OK -> MIcons.Check; MTone.INFO -> MIcons.Profile }
        Icon(ic, null, Modifier.size(20.dp), tint = head)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = head, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            if (body != null) Text(body, color = p.text.copy(alpha = 0.9f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        if (trailing != null) trailing()
    }
}

/** Two equal-width, equal-height children with an 8 dp gap (one label wrapping at large font no longer leaves its neighbour short). */
@Composable
fun MPair(modifier: Modifier = Modifier, a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        a(Modifier.weight(1f).fillMaxHeight()); b(Modifier.weight(1f).fillMaxHeight())
    }
}
