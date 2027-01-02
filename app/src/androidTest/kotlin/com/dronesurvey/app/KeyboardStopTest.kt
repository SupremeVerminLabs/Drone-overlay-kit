package com.dronesurvey.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.core.DemoSim
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The phone's keyboard never covers a one-tap stop: it goes away when an automated move or a return home starts while the
 * pilot types, can't come back until that has stopped, and STOP and Stop return home work. Demo drone only.
 */
@RunWith(AndroidJUnit4::class)
class KeyboardStopTest : DemoAppTestBase() {
    private val field = "fs-job-project"
    // a lockout is saved on purpose and would stop the next test's move; the typed job would number the next test's photos
    private fun clean() {
        for (p in listOf("autosticks", com.dronesurvey.app.data.SurveyModeStore.PREFS)) Ds.ctx.getSharedPreferences(p, Context.MODE_PRIVATE).edit().clear().commit()
    }
    @Before fun fromClean() = clean()
    @After fun leaveClean() = clean()

    /** Waits for [what]; on failure says so and keeps a picture. */
    private fun waitFor(what: String, ok: () -> Boolean) {
        runCatching { compose.waitUntil(10_000) { ok() } }.onFailure {
            Ds.shot("stop_fail_" + what.replace(Regex("[^A-Za-z0-9]+"), "_"))
            throw AssertionError("waited 10 s for $what; sticks: ${Ds.app().sticks.view.value.auth}, ${Ds.app().sticks.view.value.message}; problems so far: $problems", it)
        }
        compose.waitForIdle()
    }
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performScrollTo().performClick(); compose.waitForIdle() }
    private fun keyboard(s: ActivityScenario<MainActivity>): Boolean {
        var up = false
        s.onActivity { a -> up = ViewCompat.getRootWindowInsets(a.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true }
        return up
    }
    private fun checkWhole(name: String, find: SemanticsNodeInteraction) {
        val n = find.fetchSemanticsNode()
        check(n.boundsInWindow.height >= n.size.height - 1.5f) { "$name isn't whole on screen: ${n.boundsInWindow} of ${n.size}" }
    }

    @Test fun keyboardNeverCoversAStopButton() {
        val s = launch()
        val app = Ds.app()
        compose.runOnUiThread { app.settings.update { it.copy(screenSticks = true) }; app.sticks.turnOn() }
        openMenu(MenuCategory.MISSIONS)
        tap("menu-full-survey"); waitFor("Full survey mode") { shown("full-survey") }
        tap("fs-tab-job")
        compose.onNodeWithTag(field).performScrollTo().performTextInput("Hillside")
        waitFor("the keyboard to come up") { keyboard(s) }

        // a real automated move (on-screen sticks on the demo drone), started while the pilot types
        fun onUi(f: () -> String?): String? { var e: String? = null; compose.runOnUiThread { e = f() }; Ds.log("sticks: $e"); Thread.sleep(300); return e }
        waitFor("automated sticks to arm") { onUi { app.sticks.arm() } == null }
        check(keyboard(s)) { "the keyboard went away before anything moved" }
        waitFor("the move to start") { onUi { app.sticks.startHand() } == null }
        waitFor("the keyboard to go when the move starts") { app.sticks.view.value.stopShown && !keyboard(s) }
        Ds.shot("stop_1_automated")
        val stop = compose.onNodeWithTag("sticks-stop", useUnmergedTree = true)
        checkWhole("STOP", stop); stop.performClick()
        waitFor("STOP to end the move") { !app.sticks.view.value.stopShown }
        val typed = compose.onNodeWithTag(field).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
        check(typed == "Hillside") { "the move lost the typed text: '$typed'" }

        // the drone's own return home, with its one-tap stop in the stop slot
        tap(field); waitFor("the keyboard to come up again") { keyboard(s) }
        Ds.withSim { sim -> Ds.field(sim, "phase").set(sim, DemoSim.Phase.RTH_CLIMB) }
        waitFor("the keyboard to go when the drone returns home") { app.telemetry.value.goingHome && !keyboard(s) }
        tap(field)
        Thread.sleep(1_500); compose.waitForIdle()
        check(!keyboard(s)) { "the keyboard came back during the return home" }
        Ds.shot("stop_2_return_home")
        val cancel = compose.onNodeWithTag("stop-return", useUnmergedTree = true)
        checkWhole("Cancel return", cancel); cancel.performClick()
        waitFor("the return home to stop") { !app.telemetry.value.goingHome }

        // nothing to stop any more: typing works again
        tap(field); waitFor("the keyboard to come up after the stop") { keyboard(s) }
        compose.runOnUiThread { app.sticks.turnOff() }
        assertNoProblems("no keyboard over a stop")
    }
}
