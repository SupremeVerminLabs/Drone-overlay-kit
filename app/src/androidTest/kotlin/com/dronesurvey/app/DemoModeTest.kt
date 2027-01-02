@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
 * Opens the app in demo mode (no drone, no DJI code on the emulator) with a lidar layer and a test KML, and saves screenshots
 * of the video view with AR pins and of the map with the camera footprint. Evidence that the screen builds and draws; not
 * evidence for anything that talks to a real drone.
 */
@RunWith(AndroidJUnit4::class)
class DemoModeTest {
    private val setup = object : ExternalResource() {
        override fun before() {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","lidar":{"lidar:multi":0.6},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
            val dir = File(ctx.filesDir, "kml").apply { mkdirs() }
            File(dir, "test0001.bin").writeText(KML)
            File(dir, "index.json").writeText("""[{"id":"test0001","name":"Test pins.kml","visible":true}]""")
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>(MainEffects.context())
    // the location prompt would cover the screen (and hide it from the test), so grant up front
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(setup).around(compose)

    private fun shot(name: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/ds_$name.png").close()
        Thread.sleep(1500)
    }

    @Test fun demoModeShowsPinsAndFootprint() {
        Thread.sleep(8000)
        shot("1_video_ar")
        runCatching { compose.onRoot(useUnmergedTree = true).printToLog("DS-TREE") }.onFailure { android.util.Log.e("DS-TREE", "tree dump failed", it) }
        compose.onNodeWithText("DEMO", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("pip-map").performClick()
        compose.waitForIdle()
        Thread.sleep(9000)   // tiles load over the network
        compose.waitForIdle()
        shot("2_map_footprint")
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(800)
        shot("3_menu")
        compose.onNodeWithTag("menu-cat-layers").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Map layers").performClick()
        compose.waitForIdle(); Thread.sleep(800)
        shot("4_layers")
        compose.onNodeWithText("Map options").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        shot("4b_map_options")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()

        // bright-sun colours (pack 01 frame 26), then back to the day colours
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("menu-cat-settings").performClick(); compose.waitForIdle()   // Settings
        compose.onNodeWithText("Bright-sun colours").performScrollTo().performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle(); Thread.sleep(800)
        shot("4c_bright_sun")
        compose.onNodeWithText("Menu").performClick()
        compose.waitForIdle(); Thread.sleep(500)
        compose.onNodeWithTag("menu-cat-settings").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Bright-sun colours").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()

        // the demo drone answers the flight buttons: hold to return home, and the button turns into Stop return home
        holdConfirm("Return home", "Hold to return home", until = "Stop return home", failShot = "5_failed_return_home")
        Thread.sleep(3000)
        shot("5_return_home")
        compose.onNodeWithText("Demo: return home", substring = true, useUnmergedTree = true).assertExists()

        // the slow emulator may have taken the demo drone most of the way home by now: stop the return (or take off
        // again if it already landed) so there's a Land button to press
        fun has(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        // (it can also touch down while the stop is being held, so either Return home or Take off counts as the answer)
        // pack 07: Stop return home is an immediate tap (it only stops a movement); starting one still needs the hold
        if (has("Stop return home")) {
            compose.onNodeWithText("Stop return home").performClick()
            compose.waitUntil(8000) { has("Return home") || has("Take off") }
        }
        if (has("Take off")) holdConfirm("Take off", "Hold to take off", until = "Land", timeoutMs = 20_000, failShot = "6_failed_takeoff")

        // land: it stops just above the ground and asks for the landing confirm, then touches down
        compose.onNodeWithText("Land").performClick()
        compose.waitForIdle(); Thread.sleep(800)
        shot("6_confirm_dialog")
        holdConfirm(null, "Hold to land", until = "Confirm landing", timeoutMs = 90_000, failShot = "7_failed_land")
        Thread.sleep(1500)
        shot("7_landing_confirm")
        holdConfirm("Confirm landing", "Hold to confirm landing", until = "Take off", timeoutMs = 20_000, failShot = "8_failed_touchdown")
        Thread.sleep(1500)
        shot("8_on_the_ground")

        // the other screens, for the record
        for ((item, name, cat) in listOf(Triple("KML / KMZ files", "9_kml", "layers"), Triple("Safety notes", "10_safety", "safety"), Triple("About", "11_about", "settings"))) {
            compose.onNodeWithText("Menu").performClick()
            compose.waitForIdle(); Thread.sleep(600)
            compose.onNodeWithTag("menu-cat-$cat").performClick(); compose.waitForIdle()
            compose.onNodeWithText(item).performClick()
            compose.waitForIdle(); Thread.sleep(800)
            shot(name)
            compose.onNodeWithContentDescription("Close").performClick()
            compose.waitForIdle()
        }
    }

    /** Opens a flight button's confirm panel (if [button] is given), holds its bar for 3 s of test time, and waits for [until] to show. */
    private fun holdConfirm(button: String?, bar: String, until: String, timeoutMs: Long = 8000, failShot: String, orElse: String? = null) {
        if (button != null) { compose.onNodeWithText(button).performClick(); compose.waitForIdle() }
        // drive the test clock by hand so the one-second hold animation runs while the finger is down
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText(bar, substring = true, useUnmergedTree = true).performTouchInput { down(center) }
        repeat(30) { compose.mainClock.advanceTimeBy(100) }
        // the panel closes as soon as the drone answers, so lift the finger on the root (the bar may be gone by now)
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        try {
            compose.waitUntil(timeoutMs) { listOfNotNull(until, orElse).any { compose.onAllNodesWithText(it, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() } }
        } catch (e: Throwable) {
            shot(failShot)
            runCatching { compose.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).printToLog("DS-TREE") }
                .onFailure { android.util.Log.e("DS-TREE", "tree dump failed", it) }
            throw e
        }
    }

    companion object {
        // Pins around the demo circle centre (Georgetown, CA), which demo mode uses when the emulator has no location
        const val KML = """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>Test pins</name>
<Placemark><name>North pin</name><Point><coordinates>-120.8388,38.9100,0</coordinates></Point></Placemark>
<Placemark><name>East pin</name><Point><coordinates>-120.8350,38.9071,0</coordinates></Point></Placemark>
<Placemark><name>Centre</name><Point><coordinates>-120.8388,38.9071,0</coordinates></Point></Placemark>
<Placemark><name>Track</name><LineString><coordinates>-120.842,38.905 -120.836,38.909</coordinates></LineString></Placemark>
</Document></kml>"""
    }
}
