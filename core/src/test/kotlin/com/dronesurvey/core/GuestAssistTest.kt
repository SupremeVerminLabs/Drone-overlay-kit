package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The second phone's asked-for moves from ask to end (core/GuestAssist.kt): words, one at a time, expiry, revoke, lost link. */
class GuestAssistTest {
    private val home = LatLon(38.9071, -120.8388)
    private val flying = Telemetry(connected = true, stateFresh = true, position = home, heightM = 30.0, home = home, homeSet = true,
        aircraftYawDeg = 90.0, flying = true, motorsOn = true)
    private fun req(id: String, dir: MoveDir = MoveDir.FORWARD, amount: Double = 2.0) = MoveRequest(id, dir, amount, "Test phone")
    private fun refused(a: MoveDesk.Answer) = a as MoveDesk.Answer.Refused

    // ---------------------------------------------------------------- words

    @Test fun everyStepHasItsOwnWordsAndNamesTheMove() {
        assertEquals(MoveStep.entries.size, MoveStep.entries.map { it.title }.toSet().size)
        for (s in MoveStep.entries) {
            val line = s.says("Forward 7 ft", "The reason.")
            assertTrue("$s: $line", line.startsWith("Forward 7 ft"))
            assertFalse("$s is cut", line.contains("…") || line.contains("..."))
            assertEquals("$s from the wire", s, MoveStep.of(s.wire, null))
        }
        // nothing moves before the approval, and the words say so
        for (s in MoveStep.entries.filter { it.waiting }) assertTrue(s.says("Up 3 ft").contains("Nothing moves"))
        // only DONE says it finished; an unknown end never does
        assertEquals(listOf(MoveStep.DONE), MoveStep.entries.filter { it.says("Up 3 ft").contains("says it finished") })
        assertTrue(MoveStep.UNCONFIRMED.says("Up 3 ft").contains("doesn't know"))
        assertTrue(MoveStep.REFUSED.says("Up 3 ft", "The pilot declined it.").endsWith("The pilot declined it."))
    }

    @Test fun anOlderMainPhonesWordsStillRead() {
        assertEquals(MoveStep.SHOWN, MoveStep.of(null, "received"))
        assertEquals(MoveStep.APPROVED, MoveStep.of(null, "flying"))
        assertEquals(MoveStep.REFUSED, MoveStep.of(null, "declined"))
        assertEquals("a step this app doesn't know falls back to the state", MoveStep.APPROVED, MoveStep.of("later", "flying"))
        assertNull(MoveStep.of(null, "other"))
    }

    @Test fun silenceIsNotConfirmedNeverDone() {
        // asked, no answer
        assertEquals(MoveStep.REQUESTED, MoveStep.now(MoveStep.REQUESTED, 1_000, 19_000, false))
        assertEquals(MoveStep.UNCONFIRMED, MoveStep.now(MoveStep.REQUESTED, 3_001, 17_000, false))
        // shown, its time ran out and the main phone never said so
        assertEquals(MoveStep.SHOWN, MoveStep.now(MoveStep.SHOWN, 20_500, -500, false))
        assertEquals(MoveStep.UNCONFIRMED, MoveStep.now(MoveStep.SHOWN, 23_500, -3_500, false))
        // approved or moving, then the move is gone with no word how it ended
        assertEquals(MoveStep.MOVING, MoveStep.now(MoveStep.MOVING, 9_000, -1, true))
        assertEquals(MoveStep.MOVING, MoveStep.now(MoveStep.MOVING, 1_000, -1, false))
        assertEquals(MoveStep.UNCONFIRMED, MoveStep.now(MoveStep.MOVING, 3_001, -1, false))
        assertEquals(MoveStep.UNCONFIRMED, MoveStep.now(MoveStep.APPROVED, 3_001, -1, false))
        // an end is an end
        for (s in MoveStep.entries.filter { !it.open }) assertEquals(s, MoveStep.now(s, 999_999, -999_999, false))
    }

