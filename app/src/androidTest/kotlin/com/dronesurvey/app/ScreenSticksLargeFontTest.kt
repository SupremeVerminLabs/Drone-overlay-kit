package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * On-screen sticks at Android's largest font (200%), demo drone only: STOP stays whole and on screen, the warning lines stay
 * above the sticks, and each stick's centre stays clear of the STOP panel so it can still be grabbed.
 */
@RunWith(AndroidJUnit4::class)
class ScreenSticksLargeFontTest {
    private val setup = object : ExternalResource() {
        override fun before() {
            val ins = InstrumentationRegistry.getInstrumentation()
            ins.uiAutomation.executeShellCommand("settings put system font_scale 2.0").close()
            Thread.sleep(1500)
            ins.targetContext.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","lidar":{},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
            ins.targetContext.getSharedPreferences("autosticks", Context.MODE_PRIVATE).edit().clear().commit()
        }
        override fun after() {
            val ins = InstrumentationRegistry.getInstrumentation()
            ins.targetContext.getSharedPreferences("autosticks", Context.MODE_PRIVATE).edit().clear().commit()
            ins.uiAutomation.executeShellCommand("settings put system font_scale 1.0").close()
            Thread.sleep(1000)
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(setup).around(compose)

    private fun shot(name: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/ds_$name.png").close()
        Thread.sleep(1500)
    }

    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String, timeoutMs: Long, failShot: String) {
        try { compose.waitUntil(timeoutMs) { has(text) } } catch (e: Throwable) { shot(failShot); throw AssertionError("Waited for '$text'", e) }
    }

    private fun hold(bar: String) {
        compose.onNodeWithText(bar, substring = true, useUnmergedTree = true).performScrollTo()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText(bar, substring = true, useUnmergedTree = true).performTouchInput { down(center) }
        repeat(20) { compose.mainClock.advanceTimeBy(100) }
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle(); Thread.sleep(600)
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** STOP whole and on screen, and each stick's centre below the STOP panel, in this state. */
    private fun checkUsable(state: String) {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val stop = bounds("sticks-stop")
        // the tag sits inside the panel's 10 dp padding
        val panelBottom = bounds("sticks-overlay").bottom + with(compose.density) { 10.dp.toPx() }
        check(stop.left >= root.left && stop.right <= root.right && stop.top >= root.top && stop.bottom <= root.bottom) { "$state: STOP is cut off the screen: $stop in $root" }
        for (tag in listOf("screen-stick-left", "screen-stick-right")) {
            val b = bounds(tag)
            val centreY = b.bottom - b.width / 2f
            check(centreY > panelBottom) { "$state: $tag's centre ($centreY) is under the STOP panel (bottom $panelBottom)" }
            check(b.bottom <= root.bottom) { "$state: $tag runs off the bottom of the screen: $b" }
        }
    }

    @Test fun sticksAndStopAtLargestFont() {
        Thread.sleep(8000)
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("menu-cat-flight").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-sticks", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(800)
        if (has("Hold to turn on")) hold("Hold to turn on")
        waitFor("Hold to arm", 5_000, "jl_failed_on")
        if (has("On-screen sticks: off")) {
            compose.onNodeWithTag("hand-switch", useUnmergedTree = true).performScrollTo().performClick()
            compose.waitForIdle()
        }
        waitFor("On-screen sticks: on", 3_000, "jl_failed_switch")
        Thread.sleep(1500)
        hold("Hold to arm")
        waitFor("Armed", 5_000, "jl_failed_arm")
        compose.onNodeWithTag("mode-hand", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        waitFor("Hold to start on-screen sticks", 3_000, "jl_failed_pick")
        Thread.sleep(1500)
        hold("Hold to start on-screen sticks")
        waitFor("Warning: ", 3_000, "jl_failed_warn")
        compose.waitForIdle()
        shot("joy_big_1_warning")
        checkUsable("warning")
        waitFor("Sending: On-screen sticks", 12_000, "jl_failed_track")
        compose.waitForIdle()
        shot("joy_big_2_live")
        checkUsable("live")
        compose.onNodeWithTag("sticks-stop", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("FLY", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        // leave automated sticks off for the other tests
        compose.onNodeWithText("Menu").performClick(); compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("menu-cat-flight").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-sticks", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle()
        // the off buttons come back once the stopped run has fully ended
        waitFor("Turn automated sticks off", 20_000, "jl_failed_ended")
        compose.onNodeWithTag("hand-switch", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Turn automated sticks off", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle()
        waitFor("Hold to turn on", 10_000, "jl_failed_off")
    }
}
