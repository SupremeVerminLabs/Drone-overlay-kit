@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.SurfaceReview
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * An above-obstacles mission from the Windows planner (docs/MISSION_FORMAT.md, "Above-obstacles heights"), in demo mode:
 * the review shows the height above treetops, each source with its age, the old-lidar and assumed-height cautions and
 * the limits line. The heights flown are the file's altM, unchanged. Nothing flies.
 */
@RunWith(AndroidJUnit4::class)
class SurfaceMissionDemoTest {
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
    private val compose = createAndroidComposeRule<MainActivity>(MainEffects.context())
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(setup).around(compose)

    private fun shot(name: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/ds_$name.png").close()
        Thread.sleep(1500)
    }
    private fun idle(ms: Long = 600) { compose.waitForIdle(); Thread.sleep(ms) }
    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun demoHome(): LatLon {
        compose.waitUntil(15_000) { Ds.app().telemetry.value.let { (it.home ?: it.position) != null } }
        val t = Ds.app().telemetry.value
        return (t.home ?: t.position)!!
    }

    /** Two spots at the demo home, planned 10 m above 2018 lidar, one spot with no lidar (assumed 40 m). */
    private fun obstacleMission(home: LatLon): String {
        val a = Geo.fromEastNorth(home, 0.0, 20.0)
        val b = Geo.fromEastNorth(home, 20.0, 30.0)
        fun f(d: Double) = String.format(Locale.US, "%.7f", d)
        return """{"format":"dronesurvey-mission","version":1,"name":"Above the trees","drone":"MAVIC_AIR_2","createdBy":"DroneSurvey Planner test",
            "takeoff":{"lat":${f(home.lat)},"lon":${f(home.lon)},"groundM":null},
            "settings":{"speedMps":2.0,"terrainFollow":true,"finishAction":"hover","heightMode":"obstacles","surfaceClearanceM":10,"surfaceBufferM":10,
              "surfaceGrowthMPerYear":0.5,"surfaceAssumeUnknownM":40,"surfaceSources":[
                {"id":"lidar:CA_X_2018","kind":"lidar","label":"USGS 3DEP lidar, CA_X_2018","year":2018,"share":0.8},
                {"id":"assumed","kind":"assumed","label":"Assumed 40 m tall where no lidar exists","year":null,"share":0.2}]},
            "route":[
              {"lat":${f(a.lat)},"lon":${f(a.lon)},"altM":38.0,"speedMps":2.0,"gimbalPitchDeg":-90.0,"actions":[{"type":"photo"}],"surfaceM":28.0,"surfaceSource":"lidar:CA_X_2018"},
              {"lat":${f(b.lat)},"lon":${f(b.lon)},"altM":50.0,"speedMps":2.0,"gimbalPitchDeg":-90.0,"actions":[{"type":"photo"}],"surfaceM":null,"surfaceSource":"assumed"}]}"""
    }

    @Test fun aboveObstaclesMissionShowsItsHeightSourcesAndLimits() {
        Thread.sleep(6000)
        val home = demoHome()
        Ds.app().missions.openText(obstacleMission(home), "Above the trees.dsmission")
        compose.onNodeWithTag("top-missions").performClick(); idle()
        compose.waitUntil(10_000) { hasTag("plan-surface") }
        idle(800)
        compose.onNodeWithTag("plan-surface", useUnmergedTree = true).performScrollTo(); idle(400)
        shot("s1_surface_review")

        assertTrue(has("Height: 33 ft above treetops and buildings (lidar, assumed heights)"))
        assertTrue(has("USGS 3DEP lidar, CA_X_2018 (2018,"))
        assertTrue("the assumed height must be marked unknown", has("Unknown · Assumed 131 ft tall where no lidar exists"))
        assertTrue(has("Unknown · 1 spot has no lidar height"))
        assertTrue("old lidar caution", has("years old. The planner added about 2 ft a year"))
        assertTrue(has(SurfaceReview.LIMITS_TEXT))
        // the heights flown are the file's, unchanged
        assertEquals("164 ft", compose.onAllNodesWithTag("plan-highest", useUnmergedTree = true).fetchSemanticsNodes().first()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text })

        compose.runOnUiThread { Ds.app().missions.close() }
        idle(800)
    }
}
