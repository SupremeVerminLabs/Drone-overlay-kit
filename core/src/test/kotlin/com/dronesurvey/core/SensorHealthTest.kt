package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class SensorHealthTest {
    private val ground = Telemetry(connected = true, stateFresh = true, gpsLevel = 5, satellites = 18, aircraftPitchDeg = 1.0, aircraftRollDeg = -2.0,
        gimbalPitchDeg = -30.0, gimbalPitchReported = true, gimbalUpLimitDeg = 24.0)
    private val healthy = SensorReadings(compass = listOf("NORMAL_MODULUS"), compassError = false, gyro = listOf("NORMAL_BIAS"), accel = listOf("NORMAL_BIAS"),
        imuPreheating = false, ultrasonicError = false, gimbalPitchAtStop = false, gimbalRollAtStop = false, gimbalYawAtStop = false, gimbalOverloaded = false)

    private fun row(rows: List<SensorRow>, key: String) = rows.first { it.key == key }

    @Test fun healthyDroneReadsOkAndIsReadyToSurvey() {
        val rows = SensorCheck.rows(healthy, ground)
        assertTrue(rows.joinToString { "${it.key}=${it.health}" }, rows.all { it.health == Health.OK })
        val ready = SensorCheck.readiness(rows, null)
        assertEquals(Health.OK, ready.first { it.what == "Survey" }.health)
        // automated sticks wait for a hover check
        assertEquals(Health.CAUTION, ready.first { it.what == "Automated sticks" }.health)
        assertEquals("None needed now.", ready.first { it.what == "Calibration" }.text)
        assertEquals("All read normally.", SensorCheck.summary(rows))
        assertTrue(SensorCheck.warnings(healthy, ground).isEmpty())
    }

    @Test fun compassInterferenceAndBiasPointToTheRightFix() {
        val s = healthy.copy(compass = listOf("NORMAL_MODULUS", "SERIOUS_MODULUS"), accel = listOf("LARGE_BIAS"))
        val rows = SensorCheck.rows(s, ground)
        assertEquals(Health.PROBLEM, row(rows, "compass").health)
        assertEquals(Calibration.COMPASS, row(rows, "compass").fix)
        assertEquals(Calibration.IMU, row(rows, "imu").fix)
        val ready = SensorCheck.readiness(rows, null)
        assertEquals(Health.PROBLEM, ready.first { it.what == "Survey" }.health)
        assertTrue(ready.first { it.what == "Calibration" }.text, ready.first { it.what == "Calibration" }.text.contains("compass, motion sensors (IMU)"))
        val w = SensorCheck.warnings(s, ground)
        assertEquals(setOf("sensor-compass", "sensor-imu"), w.map { it.key }.toSet())
        // flying, a compass fault is a danger
        assertEquals(Severity.DANGER, SensorCheck.warnings(s, ground.copy(flying = true, motorsOn = true)).first { it.key == "sensor-compass" }.severity)
    }

    @Test fun warmingUpAndWeakInterferenceAreOnlyCautions() {
        val rows = SensorCheck.rows(healthy.copy(imuPreheating = true, compass = listOf("WEAK_MODULUS")), ground)
        assertEquals(Health.CAUTION, row(rows, "imu").health)
        assertEquals(Health.CAUTION, row(rows, "compass").health)
        assertNull(row(rows, "compass").fix)
    }

    @Test fun pitchAtItsStopIsNormalStraightDownButNotHalfway() {
        val down = ground.copy(gimbalPitchDeg = -90.0)
        assertEquals(Health.OK, SensorCheck.gimbalRow(healthy.copy(gimbalPitchAtStop = true), down).health)
        val half = SensorCheck.gimbalRow(healthy.copy(gimbalPitchAtStop = true), ground)
        assertEquals(Health.PROBLEM, half.health)
        assertTrue(half.gimbalHelp)
        assertEquals(Health.UNKNOWN, SensorCheck.gimbalRow(healthy, ground.copy(gimbalPitchReported = false)).health)
    }

    @Test fun djiGimbalDiagnosticShowsAndOffersTheGimbalCheck() {
        val s = healthy.copy(diagnostics = listOf(DjiDiagnostic("GIMBAL", 2003, "Gimbal stuck", "Check the gimbal can move freely"), DjiDiagnostic("BATTERY", 5, "x", "")))
        val rows = SensorCheck.rows(s, ground)
        val d = row(rows, "diag:GIMBAL:2003")
        assertTrue(d.gimbalHelp)
        assertEquals("Gimbal stuck. Check the gimbal can move freely.", d.text)
        assertEquals(Health.CAUTION, row(rows, "gimbal").health)
        // the banner carries DJI's gimbal message, not the battery one (battery has its own warnings)
        assertEquals(listOf("dji-diag:GIMBAL:2003"), SensorCheck.warnings(s, ground).map { it.key })
    }

    @Test fun tiltedGroundBlocksImuCalibrationAndFlyingBlocksAll() {
        val tilted = ground.copy(aircraftRollDeg = 12.0)
        assertEquals(Health.CAUTION, SensorCheck.levelRow(tilted)!!.health)
        assertNotNull(SensorCheck.calibrationBlock(Calibration.IMU, tilted, healthy))
        assertNull(SensorCheck.calibrationBlock(Calibration.COMPASS, tilted, healthy))
        for (c in Calibration.entries) assertNotNull(SensorCheck.calibrationBlock(c, ground.copy(flying = true, motorsOn = true), healthy))
        assertNull(SensorCheck.calibrationBlock(Calibration.GIMBAL, ground, healthy))
    }

    @Test fun calibrationProgressFollowsDjiStates() {
        assertTrue(SensorCheck.calibrationProgress(Calibration.COMPASS, healthy.copy(compassCalibration = "VERTICAL"))!!.contains("nose down"))
        val imu = SensorCheck.calibrationProgress(Calibration.IMU, healthy.copy(imuCalibration = "CALIBRATING", imuCalibrationPct = 40, imuSidesLeft = listOf("LEFT_DOWN")))!!
        assertTrue(imu, imu.contains("40%") && imu.contains("left side down"))
        assertNull(SensorCheck.calibrationProgress(Calibration.GIMBAL, healthy))
    }

    // ---------------- hover check ----------------

    private val home = LatLon(45.0, -122.0)

    private fun feedHover(check: HoverCheck, seconds: Double, posAt: (Double) -> Pair<Double, Double>, yawAt: (Double) -> Double = { 90.0 }, t0: Double = 0.0) {
        var t = t0
        while (t <= t0 + seconds) {
            val (e, n) = posAt(t)
            val (e2, n2) = posAt(t + 0.1)
            check.feed(Telemetry(connected = true, stateFresh = true, flying = true, motorsOn = true, position = Geo.fromEastNorth(home, e, n), heightM = 20.0,
                aircraftYawDeg = yawAt(t), aircraftPitchDeg = 0.5 * sin(t), aircraftRollDeg = 0.5 * cos(t), velE = (e2 - e) / 0.1, velN = (n2 - n) / 0.1),
                SensorReadings(), (t * 1000).toLong())
            t += 0.1
        }
    }

    @Test fun steadyHoverAndStraightForwardFlightPass() {
        val c = HoverCheck()
        feedHover(c, 10.5, { t -> 0.05 * t to 0.0 })
        assertEquals(HoverCheck.Phase.FORWARD, c.phase)
        // flying east at 5 m/s with the nose east
        feedHover(c, 5.5, { t -> 5.0 * t to 0.0 }, t0 = 11.0)
        assertEquals(HoverCheck.Phase.DONE, c.phase)
        val r = c.results()
        assertTrue(r.joinToString { "${it.key}=${it.health} ${it.text}" }, r.all { it.health == Health.OK })
    }

    @Test fun circlingWhileHoveringIsTheCompassToiletBowl() {
        val c = HoverCheck()
        // a 1.5 m circle every 4 s: the classic toilet bowl
        feedHover(c, 10.5, { t -> 1.5 * sin(t * Math.PI / 2) to 1.5 * cos(t * Math.PI / 2) - 1.5 })
        val hold = c.results().first { it.key == "hold" }
        assertEquals(Health.PROBLEM, hold.health)
        assertEquals(Calibration.COMPASS, hold.fix)
    }

    @Test fun flyingOffItsNoseFlagsTheCompass() {
        val c = HoverCheck()
        feedHover(c, 10.5, { _ -> 0.0 to 0.0 })
        // moving east, but the nose says 50° (north-east)
        feedHover(c, 5.5, { t -> 5.0 * t to 0.0 }, yawAt = { 50.0 }, t0 = 11.0)
        val h = c.results().first { it.key == "heading" }
        assertEquals(Health.PROBLEM, h.health)
        assertTrue(h.text, h.text.contains("40°"))
    }

    @Test fun movingTooFastRestartsTheHover() {
        val c = HoverCheck()
        feedHover(c, 5.0, { t -> 0.0 to 0.0 })
        assertEquals(HoverCheck.Phase.HOVER, c.phase)
        feedHover(c, 1.0, { t -> 6.0 * t to 0.0 }, t0 = 5.1)
        assertEquals(HoverCheck.Phase.WAIT, c.phase)
    }

    // ---------------- gimbal check ----------------

    private val w = 160
    private val h = 90

    /** A sky-over-ground picture with a few stripes below, horizon at [y] (+ lean px across), like the demo drone's. */
    private fun scene(y: Double, leanPx: Double = 0.0): IntArray = IntArray(w * h) { i ->
        val x = i % w; val r = i / w
        val hy = y + leanPx * (x - w / 2.0) / w
        when {
            r < hy -> 180
            ((r - hy).toInt() / 6) % 2 == 0 -> 70
            else -> 95
        }
    }

    @Test fun pictureShiftFollowsTheHorizon() {
        val a = GimbalCheck.rowProfile(scene(45.0), w, h)
        val b = GimbalCheck.rowProfile(scene(30.0), w, h)
        assertEquals(-15.0, GimbalCheck.shift(a, b, 60)!!, 1.0)
        // a plain picture can't be read
        assertNull(GimbalCheck.shift(DoubleArray(h) { 120.0 }, DoubleArray(h) { 120.0 }, 60))
    }

    @Test fun horizonLeanIsMeasured() {
        val lean = GimbalCheck.horizonTilt(scene(45.0, leanPx = 8.0), w, h)!!
        // 8 px over the picture's width; measured between the side quarters' middles (3/4 of the width)
        assertEquals(Math.toDegrees(kotlin.math.atan(6.0 / 120.0)), lean, 1.0)
        assertEquals(0.0, GimbalCheck.horizonTilt(scene(45.0), w, h)!!, 0.5)
    }

    @Test fun shakeIsZeroForStillFramesAndLargeForJitter() {
        assertEquals(0.0, GimbalCheck.shake(List(4) { scene(45.0) }, w, h)!!, 0.01)
        val jitter = GimbalCheck.shake(listOf(scene(45.0), scene(49.0), scene(42.0), scene(47.0)), w, h)!!
        assertTrue("$jitter", jitter > 3)
    }

    private fun step(from: Double, to: Double, after: Double?, video: Double?, reachedMs: Long? = 500, overloaded: Boolean = false) =
        GimbalCheck.Step(from, to, from, after, reachedMs, video, GimbalCheck.expectedShift(to - from, 360, 40.0), overloaded)

    @Test fun gimbalVerdicts() {
        // moves and the picture follows
        assertEquals(GimbalCheck.Cause.NORMAL, GimbalCheck.judge(listOf(step(-30.0, -50.0, -50.0, -150.0), step(-50.0, -30.0, -30.0, 150.0)), 0.3, null, 0.0, 360).cause)
        // nothing moves at all
        val stuck = GimbalCheck.judge(listOf(step(-30.0, -50.0, -30.0, 0.0, reachedMs = null)), 0.3, null, 0.0, 360)
        assertEquals(GimbalCheck.Cause.STUCK, stuck.cause)
        assertTrue(stuck.next.contains("can't see dust"))
        // gets partway, motor overloaded
        assertEquals(GimbalCheck.Cause.STRAINING, GimbalCheck.judge(listOf(step(-30.0, -50.0, -41.0, -80.0, reachedMs = null, overloaded = true)), 0.3, null, 0.0, 360).cause)
        // the picture moved but the angle didn't
        assertEquals(GimbalCheck.Cause.ANGLE_READING, GimbalCheck.judge(listOf(step(-30.0, -50.0, -30.0, -150.0, reachedMs = null)), 0.3, null, 0.0, 360).cause)
        // fine, but the horizon leans while the gimbal says level
        assertEquals(GimbalCheck.Cause.OFF_LEVEL, GimbalCheck.judge(listOf(step(-10.0, -30.0, -30.0, -150.0)), 0.3, 2.4, 0.1, 360).cause)
        // fine, but shakes
        assertEquals(GimbalCheck.Cause.SHAKING, GimbalCheck.judge(listOf(step(-10.0, -30.0, -30.0, -150.0)), 4.0, null, 0.0, 360).cause)
        // no angle reported (Mini 2): goes by the picture alone
        val mini = GimbalCheck.judge(listOf(GimbalCheck.Step(-30.0, -50.0, null, null, null, -60.0, -180.0)), null, null, null, 360)
        assertEquals(GimbalCheck.Cause.NORMAL, mini.cause)
        assertTrue(mini.findings.first().contains("doesn't report"))
    }

    @Test fun planStaysInsideTheRange() {
        assertEquals(listOf(-20.0, 0.0), GimbalCheck.plan(10.0))
        assertEquals(listOf(-65.0, -85.0), GimbalCheck.plan(-90.0))
        for (p in GimbalCheck.plan(-40.0)) assertTrue(abs(p) <= 90)
    }

    @Test fun checklistGetsASensorsRow() {
        val w = WeatherCall(Verdict.UNKNOWN, emptyList())
        val ok = Preflight.items(ground, emptySet(), w, "Unknown", sensors = SensorCheck.summary(SensorCheck.rows(healthy, ground))).first { it.key == "sensors" }
        assertEquals(CheckState.OK, ok.state)
        val bad = Preflight.items(ground, emptySet(), w, "Unknown", sensors = SensorCheck.summary(SensorCheck.rows(healthy.copy(compassError = true), ground))).first { it.key == "sensors" }
        assertEquals(CheckState.LOOK, bad.state)
        assertTrue(bad.detail, bad.detail.startsWith("Compass: problem"))
        assertTrue(Preflight.items(ground, emptySet(), w, "Unknown").none { it.key == "sensors" })
        // no drone linked: the row stays, as Unknown
        assertEquals(CheckState.UNKNOWN, Preflight.items(Telemetry(), emptySet(), w, "Unknown", sensors = SensorCheck.summary(SensorCheck.rows(healthy, Telemetry()))).first { it.key == "sensors" }.state)
    }

    @Test fun bannerLinesStayShortEnoughToFitAtLargeFont() {
        val bad = healthy.copy(compass = listOf("SERIOUS_MODULUS"), accel = listOf("LARGE_BIAS"), gimbalOverloaded = true, ultrasonicError = true,
            diagnostics = listOf(DjiDiagnostic("GIMBAL", 1, "A very long message from DJI's firmware about the gimbal that keeps going on and on", "")))
        for (t in listOf(ground, ground.copy(flying = true, motorsOn = true))) for (w in SensorCheck.warnings(bad, t))
            assertTrue("${w.text.length}: ${w.text}", w.text.length <= SensorCheck.BANNER_MAX)
        val flyingCompass = SensorCheck.warnings(bad, ground.copy(flying = true, motorsOn = true)).first { it.key == "sensor-compass" }
        assertTrue(flyingCompass.text.endsWith("Fly it home carefully."))
        assertTrue(SensorCheck.warnings(bad, ground).first { it.key.startsWith("dji-diag") }.text.contains("…"))
    }
}
