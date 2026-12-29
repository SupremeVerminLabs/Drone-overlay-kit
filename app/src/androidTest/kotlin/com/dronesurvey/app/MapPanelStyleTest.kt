@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.data.MapSettings
import com.dronesurvey.app.ui.MapPanel
import com.dronesurvey.core.CameraFov
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.DemoFlight
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FootprintCalc
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.maps.Style

/**
 * Acceptance M01 (Astra pack 02) on the real MapPanel composable: the background is switched 7 times and lidar layers go on,
 * off and change opacity, and the live MapLibre style is read after every change. The style must never reload, every
 * custom layer must stay there exactly once above the pictures, and the layers shown must be exactly the settings.
 * Map tiles are not needed (and not checked); the style is local JSON.
 */
@RunWith(AndroidJUnit4::class)
class MapPanelStyleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(MainEffects.context())

    @Test fun m01_repeatedBaseChangesKeepCustomLayersOnceAndApplySettings() {
        val center = LatLon(38.9071, -120.8388)
        val t = DemoFlight(center).at(10.0)
        val fov = CameraFov.of(DroneModel.MINI_2, CameraMode.VIDEO)
        val fp = t.cameraPose()?.let { FootprintCalc.compute(it, fov) }
        val track = listOf(center, Geo.fromEastNorth(center, 30.0, 40.0), t.position!!)
        var settings by mutableStateOf(MapSettings(baseId = "base:topo"))
        compose.setContent { MapPanel(Modifier.fillMaxSize(), settings, t, fp, track, emptyList(), onUserMovedMap = {}) }
        compose.waitForIdle()

        var mapView: org.maplibre.android.maps.MapView? = null
        compose.waitUntil(20_000) { compose.runOnUiThread { mapView = Mk.findMapView(compose.activity.window.decorView) }; mapView != null }
        val map = Mk.mapOf(mapView!!)
        val first: Style = Mk.loadedStyle(map)
        val reloads = AtomicInteger()
        Mk.instr.runOnMainSync { mapView!!.addOnDidFinishLoadingStyleListener { reloads.incrementAndGet() } }
        // MapPanel switches the first background on once its own style callback has run
        compose.waitUntil(10_000) { Mk.layers(map).firstOrNull { it.id == "base:topo" }?.visible == true }

        val problems = ArrayList<String>()
        problems += MapStyleChecks.problems("start", Mk.layers(map), Mk.sourceIds(map), settings.baseId, settings.lidarOn)
        val steps = listOf(
            MapSettings(baseId = "base:osm"),
            MapSettings(baseId = "base:imagery", lidarOn = mapOf("lidar:multi" to 0.42f)),
            MapSettings(baseId = "base:opentopo", lidarOn = mapOf("lidar:multi" to 0.42f, "lidar:slope" to 0.8f)),
            MapSettings(baseId = "base:topo", lidarOn = mapOf("lidar:multi" to 0.42f)),
            MapSettings(baseId = "base:osm", lidarOn = mapOf("lidar:multi" to 0.42f, "lidar:c10" to 1f, "lidar:coverage" to 0.35f)),
            MapSettings(baseId = "base:imagery", lidarOn = mapOf("lidar:multi" to 0.7f, "lidar:c10" to 1f)),
            MapSettings(baseId = "base:opentopo", lidarOn = mapOf("lidar:multi" to 0.7f, "lidar:c10" to 1f)),
        )
        for ((i, s) in steps.withIndex()) {
            compose.runOnIdle { settings = s }
            compose.waitForIdle()
            Thread.sleep(150)
            problems += MapStyleChecks.problems("step ${i + 1} (${s.baseId} ${s.lidarOn})", Mk.layers(map), Mk.sourceIds(map), s.baseId, s.lidarOn)
        }
        var same = false
        Mk.instr.runOnMainSync { same = map.style === first }
        if (!same) problems += "the Style object changed during layer changes (the style was reloaded)"
        if (reloads.get() != 0) problems += "the style finished loading ${reloads.get()} more time(s) during layer changes; it should load once"
        Mk.log("M01 hosted: final layers " + Mk.layers(map).joinToString { "${it.id}:${if (it.visible) "on" else "off"}:${it.rasterOpacity ?: ""}" })
        assertTrue("M01 (MapPanel) found ${problems.size} problem(s): " + problems.joinToString("  ||  "), problems.isEmpty())
    }
}