    // ---------------------------------------------------------------- one request, once

    @Test fun oneAtATimeAndNoQueue() {
        val d = MoveDesk()
        assertEquals(MoveDesk.Answer.Shown(CoPilot.REQUEST_TTL_MS), d.offer(req("a"), 0, null, null))
        val second = refused(d.offer(req("b", MoveDir.LEFT), 1_000, null, null))
        assertEquals(MoveStep.REFUSED, second.step)
        assertEquals("the first one still waits", "a", d.waiting!!.request.id)
        d.clear()
        assertNull("the refused one doesn't come up by itself", d.waiting)
    }

    @Test fun anIdCountsOnce() {
        val d = MoveDesk()
        d.offer(req("a"), 0, null, null)
        // the same message again while it waits: still the one request, with its first clock
        assertEquals(MoveDesk.Answer.Shown(CoPilot.REQUEST_TTL_MS - 5_000), d.offer(req("a"), 5_000, null, null))
        assertEquals(0L, d.waiting!!.atMs)
        // approved (taken off the desk), then the message shows up again: never a second move
        assertEquals("a", d.clear()!!.id)
        assertEquals(MoveDesk.Answer.Repeat, d.offer(req("a"), 6_000, null, null))
        assertNull(d.waiting)
        // refused ones count too
        refused(d.offer(req("b"), 7_000, null, "The drone isn't flying."))
        assertEquals(MoveDesk.Answer.Repeat, d.offer(req("b"), 8_000, null, null))
        assertNull(d.waiting)
    }

    @Test fun anUnansweredRequestExpires() {
        val d = MoveDesk()
        d.offer(req("a"), 10_000, null, null)
        assertNull(d.expire(10_000 + CoPilot.REQUEST_TTL_MS - 1))
        assertEquals("a", d.expire(10_000 + CoPilot.REQUEST_TTL_MS)!!.id)
        assertNull("gone, so it can't be approved", d.waiting)
        assertNull("said once", d.expire(99_999))
    }

    @Test fun timeOnTheWayCounts() {
        val d = MoveDesk()
        assertEquals(MoveDesk.Answer.Shown(CoPilot.REQUEST_TTL_MS - 4_000), d.offer(req("a"), 50_000, 4_000, null))
        d.clear()
        val late = refused(d.offer(req("b"), 50_000, CoPilot.REQUEST_TTL_MS, null))
        assertEquals(MoveStep.EXPIRED, late.step)
        assertNull(d.waiting)
    }

    @Test fun revokeWhileItWaits() {
        val d = MoveDesk()
        d.offer(req("a"), 0, null, null)
        assertEquals("a", d.clear()!!.id)   // the pilot's revoke ends what waits
        assertNull(d.waiting)
        assertNull("nothing left to end twice", d.clear())
        // moves are off now: asking again is refused with the reason
        val no = refused(d.offer(req("b"), 1_000, null, GuestAssist.block(false, null, flying)))
        assertTrue(no.why, no.why.contains("hasn't turned on moves"))
    }

    @Test fun theSecondPhoneTakesBackOnlyItsOwnWaitingRequest() {
        val d = MoveDesk()
        d.offer(req("a"), 0, null, null)
        assertNull(d.clear("other"))
        assertNotNull(d.waiting)
        assertEquals("a", d.clear("a")!!.id)
    }

    @Test fun linkLostThenBackReplaysNothing() {
        val d = MoveDesk()
        d.offer(req("a"), 0, null, null)
        d.clear()   // the link dropped
        assertEquals("a late copy after the rejoin", MoveDesk.Answer.Repeat, d.offer(req("a"), 4_000, null, null))
        assertNull(d.waiting)
        // a new ask works again
        assertTrue(d.offer(req("b"), 5_000, null, null) is MoveDesk.Answer.Shown)
    }

