package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pack 06 camera overlays: the Camera overlays panel (frame 08), its independent airport and DJI-zone switches, the nearby
 * airport list (frame 31), and that switching the zone drawing off leaves DJI's warnings alone (frame 38). Demo mode only.
 */
@RunWith(AndroidJUnit4::class)
class ArOverlaysAppTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()

    private fun openOverlays() {
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-ar-layers").performScrollTo().performClick()
        compose.waitUntil(5_000) { tagged("ar-layers").isNotEmpty() }
    }

    @Test fun overlaySwitchesAreIndependentAndSaved() {
        launch()
        openOverlays()
        Ds.shot("ar1_overlays_panel")
        val app = Ds.app()
        check(app.settings.settings.value.arAirports && app.settings.settings.value.arZones) { "airports and DJI zones should start on" }
        compose.onNodeWithTag("ar-airports").performClick(); compose.waitForIdle()
        check(!app.settings.settings.value.arAirports) { "the Airports switch didn't turn airports off" }
        check(app.settings.settings.value.arZones && app.settings.settings.value.arPins) { "turning airports off changed another overlay" }
        compose.onNodeWithTag("ar-zones").performClick(); compose.waitForIdle()
        check(!app.settings.settings.value.arZones) { "the DJI fly zones switch didn't turn the zone drawing off" }
        check(app.settings.settings.value.arPins) { "turning zone drawing off changed the AR pins switch" }
        // with the zone drawing off, a DJI notice still comes up (frame 38): the switch only affects the drawing
        button("Close").performClick(); compose.waitForIdle()
        Ds.demoDrone().sampleZoneWarning()
        compose.waitUntil(5_000) { tagged("zone-notice").isNotEmpty() || has("Take-off blocked", substring = true) }
        Ds.shot("ar2_notice_with_zone_drawing_off")
        // put both back
        app.settings.update { it.copy(arAirports = true, arZones = true) }
    }

    @Test fun nearbyAirportListOpens() {
        launch()
        openOverlays()
        compose.onNodeWithTag("ar-airport-list").performScrollTo().performClick()
        compose.waitUntil(5_000) { tagged("airport-list").isNotEmpty() }
        compose.waitForIdle()
        Ds.shot("ar3_airport_list")
    }
}
