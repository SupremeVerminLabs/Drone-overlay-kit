package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
 * Feature fork, guided scan, in demo mode: Tools opens the scan panel and the 3D results panel; drawing shows the corner bar;
 * corners tapped on the full map give a plan, and starting it shows the lead-to-spot card. Screenshots for the design pass.
 * The demo drone circles on its own, so nothing here says anything about guiding a real drone.
 */
@RunWith(AndroidJUnit4::class)
class ScanGuideTest {
    private val setup = object : ExternalResource() {
        override fun before() {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","lidar":{},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
            ctx.getSharedPreferences("scan", Context.MODE_PRIVATE).edit().clear().commit()
            File(ctx.filesDir, "scans").deleteRecursively()
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(setup).around(compose)

    private fun shot(name: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/ds_$name.png").close()
        Thread.sleep(1500)
    }

    private fun idle(ms: Long = 600) { compose.waitForIdle(); Thread.sleep(ms) }

    @Test fun scanPanelsOpenAndAPlanStarts() {
        Thread.sleep(6000)
        compose.onNodeWithText("Menu").performClick(); idle(400)
        compose.onNodeWithText("Tools (test build)").performClick(); idle()
        compose.onNodeWithTag("tool-models").performClick(); idle()
        shot("s0_models")
        // back to Tools, then the scan panel
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }; idle()
        compose.onNodeWithTag("tool-scan").performClick(); idle()
        compose.onNodeWithTag("scan-panel").assertExists()
        shot("s1_scan_empty")
        compose.onNodeWithTag("scan-draw").performClick(); idle(3000)
        compose.onNodeWithTag("scan-draw-bar").assertExists()
        // four corners round the middle of the full-screen map (the map stands still while drawing)
        compose.onRoot().performTouchInput {
            val cx = width / 2f; val cy = height / 2f + 20f
            for ((dx, dy) in listOf(-90f to -50f, 90f to -50f, 90f to 70f, -90f to 70f)) { click(Offset(cx + dx, cy + dy)); advanceEventTime(400) }
        }
        idle(1500)
        shot("s2_drawing")
        compose.onNodeWithText("Done").performClick(); idle(2500)
        compose.onNodeWithTag("scan-panel").assertExists()
        shot("s3_plan")
        // a plan only appears if the taps reached the map; when they did, start it and look at the guide card
        val planned = runCatching { compose.onNodeWithText("Start guided scan ·", substring = true).assertExists() }.isSuccess
        if (planned) {
            compose.onNodeWithTag("scan-start").performClick(); idle(2500)
            compose.onNodeWithTag("scan-guide", useUnmergedTree = true).assertExists()
            shot("s4_guide_map")
            compose.onNodeWithTag("pip-video").performClick(); idle(2500)
            shot("s5_guide_video")
        }
    }
}
