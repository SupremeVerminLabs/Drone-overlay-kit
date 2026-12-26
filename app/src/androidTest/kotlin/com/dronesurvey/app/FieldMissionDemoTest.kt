package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.dronesurvey.app.fork.FieldTap
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Feature fork, field missions, in demo mode: Menu › New mission › Waypoint mission, three points on the map (given to the
 * builder as map taps), Done, then Review now opens the mission in the same review as a planner file. A mission whose takeoff
 * is far from the drone shows the takeoff decision, and "Fly to the first spot by hand first" puts the live readout up.
 * Nothing flies.
 */
@RunWith(AndroidJUnit4::class)
class FieldMissionDemoTest {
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
    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The demo drone's home (or position), where the demo mission is built. */
    private fun demoHome(): LatLon {
        compose.waitUntil(15_000) { Ds.app().telemetry.value.let { (it.home ?: it.position) != null } }
        val t = Ds.app().telemetry.value
        return (t.home ?: t.position)!!
    }

    private fun openBuilder() {
        // the app (and so the builder) lives as long as the test process: start from the four modes, with no mission open
        compose.runOnUiThread { Ds.app().fieldMissions.reset(); runCatching { Ds.app().scan.end() }; Ds.app().missions.close() }
        idle(400)
        compose.onNodeWithText("Menu").performClick(); idle(400)
        // pack 07 menu: missions are under Tools (and on the top bar's Missions button)
        compose.onNodeWithTag("menu-cat-tools").performClick(); idle(200)
        compose.onNodeWithTag("menu-new-mission", useUnmergedTree = true).performScrollTo().performClick(); idle()
        compose.onNodeWithTag("field-panel").assertExists()
    }

    /** Map taps for the builder (the map itself is a native view; this is what its tap listener hands over). */
    private fun tapMap(vararg points: LatLon) {
        compose.runOnUiThread { for (p in points) Ds.app().fieldMissions.onMapTap(p) }
        idle(300)
    }

    @Test fun makesAWaypointMissionAndReachesTheReview() {
        Thread.sleep(6000)
        val home = demoHome()
        openBuilder()
        shot("f1_builder_modes")
        compose.onNodeWithTag("field-mode-waypoints", useUnmergedTree = true).performClick(); idle(1500)
        // the builder steps aside for the map; its bar says what a tap does
        compose.onNodeWithTag("field-tap-bar", useUnmergedTree = true).assertExists()
        val f = Ds.app().fieldMissions
        // the takeoff exactly at the demo drone's home (the default may be the phone's position): the builder's own
        // "use the drone's home" button, since a map tap can land a few metres off and the takeoff check is strict
        compose.runOnUiThread { f.useDrone(forPin = false); f.startTapping(FieldTap.POINTS) }
        idle(500)
        assertEquals(FieldTap.POINTS, f.tap.value)
        tapMap(Geo.fromEastNorth(home, 0.0, 20.0), Geo.fromEastNorth(home, 20.0, 20.0), Geo.fromEastNorth(home, 20.0, 40.0))
        compose.waitUntil(5_000) { has("3 points") }
        shot("f2_builder_tapping")
        compose.onNodeWithTag("field-tap-done", useUnmergedTree = true).performClick(); idle(1500)
        compose.onNodeWithTag("field-panel").assertExists()
        compose.waitUntil(5_000) { hasTag("field-summary") }
        // three tapped points plus the safe start climb straight above the takeoff (on by default)
        assertTrue("the route summary should count 4 spots and 3 photos", has("4 spots · 3 photos"))
        assertTrue("the safe start note should show", has("Safe start: the drone climbs straight up"))
        shot("f3_builder_route")

        compose.onNodeWithTag("field-review", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { hasTag("mission-panel") && has("Waypoint mission") }
        idle(800)
        shot("f4_field_review")
        val missing = listOf("4 · 3 photos", "DroneSurvey app").filterNot { has(it) }
        assertTrue("The review is missing: $missing", missing.isEmpty())
        // planned at the demo drone's home: no takeoff decision
        if (hasTag("takeoff-decision")) {
            val app = Ds.app()
            val t = app.telemetry.value
            val m = app.missions.open.value?.mission
            val msg = compose.onAllNodesWithTag("takeoff-message", useUnmergedTree = true).fetchSemanticsNodes()
                .flatMap { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text } }
            throw AssertionError("unexpected takeoff decision: $msg; choice ${app.missions.takeoff.value}; shift ${app.missions.shift.value}; " +
                "home ${t.home} set ${t.homeSet}; flying ${t.flying}; planned takeoff ${m?.takeoff}; draft takeoff ${f.draft.value.takeoff}")
        }

        compose.runOnUiThread { Ds.app().missions.close(); Ds.app().fieldMissions.reset() }
        idle(800)
    }

    @Test fun aFarTakeoffAsksForTheTakeoffDecision() {
        Thread.sleep(6000)
        val home = demoHome()
        openBuilder()
        compose.onNodeWithTag("field-mode-waypoints", useUnmergedTree = true).performClick(); idle(1500)
        val f = Ds.app().fieldMissions
        // the takeoff 60 m away from where the demo drone is
        compose.runOnUiThread { f.startTapping(FieldTap.TAKEOFF) }
        tapMap(Geo.fromEastNorth(home, 60.0, 0.0))
        compose.runOnUiThread { f.startTapping(FieldTap.POINTS) }
        tapMap(Geo.fromEastNorth(home, 60.0, 20.0), Geo.fromEastNorth(home, 40.0, 30.0))
        compose.onNodeWithTag("field-tap-done", useUnmergedTree = true).performClick(); idle(1500)
        compose.waitUntil(5_000) { hasTag("field-summary") }
        compose.onNodeWithTag("field-review", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { hasTag("mission-panel") && hasTag("takeoff-decision") }
        idle(800)
        shot("f5_takeoff_decision")
        assertTrue(has("The drone isn't where this mission expects to take off"))
        assertTrue(has("manually override this safety check"))
        assertTrue(hasTag("takeoff-override"))
        // automated legs are refused until a choice is made
        assertTrue(Ds.app().missions.takeoff.value.choice == com.dronesurvey.core.TakeoffChoice.NONE)

        compose.onNodeWithTag("takeoff-fly-first", useUnmergedTree = true).performScrollTo().performClick(); idle(1500)
        compose.onNodeWithTag("takeoff-readout", useUnmergedTree = true).assertExists()
        assertTrue(has("Spot 1:") || has("Waiting for the drone's position"))
        shot("f6_fly_to_first")

        compose.runOnUiThread { Ds.app().missions.close(); Ds.app().fieldMissions.reset() }
        idle(800)
    }
}
