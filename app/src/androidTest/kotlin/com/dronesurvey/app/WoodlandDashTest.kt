package com.dronesurvey.app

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
        // failed on most CI runs from Dec 30 16:00 UTC: say what the scope showed instead, so the cause is in the log
        runCatching { compose.waitUntil(30_000) { has("SIM ", true) } }.onFailure {
            val texts = compose.onNodeWithTag("woodland-scope", useUnmergedTree = true).fetchSemanticsNode().let { n ->
                generateSequence(listOf(n)) { l -> l.flatMap { it.children }.takeIf { it.isNotEmpty() } }.flatten()
                    .mapNotNull { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString() }.toList()
            }
            val t = Ds.app().telemetry.value
            throw AssertionError("SIM title never showed: scope=$texts yaw=${t.aircraftYawDeg} pos=${t.position} flying=${t.flying} age=${Ds.app().telemetryAgeMs()}", it)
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
