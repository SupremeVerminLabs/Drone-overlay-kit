package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the app may take from a quiet remote. The Mavic Air 2's remote reports its sticks only when one moves (Vermin, Jan 2 2027:
 * 90 s with hands off, link 100 %), so quiet sticks never stop a run while the drone's state keeps arriving through that remote.
 * A run does stop when that state goes late, and when nothing is known about the sticks on this link. Fake time.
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

    @Test fun handsOffForMinutesNeverStopsARunAndATouchStillDoes() {
        for (m in runs) {
            val g = AutoStickGuard()
            var at = g.flyTo(Authority.TRACK, m)
            g.tick(ok.copy(pilotAgeMs = 180_000), at); at += 100
            assertEquals(m.label, Authority.TRACK, g.auth)
            val o = g.tick(ok.copy(pilotAgeMs = 0, edges = PilotEdges(stickMoved = true)), at)
            assertEquals(m.label, Authority.CANCELING, g.auth)
            assertTrue("${m.label}: virtual sticks off, nothing more sent", !o.virtualSticks && o.send == null)
        }
    }

    /** The cable or the remote goes: the drone's state comes through them, so it goes late within a second and every run ends. */
    @Test fun everyRunStopsWhenTheWholeRemoteGoesQuiet() {
        for (m in runs) {
            val g = AutoStickGuard()
            val o = g.tick(ok.copy(pilotAgeMs = 60_000, stateAgeMs = AutoStickGuard.STALE_MS + 1), g.flyTo(Authority.TRACK, m))
            assertTrue("${m.label}: ${g.auth}", g.auth != Authority.TRACK && !o.virtualSticks && o.send == null)
        }
    }

    @Test fun everyRunStopsWhenTheSticksAreNoLongerKnown() {
        for (m in runs) for (lost in listOf(ok.copy(pilotAgeMs = null), ok.copy(sticksSeen = false))) {
            val g = AutoStickGuard()
            val o = g.tick(lost, g.flyTo(Authority.TRACK, m))
            assertEquals(m.label, Authority.CANCELING, g.auth)
            assertEquals("The app lost the remote's sticks, so it can't see you take over.", g.reason)
            assertTrue("${m.label}: virtual sticks off, nothing more sent", !o.virtualSticks && o.send == null)
        }
    }

    /** The same lock as a touched stick: released, locked, cleared by hand, and only the second one in a flight means land first. */
    @Test fun itLocksOnceLikeATouchedStick() {
        val silent = ok.copy(pilotAgeMs = null)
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
        g.tick(ok.copy(pilotAgeMs = null), at)
        assertEquals(Authority.RELEASE, g.auth)
        assertEquals(0, g.locksSinceLanding)
    }

    @Test fun oneLateOrOddReportDoesNotStopARun() {
        val g = AutoStickGuard()
        var at = g.flyTo(Authority.TRACK, runs[1])
        // one report missed every second, one over the start check's limit, one that arrives without stick positions
        for (age in listOf(100L, 1_100L, 100L, 5_000L, 0L)) { g.tick(ok.copy(pilotAgeMs = age), at); at += 100 }
        g.tick(ok.copy(pilot = PilotInput(null), pilotAgeMs = 200), at)
        assertEquals(Authority.TRACK, g.auth)
    }

    @Test fun strongerReasonsStillComeFirst() {
        val silent = ok.copy(pilotAgeMs = null)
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

    /** What blocked every hands-off start on the real Air 2: the warning must run out into the flight with no stick report at all. */
    @Test fun aRemoteThatReportsOnlyOnChangeGetsThroughTheWarning() {
        for (m in runs) {
            val g = AutoStickGuard().apply { turnOn() }
            val quiet = ok.copy(pilotAgeMs = 90_000)
            assertNull(m.label, g.arm(0, quiet, m)); assertNull(m.label, g.start(m, 0, quiet))
            for (now in 0L..5_100L step 100) g.tick(quiet, now)
            assertEquals(m.label, Authority.ENABLING, g.auth)
        }
    }

    @Test fun aStickMustHaveBeenSeenOnceOnThisLink() {
        val g = AutoStickGuard().apply { turnOn() }
        for (never in listOf(ok.copy(sticksSeen = false), ok.copy(pilotAgeMs = null), ok.copy(pilot = PilotInput(null))))
            assertEquals(AutoStickGuard.MOVE_A_STICK, g.arm(0, never))
        // a stick left over when the reports went quiet still counts as held over
        assertNotNull(g.arm(0, ok.copy(pilot = PilotInput(StickPositions(rightY = 0.5)), pilotAgeMs = 90_000)))
        assertNull(g.arm(0, ok))
    }
}
