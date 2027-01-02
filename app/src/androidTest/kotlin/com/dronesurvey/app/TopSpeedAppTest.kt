@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.AutoSpeed
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.Units
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Automated sticks › Top speed on the demo drone, at the OnePlus Nord / S20 FE size (1080 x 2400 px, 420 dpi): the default,
 * Faster up to the drone's limit (where the button stops), Slower, and the saved setting. Nothing here moves the drone.
 */
@RunWith(AndroidJUnit4::class)
class TopSpeedAppTest : DemoAppTestBase() {
    @Test fun topSpeedSettingOnThePhoneSize() {
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        Ds.ctx.getSharedPreferences("autosticks", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        try {
            Ds.shell("wm size 1080x2400"); Ds.shell("wm density 420")
            Thread.sleep(2000)
            launch()
            compose.onNodeWithTag("top-menu").performClick(); walkSettle()
            compose.onNodeWithTag("menu-cat-missions").performClick(); walkSettle()
            compose.onNodeWithTag("menu-sticks", useUnmergedTree = true).performScrollTo().performClick(); walkSettle()
            holdBar("Hold to turn on"); walkSettle()
            compose.waitUntil(10_000) { has("Top speed for automated flight") }
            compose.onNodeWithTag("top-speed", useUnmergedTree = true).performScrollTo(); walkSettle()

            val max = AutoSpeed.maxMs(DroneModel.DEMO)
            check(has(AutoSpeed.describe(AutoSpeed.DEFAULT_MS))) { "the default top speed isn't shown as ${AutoSpeed.describe(AutoSpeed.DEFAULT_MS)}" }
            check(has("Sport mode", substring = true)) { "the setting doesn't say what limits it" }
            Ds.shot("top_speed_1_default")

            // Sport sets the drone's most; Smooth goes back to 11 mph (core/AutoSpeed.kt FlightFeel)
            compose.onNodeWithTag("feel-sport", useUnmergedTree = true).performScrollTo().performClick(); walkSettle()
            check(Ds.app().settings.settings.value.autoFeel == "SPORT") { "Sport wasn't saved" }
            check(Ds.app().settings.settings.value.autoTopSpeedMs == AutoSpeed.maxMs(DroneModel.DEMO)) { "Sport didn't set the drone's most" }
            compose.onNodeWithTag("fight-wind", useUnmergedTree = true).performScrollTo().performClick(); walkSettle()
            check(Ds.app().settings.settings.value.fightWind) { "Fight wind didn't turn on" }
            compose.onNodeWithTag("feel-sport", useUnmergedTree = true).performScrollTo(); walkSettle()
            Ds.shot("feel_1_sport_fight_wind")
            compose.onNodeWithTag("feel-smooth", useUnmergedTree = true).performScrollTo().performClick(); walkSettle()
            check(Ds.app().settings.settings.value.autoTopSpeedMs == AutoSpeed.DEFAULT_MS) { "Smooth didn't set 11 mph" }

            repeat(25) { compose.onNodeWithTag("top-speed-up", useUnmergedTree = true).performClick(); walkSettle() }
            check(has(AutoSpeed.describe(max))) { "Faster didn't stop at the drone's limit, ${Units.mph(max)}" }
            check(Ds.app().settings.settings.value.autoTopSpeedMs == max) { "saved ${Ds.app().settings.settings.value.autoTopSpeedMs}, not $max" }
            check(has("can't stop inside", substring = true)) { "no warning above what the front sensors can stop within" }
            Ds.shot("top_speed_2_fastest")

            compose.onNodeWithTag("top-speed-down", useUnmergedTree = true).performClick(); walkSettle()
            check(Ds.app().settings.settings.value.autoTopSpeedMs == max - AutoSpeed.STEP_MS) { "Slower didn't step down" }
            check(Ds.app().sticks.view.value.auth.let { !it.motionCapable }) { "changing the top speed started something" }
        } finally {
            runCatching { scenario?.close() }; scenario = null
            Ds.ctx.getSharedPreferences("autosticks", android.content.Context.MODE_PRIVATE).edit().clear().commit()
            runCatching { Ds.app().settings.update { it.copy(autoFeel = "NORMAL", fightWind = false, autoTopSpeedMs = AutoSpeed.DEFAULT_MS) } }
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        assertNoProblems("Top speed")
    }
}
