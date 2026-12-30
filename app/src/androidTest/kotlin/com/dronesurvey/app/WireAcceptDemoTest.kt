@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import java.io.File
import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Code check finding 1 (issue 169): a mission file that flies under a power line on an estimated wire height never starts
 * on the file's word alone. The review asks the pilot to tick and type BYPASS on the phone, and asks again on each open.
 * Demo mode; nothing flies.
 */
@RunWith(AndroidJUnit4::class)
class WireAcceptDemoTest {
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

    /** Two spots either side of a 12 kV line, planned under an estimated lowest wire with the planner's bypass. */
    private fun underMission(home: LatLon): String {
        val a = Geo.fromEastNorth(home, 0.0, 20.0)
        val b = Geo.fromEastNorth(home, 0.0, 60.0)
        val c = Geo.fromEastNorth(home, 0.0, 40.0)
        val w = Geo.fromEastNorth(home, -40.0, 40.0)
        val e = Geo.fromEastNorth(home, 40.0, 40.0)
        fun f(d: Double) = String.format(Locale.US, "%.7f", d)
        return """{"format":"dronesurvey-mission","version":1,"name":"Under the wire","drone":"MAVIC_AIR_2","createdBy":"DroneSurvey Planner test",
            "takeoff":{"lat":${f(home.lat)},"lon":${f(home.lon)},"groundM":null},
            "settings":{"speedMps":2.0,"finishAction":"hover"},
            "route":[{"lat":${f(a.lat)},"lon":${f(a.lon)},"altM":5.0},{"lat":${f(b.lat)},"lon":${f(b.lon)},"altM":5.0}],
            "powerLines":[{"id":"osm:way/9","name":"Power line (12 kV)","pts":[{"lat":${f(w.lat)},"lon":${f(w.lon)}},{"lat":${f(e.lat)},"lon":${f(e.lon)}}],
              "topAglM":12.0,"topSource":"osm-default","bottomAglM":8.0,"bottomSource":"estimate","bottomTrust":"estimate",
              "crossings":[{"lat":${f(c.lat)},"lon":${f(c.lon)},"fromIndex":0,"toIndex":1,"plan":"under","clearanceM":3.0,"ok":true,
                "bottomMslM":8.0,"groundM":0.0,"droneMslM":5.0,"bypass":true,"underFromIndex":0,"underToIndex":1}]}]}"""
    }

    @Test fun anUnderPassOnAnEstimateNeedsThePilotsOwnAcceptance() {
        Thread.sleep(6000)
        val home = demoHome()
        Ds.app().missions.openText(underMission(home), "Under the wire.dsmission")
        compose.onNodeWithTag("top-missions").performClick(); idle()
        compose.waitUntil(10_000) { hasTag("wire-accept") }
        assertTrue(has("BYPASS: Spot 1 to spot 2 flies under Power line (12 kV)"))
        compose.onNodeWithTag("mission-start", useUnmergedTree = true).assertIsNotEnabled()
        var started = true
        compose.runOnUiThread { started = Ds.app().missions.start() }
        assertFalse("the route must not start before the phone's acceptance", started)
        compose.onNodeWithTag("wire-accept", useUnmergedTree = true).performScrollTo(); idle(400)
        shot("wire_1_accept_needed")

        // the sheet scrolls under its footer buttons: bring each control into view before touching it
        compose.onNodeWithTag("wire-accept-tick", useUnmergedTree = true).performScrollTo().performClick(); idle(300)
        compose.onNodeWithTag("wire-accept-button", useUnmergedTree = true).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("wire-accept-word", useUnmergedTree = true).performScrollTo().performTextInput("bypass"); idle(300)
        compose.onNodeWithTag("wire-accept-button", useUnmergedTree = true).performScrollTo(); idle(300)
        shot("wire_2_ticked_and_typed")
        compose.onNodeWithTag("wire-accept-button", useUnmergedTree = true).performClick(); idle()
        compose.waitUntil(5_000) { hasTag("wire-accepted") }
        compose.onNodeWithTag("mission-start", useUnmergedTree = true).assertIsEnabled()
        compose.onNodeWithTag("wire-accepted", useUnmergedTree = true).performScrollTo(); idle(400)
        shot("wire_3_accepted")

        // opening the mission again asks again
        Ds.app().missions.openText(underMission(home), "Under the wire.dsmission")
        compose.waitUntil(10_000) { hasTag("wire-accept") && !hasTag("wire-accepted") }
        compose.onNodeWithTag("mission-start", useUnmergedTree = true).assertIsNotEnabled()

        compose.runOnUiThread { Ds.app().missions.close() }
        idle(800)
    }
}
