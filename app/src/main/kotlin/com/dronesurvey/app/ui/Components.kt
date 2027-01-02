package com.dronesurvey.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.onFocusedBoundsChanged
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dronesurvey.core.HoldCancel
import com.dronesurvey.core.HoldEvent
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
 * The centre panel (menu, map layers, files, safety, about, hold-to-confirm). Title row with a close button, a body that
 * never scrolls (it flows into side-by-side columns, then pages: [PagedColumn]), and an optional footer that never moves
 * (the hold bar lives there, so it can't be pushed off a short screen). [pageKey] (a tab) starts the body at page 1 again.
 * A body child taller than a whole column (very large text) can't be shown whole: then, and only then, the body scrolls.
 */
@Composable
fun CenterPanel(
    title: String, onClose: (() -> Unit)?, modifier: Modifier = Modifier, footer: (@Composable () -> Unit)? = null,
    /** A short caption at the right of the title (Astra pack 03: "TEST BUILD", "ESTIMATE / CLEAR"). */
    tag: String? = null, tagColor: Color? = null, pageKey: Any? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    val pg = rememberPanelPages(pageKey)
    Column(modifier.aboveKeyboard(pg).clip(RoundedCornerShape(12.dp)).background(p.surface.copy(alpha = 0.97f)).border(1.5.dp, p.border, RoundedCornerShape(12.dp))) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = p.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
            if (tag != null) Text(tag, color = tagColor ?: p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(start = 8.dp, end = 8.dp))
            pg.Turn()
            if (onClose != null) Box(Modifier.size(44.dp).clickable(onClick = onClose).semantics { contentDescription = "Close" }, contentAlignment = Alignment.Center) {
                Icon(DsIcons.Close, null, Modifier.size(20.dp), tint = p.text)
            }
        }
        Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(p.border.copy(alpha = 0.6f)))
        pg.Body(Modifier.weight(1f, fill = false).padding(horizontal = 16.dp, vertical = 10.dp), body)
        if (footer != null) Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { footer() }
    }
}

/**
 * While [on] (a one-tap stop is showing: STOP, Stop leg, Stop return home or Stop landing), puts the keyboard away whenever it
 * comes up, whatever panel the field is in: the stops sit lower than the keyboard's top edge. What was typed stays in its
 * field. [onClosed] is told each time.
 */
@Composable
fun NoKeyboardWhile(on: Boolean, onClosed: () -> Unit = {}) {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val closed by rememberUpdatedState(onClosed)
    LaunchedEffect(on) {
        var told = false
        while (on) {
            val up = ime.getBottom(density) > 0
            if (up) { focus.clearFocus(); if (!told) closed() }
            told = up
            kotlinx.coroutines.delay(100)
        }
    }
}

/** Page state of a panel body that pages instead of scrolling ([CenterPanel], the mission sheets, Going offline). */
class PanelPages {
    var page by mutableStateOf(0)
    var pages by mutableStateOf(1)
    /** A child taller than a whole column: the body scrolls (the screen-fit tests report it). */
    var scroll by mutableStateOf(false)
    val shown get() = if (page >= pages) 0 else page
    internal var body: LayoutCoordinates? = null
    internal var scroller: androidx.compose.foundation.ScrollState? = null

    /**
     * Turns or scrolls the body to where [field] is: what is typed or added can make the body longer, which moves the field to
     * the next page, or turns paging into scrolling (a ninth tag makes a third row of chips, taller than the column).
     */
    internal fun showField(field: LayoutCoordinates) {
        val b = body?.takeIf { it.isAttached && it.size.height > 0 } ?: return
        val f = b.localBoundingBoxOf(field, clipBounds = false)
        if (scroll) {
            val by = if (f.bottom > b.size.height) f.bottom - b.size.height else if (f.top < 0) f.top else 0f
            if (by != 0f) scroller?.dispatchRawDelta(by)
        } else if (pages > 1) {
            val off = kotlin.math.floor(f.center.y / b.size.height).toInt()
            if (off != 0) page = (shown + off).coerceIn(0, pages - 1)
        }
    }
}

