package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Air 2S, Mini SE and Mavic 2 Pro / Zoom next to the Mini 2 and Air 2: detection and DJI's published figures. */
class DroneModelsTest {
    private val added = listOf(DroneModel.AIR_2S, DroneModel.MINI_SE, DroneModel.MAVIC_2_PRO, DroneModel.MAVIC_2_ZOOM)

    @Test fun detectsEachDroneByDjisModelName() {
        assertEquals(DroneModel.MINI_2, DroneModel.fromDji("DJI_MINI_2"))
        assertEquals(DroneModel.MAVIC_AIR_2, DroneModel.fromDji("MAVIC_AIR_2"))
        assertEquals(DroneModel.AIR_2S, DroneModel.fromDji("DJI_AIR_2S"))
        assertEquals(DroneModel.MINI_SE, DroneModel.fromDji("DJI_MINI_SE"))
        assertEquals(DroneModel.MAVIC_2_PRO, DroneModel.fromDji("MAVIC_2_PRO"))
        assertEquals(DroneModel.MAVIC_2_ZOOM, DroneModel.fromDji("MAVIC_2_ZOOM"))
        assertEquals(DroneModel.PHANTOM_4_PRO_V2, DroneModel.fromDji("PHANTOM_4_PRO_V2"))
        // a Mavic 2 that doesn't say which camera, the older Phantom 4s and anything else stay unknown
        for (n in listOf("MAVIC_2", "PHANTOM_4_PRO", "PHANTOM_4", "MAVIC_MINI", "UNKNOWN_AIRCRAFT", "", null)) assertEquals(n, DroneModel.OTHER, DroneModel.fromDji(n))
    }

    @Test fun everyKnownDroneHasFigures() {
        for (m in DroneModel.entries) assertEquals(m.name, m != DroneModel.OTHER, DroneSpecs.of(m) != null)
        assertTrue(added.all { it.known })
        assertFalse(DroneModel.DEMO.known); assertFalse(DroneModel.OTHER.known)
        // the names are saved in missions and settings
        assertEquals(listOf("AIR_2S", "MINI_SE", "MAVIC_2_PRO", "MAVIC_2_ZOOM"), added.map { it.name })
    }

    @Test fun cameraShapeAndFootprint() {
        assertEquals(1.5, DroneModel.AIR_2S.photoAspect, 0.0); assertEquals(5472, DroneModel.AIR_2S.photoWidthPx)
        assertEquals(1.5, DroneModel.MAVIC_2_PRO.photoAspect, 0.0); assertEquals(5472, DroneModel.MAVIC_2_PRO.photoWidthPx)
        assertEquals(4.0 / 3.0, DroneModel.MINI_SE.photoAspect, 0.0); assertEquals(4000, DroneModel.MINI_SE.photoWidthPx)
        // straight down from 100 m: 3:2 photos, 88 deg diagonal on the Air 2S, 77 deg on the Mavic 2 Pro (same maths as the planner)
        val a = CameraFov.of(DroneModel.AIR_2S, CameraMode.PHOTO)
        assertEquals(160.7, 200 * a.tanHalfH, 0.1); assertEquals(107.1, 200 * a.tanHalfV, 0.1)
        val p = CameraFov.of(DroneModel.MAVIC_2_PRO, CameraMode.PHOTO)
        assertEquals(132.4, 200 * p.tanHalfH, 0.1); assertEquals(88.2, 200 * p.tanHalfV, 0.1)
        // video is cut from the photo's width, so it keeps the horizontal view
        assertEquals(a.hDeg, CameraFov.of(DroneModel.AIR_2S, CameraMode.VIDEO).hDeg, 1e-9)
        // the Air 2S's 5472 px photos: about 2.9 cm per pixel at 100 m
        assertEquals(2.94, ScanPlanner.detailCmPerPx(ScanSettings(model = DroneModel.AIR_2S, imageWidthPx = 5472, aboveTreesM = 100.0)), 0.01)
    }

