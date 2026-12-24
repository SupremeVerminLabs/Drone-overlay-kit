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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
        style == BtnStyle.DANGER -> Triple(p.danger, p.text, p.danger)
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
        Text(text, color = fg, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), content = body)
        if (footer != null) Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) { footer() }
    }
}

@Composable
fun DsSwitch(checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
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
            Text(text, color = if (enabled) p.text else p.disabledText, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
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
            Spacer(Modifier.weight(1f))
            // two lines fit in the 50 dp bar, so a long label at a large font size wraps instead of being cut off (U03)
            Text(label, color = if (fill > 0.5f) p.onLight else if (enabled) p.text else p.disabledText, fontSize = 14.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.Bold, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(4f, fill = false))
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(22.dp))
        }
    }
}

@Composable
fun Caption(text: String, modifier: Modifier = Modifier) {
    // one line: on a phone whose camera cutout narrows the window, a wrapped caption pushed the value below the strip
    Text(text.uppercase(), color = LocalPalette.current.secondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = modifier,
        maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

@Composable
fun Gap(h: Dp = 8.dp) = Spacer(Modifier.height(h))

