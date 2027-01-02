package com.dronesurvey.app.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Above this font scale the drawer may pass its usual share of the width. */
private const val DRAWER_WIDEN_FROM = 1.15f
private const val DRAWER_MAX_LARGE = 0.55f

/**
 * The drawer's width on a screen with [usable] dp between its side clearances: [Cockpit.DRAWER_W], at most
 * [Cockpit.DRAWER_MAX] of the width. At a large font it grows with the text, and it never reaches the flight actions.
 */
fun drawerWidth(usable: Dp, fontScale: Float): Dp {
    val normal = minOf(Cockpit.DRAWER_W, usable * Cockpit.DRAWER_MAX)
    val wanted = if (fontScale <= DRAWER_WIDEN_FROM) normal else minOf(normal * (fontScale / DRAWER_WIDEN_FROM), usable * DRAWER_MAX_LARGE)
    return minOf(wanted, usable - (Cockpit.EDGE_LEFT + Cockpit.ACTION_W + 8.dp)).coerceAtLeast(0.dp)
}

/** Under each row of a [DrawerFrame] body: its pages put rows straight under each other. */
internal val DRAWER_ROW_GAP = 4.dp

/**
 * The right-hand drawer: a title row that stays, and a body that shows whole rows and pages when they don't all fit, like the
 * other panels ("1 OF 2" in the title row; it scrolls only if one row alone is taller than the drawer). It fills the width it is given. Taps on it stop here; there is no scrim, so STOP, the flight actions and the warning beside it still take taps.
 * [back] shows the All button, tagged like [tag] with "-back" ("menu-panel" has "menu-back"). A new [pageKey] starts at
 * page 1; pass [pages] to keep the page somewhere that outlives the drawer.
 */
@Composable
fun DrawerFrame(
    title: String, icon: ImageVector?, modifier: Modifier, pageKey: Any?, back: (() -> Unit)?, tag: String,
    pages: PanelPages = rememberPanelPages(pageKey), content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(DsTokens.Radius.sheet)
    // animations switched off on the phone (reduced motion): in place at once
    val open = remember { Animatable(if (ValueAnimator.areAnimatorsEnabled()) 0f else 1f) }
    LaunchedEffect(Unit) { open.animateTo(1f, tween(Cockpit.DRAWER_MS)) }
    val turns = pages.pages > 1 && !pages.scroll
    Column(modifier.testTag(tag).fillMaxWidth()
        .graphicsLayer { alpha = open.value; translationX = (1f - open.value) * 32.dp.toPx() }
        .clip(shape).background(p.surface.copy(alpha = 0.97f)).border(1.dp, p.border, shape)
        .pointerInput(Unit) { detectTapGestures { } }) {
        Row(Modifier.fillMaxWidth().heightIn(min = if (back != null) Cockpit.HIT else 30.dp).padding(start = 12.dp, end = if (back != null) 4.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, null, Modifier.padding(end = 8.dp).size(20.dp), tint = p.accent)
            FitText(title, p.text, 17f, Modifier.weight(1f), minSp = 13f, wrap = true)
            // the page control is 44 dp by itself
            if (turns) Box(Modifier.heightIn(min = Cockpit.HIT), propagateMinConstraints = true) { pages.Turn() }
            if (back != null) Row(
                Modifier.heightIn(min = Cockpit.HIT).widthIn(min = 72.dp).clip(RoundedCornerShape(DsTokens.Radius.button)).clickable(role = Role.Button, onClick = back)
                    .testTag(tag.removeSuffix("-panel") + "-back").semantics(mergeDescendants = true) { contentDescription = "All groups" }.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                Icon(FlightIcons.Back, null, Modifier.size(18.dp), tint = p.accent)
                Text("All", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
        pages.Body(Modifier.weight(1f, fill = false).fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 4.dp), content)
    }
}
