package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Second phone sticks: the link quality meter, the handback rules in the guard, and the obstacle, fence and power line limits. */
class RemoteSticksTest {
    private val home = LatLon(38.9071, -120.8388)
    private val flyingT = Telemetry(
        connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true, aircraftYawDeg = 0.0,
        flying = true, motorsOn = true, gpsLevel = 5, batteryPct = 80, uplinkPct = 90, downlinkPct = 90,
    )
    private val fwd = StickPositions(rightY = 1.0)
    private fun inp(pct: Int? = 100, sticks: StickPositions = StickPositions.CENTRE, t: Telemetry = flyingT, real: Boolean = false, remoteReal: Boolean = false) =
        StickInput(t, pilot = PilotInput(StickPositions.CENTRE), failSafe = FailSafe.HOVER, remote = sticks, remotePct = pct, real = real, remoteReal = remoteReal)

    private val phone = Motion.Remote("Pixel")

    private fun AutoStickGuard.toTrack(i: StickInput = inp()) {
        assertNull(start(phone, 0, i))
        for (n in 0L..4_900L step 100) tick(i, n)
        tick(i, 5_000); assertEquals(Authority.ENABLING, auth)
        enableVerified(5_100)
        tick(i, 5_200); sendAcked(); tick(i, 5_300); sendAcked()
        tick(i, 5_400); assertEquals(Authority.TRACK, auth)
    }

    private fun armed(i: StickInput = inp()) = AutoStickGuard().apply { turnOn(); assertNull(arm(0, i)) }

    // ---------------- the link meter ----------------

    private fun RemoteStickLink.feed(from: Long, to: Long, every: Long = RemoteSticks.SEND_MS, lateMs: (Long) -> Long = { 0 }, s: StickPositions = fwd) {
        var seq = from
        for (n in from..to step every) received(RemoteSticks.Frame(seq++, 1_000_000 + n, s), n, 1_000_000 + n + 20 + lateMs(n))
    }

    @Test fun meter_is_unjudged_until_a_whole_window_then_full() {
        val l = RemoteStickLink()
        assertNull(l.quality(0))
        l.feed(0, 1_000)
        assertNull("not judged before 2 s", l.quality(1_000))
        l.feed(1_100, 2_500)
        assertEquals(100, l.quality(2_500))
        assertEquals(fwd, l.sticks(2_500))
    }

    @Test fun every_other_frame_lost_reads_half() {
        val l = RemoteStickLink()
        l.feed(0, 4_000, every = 200)
        assertEquals(50, l.quality(4_000))
    }

    @Test fun late_frames_count_as_lost_and_never_steer() {
        val l = RemoteStickLink()
        l.feed(0, 3_000)
        // from 3 s on, every frame takes 400 ms longer than the quickest seen: all late
        var seq = 1_000L
        for (n in 3_100L..5_000L step 100) l.received(RemoteSticks.Frame(seq++, 1_000_000 + n, StickPositions(leftX = 1.0)), n, 1_000_000 + n + 420)
        assertEquals(0, l.quality(5_000))
        assertEquals("late positions are never used", StickPositions.CENTRE, l.sticks(5_000))
    }

    @Test fun silence_reads_zero_and_centres_the_sticks() {
        val l = RemoteStickLink()
        l.feed(0, 2_500)
        assertEquals(100, l.quality(2_500))
        assertEquals("missing frames drain the window", 80, l.quality(2_900))
        assertEquals(0, l.quality(2_500 + RemoteSticks.SILENT_MS + 1))
        assertEquals(StickPositions.CENTRE, l.sticks(2_500 + RemoteSticks.SILENT_MS + 1))
    }

    @Test fun repeats_and_old_frames_are_ignored() {
        val l = RemoteStickLink()
        l.received(RemoteSticks.Frame(5, 100, fwd), 0, 120)
        l.received(RemoteSticks.Frame(4, 50, StickPositions(leftX = -1.0)), 10, 130)
        assertEquals(fwd, l.sticks(10))
    }

    @Test fun three_lost_in_two_seconds_is_still_enough_four_is_not() {
        fun withLost(k: Int): Int? {
            val l = RemoteStickLink()
            var seq = 0L
            for (n in 0L..4_000L step 100) {
                val lost = n > 2_000 && (n / 100) % 20 < k
                if (!lost) l.received(RemoteSticks.Frame(seq, n, fwd), n, n + 10)
                seq++
            }
            return l.quality(4_000)
        }
        assertEquals(85, withLost(3))
        assertEquals(80, withLost(4))
    }

