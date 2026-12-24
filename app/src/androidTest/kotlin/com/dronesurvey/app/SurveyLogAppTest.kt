package com.dronesurvey.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.app.data.SurveyLog
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.SurveyRecord
import com.dronesurvey.core.SurveyRecords
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The survey log in demo mode: a photo and a video taken with the on-screen shutter each get a record (marked demo) with the
 * demo drone's pretend file names matched to them, the records are saved on the phone, the Survey log panel lists them, and
 * the CSV, KML and GeoJSON exports are written and can be handed to the share sheet. Evidence for the app's side only, NOT
 * for what a real drone reports (file names, gimbal angles).
 */
@RunWith(AndroidJUnit4::class)
class SurveyLogAppTest : DemoAppTestBase() {
    private fun records(): List<SurveyRecord> = Ds.app().survey.records.value
    private fun waitFor(what: String, ms: Long = 8_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }
        check(ok()) { "survey log: $what" }
    }
    private fun mode(m: CameraMode) {
        compose.runOnUiThread { Ds.demoDrone().setCameraMode(m) {} }
        waitFor("camera switches to $m") { Ds.app().telemetry.value.cameraMode == m }
        compose.waitForIdle()
    }

    @Test fun survey_log_records_and_exports() {
        launch()
        waitFor("saved records read") { Ds.app().survey.loaded }
        val before = records().size

        // a photo from the shutter: one record, then the drone's file name on it
        mode(CameraMode.PHOTO)
        desc("Take photo").performClick(); compose.waitForIdle()
        waitFor("photo gets a record") { records().size == before + 1 }
        val photo = records().first()
        check(photo.kind == CaptureKind.PHOTO) { "newest record is ${photo.kind}, not a photo" }
        check(photo.demo && SurveyRecords.FLAG_DEMO in photo.flags) { "demo photo isn't marked demo: ${photo.flags}" }
        check(photo.position != null && photo.heightAboveTakeoffM != null && photo.cameraHeadingDeg != null) { "photo record lacks position, height or heading: $photo" }
        waitFor("photo gets the demo drone's file name") { records().first { it.id == photo.id }.droneFiles.any { it.startsWith("DEMO_") && it.endsWith(".JPG") } }

        // a video: start and stop records, the video's file name on both
        mode(CameraMode.VIDEO)
        desc("Start recording").performClick(); compose.waitForIdle()
        waitFor("video start gets a record") { records().firstOrNull()?.kind == CaptureKind.VIDEO_START }
        Thread.sleep(1200)
        desc("Stop recording").performClick(); compose.waitForIdle()
        waitFor("video stop gets a record") { records().firstOrNull()?.kind == CaptureKind.VIDEO_STOP }
        waitFor("video file name on the stop and the start") {
            val r = records(); r.size >= 2 && r[0].droneFiles.any { it.endsWith(".MP4") } && r[1].kind == CaptureKind.VIDEO_START && r[1].droneFiles == r[0].droneFiles
        }
        check(records().size == before + 3) { "expected ${before + 3} records, have ${records().size}" }

        // saved in the app's own storage, one line per record
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "survey/records.jsonl")
        waitFor("records saved to files/survey/records.jsonl") {
            file.exists() && file.readLines().filter { it.isNotBlank() }.mapNotNull { SurveyRecords.fromJson(it) }.let { l -> l.size == before + 3 && l.last().droneFiles.isNotEmpty() }
        }

        // the panel lists them, newest first
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-survey").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("Survey log panel opens") { runCatching { compose.onNodeWithTag("survey-panel").assertExists() }.isSuccess }
        check(has("Video stop")) { "panel doesn't list the video stop" }
        check(has("DEMO_", substring = true)) { "panel doesn't show the drone's file names" }
        Ds.shot("survey_1_panel")

        // exports: each written, readable, and accepted by the share sheet's file provider
        val app = Ds.app()
        for (f in SurveyLog.Format.entries) {
            val out = runBlocking { app.survey.export(f) }
            val text = out.readText()
            when (f) {
                SurveyLog.Format.CSV -> check(text.startsWith(SurveyRecords.CSV_COLUMNS.joinToString(",")) && text.split("\r\n").size == before + 3 + 2) { "CSV export: ${text.take(200)}" }
                SurveyLog.Format.KML -> check(text.contains("<kml") && text.contains("DEMO_")) { "KML export: ${text.take(200)}" }
                SurveyLog.Format.GEOJSON -> check(text.contains("\"FeatureCollection\"") && text.contains("\"video_stop\"")) { "GeoJSON export: ${text.take(200)}" }
            }
            check(runCatching { app.survey.shareIntent(out, f) }.isSuccess) { "${f.label} export can't be shared through the file provider" }
        }
        assertNoProblems("SurveyLogAppTest")
    }
}
