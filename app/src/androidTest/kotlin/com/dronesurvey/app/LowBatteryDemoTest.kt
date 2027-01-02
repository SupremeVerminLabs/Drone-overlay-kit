package com.dronesurvey.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.SmartRth
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The drone's own low-battery return home, played by the demo drone (Menu › Settings › Try low battery): the countdown banner
 * at the top of the centre with the flight column's Land and Return home still on screen, then "returning home" with Cancel
 * return home, which goes through the existing Stop return home path. Evidence for the screen, not for a real drone.
 */
@RunWith(AndroidJUnit4::class)
class LowBatteryDemoTest : DemoAppTestBase() {
    @Test fun lowBatteryCountdownThenCancelReturnHome() {
        launch()
        Ds.app().lowBatteryWatch.speak = false   // the CI emulator has no voice
        Ds.withSim { it.perform(FlightAction.TAKEOFF) }
        compose.waitUntil(8_000) { Ds.app().telemetry.value.flying }
        val e = Ds.demoDrone().demoLowBattery()
        check(e == null) { "the demo drone refused low battery: $e" }
        runCatching { compose.waitUntil(6_000) { has("Low battery: returning home in", substring = true) } }
        check(has("Low battery: returning home in", substring = true)) { "no countdown banner (telemetry: ${Ds.app().telemetry.value.smartRth})" }
        // the flight column stays: Land and Return home are never covered
        check(has("Land") && has("Return home")) { "Land or Return home is missing while the countdown shows" }
        check(!has("Cancel return home")) { "Cancel return home must wait until the drone is actually returning" }
        Ds.shot("lowbat_1_countdown")

        runCatching { compose.waitUntil(20_000) { Ds.app().telemetry.value.smartRth == SmartRth.EXECUTED && has("Cancel return home") } }
        check(has("Cancel return home")) { "no Cancel return home once the demo drone is returning (rth ${Ds.app().telemetry.value.smartRth}, going home ${Ds.app().telemetry.value.goingHome})" }
        Ds.shot("lowbat_2_returning")
        compose.onNodeWithTag("low-battery-cancel", useUnmergedTree = false).performClick()
        runCatching { compose.waitUntil(6_000) { !Ds.app().telemetry.value.goingHome } }
        check(!Ds.app().telemetry.value.goingHome) { "Cancel return home didn't stop the demo drone's return" }
        check(!has("Low battery: returning home")) { "the banner stayed after the return was stopped" }
        assertNoProblems("lowBatteryCountdownThenCancelReturnHome")
    }
}
