@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.dronesurvey.app.drone.DemoDrone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView

/**
 * Before/after pictures for the sharp satellite background, on the owner's test phones' screen (OnePlus Nord and Galaxy S20 FE:
 * both 2400 x 1080 px at 420 dpi). Demo mode, map full screen, the demo area at zoom 17 and 18.5, first with USGS's quick
 * tiles (cached only to zoom 16, stretched beyond) and then with the sharp NAIP layer: ds_sat_<layer>_z<zoom>.png.
 * Checks only that each background is the one shown; the pictures need the emulator's internet and are for people to look at.
 */
@RunWith(AndroidJUnit4::class)
class SatelliteSharpnessTest {
    private val compose = createEmptyComposeRule(MainEffects.context())
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(compose)

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before fun fresh() { Mk.resetApp() }
    @After fun tidy() { runCatching { scenario?.close() }; Mk.resetApp() }

    @Test fun sharpSatelliteBeforeAndAfterOnTheTestPhones() {
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Mk.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Mk.shell("wm density"))?.groupValues?.get(1)
        val problems = ArrayList<String>()
        try {
            Mk.shell("wm size 1080x2400"); Mk.shell("wm density 420"); Thread.sleep(2000)
            Mk.seed("""{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:imageryFast","footprint":false,"track":false,"kml":true,"follow":false}}""")
            val s = ActivityScenario.launch(MainActivity::class.java).also { scenario = it }
            compose.waitUntil(30_000) { Mk.appOrNull()?.source?.value is DemoDrone && compose.onAllNodesWithText("DEMO").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("pip-map", useUnmergedTree = true).performClick(); compose.waitForIdle()
            var view: MapView? = null
            compose.waitUntil(20_000) { s.onActivity { view = Mk.findMapView(it.window.decorView) }; view != null }
            val map = Mk.mapOf(view!!)
            Mk.loadedStyle(map)
            Mk.log("satellite shots: online=${Mk.online()}")
            val spot = LatLng(38.9071, -120.8388)   // the demo area (Georgetown, CA), not anyone's home
            for (base in listOf("base:imageryFast", "base:imagery")) {
                Mk.app().settings.update { it.copy(map = it.map.copy(baseId = base, follow = false)) }
                compose.waitForIdle()
                for (z in listOf(17.0, 18.5)) {
                    val idle = CountDownLatch(1)
                    Mk.instr.runOnMainSync {
                        view!!.addOnDidBecomeIdleListener { idle.countDown() }
                        map.moveCamera(CameraUpdateFactory.newLatLngZoom(spot, z))
                    }
                    val loaded = idle.await(30, TimeUnit.SECONDS)
                    Thread.sleep(1500)
                    val name = "sat_${base.removePrefix("base:")}_z${z.toString().replace('.', '_')}"
                    Mk.log("satellite shots: $name map idle=$loaded")
                    Mk.shot(name)
                }
                val m = Mk.app().settings.settings.value.map
                problems += MapStyleChecks.problems("satellite $base", Mk.layers(map), Mk.sourceIds(map), m.baseId, m.lidarOn)
            }
        } finally {
            runCatching { scenario?.close() }; scenario = null
            Mk.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Mk.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        assertTrue("satellite shots found ${problems.size} problem(s): " + problems.joinToString("  ||  "), problems.isEmpty())
    }
}
