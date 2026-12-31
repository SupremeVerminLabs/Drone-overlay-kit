package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dronesurvey.core.HoldGate

enum class BtnStyle { NORMAL, DANGER, GOING_HOME, ACCENT, QUIET }

/** A rail button: 48 dp tall, icon then label, per pack 01's flight button (156 x 48). */
@Composable
fun DsButton(
    text: String, icon: ImageVector?, modifier: Modifier = Modifier, style: BtnStyle = BtnStyle.NORMAL, enabled: Boolean = true,
    width: Dp? = 156.dp, onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val (bg, fg, border) = when {
        !enabled -> Triple(p.surface.copy(alpha = 0.85f), p.disabledText, p.border.copy(alpha = 0.5f))
        style == BtnStyle.DANGER -> Triple(p.danger, p.onDanger, p.danger)
        style == BtnStyle.GOING_HOME -> Triple(p.goingHome, p.onLight, p.goingHome)
        style == BtnStyle.ACCENT -> Triple(p.accent, p.onLight, p.accent)
        style == BtnStyle.QUIET -> Triple(p.raised, p.text, p.border)
        else -> Triple(p.surface.copy(alpha = 0.92f), p.text, p.border)
    }
    Row(
        (if (width != null) modifier.width(width) else modifier).height(48.dp).clip(RoundedCornerShape(8.dp)).background(bg)
            .border(1.5.dp, border, RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = fg)
        // two short lines fit in 48 dp, so a long label like "Stop return home" wraps instead of being cut off
        com.dronesurvey.app.ui.CutText(text, color = fg, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A 48 x 48 (or wider) square control with an icon and an optional caption under it: gimbal and camera mode buttons. */
@Composable
fun SquareButton(icon: ImageVector, caption: String?, modifier: Modifier = Modifier, width: Dp = 48.dp, enabled: Boolean = true, description: String? = caption, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier.width(width).height(48.dp).clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.92f))
            .border(1.5.dp, if (enabled) p.border else p.border.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick).semantics { if (description != null) contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        val fg = if (enabled) p.text else p.disabledText
        Icon(icon, null, Modifier.size(if (caption == null) 22.dp else 18.dp), tint = fg)
        if (caption != null) Text(caption, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** A status pill in the top bar: icon plus a value, or a dash when the value is unknown (never a made-up number). */
@Composable
fun StatusPill(icon: ImageVector, text: String, tint: Color, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(
        modifier.height(32.dp).clip(RoundedCornerShape(6.dp)).background(p.raised).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = tint)
        Text(text, color = if (tint == p.secondary) p.text else tint, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * The centre panel (menu, map layers, files, safety, about, hold-to-confirm). Title row with a close button, a scrolling
 * body, and an optional footer that never scrolls (the hold bar lives there, so it can't be pushed off a short screen).
 */
@Composable
fun CenterPanel(
    title: String, onClose: (() -> Unit)?, modifier: Modifier = Modifier, footer: (@Composable () -> Unit)? = null,
    /** A short caption at the right of the title (Astra pack 03: "TEST BUILD", "ESTIMATE / CLEAR"). */
    tag: String? = null, tagColor: Color? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(p.surface.copy(alpha = 0.97f)).border(1.5.dp, p.border, RoundedCornerShape(12.dp))) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
            if (tag != null) Text(tag, color = tagColor ?: p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(start = 8.dp, end = 8.dp))
            if (onClose != null) Box(Modifier.size(44.dp).clickable(onClick = onClose).semantics { contentDescription = "Close" }, contentAlignment = Alignment.Center) {
                Icon(DsIcons.Close, null, Modifier.size(20.dp), tint = p.text)
            }
        }
        Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(p.border.copy(alpha = 0.6f)))
        Box(Modifier.weight(1f, fill = false)) {
            val state = rememberScrollState()
            Column(Modifier.verticalScroll(state).padding(horizontal = 16.dp, vertical = 10.dp), content = body)
            if (state.canScrollForward) MoreBelow()
        }
        if (footer != null) Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { footer() }
    }
}

/**
 * The bottom edge of a scrolling body that has more below: the last row fades into the panel instead of being sliced
 * mid-line, with a small arrow in the middle (not at the side, where it covered the last row's switch). Draws only, so
 * taps go through to the row under it.
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.MoreBelow() {
    val p = LocalPalette.current
    // matchParentSize: sized to the scrolling body, never widening a panel that wraps its content
    Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxWidth().height(30.dp).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(p.surface.copy(alpha = 0f), p.surface))),
            contentAlignment = Alignment.BottomCenter) {
            Icon(DsIcons.Down, "More below", Modifier.size(18.dp), tint = p.accent)
        }
    }
}

@Composable
fun DsSwitch(checked: Boolean, enabled: Boolean = true, onChange: ((Boolean) -> Unit)?) {
    val p = LocalPalette.current
    Switch(checked, onChange, enabled = enabled, colors = SwitchDefaults.colors(
        checkedTrackColor = p.accent, checkedThumbColor = p.base, checkedBorderColor = p.accent,
        uncheckedTrackColor = p.raised, uncheckedThumbColor = p.secondary, uncheckedBorderColor = p.border,
    ))
}

/** A row in a panel: icon, label (and an optional second line), and a switch or a chevron on the right. */
@Composable
fun PanelRow(icon: ImageVector?, text: String, sub: String? = null, modifier: Modifier = Modifier, checked: Boolean? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = if (enabled) p.text else p.disabledText)
        Column(Modifier.weight(1f)) {
            // name and note wrap and the row grows: a panel the pilot opened has room, and "…" would hide what it says
            Text(text, Modifier.testTag("row-label"), color = if (enabled) p.text else p.disabledText, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
            if (sub != null) Text(sub, color = p.secondary, fontSize = 11.sp)
        }
        if (checked != null) DsSwitch(checked, enabled) { onClick() } else Icon(DsIcons.Right, null, Modifier.size(18.dp), tint = p.secondary)
    }
}

/**
 * The hold-to-confirm bar (pack 01: 309 x 50, mint fill over a dark track; pack 02: the hold rules in [HoldGate]).
 * Time comes from the frame clock (monotonic). The hold cancels when the finger comes up early, slides off the bar, the
 * app goes to the background, or [eligibilityKey] changes; [onFire] runs at most once per press.
 */
@Composable
fun HoldBar(label: String, gate: HoldGate, eligibilityKey: Any, modifier: Modifier = Modifier, enabled: Boolean = true, onFire: () -> Unit) {
    val p = LocalPalette.current
    val key by rememberUpdatedState(eligibilityKey)
    val fire by rememberUpdatedState(onFire)
    var pressed by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, gate) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE) { gate.cancel(); pressed = false; progress = 0f } }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); gate.cancel() }
    }
    LaunchedEffect(pressed, gate, enabled) {
        if (!pressed) { progress = gate.progress(0); return@LaunchedEffect }
        var started = false
        while (pressed) {
            val now = withFrameMillis { it }
            if (!started) { gate.press(now, key); started = true }
            if (gate.tick(now, key)) fire()
            progress = gate.progress(now)
            if (gate.phase != HoldGate.Phase.HOLDING) break
        }
    }
    val fill = progress
    Box(
        modifier.height(50.dp).clip(RoundedCornerShape(8.dp)).background(p.holdTrack).border(1.5.dp, p.border, RoundedCornerShape(8.dp))
            .pointerInput(enabled, gate) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pressed = true
                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) { gate.release(); break }
                            val pos = c.position
                            if (pos.x < 0 || pos.y < 0 || pos.x > size.width || pos.y > size.height) { gate.cancel(); break }
                        }
                    } finally {
                        if (gate.phase == HoldGate.Phase.HOLDING) gate.cancel()
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fill).background(p.accent))
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(DsIcons.Hold, null, Modifier.size(22.dp), tint = if (fill > 0.08f) p.onLight else if (enabled) p.text else p.disabledText)
            // two lines fit in the 50 dp bar, so a long label at a large font size wraps instead of being cut off (U03). The
            // label gets all the width beside the icon (centred in it); side spacers that took a share left it room for
            // only one or two words a line at font scale 1.3, so "Hold to confirm landing · 1 s" needed three lines.
            // The time stays with the word before it, so a wrap reads "Hold to confirm / landing · 1 s", never a lone "1 s"
            Text(holdLabelWrap(label), color = if (fill > 0.5f) p.onLight else if (enabled) p.text else p.disabledText, fontSize = 14.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.Bold, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
            Spacer(Modifier.width(16.dp))
        }
    }
}