    @Test fun sizesStayWithinTheCaps() {
        val d = MoveDesk()
        refused(d.offer(req("a", amount = CoPilot.MAX_ACROSS_M + 1), 0, null, null))
        refused(d.offer(req("b", MoveDir.UP, CoPilot.MAX_UPDOWN_M + 1), 0, null, null))
        refused(d.offer(req("c", MoveDir.TURN_LEFT, CoPilot.MAX_TURN_DEG + 1), 0, null, null))
        assertNull(d.waiting)
    }

    // ---------------------------------------------------------------- an approved move, to its end

    private fun steps(vararg at: Pair<Authority, Boolean>): List<MoveStep> = MoveFollow("a").let { f -> at.mapNotNull { (a, on) -> f.next(a, on) } }

    @Test fun arrivedIsDone() {
        assertEquals(listOf(MoveStep.MOVING, MoveStep.DONE), steps(Authority.WARN to true, Authority.ENABLING to true, Authority.NEUTRAL to true,
            Authority.TRACK to true, Authority.BRAKE to true, Authority.RELEASE to true, Authority.ARRIVED to false, Authority.DISARMED to false))
        // the look in between missed ARRIVED
        assertEquals(listOf(MoveStep.MOVING, MoveStep.DONE), steps(Authority.WARN to true, Authority.TRACK to true, Authority.DISARMED to false))
    }

    @Test fun stoppedIsNeverDone() {
        // canceled in the warning
        assertEquals(listOf(MoveStep.STOPPED), steps(Authority.WARN to true, Authority.DISARMED to false))
        // STOP or the pilot's sticks while moving: nothing is claimed until the release is known
        assertEquals(listOf(MoveStep.MOVING, MoveStep.STOPPED), steps(Authority.WARN to true, Authority.TRACK to true, Authority.CANCELING to true, Authority.LOCKED to false))
        assertEquals(listOf(MoveStep.MOVING, MoveStep.STOPPED), steps(Authority.TRACK to true, Authority.LAND_FIRST to false))
        // stopped, and the lockout already cleared before the next look
        assertEquals(listOf(MoveStep.MOVING, MoveStep.STOPPED), steps(Authority.TRACK to true, Authority.CANCELING to true, Authority.DISARMED to false))
        // the release was never confirmed
        assertEquals(listOf(MoveStep.MOVING, MoveStep.UNCONFIRMED), steps(Authority.TRACK to true, Authority.CANCELING to true, Authority.UNKNOWN to true, Authority.LOCKED to false))
    }

    // ---------------------------------------------------------------- why a control is off

    @Test fun noMoveFromAnUnknownOrBusyState() {
        assertNull(GuestAssist.block(true, null, flying))
        val off = listOf(GuestAssist.block(false, null, flying), GuestAssist.block(true, "Leg to 3", flying), GuestAssist.block(true, null, Telemetry()),
            GuestAssist.block(true, null, flying.copy(stateFresh = false)), GuestAssist.block(true, null, flying.copy(flying = false)),
            GuestAssist.block(true, null, flying.copy(goingHome = true)), GuestAssist.block(true, null, flying.copy(landing = true)),
            GuestAssist.block(true, null, flying.copy(aircraftYawDeg = null)), GuestAssist.block(true, null, flying.copy(heightM = null)),
            GuestAssist.block(true, null, flying.copy(position = null)))
        off.forEachIndexed { i, why -> assertNotNull("case $i", why) }
    }

    @Test fun aStalePictureOrStaleNumbersBlockAsking() {
        assertNull(GuestAssist.guestBlock(true, null, flying, 200, 300))
        assertTrue(GuestAssist.guestBlock(true, null, flying, 200, 5_400)!!.contains("5 s old"))
        assertNotNull(GuestAssist.guestBlock(true, null, flying, 200, null))
        // old numbers are their own reason, even with a live picture
        assertTrue(GuestAssist.guestBlock(true, null, flying, 3_001, 100)!!.contains("numbers"))
        assertTrue(GuestAssist.guestBlock(true, null, flying, null, 100)!!.contains("numbers"))
        // the pilot's choice is named before the picture
        assertTrue(GuestAssist.guestBlock(false, null, flying, 200, 9_000)!!.contains("hasn't turned on"))
    }

