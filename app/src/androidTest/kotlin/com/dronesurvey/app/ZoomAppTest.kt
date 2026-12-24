package com.dronesurvey.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.ZoomFlow
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Digital zoom's quick row in demo mode (Astra pack 06 frames 01-07 and 37): the chip opens the 1x / 2x / 4x row, 4x is dimmed
 * in 4K and a tap on it sends nothing, a tap on 2x sends one request and the factor changes only when the demo camera reads it
 * back, the current factor sends nothing, and a photo/video change makes the zoom unknown until the camera reports it again.
 * Screenshots are saved as ds_zoom_*.png. Evidence for the screen and the zoom rules, NOT for what a real drone's camera does.
 */
@RunWith(AndroidJUnit4::class)
class ZoomAppTest : DemoAppTestBase() {
    private fun demo() = Ds.appOrNull()?.source?.value as DemoDrone
    private fun cam(): CameraState = demo().camera.value
    private fun tag(t: String) = compose.onNodeWithTag(t, useUnmergedTree = false)
    private fun tap(t: String) { tag(t).performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle() }
    private fun exists(t: String) = runCatching { tag(t).assertExists() }.isSuccess
    private fun waitFor(what: String, ok: () -> Boolean) {
        runCatching { compose.waitUntil(6_000) { ok() } }
        check(ok()) { "zoom: $what (zoom ${cam()[CamKey.ZOOM]}, ${cam().zoom})" }
    }

    @Test fun quick_zoom_row() {
        launch()
        // the demo camera starts in 4K video at a confirmed 1x
        compose.runOnUiThread { demo().setCameraMode(CameraMode.VIDEO) {} }
        compose.runOnUiThread { demo().setCameraSetting(CamKey.RES_FPS, "RESOLUTION_3840x2160|FRAME_RATE_29_DOT_970_FPS") {} }
        waitFor("1x confirmed in 4K") { ZoomFlow.factor(cam()) == 1.0 }
        waitFor("zoom chip shows") { exists("zoom-chip") }
        tap("zoom-chip")
        waitFor("quick row opens") { exists("zoom-row") }

        // 4x isn't allowed in 4K: the tap explains why and sends nothing
        val before = cam().zoom.request
        tap("zoom-4")
        waitFor("4x explains its limit") { exists("zoom-note") }
        check(cam().zoom.request == before && cam().zoom.pending == null) { "a dimmed 4x must not send a request" }
        Ds.shot("zoom_1_limit")

        // 2x: exactly one request, confirmed by the read-back
        tap("zoom-2")
        check(cam().zoom.request == before + 1) { "one tap, one request" }
        waitFor("2x read back from the camera") { ZoomFlow.factor(cam()) == 2.0 && cam().zoom.pending == null }
        Ds.shot("zoom_2_active")

        // the current factor sends nothing
        tap("zoom-2")
        check(cam().zoom.request == before + 1) { "tapping the factor in use must not send a request" }

        // close, then a mode change: unknown until the camera reports it; nothing writes a zoom
        tap("zoom-close")
        waitFor("row closes to the chip") { exists("zoom-chip") && !exists("zoom-row") }
        val requests = cam().zoom.request
        compose.runOnUiThread { demo().setCameraMode(CameraMode.PHOTO) {} }
        waitFor("photo mode reports 2x again") { ZoomFlow.factor(cam()) == 2.0 && cam().mode == CameraMode.PHOTO }
        check(cam().zoom.request == requests) { "a mode change must not write a zoom" }
        Ds.shot("zoom_3_photo")
    }
}
