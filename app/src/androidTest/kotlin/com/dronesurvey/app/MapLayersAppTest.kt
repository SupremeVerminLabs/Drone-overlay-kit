@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.dronesurvey.app.data.SettingsStore
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.MapLayers
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

/**
 * Acceptance M01 (Astra pack 02) through the whole app in demo mode: backgrounds and lidar layers changed from the Map
 * layers panel, then the activity recreated and the app restarted from its saved settings. Checks the live MapLibre style
 * against the settings each time, and that the settings are saved.
 */
@RunWith(AndroidJUnit4::class)
class MapLayersAppTest {
    private val compose = createEmptyComposeRule(MainEffects.context())
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(compose)

    private var scenario: ActivityScenario<MainActivity>? = null
    private val problems = ArrayList<String>()

    @Before fun fresh() { Mk.resetApp() }
    @After fun tidy() { runCatching { scenario?.close() }; Mk.resetApp() }

    private fun has(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun launch(): ActivityScenario<MainActivity> {
        val s = ActivityScenario.launch(MainActivity::class.java)
        scenario = s
        compose.waitUntil(30_000) { Mk.appOrNull()?.source?.value is DemoDrone && has("DEMO") }
        compose.waitForIdle()
        return s
    }

    private fun mapView(s: ActivityScenario<MainActivity>): MapView {
        var v: MapView? = null
        compose.waitUntil(20_000) { s.onActivity { v = Mk.findMapView(it.window.decorView) }; v != null }
        return v!!
    }

    /** Waits (a little) for the style to show [where]'s settings, then records any mismatch. */
    private fun checkMap(where: String, map: MapLibreMap) {
        val m = Mk.app().settings.settings.value.map
        var last: List<String> = emptyList()
        val end = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < end) {
            compose.waitForIdle()
            last = MapStyleChecks.problems(where, Mk.layers(map), Mk.sourceIds(map), m.baseId, m.lidarOn)
            if (last.isEmpty()) return
            Thread.sleep(250)
        }
        problems += last
    }

    @Test fun m01_layersPanelChangesShowOnTheMapAndSurviveRecreateAndRestart() {
        Mk.seed("""{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:topo","footprint":true,"track":true,"kml":true,"follow":true}}""")
        var s = launch()
        var map = Mk.mapOf(mapView(s))
        Mk.loadedStyle(map)
        checkMap("app start", map)

        compose.onNodeWithText("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-layers").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Map layers").performClick(); compose.waitForIdle()
        // backgrounds, six changes through the panel
        val order = listOf("base:osm", "base:imagery", "base:opentopo", "base:topo", "base:osm", "base:imagery")
        for ((i, id) in order.withIndex()) {
            val label = MapLayers.byId(id)!!.label
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.waitForIdle()
            val now = Mk.app().settings.settings.value.map.baseId
            if (now != id) problems += "panel change ${i + 1}: tapped '$label' but the setting is $now"
            checkMap("panel change ${i + 1} ($id)", map)
        }
        // lidar: two on, one opacity change, one off again
        // the tab row scrolls with the panel body, so bring it back into view first (the base rows scrolled it away)
        compose.onNodeWithText("Lidar").performScrollTo().performClick(); compose.waitForIdle()
        runCatching { compose.waitUntil(5_000) { has("USGS 3DEP · US only · needs signal") } }
            .onFailure { runCatching { compose.onAllNodes(isRoot()).printToLog(Mk.TAG) } }
        val switches = compose.onAllNodes(isToggleable())
        val sliders = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        val nSw = switches.fetchSemanticsNodes().size; val nSl = sliders.fetchSemanticsNodes().size
        check(nSw == MapLayers.lidar.size && nSl == MapLayers.lidar.size) { "Lidar tab shows $nSw switches and $nSl sliders, expected ${MapLayers.lidar.size} of each" }
        val multi = MapLayers.lidar.indexOfFirst { it.id == "lidar:multi" }
        val slope = MapLayers.lidar.indexOfFirst { it.id == "lidar:slope" }
        switches[multi].performScrollTo().performClick(); compose.waitForIdle()
        switches[slope].performScrollTo().performClick(); compose.waitForIdle()
        checkMap("lidar multi + slope on", map)
        sliders[multi].performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(0.42f) }; compose.waitForIdle()
        checkMap("lidar multi opacity 42%", map)
        switches[slope].performScrollTo().performClick(); compose.waitForIdle()
        checkMap("lidar slope off", map)

        val chosen = Mk.app().settings.settings.value.map
        if (chosen.baseId != "base:imagery") problems += "after the panel changes the background is ${chosen.baseId}, expected base:imagery"
        if (chosen.lidarOn.keys != setOf("lidar:multi")) problems += "after the panel changes the lidar layers on are ${chosen.lidarOn.keys}, expected [lidar:multi]"
        val op = chosen.lidarOn["lidar:multi"]
        if (op == null || abs(op - 0.42f) > 0.01f) problems += "multi opacity is $op after setting 0.42"
        val saved = SettingsStore(Mk.ctx).settings.value.map
        if (saved != chosen) problems += "saved settings differ from the live ones: saved $saved, live $chosen"
        compose.onNodeWithContentDescription("Close").performClick(); compose.waitForIdle()
        Mk.shot("m01_after_panel")

        // activity recreated (as on a configuration change): a new MapView must come up with the same layers
        val before = mapView(s)
        s.recreate()
        compose.waitUntil(30_000) { has("DEMO") }
        val after = mapView(s)
        if (after === before) problems += "recreate kept the same MapView, so the recreate case wasn't exercised"
        map = Mk.mapOf(after)
        Mk.loadedStyle(map)
        if (Mk.app().settings.settings.value.map != chosen) problems += "after recreate the settings are ${Mk.app().settings.settings.value.map}, expected $chosen"
        checkMap("after recreate", map)

        // app restarted from saved settings (new AppState, as after the process is killed)
        s.close(); scenario = null
        Mk.resetApp()
        s = launch()
        if (Mk.app().settings.settings.value.map != chosen) problems += "after restart the settings are ${Mk.app().settings.settings.value.map}, expected $chosen"
        map = Mk.mapOf(mapView(s))
        Mk.loadedStyle(map)
        checkMap("after restart", map)
        Mk.shot("m01_after_restart")

        assertTrue("M01 (app) found ${problems.size} problem(s): " + problems.joinToString("  ||  "), problems.isEmpty())
    }
}
