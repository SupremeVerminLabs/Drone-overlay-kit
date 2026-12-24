package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToLog
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Feature fork, automated sticks, demo mode only: turn on, arm, the 5-second warning, a move, STOP, and the weak-link
 * lockout that needs a manual restart. Nothing here talks to a real drone.
 */
@RunWith(AndroidJUnit4::class)
class AutoSticksDemoTest {
    private val setup = object : ExternalResource() {
        override fun before() {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","lidar":{},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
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
        try {
            compose.waitUntil(timeoutMs) { has(text) }
        } catch (e: Throwable) {
            shot(failShot)
            runCatching { compose.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).printToLog("DS-TREE") }
            throw e
        }
    }

    /** Holds a hold bar for 2 s of test time (the bar needs 1 s). */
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

    @Test fun warningMoveStopAndWeakLinkLockout() {
        Thread.sleep(8000)
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Tools (test build)").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("tool-sticks", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(800)
        compose.onNodeWithTag("sticks-panel").assertExists()
        shot("s1_sticks_off")

        // off until the pilot turns it on; then arm (the demo drone stops circling and hovers)
        hold("Hold to turn on")
        waitFor("Hold to arm", 5_000, "s_failed_on")
        Thread.sleep(1500)
        hold("Hold to arm")
        waitFor("Armed", 5_000, "s_failed_arm")
        Thread.sleep(2000)
        shot("s2_armed")

        // start: 5 seconds of warning with the preview, nothing sent yet
        hold("Hold to start")
        waitFor("Moving in", 3_000, "s_failed_countdown")
        shot("s3_countdown")
        // then the move runs, brakes, and it's back to armed
        waitFor("Done. The drone is hovering", 15_000, "s_failed_done")
        shot("s4_done")

        // STOP during the warning: hover, disarmed, nothing moved
        hold("Hold to start")
        waitFor("Moving in", 3_000, "s_failed_countdown2")
        compose.onNodeWithTag("sticks-stop", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        waitFor("Stopped", 3_000, "s_failed_stop")
        shot("s5_stopped")

        // weak link mid-warning: hover at once, locked after 5 s, and it takes a clear plus a fresh arm to go again
        hold("Hold to arm")
        waitFor("Armed", 5_000, "s_failed_rearm")
        Thread.sleep(1500)
        hold("Hold to start")
        waitFor("Moving in", 3_000, "s_failed_countdown3")
        compose.onNodeWithTag("demo-weak", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle()
        waitFor("Weak link", 3_000, "s_failed_holding")
        shot("s6_holding")
        waitFor("Weak remote link for 5 seconds", 9_000, "s_failed_locked")
        shot("s7_locked")
        compose.onNodeWithTag("demo-weak", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(800)
        hold("Hold to clear the lockout")
        waitFor("Lockout cleared", 3_000, "s_failed_clear")
        waitFor("Hold to arm", 3_000, "s_failed_arm_after_clear")
        shot("s8_cleared")
    }
}
