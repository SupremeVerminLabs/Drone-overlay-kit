package com.dronesurvey.app

import android.content.Context
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.DemoSim
import org.junit.Test
import org.junit.runner.RunWith

/** First-run guide, checklist, weather, airspace, flight log and the crash report switch, in demo mode (docs/PREFLIGHT.md). */
@RunWith(AndroidJUnit4::class)
class PreflightAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) { compose.waitUntil(10_000) { shown(tag) }; compose.waitForIdle() }
    private fun menu(cat: String, item: String) {
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-$cat").performClick(); compose.waitForIdle()
        compose.onNodeWithTag(item).performScrollTo().performClick(); compose.waitForIdle()
    }
    private val crashReports get() = Ds.app().settings.settings.value.crashReports

    @Test fun firstRunShowsSafetyThenGuideAndCrashReportsStayOffUntilYes() {
        Ds.ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json", """{"demo":true}""").commit()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(30_000) { has("I understand") }
        check(!shown("guide-panel")) { "the guide showed before the safety notes were accepted" }
        button("I understand").performClick()
        waitFor("guide-panel"); Ds.shot("pf_1_guide")
        repeat(3) { checkNoTextCutVertically("guide page ${it + 1}"); button("Next").performClick(); compose.waitForIdle() }
        check(!crashReports) { "crash reports were on before the pilot said yes" }
        compose.onNodeWithTag("guide-crash-reports").performScrollTo().performClick(); compose.waitForIdle()
        check(crashReports) { "saying yes in the guide didn't turn crash reports on" }
        Ds.shot("pf_2_guide_crash")
        button("Open the checklist").performClick()
        waitFor("checklist-panel"); Ds.shot("pf_3_checklist")
        compose.onNodeWithTag("check-props").performScrollTo().performClick(); compose.waitForIdle()
        check(has("Propellers: Done")) { "ticking the propellers didn't show Done" }
        check(!has("Airspace: OK")) { "airspace showed as OK" }
        desc("Close").performClick(); compose.waitForIdle()
        menu("settings", "menu-crash-reports")
        check(!crashReports) { "the menu switch didn't turn crash reports off" }
        assertNoProblems("first run")
    }

    @Test fun panelsOpenAndTheUpdateDoesNotShowTheGuide() {
        launch()
        check(!shown("guide-panel")) { "someone who already accepted the safety notes got the guide" }
        for ((item, panel) in listOf("menu-checklist" to "checklist-panel", "menu-weather" to "weather-panel", "menu-airspace" to "airspace-panel")) {
            menu("safety", item); waitFor(panel)
            // live answers are only logged and pictured: a test must not fail because a service or the network is down
            runCatching { compose.waitUntil(15_000) { Ds.app().weather.saved.value != null && Ds.app().airspace.saved.value != null } }
            Ds.log("$panel weather=${Ds.app().weather.saved.value?.value} ${Ds.app().weather.problem.value} airspace=${Ds.app().airspace.saved.value?.value} ${Ds.app().airspace.problem.value}")
            compose.waitForIdle(); Ds.shot("pf_$panel"); checkNoTextCutVertically(panel)
            desc("Close").performClick(); compose.waitForIdle()
        }
        menu("settings", "menu-guide"); waitFor("guide-panel")
        assertNoProblems("panels")
    }

    @Test fun demoFlightIsLoggedAndKeptOutOfTheBatteryBook() {
        launch()
        compose.waitUntil(10_000) { Ds.app().flightLog.flights.value.any { it.demo } }
        menu("records", "menu-flight-log"); waitFor("flight-row"); Ds.shot("pf_4_log")
        button("Show batteries").performClick(); compose.waitForIdle()
        check(has("Demo flights don't count", substring = true)) { "a demo flight is in the battery book" }
        button("Show flights").performClick(); compose.waitForIdle()
        compose.onAllNodesWithTag("flight-row").onFirst().performClick(); waitFor("flight-detail"); Ds.shot("pf_5_flight")
        check(has("Demo or simulator flight", substring = true)) { "the flight isn't marked as demo" }
        assertNoProblems("flight log")
    }

    @Test fun takeoffShowsWeatherButStillWorks() {
        launch()
        Ds.withSim { s -> Ds.field(s, "phase").set(s, DemoSim.Phase.GROUND); Ds.field(s, "height").set(s, 0.0) }
        compose.waitUntil(10_000) { has("Take off") }
        button("Take off").performClick(); waitFor("takeoff-weather"); Ds.shot("pf_6_takeoff")
        holdBar("Hold to take off")
        compose.waitUntil(15_000) { Ds.simPhase() != DemoSim.Phase.GROUND }
        assertNoProblems("take-off")
    }

    @Test fun windFromTheLeanAndTheSunShowInFlight() {
        launch()
        // the demo drone hovers in a pretend 7 m/s north-west wind, leaning into it as a Mavic Air 2 would (8 m/s limit)
        Ds.withSim { s -> s.windMs = 7.0; s.windFromDeg = 315.0; s.holdHere() }
        compose.waitUntil(20_000) { Ds.app().windAloft.value != null }
        val r = Ds.app().windAloft.value!!
        check(kotlin.math.abs(r.speedMs - 7.0) < 0.5) { "the demo wind read as ${r.speedMs} m/s" }
        check(r.text.contains("from the NW")) { "the demo wind read as ${r.text}" }
        compose.waitUntil(10_000) { has("from how the drone leans", substring = true) }
        compose.waitForIdle(); Ds.shot("wind_1_banner")
        if (!has("close to the drone's", substring = true)) { desc("Show every warning and its action").performClick(); compose.waitForIdle() }
        check(has("close to the drone's", substring = true)) { "7 m/s on the demo drone didn't warn as close to its limit" }
        Ds.shot("wind_2_warning_list")
        if (shown("warning-list")) { desc("Close").performClick(); compose.waitForIdle() }
        menu("safety", "menu-weather"); waitFor("weather-panel")
        compose.onNodeWithTag("weather-wind-aloft", useUnmergedTree = true).performScrollTo(); compose.waitForIdle()
        check(has("lean", substring = true)) { "the weather panel doesn't show the wind at the drone" }
        Ds.shot("wind_3_weather_panel"); checkNoTextCutVertically("weather panel with wind")
        compose.onNodeWithTag("weather-sun", useUnmergedTree = true).performScrollTo(); compose.waitForIdle()
        check(has("Sun for mapping", substring = true)) { "the weather panel doesn't show the sun" }
        Ds.shot("wind_4_sun")
        desc("Close").performClick(); compose.waitForIdle()
        menu("safety", "menu-checklist"); waitFor("checklist-panel")
        compose.onNodeWithTag("check-sun", useUnmergedTree = true).performScrollTo(); compose.waitForIdle()
        Ds.shot("wind_5_checklist")
        assertNoProblems("wind and sun")
    }
}
