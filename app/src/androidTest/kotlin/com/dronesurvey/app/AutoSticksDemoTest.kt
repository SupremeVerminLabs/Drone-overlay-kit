@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.semantics.getOrNull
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
            ctx.getSharedPreferences("autosticks", Context.MODE_PRIVATE).edit().clear().commit()
        }

        // a lockout is saved and survives restarts on purpose: leave none behind for the other tests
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
        try {
            compose.waitUntil(timeoutMs) { has(text) }
        } catch (e: Throwable) {
            shot(failShot)
            // the panel's status, in the failure message itself (the log is cut to its last lines)
            val status = runCatching {
                compose.onAllNodes(androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("authority-status")), useUnmergedTree = true)
                    .fetchSemanticsNodes().mapNotNull { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString() }
                    .joinToString(" | ")
            }.getOrDefault("?")
            runCatching { compose.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).printToLog("DS-TREE") }
            throw AssertionError("Waited for '$text'; the panel says: $status", e)
        }
    }

    /** Holds a hold bar for 2 s of test time (the bar needs 1 s). */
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

    private fun armAndStart(tag: String) {
        hold("Hold to arm")
        waitFor("Armed", 5_000, "s_failed_arm_$tag")
        Thread.sleep(1500)
        hold("Hold to start")
        waitFor("Nothing sent yet", 3_000, "s_failed_warn_$tag")
    }

    @Test fun warningRunStopWeakLockoutAndLandFirst() {
        Thread.sleep(8000)
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        // pack 07 menu: Automated sticks is under Flight
        compose.onNodeWithTag("menu-cat-flight").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-sticks", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(800)
        compose.onNodeWithTag("sticks-panel").assertExists()
        shot("s1_sticks_off")

        // off until the pilot turns it on; arming waits for every control check (virtual sticks read back off, both link directions)
        hold("Hold to turn on")
        waitFor("Hold to arm", 5_000, "s_failed_on")
        compose.onNodeWithTag("control-checks", useUnmergedTree = true).assertExists()
        Thread.sleep(1500)
        hold("Hold to arm")
        waitFor("Armed", 5_000, "s_failed_arm")
        Thread.sleep(2000)
        shot("s2_armed")

        // an axis check: 5 seconds of warning with the preview, nothing sent; then enable (read back), zero, move, brake, release
        hold("Hold to start")
        waitFor("Nothing sent yet", 3_000, "s_failed_countdown")
        shot("s3_warning")
        waitFor("Axis check done", 20_000, "s_failed_done")
        compose.onNodeWithTag("last-submitted", useUnmergedTree = true).assertExists()
        shot("s4_done")

        // STOP during the warning: canceled, nothing submitted, disarmed
        armAndStart("stop")
        compose.onNodeWithTag("sticks-stop", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        waitFor("No motion submitted", 3_000, "s_failed_stop")
        shot("s5_stopped")

        // any weak moment locks it at once; clearing takes a fresh read-back and a separate hold, then a fresh arm
        armAndStart("weak")
        compose.onNodeWithTag("demo-weak", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle()
        waitFor("Weak remote link", 3_000, "s_failed_locked")
        shot("s6_locked")
        compose.onNodeWithTag("demo-weak", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(3500)
        hold("Hold to clear the lockout")
        waitFor("Lockout cleared", 4_000, "s_failed_clear")
        waitFor("Hold to arm", 3_000, "s_failed_arm_after_clear")
        shot("s7_cleared")

        // the link lost completely: land first. The demo drone's own signal-loss setting (return home) brings it down,
        // and only the drone on the ground with virtual sticks read back off turns that into a lockout that can be cleared
        armAndStart("lost")
        compose.onNodeWithTag("demo-lost", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle()
        waitFor("Land first", 4_000, "s_failed_land_first")
        compose.onNodeWithTag("motion-inhibit", useUnmergedTree = true).assertExists()
        shot("s8_land_first")
        Thread.sleep(4_000)
        compose.onNodeWithTag("demo-lost", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle()
        waitFor("Hold to clear the lockout", 90_000, "s_failed_ground_reset")
        shot("s9_ground_reset")

        // leave the app as the other tests expect it (they share this process): lockout cleared, the feature off, the demo
        // drone flying again
        hold("Hold to clear the lockout")
        waitFor("Lockout cleared", 4_000, "s_failed_final_clear")
        compose.onNodeWithText("Turn automated sticks off", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle()
        waitFor("Hold to turn on", 3_000, "s_failed_off")
        compose.onAllNodesWithContentDescription("Close").onFirst().performClick()
        compose.waitForIdle(); Thread.sleep(800)
        compose.onNodeWithText("Take off").performClick()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Hold to take off", substring = true, useUnmergedTree = true).performTouchInput { down(center) }
        repeat(30) { compose.mainClock.advanceTimeBy(100) }
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        waitFor("Land", 20_000, "s_failed_takeoff")
    }
}
