package com.dronesurvey.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CameraBook
import com.dronesurvey.core.CameraState
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The camera settings panel in demo mode on the CI emulator: opens from the camera summary in the adjust flyout, every tab
 * draws, a change reaches the demo camera, dependent settings follow (slow motion moves the frame rate, ISO waits for Manual),
 * the Mini 2 preview greys what the Mini 2 lacks, and the histogram and readout draw over the video. Screenshots are saved as
 * ds_camera_*.png. Evidence for the screen and the settings rules, NOT for what a real drone's camera accepts.
 */
@RunWith(AndroidJUnit4::class)
class CameraSettingsAppTest : DemoAppTestBase() {
    private fun cam(): CameraState = (Ds.appOrNull()?.source?.value as DemoDrone).camera.value
    private fun tag(t: String) = compose.onNodeWithTag(t, useUnmergedTree = false)
    // scroll into view first when the node is inside the panel's scrolling list or a row of choices (the rail button isn't)
    // the panel is short on a phone held sideways: scroll the choice into view, then run its click action (a touch at the
    // centre of a node still half under the panel's edge could land on the numbers strip instead)
    private fun tap(t: String) {
        val n = tag(t); runCatching { n.performScrollTo() }
        n.performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle()
    }
    private fun waitFor(what: String, ok: () -> Boolean) {
        runCatching { compose.waitUntil(5_000) { ok() } }
        check(ok()) { "camera settings: $what" }
    }

    @Test fun camera_settings_panel() {
        launch()
        openAdjust(); tap("camera-settings")
        waitFor("panel opens from the summary in the adjust flyout") { runCatching { tag("camera-panel").assertExists() }.isSuccess }
        Ds.shot("camera_1_photo")

        // photo: Timed shot makes the interval choosable
        tap("camopt-PHOTO_MODE-PHOTO_INTERVAL")
        waitFor("photo mode reaches the demo camera") { cam()[CamKey.PHOTO_MODE] == "PHOTO_INTERVAL" }
        tap("camopt-INTERVAL_SEC-10")
        waitFor("interval set") { cam()[CamKey.INTERVAL_SEC] == "10" }

        // video: slow motion moves the frame rate to one slow motion has
        tap("camtab-VIDEO")
        tap("camopt-VIDEO_MODE-SLOW_MOTION")
        waitFor("slow motion moves the frame rate to 1080p 120") { cam()[CamKey.RES_FPS] == "RESOLUTION_1920x1080|FRAME_RATE_120_FPS" }
        Ds.shot("camera_2_video")
        tap("camopt-VIDEO_MODE-VIDEO_NORMAL")
        tap("camopt-RES_FPS-RESOLUTION_3840x2160|FRAME_RATE_59_DOT_940_FPS")
        waitFor("4K 60 set") { cam()[CamKey.RES_FPS] == "RESOLUTION_3840x2160|FRAME_RATE_59_DOT_940_FPS" }

        // exposure: ISO waits for Manual; tapping it in Auto changes nothing
        tap("camtab-EXPOSURE")
        tap("camopt-ISO-ISO_800")
        waitFor("ISO stays put while exposure is Auto") { cam()[CamKey.ISO] == "ISO_100" }
        tap("camopt-EXPOSURE_MODE-MANUAL")
        tap("camopt-ISO-ISO_800")
        tap("camopt-SHUTTER-SHUTTER_SPEED_1_1000")
        waitFor("manual ISO and shutter set") { cam()[CamKey.ISO] == "ISO_800" && cam()[CamKey.SHUTTER] == "SHUTTER_SPEED_1_1000" }
        check(CameraBook.readout(cam()).startsWith("ISO 800 · 1/1000")) { "readout shows manual exposure, got ${CameraBook.readout(cam())}" }
        tap("camopt-WB-CUSTOM")
        tap("camopt-WB_KELVIN-6500")
        waitFor("custom white balance 6500 K") { cam()[CamKey.WB] == "CUSTOM" && cam()[CamKey.WB_KELVIN] == "6500" }
        Ds.shot("camera_3_exposure")

        // more: histogram on
        tap("camtab-MORE")
        compose.runOnUiThread { (Ds.appOrNull()!!.source.value as DemoDrone).setCameraSetting(CamKey.HISTOGRAM, CamKey.ON) {} }
        Ds.shot("camera_4_more")

        // the Mini 2 preview greys what the Mini 2 lacks instead of hiding it
        tap("campreview-mini2")
        waitFor("Mini 2 preview") { cam().model == com.dronesurvey.core.DroneModel.MINI_2 }
        tap("camtab-PHOTO")
        tag("camopt-PHOTO_MODE-PHOTO_BURST").assertExists()
        check(CameraBook.options(cam(), CamKey.PHOTO_MODE).first { it.id == "PHOTO_BURST" }.unavailable != null) { "Burst greyed on the Mini 2" }
        tap("camopt-PHOTO_MODE-PHOTO_BURST")
        waitFor("a greyed choice isn't applied") { cam()[CamKey.PHOTO_MODE] != "PHOTO_BURST" }
        Ds.shot("camera_5_mini2")
        compose.runOnUiThread { (Ds.appOrNull()!!.source.value as DemoDrone).setCameraSetting(CamKey.HISTOGRAM, CamKey.ON) {} }

        // close: the readout and histogram draw over the video
        desc("Close").performClick(); compose.waitForIdle()
        // the histogram draws in the Details view; the plain camera view stays clear
        showDetails()
        waitFor("histogram over the video") { runCatching { tag("histogram").assertExists() }.isSuccess }
        openAdjust()
        waitFor("exposure readout in the adjust flyout") { runCatching { tag("camera-readout").assertExists() }.isSuccess }
        Ds.shot("camera_6_overlay")
        assertNoProblems("camera_settings_panel")
    }

