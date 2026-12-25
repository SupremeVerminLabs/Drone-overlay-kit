package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraSettingsTest {
    private val air = CameraBook.initial(DroneModel.MAVIC_AIR_2, linked = true)
    private val mini = CameraBook.initial(DroneModel.MINI_2, linked = true)

    @Test fun labels() {
        assertEquals("1/8000", CamLabels.shutter("SHUTTER_SPEED_1_8000"))
        assertEquals("1/12.5", CamLabels.shutter("SHUTTER_SPEED_1_12_DOT_5"))
        assertEquals("2.5s", CamLabels.shutter("SHUTTER_SPEED_2_DOT_5"))
        assertEquals("1s", CamLabels.shutter("SHUTTER_SPEED_1"))
        assertEquals("1.3s", CamLabels.shutter("SHUTTER_SPEED_1_DOT_3"))
        assertEquals("-1.3", CamLabels.ev("N_1_3"))
        assertEquals("+0.7", CamLabels.ev("P_0_7"))
        assertEquals("0", CamLabels.ev("N_0_0"))
        assertEquals("4K 30", CamLabels.resFps("RESOLUTION_3840x2160|FRAME_RATE_29_DOT_970_FPS"))
        assertEquals("1080p 240", CamLabels.resFps("RESOLUTION_1920x1080|FRAME_RATE_240_FPS"))
        assertEquals("2.7K 24", CamLabels.resFps("RESOLUTION_2688x1512|FRAME_RATE_23_DOT_976_FPS"))
        assertEquals(1.0 / 8000, CamLabels.shutterSeconds("SHUTTER_SPEED_1_8000")!!, 1e-9)
        assertEquals(8.0, CamLabels.shutterSeconds("SHUTTER_SPEED_8")!!, 1e-9)
    }

    @Test fun every_option_id_has_a_readable_label() {
        for (model in listOf(DroneModel.MINI_2, DroneModel.MAVIC_AIR_2)) for (k in CamKey.entries) {
            for (o in CameraProfiles.options(model, k, CameraProfiles.defaults(model))) assertTrue("$k ${o.id} -> ${o.label}", o.label.isNotBlank() && !o.label.contains("_"))
        }
    }

    @Test fun nothing_is_hidden_mini2_marks_what_it_lacks() {
        val modes = CameraBook.options(mini, CamKey.PHOTO_MODE)
        assertEquals(CameraBook.options(air, CamKey.PHOTO_MODE).map { it.id }, modes.map { it.id })
        assertNotNull(modes.first { it.id == "PHOTO_HIGH_RESOLUTION" }.unavailable)
        assertEquals(CameraProfiles.NOT_IN_SDK_MINI2, modes.first { it.id == "PHOTO_PANORAMA" }.unavailable)
        assertNull(modes.first { it.id == "PHOTO_AEB" }.unavailable)
        assertNotNull(CameraBook.setting(mini, CamKey.BURST_COUNT).unavailable)
        assertNotNull(CameraBook.options(mini, CamKey.STORAGE).first { it.id == "INTERNAL_STORAGE" }.unavailable)
        assertNull(CameraBook.options(air, CamKey.STORAGE).first { it.id == "INTERNAL_STORAGE" }.unavailable)
    }

    @Test fun panorama_and_hyperlapse_are_never_offered_because_the_drone_moves() {
        for (s in listOf(air, mini)) assertNotNull(CameraBook.check(s, CamKey.PHOTO_MODE, "PHOTO_HYPER_LAPSE"))
        assertEquals(CameraProfiles.DRONE_MOVES, CameraBook.check(air, CamKey.PHOTO_MODE, "PHOTO_PANORAMA"))
    }

    @Test fun iso_and_shutter_only_in_manual_ev_only_in_auto() {
        assertNotNull(CameraBook.check(air, CamKey.ISO, "ISO_400"))
        assertNull(CameraBook.check(air, CamKey.EV, "P_1_0"))
        val manual = CameraBook.apply(air, CamKey.EXPOSURE_MODE, "MANUAL")
        assertNull(CameraBook.check(manual, CamKey.ISO, "ISO_400"))
        assertNull(CameraBook.check(manual, CamKey.SHUTTER, "SHUTTER_SPEED_8"))
        assertNotNull(CameraBook.check(manual, CamKey.EV, "P_1_0"))
        val miniManual = CameraBook.apply(mini, CamKey.EXPOSURE_MODE, "MANUAL")
        assertNotNull(CameraBook.check(miniManual, CamKey.SHUTTER, "SHUTTER_SPEED_8"))
        assertNull(CameraBook.check(miniManual, CamKey.SHUTTER, "SHUTTER_SPEED_4"))
        assertNotNull(CameraBook.check(miniManual, CamKey.ISO, "ISO_6400"))
    }

    @Test fun kelvin_needs_custom_white_balance() {
        assertNotNull(CameraBook.check(air, CamKey.WB_KELVIN, "6500"))
        assertNull(CameraBook.check(CameraBook.apply(air, CamKey.WB, "CUSTOM"), CamKey.WB_KELVIN, "6500"))
    }

    @Test fun counts_only_in_their_photo_mode() {
        assertNotNull(CameraBook.check(air, CamKey.AEB_COUNT, "AEB_COUNT_5"))
        assertNull(CameraBook.check(CameraBook.apply(air, CamKey.PHOTO_MODE, "PHOTO_AEB"), CamKey.AEB_COUNT, "AEB_COUNT_5"))
        assertNotNull(CameraBook.check(CameraBook.apply(mini, CamKey.PHOTO_MODE, "PHOTO_AEB"), CamKey.AEB_COUNT, "AEB_COUNT_5"))
    }

    @Test fun slow_motion_moves_the_frame_rate_to_one_that_fits() {
        val slow = CameraBook.apply(air, CamKey.VIDEO_MODE, "SLOW_MOTION")
        assertEquals("RESOLUTION_1920x1080|FRAME_RATE_120_FPS", slow[CamKey.RES_FPS])
        val back = CameraBook.apply(slow, CamKey.VIDEO_MODE, "VIDEO_NORMAL")
        assertTrue(CameraBook.options(back, CamKey.RES_FPS).any { it.id == back[CamKey.RES_FPS] && it.unavailable == null })
        val hdr = CameraBook.apply(CameraBook.apply(air, CamKey.RES_FPS, "RESOLUTION_3840x2160|FRAME_RATE_59_DOT_940_FPS"), CamKey.VIDEO_MODE, "VIDEO_HDR")
        assertTrue(hdr[CamKey.RES_FPS]!!.contains("3840x2160|FRAME_RATE_23"))
    }

    @Test fun raw_on_the_mini2_needs_5s_timed_shots() {
        val s = CameraBook.apply(CameraBook.apply(CameraBook.apply(mini, CamKey.PHOTO_MODE, "PHOTO_INTERVAL"), CamKey.INTERVAL_SEC, "2"), CamKey.PHOTO_FORMAT, "RAW_AND_JPEG")
        assertEquals("5", s[CamKey.INTERVAL_SEC])
        assertNotNull(CameraBook.check(s, CamKey.INTERVAL_SEC, "3"))
    }

    @Test fun nothing_but_ev_and_exposure_changes_while_recording() {
        assertNotNull(CameraBook.check(air, CamKey.RES_FPS, "RESOLUTION_1920x1080|FRAME_RATE_50_FPS", recording = true))
        assertNull(CameraBook.check(air, CamKey.EV, "P_0_3", recording = true))
    }

    @Test fun the_drones_own_answers_win() {
        val s = air.copy(
            droneSays = mapOf(CamKey.METERING to "Not supported by this camera"),
            ranges = mapOf(CamKey.ISO to listOf("ISO_100", "ISO_200", "ISO_400", "ISO_25600")),
        )
        assertEquals("Not supported by this camera", CameraBook.setting(s, CamKey.METERING).unavailable)
        val iso = CameraBook.options(s, CamKey.ISO)
        assertNotNull(iso.first { it.id == "ISO_800" }.unavailable)
        assertNull(iso.first { it.id == "ISO_400" }.unavailable)
        assertTrue(iso.any { it.id == "ISO_25600" && it.label == "25600" })
    }

    @Test fun readout_and_summary() {
        assertEquals("EV 0", CameraBook.readout(air))
        val m = CameraBook.apply(CameraBook.apply(air, CamKey.EXPOSURE_MODE, "MANUAL"), CamKey.SHUTTER, "SHUTTER_SPEED_1_1000")
        assertEquals("ISO 100 · 1/1000 · EV 0", CameraBook.readout(m))
        assertEquals("ISO 400 · 1/60 · EV +0.3", CameraBook.readout(air.copy(live = LiveExposure(400, "SHUTTER_SPEED_1_60", "P_0_3"))))
        assertEquals("4K 30", CameraBook.summary(air, CameraMode.VIDEO))
        assertEquals("Single", CameraBook.summary(air, CameraMode.PHOTO))
    }

    /** A linked camera that zooms itself (the Mini 2 through DJI's SDK) and reported [z]. */
    private fun nativeAt(s: CameraState, z: String = "1"): CameraState =
        ZoomFlow.supported(s, true).let { n -> ZoomFlow.readBack(n, n.zoom.generation, z) }

    private fun pickCrop(s: CameraState, z: String) = (ZoomFlow.pick(s, z) as ZoomPick.Crop).state
    private fun pickNative(s: CameraState, z: String) = ZoomFlow.pick(s, z) as ZoomPick.Native

    @Test fun zoom_is_never_greyed_and_crops_where_the_drone_cant() {
        // the Air 2 has no zoom through DJI's SDK 4: every factor is a view crop, at once
        val air2 = ZoomFlow.supported(air, false)
        assertEquals(1.0, ZoomFlow.factor(air2)!!, 0.0)
        assertTrue(CameraBook.setting(air2, CamKey.ZOOM).usable)
        assertTrue(CameraBook.options(air2, CamKey.ZOOM).all { it.unavailable == null })
        assertEquals("4x crop", CameraBook.options(air2, CamKey.ZOOM).last().label)
        assertNull(CameraBook.check(air2, CamKey.ZOOM, "4"))
        val c4 = pickCrop(air2, "4")
        assertEquals(4.0, ZoomFlow.factor(c4)!!, 0.0)
        assertEquals(1.0, ZoomFlow.recordedFactor(c4)!!, 0.0)
        assertTrue(ZoomFlow.cropping(c4))
        assertNotNull(c4.zoom.note)
        assertEquals("4x", ZoomFlow.label(c4))
        // back to 1x, and the factor in use sends nothing
        assertTrue(ZoomFlow.pick(c4, "4") is ZoomPick.Nothing)
        assertEquals(1.0, ZoomFlow.factor(pickCrop(c4, "1"))!!, 0.0)
        // a camera whose support isn't known also crops rather than refusing
        assertEquals(2.0, ZoomFlow.factor(pickCrop(air, "2"))!!, 0.0)
        // a mode change keeps the app's own crop and needs no read-back
        assertEquals(4.0, ZoomFlow.factor(CameraBook.withMode(c4, CameraMode.PHOTO))!!, 0.0)
    }

    @Test fun the_drone_zooms_itself_up_to_its_limit_and_the_app_crops_past_it() {
        val k4 = nativeAt(mini.copy(mode = CameraMode.VIDEO))
        assertEquals("2x", CameraBook.options(k4, CamKey.ZOOM)[1].label)
        assertEquals("4x crop", CameraBook.options(k4, CamKey.ZOOM)[2].label)
        // 2x in 4K: the drone's own zoom
        val (p, t) = pickNative(k4, "2").let { it.state to it.ticket }
        val z2 = ZoomFlow.readBack(ZoomFlow.answered(p, t, null), p.zoom.generation, "2", t)
        assertEquals(2.0, ZoomFlow.factor(z2)!!, 0.0)
        assertEquals(2.0, ZoomFlow.recordedFactor(z2)!!, 0.0)
        // 4x in 4K: the drone stays at 2x and the view is cropped 2x more
        val z4 = pickCrop(z2, "4")
        assertEquals(4.0, ZoomFlow.factor(z4)!!, 0.0)
        assertEquals(2.0, ZoomFlow.recordedFactor(z4)!!, 0.0)
        // back to 2x: the crop just goes, nothing is sent
        val back = pickCrop(z4, "2")
        assertEquals(2.0, ZoomFlow.factor(back)!!, 0.0)
        assertTrue(!ZoomFlow.cropping(back))
        // 1080p allows the drone's own 4x
        val fhd = nativeAt(CameraBook.apply(k4, CamKey.RES_FPS, "RESOLUTION_1920x1080|FRAME_RATE_50_FPS"))
        assertTrue(ZoomFlow.pick(fhd, "4") is ZoomPick.Native)
        // the Air 2's limits for a format change still drive what the demo camera does
        assertEquals("2", CameraBook.cameraClampsZoom(nativeAt(air), "4"))
    }

    @Test fun one_tap_one_request_and_only_a_read_back_confirms() {
        val fhd = nativeAt(CameraBook.apply(nativeAt(mini), CamKey.RES_FPS, "RESOLUTION_1920x1080|FRAME_RATE_50_FPS"), "2")
        assertTrue(ZoomFlow.pick(fhd, "2") is ZoomPick.Nothing)
        val n = pickNative(fhd, "4")
        val p = n.state; val t = n.ticket
        // a second tap while waiting sends nothing; the map view and AR pause
        assertTrue(ZoomFlow.pick(p, "1") is ZoomPick.Nothing)
        assertNotNull(CameraBook.setting(p, CamKey.ZOOM).locked)
        assertNull(ZoomFlow.factor(p))
        // the drone's OK alone changes nothing
        val ok = ZoomFlow.answered(p, t, null)
        assertEquals("4", ok.zoom.pending)
        assertEquals(ok, ZoomFlow.readBack(ok, ok.zoom.generation, "2"))
        val done = ZoomFlow.readBack(ok, ok.zoom.generation, "4", t)
        assertNull(done.zoom.pending)
        assertEquals(4.0, ZoomFlow.factor(done)!!, 0.0)
        val three = ZoomFlow.readBack(ok, ok.zoom.generation, "3", t)
        assertEquals("3x", ZoomFlow.label(three))
        assertNotNull(three.zoom.note)
    }

    @Test fun a_refusal_falls_back_to_a_view_crop_and_a_timeout_makes_it_unknown() {
        val fhd = nativeAt(CameraBook.apply(nativeAt(mini), CamKey.RES_FPS, "RESOLUTION_1920x1080|FRAME_RATE_50_FPS"))
        val n = pickNative(fhd, "4")
        // the drone refuses: the view is cropped to 4x instead, and later taps crop straight away
        val no = ZoomFlow.answered(n.state, n.ticket, "not supported")
        assertEquals(4.0, ZoomFlow.factor(no)!!, 0.0)
        assertEquals(1.0, ZoomFlow.recordedFactor(no)!!, 0.0)
        assertNotNull(no.zoom.note)
        assertTrue(ZoomFlow.pick(no, "2") is ZoomPick.Crop)
        // no answer: unknown (map view and AR paused) until the drone reports it
        val lost = ZoomFlow.timedOut(n.state, n.ticket)
        assertEquals("—", ZoomFlow.label(lost))
        assertNull(ZoomFlow.factor(lost))
        assertEquals(2.0, ZoomFlow.factor(ZoomFlow.readBack(lost, lost.zoom.generation, "2"))!!, 0.0)
        // a timeout after the answer came changes nothing
        val done = ZoomFlow.readBack(n.state, n.state.zoom.generation, "4", n.ticket)
        assertEquals(done, ZoomFlow.timedOut(done, n.ticket))
    }

    @Test fun a_late_answer_from_before_a_mode_change_cant_land() {
        val fhd = nativeAt(CameraBook.apply(nativeAt(mini), CamKey.RES_FPS, "RESOLUTION_1920x1080|FRAME_RATE_50_FPS"), "2")
        val n = pickNative(fhd, "4")
        val photo = CameraBook.withMode(n.state, CameraMode.PHOTO)
        assertNull(photo.zoom.pending)
        assertEquals("—", ZoomFlow.label(photo))
        assertEquals(photo, ZoomFlow.readBack(photo, n.state.zoom.generation, "4", n.ticket))
        assertEquals(photo, ZoomFlow.readBack(photo, n.state.zoom.generation, "4"))
        assertEquals(photo, ZoomFlow.answered(photo, n.ticket, "error"))
        assertEquals("1x", ZoomFlow.label(ZoomFlow.readBack(photo, photo.zoom.generation, "1")))
        // zoom stays on both tabs and its label reads as a factor
        assertTrue(CameraBook.view(air, CamGroup.PHOTO).any { it.key == CamKey.ZOOM })
        assertTrue(CameraBook.view(air, CamGroup.VIDEO).any { it.key == CamKey.ZOOM })
        assertEquals("3x", CamLabels.label(CamKey.ZOOM, "3.0"))
    }

    @Test fun zoom_narrows_the_field_of_view() {
        val fov = CameraFov.of(DroneModel.MAVIC_AIR_2, CameraMode.VIDEO)
        val z2 = fov.zoomed(2.0)
        assertEquals(fov.tanHalfH / 2, z2.tanHalfH, 1e-9)
        assertEquals(fov.tanHalfV / 2, z2.tanHalfV, 1e-9)
        assertEquals(fov, fov.zoomed(1.0))
    }
}
