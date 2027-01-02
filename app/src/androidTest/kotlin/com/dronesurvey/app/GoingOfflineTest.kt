@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.dronesurvey.app.data.Elevation
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.GeoBox
import com.dronesurvey.core.LatLon
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Going offline (Menu): the tab opens with its area map, choices and estimate; and, with the emulator online, a small area
 * really downloads (lidar tiles through MapLibre, raw 1 m heights from USGS), its ground height is then answered with the
 * network switched off, and Delete removes it.
 */
@RunWith(AndroidJUnit4::class)
class GoingOfflineTest {
    private val compose = createEmptyComposeRule(MainEffects.context())
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(compose)

    private var scenario: ActivityScenario<MainActivity>? = null
    // about 300 m square near Georgetown, California (away from the point the other height tests use)
    private val box = GeoBox(38.9000, -120.8500, 38.9027, -120.8465)

    @Before fun fresh() { Mk.resetApp() }

    @After fun tidy() {
        Mk.goOnline()
        runCatching { Mk.appOrNull()?.let { a -> Mk.instr.runOnMainSync { a.offline.stopAll(); a.offline.maps.areas.value.forEach { a.offline.maps.delete(it.regionId) } }; a.offline.heights.areas.value.forEach { a.offline.heights.delete(it.id) } } }
        runCatching { scenario?.close() }
        Mk.resetApp()
    }

    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun launch() {
        Mk.seed("""{"safetyOk":true,"demo":true,"ar":true,"sun":false,"freeRemote":true,"map":{"base":"base:topo","footprint":true,"track":true,"kml":true,"follow":true}}""")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(30_000) { Mk.appOrNull()?.source?.value is DemoDrone && has("DEMO") }
        compose.waitForIdle()
    }

    @Test fun o01_tabOpensFromTheMenuWithEstimateAndRules() {
        launch()
        compose.onNodeWithText("Menu", useUnmergedTree = true).performClick()
        // Going offline is in the Layers group
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("menu-cat-layers")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(androidx.compose.ui.test.hasTestTag("menu-cat-layers")).performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { has("Going offline") }
        compose.onNodeWithText("Going offline", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitUntil(10_000) { has("Download this area") }
        // the area frame reports its size once the map has settled, and the estimate follows
        compose.waitUntil(20_000) { has("map pieces") }
        Mk.shot("offline_tab")
        assertTrue("estimate shown", has("free"))
        // the size and Download sit under every tab; backgrounds and detail have tabs of their own
        compose.onNode(androidx.compose.ui.test.hasTestTag("offline-tab-1"), useUnmergedTree = true).performClick(); compose.waitForIdle()
        assertTrue("OpenStreetMap is listed as not allowed", has("OpenStreetMap's tile rules"))
        compose.onNode(androidx.compose.ui.test.hasTestTag("offline-tab-2"), useUnmergedTree = true).performClick(); compose.waitForIdle()
        assertTrue("full lidar detail is the default", has("full lidar"))
        assertTrue("the size stays under the tabs", has("map pieces"))
        Mk.log("O01 passed")
    }

    @Test fun o02_smallAreaDownloadsAndAnswersHeightsOffline() {
        assumeTrue("USGS not reachable from this emulator; the download test needs it", Mk.online())
        launch()
        val app = Mk.app()
        var startError: String? = null
        Mk.instr.runOnMainSync { app.offline.start("test area", box, listOf("lidar:multi"), 15, 16, saveHeights = true, savePins = false) { startError = it } }
        assertEquals(null, startError)
        val end = System.currentTimeMillis() + 240_000
        while (System.currentTimeMillis() < end) {
            val maps = app.offline.maps.areas.value
            val w = app.offline.work.value
            if (maps.isNotEmpty() && maps.all { it.complete } && w != null && !w.running) break
            Thread.sleep(1000)
        }
        val area = app.offline.maps.areas.value.single()
        Mk.log("O02 tiles: done ${area.done} of ${area.required}, ${area.bytes} bytes, complete ${area.complete}, error ${area.error}; heights: ${app.offline.work.value}")
        assertTrue("map tiles complete: $area", area.complete && area.bytes > 0)
        val h = app.offline.heights.areas.value.single()
        assertTrue("heights complete: ${app.offline.work.value?.text}", h.complete)
        assertTrue(File(Mk.ctx.filesDir, "offline-heights/${h.id}").listFiles()!!.any { it.name.endsWith(".f32") && it.length() > 100_000 })

        // with no network at all, the ground height in the saved area still comes back, from the phone
        assertTrue("could not take the emulator off-line", Mk.goOffline())
        val e = Elevation(Mk.ctx, app.offlineHeights)
        val ground = runBlocking { e.height(box.centre) }
        Mk.log("O02 offline ground height at the centre: $ground")
        assertNotNull("saved heights answer offline", ground)
        assertTrue("a sensible height for Georgetown, CA: $ground", ground!! in 300.0..1500.0)
        Mk.goOnline()

        // Delete removes both
        Mk.instr.runOnMainSync { app.offline.maps.delete(area.regionId) }
        app.offline.heights.delete(h.id)
        assertTrue(app.offline.maps.areas.value.isEmpty())
        assertTrue(!File(Mk.ctx.filesDir, "offline-heights/${h.id}").exists())
        Mk.log("O02 passed")
    }
}
