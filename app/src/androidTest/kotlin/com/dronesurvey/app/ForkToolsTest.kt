package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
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
            // one AppState lives for the whole test process; drop it so this test's saved settings are read fresh
            Ds.resetApp()
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","lidar":{},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
            ctx.getSharedPreferences("fork", Context.MODE_PRIVATE).edit().putString("json", """{"log":true,"cov":true,"grid":true,"voice":false,"pilot":true,"agl":true,"los":true,"overlap":true}""").commit()
            // one saved flight, so the log list, export and delete panels have something to show
            val dir = File(ctx.filesDir, "flightlogs").apply { deleteRecursively(); mkdirs() }
            val home = com.dronesurvey.core.LatLon(38.9071, -120.8388)
            val r = com.dronesurvey.core.FlightLogRecorder("2026-12-23-081200", 1_766_506_320_000, "DJI Mavic Air 2")
            for (i in 0..40) r.add(com.dronesurvey.core.Telemetry(connected = true, flying = true, position = com.dronesurvey.core.Geo.destination(home, 40.0, i * 6.0),
                heightM = 30.0 + i, home = home, homeSet = true, batteryPct = 90 - i / 4), 1_766_506_320_000 + i * 2000L)
            File(dir, "2026-12-23-081200.csv").writeText(com.dronesurvey.core.FlightLogFormat.toCsv(r.snapshot()))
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
        // pack 03 L: after a photo, the overlap bar shows how much the camera still covers the last patch (it only prompts)
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("overlap-bar", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        shot("l1_overlap")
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
        compose.onNodeWithTag("voice-panel").assertExists()
        compose.onNodeWithText("Call-outs").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        shot("f5_voice")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Flight logs").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(800)
        compose.onNodeWithTag("logs-panel").assertExists()
        compose.onNodeWithText("Recording this flight", substring = true, useUnmergedTree = true).assertExists()
        shot("f6_logs")
        compose.onNodeWithText("Export").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("export-panel").assertExists()
        shot("f7_export")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("delete-panel").assertExists()
        shot("f8_delete")
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("logs-panel").assertExists()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle(); Thread.sleep(500)

        // later frames: site marks (J), daily checklist (R), measuring (K)
        compose.onNodeWithText("Site marks").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("mark-panel").assertExists()
        compose.onNodeWithText("Under the drone").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Mark Shaft").performClick()
        compose.waitForIdle(); Thread.sleep(1200)
        compose.onNodeWithText("Saved Shaft 1", substring = true, useUnmergedTree = true).assertExists()
        shot("f9_site_marks")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Tools (test build)").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Open checklist").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("checklist-panel").assertExists()
        compose.onNodeWithContentDescription("Props checked, not checked").performClick()
        compose.waitForIdle(); Thread.sleep(300)
        shot("f10_checklist")
        compose.onNodeWithTag("checklist-skip").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Tools (test build)").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Measure on map").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(2500)
        compose.onNodeWithTag("measure-badge", useUnmergedTree = true).assertExists()
        shot("f11_measure")
        compose.onNodeWithTag("measure-done").performClick()
        compose.waitForIdle()

        // pack 03 O/P: demo mode shows three sample mesh nodes (one old, muted) and never connects; sharing needs a live radio
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Tools (test build)").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("tool-mesh").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(1000)
        compose.onNodeWithTag("mesh-panel").assertExists()
        compose.onNodeWithContentDescription("Node RDG").assertExists()
        compose.onNodeWithContentDescription("Node CRK").assertExists()
        compose.onNodeWithTag("mesh-share").assertIsNotEnabled()
        shot("o1_mesh_demo")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle(); Thread.sleep(1500)
        shot("o2_mesh_map")
    }
}
