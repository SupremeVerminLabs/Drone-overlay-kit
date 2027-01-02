@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
 * On-screen sticks (default off), demo drone only: the switch, the warning with grey sticks, STOP during the warning, flying
 * forward with the right stick, and the session ending by itself once the sticks are left centred. Nothing talks to a real drone.
 */
@RunWith(AndroidJUnit4::class)
class ScreenSticksDemoTest {
    private val setup = object : ExternalResource() {
        override fun before() {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","lidar":{},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
            ctx.getSharedPreferences("autosticks", Context.MODE_PRIVATE).edit().clear().commit()
        }
        override fun after() {
            InstrumentationRegistry.getInstrumentation().targetContext.getSharedPreferences("autosticks", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>(MainEffects.context())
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
        // a hold under the panel body (its footer) is always in view and has nothing to scroll
        runCatching { compose.onNodeWithText(bar, substring = true, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText(bar, substring = true, useUnmergedTree = true).performTouchInput { down(center) }
        repeat(20) { compose.mainClock.advanceTimeBy(100) }
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle(); Thread.sleep(600)
    }

    private fun openPanel() {
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("menu-cat-missions").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-sticks", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(800)
    }

    private fun armAndPick() {
        hold("Hold to arm")
        waitFor("Armed", 5_000, "j_failed_arm")
        compose.onNodeWithTag("mode-hand", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        waitFor("Hold to start on-screen sticks", 3_000, "j_failed_pick")
        Thread.sleep(1500)
    }

    @Test fun warningStopFlyAndIdleEnd() {
        Thread.sleep(8000)
        openPanel()
        hold("Hold to turn on")
        waitFor("Hold to arm", 5_000, "j_failed_on")
        // off by default
        waitFor("On-screen sticks: off", 3_000, "j_failed_default")
        compose.onNodeWithTag("hand-switch", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle()
        waitFor("On-screen sticks: on", 3_000, "j_failed_switch")
        Thread.sleep(1500)
        armAndPick()
        shot("joy_1_panel")

        // STOP during the warning: nothing sent, disarmed, no lockout
        hold("Hold to start on-screen sticks")
        waitFor("Warning: ", 3_000, "j_failed_warn")
        compose.onNodeWithTag("screen-stick-right", useUnmergedTree = true).assertExists()
        shot("joy_2_warning")
        compose.onNodeWithTag("sticks-stop", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.waitUntil(3_000) { compose.onAllNodesWithText("FLY", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }

        // a real session: the sticks go live once the guard tracks, the right stick flies forward
        openPanel()
        waitFor("No motion submitted", 3_000, "j_failed_stop")
        Thread.sleep(3500)
        armAndPick()
        hold("Hold to start on-screen sticks")
        waitFor("Sending: On-screen sticks", 12_000, "j_failed_track")
        shot("joy_3_live")
        // the sticks sit above the numbers strip and below STOP, so height, speed and STOP stay in sight
        val strip = compose.onNodeWithTag("telemetry-strip", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val stop = compose.onNodeWithTag("sticks-stop", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        for (tag in listOf("screen-stick-left", "screen-stick-right")) {
            val b = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            check(b.bottom <= strip.top + 1f) { "$tag reaches into the numbers strip: $b vs $strip" }
            check(!b.overlaps(stop)) { "$tag covers STOP: $b vs $stop" }
        }
        val stick = compose.onNodeWithTag("screen-stick-right", useUnmergedTree = true)
        stick.performTouchInput {
            // the Box under the label holds the view; its centre is a little below the node's centre
            val c = Offset(centerX, bottom - width / 2f)
            down(c)
            repeat(8) { moveTo(c + Offset(0f, -width * 0.05f * (it + 1))) }
        }
        waitFor("fwd", 4_000, "j_failed_fwd")
        Thread.sleep(1500)
        shot("joy_4_flying")
        compose.onRoot().performTouchInput { up() }

        // both sticks centred for 20 s: it brakes and gives the drone back, no lockout
        try { compose.waitUntil(45_000) { compose.onAllNodesWithText("FLY", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() } }
        catch (e: Throwable) { shot("j_failed_idle"); throw e }
        openPanel()
        waitFor("On-screen sticks ended", 5_000, "j_failed_idle_note")
        shot("joy_5_ended")

        // leave automated sticks off for the other tests
        compose.onNodeWithTag("hand-switch", useUnmergedTree = true).performScrollTo().performClick()
        compose.onNodeWithText("Turn automated sticks off", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle()
        waitFor("Hold to turn on", 3_000, "j_failed_off")
    }
}
