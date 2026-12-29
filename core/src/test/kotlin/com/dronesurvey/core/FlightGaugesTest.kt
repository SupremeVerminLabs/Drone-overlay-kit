package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightGaugesTest {
    private val home = LatLon(37.0, -122.0)
    private fun flying(distM: Double = 420.0, h: Double = 55.0, bat: Int = 68, yaw: Double = 0.0) = Telemetry(
        connected = true, stateFresh = true, model = DroneModel.MINI_2, flying = true, motorsOn = true, homeSet = true, home = home,
        position = Geo.fromEastNorth(home, 0.0, distM), heightM = h, batteryPct = bat, aircraftYawDeg = yaw)

    @Test fun homeBatteryEstimateGrowsWithDistanceAndHeadwind() {
        val near = HomeBatteryGauge.of(flying())!!
        val far = HomeBatteryGauge.of(flying(distM = 1500.0))!!
        assertFalse(near.fromDji)
        assertTrue(far.neededPct > near.neededPct)
        // drone due north of home, wind from the south: flying home is straight into it
        val gust = WindReading(6.0, 180.0, 55.0, 20.0, atMs = 1_000, atLeast = false)
        assertTrue(HomeBatteryGauge.of(flying(distM = 1500.0), gust, 2_000)!!.neededPct > far.neededPct)
        // an old reading isn't used
        assertEquals(far.neededPct, HomeBatteryGauge.of(flying(distM = 1500.0), gust, 1_000 + HomeBatteryGauge.WIND_MAX_AGE_MS + 1)!!.neededPct)
    }

    @Test fun homeBatteryPrefersDjisFigureAndGoesRedWithoutMargin() {
        val dji = HomeBatteryGauge.of(flying().copy(rthBatteryNeededPct = 30, estimatedHomeSec = 90))!!
        assertTrue(dji.fromDji); assertEquals(30, dji.neededPct); assertEquals(1.5, dji.minutes!!, 1e-9)
        assertEquals(GaugeLevel.OK, dji.level)
        assertEquals(GaugeLevel.DANGER, HomeBatteryGauge.of(flying(bat = 30).copy(rthBatteryNeededPct = 25))!!.level)
        assertEquals(GaugeLevel.DANGER, HomeBatteryGauge.of(flying(bat = 5))!!.level)
        assertNull("nothing on the ground", HomeBatteryGauge.of(flying().copy(flying = false)))
    }

    @Test fun homeBatteryNeverGreenOnANaNReading() {
        assertNull(HomeBatteryGauge.of(flying(h = Double.NaN)))
        assertNull(HomeBatteryGauge.of(flying().copy(distanceFromHomeM = Double.NaN)))
    }

    @Test fun aboveGroundUsesTheLidarGroundAndMarks400ft() {
        val a = AboveGroundGauge.of(flying(h = 72.0), 0.0, homeGroundM = 160.0, groundBelowM = 150.0)!!
        assertEquals(82.0, a.meters, 1e-9); assertTrue(a.terrainKnown); assertFalse(a.over400)
        val b = AboveGroundGauge.of(flying(h = 122.0), 0.0, null, null)!!
        assertFalse(b.terrainKnown); assertTrue(b.over400)
        // ground rising under the drone brings it closer
        assertTrue(AboveGroundGauge.of(flying(h = 50.0), 0.0, 100.0, 140.0)!!.meters < 50.0)
    }

    @Test fun footprintShapeIsTurnedToTheCameraHeading() {
        val fov = CameraFov.of(DroneModel.MINI_2, CameraMode.PHOTO)
        val north = CameraPose(home, 80.0, 0.0, -90.0)
        val east = north.copy(yawDeg = 90.0)
        val a = FootprintGauge.of(FootprintCalc.compute(north, fov), north)!!
        val b = FootprintGauge.of(FootprintCalc.compute(east, fov), east)!!
        assertEquals(a.widthM, b.widthM, 0.5); assertEquals(a.depthM, b.depthM, 0.5)
        // a 4:3 photo looking straight down: wider across than ahead
        assertTrue(a.widthM > a.depthM)
        val high = CameraPose(home, 160.0, 0.0, -90.0)
        assertTrue(FootprintGauge.of(FootprintCalc.compute(high, fov), high)!!.widthM > a.widthM)
    }

    @Test fun windArrowPointsDownwindFromTheNose() {
        val r = WindReading(5.0, 270.0, 40.0, 10.0, atMs = 0, atLeast = false)
        val north = WindGauge.of(r, flying(yaw = 0.0), 1_000)!!
        assertEquals(90.0, north.arrowDeg, 1e-9); assertTrue(north.noseUp)
        assertEquals(0.0, WindGauge.of(r, flying(yaw = 90.0), 1_000)!!.arrowDeg, 1e-9)
        assertEquals(GaugeLevel.OK, north.level)
        assertEquals(GaugeLevel.DANGER, WindGauge.of(r.copy(speedMs = 11.0), flying(), 1_000)!!.level)
        assertTrue(WindGauge.of(r, flying(), WindAloft.WARN_AGE_MS + 1)!!.stale)
        assertNull(WindGauge.of(r, flying(), WindGauge.HIDE_AGE_MS + 1))
    }

    private fun photo(id: String, ms: Long, p: LatLon) = SurveyRecord(id = id, epochMs = ms, kind = CaptureKind.PHOTO, demo = true, appVersion = null,
        droneModel = "Demo", cameraMode = "PHOTO", cameraSetting = null, position = p, heightAboveTakeoffM = 70.0, heightAboveGroundM = 70.0,
        takeoffAboveGroundM = 0.0, groundAtHomeM = null, groundBelowM = null, home = null, cameraHeadingDeg = 0.0, headingSource = null,
        gimbalPitchDeg = -90.0, gimbalPitchSource = null, aircraftYawDeg = 0.0, aircraftPitchDeg = null, aircraftRollDeg = null, hfovDeg = null,
        vfovDeg = null, groundCenter = null, groundCenterDistanceM = null, footprint = emptyList(), footprintClipped = null, gpsLevel = null,
        satellites = null, flags = emptyList())

    @Test fun overlapFromTheLastTwoPhotosOrTheTimedShot() {
        val fov = CameraFov.of(DroneModel.MINI_2, CameraMode.PHOTO)
        val t = flying(h = 70.0).copy(cameraMode = CameraMode.PHOTO, gimbalPitchDeg = -90.0, velN = 4.0)
        val shots = listOf(photo("b", 10_000, Geo.fromEastNorth(home, 0.0, 8.0)), photo("a", 8_000, home))
        val m = OverlapGauge.of(t, 70.0, fov, shots, null, 12_000)!!
        assertTrue(m.measured); assertEquals(8.0, m.spacingM, 0.05)
        assertEquals((1 - 8.0 / (2 * 70.0 * fov.tanHalfV)) * 100, m.percent, 0.1)
        // no recent pair: speed x interval while Timed shot runs
        val timed = OverlapGauge.of(t.copy(shootingTimed = true), 70.0, fov, shots, 2.0, 60_000)!!
        assertFalse(timed.measured); assertEquals(8.0, timed.spacingM, 1e-9)
        // flying faster leaves less overlap; higher leaves more
        assertTrue(OverlapGauge.percent(16.0, 70.0, fov).first < OverlapGauge.percent(8.0, 70.0, fov).first)
        assertTrue(OverlapGauge.percent(8.0, 140.0, fov).first > OverlapGauge.percent(8.0, 70.0, fov).first)
        assertNull("camera not looking down", OverlapGauge.of(t.copy(gimbalPitchDeg = -30.0), 70.0, fov, shots, null, 12_000))
        assertNull("video mode", OverlapGauge.of(t.copy(cameraMode = CameraMode.VIDEO), 70.0, fov, shots, null, 12_000))
        assertNotNull(OverlapGauge.of(t, 70.0, fov, shots, null, 12_000))
    }
}