    @Test fun whoFliesIsNeverThisPhoneUnlessItsSticksAreLive() {
        assertTrue(GuestAssist.whoFlies(null, false, 100).startsWith("The pilot flies"))
        assertTrue(GuestAssist.whoFlies("Forward 7 ft", false, 100).contains("Forward 7 ft"))
        assertTrue(GuestAssist.whoFlies("Forward 7 ft", false, 9_000).contains("No fresh word"))
        assertTrue(GuestAssist.whoFlies(null, true, 100).startsWith("You're flying"))
    }

    @Test fun cameraReasonsAndRoles() {
        assertTrue(GuestAssist.cameraWhy(CompanionMode.VIEW, CameraHolder.MAIN)!!.contains("View only"))
        assertTrue(GuestAssist.cameraWhy(CompanionMode.FULL, CameraHolder.MAIN)!!.contains("only suggest"))
        assertTrue(GuestAssist.cameraWhy(CompanionMode.SHARED, CameraHolder.SECOND)!!.contains("Photo and video"))
        assertNull(GuestAssist.cameraWhy(CompanionMode.FULL, CameraHolder.SECOND))

        assertEquals("Watching only", GuestAssist.role(CompanionMode.VIEW, CameraHolder.MAIN, false, false, false))
        assertEquals("Can ask for camera, moves", GuestAssist.role(CompanionMode.SHARED, CameraHolder.MAIN, true, false, false))
        assertEquals("Has the camera", GuestAssist.role(CompanionMode.FULL, CameraHolder.SECOND, false, false, false))
        assertEquals("Has the camera, can ask for moves", GuestAssist.role(CompanionMode.FULL, CameraHolder.SECOND, true, false, false))
        assertEquals("Has the sticks", GuestAssist.role(CompanionMode.VIEW, CameraHolder.MAIN, false, true, true))
    }

    /** Directions are the drone's own: the same ask lands differently as the nose turns, and the camera's angle changes nothing. */
    @Test fun directionsFollowTheNoseNotTheCamera() {
        fun bearing(t: Telemetry, d: MoveDir) = Geo.bearingDeg(t.position!!, CoPilot.spec(req("a", d), t)!!.target)
        assertEquals(90.0, bearing(flying, MoveDir.FORWARD), 1.0)
        assertEquals(180.0, bearing(flying, MoveDir.RIGHT), 1.0)
        assertEquals(90.0, bearing(flying.copy(gimbalPitchDeg = -90.0, gimbalYawDeg = 200.0), MoveDir.FORWARD), 1.0)
        assertEquals(0.0, Geo.norm180(bearing(flying.copy(aircraftYawDeg = 0.0), MoveDir.FORWARD)), 1.0)
    }

    /**
     * Everything the second phone is told about the flight, 5 times a second. Other people's drones and planes (Remote ID, ADS-B)
     * and their operators must never be in it: a new field has to be added here on purpose.
     */
    @Test fun noOneElsesDetailsReachTheSecondPhone() {
        val sent = TelemetryWire.encode(flying, "1", listOf("1"), 0, auto = "Forward 7 ft", moves = true).msg.keys
        assertEquals(setOf("t", "ms", "c", "m", "mn", "la", "lo", "h", "hla", "hlo", "y", "gp", "gr", "gu", "gy", "vn", "ve", "vd", "f", "mo", "gps", "sat",
            "b", "ul", "dl", "gh", "ld", "cm", "rec", "rs", "ft", "w", "tl", "z", "zs", "zc", "au", "mv"), sent)
    }
}
