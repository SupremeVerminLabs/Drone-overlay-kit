package com.dronesurvey.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
 * Digital zoom in demo mode (Astra pack 06 frames 01-07 and 37, and Vermin's build 145 test): the zoom in use is on
 * screen without opening anything and one tap on it opens the 1x / 2x / 4x buttons; on the demo Air 2, which has no zoom of its own through DJI's SDK 4, every factor is a crop
 * of the view, at once, with the map view and AR following it; on the demo Mini 2, 2x in 4K is the drone's own zoom (one
 * request, confirmed by the read-back) and 4x is a crop on top. Screenshots are saved as ds_zoom_*.png. Evidence for the screen
 * and the zoom rules, NOT for what a real drone's camera does.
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

    @Test fun zoom_buttons_on_screen_and_crop_fallback() {
        launch()
        compose.runOnUiThread { demo().setCameraMode(CameraMode.VIDEO) {} }
        waitFor("1x on the demo Air 2") { ZoomFlow.factor(cam()) == 1.0 }
        // the zoom in use is on screen without opening anything, and one tap on it opens the buttons
        waitFor("the zoom cell on screen") { exists("zoom-now") }
        tap("zoom-now")
        waitFor("one tap on the zoom cell opens the buttons") { exists("rail-adjust") && exists("zoom-bar") && exists("zoom-4") }
        closeAdjust()
        // and still there in every place Vermin found it hidden: each video view, and with a panel open
        // (Clean is the fully clean option and hides the zoom with the rest of the controls on purpose, see
        // ArOverlaysAppTest; it must come back as soon as Clean is left)
        for (v in listOf("SURVEY", "CLEAN", "STANDARD")) {
            compose.runOnUiThread { Ds.app().settings.update { it.copy(videoView = v) } }
            if (v == "CLEAN") waitFor("the zoom hidden in the fully clean view") { !exists("zoom-now") && !exists("zoom-bar") }
            else waitFor("the zoom cell in the $v video view") { exists("zoom-now") }
        }
        // Vermin: the zoom stays on screen on the map as well (build 145), here on the live picture beside it
        tap("pip-map")
        waitFor("the zoom on the live picture beside the map") { exists("pip-video") && exists("zoom-now") }
        openAdjust()
        waitFor("one tap opens the zoom buttons on the map") { exists("zoom-4") }
        closeAdjust()
        Ds.shot("zoom_0_map")
        tap("pip-video")
        waitFor("the zoom cell one tap from the map") { exists("zoom-now") }
        openAdjust(); tap("camera-settings")
        waitFor("the zoom cell with the camera panel open") { exists("camera-panel") && exists("zoom-now") }
        desc("Close").performClick(); compose.waitForIdle()
        waitFor("camera panel closed") { !exists("camera-panel") }
        openAdjust()

        // Air 2: 4x is a view crop, at once, with no request to the drone
        val before = cam().zoom.request
        tap("zoom-4")
        waitFor("4x view crop") { ZoomFlow.factor(cam()) == 4.0 }
        check(cam().zoom.request == before) { "a view crop must not ask the drone" }
        check(ZoomFlow.recordedFactor(cam()) == 1.0) { "the recording isn't cropped" }
        waitFor("crop is labelled") { exists("zoom-note") }
        Ds.shot("zoom_1_air2_crop")
        tap("zoom-1")
        waitFor("back to 1x") { ZoomFlow.factor(cam()) == 1.0 && !ZoomFlow.cropping(cam()) }

        // Mini 2: 2x in 4K is the drone's own zoom, confirmed by the read-back; 4x crops the rest of the way
        compose.runOnUiThread { demo().previewModel(com.dronesurvey.core.DroneModel.MINI_2) }
        compose.runOnUiThread { demo().setCameraSetting(CamKey.RES_FPS, "RESOLUTION_3840x2160|FRAME_RATE_29_DOT_970_FPS") {} }
        waitFor("Mini 2 at 1x") { cam().model == com.dronesurvey.core.DroneModel.MINI_2 && ZoomFlow.factor(cam()) == 1.0 }
        val r = cam().zoom.request
        tap("zoom-2")
        check(cam().zoom.request == r + 1) { "one tap, one request" }
        waitFor("2x read back from the drone") { ZoomFlow.factor(cam()) == 2.0 && cam().zoom.pending == null && !ZoomFlow.cropping(cam()) }
        tap("zoom-2")
        check(cam().zoom.request == r + 1) { "tapping the factor in use must not send a request" }
        tap("zoom-4")
        waitFor("4x = drone 2x + view crop 2x") { ZoomFlow.factor(cam()) == 4.0 && ZoomFlow.recordedFactor(cam()) == 2.0 }
        Ds.shot("zoom_2_mini2_native_plus_crop")

        // a mode change never writes a zoom
        val requests = cam().zoom.request
        compose.runOnUiThread { demo().setCameraMode(CameraMode.PHOTO) {} }
        waitFor("photo mode reports the drone's zoom again") { ZoomFlow.factor(cam()) != null && cam().mode == CameraMode.PHOTO }
        check(cam().zoom.request == requests) { "a mode change must not write a zoom" }
        Ds.shot("zoom_3_photo")
    }
}
