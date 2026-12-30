package com.dronesurvey.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Temporary (diag branch only): where the woodland scope's SIM wait goes on the CI emulator. */
@RunWith(AndroidJUnit4::class)
class WoodlandTimingDiagTest : DemoAppTestBase() {
    private fun titles(): String = compose.onAllNodes(hasAnyAncestor(hasTestTag("woodland-scope")), useUnmergedTree = true)
        .fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text } }.take(2).toString()

    @Test fun timing() {
        repeat(3) { round ->
            if (round > 0) { runCatching { scenario?.close() }; Ds.resetApp() }
            launch()
            compose.onNodeWithTag("video-view-SVS").performClick()
            compose.onNodeWithTag("woodland-scope").assertIsDisplayed()
            val t0 = System.currentTimeMillis()
            var n = 0
            while (System.currentTimeMillis() - t0 < 20_000) {
                val a = System.currentTimeMillis()
                val s = titles()
                Ds.log("woodland-diag r$round #$n at ${a - t0} ms took ${System.currentTimeMillis() - a} ms: $s")
                n++
                Thread.sleep(200)
            }
        }
    }
}
