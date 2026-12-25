package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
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
        try {
        check(app.settings.settings.value.arAirports && app.settings.settings.value.arZones) { "airports and DJI zones should start on" }
        compose.onNodeWithTag("ar-airports").performClick(); compose.waitForIdle()
        check(!app.settings.settings.value.arAirports) { "the Airports switch didn't turn airports off" }
        check(app.settings.settings.value.arZones && app.settings.settings.value.arPins) { "turning airports off changed another overlay" }
        compose.onNodeWithTag("ar-zones").performClick(); compose.waitForIdle()
        check(!app.settings.settings.value.arZones) { "the DJI fly zones switch didn't turn the zone drawing off" }
        check(app.settings.settings.value.arPins) { "turning zone drawing off changed the AR pins switch" }
        // with the zone drawing off, a DJI notice still comes up (frame 38): the switch only affects the drawing
        // the panel's X is an icon whose description is "Close"
        compose.onNodeWithContentDescription("Close").performClick(); compose.waitForIdle()
        Ds.demoDrone().sampleZoneWarning()
        compose.waitUntil(5_000) { tagged("zone-notice").isNotEmpty() || has("Take-off blocked", substring = true) }
        Ds.shot("ar2_notice_with_zone_drawing_off")
        } finally {
            // put both back for the other tests
            app.settings.update { it.copy(arAirports = true, arZones = true) }
        }
    }

    @Test fun videoViewSurveyAndCleanAndTiltAboveLevel() {
        launch()
        val app = Ds.app()
        try {
            openOverlays()
            compose.onNodeWithTag("video-view-SURVEY").performScrollTo().performClick(); compose.waitForIdle()
            check(app.settings.settings.value.videoView == "SURVEY") { "the Survey view chip didn't select the survey view" }
            compose.onNodeWithContentDescription("Close").performClick(); compose.waitForIdle()
            Ds.shot("ar4_survey_view")
            openOverlays()
            compose.onNodeWithTag("video-view-CLEAN").performScrollTo().performClick(); compose.waitForIdle()
            check(app.settings.settings.value.videoView == "CLEAN") { "the Clean view chip didn't select the clean view" }
            compose.onNodeWithContentDescription("Close").performClick(); compose.waitForIdle()
            Ds.shot("ar5_clean_view")
            // the demo gimbal goes above level now: level, then two taps up
            compose.onNodeWithContentDescription("Level the camera").performClick()
            compose.waitUntil(5_000) { (Ds.demoDrone().telemetry.value.gimbalPitchDeg ?: -1.0) == 0.0 }
            compose.onNodeWithContentDescription("Tilt camera up").performClick(); compose.waitForIdle()
            compose.waitUntil(5_000) { (Ds.demoDrone().telemetry.value.gimbalPitchDeg ?: 0.0) > 0.0 }
            check(Ds.demoDrone().telemetry.value.gimbalUpLimitDeg > 0.0) { "the demo gimbal reports no upward range" }
        } finally {
            app.settings.update { it.copy(videoView = "STANDARD") }
        }
    }

    @Test fun nearbyAirportListOpens() {
        launch()
        openOverlays()
        compose.onNodeWithTag("ar-airport-list").performScrollTo().performClick()
        compose.waitUntil(5_000) { tagged("airport-list").isNotEmpty() }
        compose.waitForIdle()
        Ds.shot("ar3_airport_list")
        // the bundled list must have been read (the overlays panel says so when it couldn't be)
        val d = Ds.app().airports.dataset.value
        check(d != null && d.total > 70_000) { "the bundled airport list wasn't read: ${d?.total} airports" }
    }
}