    /** The Air 2S preview: its 20 MP camera has no 48 MP mode, films 5.4K, and every drone's chip fits. */
    // the panel pages whole rows: step through its pages until [t] is on screen, for the picture
    private fun pageTo(t: String) {
        repeat(8) {
            if (runCatching { tag(t).assertIsDisplayed() }.isSuccess) return
            runCatching { compose.onNodeWithTag("sheet-page").performClick() }; compose.waitForIdle()
        }
    }

    @Test fun air2s_camera_preview() {
        launch()
        openAdjust(); tap("camera-settings")
        waitFor("panel opens") { runCatching { tag("camera-panel").assertExists() }.isSuccess }
        tap("camtab-MORE")
        for (id in listOf("air2", "mini2", "air_2s", "mini_se", "mavic_2_pro", "mavic_2_zoom", "phantom_4_pro_v2")) tag("campreview-$id").assertExists()
        pageTo("campreview-phantom_4_pro_v2")
        checkNoTextCutVertically("camera preview chips")
        Ds.shot("camera_7_air2s_chips")
        tap("campreview-air_2s")
        waitFor("Air 2S preview") { cam().model == com.dronesurvey.core.DroneModel.AIR_2S }
        tap("camtab-PHOTO")
        check(CameraBook.options(cam(), CamKey.PHOTO_MODE).first { it.id == "PHOTO_HIGH_RESOLUTION" }.unavailable == "The Air 2S doesn't have this.") { "48 MP greyed on the Air 2S" }
        pageTo("camopt-PHOTO_MODE-PHOTO_HIGH_RESOLUTION")
        checkNoTextCutVertically("Air 2S photo tab")
        Ds.shot("camera_8_air2s_photo")
        tap("camtab-VIDEO")
        val k54 = "RESOLUTION_5472x3078|FRAME_RATE_29_DOT_970_FPS"
        tap("camopt-RES_FPS-$k54")
        waitFor("5.4K 30 set") { cam()[CamKey.RES_FPS] == k54 }
        pageTo("camopt-RES_FPS-$k54")
        checkNoTextCutVertically("Air 2S video tab")
        Ds.shot("camera_9_air2s_video")
        assertNoProblems("air2s_camera_preview")
    }

    /** The Phantom 4 Pro V2 preview at the OnePlus Nord / S20 FE size: 3:2 and 4:3 photos, D-Log, C4K. The Air 2 stays as it was. */
    @Test fun phantom4ProV2_camera_preview() {
        // the CI sets a small screen before the tests (build.yml); use the primary test phones' size here, then put it back
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        try {
            Ds.shell("wm size 1080x2400"); Ds.shell("wm density 420"); Thread.sleep(2000)
            launch()
            check(cam().model == com.dronesurvey.core.DroneModel.MAVIC_AIR_2) { "demo camera starts as the Mavic Air 2, not ${cam().model}" }
            openAdjust(); tap("camera-settings")
            waitFor("panel opens") { runCatching { tag("camera-panel").assertExists() }.isSuccess }
            tap("camtab-MORE")
            tap("campreview-phantom_4_pro_v2")
            waitFor("Phantom preview") { cam().model == com.dronesurvey.core.DroneModel.PHANTOM_4_PRO_V2 }
            pageTo("campreview-phantom_4_pro_v2")
            checkNoTextCutVertically("Phantom chips")
            Ds.shot("camera_10_p4p_chips")
            tap("camtab-PHOTO")
            check(CameraBook.options(cam(), CamKey.ASPECT).map { it.id } == listOf("RATIO_3_2", "RATIO_4_3", "RATIO_16_9")) { "Phantom photo shapes" }
            check(CameraBook.options(cam(), CamKey.PHOTO_MODE).first { it.id == "PHOTO_SMART" }.unavailable != null) { "SmartPhoto greyed on the Phantom" }
            checkNoTextCutVertically("Phantom photo tab")
            Ds.shot("camera_11_p4p_photo")
            tap("camtab-VIDEO")
            check(CameraBook.options(cam(), CamKey.COLOR).map { it.id } == listOf("NONE", "D_LOG")) { "Phantom colour is D-Log" }
            val c4k = "RESOLUTION_4096x2160|FRAME_RATE_59_DOT_940_FPS"
            tap("camopt-RES_FPS-$c4k")
            waitFor("C4K 60 set") { cam()[CamKey.RES_FPS] == c4k }
            pageTo("camopt-RES_FPS-$c4k")
            checkNoTextCutVertically("Phantom video tab")
            Ds.shot("camera_12_p4p_video")
            // back to the Air 2: its own colour list is unchanged
            tap("camtab-MORE")
            tap("campreview-air2")
            waitFor("Air 2 again") { cam().model == com.dronesurvey.core.DroneModel.MAVIC_AIR_2 }
            check(CameraBook.options(cam(), CamKey.COLOR).map { it.id } == listOf("NONE", "D_CINELIKE")) { "Air 2 colour list unchanged" }
        } finally {
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        assertNoProblems("phantom4ProV2_camera_preview")
    }
}
