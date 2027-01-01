package com.dronesurvey.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.app.data.SurveyLog
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.ClipState
import com.dronesurvey.core.SurveyClip
import com.dronesurvey.core.SurveyClips
import com.dronesurvey.core.SurveyExport
import com.dronesurvey.core.SurveyRecord
import com.dronesurvey.core.SurveyRecords
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The survey log in demo mode: a photo and a video taken with the on-screen shutter each get a record (marked demo) with the
 * demo drone's pretend file names matched to them; a video also gets one sample a second while it records; the records
 * and clips are saved on the phone; the records panel lists them; exports leave location out unless it is included for
 * one copy. Evidence for the app's side only, NOT for what a real drone reports (file names, gimbal angles, recording state).
 */
@RunWith(AndroidJUnit4::class)
class SurveyLogAppTest : DemoAppTestBase() {
    private fun records(): List<SurveyRecord> = Ds.app().survey.records.value
    private fun clips(): List<SurveyClip> = Ds.app().survey.clips.clips.value
    private fun waitFor(what: String, ms: Long = 8_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }
        check(ok()) { "survey log: $what" }
    }
    private fun mode(m: CameraMode) {
        compose.runOnUiThread { Ds.demoDrone().setCameraMode(m) {} }
        waitFor("camera switches to $m") { Ds.app().telemetry.value.cameraMode == m }
        compose.waitForIdle()
    }
    private fun tag(t: String) = compose.onNodeWithTag(t, useUnmergedTree = true)
    private fun tagShown(t: String) = runCatching { compose.onNodeWithTag(t, useUnmergedTree = true).assertExists() }.isSuccess
    private fun textOf(t: String): String =
        runCatching { tag(t).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }.getOrNull() ?: ""
    private val exportDir get() = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "survey-export")
    private fun exportFiles() = exportDir.listFiles()?.size ?: 0

    @Test fun survey_log_records_and_exports() {
        launch()
        waitFor("saved records read") { Ds.app().survey.loaded && Ds.app().survey.clips.loaded }
        val before = records().size
        val clipsBefore = clips().size

        // a photo from the shutter: one record, then the drone's file name on it
        mode(CameraMode.PHOTO)
        desc("Take photo").performClick(); compose.waitForIdle()
        waitFor("photo gets a record") { records().size == before + 1 }
        val photo = records().first()
        check(photo.kind == CaptureKind.PHOTO) { "newest record is ${photo.kind}, not a photo" }
        check(photo.demo && SurveyRecords.FLAG_DEMO in photo.flags) { "demo photo isn't marked demo: ${photo.flags}" }
        check(photo.position != null && photo.heightAboveTakeoffM != null && photo.cameraHeadingDeg != null) { "photo record lacks position, height or heading: $photo" }
        waitFor("photo gets the demo drone's file name") { records().first { it.id == photo.id }.droneFiles.any { it.startsWith("DEMO_") && it.endsWith(".JPG") } }

        // a video: start and stop records, the video's file name on both, and a clip with samples
        mode(CameraMode.VIDEO)
        desc("Start recording").performClick(); compose.waitForIdle()
        waitFor("video start gets a record") { records().firstOrNull()?.kind == CaptureKind.VIDEO_START }
        Thread.sleep(2200)
        desc("Stop recording").performClick(); compose.waitForIdle()
        waitFor("video stop gets a record") { records().firstOrNull()?.kind == CaptureKind.VIDEO_STOP }
        waitFor("video file name on the stop and the start") {
            val r = records(); r.size >= 2 && r[0].droneFiles.any { it.endsWith(".MP4") } && r[1].kind == CaptureKind.VIDEO_START && r[1].droneFiles == r[0].droneFiles
        }
        check(records().size == before + 3) { "expected ${before + 3} records, have ${records().size}" }
        waitFor("the video gets a finished clip") { clips().size == clipsBefore + 1 && clips().first().state == ClipState.DONE }

        // saved in the app's own storage, one line per record
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "survey/records.jsonl")
        waitFor("records saved to files/survey/records.jsonl") {
            file.exists() && file.readLines().filter { it.isNotBlank() }.mapNotNull { SurveyRecords.fromJson(it) }.let { l -> l.size == before + 3 && l.last().droneFiles.isNotEmpty() }
        }

        // the panel lists the photo and the clip, newest first; the photo opens its saved reading with the drone's file name
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-records").performClick(); compose.waitForIdle()   // pack 07 menu: Tools
        compose.onNodeWithTag("menu-survey").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("Survey records panel opens") { tagShown("survey-panel") }
        val photoNo = records().count { it.kind == CaptureKind.PHOTO }
        val clipNo = clips().size
        check(tagShown("survey-row-clip-$clipNo")) { "panel doesn't list the clip as Clip $clipNo" }
        Ds.shot("survey_1_panel")
        compose.onNodeWithTag("survey-row-photo-$photoNo").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("photo details open") { tagShown("survey-record-detail") }
        check(has("DEMO_", substring = true)) { "photo details don't show the drone's file name" }
        Ds.shot("survey_2_photo")
        compose.onNodeWithTag("survey-record-back").performClick(); compose.waitForIdle()

        // exports: each written, readable, and accepted by the share sheet's file provider
        val app = Ds.app()
        val rows = records().size + clips().sumOf { 1 + it.samples.size + it.gaps.size }
        for (f in SurveyLog.Format.entries) {
            if (f == SurveyLog.Format.SUBTITLES) {
                // subtitles go with one clip only (checked below)
                check(app.survey.unavailable(SurveyLog.Scope.All, f, false) != null) { "subtitles offered for the whole log" }
                continue
            }
            if (f.photogrammetry) {
                // demo photos have no real files, so the photogrammetry exports refuse rather than list them
                val err = runCatching { runBlocking { app.survey.export(SurveyLog.Scope.All, f, true) } }.exceptionOrNull()
                check(err is IllegalStateException && err.message!!.startsWith("No photos")) { "${f.label} export listed demo photos: $err" }
                continue
            }
            val loc = f.needsLocation
            val out = runBlocking { app.survey.export(SurveyLog.Scope.All, f, loc) }
            val text = out.readText()
            when (f) {
                SurveyLog.Format.CSV -> check(text.startsWith(SurveyExport.csvColumns(false).joinToString(",")) && text.split("\r\n").size == rows + 2) {
                    "CSV export (${text.split("\r\n").size} lines, want ${rows + 2}): ${text.take(200)}"
                }
                SurveyLog.Format.JSON -> check(text.contains("\"location_included\":false") && !text.contains("\"lat\"") && text.contains("\"samples\"")) { "JSON export: ${text.take(200)}" }
                SurveyLog.Format.KML -> check(text.contains("<kml") && text.contains("DEMO_")) { "KML export: ${text.take(200)}" }
                SurveyLog.Format.GEOJSON -> check(text.contains("\"FeatureCollection\"") && text.contains("\"video_stop\"")) { "GeoJSON export: ${text.take(200)}" }
                SurveyLog.Format.ODM_GEO, SurveyLog.Format.METASHAPE, SurveyLog.Format.SUBTITLES -> Unit
            }
            check(runCatching { app.survey.shareIntent(out, f) }.isSuccess) { "${f.label} export can't be shared through the file provider" }
        }
        check(app.survey.unavailable(SurveyLog.Scope.All, SurveyLog.Format.KML, includeLocation = false) != null) { "KML is offered without location" }
        assertNoProblems("SurveyLogAppTest")
    }

    /**
     * Survey logging switches, the survey strip, one sample a second while a demo video records, a storage error that only
     * pauses logging (and leaves a gap), the clip timeline, and an export that stays private unless location is included.
     */
    @Test fun survey_strip_clip_samples_and_private_export() {
        launch()
        val app = Ds.app()
        waitFor("saved clips read") { app.survey.clips.loaded }

        // Menu > Records > Survey logging: show the strip (saving is on by default)
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-records").performClick(); compose.waitForIdle()   // pack 07 menu: Tools
        compose.onNodeWithTag("menu-survey-logging").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("Survey logging panel opens") { tagShown("survey-logging-panel") }
        check(app.settings.settings.value.surveySave && !app.settings.settings.value.surveyStrip) { "defaults aren't saving on, strip off: ${app.settings.settings.value}" }
        compose.onNodeWithTag("survey-strip-switch").performClick(); compose.waitForIdle()
        waitFor("strip setting on") { app.settings.settings.value.surveyStrip }
        check(app.settings.settings.value.surveySave) { "showing the strip changed saving" }
        Ds.shot("survey_3_logging")
        desc("Close").performClick(); compose.waitForIdle()

        // the strip: live values from the demo drone; a reported tilt isn't marked approximate
        waitFor("survey strip shows") { tagShown("survey-strip") }
        waitFor("strip shows the drone's position") { textOf("survey-strip-position").let { it.contains("° N") || it.contains("° S") } }
        check(!textOf("survey-strip-pitch").startsWith("≈")) { "reported tilt shown as approximate: ${textOf("survey-strip-pitch")}" }
        tag("survey-strip-toggle").performClick(); compose.waitForIdle()
        check(!tagShown("survey-strip-pitch")) { "strip didn't fold" }
        tag("survey-strip-toggle").performClick(); compose.waitForIdle()
        check(tagShown("survey-strip-pitch")) { "strip didn't unfold" }

        // a video: one sample a second from the recording state, counted on the strip as they are saved
        mode(CameraMode.VIDEO)
        val clipsBefore = clips().size
        desc("Start recording").performClick(); compose.waitForIdle()
        waitFor("a clip starts from the recording state") { app.survey.clips.current.value != null }
        waitFor("3 samples saved", ms = 10_000) { (app.survey.clips.current.value?.savedSamples ?: 0) >= 3 }
        waitFor("strip shows REC and saved samples") { tagShown("survey-strip-rec") && textOf("survey-strip-samples").contains("saved") }
        Ds.shot("survey_4_strip_rec")

        // phone storage fails: logging pauses with a gap, the camera keeps recording, Retry only checks storage
        app.survey.failWritesForTest = true
        waitFor("storage problem reported", ms = 10_000) { app.survey.storageProblem.value != null }
        waitFor("storage panel shows") { tagShown("survey-storage-panel") }
        check(has("Survey log can't save", substring = true)) { "no banner line for the storage problem" }
        check(app.telemetry.value.recording) { "the camera stopped recording because of a logging error" }
        Ds.shot("survey_5_storage")
        compose.onNodeWithTag("survey-retry").performClick(); compose.waitForIdle()
        Thread.sleep(500)
        check(app.survey.storageProblem.value != null) { "retry cleared the problem while storage still fails" }
        app.survey.failWritesForTest = false
        waitFor("retry button ready") { runCatching { compose.onNodeWithTag("survey-retry").assertExists() }.isSuccess && !has("Checking…") }
        compose.onNodeWithTag("survey-retry").performClick(); compose.waitForIdle()
        waitFor("retry clears the problem") { app.survey.storageProblem.value == null }
        Thread.sleep(2200)

        desc("Stop recording").performClick(); compose.waitForIdle()
        waitFor("the clip ends") { clips().size == clipsBefore + 1 && clips().first().state == ClipState.DONE }
        val c = clips().first()
        check(!c.partial) { "a clip started from this app is marked partial" }
        check(c.endReason == SurveyClips.END_RECORDING_STOPPED) { "clip ended for ${c.endReason}" }
        check(c.samples.size >= 4) { "too few samples: ${c.samples.size}" }
        check(c.samples.zipWithNext().all { (a, b) -> b.offsetMs - a.offsetMs >= 900 }) { "samples closer than a second: ${c.samples.map { it.offsetMs }}" }
        check(c.samples.all { it.position != null && it.heightAboveTakeoffM != null }) { "a demo sample lacks position or height" }
        val storageGap = c.gaps.singleOrNull { it.reason == SurveyClips.GAP_STORAGE }
        check(storageGap != null && storageGap.endMs != null) { "no closed storage gap in the clip: ${c.gaps}" }
        if (storageGap != null) check(c.samples.none { storageGap.contains(it.offsetMs, c.endOffsetMs) }) { "samples inside the storage gap" }

        // saved whole after the retry, and reads back the same
        val f = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "survey/clips/${c.id}.jsonl")
        waitFor("clip file saved with an end") { f.exists() && SurveyClips.parse(f.readLines())?.state == ClipState.DONE }
        val back = SurveyClips.parse(f.readLines())
        check(back != null && back.samples.size == c.samples.size && back.gaps == c.gaps) { "clip file differs: ${back?.samples?.size} samples ${back?.gaps}, in memory ${c.samples.size} ${c.gaps}" }

        // private exports: no coordinates; with location: coordinates
        val lat = SurveyRecords.fmt(c.samples.first().position!!.lat, 7)
        val csv = runBlocking { app.survey.exportText(SurveyLog.Scope.Clip(c.id), SurveyLog.Format.CSV, false) }
        val header = csv.substringBefore("\r\n").split(",")
        check("lat" !in header && !csv.contains(lat)) { "private CSV has coordinates" }
        check(csv.split("\r\n").count { it.startsWith("sample,") } == c.samples.size && csv.contains("\r\ngap,")) { "CSV rows aren't one per sample and gap" }
        val json = runBlocking { app.survey.exportText(SurveyLog.Scope.Clip(c.id), SurveyLog.Format.JSON, false) }
        check(!json.contains("\"lat\"") && !json.contains(lat) && json.contains("\"location_included\":false")) { "private JSON has coordinates" }
        val withLoc = runBlocking { app.survey.exportText(SurveyLog.Scope.Clip(c.id), SurveyLog.Format.JSON, true) }
        check(withLoc.contains(lat)) { "JSON with location has no coordinates" }
        val srt = runBlocking { app.survey.exportText(SurveyLog.Scope.Clip(c.id), SurveyLog.Format.SUBTITLES, false) }
        check(srt.startsWith("1\r\n") && srt.contains(" --> ") && srt.contains("UTC") && !srt.contains(lat.take(6))) { "clip subtitles: ${srt.take(200)}" }
        val srtOut = runBlocking { app.survey.export(SurveyLog.Scope.Clip(c.id), SurveyLog.Format.SUBTITLES, false) }
        check(runCatching { app.survey.shareIntent(srtOut, SurveyLog.Format.SUBTITLES) }.isSuccess) { "subtitles can't be shared through the file provider" }

        // the clip in the records panel: timeline, then Export: map formats off without location; location asks first;
        // Keep private leaves it off; Cancel writes nothing
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-records").performClick(); compose.waitForIdle()   // pack 07 menu: Tools
        compose.onNodeWithTag("menu-survey").performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithTag("survey-row-clip-${clips().size}").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("clip timeline opens") { tagShown("clip-timeline") }
        check(textOf("clip-cursor").startsWith("0:00")) { "cursor doesn't start at 0:00: ${textOf("clip-cursor")}" }
        Ds.shot("survey_6_timeline")
        compose.onNodeWithTag("survey-clip-export").performClick(); compose.waitForIdle()
        waitFor("export panel opens") { tagShown("survey-export") }
        compose.onNodeWithTag("export-format-kml").assertIsNotEnabled()
        // a clip can go out as subtitles for its video
        compose.onNodeWithTag("export-format-srt").performScrollTo().performClick(); compose.waitForIdle()
        Ds.shot("survey_8_subtitles")
        checkNoTextCutVertically("export formats")
        compose.onNodeWithTag("export-format-csv").performScrollTo().performClick(); compose.waitForIdle()
        // the format chips wrap onto a second row (#172), so the location row can sit below the panel's fold
        compose.onNodeWithTag("export-location").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("location asks first") { tagShown("survey-location-confirm") }
        Ds.shot("survey_7_location")
        compose.onNodeWithTag("location-keep-private").performClick(); compose.waitForIdle()
        waitFor("back on export, still private") { tagShown("survey-export") && has("Off: no coordinates", substring = true) }
        val files = exportFiles()
        compose.onNodeWithTag("export-cancel").performClick(); compose.waitForIdle()
        check(exportFiles() == files) { "Cancel wrote a file" }
        check(tagShown("survey-clip-detail")) { "Cancel didn't go back to the clip" }

        // saving off: no new records or clips, nothing deleted
        compose.runOnUiThread { app.settings.update { it.copy(surveySave = false) } }
        val recs = records().size
        val cl = clips().size
        desc("Start recording").performClick(); compose.waitForIdle()
        Thread.sleep(2000)
        desc("Stop recording").performClick(); compose.waitForIdle()
        Thread.sleep(800)
        check(records().size == recs && clips().size == cl) { "saving off still logged: ${records().size - recs} records, ${clips().size - cl} clips" }
        compose.runOnUiThread { app.settings.update { it.copy(surveySave = true, surveyStrip = false) } }
        assertNoProblems("SurveyLogAppTest strip")
    }
}