    @Test fun perDroneLimits() {
        assertEquals(24.0, GimbalLimits.upLimit(DroneModel.AIR_2S, true), 0.0)
        assertEquals(20.0, GimbalLimits.upLimit(DroneModel.MINI_SE, true), 0.0)
        assertEquals(30.0, GimbalLimits.upLimit(DroneModel.MAVIC_2_PRO, true), 0.0)
        assertEquals(0.0, GimbalLimits.upLimit(DroneModel.MAVIC_2_ZOOM, false), 0.0)
        assertEquals(0.0, GimbalLimits.upLimit(DroneModel.OTHER, true), 0.0)
        assertEquals(8.5, FlightWeather.windLimitMs(DroneModel.AIR_2S), 0.0)
        assertEquals(8.5, FlightWeather.windLimitMs(DroneModel.MINI_SE), 0.0)
        assertEquals(8.0, FlightWeather.windLimitMs(DroneModel.MAVIC_2_PRO), 0.0)
        assertEquals(8.0, FlightWeather.windLimitMs(DroneModel.MAVIC_AIR_2), 0.0)
        assertEquals(10.5, FlightWeather.windLimitMs(DroneModel.MINI_2), 0.0)
        assertEquals(20.0, ScanPlanner.batteryMinutes(DroneModel.AIR_2S), 0.0)
        assertEquals(17.0, ScanPlanner.batteryMinutes(DroneModel.MINI_SE), 0.0)
        assertEquals(22.0, ScanPlanner.batteryMinutes(DroneModel.MAVIC_AIR_2), 0.0)
        assertEquals(18.0, ScanPlanner.batteryMinutes(DroneModel.OTHER), 0.0)
        assertTrue(DroneSpecs.of(DroneModel.AIR_2S)!!.airSense)
        assertFalse(DroneSpecs.of(DroneModel.MINI_SE)!!.airSense)
        assertFalse(DroneSpecs.of(DroneModel.MAVIC_2_PRO)!!.airSense)
        assertEquals(DroneSpecs.of(DroneModel.MAVIC_AIR_2), DroneSpecs.of(DroneModel.DEMO)) // the demo flies like the owner's Air 2
    }

    @Test fun windFromLeanIsSaneForEveryDrone() {
        for (m in DroneModel.entries.filter { it != DroneModel.OTHER }) {
            val s = DroneSpecs.of(m)!!
            assertEquals(m.name, s.fastMs, WindAloft.speedMs(s.fastTiltDeg, m)!!, 0.2)
            assertEquals(m.name, s.normalMs, WindAloft.speedMs(s.normalTiltDeg, m)!!, 0.2)
            var last = 0.0
            for (t in 1..s.fastTiltDeg.toInt()) { val v = WindAloft.speedMs(t.toDouble(), m)!!; assertTrue("$m $t", v > last); last = v }
            assertEquals(m.name, 10.0, WindAloft.tiltDeg(WindAloft.speedMs(10.0, m)!!, m)!!, 0.01)
        }
        assertNull(WindAloft.speedMs(20.0, DroneModel.OTHER))
    }

    @Test fun obstacleSensorsFollowTheDrone() {
        assertEquals(listOf(SensorDir.FRONT, SensorDir.BACK, SensorDir.DOWN), Obstacles.sensors(DroneModel.AIR_2S).map { it.dir })
        assertEquals(listOf(SensorDir.FRONT, SensorDir.BACK, SensorDir.DOWN), Obstacles.sensors(DroneModel.MAVIC_2_ZOOM).map { it.dir })
        assertEquals(listOf(SensorDir.DOWN), Obstacles.sensors(DroneModel.MINI_SE).map { it.dir })
        val now = 10_000L
        val se = Obstacles.lines(DroneModel.MINI_SE, null, 2.0, DownTof.IN_USE, now - 50, now)
        assertTrue(se.toString(), se.any { it.startsWith("Down: ") && "downward sensor" in it })
        assertTrue(se.last().contains("The Mini SE has no forward, backward or side obstacle sensors"))
        assertTrue(Obstacles.lines(DroneModel.MAVIC_2_PRO, null, null, null, null, now).any { "Tripod and ActiveTrack" in it })
    }

