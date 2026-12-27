package com.dronesurvey.app

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WoodlandDashTest : DemoAppTestBase() {
    @Test fun inspectUsesOnlyDemoTerrainAndKeepsFlightActions() {
        launch()
        compose.onNodeWithTag("video-view-SVS").performClick()
        compose.onNodeWithTag("woodland-scope").assertIsDisplayed()
        compose.waitUntil(30_000) { has("SIM ", true) }
        compose.onNodeWithText("Inspect").performClick()
        compose.onNodeWithText("Resume", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Save pin", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("telemetry-strip").assertIsDisplayed()
        compose.onNodeWithText("Resume", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("video-view-STANDARD").performClick()
        compose.onNodeWithTag("woodland-scope").assertDoesNotExist()
        compose.onNodeWithTag("flight-details").performClick()
        compose.onNodeWithText("Flight status").assertIsDisplayed()
    }
}
