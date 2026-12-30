package com.dronesurvey.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
        val t0 = System.currentTimeMillis()
        // wait for a ground sample to inspect (Inspect turns on), not for the live "SIM ..." title: that shows only while the
        // sample is within 5 m of the demo drone (0.6 s at 8 m/s), and on the CI emulator this screen takes 0.25-3 s per idle
        // frame (PR 200), so the title came and went between reads and the wait passed only sometimes
        runCatching { compose.waitUntil(30_000) { runCatching { compose.onNodeWithText("Inspect").assertIsEnabled() }.isSuccess } }.onSuccess {
            Ds.log("woodland: Inspect ready after ${System.currentTimeMillis() - t0} ms")
        }.onFailure {
            val shown = compose.onAllNodes(hasAnyAncestor(hasTestTag("woodland-scope")), useUnmergedTree = true).fetchSemanticsNodes()
                .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } }
            throw AssertionError("Inspect never turned on; scope showed: $shown", it)
        }
        compose.onNodeWithText("SIMULATED GROUND", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Inspect").performClick()
        // the frozen view is laid out a moment after the tap on a slow emulator: wait for it, and say where things were if it never is
        runCatching {
            compose.waitUntil(10_000) { runCatching { compose.onNodeWithText("Resume", useUnmergedTree = true).assertIsDisplayed() }.isSuccess }
        }.onFailure {
            val where = compose.onAllNodesWithText("Resume", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
            val box = compose.onNodeWithTag("woodland-scope").fetchSemanticsNode().boundsInRoot
            throw AssertionError("Resume never showed: keys=$where, scope=$box", it)
        }
        compose.onNodeWithText("Save pin", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("telemetry-strip").assertIsDisplayed()
        compose.onNodeWithText("Resume", useUnmergedTree = true).performClick()
        compose.onNodeWithTag("video-view-STANDARD").performClick()
        compose.onNodeWithTag("woodland-scope").assertDoesNotExist()
        compose.onNodeWithTag("flight-details").performClick()
        compose.onNodeWithText("Flight status").assertIsDisplayed()
    }
}
