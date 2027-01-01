package com.dronesurvey.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.ZoneCategory
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Fly zones in demo mode (pretend zones round the demo drone): the zones panel lists them, a DJI-style warning pops up and
 * needs "I understand", the banner keeps it, and the unlock statement unlocks only after the pilot's own confirm tap.
 * Evidence for the screens and rules; not for DJI's real fly-zone service, which needs a drone and DJI's servers.
 */
@RunWith(AndroidJUnit4::class)
class FlyZonesAppTest : DemoAppTestBase() {
    @Test fun zonesWarningAndUnlockFlow() {
        launch()
        // zones panel from the menu
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-layers").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-flyzones").performScrollTo().performClick(); compose.waitForIdle()
        check(has("Demo airfield (pretend)")) { "zones panel doesn't list the demo authorization zone" }
        check(has("Demo prison (pretend)")) { "zones panel doesn't list the demo restricted zone" }
        Ds.shot("zones_1_panel")

        // a restricted zone offers no unlock; the authorization zone does
        val zones = Ds.app().flyZones.value.zones
        val prison = zones.first { it.category == ZoneCategory.RESTRICTED }
        val airfield = zones.first { it.category == ZoneCategory.AUTHORIZATION }
        check(compose.onAllNodes(androidx.compose.ui.test.hasTestTag("unlock-${prison.id}")).fetchSemanticsNodes().isEmpty()) { "restricted zone offers an unlock" }

        // sample DJI warning: pops up over the panel and needs "I understand"
        text("Show a sample DJI warning").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("zone-notice")).fetchSemanticsNodes().isNotEmpty() }
        check(has("Take-off blocked", substring = true)) { "warning panel doesn't explain the blocked take-off" }
        Ds.shot("zones_2_warning")
        compose.onNodeWithTag("zone-notice-ok").performClick(); compose.waitForIdle()
        check(compose.onAllNodes(androidx.compose.ui.test.hasTestTag("zone-notice")).fetchSemanticsNodes().isEmpty()) { "warning panel stays after I understand" }
        check(has("Fly zone:", substring = true)) { "acknowledged warning isn't kept in the banner" }

        // unlock: statement first, unlock only on the confirm tap
        compose.onNodeWithTag("unlock-${airfield.id}").performScrollTo().performClick(); compose.waitForIdle()
        check(has("I confirm I'm allowed to fly here", substring = true)) { "unlock statement not shown" }
        check(Ds.app().flyZones.value.zones.first { it.id == airfield.id }.unlockedUntil == null) { "zone unlocked before the confirm tap" }
        Ds.shot("zones_3_unlock")
        compose.onNodeWithTag("unlock-confirm").performClick()
        compose.waitUntil(5_000) { Ds.app().flyZones.value.zones.first { it.id == airfield.id }.unlocked }
        compose.waitForIdle()
        Ds.shot("zones_4_unlocked")
        assertNoProblems("FlyZonesAppTest")
    }
}