    @Test fun cameraSettingsNameTheDrone() {
        val modes = CameraProfiles.options(DroneModel.AIR_2S, CamKey.PHOTO_MODE, CameraProfiles.defaults(DroneModel.AIR_2S))
        assertEquals("The Air 2S doesn't have this.", modes.first { it.id == "PHOTO_HIGH_RESOLUTION" }.unavailable)
        assertNull(CameraProfiles.options(DroneModel.MAVIC_AIR_2, CamKey.PHOTO_MODE, emptyMap()).first { it.id == "PHOTO_HIGH_RESOLUTION" }.unavailable)
        assertEquals("RATIO_3_2", CameraProfiles.defaults(DroneModel.MAVIC_2_PRO)[CamKey.ASPECT])
        assertEquals(listOf("RATIO_3_2", "RATIO_16_9"), CameraProfiles.options(DroneModel.MAVIC_2_PRO, CamKey.ASPECT, emptyMap()).map { it.id })
        val iso = CameraProfiles.options(DroneModel.MINI_SE, CamKey.ISO, emptyMap()).first { it.id == "ISO_6400" }
        assertEquals("The Mini SE goes up to ISO 3200.", iso.unavailable)
        // the Mini SE films 2.7K at most, and starts there
        val res = CameraProfiles.resFps(DroneModel.MINI_SE, "VIDEO_NORMAL")
        assertTrue(res.none { it.contains("3840") }); assertTrue(CameraProfiles.defaults(DroneModel.MINI_SE)[CamKey.RES_FPS]!! in res)
    }

    private fun mission(drone: String) = """{"format":"dronesurvey-mission","version":1,"name":"T","drone":"$drone",""" +
        """"takeoff":{"lat":38.9,"lon":-120.84,"groundM":null},"settings":{"speedMps":2.0},""" +
        """"route":[{"index":0,"lat":38.9005,"lon":-120.84,"altM":40.0,"speedMps":2.0,"headingDeg":null,"gimbalPitchDeg":-90.0,"actions":[{"type":"photo"}]}]}"""

    @Test fun missionsKnowTheNewDronesByName() {
        for (m in added) assertEquals(m, MissionFormat.parse(mission(m.name)).drone)
        assertNull(MissionFormat.parse(mission("PHANTOM_4")).drone)
        assertNull(MissionFormat.parse(mission("DEMO")).drone)
        // planned for one camera, flown with another: the warning names both
        val w = MissionCheck.warnings(MissionFormat.parse(mission("AIR_2S")), null, DroneModel.MINI_SE)
        assertTrue(w.toString(), w.any { "DJI Air 2S" in it && "DJI Mini SE" in it })
    }

    @Test fun air2sVideoModes() {
        val res = CameraProfiles.resFps(DroneModel.AIR_2S, "VIDEO_NORMAL")
        assertTrue(res.toString(), "RESOLUTION_5472x3078|FRAME_RATE_29_DOT_970_FPS" in res)
        assertTrue(res.none { it.contains("5472") && it.contains("59_DOT") })
        assertEquals("5.4K 30", CamLabels.resFps("RESOLUTION_5472x3078|FRAME_RATE_29_DOT_970_FPS"))
        assertEquals(listOf("RESOLUTION_1920x1080|FRAME_RATE_120_FPS"), CameraProfiles.resFps(DroneModel.AIR_2S, "SLOW_MOTION"))
        fun zoom(r: String) = CameraProfiles.zoomLimit(mapOf(CamKey.RES_FPS to r), CameraMode.VIDEO, DroneModel.AIR_2S).first
        assertEquals(1, zoom("RESOLUTION_5472x3078|FRAME_RATE_25_FPS"))
        assertEquals(4, zoom("RESOLUTION_3840x2160|FRAME_RATE_29_DOT_970_FPS"))
        // the Air 2's own 4K limit is unchanged
        assertEquals(2, CameraProfiles.zoomLimit(mapOf(CamKey.RES_FPS to "RESOLUTION_3840x2160|FRAME_RATE_29_DOT_970_FPS"), CameraMode.VIDEO).first)
        val modes = CameraProfiles.options(DroneModel.AIR_2S, CamKey.VIDEO_MODE, emptyMap())
        assertEquals("The Air 2S doesn't have this.", modes.first { it.id == "VIDEO_HDR" }.unavailable)
        assertNull(modes.first { it.id == "SLOW_MOTION" }.unavailable)
    }

