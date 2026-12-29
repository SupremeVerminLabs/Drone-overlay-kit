package com.dronesurvey.app

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.CoordMode
import java.io.File
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full survey mode in demo mode: Menu › Tools › Full survey mode, survey info typed in, two tags stuck on, MGRS chosen;
 * then two photos from the shutter get P-001 and P-002 with the job and tags, Survey records finds them by tag and shows
 * the place in MGRS. Evidence for the phone's bookkeeping only: nothing here reaches a drone.
 */
@RunWith(AndroidJUnit4::class)
class FullSurveyAppTest : DemoAppTestBase() {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun waitFor(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }
        check(ok()) { "full survey: $what" }
    }
    private fun tag(t: String) = compose.onNodeWithTag(t, useUnmergedTree = true)
    private fun tagShown(t: String) = runCatching { tag(t).assertExists() }.isSuccess
    private fun textOf(t: String): String =
        runCatching { tag(t).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }.getOrNull() ?: ""
    private fun hideKeyboard(s: androidx.test.core.app.ActivityScenario<MainActivity>) {
        s.onActivity { a -> a.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(a.window.decorView.windowToken, 0) }
        Thread.sleep(600); compose.waitForIdle()
    }

    private fun clean() {
        ctx.getSharedPreferences(com.dronesurvey.app.data.SurveyModeStore.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        File(ctx.filesDir, "survey").deleteRecursively()
    }

    // the next tests start with plain logging and an empty survey log again
    @After fun tidyUp() = clean()

    @Test fun job_tags_and_places_go_on_each_photo() {
        clean()
        val s = launch()
        val app = Ds.app()
        waitFor("saved records read") { app.survey.loaded }

        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-full-survey").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("Full survey mode opens on its tools") { tagShown("full-survey") && tagShown("fs-tool-records") }
        checkNoTextCutVertically("full survey tools")
        Ds.shot("fs_1_tools")

        compose.onNodeWithTag("fs-tab-job").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-job-project").performTextInput("Hillside mine")
        compose.onNodeWithTag("fs-job-job-number").performTextInput("24-118")
        compose.onNodeWithTag("fs-job-surveyor").performTextInput("A. Lee")
        hideKeyboard(s)
        waitFor("job saved") { app.surveyMode.state.value.job.project == "Hillside mine" && app.surveyMode.state.value.job.surveyor == "A. Lee" }
        check(textOf("fs-next-number").contains("P-001")) { "next number line: ${textOf("fs-next-number")}" }
        checkNoTextCutVertically("full survey job")
        Ds.shot("fs_2_job")

        compose.onNodeWithTag("fs-tab-tags").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-tag-roof").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-tag-new").performTextInput("North wall")
        // the panel moves up over the keyboard, so close it and bring Add into view before pressing it
        hideKeyboard(s); compose.waitForIdle()
        compose.onNodeWithTag("fs-tag-add").performScrollTo().performClick()
        waitFor("two tags stuck on") { app.surveyMode.state.value.stickyTags == listOf("roof", "north-wall") }
        checkNoTextCutVertically("full survey tags")
        Ds.shot("fs_3_tags")

        compose.onNodeWithTag("fs-tab-places").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-coord-mgrs").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("MGRS chosen") { app.surveyMode.state.value.coordMode == CoordMode.MGRS }
        checkNoTextCutVertically("full survey places")
        Ds.shot("fs_4_places")
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle()

        // two photos from the shutter
        compose.runOnUiThread { Ds.demoDrone().setCameraMode(CameraMode.PHOTO) {} }
        waitFor("photo mode") { app.telemetry.value.cameraMode == CameraMode.PHOTO }
        compose.waitForIdle()
        val before = app.survey.records.value.size
        desc("Take photo").performClick(); compose.waitForIdle()
        waitFor("first photo logged") { app.survey.records.value.size == before + 1 }
        Thread.sleep(1500)
        desc("Take photo").performClick(); compose.waitForIdle()
        waitFor("second photo logged") { app.survey.records.value.size == before + 2 }
        val (second, first) = app.survey.records.value.take(2)
        check(first.kind == CaptureKind.PHOTO && first.photoNumber == 1 && second.photoNumber == 2) { "numbers: ${first.photoNumber}, ${second.photoNumber}" }
        check(first.tags == listOf("roof", "north-wall") && first.job?.project == "Hillside mine" && first.job?.jobNumber == "24-118") { "first: ${first.job} ${first.tags}" }

        // the saved line keeps them after a reload
        val line = File(ctx.filesDir, "survey/records.jsonl").readLines().last { it.contains(first.id) }
        val back = com.dronesurvey.core.SurveyRecords.fromJson(line)
        check(back?.photoNumber == 1 && back.tags == first.tags) { "saved line: $line" }

        // Survey records, opened from Full survey mode, finds them by tag and shows the place in MGRS
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-full-survey").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-tool-records").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("search shows") { tagShown("survey-search") }
        compose.onNodeWithTag("survey-search").performTextInput("tag:roof P-002")
        hideKeyboard(s)
        waitFor("only the second photo") { tagShown("survey-row-photo-2") && !tagShown("survey-row-photo-1") }
        checkNoTextCutVertically("survey records search")
        Ds.shot("fs_5_records_search")
        compose.onNodeWithTag("survey-row-photo-2").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("detail opens") { tagShown("survey-record-detail") }
        val pos = textOf("survey-record-position")
        check(Regex("""^\d{1,2}[C-X] [A-Z]{2} \d{5} \d{5}$""").matches(pos)) { "position isn't MGRS: $pos" }
        tag("survey-record-number").performScrollTo()
        check(textOf("survey-record-number") == "P-002") { "number row: ${textOf("survey-record-number")}" }
        check(textOf("survey-record-tags").contains("#north-wall")) { "tags row: ${textOf("survey-record-tags")}" }
        Ds.shot("fs_6_record_detail")

        assertNoProblems("Full survey mode")
    }

    @Test fun guide_back_to_a_photo_and_to_a_spot() {
        clean()
        val s = launch()
        val app = Ds.app()
        waitFor("saved records read") { app.survey.loaded }
        compose.runOnUiThread { Ds.demoDrone().setCameraMode(CameraMode.PHOTO) {} }
        waitFor("photo mode") { app.telemetry.value.cameraMode == CameraMode.PHOTO }
        compose.waitForIdle()
        desc("Take photo").performClick(); compose.waitForIdle()
        waitFor("photo logged with its file") { app.survey.records.value.firstOrNull()?.droneFiles?.isNotEmpty() == true }
        val photo = app.survey.records.value.first()
        // as the field check keeps after landing: a preview for the guide card to show
        com.dronesurvey.app.data.PhotoPreviews.save(photo.droneFiles.first(),
            android.graphics.Bitmap.createBitmap(240, 135, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(90, 140, 90)) })

        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-full-survey").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-tab-guide").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-repeat-${photo.id}").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("repeat guide on") { app.surveyMode.guide.value?.recordId == photo.id }
        waitFor("guide line shown in the tab") { textOf("fs-guide-now").isNotBlank() }
        checkNoTextCutVertically("full survey guide")
        Ds.shot("fs_10_guide_tab")
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle()
        // the demo drone keeps circling, so after a few seconds it is away from where the photo was taken
        Thread.sleep(4000)
        waitFor("guide card on the flying screen") { tagShown("guide-card") && textOf("guide-line").isNotBlank() }
        Ds.log("guide: ${textOf("guide-line")}")
        Ds.shot("fs_11_guide_card")
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Stop guiding")).performClick(); compose.waitForIdle()
        waitFor("guide off") { app.surveyMode.guide.value == null && !tagShown("guide-card") }
        assertNoProblems("Guide")
    }

    private fun tapPhoto(x: Float, y: Float) {
        compose.onNodeWithTag("measure-photo").performTouchInput { click(Offset(width * x, height * y)) }
        compose.waitForIdle()
    }

    @Test fun measure_height_distance_and_two_views_on_a_frozen_picture() {
        clean()
        val s = launch()
        val app = Ds.app()
        compose.runOnUiThread { Ds.demoDrone().setGimbalPitch(-35.0) {} }
        waitFor("camera tilted down") { (app.telemetry.value.gimbalPitchDeg ?: 0.0) < -30 }
        compose.waitForIdle()
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-full-survey").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-tool-measure").performScrollTo().performClick()
        waitFor("the picture is frozen") { tagShown("measure-view") }

        // height: base low in the picture, top above it
        tapPhoto(0.5f, 0.85f); tapPhoto(0.5f, 0.6f)
        waitFor("a height") { textOf("measure-result").startsWith("Height ≈") }
        checkNoTextCutVertically("measure height")
        Ds.shot("fs_7_measure_height")
        val spots = app.kml.spots().size
        compose.onNodeWithTag("measure-pin").performClick()
        waitFor("height pinned") { app.kml.spots().size == spots + 1 }

        compose.onNodeWithTag("measure-mode-distance").performClick(); compose.waitForIdle()
        tapPhoto(0.25f, 0.85f); tapPhoto(0.75f, 0.9f)
        waitFor("a distance") { textOf("measure-result").startsWith("Distance ≈") }
        Ds.shot("fs_8_measure_distance")

        // two views: the demo drone circles, so a second picture a few seconds later is from somewhere else
        compose.onNodeWithTag("measure-mode-two_views").performClick(); compose.waitForIdle()
        tapPhoto(0.5f, 0.75f)
        waitFor("first view kept") { app.surveyMode.firstView.value != null }
        Thread.sleep(6000)
        compose.onNodeWithTag("measure-again").performClick()
        waitFor("a new picture") { tagShown("measure-view") && textOf("measure-result").contains("in this picture") }
        tapPhoto(0.5f, 0.75f)
        waitFor("the views were crossed or refused with a reason") {
            textOf("measure-result").let { it.startsWith("Found at") || it.contains("cross at only") || it.contains("behind the drone") || it.contains("same spot") }
        }
        Ds.log("two views: ${textOf("measure-result")}")
        checkNoTextCutVertically("measure two views")
        Ds.shot("fs_9_measure_two_views")
        assertNoProblems("Measure on picture")
    }
}
