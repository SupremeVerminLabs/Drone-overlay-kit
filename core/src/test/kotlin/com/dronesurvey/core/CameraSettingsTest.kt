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

    @Test fun zoom_limits_follow_mode_and_resolution() {
        val video4k = air.copy(mode = CameraMode.VIDEO)
        assertNull(CameraBook.check(video4k, CamKey.ZOOM, "2"))
        assertNotNull(CameraBook.check(video4k, CamKey.ZOOM, "4"))
        val fhd = CameraBook.apply(video4k, CamKey.RES_FPS, "RESOLUTION_1920x1080|FRAME_RATE_29_DOT_970_FPS")
        assertNull(CameraBook.check(fhd, CamKey.ZOOM, "4"))
        // going back to 4K brings a 4x zoom down to 2x
        val z4 = CameraBook.apply(fhd, CamKey.ZOOM, "4")
        assertEquals("2", CameraBook.apply(z4, CamKey.RES_FPS, "RESOLUTION_3840x2160|FRAME_RATE_29_DOT_970_FPS")[CamKey.ZOOM])
        // photos: 2x, and none in 48 MP
        val photo = CameraBook.withMode(z4, CameraMode.PHOTO)
        assertEquals("2", photo[CamKey.ZOOM])
        assertNotNull(CameraBook.check(photo, CamKey.ZOOM, "4"))
        assertEquals("1", CameraBook.apply(photo, CamKey.PHOTO_MODE, "PHOTO_HIGH_RESOLUTION")[CamKey.ZOOM])
        // the Mini 2 has the same limits
        assertNull(CameraBook.check(CameraBook.apply(mini, CamKey.RES_FPS, "RESOLUTION_1920x1080|FRAME_RATE_50_FPS"), CamKey.ZOOM, "4"))
        // zoom is on both the Photo and Video tabs
        assertTrue(CameraBook.view(air, CamGroup.PHOTO).any { it.key == CamKey.ZOOM })
        assertTrue(CameraBook.view(air, CamGroup.VIDEO).any { it.key == CamKey.ZOOM })
        assertEquals("1080p 30 4x", CameraBook.summary(z4, CameraMode.VIDEO))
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
