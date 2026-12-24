package com.dronesurvey.app

import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * DJI fly zones on the demo drone: the panel lists the pretend zones, an authorization zone unlocks only after the pretend
 * sign-in and a full hold, and a pretend DJI warning opens its panel once and stays in the warnings after "I understand".
 * Demo only: nothing here talks to DJI or a real drone.
 */
@RunWith(AndroidJUnit4::class)
class FlyZonesDemoTest : DemoAppTestBase() {
    @Test fun z01_zonesListUnlockAndWarningOnTheDemoDrone() {
        launch()
        button("Menu").performClick()
        compose.waitForIdle()
        text("DJI fly zones").performScrollTo().performClick()
        compose.waitUntil(5_000) { has("Demo restricted zone") }
        compose.waitForIdle()
        Ds.shot("z01_1_zones")
        for (n in listOf("Demo restricted zone", "Demo authorization zone", "Demo enhanced warning zone", "Demo warning zone")) check(has(n)) { "Z01: $n not listed" }

        // not signed in: Unlock does nothing
        button("Unlock").performScrollTo().performClick()
        compose.waitForIdle()
        check(!has("Hold to unlock", substring = true)) { "Z01: Unlock opened before signing in to DJI" }

        button("Sign in to DJI").performScrollTo().performClick()
        compose.waitUntil(5_000) { has("Signed in to your DJI account") }
        button("Unlock").performScrollTo().performClick()
        compose.waitUntil(5_000) { has("Hold to unlock", substring = true) }
        compose.waitForIdle()
        Ds.shot("z01_2_unlock_hold")
        check(has("allowed to fly there", substring = true)) { "Z01: the unlock panel doesn't say the pilot must be allowed to fly there" }
        holdBar("Hold to unlock")
        compose.waitUntil(5_000) { has("Demo: nothing was sent to DJI", substring = true) }
        button("Done").performClick()
        compose.waitUntil(5_000) { has("Unlocked until", substring = true) }
        check(has("nothing sent", substring = true)) { "Z01: demo unlock doesn't say nothing was sent" }
        Ds.shot("z01_3_unlocked")

        // a pretend DJI warning: its panel opens; after "I understand" it closes and the warning stays listed
        text("Show a pretend DJI warning").performScrollTo().performClick()
        compose.waitUntil(5_000) { has("DJI fly-zone warning") && has("I understand") }
        compose.waitForIdle()
        Ds.shot("z01_4_flysafe_panel")
        button("I understand").performClick()
        compose.waitUntil(5_000) { !has("I understand") }
        check(has("pretend DJI warning", substring = true)) { "Z01: the DJI warning left the warnings after it was acknowledged" }
        Thread.sleep(1500)
        compose.waitForIdle()
        check(!has("I understand")) { "Z01: the acknowledged warning panel opened again" }
        Ds.shot("z01_5_after_ack")
        if (problems.isNotEmpty()) dumpTree()
        assertNoProblems("Z01")
    }
}