/** Where a panel, and the field being typed in, are; for [aboveKeyboard]. */
private class KeyboardSlide {
    var top by mutableFloatStateOf(0f)
    var rootHeight by mutableFloatStateOf(0f)
    /** The focused field inside the panel, in the panel's own pixels; null when nothing has focus. */
    var field by mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
    var panel: LayoutCoordinates? = null
    var height = 0
}

/**
 * Keeps the field being typed in, and the button beside it, above the phone's keyboard. In landscape the keyboard leaves
 * about 70 dp of a panel's place (CI emulator: 235 of 360 dp is keyboard), less than a title and one field, so the panel
 * isn't squeezed: it keeps its height and layout, and slides up inside its own place, never over what is above it. Only the
 * drawing moves, so the field keeps its focus and text when the keyboard comes or goes or a warning takes some of the room.
 */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.aboveKeyboard(pg: PanelPages): Modifier = composed {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val at = remember { KeyboardSlide() }
    Modifier.onGloballyPositioned { at.top = it.positionInRoot().y; at.rootHeight = it.findRootCoordinates().size.height.toFloat() }
        .clipToBounds()
        .layout { m, c ->
            val keyboard = ime.getBottom(this)
            val field = at.field.takeIf { keyboard > 0 }
            // the height from before the keyboard: a warning that comes up now must not move the field to another page
            if (field == null) at.height = c.maxHeight
            val placeable = m.measure(if (field == null) c else c.copy(minHeight = 0, maxHeight = maxOf(c.maxHeight, at.height)))
            val room = (at.rootHeight - keyboard - at.top).coerceAtLeast(0f)
            // 8 dp above for the field's label, 4 below; with less room than that, its last line of text
            val up = if (field == null) 0f else if (field.height + 12.dp.toPx() <= room) field.bottom + 4.dp.toPx() - room else field.bottom - 12.dp.toPx() - room
            // never further than the panel's own end: it must not leave its place empty
            val most = (placeable.height - room).coerceAtLeast(0f)
            layout(placeable.width, placeable.height.coerceAtMost(c.maxHeight)) { placeable.place(0, -kotlin.math.ceil(up.coerceIn(0f, most)).toInt()) }
        }
        .onGloballyPositioned { at.panel = it }
        .onFocusedBoundsChanged { f ->
            val panel = at.panel
            at.field = if (f == null || !f.isAttached || panel == null || !panel.isAttached) null else panel.localBoundingBoxOf(f, clipBounds = false)
            if (at.field != null && f != null && ime.getBottom(density) > 0) pg.showField(f)
        }
}

private val drafts = HashMap<String, androidx.compose.runtime.MutableState<String>>()

/** Text typed but not saved yet, kept while the app runs: the drone's low-battery countdown closes any open panel. Main thread. */
fun draft(key: String): androidx.compose.runtime.MutableState<String> = drafts.getOrPut(key) { mutableStateOf("") }

/** [key] (a tab) starts the body at page 1 again. */
@Composable
fun rememberPanelPages(key: Any? = null) = remember(key) { PanelPages() }

/** The page control for the title row; shows only when the body has more than one page. */
@Composable
fun PanelPages.Turn() { if (pages > 1 && !scroll) PageTurn(shown, pages) { page = (shown + 1) % pages } }

/** The body: whole children in columns and pages ([PagedColumn]); scrolls only if one child can't fit a column. */
@Composable
fun PanelPages.Body(modifier: Modifier, body: @Composable ColumnScope.() -> Unit) {
    Box(modifier.onGloballyPositioned { this.body = it }) {
        // the same composition whether it pages or scrolls, so what the body remembers (an open section, typed text) stays
        val state = rememberScrollState()
        scroller = state
        PagedColumn(shown, { n -> if (n != pages) pages = n }, if (scroll) Modifier.verticalScroll(state) else Modifier, gap = 0.dp,
            onTooTall = { scroll = true }, onPage = { page = it }, paging = !scroll) { FlowColumnScope.body() }
        if (scroll && state.canScrollForward) MoreBelow()
    }
}

