package com.dronesurvey.app

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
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

    /** The rule: the field and the button beside it show whole above the keyboard, which starts at [top]. */
    private fun checkWhole(top: Float, vararg tags: String?) {
        for (t in tags.filterNotNull()) {
            val n = compose.onNodeWithTag(t).fetchSemanticsNode()
            val seen = n.boundsInWindow   // what its panel doesn't cut off
            check(seen.height >= n.size.height - 1.5f && seen.width >= n.size.width - 1.5f && seen.bottom <= top + 1f) {
                "$t: shows $seen of ${n.size}, the keyboard starts at $top; $trail"
            }
        }
    }

    /**
     * The one exception to [checkWhole], only for a warning on a screen too short for both: the warning and the keyboard leave
     * about 35 of the emulator's 360 dp, less than a field's 56. Then the line being typed must show whole, not the field's frame.
     */
    private fun checkWithWarning(top: Float, tag: String) {
        val room = top - compose.onNodeWithTag("view-centre", useUnmergedTree = true).fetchSemanticsNode().boundsInWindow.top
        val n = compose.onNodeWithTag(tag).fetchSemanticsNode()
        if (room >= n.size.height) return checkWhole(top, tag)
        val dp = Ds.ctx.resources.displayMetrics.density
        // the frame starts 8 dp down (its label sits on it); the 24 dp line of text is in the frame's middle
        val line = n.positionInWindow.y + (8 + 28 - 12) * dp
        val seen = n.boundsInWindow
        check(seen.top <= line + 1.5f && seen.bottom >= line + 24 * dp - 1.5f && line + 24 * dp <= top + 1.5f) {
            "$tag: the line at $line..${line + 24 * dp} isn't whole with a warning up: shows $seen, the keyboard starts at $top; $trail"
        }
    }

    /** Types [text] in the field [tag] and checks that it and the [button] beside it show whole above the keyboard, which stays up. */
    private fun type(s: ActivityScenario<MainActivity>, tag: String, text: String, button: String? = null) {
        compose.onNodeWithTag(tag).performScrollTo()
        compose.onNodeWithTag(tag).performTextInput(text)
        val top = keyboardUp(s)
        Ds.shot("kb_$tag")
        checkWhole(top, tag, button)
        // some fields start with a suggestion ("Drone survey", the next marker's number)
        check(typed(tag)?.contains(text) == true) { "$tag holds '${typed(tag)}', not '$text'" }
    }

    private val trail = mutableListOf<String>()
    /** Where the field [tag] is, seen or not, and how far the panel's body is paged or scrolled; for the failure message. */
    private fun note(at: String, tag: String) {
        val n = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val body = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true).fetchSemanticsNodes().joinToString { b ->
            val r = b.config[SemanticsProperties.VerticalScrollAxisRange]
            "${b.config.getOrNull(SemanticsProperties.TestTag) ?: "scrolls"} ${r.value().toInt()} of ${r.maxValue().toInt()} at y ${b.positionInWindow.y.toInt()} h ${b.size.height}"
        }
        trail += "$at: y ${n.positionInWindow.y.toInt()} h ${n.size.height} seen ${n.boundsInWindow.top.toInt()}..${n.boundsInWindow.bottom.toInt()} focused ${n.config.getOrNull(SemanticsProperties.Focused)}; body $body"
        Ds.log("trail $at ${trail.last()}")
    }

    private fun fullSurvey() {
        openMenu(MenuCategory.MISSIONS)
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
        type(s, "fs-tag-new", "North wall", button = "fs-tag-add"); note("typed", "fs-tag-new")
        // pressed with the keyboard still up, as a pilot would
        compose.onNodeWithTag("fs-tag-add").performClick()
        waitFor("the tag stuck on") { "north-wall" in app.surveyMode.state.value.stickyTags }
        note("added", "fs-tag-new"); Ds.shot("kb_added")

        // a warning takes 36 dp of the panel's place while typing: the text stays, and so does the keyboard
        compose.onNodeWithTag("fs-tag-new").performTextInput("South wall")
        // the ninth tag makes a third row, too tall for the column: the body scrolls now, and the field is still in sight
        val before = keyboardUp(s); note("typed again", "fs-tag-new"); Ds.shot("kb_typed_again")
        checkWhole(before, "fs-tag-new", "fs-tag-add")
        Ds.demoWaitingForLandingConfirm(farM = 1000.0)
        waitFor("the warning") { has("Confirm landing") && has("+1 more", substring = true) }
        val top = keyboardUp(s); note("warning", "fs-tag-new")
        Ds.shot("kb_warning")
        check(typed("fs-tag-new") == "South wall") { "the warning lost the typed tag: '${typed("fs-tag-new")}'" }
        checkWithWarning(top, "fs-tag-new")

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
}
