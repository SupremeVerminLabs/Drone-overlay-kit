package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Text that may be cut short with "…" when there isn't room (Vermin, Dec 28: cut text must be readable). When it is
 * cut, the "…" shows as a small chip: tapping the chip, or pressing and holding anywhere on the text, shows the whole
 * text in a bubble; a short tap elsewhere still goes to whatever the text sits on (a row, a button), so nothing that was
 * tappable changes. Use it only in fixed-size flight chrome; in panels and sheets let text wrap. Drop-in for Text.
 */
@Composable
fun CutText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    style: TextStyle = LocalTextStyle.current,
) = CutText(AnnotatedString(text), modifier, color, fontSize, fontStyle, fontWeight, fontFamily, letterSpacing, textDecoration,
    textAlign, lineHeight, overflow, softWrap, maxLines, minLines, style)

@Composable
fun CutText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    style: TextStyle = LocalTextStyle.current,
) {
    var cue by remember { mutableStateOf<Rect?>(null) }
    var open by remember { mutableStateOf(false) }
    val hold = LocalViewConfiguration.current.longPressTimeoutMillis
    val accent = LocalPalette.current.accent
    val minHit = with(LocalDensity.current) { 40.dp.toPx() }
    // no wrapping layout, so a weight or test tag in [modifier] still lands on the text itself; the bubble is its own window
    run {
        val c = cue
        Text(text = text, modifier = modifier.then(if (c != null) Modifier
            // the "…" drawn as a small chip, so it reads as "tap for more" (Vermin, Dec 30: no "…" without a way to read it)
            .drawBehind {
                drawRoundRect(accent.copy(alpha = 0.3f), c.topLeft, c.size, CornerRadius(c.height / 3))
                drawRoundRect(accent, c.topLeft, c.size, CornerRadius(c.height / 3), style = Stroke(1.dp.toPx()))
            }
            .semantics {
                cutCue = true
                customActions = listOf(CustomAccessibilityAction("Show full text") { open = true; true })
            }
            .pointerInput(text, c) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // a tap on the "…" chip opens the whole text; the touch area grows to 40 dp only where the text is wide enough
                    // to leave most of it for the button or row underneath, so a short cut label never swallows its button's tap
                    val hitLeft = if (size.width >= minHit * 3) minOf(c.left, c.right - minHit) else c.left
                    if (down.position.x >= hitLeft && down.position.x <= c.right + minHit / 4 && down.position.y >= c.top - c.height / 2) {
                        down.consume()
                        val up = waitForUpOrCancellation()
                        if (up != null) { up.consume(); open = true }
                        return@awaitEachGesture
                    }
                    // a short tap anywhere else is left alone for the row or button underneath; holding opens the whole text
                    val up = withTimeoutOrNull(hold) { waitForUpOrCancellation() }
                    if (up == null) {
                        open = true
                        down.consume()
                        while (true) {
                            val e = awaitPointerEvent()
                            e.changes.forEach { it.consume() }
                            if (e.changes.none { it.pressed }) break
                        }
                    }
                }
            } else Modifier), color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight, fontFamily = fontFamily,
            letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight,
            overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines,
            // only text cut short with "…" counts: a box a pixel too short for its line isn't cut, and must not grow a chip
            onTextLayout = { r: TextLayoutResult -> cue = if ((0 until r.lineCount).any { r.isLineEllipsized(it) }) cueRect(r) else null }, style = style)
        if (open) FullTextBubble(text) { open = false }
    }
}

/** Set on a [CutText] while its text is cut, i.e. while its "…" chip shows. */
val CutCue = SemanticsPropertyKey<Boolean>("CutCue")
private var SemanticsPropertyReceiver.cutCue by CutCue

/** Where the "…" sits: the right end of the last line that shows, about one character wide. */
private fun cueRect(r: TextLayoutResult): Rect {
    var last = r.lineCount - 1
    while (last > 0 && r.getLineTop(last) >= r.size.height) last-- // a box too short hides the lines under it
    val top = r.getLineTop(last)
    val bottom = minOf(r.getLineBottom(last), r.size.height.toFloat())
    val right = minOf(r.getLineRight(last), r.size.width.toFloat())
    return Rect(maxOf(0f, right - (bottom - top)), top, right, bottom)
}

/** The whole of a cut-off text, wrapped, over the screen; a tap anywhere closes it. */
@Composable
private fun FullTextBubble(text: AnnotatedString, onClose: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Popup(alignment = Alignment.TopStart, onDismissRequest = onClose, properties = PopupProperties(focusable = true)) {
        Box(Modifier.widthIn(max = 360.dp).background(p.raised, shape).border(1.5.dp, p.accent, shape).padding(10.dp)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); onClose() } }.testTag("full-text")) {
            Text(text, color = p.text, fontSize = 15.sp, lineHeight = 20.sp)
        }
    }
}
