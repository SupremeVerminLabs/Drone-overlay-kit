package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.CameraHolder
import com.dronesurvey.core.CompanionMode
import com.dronesurvey.core.Geo
import com.dronesurvey.core.PairInfo
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Second phone (docs/COMPANION.md), both sides on one emulator in demo mode: the main side shares, the second side joins
 * over the emulator's own network address, gets telemetry and drawn video, takes the camera in Shared camera and loses it
 * the moment the main side acts, drops a pin (into My spots) and suggests a path that opens in the mission review.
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

        // a wrong code is refused
        compose.runOnUiThread { app.companionClient.connect(pair.copy(code = if (pair.code == "000000") "111111" else "000000")) }
        waitFor("wrong code refused") { app.companionClient.view.value.error?.contains("Wrong code") == true }

        // second side: join with the QR's text, as a scan would give it
        compose.runOnUiThread { app.companionClient.connect(PairInfo.fromQr(pair.toQr())!!) }
        waitFor("joined") { app.companionClient.view.value.connected && app.companion.view.value.peer != null }
        waitFor("telemetry and a drawn video frame") { app.companionClient.view.value.let { it.telemetry.position != null && it.frame != null } }
        compose.waitForIdle(); Thread.sleep(1500)
        Ds.shot("companion_02_second_watching")

        // View only: the camera can't be taken
        compose.runOnUiThread { app.companionClient.takeCamera() }
        Thread.sleep(800)
        check(app.companion.view.value.holder == CameraHolder.MAIN) { "the camera was lent in View only" }

        // Shared camera: take it, tilt, then the main side acts and gets it back at once
        compose.runOnUiThread { app.companion.setMode(CompanionMode.SHARED) }
        waitFor("mode reached the second side") { app.companionClient.view.value.mode == CompanionMode.SHARED }
        compose.runOnUiThread { app.companionClient.takeCamera() }
        waitFor("second side has the camera") { app.companionClient.view.value.holder == CameraHolder.SECOND && app.companion.view.value.holder == CameraHolder.SECOND }
        compose.runOnUiThread { app.companionClient.tilt(-45.0, force = true) }
        waitFor("tilt applied on the demo drone") { (app.telemetry.value.gimbalPitchDeg ?: 0.0) < -40.0 }
        compose.waitForIdle(); Thread.sleep(800)
        Ds.shot("companion_03_second_has_camera")
        compose.runOnUiThread { app.companion.mainActed() }
        waitFor("main side took the camera back") { app.companionClient.view.value.holder == CameraHolder.MAIN && app.companion.view.value.holder == CameraHolder.MAIN }
        // taking it straight back is refused (the main side must be quiet for 5 s)
        compose.runOnUiThread { app.companionClient.takeCamera() }
        Thread.sleep(800)
        check(app.companion.view.value.holder == CameraHolder.MAIN) { "the camera went back to the second side right after the main side acted" }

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
        var err: String? = "not run"
        compose.runOnUiThread { err = app.companion.reviewPath() }
        check(err == null) { "review as mission failed: $err" }
        waitFor("opened as a mission") { app.missions.open.value != null }
        waitFor("second side told") { app.companionClient.view.value.path?.state == "approved" }
        check(app.sticks.view.value.motion == null) { "something started moving after the path was opened" }

        // link loss: the main side's camera control and peer clear at once
        compose.runOnUiThread { app.companion.setMode(CompanionMode.SHARED) }
        compose.runOnUiThread { app.companionClient.leave() }
        waitFor("main side saw the second side leave") { app.companion.view.value.peer == null && app.companion.view.value.holder == CameraHolder.MAIN }
        compose.runOnUiThread { app.companion.stop() }
        assertNoProblems("CompanionDemoTest")
    }
}