/** The "1 OF 3 >" control in a panel's title row: a tap shows the next page (tests and the screen walk find it by its tag). */
@Composable
internal fun PageTurn(shown: Int, pages: Int, onNext: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.heightIn(min = 44.dp).clickable(onClick = onNext).testTag("sheet-page")
        .semantics(mergeDescendants = true) { contentDescription = "Page ${shown + 1} of $pages, show the next page" }.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("${shown + 1} OF $pages", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        Icon(DsIcons.Right, null, Modifier.padding(start = 2.dp).size(16.dp), tint = p.accent)
    }
}

/** Panel bodies are written as Column content; in a [PagedColumn] a Column child's weight and alignment have no meaning. */
private object FlowColumnScope : ColumnScope {
    override fun Modifier.weight(weight: Float, fill: Boolean): Modifier = this
    override fun Modifier.align(alignment: Alignment.Horizontal): Modifier = this
    override fun Modifier.alignBy(alignmentLine: androidx.compose.ui.layout.VerticalAlignmentLine): Modifier = this
    override fun Modifier.alignBy(alignmentLineBlock: (androidx.compose.ui.layout.Measured) -> Int): Modifier = this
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
 * [onHold], when given, hears each hold start, fire and cancel with its reason (the Start mission timeline). Only the finger that
 * started the hold counts: a second finger on the bar changes nothing, and lifting the first ends the hold.
 */
@Composable
fun HoldBar(label: String, gate: HoldGate, eligibilityKey: Any, modifier: Modifier = Modifier, enabled: Boolean = true,
            onHold: ((HoldEvent) -> Unit)? = null, onFire: () -> Unit) {
    val p = LocalPalette.current
    val key by rememberUpdatedState(eligibilityKey)
    val fire by rememberUpdatedState(onFire)
    val heard by rememberUpdatedState(onHold)
    val isEnabled by rememberUpdatedState(enabled)
    var pressed by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    // ends a hold under way, once, and says why
    fun cancelHold(why: HoldCancel) { if (gate.phase == HoldGate.Phase.HOLDING) { gate.cancel(); heard?.invoke(HoldEvent.Cancelled(why)) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, gate) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE) { cancelHold(HoldCancel.APP_PAUSED); pressed = false; progress = 0f } }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); cancelHold(HoldCancel.CLOSED) }
    }
    LaunchedEffect(pressed, gate, enabled) {
        if (!pressed) { progress = gate.progress(0); return@LaunchedEffect }
        var started = false
        while (pressed) {
            val now = withFrameMillis { it }
            // the finger may have come up, or Start turned off, while this waited for the frame: never start a hold then
            if (!pressed || !isEnabled) break
            if (!started) { gate.press(now, key); started = true; if (gate.phase == HoldGate.Phase.HOLDING) heard?.invoke(HoldEvent.Started) }
            val was = gate.phase
            if (gate.tick(now, key)) { heard?.invoke(HoldEvent.Completed); fire() }
            else if (was == HoldGate.Phase.HOLDING && gate.phase == HoldGate.Phase.IDLE) heard?.invoke(HoldEvent.Cancelled(HoldCancel.NOT_ALLOWED))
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
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: run { cancelHold(HoldCancel.TOUCH_LOST); null } ?: break
                            if (!c.pressed) { cancelHold(HoldCancel.RELEASED_EARLY); gate.release(); break }
                            val pos = c.position
                            if (pos.x < 0 || pos.y < 0 || pos.x > size.width || pos.y > size.height) { cancelHold(HoldCancel.SLID_OFF); break }
                        }
                    } finally {
                        // cancelled from outside (Start turned off, the card closed): a hold under way ends here
                        cancelHold(if (isEnabled) HoldCancel.CLOSED else HoldCancel.NOT_ALLOWED)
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
    Text(text.uppercase(), color = LocalPalette.current.secondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = modifier.keepWithNext())
}

