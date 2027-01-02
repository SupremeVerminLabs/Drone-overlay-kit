@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.data.LocalData
import org.junit.Test
import org.junit.runner.RunWith

/** Local data mode in demo mode: the switch in Menu › Settings, and the weather lookup and live stream saying they're off because of it. */
@RunWith(AndroidJUnit4::class)
class LocalDataAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun openMenu(cat: String) {
        compose.onNodeWithTag("top-menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag(cat).performClick(); compose.waitForIdle()
    }

    @Test fun switchStopsLookupsAndSaysWhy() {
        launch()
        check(!LocalData.on.value) { "Local data mode was on before the switch" }
        openMenu("menu-cat-settings")
        check(has(com.dronesurvey.core.LocalDataMode.CAPTION)) { "the switch's caption doesn't say DJI's SDK still talks to DJI" }
        compose.onNodeWithTag("menu-local-data").performScrollTo()
        checkReadable("Local data mode caption", text(com.dronesurvey.core.LocalDataMode.CAPTION), "Menu › Settings")
        compose.onNodeWithTag("menu-local-data").performScrollTo().performClick(); compose.waitForIdle()
        check(Ds.app().settings.settings.value.localData && LocalData.on.value) { "the switch didn't turn Local data mode on" }
        Ds.shot("localdata_1_switch")
        try {
            compose.onNodeWithTag("top-menu").performClick(); compose.waitForIdle()   // closes the menu
            // the top bar's marker shows only when it fits beside the other pills
            Ds.log("LOCAL DATA marker in the top bar: " + runCatching { compose.onNodeWithTag("status-local-data", useUnmergedTree = true).assertIsDisplayed() }.isSuccess)
            Ds.shot("localdata_2_topbar")

            openMenu("menu-cat-safety")
            compose.onNodeWithTag("menu-weather").performScrollTo().performClick()
            compose.waitUntil(10_000) { shown("weather-panel") }
            button("Check again").performClick()
            compose.waitUntil(5_000) { has("The weather lookup is off: Local data mode is on", substring = true) }
            check(!has("Is there internet?", substring = true)) { "the weather panel blames the internet" }
            Ds.shot("localdata_3_weather")

            openMenu("menu-cat-share")
            compose.onNodeWithTag("menu-live").performScrollTo().performClick()
            compose.waitUntil(10_000) { shown("live-panel") }
            check(shown("live-local-data")) { "the live stream panel doesn't say it's off because of Local data mode" }
            Ds.shot("localdata_4_live")
        } finally {
            compose.runOnIdle { Ds.app().setLocalData(false) }
        }
        check(!LocalData.on.value) { "Local data mode stayed on after the switch was turned off" }
        assertNoProblems("local data mode")
    }
}
