package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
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
 * Feature fork, Astra pack 03 N and S: with no drone connected (so nothing is live), the sun times banner shows, and a saved
 * flight replays, scrubs into a hole in the log (shown as a gap, nothing filled in) and exits. Screenshots for the design pass.
 */
@RunWith(AndroidJUnit4::class)
class ForkSunReplayTest {
    private val setup = object : ExternalResource() {
        override fun before() {
            // one AppState lives for the whole test process; drop it so this test's saved settings are read fresh
            Ds.resetApp()
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":false,"ar":true,"map":{"base":"base:osm","lidar":{},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
            ctx.getSharedPreferences("fork", Context.MODE_PRIVATE).edit().putString("json",
                """{"log":true,"cov":true,"grid":false,"voice":false,"pilot":true,"agl":true,"los":true,"check":false,"sun":false}""").commit()
            // one saved flight with a 40 second hole in the middle (as if the link dropped)
            val dir = File(ctx.filesDir, "flightlogs").apply { deleteRecursively(); mkdirs() }
            val home = com.dronesurvey.core.LatLon(38.9071, -120.8388)
            val start = 1_766_506_320_000L
            val r = com.dronesurvey.core.FlightLogRecorder("2026-12-23-081200", start, "DJI Mavic Air 2")
            fun add(i: Int, t: Long) = r.add(com.dronesurvey.core.Telemetry(connected = true, flying = true, position = com.dronesurvey.core.Geo.destination(home, 40.0 + i * 2, i * 6.0),
                heightM = 30.0 + i, home = home, homeSet = true, batteryPct = 90 - i / 4, aircraftYawDeg = 40.0, velN = 2.0, velE = 2.0), t)
            for (i in 0..40) add(i, start + i * 2000L)
            for (i in 41..60) add(i, start + 120_000L + (i - 41) * 2000L)
            File(dir, "2026-12-23-081200.csv").writeText(com.dronesurvey.core.FlightLogFormat.toCsv(r.snapshot()))
        }
        // and drop it again afterwards, so the next test class doesn't inherit this one's prefs (sun on, demo off)
        override fun after() = Ds.resetApp()
    }
    private val compose = createAndroidComposeRule<MainActivity>()
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(setup).around(compose)

    private fun shot(name: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/ds_$name.png").close()
        Thread.sleep(1500)
    }
    private fun openTools() {
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithText("Tools (test build)").performClick()
        compose.waitForIdle(); Thread.sleep(500)
    }

    @Test fun sunTimesAndReplayWithNoDrone() {
        Thread.sleep(5000)
        // N: switch sun times on; the banner shows (a place may not be known on the emulator, then it says so)
        openTools()
        compose.onNodeWithTag("tool-sun").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle(); Thread.sleep(1500)
        compose.onNodeWithTag("sun-banner", useUnmergedTree = true).assertExists()
        shot("n1_sun_banner")

        // S: Flight logs > Replay opens the saved flight
        openTools()
        compose.onNodeWithText("Flight logs").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(800)
        compose.onNodeWithTag("replay-2026-12-23-081200").performClick()
        compose.waitForIdle(); Thread.sleep(3000)
        compose.onNodeWithTag("replay-screen").assertExists()
        compose.onNodeWithText("REPLAY / Saved flight").assertExists()
        compose.onNodeWithTag("replay-scrubber").performSemanticsAction(SemanticsActions.SetProgress) { it(40_000f) }
        compose.waitForIdle(); Thread.sleep(2500)
        shot("s1_replay")
        // into the hole: the screen says so instead of sliding the drone across it
        compose.onNodeWithTag("replay-scrubber").performSemanticsAction(SemanticsActions.SetProgress) { it(100_000f) }
        compose.waitForIdle(); Thread.sleep(1500)
        compose.onNodeWithTag("replay-gap").assertExists()
        shot("s2_replay_gap")
        compose.onNodeWithContentDescription("Exit replay").performClick()
        compose.waitForIdle(); Thread.sleep(800)
        compose.onNodeWithTag("replay-screen").assertDoesNotExist()

        // I: Terrain to home opens and, with no drone, says when it will show (nothing is sent)
        openTools()
        compose.onNodeWithTag("tool-return").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(800)
        compose.onNodeWithTag("return-panel").assertExists()
        compose.onNodeWithText("Illustrative straight line only", substring = true).assertExists()
        shot("i1_return_empty")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()

        // Q: Repeater estimates: hover time stays Unknown, the payload is only what the pilot enters
        openTools()
        compose.onNodeWithTag("tool-repeater").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(800)
        compose.onNodeWithTag("repeater-panel").assertExists()
        compose.onNodeWithText("Not set").assertExists()
        compose.onNodeWithContentDescription("More payload").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("5 g").assertExists()
        shot("q1_repeater")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
    }
}
