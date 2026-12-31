package com.dronesurvey.app.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import com.dronesurvey.core.ArLabels
import com.dronesurvey.core.ViewCover

/**
 * Keeps what is drawn over the open camera view (the centre between the flight column, the rail, the top bar and the bottom
 * row) to at most half of it outside a menu ([ViewCover.LIMIT]). Messages, the demo label, the target chip, the Note button
 * and the route and survey cards always show and count; the obstacle card, the gauges and the histogram show only while they
 * fit, most important first. Hidden ones are still measured (not placed), so nothing flickers in and out. Menus and the
 * centre panels replace the open view and don't count.
 */
class ViewCoverState {
    /** The open view in root pixels while the camera picture is the main view; null (nothing gives way) on the map. */
    var area by mutableStateOf<Rect?>(null)
    /** The toast lane, kept free even with no message up, so a short message doesn't make a gauge blink. */
    var lane by mutableStateOf<Rect?>(null)
    internal val always = mutableStateMapOf<Any, Rect>()
    internal val optional = mutableStateMapOf<Any, Pair<Int, Rect>>()

    /** Keys of the optional pieces that give way now. */
    val hidden: Set<Any> by derivedStateOf<Set<Any>> {
        val a = area ?: return@derivedStateOf emptySet()
        val opts = optional.entries.sortedBy { it.value.first }
        val fits = ViewCover.admit(box(a), (always.values + listOfNotNull(lane)).map { box(it) }, opts.map { box(it.value.second) })
        opts.drop(fits).map { it.key }.toSet()
    }

    private fun box(r: Rect) = ArLabels.Box(r.left, r.top, r.right, r.bottom)
}

val LocalViewCover = staticCompositionLocalOf<ViewCoverState?> { null }

/** Tells the guard where the open view is; [area] null while the map is the main view. */
@Composable
fun ViewCoverArea(area: Rect?) {
    val c = LocalViewCover.current ?: return
    val d = LocalDensity.current
    SideEffect {
        if (c.area != area) c.area = area
        val lane = area?.let { with(d) { Rect(it.left, it.top, it.left + Pack07.TOAST_W.toPx(), it.top + Pack07.TOAST_H.toPx()) } }
        if (c.lane != lane) c.lane = lane
    }
}

/** Something over the picture that always shows: it counts against the open view's half. */
fun Modifier.coverAlways(): Modifier = composed {
    val c = LocalViewCover.current ?: return@composed Modifier
    val key = remember { Any() }
    DisposableEffect(c, key) { onDispose { c.always.remove(key) } }
    Modifier.onGloballyPositioned { val r = it.boundsInRoot(); if (c.always[key] != r) c.always[key] = r }
}

/**
 * Something over the picture that gives way when the open view would be more than half covered; lower [priority] shows first.
 * Hidden, [content] is still measured and keeps its room, but isn't placed: not drawn, not tappable, not read by TalkBack.
 */
@Composable
fun CoverOptional(priority: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = LocalViewCover.current
    val key = remember { Any() }
    if (c != null) DisposableEffect(c, key) { onDispose { c.optional.remove(key) } }
    val m = if (c == null) modifier else modifier.onGloballyPositioned {
        val r = it.boundsInRoot(); val e = c.optional[key]
        if (e == null || e.first != priority || e.second != r) c.optional[key] = priority to r
    }
    Layout(content, m) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints) }
        layout(placeables.maxOfOrNull { it.width } ?: 0, placeables.maxOfOrNull { it.height } ?: 0) {
            if (c == null || key !in c.hidden) placeables.forEach { it.place(0, 0) }
        }
    }
}

/** The histogram over the video, after every gauge in line for the open view. */
@Composable
fun CoveredHistogram(bins: IntArray, modifier: Modifier) =
    CoverOptional(30, modifier) { HistogramView(bins, Modifier.fillMaxSize().testTag("histogram")) }
