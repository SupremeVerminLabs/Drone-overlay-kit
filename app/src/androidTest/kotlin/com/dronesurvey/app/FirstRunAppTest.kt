package com.dronesurvey.app

import android.content.Context
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.FirstRun
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** First run (docs/FIRST_RUN.md): shown on a new install only; separate safety boxes; the tour sends nothing. */
@RunWith(AndroidJUnit4::class)
class FirstRunAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String, ms: Long = 30_000) { compose.waitUntil(ms) { shown(tag) }; compose.waitForIdle() }
    // scrolled into view first where it sits in a scrolling column (the accept button's footer doesn't scroll)
    private fun tap(tag: String) { val n = compose.onNodeWithTag(tag); runCatching { n.performScrollTo() }; n.performClick(); compose.waitForIdle() }
    private val settings get() = Ds.app().settings.settings.value

    /** Nothing saved: what a new install looks like. */
    private fun newInstall() = Ds.ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit()

    // later test classes seed their own settings, but leave the usual ones behind anyway
    @After fun reseed() { Ds.seed() }

    @Test fun newInstallDemoPathReviewsEachBoxThenTours() {
        newInstall()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("first-run-step-MODE"); Ds.shot("fr_1_mode")
        check(has("01 / 04")) { "the first step doesn't say 01 / 04" }
        check(!has("I understand")) { "the old safety sheet showed under first run" }
        checkNoTextCutVertically("first run: mode")
        tap("first-run-demo")
        waitFor("first-run-step-SAFETY")
        compose.waitUntil(15_000) { Ds.appOrNull()?.source?.value is DemoDrone }
        Ds.shot("fr_2_safety")
        // nothing is ticked for the pilot, and every box is needed on its own
        compose.onNodeWithTag("safety-accept").assertIsNotEnabled()
        val n = FirstRun.SAFETY_ITEMS.size
        for (i in 0 until n - 1) tap("safety-box-$i")
        compose.onNodeWithTag("safety-accept").assertIsNotEnabled()
        tap("safety-accept")
        check(shown("first-run-step-SAFETY")) { "accept went through with a box unticked" }
        check(!settings.safetyAcknowledged) { "the acceptance was stored with a box unticked" }
        tap("safety-box-${n - 1}"); Ds.shot("fr_3_safety_all")
        checkNoTextCutVertically("first run: safety review")
        tap("safety-accept")
        // DEMO skips pairing
        waitFor("first-run-step-TOUR"); Ds.shot("fr_4_tour")
        check(settings.safetyAcknowledged) { "accepting the review didn't store the acceptance" }
        check(settings.safetyReviewVersion == FirstRun.SAFETY_VERSION && settings.safetyReviewAtMs > 0) { "the review's version and time weren't stored" }
        check(has("DEMO / SIMULATED")) { "the tour isn't labelled as simulated" }
        repeat(FirstRun.TOUR.size - 1) { checkNoTextCutVertically("tour card ${it + 1}"); tap("tour-next") }
        Ds.shot("fr_5_tour_last")
        check(!settings.crashReports) { "crash reports were on before the pilot said yes" }
        tap("tour-finish")
        compose.waitUntil(30_000) { has("DEMO") && !shown("first-run") }
        compose.waitForIdle(); Ds.shot("fr_6_flying_screen")
        check(settings.firstRunDone) { "first run wasn't stored as finished" }
        check(!has("I understand")) { "the old safety sheet asked again after the review" }
        check(!shown("guide-panel")) { "the old guide opened after first run" }
        assertNoProblems("first run demo path")
    }

    @Test fun realPathPairsThenCanSwitchToDemo() {
        newInstall()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("first-run-step-MODE")
        tap("first-run-real")
        waitFor("first-run-step-SAFETY")
        check(!settings.demo) { "Set up my drone left demo mode on" }
        for (i in FirstRun.SAFETY_ITEMS.indices) tap("safety-box-$i")
        tap("safety-accept")
        waitFor("first-run-step-PAIR"); Ds.shot("fr_7_pair")
        check(shown("pair-state")) { "the pair step doesn't show the remote's state" }
        checkNoTextCutVertically("first run: pair")
        // back goes to the review, which stays accepted, and forward again
        desc("Back").performClick(); compose.waitForIdle()
        check(shown("first-run-step-SAFETY")) { "back from pairing didn't go to the safety review" }
        for (i in FirstRun.SAFETY_ITEMS.indices) tap("safety-box-$i")
        tap("safety-accept"); waitFor("first-run-step-PAIR")
        tap("pair-demo")
        waitFor("first-run-step-TOUR")
        compose.waitUntil(15_000) { Ds.appOrNull()?.source?.value is DemoDrone }
        tap("tour-skip")
        compose.waitUntil(30_000) { !shown("first-run") && has("DEMO") }
        check(settings.firstRunDone) { "skipping the tour didn't finish first run" }
        assertNoProblems("first run real path")
    }

    @Test fun notNowLeavesTheSafetyNotesInFrontOfTheFirstCommand() {
        newInstall()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("first-run-step-MODE")
        tap("first-run-not-now")
        compose.waitUntil(30_000) { has("I understand") }
        check(!shown("first-run")) { "first run stayed after Not now" }
        check(!settings.safetyAcknowledged) { "Not now counted as accepting the safety notes" }
        assertNoProblems("first run not now")
    }

    @Test fun existingPilotsNeverSeeFirstRun() {
        // saved before first run existed, safety notes not read yet: the old safety sheet, as before
        Ds.ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json", """{"demo":true}""").commit()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(30_000) { has("I understand") }
        check(!shown("first-run")) { "an existing install got first run" }
        runCatching { scenario?.close() }; Ds.resetApp()
        // and the usual test seed (notes read) goes straight to the flying screen
        launch()
        check(!shown("first-run")) { "a pilot who already accepted the safety notes got first run" }
        check(settings.firstRunDone) { "an existing install wasn't counted as finished" }
        assertNoProblems("existing pilots")
    }
}
