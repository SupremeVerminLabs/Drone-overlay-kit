package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.CameraHolder
import com.dronesurvey.core.CompanionFrame
import com.dronesurvey.core.CompanionMode
import com.dronesurvey.core.CompanionWire
import com.dronesurvey.core.Msg
import com.dronesurvey.core.Geo
import com.dronesurvey.core.PairInfo
import com.dronesurvey.core.PathCheck
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Second phone (docs/COMPANION.md), both sides on one emulator in demo mode: the main side shares, the second side joins
 * over the emulator's own network address, gets telemetry and drawn video, asks for the camera in Shared camera (only a
 * suggestion until the main side gives it), has its asks ignored while the main side moves the camera, drops a pin (into My spots) and suggests a path that opens in the mission review.
 * Evidence for the link and the rules on one device; not for two real phones on Wi-Fi, and nothing here talks to a drone.
 */
@RunWith(AndroidJUnit4::class)
class CompanionDemoTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun waitFor(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }.onFailure { check(false) { "timed out: $what" } }
    }

    @Test fun twoSidesOnOnePhone() {
        launch()
        val app = Ds.app()

        // main side: Menu › Tools › Second phone › Start sharing
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-companion").performScrollTo().performClick(); compose.waitForIdle()
        waitFor("Second phone panel") { tagged("companion-panel").isNotEmpty() }
        compose.onNodeWithTag("companion-start").performClick()
        waitFor("sharing with an address") { app.companion.view.value.pair?.addresses?.isNotEmpty() == true }
        compose.waitForIdle(); Thread.sleep(800)
        Ds.shot("companion_01_sharing")
        check(tagged("companion-qr").isNotEmpty()) { "no QR on the sharing panel" }
        val pair = app.companion.view.value.pair
        Ds.log("companion pair: ${pair?.toQr()}")
        if (pair == null || pair.addresses.isEmpty()) { assertNoProblems("CompanionDemoTest"); return }

        // a phone that found this one nearby (no code) asks the pilot; Decline refuses it. Over TLS pinned to the QR's key.
        check(pair.fp?.length == 64) { "no key fingerprint in the pairing info" }
        val answers = java.util.Collections.synchronizedList(mutableListOf<String>())
        Thread {
            runCatching {
                val a = pair.addresses.first()
                val (s, _) = com.dronesurvey.app.companion.LinkTls.client(java.net.Socket(a, pair.port), a, pair.port, pair.fp)
                val o = java.io.DataOutputStream(java.io.BufferedOutputStream(s.getOutputStream())); val i = java.io.DataInputStream(java.io.BufferedInputStream(s.getInputStream()))
                CompanionWire.write(o, CompanionWire.msg("hello", "code" to "", "name" to "Test phone", "id" to "test-${System.nanoTime()}", "live" to 0)); o.flush()
                repeat(2) { (CompanionWire.read(i) as? CompanionFrame.Json)?.let { f -> answers += f.type + ":" + (Msg.str(f.msg, "why") ?: "") } }
                s.close()
            }.onFailure { answers += "error:${it.message}" }
        }.start()
        waitFor("the pilot is asked") { app.companion.view.value.asking == "Test phone" }
        compose.waitForIdle(); Thread.sleep(800)
        Ds.shot("companion_easy_01_pilot_asked")
        check(tagged("companion-ask").isNotEmpty()) { "no Allow / Decline card for the pilot" }
        compose.onNodeWithTag("companion-ask-decline").performClick()
        waitFor("declined phone refused") { answers.any { it.startsWith("refused") } }
        Ds.log("declined phone got: $answers")
        check(answers.firstOrNull()?.startsWith("asking") == true) { "the phone wasn't told to wait for the pilot: $answers" }

        // a wrong code is refused (this opens the second phone screen, so it comes after the pilot's card)
        compose.runOnUiThread { app.companionClient.connect(pair.copy(code = if (pair.code == "000000") "111111" else "000000")) }
        waitFor("wrong code refused") { app.companionClient.view.value.error?.contains("Wrong code") == true }

        // second side: join as a phone found nearby would (no code); the pilot allows it
        compose.runOnUiThread { app.companionClient.connect(pair.nearby()) }
        waitFor("second side waits for the pilot") { app.companionClient.view.value.waiting }
        compose.waitForIdle(); Thread.sleep(800)
        Ds.shot("companion_easy_02_second_waiting")
        compose.runOnUiThread { app.companion.answer(true) }
        waitFor("joined") { app.companionClient.view.value.connected && app.companion.view.value.peer != null }
        waitFor("telemetry and a drawn video frame") { app.companionClient.view.value.let { it.telemetry.position != null && it.frame != null } }
        compose.waitForIdle(); Thread.sleep(1500)
        Ds.shot("companion_02_second_watching")

        // View only: asking does nothing and the pilot can't give the camera
        compose.runOnUiThread { app.companionClient.takeCamera() }
        Thread.sleep(800)
        check(app.companion.view.value.holder == CameraHolder.MAIN && !app.companion.view.value.cameraAsked) { "the camera was asked for or lent in View only" }

        // Shared camera: asking is only a suggestion; a tilt before the pilot gives the camera is shown, never applied
        compose.runOnUiThread { app.companion.setMode(CompanionMode.SHARED) }
        waitFor("mode reached the second side") { app.companionClient.view.value.mode == CompanionMode.SHARED }
        compose.waitForIdle(); Thread.sleep(800)
        Ds.shot("companion_03a_second_suggestions_only")
        check(tagged("companion-camera-card").isEmpty()) { "the old camera card still covers the second side's video" }
        val pitch0 = app.telemetry.value.gimbalPitchDeg ?: 0.0
        compose.runOnUiThread { app.companionClient.takeCamera() }
        waitFor("pilot sees the ask") { app.companion.view.value.cameraAsked }
        check(app.companion.view.value.holder == CameraHolder.MAIN) { "asking gave the camera without the pilot" }
        compose.runOnUiThread { app.companionClient.tilt(-60.0, force = true) }
        waitFor("pilot sees the suggestion") { app.companion.view.value.suggestion?.contains("-60") == true }
        Thread.sleep(800)
        check(kotlin.math.abs((app.telemetry.value.gimbalPitchDeg ?: 0.0) - pitch0) < 5) { "a suggested tilt moved the gimbal" }
        Ds.shot("companion_03b_main_sees_suggestion")

        // the pilot gives the camera once; then the second side's tilt goes straight to the drone
        Thread.sleep(com.dronesurvey.core.CameraHandoff.BUSY_MS)
        compose.runOnUiThread { app.companion.give() }
        waitFor("second side has the camera") { app.companionClient.view.value.holder == CameraHolder.SECOND && app.companion.view.value.holder == CameraHolder.SECOND }
        compose.runOnUiThread { app.companionClient.tilt(-45.0, force = true) }
        waitFor("tilt applied on the demo drone") { (app.telemetry.value.gimbalPitchDeg ?: 0.0) < -40.0 }
        compose.waitForIdle(); Thread.sleep(800)
        Ds.shot("companion_03_second_has_camera")

        // the main side moves the camera: the second side keeps it, but its tilt is ignored until the camera is still
        compose.runOnUiThread { app.companion.mainActed() }
        compose.runOnUiThread { app.companionClient.tilt(-10.0, force = true) }
        Thread.sleep(800)
        check(app.companion.view.value.holder == CameraHolder.SECOND) { "the main side acting took the camera away" }
        check((app.telemetry.value.gimbalPitchDeg ?: 0.0) < -40.0) { "a second-side tilt went through while the main side was moving the camera" }
        Thread.sleep(com.dronesurvey.core.CameraHandoff.BUSY_MS)
        compose.runOnUiThread { app.companionClient.tilt(-20.0, force = true) }
        waitFor("tilt applied once the camera was still") { (app.telemetry.value.gimbalPitchDeg ?: -90.0) > -25.0 }

        // the pilot takes it back at any time
        compose.runOnUiThread { app.companion.takeBack() }
        waitFor("main side took the camera back") { app.companionClient.view.value.holder == CameraHolder.MAIN && app.companion.view.value.holder == CameraHolder.MAIN }

        // a pin goes to My spots
        val home = app.telemetry.value.home!!
        val spotsBefore = app.kml.spots().size
        compose.runOnUiThread { app.companionClient.pin(Geo.fromEastNorth(home, 40.0, 60.0), "Mine portal") }
        waitFor("pin saved as a spot") { app.kml.spots().size == spotsBefore + 1 }

        // a suggested path waits for the pilot, then opens in the mission review (nothing flies)
        compose.runOnUiThread { app.companionClient.sendPath(listOf(Geo.fromEastNorth(home, 30.0, 30.0), Geo.fromEastNorth(home, 90.0, 40.0), Geo.fromEastNorth(home, 90.0, 120.0)), 40.0, "") }
        waitFor("path reached the main side") { app.companion.view.value.path != null }
        waitFor("path checks done", ms = 90_000) { app.companion.view.value.path?.checks != null }
        Ds.log("companion checks: " + app.companion.view.value.path?.checks?.joinToString(" | ") { "${it.title}=${it.status}: ${it.text}" })
        val checks = app.companion.view.value.path?.checks
        var err: String? = "not run"
        compose.runOnUiThread { err = app.companion.reviewPath() }
        check(err == null) { "review as mission failed: $err" }
        waitFor("opened as a mission") { app.missions.open.value != null }
        waitFor("second side told") { app.companionClient.view.value.path?.state == "approved" }
        check(app.sticks.view.value.motion == null) { "something started moving after the path was opened" }

        // the card's failed checks are in the mission, and still there after closing it and opening it from the library
        val opened = app.missions.open.value!!
        check(opened.mission.pathChecks == PathCheck.forReview(checks, opened.mission)) { "the review lost the path checks: ${opened.mission.pathChecks}" }
        val libraryId = opened.libraryId
        check(libraryId != null) { "the suggested path's mission isn't in the library" }
        compose.runOnUiThread { app.missions.close() }
        waitFor("mission closed") { app.missions.open.value == null }
        compose.runOnUiThread { app.missions.openLibrary(libraryId) }
        waitFor("mission opened from the library") { app.missions.open.value != null }
        check(app.missions.open.value!!.mission.pathChecks == opened.mission.pathChecks) { "the library's copy lost the path checks" }

        // link loss: the main side's camera control and peer clear at once
        compose.runOnUiThread { app.companion.setMode(CompanionMode.SHARED) }
        compose.runOnUiThread { app.companionClient.leave() }
        waitFor("main side saw the second side leave") { app.companion.view.value.peer == null && app.companion.view.value.holder == CameraHolder.MAIN }

        // allowed once: the same phone joins again without asking
        compose.runOnUiThread { app.companionClient.connect(pair.nearby()) }
        waitFor("allowed phone joins again") { app.companionClient.view.value.connected && app.companion.view.value.peer != null }
        check(app.companion.view.value.asking == null) { "the pilot was asked again for a phone already allowed" }
        compose.runOnUiThread { app.companionClient.leave() }
        waitFor("left again") { app.companion.view.value.peer == null }

        // forgotten: the QR with its one-time code still joins without asking
        compose.runOnUiThread { app.companion.forgetPhones(); app.companionClient.connect(PairInfo.fromQr(pair.toQr())!!) }
        waitFor("joined with the QR") { app.companionClient.view.value.connected && app.companion.view.value.peer != null }
        check(app.companion.view.value.asking == null) { "the pilot was asked for a phone with the code" }
        compose.runOnUiThread { app.companionClient.leave() }
        waitFor("left after the QR join") { app.companion.view.value.peer == null }

        // the join screen looks for main phones nearby (mDNS on the emulator's network; no Bluetooth there)
        compose.runOnUiThread { app.companionClient.open() }
        runCatching { compose.waitUntil(15_000) { app.companionClient.found.value.isNotEmpty() } }
        compose.waitForIdle(); Thread.sleep(800)
        Ds.log("join screen found: " + app.companionClient.found.value.joinToString { "${it.pair.name} via ${it.via}" })
        Ds.shot("companion_easy_03_join_screen")
        compose.runOnUiThread { app.companionClient.leave() }
        compose.runOnUiThread { app.companion.stop() }
        assertNoProblems("CompanionDemoTest")
    }
}
