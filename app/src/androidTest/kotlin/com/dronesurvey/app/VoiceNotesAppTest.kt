package com.dronesurvey.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.data.VoiceCapture
import com.dronesurvey.core.VoiceNotes
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spoken field notes in demo mode, with a pretend microphone and speech-to-text (the CI emulator runs with no audio): holding
 * Note still records and pins the note where the camera centre meets the ground; a brush past it or sliding off keeps nothing;
 * the Note button sits clear of the flight and camera controls; KML / KMZ files lists the note with a play button. Evidence for
 * the app's side only, NOT for a real phone's microphone or its on-device speech-to-text.
 */
@RunWith(AndroidJUnit4::class)
class VoiceNotesAppTest : DemoAppTestBase() {
    private class FakeMic : VoiceCapture {
        var started = 0
        override fun start(file: File, onFail: () -> Unit): Boolean {
            started++
            file.writeBytes(VoiceNotes.wavHeader(48_000) + ByteArray(48_000))   // 1.5 s of silence
            return true
        }
        override fun stop(): Long = 1_500
    }

    private fun waitFor(what: String, ms: Long = 15_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }
        check(ok()) { "voice notes: $what" }
    }
    private fun tag(t: String) = compose.onNodeWithTag(t, useUnmergedTree = true)
    private fun tagShown(t: String) = runCatching { tag(t).assertExists() }.isSuccess
    private fun voiceSpots() = Ds.app().kml.spots().filter { VoiceNotes.audioFile(it.note) != null }

    /** Holds the Note button for [holdMs] of test time; [slideOff] drags the finger well off it before letting go. */
    private fun holdNote(holdMs: Long, slideOff: Boolean = false, shotWhileHeld: String? = null) {
        compose.mainClock.autoAdvance = false
        try {
            tag("voice-note").performTouchInput { down(center) }
            var t = 0L
            while (t < holdMs) { compose.mainClock.advanceTimeBy(100); t += 100 }
            if (shotWhileHeld != null) {
                check(tagShown("voice-note-recording")) { "no recording line while Note is held" }
                Ds.shot(shotWhileHeld)
            }
            if (slideOff) compose.onRoot().performTouchInput { moveBy(Offset(-400f, -200f)) }
            compose.mainClock.advanceTimeBy(100)
            compose.onRoot().performTouchInput { up() }
            compose.mainClock.advanceTimeBy(100)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
    }

    @Test fun voice_note_is_pinned_where_the_camera_points() {
        val mic = FakeMic()
        launch()
        val app = Ds.app()
        app.voiceNotes.capture = { mic }
        app.voiceNotes.needsMicPermission = false
        app.voiceNotes.transcribe = { "dead oak leaning over the north fence" }
        compose.runOnUiThread { Ds.demoDrone().setGimbalPitch(-60.0) {} }
        waitFor("camera tilted down with a fresh position") {
            val t = app.telemetry.value
            t.stateFresh && t.position?.valid == true && (t.gimbalPitchDeg ?: 0.0) < -55
        }
        waitFor("Note button shown") { tagShown("voice-note") }
        compose.waitForIdle()
        Ds.shot("voice_1_button")

        // the Note button is clear of Land, Return home and the camera keys, and fully on screen
        val win = window(scenario!!)
        val ts = listOfNotNull(target("Note button", tag("voice-note")), target("Land button", button("Land")),
            target("Return home button", button("Return home")), target("Exposure key", tag("camera-exposure")))
        checkInsideAndUnclipped(ts, win, "flight screen")
        checkNoOverlap(ts, "flight screen")

        // a brush past it (shorter than the hold) records nothing
        val before = voiceSpots().size
        holdNote(200)
        Thread.sleep(500)
        check(mic.started == 0) { "a 0.2 s touch started a recording" }

        // hold, speak, let go: pinned in My spots with the words and the audio file
        holdNote(VoiceNotes.ARM_MS + 1_500, shotWhileHeld = "voice_2_recording")
        check(mic.started == 1) { "holding Note didn't start a recording (started ${mic.started})" }
        waitFor("voice note pinned") { voiceSpots().size == before + 1 }
        val n = voiceSpots().lastOrNull()
        check(n?.note?.startsWith("Voice note: \"dead oak leaning over the north fence\", camera centre") == true) { "note: ${n?.note}" }
        check(n?.note?.contains("(demo)") == true) { "demo note not marked: ${n?.note}" }
        val audio = n?.note?.let { VoiceNotes.audioFile(it) }
        check(audio != null && File(app.voiceNotes.dir, audio).isFile) { "audio file missing: $audio" }
        val drone = app.telemetry.value.position
        check(drone != null && n != null && com.dronesurvey.core.Geo.distanceM(drone, n.position) > 5.0) {
            "pin is at the drone, not where the tilted camera points: ${n?.position} vs $drone"
        }
        check(!app.telemetry.value.landing && !app.telemetry.value.goingHome) { "a voice note changed what the drone is doing" }
        compose.waitForIdle()
        Ds.shot("voice_3_pinned")

        // hold, then slide off: thrown away, audio deleted
        val files = app.voiceNotes.dir.listFiles()?.size ?: 0
        Thread.sleep(1100)   // a new second, so the next recording gets its own file name
        holdNote(VoiceNotes.ARM_MS + 900, slideOff = true)
        Thread.sleep(1500)
        check(mic.started == 2) { "the second hold didn't record" }
        check(voiceSpots().size == before + 1) { "a note slid off was still pinned" }
        check((app.voiceNotes.dir.listFiles()?.size ?: 0) == files) { "a thrown-away note left its audio file" }

        // KML / KMZ files lists it with a play button
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-layers").performClick(); compose.waitForIdle()
        button("KML / KMZ files").performClick(); compose.waitForIdle()
        waitFor("voice note listed") { tagShown("voice-note-play-0") }
        tag("voice-note-play-0").performScrollTo(); compose.waitForIdle()
        check(has("dead oak leaning over the north fence", substring = true)) { "the note's words aren't listed" }
        checkNoTextCutVertically("voice notes list")
        Ds.shot("voice_4_list")
        assertNoProblems("VoiceNotesAppTest")
    }

    /** A phone whose storage can't be written: the note ends at once while Note is still held, nothing is pinned, no file is left. */
    @Test fun voice_note_that_cannot_be_written_is_not_pinned() {
        launch()
        val app = Ds.app()
        app.voiceNotes.capture = {
            object : VoiceCapture {
                override fun start(file: File, onFail: () -> Unit): Boolean { file.writeBytes(VoiceNotes.wavHeader(0)); onFail(); return true }
                override fun stop(): Long = -1
            }
        }
        app.voiceNotes.needsMicPermission = false
        waitFor("fresh position") { app.telemetry.value.let { it.stateFresh && it.position?.valid == true } }
        waitFor("Note button shown") { tagShown("voice-note") }
        val before = voiceSpots().size
        val files = app.voiceNotes.dir.listFiles()?.size ?: 0
        compose.mainClock.autoAdvance = false
        try {
            tag("voice-note").performTouchInput { down(center) }
            var t = 0L
            while (t < VoiceNotes.ARM_MS + 1_000) { compose.mainClock.advanceTimeBy(100); t += 100 }
            check(!tagShown("voice-note-recording")) { "the button still shows recording after the write failed" }
            compose.onRoot().performTouchInput { up() }
            compose.mainClock.advanceTimeBy(100)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        Thread.sleep(1_000)
        check(voiceSpots().size == before) { "a note that couldn't be written was pinned" }
        check((app.voiceNotes.dir.listFiles()?.size ?: 0) == files) { "the broken audio file was left behind" }
    }
}
