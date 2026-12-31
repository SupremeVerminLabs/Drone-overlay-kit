package com.dronesurvey.app

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-flight").performClick(); compose.waitForIdle()
        compose.onNodeWithTag(item).performScrollTo().performClick()
        compose.waitUntil(10_000) { shown(panel) }
    }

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
