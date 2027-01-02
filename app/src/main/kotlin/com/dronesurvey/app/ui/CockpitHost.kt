package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.dronesurvey.app.fork.AutoSticksView
import com.dronesurvey.app.fork.QuickView
import com.dronesurvey.core.Authority
import com.dronesurvey.core.Motion
import com.dronesurvey.core.StopKind

/*
 * Where the cockpit's pieces go and what its one Stop slot says (docs/COCKPIT.md). Places and words only: every tap is handed
 * to the flight screen, which calls the same handlers as before.
 */

/** Side clearance inside the phone's own cutout padding, left and right; [cutLeft] and [cutRight] are that padding. */
class CockpitEdges(val left: Dp, val right: Dp, val cutLeft: Dp, val cutRight: Dp)

/**
 * The larger of the phone's cutout and the design's own edge on each side; the design's wide edge goes to the cutout's side, so
 * both landscape rotations look the same. [screenW] is the whole window. What is returned is on top of the cutout padding.
 */
@Composable
fun cockpitEdges(screenW: Dp): CockpitEdges {
    val cut = WindowInsets.displayCutout.asPaddingValues(LocalDensity.current)
    return cockpitEdges(screenW, cut.calculateStartPadding(LayoutDirection.Ltr), cut.calculateEndPadding(LayoutDirection.Ltr))
}

internal fun cockpitEdges(screenW: Dp, cutLeft: Dp, cutRight: Dp): CockpitEdges {
    val roomy = screenW >= 820.dp
    val near = if (roomy) Cockpit.EDGE_LEFT else Cockpit.EDGE_NARROW
    val far = if (roomy) Cockpit.EDGE_RIGHT else Cockpit.EDGE_NARROW
    val flipped = cutRight > cutLeft
    return CockpitEdges(((if (flipped) far else near) - cutLeft).coerceAtLeast(4.dp), ((if (flipped) near else far) - cutRight).coerceAtLeast(4.dp), cutLeft, cutRight)
}

/** The left column: where the map inset (or nothing, on the map) goes under [actions] flight buttons that never move. */
class CockpitColumn(val insetH: Dp, val actionsBottom: Dp)

fun cockpitColumn(screenH: Dp, actions: Int, insetMax: Dp = Cockpit.INSET_H): CockpitColumn {
    val bottom = Cockpit.STATUS_H + Cockpit.GAP + Cockpit.HIT * actions + Cockpit.GAP * (actions - 1).coerceAtLeast(0)
    return CockpitColumn(minOf(insetMax, screenH - Cockpit.TELEMETRY_H - Cockpit.GAP * 2 - bottom).coerceAtLeast(Cockpit.HIT), bottom)
}

/** Neither strip lets a tap through to the map or picture: a second tap on Stop must not open something there. The strips' backgrounds run the whole width of the glass, behind the cutout too; what is on them keeps clear of it. */
@Composable
fun androidx.compose.foundation.layout.BoxScope.CockpitBands(modifier: Modifier) {
    val p = LocalPalette.current
    Box(modifier.align(Alignment.TopStart).fillMaxWidth().height(Cockpit.STATUS_H).background(p.base).swallowTaps())
    Box(modifier.align(Alignment.BottomStart).fillMaxWidth().height(Cockpit.TELEMETRY_H).background(p.base).swallowTaps())
}

/** A stop is under way or the release hasn't been read back: the slot stays red, can be pressed again, and never says stopped. */
private fun unconfirmed(v: AutoSticksView) = v.stopShown && (v.auth == Authority.UNKNOWN || v.auth == Authority.CANCELING || v.auth.latched)

/** What the Stop slot says for [kind]; null while nothing automated is running (the slot then has no tap at all). */
fun stopSlotState(kind: StopKind?, v: AutoSticksView, quick: QuickView, sending: Boolean): StopSlotState? = when (kind) {
    null -> null
    StopKind.LANDING -> StopSlotState("Cancel landing", if (sending) "Sending" else "Tap to cancel", !sending, "stop-landing")
    StopKind.RETURN -> StopSlotState("Cancel return", if (sending) "Sending" else "Tap to cancel", !sending, "stop-return")
    StopKind.AUTOMATION -> StopSlotState(
        when {
            quick.active -> "Stop mission"
            !v.active -> "Stop sticks"
            else -> when (v.motion) {
                is Motion.Leg -> "Stop leg"
                is Motion.Line -> "Stop line"
                is Motion.Retrace -> "Stop return path"
                is Motion.Remote -> "Stop 2nd phone"
                else -> "Stop move"
            }
        },
        if (unconfirmed(v)) "Not confirmed yet" else "Tap to stop", true, "stop-automation")
}
