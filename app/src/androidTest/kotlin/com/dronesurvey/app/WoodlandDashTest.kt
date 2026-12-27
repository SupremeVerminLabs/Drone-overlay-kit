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
        val all = compose.onAllNodesWithText("Resume").fetchSemanticsNodes()
        error("SVSDIAG2 n=${all.size} " + all.joinToString { "placed=${it.layoutInfo.isPlaced} att=${it.layoutInfo.isAttached} pos=${it.positionInRoot} size=${it.size} bounds=${it.boundsInRoot} win=${it.boundsInWindow} tag=${it.config}" })
        compose.onNodeWithText("Save pin").assertDoesNotExist()
        compose.onNodeWithTag("telemetry-strip").assertIsDisplayed()
        compose.onNodeWithText("Resume").performClick()
        compose.onNodeWithTag("video-view-STANDARD").performClick()
        compose.onNodeWithTag("woodland-scope").assertDoesNotExist()
        compose.onNodeWithTag("flight-details").performClick()
        compose.onNodeWithText("Flight status").assertIsDisplayed()
    }
}
