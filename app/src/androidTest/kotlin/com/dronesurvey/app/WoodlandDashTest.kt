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
        runCatching { compose.waitUntil(30_000) { has("SIM ", true) } }.onSuccess {
            Ds.log("woodland: SIM title after ${System.currentTimeMillis() - t0} ms")   // in the CI log, so a slow scope shows before it times out
        }.onFailure {
            // say what the scope showed instead ("Terrain unavailable or updating" = the live sample was stale)
            val shown = compose.onAllNodes(hasAnyAncestor(hasTestTag("woodland-scope")), useUnmergedTree = true).fetchSemanticsNodes()
                .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } }
            throw AssertionError("SIM title never showed; scope showed: $shown", it)
        }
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
