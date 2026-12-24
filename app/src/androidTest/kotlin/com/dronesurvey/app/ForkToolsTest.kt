package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Feature fork: in demo mode, the flight log starts by itself, a photo adds a coverage patch, the framing grid draws, and the
 * Tools and Flight logs panels open. Screenshots for the design pass. Not evidence for anything that talks to a real drone.
 */
@RunWith(AndroidJUnit4::class)
class ForkToolsTest {
    private val setup = object : ExternalResource() {
        override fun before() {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","lidar":{},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
            ctx.getSharedPreferences("fork", Context.MODE_PRIVATE).edit().putString("json", """{"log":true,"cov":true,"grid":true,"voice":false,"pilot":true,"agl":true,"los":true}""").commit()
            File(ctx.filesDir, "flightlogs").deleteRecursively()
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(setup).around(compose)

    private fun shot(name: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/ds_$name.png").close()
        Thread.sleep(1500)
    }

    @Test fun forkToolsWorkInDemoMode() {
        Thread.sleep(8000)
        compose.onNodeWithTag("framing-grid", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("log-chip", useUnmergedTree = true).assertExists()
        // photo mode, one photo: it lands in the flight's photo list and on the map
        compose.onNodeWithContentDescription("Video mode, tap for photo").performClick()
        compose.waitForIdle(); Thread.sleep(1500)
        compose.onNodeWithContentDescription("Take photo").performClick()
        compose.waitForIdle(); Thread.sleep(1500)
        shot("f1_video_grid_chips")
        compose.onNodeWithTag("pip-map").performClick()
        compose.waitForIdle(); Thread.sleep(8000); compose.waitForIdle()
        shot("f2_map_coverage")
        compose.onNodeWithTag("sight-chip", useUnmergedTree = true).performClick()
        compose.waitForIdle(); Thread.sleep(800)
        shot("f3_sight")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Tools (test build)").performClick()
        compose.waitForIdle(); Thread.sleep(800)
        compose.onNodeWithTag("tools-panel").assertExists()
        shot("f4_tools")
        compose.onNodeWithText("Voice call-outs").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(500)
        shot("f5_tools_voice")
        compose.onNodeWithText("Flight logs").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(800)
        compose.onNodeWithTag("logs-panel").assertExists()
        compose.onNodeWithText("Recording this flight", substring = true, useUnmergedTree = true).assertExists()
        shot("f6_logs")
    }
}