@Composable
fun Gap(h: Dp = 8.dp) = Spacer(Modifier.height(h).flowGap())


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
 * How a child of a [PagedColumn] is laid out: [top] children span every column and stay at the top of every page (a panel's
 * tabs), [gap] children are spacers dropped at the top or bottom of a column, [keep] children (section names) move to the
 * next column rather than sit alone at the bottom of one.
 */
class FlowSlot(var top: Boolean = false, var gap: Boolean = false, var keep: Boolean = false)

private fun Modifier.flowSlot(set: FlowSlot.() -> Unit): Modifier = this.then(object : androidx.compose.ui.layout.ParentDataModifier {
    // a Row's or Column's own data (weight) wins: this child then lays out as a plain one
    override fun androidx.compose.ui.unit.Density.modifyParentData(parentData: Any?): Any? =
        if (parentData == null || parentData is FlowSlot) ((parentData as? FlowSlot) ?: FlowSlot()).apply(set) else parentData
})

/** This child spans every column and stays at the top of every page of its panel (tabs). */
fun Modifier.panelTop(): Modifier = flowSlot { top = true }
/** A spacer: dropped where it would start or end a column. */
fun Modifier.flowGap(): Modifier = flowSlot { gap = true }
/** A section name: never left alone at the bottom of a column. */
fun Modifier.keepWithNext(): Modifier = flowSlot { keep = true }

/**
 * A panel body that shows whole children without scrolling (Vermin, Jan 1: "no reason I should have to scroll up and down
 * just to see a single module"). If everything fits in one column it is a plain column. Otherwise the children flow into
 * side-by-side columns (newspaper order: down the first, then the next), the fewest columns of at least [minColumn] that
 * hold everything; only if even the most columns can't, it pages at whole children ([page], "1 OF 2" in the title row).
 * Every child is measured once, at the width it is shown at. [onPages] gets the number of pages after each measure; a
 * child taller than a whole column can't be shown whole, so [onTooTall] is called and the owner falls back to scrolling.
 * Other pages are placed above or below, outside the clip, so a test's or TalkBack's scroll-to turns to the right page.
 */
