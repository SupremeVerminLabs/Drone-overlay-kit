package com.dronesurvey.app

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.app.ui.MenuCategory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android rebuilds a screen by itself when the phone changes under it. Plugging in a controller or changing the text size
 * must not do that to the flight screen at all, and when Android does it anyway (theme colours), the open panel stays open.
 */
@RunWith(AndroidJUnit4::class)
class ScreenRestartTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun open(item: String, panel: String) {
        openMenuTool(MenuCategory.SAFETY, item)
        compose.waitUntil(10_000) { shown(panel) }
    }

    /** The text sizes (sp) in the view selector, the stop slot and Menu, whose words don't change here: FitText picks them to fit. */
    private fun fitted(): Map<String, Float> = listOf("view-selector", "stop-slot", "top-menu").flatMap { tag ->
        val words = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and hasAnyAncestor(hasTestTag(tag))
        compose.onAllNodes(words, useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { n ->
            val out = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.runOnIdle { n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(out) }
            out.firstOrNull()?.let { "$tag ${it.layoutInput.text}" to it.layoutInput.style.fontSize.value }
        }
    }.toMap()

    @Test fun controllerAndTextSizeDontRebuildTheScreen() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val handled = ctx.packageManager.getActivityInfo(ComponentName(ctx, MainActivity::class.java), PackageManager.GET_META_DATA).configChanges
        val want = ActivityInfo.CONFIG_KEYBOARD or ActivityInfo.CONFIG_NAVIGATION or ActivityInfo.CONFIG_FONT_SCALE
        assertEquals("changes the flight screen handles itself", want, handled and want)
    }

    @Test fun textSizeChangeAppliesWithoutRebuilding() {
        val s = launch()
        open("menu-tfr", "tfr-panel")
        var before: MainActivity? = null; s.onActivity { before = it }
        Ds.shell("settings put system font_scale 1.3")
        try {
            compose.waitUntil(10_000) { var f = 1f; s.onActivity { f = it.resources.configuration.fontScale }; f > 1.2f }
            compose.waitForIdle()
            var after: MainActivity? = null; s.onActivity { after = it }
            check(before === after) { "the flight screen was rebuilt by a text size change" }
            check(shown("tfr-panel")) { "the open panel closed on a text size change" }
            Ds.shot("restart_1_font")
            // text that is shrunk to fit its place is fitted again, to the same size a freshly opened screen gives it
            val live = fitted()
            check(live.keys.any { it.startsWith("view-selector") }) { "no text found in the view selector: $live" }
            s.recreate()
            compose.waitUntil(15_000) { shown("tfr-panel") && fitted().size == live.size }
            compose.waitForIdle()
            val fresh = fitted()
            Ds.log("fitted sizes at 1.3: live $live, freshly opened $fresh")
            check(live == fresh) { "text sizes after a live text size change $live differ from a freshly opened screen's $fresh" }
        } finally { Ds.shell("settings put system font_scale 1.0"); Thread.sleep(1000) }
        assertNoProblems("text size change")
    }

    @Test fun theOpenPanelSurvivesARebuild() {
        val s = launch()
        open("menu-tfr", "tfr-panel")
        s.recreate()
        compose.waitUntil(15_000) { shown("tfr-panel") }
        desc("Close").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { !shown("tfr-panel") }
    }
}
