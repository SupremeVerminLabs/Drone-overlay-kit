@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.mission.CoverageSheet
import com.dronesurvey.app.ui.mission.SwapSheet
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionFormat
import com.dronesurvey.core.MissionProgress
import com.dronesurvey.core.TakeoffState
import com.dronesurvey.core.Telemetry
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The battery swap walkthrough and coverage review (ui/mission/SwapUi.kt, MissionReviewUi.kt, pack 13 r2b 12-18), shown on
 * their own with synthetic telemetry. Nothing here reaches a drone: the last page only hands a spot to the callback.
 */
@RunWith(AndroidJUnit4::class)
class SwapWalkthroughTest {
    @get:Rule val compose = createComposeRule(MainEffects.context())

    private val home = LatLon(38.9071, -120.8388)
    // twelve photo spots in a line north of the takeoff (the file format, docs/MISSION_FORMAT.md)
    private val mission: Mission = MissionFormat.parse(buildString {
        append("""{"format":"dronesurvey-mission","version":1,"name":"Swap test","drone":"MAVIC_AIR_2",""")
        append(""""takeoff":{"lat":${home.lat},"lon":${home.lon},"groundM":800.0},"settings":{"speedMps":2.0},"route":[""")
        for (i in 0 until 12) {
            val p = Geo.fromEastNorth(home, 0.0, 10.0 * i)
            if (i > 0) append(',')
            append("""{"index":$i,"lat":${p.lat},"lon":${p.lon},"altM":40.0,"speedMps":2.0,"gimbalPitchDeg":-90.0,"actions":[{"type":"photo"}]}""")
        }
        append("]}")
    })
    private val key = "swap-test-key"
    // spots 1-8 counted except 4: one gap, resume at spot 9
    private val progress = MissionProgress(key, "Swap test", 12, ((0..7).toSet() - 3).associateWith { 1000L + it })
    private val landed = Telemetry(connected = true, stateFresh = true, batteryPct = 28, batterySerial = "OLD0001", gpsLevel = 4, satellites = 17,
        homeSet = true, home = home)

    /** A dark backdrop the size of the screen, like the flight shell behind a sheet, for the screenshots. */
    @Composable
    private fun Backdrop(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(Color(0xFF0B1016)).padding(horizontal = 24.dp, vertical = 12.dp)) { content() }
    }

    /** A text somewhere inside the node tagged [tag] (notes and rows don't merge their texts). */
    private fun textIn(tag: String, text: String) = compose.onNode(hasAnyAncestor(hasTestTag(tag)) and hasText(text, substring = true)).assertExists()

    @Test fun walksFromLandingToAReviewedStartSpot() {
        var t by mutableStateOf(landed.copy(flying = true, motorsOn = true))
        val started = AtomicInteger(-1)
        compose.setContent {
            Backdrop { SwapSheet(Modifier.width(720.dp), mission, key, progress, t, connected = true, grounded = !t.flying && !t.motorsOn, home = home, shift = null,
                takeoff = TakeoffState(), running = false, session = null,
                onStartFrom = { started.set(it) }, onShowRoute = {}, onBack = {}, onClose = {}) }
        }
        // in the air: step 1, progress saved, no flight control on the page
        compose.onNodeWithTag("swap-panel").assertIsDisplayed()
        textIn("swap-air", "In the air")
        compose.onNodeWithTag("swap-return-0").assertTextContains("Spot 8 counted last", substring = true)
        // landed: the page moves on to the swap (forward only), and the landed pack is kept
        t = landed
        compose.waitForIdle()
        compose.onNodeWithTag("swap-pack-seen").assertTextContains("Pack ending 0001 / 28%")
        compose.onNodeWithTag("swap-pack-state").assertTextContains("Waiting for the new pack")
        // powered off: waiting for the drone, never "landed" from a lost link
        t = Telemetry()
        compose.waitForIdle()
        compose.onNodeWithTag("swap-pack-state").assertTextContains("Waiting for the drone")
        // the new pack connects: the check page, with the new pack by serial
        t = landed.copy(batteryPct = 97, batterySerial = "NEW0002")
        compose.waitForIdle()
        compose.onNodeWithTag("swap-value-battery").assertTextContains("97% · pack ending 0002")
        compose.onNodeWithTag("swap-value-takeoff").assertTextContains("Unknown", substring = true)
        compose.onNodeWithTag("swap-gaps").assertTextContains("spot 4", substring = true)
        Ds.shot("swap-check")
        // the resume page: resume at spot 9; one spot again for overlap starts at 8
        compose.onNodeWithTag("swap-next").performClick()
        compose.onNodeWithTag("swap-headline").assertTextContains("Restart at spot 9")
        compose.onNodeWithTag("swap-overlap-1").performScrollTo().performClick()
        compose.onNodeWithTag("swap-headline").assertTextContains("Restart at spot 8")
        Ds.shot("swap-resume")
        compose.onNodeWithTag("swap-start").assertIsEnabled().performClick()
        assertEquals(7, started.get())
    }

    @Test fun startWaitsForTheGroundAndARunningRouteIsNotRestarted() {
        val started = AtomicInteger(-1)
        var grounded by mutableStateOf(false)
        compose.setContent {
            SwapSheet(Modifier.width(780.dp), mission, key, progress, telemetry = null, connected = true, grounded = grounded, home = null, shift = null,
                takeoff = TakeoffState(), running = false, session = null,
                onStartFrom = { started.set(it) }, onShowRoute = {}, onBack = {}, onClose = {})
        }
        // no telemetry passed: the coarse state only
        textIn("swap-air", "Not landed yet")
        repeat(4) { compose.onNodeWithTag("swap-next").performClick() }
        compose.onNodeWithTag("swap-start").assertIsNotEnabled()
        grounded = true
        compose.waitForIdle()
        compose.onNodeWithTag("swap-start").assertIsEnabled()
        assertEquals(-1, started.get())
    }

    @Test fun coverageShowsGapsAndStartsOnlyFromAGapSpot() {
        val started = AtomicInteger(-1)
        compose.setContent {
            Backdrop { CoverageSheet(Modifier.width(720.dp), mission, progress, canStart = true, onStartFrom = { started.set(it) }, onBack = {}, onClose = {}) }
        }
        compose.onNodeWithTag("coverage-headline").assertTextContains("7 of 12 spots counted · 1 gap")
        textIn("coverage-gap-0", "Spot 4 · not counted")
        compose.onNodeWithTag("coverage-note").assertTextContains("doesn't open the photo files", substring = true)
        Ds.shot("swap-coverage")
        compose.onNodeWithTag("coverage-gap-start-0").performScrollTo().performClick()
        assertEquals(3, started.get())
    }
}
