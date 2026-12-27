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
        compose.waitUntil(8000) { has("SIM ", true) }
        compose.onNodeWithText("Inspect").performClick()
        compose.waitForIdle()
        fun at(n: SemanticsNodeInteraction) = n.fetchSemanticsNode().let { "${it.positionInRoot} ${it.size}" }
        error("SVSDIAG scope=" + at(compose.onNodeWithTag("woodland-scope")) + " resume=" + at(compose.onNodeWithText("Resume", useUnmergedTree = true)) +
            " demo=" + at(compose.onNodeWithText("Demo", useUnmergedTree = true)) + " root=" + at(compose.onAllNodes(isRoot()).onFirst()))
        compose.onNodeWithText("Save pin").assertDoesNotExist()
        compose.onNodeWithTag("telemetry-strip").assertIsDisplayed()
        compose.onNodeWithText("Resume").performClick()
        compose.onNodeWithTag("video-view-STANDARD").performClick()
        compose.onNodeWithTag("woodland-scope").assertDoesNotExist()
        compose.onNodeWithTag("flight-details").performClick()
        compose.onNodeWithText("Flight status").assertIsDisplayed()
    }
}