@Composable
fun PagedColumn(
    page: Int, onPages: (Int) -> Unit, modifier: Modifier = Modifier, gap: Dp = 6.dp, onTooTall: () -> Unit = {},
    /** Asked to show another page: TalkBack's scroll gesture (and a test's scroll) turns pages. */
    onPage: (Int) -> Unit = {}, minColumn: Dp = 250.dp, maxColumns: Int = 3,
    /** false: the owner scrolls it (a child too tall for a whole column), so it is a plain column with no pages. */
    paging: Boolean = true, content: @Composable () -> Unit,
) {
    val pagesCb by rememberUpdatedState(onPages)
    val tallCb by rememberUpdatedState(onTooTall)
    val pageCb by rememberUpdatedState(onPage)
    // pages, page height and child count from the last measure, read by the semantics below
    val last = remember { intArrayOf(1, 0, -1) }
    // fewest columns allowed: lowered when a child came out taller than a column at that width (its height couldn't be
    // known before measuring), so the next pass lays it out wider; back to the most when the children change
    var colCap by remember { androidx.compose.runtime.mutableIntStateOf(maxColumns) }
    val paged = if (!paging) modifier else modifier.clipToBounds().testTag("panel-pages").semantics {
        verticalScrollAxisRange = androidx.compose.ui.semantics.ScrollAxisRange(
            value = { (page * last[1]).toFloat() }, maxValue = { ((last[0] - 1).coerceAtLeast(0) * last[1]).toFloat() })
        scrollBy { _, y ->
            val h = last[1].coerceAtLeast(1)
            val steps = if (y > 0f) kotlin.math.ceil(y / h).toInt().coerceAtLeast(1) else if (y < 0f) kotlin.math.floor(y / h).toInt() else 0
            val to = (page + steps).coerceIn(0, last[0] - 1)
            if (to != page) { pageCb(to); true } else false
        }
    }
    // The page height, set by the outer layout just before it measures the inner one. The inner layout stacks the pages
    // (each [page height] tall) inside its own bounds, and the outer one shows one page of it, like a scroll view moved a
    // whole page at a time: everything stays inside its parent, so tests and TalkBack find the rows of every page.
    // State, not a plain array: when only the height changes (a strip or warning comes or goes) the inner layout's own
    // constraints are the same, so it would keep the old page height and the pages would show cut through.
    val hold = remember { androidx.compose.runtime.mutableIntStateOf(androidx.compose.ui.unit.Constraints.Infinity) }
    val inner: @Composable () -> Unit = { androidx.compose.ui.layout.Layout(content) { ms, c ->
        val inf = androidx.compose.ui.unit.Constraints.Infinity
        val g = gap.roundToPx()
        val slots = ms.map { it.parentData as? FlowSlot }
        val isTop = { i: Int -> slots[i]?.top == true }
        val isGap = { i: Int -> slots[i]?.gap == true }
        val isKeep = { i: Int -> slots[i]?.keep == true }
        val maxW = c.maxWidth
        val maxH = hold.intValue
        if (maxH == inf || maxW == inf) {
            // nothing limits the height: a plain column
            val pl = ms.map { it.measure(androidx.compose.ui.unit.Constraints(maxWidth = maxW)) }
            last[0] = 1; pagesCb(1)
            val h = pl.sumOf { it.height } + g * (pl.size - 1).coerceAtLeast(0)
            val w = pl.maxOfOrNull { it.width } ?: 0
            return@Layout layout(w.coerceAtLeast(c.minWidth), h.coerceAtLeast(c.minHeight)) { var y = 0; for (p in pl) { p.placeRelative(0, y); y += p.height + g } }
        }
        val colGap = 10.dp.roundToPx()
        // room under the tabs: a body's own spacer after them would be dropped at the top of the column
        val topGap = maxOf(g, 8.dp.roundToPx())
        if (ms.size != last[2]) { last[2] = ms.size; if (colCap != maxColumns) colCap = maxColumns }
        val mostCols = ((maxW + colGap) / (minColumn.roundToPx() + colGap)).coerceIn(1, colCap.coerceIn(1, maxColumns))
        val colW = { n: Int -> (maxW - colGap * (n - 1)) / n }
        val topIdx = ms.indices.filter(isTop)
        val flowIdx = ms.indices.filterNot(isTop)

        // pack [flowIdx] into columns of height [colH], [cols] to a page, by the heights [h]; returns pages of columns
        fun pack(h: (Int) -> Int, colH: Int, cols: Int): List<List<List<Int>>> {
            val pages = ArrayList<List<List<Int>>>(); var page = ArrayList<List<Int>>(); var col = ArrayList<Int>(); var used = 0
            fun nextCol() { page += col; col = ArrayList(); used = 0; if (page.size == cols) { pages += page; page = ArrayList() } }
            for ((k, i) in flowIdx.withIndex()) {
                if (isGap(i)) { if (col.isNotEmpty() && used + g + h(i) <= colH) { col += i; used += g + h(i) }; continue }
                val add = (if (col.isEmpty()) 0 else g) + h(i)
                // a section name takes the next real child with it
                val next = flowIdx.drop(k + 1).firstOrNull { !isGap(it) }
                val need = add + if (isKeep(i) && next != null) g + h(next) else 0
                if (col.isNotEmpty() && used + need > colH) nextCol()
                col += i; used += (if (col.size == 1) 0 else g) + h(i)
            }
            if (col.isNotEmpty()) page += col
            if (page.isNotEmpty() || pages.isEmpty()) pages += page
            // a trailing spacer at a column's end shows nothing
            return pages.map { p -> p.map { cl -> cl.dropLastWhile(isGap) } }
        }
        // a child that can't say its height without being measured (it measures itself, like a lazy list) counts as one row
        val row = 48.dp.roundToPx()
        fun intrinsic(i: Int, w: Int): Int = runCatching { ms[i].minIntrinsicHeight(w) }.getOrNull() ?: row

        val top = topIdx.associateWith { ms[it].measure(androidx.compose.ui.unit.Constraints(maxWidth = maxW)) }
        val topH = top.values.sumOf { it.height } + topGap * top.size
        // the fewest columns that show everything on one page, judged by intrinsic heights (no child is measured twice)
        var cols = mostCols
        for (n in 1..mostCols) {
            val w = colW(n)
            val hs = flowIdx.associateWith { intrinsic(it, w) }
            val colH = maxH - topH
            if (hs.values.any { it > colH }) continue
            if (pack({ hs.getValue(it) }, colH, n).size == 1) { cols = n; break }
        }
        val w = colW(cols)
        val flow = flowIdx.associateWith { ms[it].measure(androidx.compose.ui.unit.Constraints(maxWidth = w)) }
        val colH = (maxH - topH).coerceAtLeast(0)
        if (flow.values.any { it.height > colH }) { if (cols > 1) colCap = cols - 1 else tallCb() }
        val pages = pack({ flow.getValue(it).height }, colH, cols)
        last[0] = pages.size; last[1] = maxH
        pagesCb(pages.size)
        val shown = page.coerceIn(0, pages.size - 1)
        fun colHeight(cl: List<Int>) = cl.sumOf { flow.getValue(it).height } + g * (cl.size - 1).coerceAtLeast(0)
        val usedH = topH + (pages[0].maxOfOrNull { colHeight(it) } ?: 0)
        // every page a whole page height tall, stacked; one page wraps its content, like a Column
        val height = if (pages.size > 1) maxH * pages.size else usedH.coerceAtMost(maxH)
        // one column wraps its widest child, like a Column; side-by-side columns take the whole width
        val width = (if (cols == 1) (listOf(0) + top.values.map { it.width } + flow.values.map { it.width }).max() else maxW).coerceIn(c.minWidth, maxW)
        layout(width, height) {
            // the tabs sit at the top of the page shown
            var y = shown * maxH
            for (p in top.values) { p.placeRelative(0, y); y += p.height + topGap }
            pages.forEachIndexed { pi, pg ->
                pg.forEachIndexed { ci, cl ->
                    var yy = pi * maxH + topH
                    for (i in cl) { val p = flow.getValue(i); p.placeRelative(ci * (w + colGap), yy); yy += p.height + g }
                }
            }
        }
    } }
    androidx.compose.ui.layout.Layout(inner, paged) { m, c ->
        val inf = androidx.compose.ui.unit.Constraints.Infinity
        hold.intValue = c.maxHeight
        val p = m[0].measure(androidx.compose.ui.unit.Constraints(minWidth = c.minWidth, maxWidth = c.maxWidth))
        val pages = last[0].coerceAtLeast(1)
        val shown = page.coerceIn(0, pages - 1)
        val h = if (c.maxHeight == inf) p.height else if (pages > 1) c.maxHeight else p.height.coerceAtMost(c.maxHeight)
        layout(p.width, h.coerceAtLeast(c.minHeight)) { p.placeRelative(0, if (pages > 1) -shown * c.maxHeight else 0) }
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
                    if (pages > 1 && !scroll) PageTurn(shownPage, pages) { page = (shownPage + 1) % pages }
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
                // one composition whether it pages or scrolls, so the body keeps what it remembers
                Box(Modifier.weight(1f)) {
                    val state = rememberScrollState()
                    PagedColumn(shownPage, { n -> if (n != pages) pages = n }, if (scroll) Modifier.verticalScroll(state) else Modifier, gap,
                        onTooTall = { scroll = true }, onPage = { page = it }, paging = !scroll, content = body)
                    // more below: a small hint, since a scrolled body has no page count
                    if (scroll && state.canScrollForward) MoreBelow()
                }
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