/** [label] with no line break inside "word · 1 s" (non-breaking spaces round the dot and before the unit). */
internal fun holdLabelWrap(label: String) = label.replace(" · ", "\u00A0·\u00A0").replace(Regex("(\\d) s$"), "$1\u00A0s")

@Composable
fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), color = LocalPalette.current.secondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = modifier)
}

@Composable
fun Gap(h: Dp = 8.dp) = Spacer(Modifier.height(h))


// ---------------------------------------------------------------------------------------------------------------- pack 07

/**
 * One line of text at the largest size from [maxSp] down to [minSp] that fits its width, so a value at a large phone font
 * size shrinks a little instead of being cut off. Sizes are in sp, so they still follow the phone's font scale.
 */
@Composable
fun FitText(
    text: String, color: Color, maxSp: Float, modifier: Modifier = Modifier, minSp: Float = maxSp * 0.7f,
    weight: FontWeight = FontWeight.Bold, align: androidx.compose.ui.text.style.TextAlign? = null,
    /** A test tag for the text itself (a tag in [modifier] goes on the box round it). */
    textTag: String? = null,
    /** Still too long at [minSp]: wrap onto more lines (menus and panels) instead of cutting it with a tappable "…". */
    wrap: Boolean = false,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val base = androidx.compose.material3.LocalTextStyle.current
        val maxPx = constraints.maxWidth
        // the measurer is new when the phone's text size changes, which no longer rebuilds the screen: then fit again
        val sp = remember(text, maxPx, base, maxSp, minSp, weight, measurer) {
            var s = maxSp
            if (maxPx != androidx.compose.ui.unit.Constraints.Infinity) {
                while (s > minSp && measurer.measure(text, base.merge(androidx.compose.ui.text.TextStyle(fontSize = s.sp, fontWeight = weight)), maxLines = 1, softWrap = false).size.width > maxPx) s -= 0.5f
            }
            s.coerceAtLeast(minSp)
        }
        val tag = (if (align != null) Modifier.fillMaxWidth() else Modifier).let { if (textTag != null) it.testTag(textTag) else it }
        if (wrap && maxPx != androidx.compose.ui.unit.Constraints.Infinity && measurer.measure(text, base.merge(androidx.compose.ui.text.TextStyle(fontSize = sp.sp, fontWeight = weight)), maxLines = 1, softWrap = false).size.width > maxPx) {
            Text(text, color = color, fontSize = sp.sp, fontWeight = weight, textAlign = align, modifier = tag)
        } else {
            // still too long at the smallest size: cut with a tappable "…" rather than clipped mid-letter
            CutText(text, color = color, fontSize = sp.sp, fontWeight = weight, maxLines = 1, softWrap = false, textAlign = align,
                overflow = TextOverflow.Ellipsis, modifier = tag)
        }
    }
}

