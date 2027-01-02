package com.dronesurvey.app

import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Inspection notes in demo mode: Menu › Inspect › Inspection notes, Mark a problem freezes the demo's drawn picture, a drag
 * draws the box, a note is typed, Save places the box's middle on the ground and pins it to My spots; then the report is
 * written with both problems, their stills and the map. Evidence for the app's side only: the demo picture is drawn, so
 * nothing here shows how a real drone's video still looks or how close a real place lands.
 */
@RunWith(AndroidJUnit4::class)
class InspectionAppTest : DemoAppTestBase() {
    private fun waitFor(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }
        check(ok()) { "inspection: $what" }
    }
    private fun tag(t: String) = compose.onNodeWithTag(t, useUnmergedTree = true)
    private fun tagShown(t: String) = runCatching { tag(t).assertExists() }.isSuccess

    private fun markOne(s: androidx.test.core.app.ActivityScenario<MainActivity>, from: Offset, to: Offset, note: String, shot: String?) {
        compose.onNodeWithTag("inspect-mark").performClick()
        waitFor("the still is frozen") { tagShown("inspect-mark-view") }
        compose.onNodeWithTag("inspect-photo").performTouchInput {
            swipe(Offset(width * from.x, height * from.y), Offset(width * to.x, height * to.y), 400)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("inspect-note").performTextInput(note)
        s.onActivity { a ->
            (a.getSystemService(InputMethodManager::class.java)).hideSoftInputFromWindow(a.window.decorView.windowToken, 0)
        }
        Thread.sleep(600); compose.waitForIdle()
        if (shot != null) { checkNoTextCutVertically("mark a problem"); Ds.shot(shot) }
        compose.onNodeWithTag("inspect-save").performClick()
        waitFor("back on the list") { tagShown("inspect-panel") }
    }

    @Test fun mark_problems_and_write_report() {
        File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "inspection").deleteRecursively()
        val s = launch()
        val app = Ds.app()
        compose.runOnUiThread { Ds.demoDrone().setGimbalPitch(-35.0) {} }
        waitFor("camera tilted down") { (app.telemetry.value.gimbalPitchDeg ?: 0.0) < -30 }
        compose.waitForIdle()

        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-inspect").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-inspect").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("Inspection notes opens empty") { tagShown("inspect-panel") && tagShown("inspect-empty") }
        Ds.shot("inspect_1_empty")

        val spotsBefore = app.kml.spots().size
        markOne(s, Offset(0.38f, 0.62f), Offset(0.62f, 0.9f), "Cracked tile by the vent", "inspect_2_box")
        waitFor("first note saved") { app.inspections.notes.value.size == 1 }
        val first = app.inspections.notes.value.first()
        check(first.spot != null) { "the box's middle wasn't placed on the ground: $first" }
        check(first.note == "Cracked tile by the vent" && first.box.usable && first.demo) { "saved note: $first" }
        // the note is listed at once; its still is written to disk a moment later, off the main thread
        waitFor("still saved") { File(app.inspections.photoFile(first.id).path).length() > 5_000 }
        waitFor("pinned to My spots") { app.kml.spots().size == spotsBefore + 1 }
        check(app.kml.spots().last().note.startsWith("Problem 1: Cracked tile")) { "pin note: ${app.kml.spots().last().note}" }

        markOne(s, Offset(0.1f, 0.7f), Offset(0.3f, 0.95f), "Rust on the flashing", null)
        waitFor("second note saved") { app.inspections.notes.value.size == 2 }
        waitFor("list shows both") { tagShown("inspect-row-1") }
        compose.waitForIdle()
        checkNoTextCutVertically("inspection notes list")
        Ds.shot("inspect_3_list")

        val report = runBlocking { app.inspections.writeReport("Barn roof", "test") }.readText()
        check(report.contains("2 problems") && report.contains("Cracked tile by the vent") && report.contains("Rust on the flashing")) { "report text" }
        check(report.split("data:image/jpeg;base64,").size == 3) { "report doesn't hold both stills" }
        check(report.contains("<svg")) { "report has no map" }
        check(report.contains("Demo:")) { "demo report isn't marked as demo" }

        // removing one keeps the other and deletes its still
        val gone = app.inspections.notes.value.last()
        compose.onNodeWithTag("inspect-row-1").performScrollTo()
        desc("Remove problem 2").performClick()
        waitFor("one removed") { app.inspections.notes.value.size == 1 }
        waitFor("its still deleted") { !app.inspections.photoFile(gone.id).exists() }
        assertNoProblems("InspectionAppTest")
    }
}
