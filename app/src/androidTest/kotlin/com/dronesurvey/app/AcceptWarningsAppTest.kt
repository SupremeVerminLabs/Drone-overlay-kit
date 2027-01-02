package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.DemoSim
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every app warning can be accepted (demo mode): the banner's Accept and the list's Accept all hide warnings until they get
 * worse, a checklist row reads Accepted, a low battery is a hold-anyway on take-off instead of a refusal, and the flight
 * log lists what was accepted.
 */
@RunWith(AndroidJUnit4::class)
class AcceptWarningsAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) { compose.waitUntil(10_000) { shown(tag) }; compose.waitForIdle() }
    private fun menu(item: String, group: String = "safety") {
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-$group").performClick(); compose.waitForIdle()
        compose.onNodeWithTag(item).performScrollTo().performClick(); compose.waitForIdle()
    }

    @Test fun warningsCanBeAcceptedAndTakeoffHeldAnyway() {
        launch()
        Ds.withSim { s -> Ds.field(s, "phase").set(s, DemoSim.Phase.GROUND); Ds.field(s, "height").set(s, 0.0); Ds.field(s, "battery").set(s, 15.0) }
        compose.waitUntil(10_000) { shown("warning-accept") }
        compose.waitForIdle(); Ds.shot("accept_1_banner")

        // the list: Accept on each row, Accept all at the foot
        desc("Show every warning and its action").performClick()
        waitFor("warning-list"); Ds.shot("accept_2_list")
        check(shown("warning-row-accept")) { "the warning list has no Accept on its rows" }
        compose.onNodeWithTag("warning-accept-all").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { !shown("warning-accept") }
        check(!shown("warning-accept")) { "accepted warnings still show in the banner" }
        check(Ds.app().warningAcks.value.containsKey("battery")) { "the battery warning wasn't recorded as accepted" }
        Ds.shot("accept_3_accepted")

        // a checklist row the pilot accepts reads Accepted
        menu("menu-checklist"); waitFor("checklist-panel")
        // battery first: the demo drone holds it at 15%, while a web answer (weather, airspace...) can land mid-test and turn the row OK
        val acceptable = listOf("battery", "weather", "airspace", "tfr", "traffic").firstOrNull { shown("check-accept-$it") }
        check(acceptable != null) { "no checklist row offered Accept" }
        if (acceptable != null) {
            compose.onNodeWithTag("check-accept-$acceptable").performScrollTo().performClick(); compose.waitForIdle()
            check(has("Accepted", substring = true)) { "the accepted $acceptable row doesn't read Accepted" }
            compose.onNodeWithTag("check-$acceptable").performScrollTo(); compose.waitForIdle()
        }
        Ds.shot("accept_4_checklist")
        desc("Close").performClick(); compose.waitForIdle()

        // a 15% battery is a warning on the hold, not a refusal
        compose.waitUntil(10_000) { has("Take off") }
        button("Take off").performClick()
        compose.waitUntil(10_000) { has("Hold to take off anyway", substring = true) }
        check(has("BATTERY 15%", substring = true)) { "the take-off panel doesn't name the low battery" }
        Ds.shot("accept_5_takeoff_anyway")
        holdBar("Hold to take off anyway")
        compose.waitUntil(15_000) { Ds.simPhase() != DemoSim.Phase.GROUND }

        // the flight log lists what was accepted
        compose.waitUntil(10_000) { Ds.app().flightLog.flights.value.firstOrNull()?.notes?.isNotEmpty() == true }
        val notes = Ds.app().flightLog.flights.value.firstOrNull()?.notes ?: emptyList()
        Ds.log("accepted notes: $notes")
        check(notes.any { "Battery 15%" in it }) { "the flight log doesn't note the low-battery take-off: $notes" }
        menu("menu-flight-log", "records"); waitFor("flight-row")
        compose.onAllNodesWithTag("flight-row").onFirst().performClick(); waitFor("flight-accepted")
        compose.onNodeWithTag("flight-accepted").performScrollTo(); compose.waitForIdle()
        Ds.shot("accept_6_flight_log")
        assertNoProblems("accept warnings")
    }
}
