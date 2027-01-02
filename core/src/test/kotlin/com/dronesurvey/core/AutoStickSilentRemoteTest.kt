package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The remote stops reporting its sticks while the drone's own link stays up. The app can't see the pilot take over then, so every
 * kind of automated run stops, the way a touched stick stops it. Fake time; nothing here says how often a real remote reports.
 */
class AutoStickSilentRemoteTest {
    private val home = LatLon(38.9071, -120.8388)
    private val t = Telemetry(
        connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0, flying = true,
        motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90, cameraMode = CameraMode.PHOTO,
    )
    private fun north(m: Double) = Geo.destination(home, 0.0, m)
    private val spots = (0..3).map { ScanSpot(it, ScanPass.NADIR, 0, north(it * 20.0), 30.0, 30.0, 0.0, -90.0, true) }
    private val area = listOf(45.0, 135.0, 225.0, 315.0).map { Geo.destination(home, it, 200.0) }
    private val ok = StickInput(t, pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER, planRevision = 1, spot = spots[1],
        envelope = FlightEnvelope(area, 0.0), remotePct = 100)
    private val limit = AutoStickGuard.PILOT_SILENT_MS

    private val runs: List<Motion> = listOf(
        Motion.AxisCheck(TestMoves.all.first { it.id == "yawR" }),
        Motion.Leg(LegSpec(1, "2", spots[1].position, 30.0, home, 30.0, 1)),
        Motion.Line(LineSupervisor.specFor(ScanPlan(area, ScanSettings(), spots, 0.0), emptySet(), spots[0], home, 30.0, 1)!!),
        Motion.Nudge(CoPilot.spec(MoveRequest("m", MoveDir.FORWARD, 5.0, "Sam"), t)!!, "Sam"),
        Motion.Hand, Motion.Remote("Sam"),
        Motion.Retrace(RetraceSpec(listOf(home, north(60.0)), listOf(30.0), listOf(2.0), 1, 0.01, 0.0)),
    )

    /** [m] as far as [to]; the next tick is at the returned time. */
    private fun AutoStickGuard.flyTo(to: Authority, m: Motion): Long {
        turnOn(); assertNull(arm(0, ok, m)); assertNull(m.label, start(m, 0, ok))
        var now = 0L
        while (now < 30_000) {
            if (auth == to) return now
            tick(ok, now)
            if (auth == Authority.ENABLING && to != Authority.ENABLING) enableVerified(now) else sendAcked()
            now += 100
        }
        error("${m.label} never got to $to: $auth $reason")
    }

    @Test fun everyRunStopsWhenTheRemoteGoesSilent() {
        for (m in runs) {
            val g = AutoStickGuard()
            val at = g.flyTo(Authority.TRACK, m)
            // late, but not past the limit: still flying
            g.tick(ok.copy(pilotAgeMs = limit), at)
            assertEquals(m.label, Authority.TRACK, g.auth)
            val o = g.tick(ok.copy(pilotAgeMs = limit + 1), at + 100)
            assertEquals(m.label, Authority.CANCELING, g.auth)
            assertEquals("The remote's stick reports stopped, so the app can't see you take over.", g.reason)
            assertTrue("${m.label}: virtual sticks off, nothing more sent", !o.virtualSticks && o.send == null)
        }
    }

    /** The same lock as a touched stick: released, locked, cleared by hand, and only the second one in a flight means land first. */
    @Test fun itLocksOnceLikeATouchedStick() {
        val silent = ok.copy(pilotAgeMs = 60_000)
        val g = AutoStickGuard()
        var at = g.flyTo(Authority.TRACK, runs[1])
        // the drone takes a second to confirm the release: silence mustn't count as a second fault meanwhile
        repeat(10) { g.tick(silent, at); at += 100 }
        assertEquals(Authority.CANCELING, g.auth)
        assertEquals(1, g.locksSinceLanding)
        g.offVerified(at); g.tick(silent, at)
        assertEquals(Authority.LOCKED, g.auth)
        // still silent: cleared or not, nothing can be armed
        assertNull(g.clearLock(at, silent))
        assertNotNull(g.arm(at, silent))
        assertNull(g.arm(at, ok))
    }

    @Test fun silenceStopsItWhileVirtualSticksAreOnAndNeverDelaysARelease() {
        for (s in listOf(Authority.ENABLING, Authority.NEUTRAL, Authority.BRAKE)) {
            val g = AutoStickGuard()
            val at = g.flyTo(s, runs[0])
            g.tick(ok.copy(pilotAgeMs = null), at)
            assertEquals(s.name, Authority.CANCELING, g.auth)
        }
        // already releasing: left alone, so the release deadline isn't started again
        val g = AutoStickGuard()
        val at = g.flyTo(Authority.RELEASE, runs[0])
        g.tick(ok.copy(pilotAgeMs = 60_000), at)
        assertEquals(Authority.RELEASE, g.auth)
        assertEquals(0, g.locksSinceLanding)
    }

    @Test fun oneLateOrOddReportDoesNotStopARun() {
        val g = AutoStickGuard()
        var at = g.flyTo(Authority.TRACK, runs[1])
        // one report missed every second, one over the start check's limit, one that arrives without stick positions
        for (age in listOf(100L, 1_100L, 100L, AutoStickGuard.PILOT_FRESH_MS + 400, 0L)) { g.tick(ok.copy(pilotAgeMs = age), at); at += 100 }
        g.tick(ok.copy(pilot = PilotInput(null), pilotAgeMs = 200), at)
        assertEquals(Authority.TRACK, g.auth)
    }

    @Test fun strongerReasonsStillComeFirst() {
        val silent = ok.copy(pilotAgeMs = 60_000)
        for ((want, reason, i) in listOf(
            Triple(Authority.LAND_FIRST, "The drone disconnected.", silent.copy(t = t.copy(connected = false))),
            Triple(Authority.CANCELING, "You pressed pause on the remote.", silent.copy(edges = PilotEdges(pause = true))),
            Triple(Authority.CANCELING, "DJI fly-zone notice.", silent.copy(flyZoneNotice = "x")),
        )) {
            val g = AutoStickGuard()
            g.tick(i, g.flyTo(Authority.TRACK, runs[1]))
            assertEquals(reason, want, g.auth)
            assertEquals(reason, g.reason)
        }
    }

    /**
     * If a remote reported only when something changes, hands off would look silent. No run could even begin: the check at the end
     * of the 5-second warning needs a report under a second old. So this rule can only end runs on a remote whose steady reports
     * stop or thin out after that.
     */
    @Test fun aRemoteThatReportsOnlyOnChangeNeverGetsPastTheWarning() {
        for (m in runs) {
            val g = AutoStickGuard().apply { turnOn() }
            assertNull(g.arm(0, ok, m)); assertNull(g.start(m, 0, ok))
            for (now in 0L..5_000L step 100) g.tick(ok.copy(pilotAgeMs = now), now)
            assertEquals(m.label, Authority.DISARMED, g.auth)
        }
    }
}
