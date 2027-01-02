package com.dronesurvey.app

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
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
 * Full survey mode in demo mode: Menu › Missions › Full survey mode, survey info typed in, two tags stuck on, MGRS chosen;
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
        compose.onNodeWithTag("menu-cat-missions").performClick(); compose.waitForIdle()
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
        // a press by the node's own action, not a tap at its position: the panel moves while the keyboard comes and goes, and a
        // tap at an old position could land on another chip
        compose.onNodeWithTag("fs-tag-roof").performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle()
        compose.onNodeWithTag("fs-tag-new").performTextInput("North wall")
        // the panel moves up over the keyboard, so close it and bring Add into view before pressing it
        hideKeyboard(s); compose.waitForIdle()
        compose.onNodeWithTag("fs-tag-add").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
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
        compose.onNodeWithTag("menu-cat-missions").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-full-survey").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-tool-records").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("search shows") { tagShown("survey-search") }
        compose.onNodeWithTag("survey-search").performTextInput("tag:roof P-002")
        hideKeyboard(s)
        waitFor("only the second photo") { tagShown("survey-row-photo-2") && !tagShown("survey-row-photo-1") }
        checkNoTextCutVertically("survey records search")
        Ds.shot("fs_5_records_search")
        // the list can lay out again after the keyboard goes (the panel grows back); wait for the row, and say what the list
        // held if it never comes back
        check(runCatching { compose.waitUntil(10_000) { tagShown("survey-row-photo-2") } }.isSuccess) {
            "the P-002 row went away: records ${app.survey.records.value.map { "${it.kind}/${it.photoNumber}/${it.tags}" }}, search ${
                compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes().map { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.EditableText)?.text }
            }, rows ${compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag) }.filter { it.startsWith("survey-row") }}"
        }
        runCatching { tag("survey-row-photo-2").performScrollTo().performSemanticsAction(SemanticsActions.OnClick) }.onFailure { e ->
            throw AssertionError("P-002 row gone after it showed: records ${app.survey.records.value.map { "${it.kind}/${it.photoNumber}/${it.tags}/${it.id.take(6)}" }}, rows ${
                compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true).fetchSemanticsNodes()
                    .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.filter { it.startsWith("survey") }}", e)
        }
        compose.waitForIdle()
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
        compose.onNodeWithTag("menu-cat-missions").performClick(); compose.waitForIdle()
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

    @Test fun control_point_from_averaged_phone_gps_and_nav_calculator() {
        clean()
        File(ctx.filesDir, "survey/gcp.jsonl").delete()
        val s = launch()
        val app = Ds.app()
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-missions").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-full-survey").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-tool-gcp").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("control points page") { tagShown("fs-page-gcp") }
        compose.onNodeWithTag("gcp-name").performTextInput("north gate")
        hideKeyboard(s)
        compose.onNodeWithTag("gcp-start").performScrollTo().performClick(); compose.waitForIdle()
        // the emulator has no real GPS: fixes round a marker, as the phone would give standing on it, a second apart in time
        val marker = com.dronesurvey.core.LatLon(38.9071, -120.8388)
        val rnd = java.util.Random(7)
        val t0 = System.currentTimeMillis()
        for (i in 0 until 40) {
            val p = com.dronesurvey.core.Geo.fromEastNorth(marker, rnd.nextGaussian() * 1.5, rnd.nextGaussian() * 1.5)
            app.phoneGps.feedForTest(com.dronesurvey.app.data.PhoneFix(p, 4f, t0 + i * 3000L))
            Thread.sleep(60)
        }
        waitFor("averaging shows a figure") { textOf("gcp-status").startsWith("Averaging:") }
        Ds.shot("fs_12_gcp_averaging")
        // the averaging figure grows the page, so Save can sit below the fold: scroll to it before tapping
        compose.onNodeWithTag("gcp-save").performScrollTo().performClick()
        // saved at once, not after the ground height lookup, which can take longer than this with a weak signal
        waitFor("point saved") { app.controlPoints.points.value.size == 1 }
        val cp = app.controlPoints.points.value.firstOrNull() ?: error("no control point was saved")
        check(cp.id == 0 && cp.name == "north_gate" && com.dronesurvey.core.Geo.distanceM(cp.position, marker) < 2.0 && cp.estimateM >= 0.5) { "point: $cp" }
        waitFor("row shown") { tagShown("gcp-row-0") }
        val txt = com.dronesurvey.core.GroundControl.pointsTxt(app.controlPoints.points.value)
        // with a ground height it is a data line; without one (no lidar answer on CI) it is left out with a comment
        check(txt.lines().any { (it.startsWith("0 -120.8") && it.contains("north_gate")) || it.startsWith("# north_gate (0) left out") }) { "points.txt: $txt" }
        checkNoTextCutVertically("control points")
        Ds.shot("fs_13_gcp_saved")

        // nav calculator: from the drone to the new pin, and a projected point
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle()
        compose.onNodeWithTag("fs-tool-nav").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("nav page") { tagShown("fs-page-nav") && textOf("nav-result").contains("°") }
        compose.onNodeWithTag("nav-bearing").performTextInput("90")
        compose.onNodeWithTag("nav-feet").performTextInput("500")
        hideKeyboard(s)
        waitFor("projected point") { textOf("nav-point").contains(",") }
        checkNoTextCutVertically("nav calculator")
        Ds.shot("fs_14_nav")
        val spots = app.kml.spots().size
        compose.onNodeWithTag("nav-pin").performScrollTo().performClick()
        waitFor("projected point pinned") { app.kml.spots().size == spots + 1 }
        assertNoProblems("Control points and nav")
    }

    @Test fun site_with_mine_form_and_survey_pdf() {
        clean()
        val s = launch()
        val app = Ds.app()
        waitFor("saved records read") { app.survey.loaded }
        app.surveyMode.setJob(com.dronesurvey.core.SurveyJob("Hillside mine", "24-118", "A. Lee", ""))
        app.sites.noShareForTest = true
        compose.runOnUiThread { Ds.demoDrone().setCameraMode(CameraMode.PHOTO) {} }
        waitFor("photo mode") { app.telemetry.value.cameraMode == CameraMode.PHOTO }
        compose.waitForIdle()
        repeat(3) { i ->
            desc("Take photo").performClick(); compose.waitForIdle()
            waitFor("photo ${i + 1} logged") { app.survey.records.value.size == i + 1 }
            Thread.sleep(1200)
        }

        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-missions").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-full-survey").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("fs-tool-sites").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("site-new-name").performTextInput("Lucky Strike adit")
        hideKeyboard(s)
        compose.onNodeWithTag("site-add").performScrollTo().performClick()
        waitFor("site made and open") { app.sites.sites.value.size == 1 && tagShown("site-summary") }
        compose.onNodeWithTag("site-mine").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("mine-opening-adit").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("mine-hazard-bad_air").performScrollTo().performClick(); compose.waitForIdle()
        for (r in app.survey.records.value) compose.onNodeWithTag("site-offer-${r.id}").performScrollTo().performClick().also { compose.waitForIdle() }
        waitFor("photos and form saved") { app.sites.sites.value.first().let { it.recordIds.size == 3 && it.mine?.opening == com.dronesurvey.core.MineOpening.ADIT && com.dronesurvey.core.MineHazard.BAD_AIR in it.mine!!.hazards } }
        compose.onNodeWithTag("site-summary").performScrollTo()
        checkNoTextCutVertically("site")
        Ds.shot("fs_15_site")

        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle()   // back to the sites list
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle()   // back to the tools
        compose.onNodeWithTag("fs-tool-pdf").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("PDF page") { tagShown("fs-page-pdf") }
        checkNoTextCutVertically("survey pdf")
        Ds.shot("fs_16_pdf")
        compose.onNodeWithTag("pdf-make").performScrollTo().performClick()
        waitFor("PDF written", 20_000) { app.sites.lastPdf.value?.let { it.exists() && it.length() > 1000 } == true }
        val head = app.sites.lastPdf.value!!.inputStream().use { String(it.readNBytes(8), Charsets.ISO_8859_1) }
        check(head.startsWith("%PDF-1.4")) { "not a PDF: $head" }
        assertNoProblems("Sites and PDF")
    }

    @Test fun night_colours_and_in_app_flight_tests() {
        clean()
        File(ctx.filesDir, "survey/flight_tests.json").delete()
        val s = launch()
        val app = Ds.app()
        check(app.flightTests.sections.size >= 10) { "flight tests in the app: ${app.flightTests.sections.size} sections" }
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-missions").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-full-survey").performScrollTo().performClick(); compose.waitForIdle()
        // bright-sun and night are for opposite light: turning night on turns bright-sun off, and Menu › Settings lists both
        compose.runOnUiThread { app.settings.update { it.copy(brightSun = true) } }; compose.waitForIdle()
        compose.onNodeWithTag("fs-night").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("night colours on, bright-sun off") { app.surveyMode.night.value && !app.settings.settings.value.brightSun }
        Ds.shot("fs_17_night_tools")
        compose.onNodeWithTag("fs-tool-tests").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("flight tests page") { tagShown("fs-page-tests") && textOf("ft-summary").startsWith("0 of") }
        Ds.shot("fs_18_flight_tests")
        compose.onNodeWithTag("ft-section-0").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("ft-0-note").performScrollTo().performTextInput("Air 2, firmware 01.02")
        hideKeyboard(s)
        compose.onNodeWithTag("ft-0-pass").performScrollTo().performClick(); compose.waitForIdle()
        // on a slow emulator the first tap can land while the keyboard is still closing; tap once more only if nothing was saved
        runCatching { compose.waitUntil(5_000) { app.flightTests.answers.value.isNotEmpty() } }
        if (app.flightTests.answers.value.isEmpty()) { compose.onNodeWithTag("ft-0-pass").performScrollTo().performClick(); compose.waitForIdle() }
        waitFor("answer saved") { app.flightTests.answers.value.values.any { it.result == com.dronesurvey.core.CheckResult.PASS && it.note.contains("firmware") } }
        checkNoTextCutVertically("flight tests section")
        Ds.shot("fs_19_flight_test_check")
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle()
        waitFor("summary counts it") { textOf("ft-summary").startsWith("1 of") }
        val report = com.dronesurvey.core.FlightTests.report(app.flightTests.sections, app.flightTests.answers.value, "test", null, System.currentTimeMillis())
        check(report.contains("1 pass")) { report }
        assertNoProblems("Night and flight tests")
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
        compose.onNodeWithTag("menu-cat-missions").performClick(); compose.waitForIdle()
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
