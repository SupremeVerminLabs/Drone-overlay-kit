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
        compose.onNodeWithTag("menu-cat-camera").performClick(); compose.waitForIdle()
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

    // pack 07: the view switch is in the bottom row (one tap each); Clean is explained once, keeps the flight actions, the
    // warnings, battery and REC, and a tap on the left half of the picture goes back to Standard (right half: Survey)
    @Test fun videoViewSurveyAndCleanAndTiltAboveLevel() {
        launch()
        val app = Ds.app()
        try {
            compose.onNodeWithTag("video-view-SURVEY").performClick(); compose.waitForIdle()
            check(app.settings.settings.value.videoView == "SURVEY") { "the Survey segment didn't select the survey view" }
            Ds.shot("ar4_survey_view")
            compose.onNodeWithTag("video-view-CLEAN").performClick(); compose.waitForIdle()
            // the first time, the way back is explained before Clean opens
            compose.waitUntil(5_000) { tagged("clean-explain-ok").isNotEmpty() }
            check(app.settings.settings.value.videoView == "SURVEY") { "Clean opened before its explanation was confirmed" }
            Ds.shot("ar5a_clean_explained")
            compose.onNodeWithTag("clean-explain-ok").performClick(); compose.waitForIdle()
            check(app.settings.settings.value.videoView == "CLEAN") { "confirming the explanation didn't select the clean view" }
            Ds.shot("ar5_clean_view")
            // Clean: no rail, no bottom row, no top bar; flight actions, battery and the demo marking stay
            check(tagged("view-switch").isEmpty() && tagged("zoom-bar").isEmpty() && tagged("tilt-scale").isEmpty()) { "Clean still shows the view switch, zoom or tilt" }
            check(has("Land") || has("Take off")) { "Clean hides the flight actions" }
            check(tagged("clean-status").isNotEmpty()) { "Clean hides the battery" }
            check(has("DEMO / SIMULATED FLIGHT")) { "Clean hides the demo marking" }
            // the left half of the picture goes back to Standard; nothing is sent to the drone
            compose.onNodeWithTag("clean-exit-left").performClick(); compose.waitForIdle()
            check(app.settings.settings.value.videoView == "STANDARD") { "a tap on the left half didn't go back to Standard" }
            // second time: straight in, and the right half goes to Survey
            compose.onNodeWithTag("video-view-CLEAN").performClick(); compose.waitForIdle()
            check(app.settings.settings.value.videoView == "CLEAN") { "Clean wasn't direct the second time" }
            compose.onNodeWithTag("clean-exit-right").performClick(); compose.waitForIdle()
            check(app.settings.settings.value.videoView == "SURVEY") { "a tap on the right half didn't go to Survey" }
            compose.onNodeWithTag("video-view-STANDARD").performClick(); compose.waitForIdle()
            // the demo gimbal goes above level now: level, then two taps up; the tilt scale shows the value
            compose.onNodeWithContentDescription("Level the camera").performClick()
            compose.waitUntil(5_000) { (Ds.demoDrone().telemetry.value.gimbalPitchDeg ?: -1.0) == 0.0 }
            compose.onNodeWithContentDescription("Tilt camera up").performClick(); compose.waitForIdle()
            compose.waitUntil(5_000) { (Ds.demoDrone().telemetry.value.gimbalPitchDeg ?: 0.0) > 0.0 }
            check(Ds.demoDrone().telemetry.value.gimbalUpLimitDeg > 0.0) { "the demo gimbal reports no upward range" }
            compose.waitForIdle()
            check(tagged("tilt-zero").isNotEmpty()) { "the tilt scale has no zero mark" }
            Ds.shot("ar6_tilt_above_level")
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

    // the synthetic view (docs/SYNTHETIC_VIEW.md): picked in Camera overlays, says it is drawn from map data, steps its strength
    // with a tap on its label, and shows on the Survey segment as "Fog". Drawing only: nothing is sent to the demo drone.
    @Test fun syntheticViewFromCameraOverlays() {
        launch()
        val app = Ds.app()
        try {
            openOverlays()
            compose.onNodeWithTag("ar-synthetic").performClick(); compose.waitForIdle()
            check(app.settings.settings.value.videoView == "SYNTHETIC") { "the Synthetic ground switch didn't select the synthetic view" }
            check(tagged("ar-synthetic-strength").isNotEmpty()) { "the strength row didn't show with the synthetic view on" }
            compose.onNodeWithContentDescription("Close").performClick(); compose.waitForIdle()
            compose.waitUntil(10_000) { tagged("synthetic-label").isNotEmpty() }
            check(has("drawn from map data, not the camera", substring = true)) { "the synthetic view doesn't say it is drawn from map data" }
            check(has("Fog")) { "the view switch doesn't show the synthetic view on its Survey segment" }
            Ds.shot("ar8_synthetic_view")
            compose.onNodeWithTag("synthetic-label").performClick(); compose.waitForIdle()
            check(app.settings.settings.value.syntheticOpacity == 100) { "a tap on the label didn't step from 70% to Full (now ${app.settings.settings.value.syntheticOpacity})" }
            compose.waitForIdle()
            Ds.shot("ar9_synthetic_full")
            compose.onNodeWithTag("video-view-STANDARD").performClick(); compose.waitForIdle()
            check(app.settings.settings.value.videoView == "STANDARD") { "Fly didn't leave the synthetic view" }
            check(tagged("synthetic-label").isEmpty()) { "the synthetic label stayed after leaving the view" }
        } finally {
            app.settings.update { it.copy(videoView = "STANDARD", syntheticOpacity = 70) }
        }
        assertNoProblems("syntheticViewFromCameraOverlays")
    }
}