/**
 * A column that shows whole children a page at a time (tokens-07 "bodyOverflow": page at complete rows), instead of scrolling
 * part of a sentence out of sight. Every child is measured at the column's width; children are packed into pages that fit the
 * column's height; only the children of [page] are placed. [onPages] gets the number of pages after each measure. A child
 * taller than a whole page gets a page of its own and is cut at the bottom, so keep children short (one paragraph or row).
 * With no height limit everything is one page.
 */
@Composable
fun PagedColumn(
    page: Int, onPages: (Int) -> Unit, modifier: Modifier = Modifier, gap: Dp = 6.dp, onTooTall: () -> Unit = {},
    /** Asked to show another page: TalkBack's scroll gesture (and a test's scroll) turns pages. */
    onPage: (Int) -> Unit = {}, content: @Composable () -> Unit,
) {
    val pagesCb by rememberUpdatedState(onPages)
    val tallCb by rememberUpdatedState(onTooTall)
    val pageCb by rememberUpdatedState(onPage)
    val count = remember { intArrayOf(1) }
    val scrollable = modifier.clipToBounds().semantics {
        scrollBy { _, y ->
            when {
                y > 0f && page < count[0] - 1 -> { pageCb(page + 1); true }
                y < 0f && page > 0 -> { pageCb(page - 1); true }
                else -> false
            }
        }
    }
    androidx.compose.ui.layout.Layout(content, scrollable) { measurables, constraints ->
        val maxH = constraints.maxHeight
        val bounded = maxH != androidx.compose.ui.unit.Constraints.Infinity
        val child = androidx.compose.ui.unit.Constraints(minWidth = 0, maxWidth = constraints.maxWidth, minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)
        val placeables = measurables.map { it.measure(child) }
        val g = gap.roundToPx()
        val pages = ArrayList<ArrayList<Int>>()
        var cur = ArrayList<Int>(); var h = 0
        placeables.forEachIndexed { i, pl ->
            val add = if (cur.isEmpty()) pl.height else g + pl.height
            if (cur.isNotEmpty() && bounded && h + add > maxH) { pages += cur; cur = arrayListOf(i); h = pl.height } else { cur += i; h += add }
        }
        if (cur.isNotEmpty() || pages.isEmpty()) pages += cur
        count[0] = pages.size
        pagesCb(pages.size)
        if (bounded && placeables.any { it.height > maxH }) tallCb()
        val shown = pages[page.coerceIn(0, pages.size - 1)]
        val contentH = shown.sumOf { placeables[it].height } + g * (shown.size - 1).coerceAtLeast(0)
        val w = if (constraints.maxWidth != androidx.compose.ui.unit.Constraints.Infinity) constraints.maxWidth else (placeables.maxOfOrNull { it.width } ?: 0)
        val height = if (bounded) contentH.coerceIn(constraints.minHeight, maxH) else contentH.coerceAtLeast(constraints.minHeight)
        layout(w, height) {
            var y = 0
            for (i in shown) { placeables[i].placeRelative(0, y); y += placeables[i].height + g }
        }
    }
}


