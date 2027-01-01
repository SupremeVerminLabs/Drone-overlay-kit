package com.dronesurvey.app

import android.content.Context
import android.view.inputmethod.InputMethodManager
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
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.LatLon
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Typing in Full survey mode with the phone's keyboard really up (the other tests put it away before they press anything):
 * every field shows whole above the keyboard, with the button beside it, and nothing typed is lost. Demo mode only.
 */
@RunWith(AndroidJUnit4::class)
class KeyboardPanelsTest : DemoAppTestBase() {
    private fun clean() {
        Ds.ctx.getSharedPreferences(com.dronesurvey.app.data.SurveyModeStore.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        File(Ds.ctx.filesDir, "survey").deleteRecursively()
        Ds.ctx.getSharedPreferences("autosticks", Context.MODE_PRIVATE).edit().clear().commit()
    }
    @Before fun fromClean() = clean()
    @After fun leaveClean() = clean()

    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun typed(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
    /** Waits for [what]; on failure says so and keeps a picture. */
    private fun waitFor(what: String, ok: () -> Boolean = { shown(what) }) {
        runCatching { compose.waitUntil(10_000) { ok() } }.onFailure {
            Ds.shot("kb_fail_" + what.replace(Regex("[^A-Za-z0-9]+"), "_"))
            throw AssertionError("waited 10 s for '$what'; problems so far: $problems", it)
        }
        compose.waitForIdle()
    }
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performScrollTo().performClick(); compose.waitForIdle() }

    /** The y in the window where the keyboard starts, or null while it isn't up. */
    private fun keyboardTop(s: ActivityScenario<MainActivity>): Float? {
        var top: Float? = null
        s.onActivity { a ->
            val v = a.window.decorView
            val h = ViewCompat.getRootWindowInsets(v)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
            if (h > 0) top = (v.height - h).toFloat()
        }
        return top
    }
    /** Waits until the keyboard is up and has stopped moving. */
    private fun keyboardUp(s: ActivityScenario<MainActivity>): Float {
        waitFor("the keyboard to come up") { keyboardTop(s) != null }
        var last: Float? = null
        for (i in 0 until 20) { val now = keyboardTop(s); if (now != null && now == last) break; last = now; Thread.sleep(250) }
        compose.waitForIdle()
        return last ?: error("the keyboard went away by itself")
    }
    private fun keyboardAway(s: ActivityScenario<MainActivity>) {
        s.onActivity { a -> a.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(a.window.decorView.windowToken, 0) }
        waitFor("the keyboard to go") { keyboardTop(s) == null }
        Thread.sleep(300); compose.waitForIdle()
    }

    /** Types [text] in the field [tag] and checks that it and the [button] beside it show whole above the keyboard, which stays up. */
    private fun type(s: ActivityScenario<MainActivity>, tag: String, text: String, button: String? = null) {
        compose.onNodeWithTag(tag).performScrollTo()
        compose.onNodeWithTag(tag).performTextInput(text)
        val top = keyboardUp(s)
        Ds.shot("kb_$tag")
        for (t in listOfNotNull(tag, button)) {
            val n = compose.onNodeWithTag(t).fetchSemanticsNode()
            val seen = n.boundsInWindow   // what its panel doesn't cut off
            check(seen.height >= n.size.height - 1.5f && seen.width >= n.size.width - 1.5f && seen.bottom <= top + 1f) {
                "$t: shows $seen of ${n.size}, the keyboard starts at $top"
            }
        }
        // some fields start with a suggestion ("Drone survey", the next marker's number)
        check(typed(tag)?.contains(text) == true) { "$tag holds '${typed(tag)}', not '$text'" }
    }

    private fun fullSurvey() {
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
        tap("menu-full-survey"); waitFor("full-survey")
    }

    @Test fun jobAndTagFieldsShowAboveTheKeyboardAndKeepTheirText() {
        val s = launch()
        val app = Ds.app()
        fullSurvey()
        tap("fs-tab-job")
        val job = listOf("project" to "Hillside mine", "job-number" to "24-118", "surveyor" to "A. Lee", "organisation" to "Lee Surveys")
        for ((f, text) in job) { type(s, "fs-job-$f", text); keyboardAway(s) }
        for ((f, text) in job) check(typed("fs-job-$f") == text) { "$f lost its text: '${typed("fs-job-$f")}'" }

        tap("fs-tab-tags")
        type(s, "fs-tag-new", "North wall", button = "fs-tag-add")
        // pressed with the keyboard still up, as a pilot would
        compose.onNodeWithTag("fs-tag-add").performClick()
        waitFor("the tag stuck on") { "north-wall" in app.surveyMode.state.value.stickyTags }

        // a warning takes 36 dp of the panel's place while typing: the text stays, and so does the keyboard
        compose.onNodeWithTag("fs-tag-new").performTextInput("South wall")
        keyboardUp(s)
        Ds.demoWaitingForLandingConfirm(farM = 1000.0)
        waitFor("the warning") { has("Confirm landing") && has("+1 more", substring = true) }
        val top = keyboardUp(s)
        Ds.shot("kb_warning")
        check(typed("fs-tag-new") == "South wall") { "the warning lost the typed tag: '${typed("fs-tag-new")}'" }
        val seen = compose.onNodeWithTag("fs-tag-new").fetchSemanticsNode().boundsInWindow
        check(seen.height > 0 && seen.top < top) { "the field is out of sight with a warning up: $seen, the keyboard starts at $top" }

        // the drone's low-battery countdown closes any panel; an unsaved tag is still there when the pilot comes back
        keyboardAway(s); closePanel(s)
        fullSurvey(); tap("fs-tab-tags")
        check(typed("fs-tag-new") == "South wall") { "closing the panel lost the typed tag: '${typed("fs-tag-new")}'" }
        tap("fs-tag-add")
        assertNoProblems("job and tags")
    }

    @Test fun pageFieldsShowAboveTheKeyboard() {
        val s = launch()
        val app = Ds.app()
        compose.runOnUiThread { app.kml.addSpot(LatLon(38.9071, -120.8388), "keyboard test") }
        waitFor("a spot for the calculator") { app.kml.spots().isNotEmpty() }
        fun page(tool: String) { fullSurvey(); tap("fs-tool-$tool"); waitFor("fs-page-$tool") }
        fun leave() { keyboardAway(s); closePanel(s); closePanel(s) }

        page("gcp"); type(s, "gcp-id", "7"); keyboardAway(s); type(s, "gcp-name", "north gate"); leave()
        page("nav"); type(s, "nav-bearing", "90"); keyboardAway(s); type(s, "nav-feet", "500"); leave()
        page("pdf"); type(s, "pdf-title", "north"); leave()
        page("tests"); tap("ft-section-0"); type(s, "ft-0-note", "Air 2"); keyboardAway(s); closePanel(s); closePanel(s); closePanel(s)

        page("sites")
        type(s, "site-new-name", "Lucky Strike adit", button = "site-add")
        compose.onNodeWithTag("site-add").performClick()
        waitFor("site-summary")
        keyboardGone(s)
        for ((f, text) in listOf("site-description" to "Old adit", "site-notes" to "Gate is locked")) { type(s, f, text); keyboardAway(s) }
        tap("site-mine"); waitFor("mine-access")
        for ((f, text) in listOf("mine-bearing" to "45", "mine-depth" to "30", "mine-access" to "Foot track")) { type(s, f, text); keyboardAway(s) }
        waitFor("the site to hold what was typed") { app.sites.sites.value.single().let { it.description == "Old adit" && it.notes == "Gate is locked" && it.mine?.access == "Foot track" } }
        assertNoProblems("page fields")
    }

    private fun keyboardGone(s: ActivityScenario<MainActivity>) { if (keyboardTop(s) != null) keyboardAway(s) }

    /** The stop button [find] shows whole. */
    private fun checkStop(name: String, find: SemanticsNodeInteraction) {
        val n = find.fetchSemanticsNode()
        check(n.boundsInWindow.height >= n.size.height - 1.5f) { "$name isn't in sight: ${n.boundsInWindow} of ${n.size}" }
    }

    @Test fun keyboardNeverCoversAStopButton() {
        val s = launch()
        val app = Ds.app()
        compose.runOnUiThread { app.settings.update { it.copy(screenSticks = true) }; app.sticks.turnOn() }
        fullSurvey(); tap("fs-tab-job")
        type(s, "fs-job-project", "Hillside")

        // a real automated move (on-screen sticks on the demo drone), started while the pilot types
        fun onUi(f: () -> String?): String? { var e: String? = null; compose.runOnUiThread { e = f() }; Ds.log("sticks: $e"); Thread.sleep(300); return e }
        waitFor("automated sticks to arm") { onUi { app.sticks.arm() } == null }
        check(keyboardTop(s) != null) { "the keyboard went away before anything moved" }
        waitFor("the move to start") { onUi { app.sticks.startHand() } == null }
        waitFor("the keyboard to go when the move starts") { app.sticks.view.value.stopShown && keyboardTop(s) == null }
        Ds.shot("kb_stop")
        val stop = compose.onNodeWithTag("sticks-stop", useUnmergedTree = true)
        checkStop("STOP", stop); stop.performClick()
        waitFor("STOP to end the move") { !app.sticks.view.value.stopShown }
        check(typed("fs-job-project") == "Hillside") { "the move lost the typed text: '${typed("fs-job-project")}'" }

        // the drone's own return home, with its one-tap stop in the flight column
        compose.onNodeWithTag("fs-job-project").performScrollTo().performClick(); keyboardUp(s)
        Ds.withSim { sim -> Ds.field(sim, "phase").set(sim, DemoSim.Phase.RTH_CLIMB) }
        waitFor("the keyboard to go when the drone returns home") { app.telemetry.value.goingHome && keyboardTop(s) == null }
        compose.onNodeWithTag("fs-job-project").performScrollTo().performClick()
        Thread.sleep(1_500); compose.waitForIdle()
        check(keyboardTop(s) == null) { "the keyboard came back during the return home" }
        Ds.shot("kb_stop_return_home")
        checkStop("Stop return home", button("Stop return home")); button("Stop return home").performClick()
        waitFor("the return home to stop") { !app.telemetry.value.goingHome }

        // nothing to stop any more: typing works again
        compose.onNodeWithTag("fs-job-project").performScrollTo().performClick(); keyboardUp(s)
        compose.runOnUiThread { app.sticks.turnOff() }
        assertNoProblems("no keyboard over a stop")
    }
}