    @Test fun frames_parse_and_clamp() {
        val m = RemoteSticks.frameMsg(7, 123, StickPositions(0.5, -0.25, 1.0, 0.0)).msg
        assertEquals(RemoteSticks.Frame(7, 123, StickPositions(0.5, -0.25, 1.0, 0.0)), RemoteSticks.frame(m))
        assertEquals(1.0, RemoteSticks.frame(m + ("lx" to 9.0))!!.sticks.leftX, 0.0)
        assertNull(RemoteSticks.frame(m - "ms"))
        assertNull(RemoteSticks.frame(m - "ry"))
    }

    // ---------------- the guard ----------------

    @Test fun flies_the_second_phone_sticks_within_the_slow_limits() {
        val g = armed()
        g.toTrack()
        val o = g.tick(inp(sticks = fwd), 5_500)
        assertEquals(StickCommand.MAX_HORIZONTAL_MS, o.send!!.forwardMs, 1e-9)
        assertTrue(o.virtualSticks)
    }

    @Test fun cannot_start_without_a_judged_good_link() {
        val g = armed()
        assertEquals("Waiting for the second phone's sticks link.", g.startBlock(phone, inp(pct = null)))
        assertEquals("Second phone link 84 % (needs 85 %).", g.startBlock(phone, inp(pct = 84)))
        assertNull(g.startBlock(phone, inp(pct = 85)))
    }

    @Test fun link_below_85_hands_back_at_once_without_counting_as_a_fault() {
        val g = armed()
        g.toTrack()
        val o = g.tick(inp(pct = 84, sticks = fwd), 5_500)
        assertEquals(Authority.CANCELING, g.auth)
        assertNull("nothing more is sent", o.send)
        assertTrue(g.reason!!.contains("84 %"))
        assertEquals(0, g.locksSinceLanding)
    }

    @Test fun link_drop_during_the_warning_cancels_before_anything_is_sent() {
        val g = armed()
        assertNull(g.start(phone, 0, inp()))
        g.tick(inp(), 1_000)
        g.tick(inp(pct = 0), 1_100)
        assertEquals(Authority.DISARMED, g.auth)
    }

    @Test fun the_remotes_sticks_still_win() {
        val g = armed()
        g.toTrack()
        g.tick(inp(sticks = fwd).copy(edges = PilotEdges(stickMoved = true)), 5_500)
        assertEquals(Authority.CANCELING, g.auth)
    }

    @Test fun stop_hands_back() {
        val g = armed()
        g.toTrack()
        g.stop(5_500)
        assertEquals(Authority.CANCELING, g.auth)
        assertNull(g.tick(inp(sticks = fwd), 5_600).send)
    }

    @Test fun app_leaving_the_screen_hands_back() {
        val g = armed()
        g.toTrack()
        g.tick(inp(sticks = fwd).copy(appInFront = false), 5_500)
        assertEquals(Authority.CANCELING, g.auth)
    }

    @Test fun centred_for_a_minute_brakes_and_releases() {
        val g = armed()
        g.toTrack()
        g.tick(inp(sticks = fwd), 5_500)
        g.tick(inp(), 5_600 + RemoteSticks.IDLE_MS)
        assertEquals(Authority.BRAKE, g.auth)
    }

    @Test fun real_drone_needs_the_pilots_setting_and_nothing_else_flies_real() {
        val real = inp(real = true)
        assertEquals("Real-flight automation is off in this build. It works in demo mode, and in DJI's simulator.",
            AutoStickGuard().apply { turnOn() }.arm(0, real))
        val on = inp(real = true, remoteReal = true)
        val g = armed(on)
        assertNull(g.startBlock(phone, on))
        assertNotNull("on-screen sticks stay demo and simulator only", g.startBlock(Motion.Hand, on))
        assertNotNull("axis checks too", g.startBlock(Motion.AxisCheck(TestMoves.all.first()), on))
        g.toTrack(on)
        assertEquals(StickCommand.MAX_HORIZONTAL_MS, g.tick(on.copy(remote = fwd), 5_500).send!!.forwardMs, 1e-9)
    }

