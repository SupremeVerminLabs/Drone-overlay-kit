package com.dronesurvey.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.ArLabels
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.ViewCover
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The open camera view (the centre between the flight column, the rail, the top bar and the bottom row) is never more than
 * half covered outside a menu: a busy demo flight (four gauges, the obstacle card, the histogram, a message in the toast lane,
 * then a landing request with two warnings) at the normal font and at Android's largest (200%). Covered = the union of every
 * placed thing drawn over the views (each semantics node under the overlay layer), clipped to the centre. The share of the
 * whole 16:9 picture, fixed bars included, is logged too. Screenshots ds_cover_*.png. Demo mode only.
 */
@RunWith(AndroidJUnit4::class)
class CameraViewCoverTest : DemoAppTestBase() {
    // the gauge columns hold their hidden cards' room; their cards are counted one by one instead
    private val containers = setOf("hud-left", "hud-right")

    @Test fun halfTheViewStaysClearAtNormalFont() = busyScreen("normal")

    @Test fun halfTheViewStaysClearAtLargestFont() {
        Ds.shell("settings put system font_scale 2.0"); Thread.sleep(1500)
        try { busyScreen("font200") } finally { Ds.shell("settings put system font_scale 1.0"); Thread.sleep(1000) }
    }

    private fun busyScreen(font: String) {
        launch(); showDetails()
        val app = Ds.app()
        // a pretend 5 m/s wind (no wind banner on the demo Air 2) and a still hover, so every flight gauge has a reading (as HudGaugesAppTest)
        Ds.withSim { it.windMs = 5.0; it.windFromDeg = 270.0; it.holdHere() }
        compose.waitUntil(25_000) { app.windAloft.value != null }
        compose.runOnUiThread {
            app.settings.update { it.copy(obstacles3d = true) }
            (app.source.value as DemoDrone).setCameraSetting(CamKey.HISTOGRAM, CamKey.ON) {}
        }
        runCatching { compose.waitUntil(10_000) { tagged("hud-wind").isNotEmpty() && tagged("histogram").isNotEmpty() } }
        compose.waitForIdle(); Thread.sleep(800); compose.waitForIdle()
        measure("cover_${font}_1_gauges")

        withToast { measure("cover_${font}_2_gauges_toast") }

        landingRequestWithTwoWarnings()
        compose.waitForIdle(); Thread.sleep(800); compose.waitForIdle()
        measure("cover_${font}_3_warnings")
        withToast { measure("cover_${font}_4_warnings_toast") }
        assertNoProblems("Camera view cover ($font font)")
    }

    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()

    /**
     * Puts "The gimbal tilts up to ... at most" in the toast lane (tilt up with the camera already at its upper limit) and runs
     * [block] while it shows; the clock is held so the message can't time out mid-measure. The tilt comes from a game
     * controller's button, which takes the same path as the tilt key: the flyout the key is in would cover part of the view.
     */
    private fun withToast(block: () -> Unit) {
        val up = Ds.app().telemetry.value.gimbalUpLimitDeg
        Ds.withSim { it.gimbalPitchDeg = up }
        compose.waitUntil(5_000) { Ds.app().telemetry.value.gimbalPitchDeg?.let { it >= up - 0.5 } == true }
        compose.waitForIdle(); Thread.sleep(300); compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            check(Ds.app().gamepad.tryEmit(com.dronesurvey.core.PadAction.TILT_UP)) { "the controller's tilt button wasn't taken" }
            repeat(20) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(20) }
            check(tagged("notice-lane").isNotEmpty()) { "no message in the toast lane after tilting up past the limit" }
            block()
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
    }

    private fun placed(n: SemanticsNode) = generateSequence(n.layoutInfo) { it.parentInfo }.all { it.isPlaced }

    private fun box(r: Rect) = ArLabels.Box(r.left, r.top, r.right, r.bottom)

    private fun measure(name: String) {
        Ds.shot(name)
        val centre = compose.onNodeWithTag("view-centre", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val nodes = compose.onAllNodes(hasAnyAncestor(hasTestTag("flight-overlays")), useUnmergedTree = true).fetchSemanticsNodes()
        val boxes = nodes.filter { placed(it) && it.config.getOrNull(SemanticsProperties.TestTag) !in containers }
            .map { it.boundsInRoot }
            // the centre itself and the layers that span it (nothing drawn of their own)
            .filter { !it.isEmpty && !(it.left <= centre.left && it.top <= centre.top && it.right >= centre.right && it.bottom >= centre.bottom) }
            .map(::box)
        val open = ViewCover.fraction(box(centre), boxes)
        // the demo picture is 16:9 at the screen's full height, centred
        val pw = minOf(root.width, root.height * 16f / 9f)
        val picture = ArLabels.Box(root.center.x - pw / 2, root.top, root.center.x + pw / 2, root.bottom)
        val whole = ViewCover.fraction(picture, boxes)
        val hidden = nodes.filter { !placed(it) }.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
            .filter { it.startsWith("hud-") || it == "histogram" || it == "obstacle-card" }.distinct()
        Ds.log("COVER $name: open view ${"%.1f".format(open * 100)}% covered (limit ${(ViewCover.LIMIT * 100).toInt()}%), whole picture " +
            "${"%.1f".format(whole * 100)}% incl. the fixed bars; gave way: ${hidden.ifEmpty { listOf("nothing") }}")
        check(open <= ViewCover.LIMIT + 0.005) {
            "$name: ${"%.1f".format(open * 100)}% of the open camera view is covered (more than half); gave way: $hidden"
        }
    }
}
