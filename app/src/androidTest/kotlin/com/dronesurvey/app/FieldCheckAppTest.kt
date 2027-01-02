package com.dronesurvey.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CaptureKind
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The after-landing field check in demo mode: eight straight-down photos from the circling demo drone, then Survey records ›
 * Field check shows coverage and reshoot spots, Check photos for blur reads the demo drone's pretend previews (every fourth
 * is blurred: DEMO_0004 and DEMO_0008), and Pin reshoot spots adds them to My spots. Evidence for the app's side only, NOT
 * for what a real drone's media manager sends.
 */
@RunWith(AndroidJUnit4::class)
class FieldCheckAppTest : DemoAppTestBase() {
    private fun waitFor(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }
        check(ok()) { "field check: $what" }
    }
    private fun tag(t: String) = compose.onNodeWithTag(t, useUnmergedTree = true)
    private fun tagShown(t: String) = runCatching { tag(t).assertExists() }.isSuccess
    private fun textOf(t: String): String =
        runCatching { tag(t).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }.getOrNull() ?: ""

    @Test fun field_check_finds_blur_and_gaps() {
        // a fresh log, so the demo's file names (DEMO_0001...) aren't shared with photos from other tests
        File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "survey/records.jsonl").delete()
        launch()
        val app = Ds.app()
        waitFor("saved records read") { app.survey.loaded }
        compose.runOnUiThread { Ds.demoDrone().setCameraMode(CameraMode.PHOTO) {}; Ds.demoDrone().setGimbalPitch(-90.0) {} }
        waitFor("camera in photo mode, pointing down") { app.telemetry.value.cameraMode == CameraMode.PHOTO && (app.telemetry.value.gimbalPitchDeg ?: 0.0) < -85 }
        compose.waitForIdle()

        repeat(8) { i ->
            desc("Take photo").performClick(); compose.waitForIdle()
            waitFor("photo ${i + 1} gets its demo file name") {
                app.survey.records.value.count { it.kind == CaptureKind.PHOTO && it.droneFiles.isNotEmpty() } == i + 1
            }
            Thread.sleep(1200)
        }
        check(app.survey.records.value.count { it.footprint.size >= 3 } == 8) { "not every demo photo has a footprint" }

        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-records").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-survey").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("Survey records panel opens") { tagShown("survey-panel") }
        compose.onNodeWithTag("field-check-open").performClick(); compose.waitForIdle()
        waitFor("Field check opens") { tagShown("field-check") }
        check(textOf("field-check-covered").contains("covered by two or more sharp photos")) { "no coverage line: '${textOf("field-check-covered")}'" }
        if (tagShown("field-check-spot-0")) compose.onNodeWithTag("field-check-spot-0").performScrollTo()
        compose.waitForIdle()
        Ds.shot("fieldcheck_1_open")

        compose.onNodeWithTag("field-check-blur").performClick()
        waitFor("all eight previews read", 15_000) { textOf("field-check-blur-summary").startsWith("Checked 8 of 8") }
        compose.waitForIdle()
        val blurred = textOf("field-check-blurred")
        check(blurred.contains("Photo 004") && blurred.contains("Photo 008") && !blurred.contains("Photo 001")) { "blurred list: '$blurred'" }
        check(tagShown("field-check-spot-0")) { "no reshoot spot once two photos are blurred" }
        compose.onNodeWithTag("field-check-blurred").performScrollTo(); compose.waitForIdle()
        Ds.shot("fieldcheck_2_blur")
        check(!has("Reading", substring = true)) { "still reading after the last preview" }

        val spotsBefore = app.kml.spots().size
        compose.onNodeWithTag("field-check-pin").performClick(); compose.waitForIdle()
        waitFor("reshoot spots added to My spots") { app.kml.spots().size > spotsBefore }
        check(app.kml.spots().drop(spotsBefore).all { it.note.startsWith("Reshoot") && it.note.endsWith("(demo)") }) { "pinned notes: ${app.kml.spots().drop(spotsBefore).map { it.note }}" }
        checkNoTextCutVertically("field check")
        Ds.shot("fieldcheck_3_pinned")
        assertNoProblems("FieldCheckAppTest")
    }
}