    @Test fun the_height_floor_still_holds() {
        val g = armed()
        g.toTrack()
        val low = inp(sticks = StickPositions(leftY = -1.0), t = flyingT.copy(heightM = 4.0))
        assertEquals(0.0, g.tick(low, 5_500).send!!.upMs, 0.0)
    }

    // ---------------- the limits ----------------

    @Test fun obstacle_close_ahead_stops_forward_but_not_back() {
        val scan = ObstacleScan(List(360) { if (it == 0) 3.0 else null }, 1.0, ObstacleSource.DEMO, 1_000)
        val t = flyingT.copy(obstacles = scan)
        val (c, why) = RemoteSticks.limit(StickCommand(forwardMs = 3.0), t, 1_500)
        assertEquals(0.0, c.forwardMs, 1e-6); assertNotNull(why)
        assertEquals(-3.0, RemoteSticks.limit(StickCommand(forwardMs = -3.0), t, 1_500).first.forwardMs, 1e-6)
        assertEquals("an old reading is no reading", 3.0, RemoteSticks.limit(StickCommand(forwardMs = 3.0), t, 1_000 + Obstacles.STALE_MS + 1).first.forwardMs, 1e-6)
    }

    @Test fun obstacle_near_slows() {
        val scan = ObstacleScan(List(360) { if (it == 0) 8.0 else null }, 1.0, ObstacleSource.DEMO, 1_000)
        val c = RemoteSticks.limit(StickCommand(forwardMs = 3.0), flyingT.copy(obstacles = scan), 1_000).first
        assertEquals(RemoteSticks.SLOW_MS, c.forwardMs, 1e-6)
    }

    @Test fun the_home_fence_lets_the_drone_come_back_only() {
        val far = Geo.destination(home, 0.0, RemoteSticks.FENCE_M + 5)
        val t = flyingT.copy(position = far, aircraftYawDeg = 0.0)
        assertEquals("outward cut", 0.0, RemoteSticks.limit(StickCommand(forwardMs = 3.0), t, null).first.forwardMs, 1e-6)
        assertEquals("homeward kept", -3.0, RemoteSticks.limit(StickCommand(forwardMs = -3.0), t, null).first.forwardMs, 1e-6)
        // sideways along the fence is kept
        assertEquals(3.0, RemoteSticks.limit(StickCommand(rightMs = 3.0), t, null).first.rightMs, 1e-3)
    }

    @Test fun a_mapped_power_line_keeps_the_drone_away() {
        val east = Geo.destination(home, 90.0, 20.0)
        val line = MissionPowerLine("l1", "Test 12 kV", listOf(Geo.destination(east, 0.0, 200.0), Geo.destination(east, 180.0, 200.0)),
            null, null, null, null, emptyList(), bubbleHalfWidthM = 15.0)
        // nose north: right is east, toward the line
        val toward = RemoteSticks.limit(StickCommand(rightMs = 3.0), flyingT, null, listOf(line))
        assertEquals(0.0, toward.first.rightMs, 1e-6); assertNotNull(toward.second)
        assertEquals(-3.0, RemoteSticks.limit(StickCommand(rightMs = -3.0), flyingT, null, listOf(line)).first.rightMs, 1e-6)
        assertTrue("along the line is kept", abs(RemoteSticks.limit(StickCommand(forwardMs = 3.0), flyingT, null, listOf(line)).first.forwardMs - 3.0) < 1e-3)
    }

    @Test fun no_heading_no_horizontal_motion() {
        val c = RemoteSticks.limit(StickCommand(forwardMs = 3.0, yawDegS = 10.0), flyingT.copy(aircraftYawDeg = null), null).first
        assertEquals(0.0, c.forwardMs, 0.0); assertEquals(10.0, c.yawDegS, 0.0)
    }

    @Test fun body_frame_survives_the_round_trip_at_any_heading() {
        for (yaw in listOf(0.0, 37.0, 90.0, 181.0, 300.0)) {
            val c = RemoteSticks.limit(StickCommand(forwardMs = 1.2, rightMs = -0.7), flyingT.copy(aircraftYawDeg = yaw), null).first
            assertEquals(1.2, c.forwardMs, 1e-9); assertEquals(-0.7, c.rightMs, 1e-9)
        }
    }
}