/**
 * The height one page of the [PagedSheet] around this content has: Dp.Unspecified until the sheet is first measured, Dp.Infinity
 * when nothing limits it. For content that sizes itself to the page (the second phone's QR).
 */
val LocalSheetPageHeight = androidx.compose.runtime.compositionLocalOf { Dp.Unspecified }

/**
 * The centre sheet (tokens-07 "sheet": 456 x 242 dp, 456 x 206 with a warning): a fixed title row, an optional fixed [top]
 * part (tabs), a body that pages at whole children ("1 OF 2" in the title row, a tap goes to the next page), and a [footer]
 * that never moves (the hold bar lives there, so a hold always sits with what it does). [side] is an optional fixed column on
 * the left of the body (the menu's categories). [pageKey] starts the body at page 1 again when it changes.
 */
@Composable
fun PagedSheet(
    title: String, onClose: (() -> Unit)?, modifier: Modifier = Modifier, icon: ImageVector? = null,
    tag: String? = null, tagColor: Color? = null, pageKey: Any? = null, gap: Dp = 6.dp, alwaysScroll: Boolean = false,
    top: (@Composable () -> Unit)? = null, side: (@Composable () -> Unit)? = null, footer: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val p = LocalPalette.current
    var page by remember(pageKey) { mutableStateOf(0) }
    var pages by remember(pageKey) { mutableStateOf(1) }
    // a single child taller than a whole page (very large text) can't page: then the body scrolls instead of cutting it off
    var scroll by remember(pageKey) { mutableStateOf(alwaysScroll) }
    var pageH by remember { mutableStateOf(Dp.Unspecified) }
    val body: @Composable () -> Unit = { androidx.compose.runtime.CompositionLocalProvider(LocalSheetPageHeight provides pageH) { content() } }
    val shownPage = if (page >= pages) 0 else page
    val shape = RoundedCornerShape(10.dp)
    androidx.compose.ui.layout.Layout(
        modifier = modifier.clip(shape).background(p.surface.copy(alpha = 0.97f)).border(1.5.dp, p.border, shape),
        content = {
            // ---- title row ----
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) Icon(icon, null, Modifier.padding(end = 10.dp).size(22.dp), tint = p.accent)
                    Text(title, color = p.text, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (tag != null) Text(tag, color = tagColor ?: p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
                    if (pages > 1 && !scroll) Row(Modifier.heightIn(min = 46.dp).clickable { page = (shownPage + 1) % pages }.testTag("sheet-page")
                        .semantics(mergeDescendants = true) { contentDescription = "Page ${shownPage + 1} of $pages, show the next page" }.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("${shownPage + 1} OF $pages", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        Icon(DsIcons.Right, null, Modifier.padding(start = 2.dp).size(16.dp), tint = p.accent)
                    }
                    if (onClose != null) Box(Modifier.size(46.dp).clickable(onClick = onClose).semantics { contentDescription = "Close" }, contentAlignment = Alignment.Center) {
                        Icon(DsIcons.Close, null, Modifier.size(20.dp), tint = p.text)
                    }
                }
                Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(1.dp).background(p.divider))
                if (top != null) Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) { top() }
            }
            // ---- body ----
            Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = if (footer == null) 10.dp else 6.dp)) {
                if (side != null) side()
                if (scroll) Box(Modifier.weight(1f)) {
                    val state = rememberScrollState()
                    Column(Modifier.verticalScroll(state), verticalArrangement = Arrangement.spacedBy(gap)) { body() }
                    // more below: a small hint, since a scrolled body has no page count
                    if (state.canScrollForward) MoreBelow()
                }
                else PagedColumn(shownPage, { n -> if (n != pages) pages = n }, Modifier.weight(1f), gap, onTooTall = { scroll = true }, onPage = { page = it }, content = body)
            }
            // ---- footer ----
            if (footer != null) Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) { footer() }
        },
    ) { ms, c ->
        val loose = c.copy(minWidth = c.maxWidth.takeIf { it != androidx.compose.ui.unit.Constraints.Infinity } ?: 0, minHeight = 0)
        val head = ms[0].measure(loose.copy(maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
        val foot = ms.getOrNull(2)?.measure(loose.copy(maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
        val fixed = head.height + (foot?.height ?: 0)
        val bodyMax = if (c.maxHeight == androidx.compose.ui.unit.Constraints.Infinity) androidx.compose.ui.unit.Constraints.Infinity else (c.maxHeight - fixed).coerceAtLeast(0)
        // the body row's own top and bottom padding (above) come off the page
        val ph = if (bodyMax == androidx.compose.ui.unit.Constraints.Infinity) Dp.Infinity else (bodyMax - (8.dp + if (footer == null) 10.dp else 6.dp).roundToPx()).coerceAtLeast(0).toDp()
        if (pageH != ph) pageH = ph
        val bodyP = ms[1].measure(loose.copy(maxHeight = bodyMax))
        val w = maxOf(head.width, bodyP.width, foot?.width ?: 0)
        val h = (fixed + bodyP.height).coerceIn(c.minHeight, c.maxHeight)
        layout(w, h) {
            head.placeRelative(0, 0)
            bodyP.placeRelative(0, head.height)
            foot?.placeRelative(0, h - foot.height)
        }
    }
}

