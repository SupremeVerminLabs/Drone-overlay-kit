@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.core.GoogleTiles
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Map layers › Satellite, Google (your own key) at the OnePlus Nord / S20 FE size (1080 x 2400 px, 420 dpi): the row asks for
 * the pilot's key, saves it, and the line under the map says what Google answered (a made-up key is turned down, or there's
 * no signal on the test machine). No real key is used, so Google's pictures themselves aren't checked here.
 */
@RunWith(AndroidJUnit4::class)
class GoogleMapAppTest : DemoAppTestBase() {
    @Test fun googleSatelliteAsksForAKeyAndSaysWhatGoogleAnswered() {
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        try {
            Ds.shell("wm size 1080x2400"); Ds.shell("wm density 420")
            Thread.sleep(2000)
            val s = launch()
            openMenu(MenuCategory.MAP)
            compose.onNodeWithText("Map layers").performClick(); walkSettle()
            compose.onNodeWithTag("google-base", useUnmergedTree = true).performScrollTo().performClick(); walkSettle()
            check(Ds.app().settings.settings.value.map.baseId == GoogleTiles.ID) { "tapping the Google row didn't pick it" }
            compose.onNodeWithTag("google-key").performScrollTo(); walkSettle()
            check(has("Map Tiles API", substring = true)) { "the row doesn't say what key it needs" }
            Ds.shot("google_map_1_key")

            compose.onNodeWithTag("google-key").performTextInput("made-up-test-key")
            compose.onNodeWithTag("google-key-save", useUnmergedTree = true).performClick(); walkSettle()
            check(Ds.app().settings.settings.value.map.googleKey == "made-up-test-key") { "the key wasn't saved" }
            closePanel(s)
            runCatching { compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("google-credit"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() } }
            check(has("key down", substring = true) || has("couldn't be reached", substring = true) || has("didn't start", substring = true)) {
                "no line under the map saying Google refused the made-up key"
            }
            Ds.shot("google_map_2_refused")
        } finally {
            runCatching { Ds.app().settings.update { it.copy(map = it.map.copy(baseId = "base:imagery", googleKey = "")) } }
            runCatching { scenario?.close() }; scenario = null
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        assertNoProblems("Google map")
    }
}
