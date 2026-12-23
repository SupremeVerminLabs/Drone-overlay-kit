package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.onAllNodesWithText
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
    private val compose = createAndroidComposeRule<MainActivity>()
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
        compose.onNodeWithText("Map layers (lidar, topo, satellite)").performClick()
        compose.waitForIdle(); Thread.sleep(800)
        shot("4_layers")
        compose.onNodeWithText("Done").performClick()
        compose.waitForIdle()

        // the demo drone answers the flight buttons: hold to return home, and the button turns into Stop return home
        compose.onNodeWithText("Return home").performClick()
        compose.waitForIdle()
        // drive the test clock by hand so the one-second hold animation runs while the finger is down
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Hold to return home", useUnmergedTree = true).performTouchInput { down(center) }
        repeat(30) { compose.mainClock.advanceTimeBy(100) }
        runCatching { compose.onNodeWithText("Hold to return home", useUnmergedTree = true).performTouchInput { up() } }
        compose.mainClock.autoAdvance = true
        try {
            compose.waitUntil(8000) { compose.onAllNodesWithText("Stop return home", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            shot("5_failed_return_home")
            runCatching { compose.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).printToLog("DS-TREE") }
                .onFailure { android.util.Log.e("DS-TREE", "tree dump failed", it) }
            throw e
        }
        Thread.sleep(3000)
        shot("5_return_home")
        compose.onNodeWithText("Demo: return home", substring = true, useUnmergedTree = true).assertExists()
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