    @Test fun phantom4ProV2() {
        val m = DroneModel.PHANTOM_4_PRO_V2
        assertTrue(m.known); assertEquals("PHANTOM_4_PRO_V2", m.name)
        assertEquals(1.5, m.photoAspect, 0.0); assertEquals(5472, m.photoWidthPx)
        // 84 deg diagonal, 3:2: about 150 x 100 m straight down from 100 m, 2.7 cm per pixel (same maths as the planner)
        val f = CameraFov.of(m, CameraMode.PHOTO)
        assertEquals(149.8, 200 * f.tanHalfH, 0.1); assertEquals(99.9, 200 * f.tanHalfV, 0.1)
        assertEquals(2.74, ScanPlanner.detailCmPerPx(ScanSettings(model = m, imageWidthPx = 5472, aboveTreesM = 100.0)), 0.01)
        assertEquals(30.0, GimbalLimits.upLimit(m, true), 0.0)
        assertEquals(10.0, FlightWeather.windLimitMs(m), 0.0)
        assertEquals(19.0, ScanPlanner.batteryMinutes(m), 0.0)
        assertFalse(DroneSpecs.of(m)!!.airSense)
        assertEquals(listOf(SensorDir.FRONT, SensorDir.BACK, SensorDir.DOWN), Obstacles.sensors(m).map { it.dir })
        assertEquals(30.0, Obstacles.sensors(m).first { it.dir == SensorDir.FRONT }.maxM, 0.0)
        assertTrue(Obstacles.lines(m, null, null, null, null, 10_000L).last().contains("Beginner and Tripod"))
        // camera: 3:2, 4:3 and 16:9 photos, D-Log, C4K, no internal storage, no SmartPhoto or HDR video
        assertEquals(listOf("RATIO_3_2", "RATIO_4_3", "RATIO_16_9"), CameraProfiles.options(m, CamKey.ASPECT, emptyMap()).map { it.id })
        assertEquals("RATIO_3_2", CameraProfiles.defaults(m)[CamKey.ASPECT])
        assertEquals(listOf("NONE", "D_LOG"), CameraProfiles.options(m, CamKey.COLOR, emptyMap()).map { it.id })
        assertEquals("D-Log", CamLabels.label(CamKey.COLOR, "D_LOG"))
        val res = CameraProfiles.resFps(m, "VIDEO_NORMAL")
        assertTrue(res.toString(), "RESOLUTION_4096x2160|FRAME_RATE_59_DOT_940_FPS" in res)
        assertTrue(CameraProfiles.defaults(m)[CamKey.RES_FPS]!! in res)
        assertEquals(listOf("RESOLUTION_1920x1080|FRAME_RATE_120_FPS"), CameraProfiles.resFps(m, "SLOW_MOTION"))
        assertEquals("The Phantom 4 Pro has no internal storage.", CameraProfiles.options(m, CamKey.STORAGE, emptyMap()).first { it.id == "INTERNAL_STORAGE" }.unavailable)
        val modes = CameraProfiles.options(m, CamKey.PHOTO_MODE, emptyMap())
        for (id in listOf("PHOTO_HIGH_RESOLUTION", "PHOTO_SMART", "PHOTO_HDR", "PHOTO_HYPER_LIGHT")) assertTrue(id, modes.first { it.id == id }.unavailable != null)
        assertNull(modes.first { it.id == "PHOTO_BURST" }.unavailable)
        assertTrue(CameraProfiles.options(m, CamKey.VIDEO_MODE, emptyMap()).first { it.id == "VIDEO_HDR" }.unavailable != null)
        assertEquals(m, MissionFormat.parse(mission(m.name)).drone)
        // the Air 2 is unchanged: 4:3 and 16:9, D-Cinelike
        assertEquals(listOf("RATIO_4_3", "RATIO_16_9"), CameraProfiles.options(DroneModel.MAVIC_AIR_2, CamKey.ASPECT, emptyMap()).map { it.id })
        assertEquals(listOf("NONE", "D_CINELIKE"), CameraProfiles.options(DroneModel.MAVIC_AIR_2, CamKey.COLOR, emptyMap()).map { it.id })
    }
}
