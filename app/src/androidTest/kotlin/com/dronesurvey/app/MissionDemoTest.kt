package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Planner missions, in demo mode: Menu › Open mission › Try the sample opens the bundled sample mission
 * around the demo drone's home; the review shows its waypoints and its three warnings (a waypoint above 394 ft, a speed over
 * the cap, an action the app doesn't know). Using it as a guided route puts the lead-to-spot card up. Nothing flies.
 */
@RunWith(AndroidJUnit4::class)
class MissionDemoTest {
    private fun clean() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ctx.getSharedPreferences("missions", Context.MODE_PRIVATE).edit().clear().commit()
        File(ctx.filesDir, "missions").deleteRecursively()
    }

    private val setup = object : ExternalResource() {
        override fun before() {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","lidar":{},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
            ctx.getSharedPreferences("scan", Context.MODE_PRIVATE).edit().clear().commit()
            File(ctx.filesDir, "scans").deleteRecursively()
            clean()
        }
        override fun after() = clean()
    }
    private val compose = createAndroidComposeRule<MainActivity>()
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(setup).around(compose)

    private fun shot(name: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/ds_$name.png").close()
        Thread.sleep(1500)
    }

    private fun idle(ms: Long = 600) { compose.waitForIdle(); Thread.sleep(ms) }
    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun sampleMissionShowsItsWarningsAndStartsAsAGuidedRoute() {
        Thread.sleep(6000)
        compose.onNodeWithText("Menu").performClick(); idle(400)
        // pack 07 menu: missions are under Tools (and on the top bar's Missions button)
        compose.onNodeWithTag("menu-cat-tools").performClick(); idle(200)
        compose.onNodeWithTag("menu-mission", useUnmergedTree = true).performScrollTo().performClick(); idle()
        compose.onNodeWithTag("mission-panel").assertExists()
        shot("m1_mission_empty")

        compose.onNodeWithTag("mission-sample", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { has("Demo sample mission") }
        idle(800)
        shot("m2_mission_review")
        compose.onNodeWithTag("mission-warnings", useUnmergedTree = true).assertExists()
        val missing = listOf("5 · 4 photos", "3 warnings", "Waypoint 5 is above 394 ft", "up to 11 mph", "\"panorama\"", "PLANNER'S TIME")
            .filterNot { has(it) }
        assertTrue("The mission review is missing: $missing", missing.isEmpty())
        // the takeoff is the demo drone's home, so there's no takeoff warning
        assertTrue("unexpected takeoff warning", !has("from the drone's home point"))

        // used as a guided route: the panel closes and the lead-to-spot card shows the first waypoint
        compose.onNodeWithTag("mission-start", useUnmergedTree = true).performClick(); idle(2500)
        compose.onNodeWithTag("scan-guide", useUnmergedTree = true).assertExists()
        shot("m3_mission_route")

        // leave nothing running for the tests that follow (they share this process)
        compose.runOnUiThread { Ds.app().scan.end(); Ds.app().missions.close() }
        idle(800)
    }
}
