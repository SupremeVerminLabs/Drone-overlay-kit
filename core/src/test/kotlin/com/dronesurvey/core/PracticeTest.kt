package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Practice without a drone (Practice.kt): simulated only, and teaching the app's own rules. */
class PracticeTest {
    /** Steps the run by 16 ms frames for [ms]. */
    private fun PracticeRun.run(fromMs: Long, ms: Long): Long {
        var t = fromMs
        while (t < fromMs + ms) { t += 16; tick(t) }
        return t
    }

    private fun toEdge(r: PracticeRun, now: Long = 0L): Long {
        var t = now
        var guard = 0
        while (r.edge().phase == EdgePhase.FLYING && guard++ < 5_000) { t += 16; r.tick(t) }
        return t
    }

    @Test fun offeredOnlyWithNoRealAircraftAndNotAsSecondPhone() {
        assertTrue(Practice.available(realAircraftLinked = false, secondPhoneActive = false))
        assertFalse(Practice.available(realAircraftLinked = true, secondPhoneActive = false))
        assertFalse(Practice.available(realAircraftLinked = false, secondPhoneActive = true))
        assertFalse(Practice.available(realAircraftLinked = true, secondPhoneActive = true))
    }

    @Test fun siteHasTwoCellsWithoutHeightsOnTheFlightRow() {
        assertEquals(2, PracticeSite.MISSING.size)
        assertNull(PracticeSite.groundM(4, PracticeSite.ROW))
        assertNotNull(PracticeSite.groundM(3, PracticeSite.ROW))
        assertNull(PracticeSite.groundM(-1, 0))
        assertNull(PracticeSite.groundM(PracticeSite.COLS, 0))
    }

    @Test fun heightCardSwitchesToAboveTakeoffPastTheSavedHeights() {
        val r = PracticeRun(0)
        val before = r.edge()
        assertEquals(EdgePhase.FLYING, before.phase)
        assertEquals("ABOVE GROUND", before.heightTitle)
        assertTrue(before.aboveGround!!.terrainKnown)
        toEdge(r)
        val at = r.edge()
        assertEquals(EdgePhase.AT_EDGE, at.phase)
        assertEquals(4, at.cell)
        assertEquals("ABOVE TAKE-OFF", at.heightTitle)
        assertFalse(at.aboveGround!!.terrainKnown)
        // the app's own sum with no ground below: height over the take-off spot only
        assertEquals(Practice.HEIGHT_M, at.aboveGround!!.meters, 1e-9)
    }

    @Test fun edgeTakesAboutTenSecondsOfPracticeTime() {
        val r = PracticeRun(0)
        val t = toEdge(r)
        assertTrue("took $t ms", t in 9_000L..11_000L)
    }

    @Test fun practiceTimePausesInsteadOfJumpingAfterTheAppWasAway() {
        val r = PracticeRun(0)
        r.tick(16)
        val east = r.edge().eastM
        r.tick(60_000) // a minute away counts as one capped step
        assertEquals(east + Practice.EDGE_SPEED_MS * Practice.MAX_STEP_MS / 1000.0, r.edge().eastM, 1e-9)
        assertEquals(EdgePhase.FLYING, r.edge().phase)
    }

    @Test fun limitsAndAnswerOnlyAtTheEdge() {
        val r = PracticeRun(0)
        r.showLimits()
        assertEquals(EdgePhase.FLYING, r.edgePhase)
        r.answerEdge(Practice.EDGE_ANSWER)
        assertEquals(PracticeScene.MAP_EDGE, r.scene)
        toEdge(r)
        r.answerEdge(Practice.EDGE_ANSWER) // not before the limits are shown
        assertEquals(PracticeScene.MAP_EDGE, r.scene)
        r.showLimits()
        assertEquals(EdgePhase.LIMITS, r.edgePhase)
    }

    @Test fun wrongAnswerExplainsAndWaitsThenRightOneMovesOn() {
        val r = PracticeRun(0)
        toEdge(r); r.showLimits()
        r.answerEdge(0)
        assertEquals(PracticeScene.MAP_EDGE, r.scene)
        assertNotNull(r.note)
        assertEquals(false, r.result.terrainFirstTry)
        r.answerEdge(Practice.EDGE_ANSWER)
        assertEquals(PracticeScene.RETURN, r.scene)
        assertTrue(r.result.terrainReviewed)
        assertEquals(false, r.result.terrainFirstTry)
    }

    private fun atReturn(): Pair<PracticeRun, Long> {
        val r = PracticeRun(0)
        val t = toEdge(r); r.showLimits(); r.answerEdge(Practice.EDGE_ANSWER)
        assertEquals(PracticeScene.RETURN, r.scene)
        return r to t
    }

    @Test fun returnUsesTheAppsOwnBatteryWarnings() {
        val (r, t0) = atReturn()
        val start = r.returnView()
        assertEquals(Practice.RETURN_START_PCT, start.batteryPct)
        assertNull(start.warning)
        assertNotNull(start.gauge)
        assertFalse(start.gauge!!.fromDji)
        // drain to the app's "time to head back" level
        var t = t0
        while (r.batteryPct() > FlightSafety.LOW_BATTERY) t = r.run(t, 100)
        val low = r.returnView()
        assertEquals(Severity.CAUTION, low.warning!!.severity)
        assertEquals(FlightSafety.warnings(low.telemetry).first { it.key == "battery" }, low.warning)
        while (r.batteryPct() > FlightSafety.CRITICAL_BATTERY) t = r.run(t, 100)
        assertEquals(Severity.DANGER, r.returnView().warning!!.severity)
        // stops falling at the floor
        t = r.run(t, 60_000)
        assertEquals(Practice.RETURN_FLOOR_PCT, r.batteryPct())
    }

    @Test fun returnTimingFollowsTheWarningAtTheMomentOfTheHold() {
        val (early, _) = atReturn()
        early.returnHeld(1000)
        assertEquals(ReturnTiming.BEFORE_WARNING, early.result.returnTiming)
        assertEquals(Practice.RETURN_START_PCT, early.result.returnBatteryPct)
        assertEquals(1000L, early.result.holdMs)
        assertEquals(ReturnPhase.ACKNOWLEDGED, early.returnPhase)

        val (late, t0) = atReturn()
        var t = t0
        while (late.batteryPct() > FlightSafety.CRITICAL_BATTERY) t = late.run(t, 100)
        late.returnHeld(1000)
        assertEquals(ReturnTiming.LAND_NOW, late.result.returnTiming)
        assertFalse(late.result.returnTiming!!.good)
        // the battery freezes at the hold
        val held = late.batteryPct()
        late.run(t, 10_000)
        assertEquals(held, late.batteryPct())
    }

    @Test fun returnHoldCountsOnceAndOnlyInItsExercise() {
        val r = PracticeRun(0)
        r.returnHeld(1000)
        assertNull(r.result.returnBatteryPct)
        val (ret, _) = atReturn()
        ret.returnHeld(1000)
        val first = ret.result
        ret.returnHeld(1000)
        assertEquals(first, ret.result)
    }

    @Test fun stopIsOneTapInTheInterruptExercise() {
        val (r, t0) = atReturn()
        r.returnHeld(1000); r.toInterrupt()
        assertEquals(PracticeScene.INTERRUPT, r.scene)
        val t = r.run(t0, 2_000)
        assertTrue(r.moveProgress() in 0.1f..0.2f)
        r.stop()
        assertEquals(PracticeScene.REVIEW, r.scene)
        assertEquals(1, r.result.stopTaps)
        assertTrue(r.result.stopReactionMs!! in 1_900L..2_100L)
        assertEquals(3, r.result.done)
        r.stop() // nothing more in the review
        assertEquals(1, r.result.stopTaps)
        r.run(t, 20_000)
        assertEquals(PracticeScene.REVIEW, r.scene)
    }

    @Test fun aMoveThatRunsToTheEndIsMissedAndStartsAgain() {
        val (r, t0) = atReturn()
        r.returnHeld(1000); r.toInterrupt()
        r.run(t0, Practice.MOVE_MS + 500)
        assertEquals(1, r.result.missedMoves)
        assertEquals(PracticeScene.INTERRUPT, r.scene)
        assertTrue(r.moveProgress() < 0.1f)
        r.stop()
        val row = Practice.review(r.result)[2]
        assertFalse(row.good)
        assertTrue(row.value, row.value.contains("1 missed"))
    }

    @Test fun stopAnywhereElseEndsThePracticeAtOnce() {
        val r = PracticeRun(0)
        r.tick(16)
        r.stop()
        assertEquals(PracticeScene.STOPPED, r.scene)
        assertEquals(PracticeScene.MAP_EDGE, r.stoppedFrom)
        val (ret, _) = atReturn()
        ret.stop()
        assertEquals(PracticeScene.STOPPED, ret.scene)
        assertNull(ret.result.returnBatteryPct)
        ret.restart()
        assertEquals(PracticeScene.MAP_EDGE, ret.scene)
        assertEquals(PracticeResult(), ret.result)
        assertEquals(EdgePhase.FLYING, ret.edgePhase)
    }

    @Test fun reviewRowsSayWhatHappened() {
        val none = Practice.review(PracticeResult())
        assertEquals(4, none.size)
        assertEquals("Not done", none[0].value)
        assertEquals("Not done", none[1].value)
        assertEquals("Not done", none[2].value)
        val all = Practice.review(PracticeResult(true, true, 33, ReturnTiming.BEFORE_WARNING, 1000, 1500, 1, 0))
        assertEquals("Right first time", all[0].value)
        assertEquals("33% · before any battery warning · held 1.0 s", all[1].value)
        assertEquals("1 tap · 1.5 s", all[2].value)
        assertTrue(all.all { it.good })
    }

    @Test fun rememberLinesUseTheAppsNumbers() {
        val text = Practice.REMEMBER.joinToString(" ")
        assertTrue(text.contains("${FlightSafety.LOW_BATTERY}%"))
        assertTrue(text.contains("${FlightSafety.CRITICAL_BATTERY}%"))
        assertTrue(text.contains("1.0 s hold"))
    }

    @Test fun lastPracticeRoundTripsAndRejectsJunk() {
        assertEquals(1_767_225_600_000L to 3, Practice.decodeLast(Practice.encodeLast(1_767_225_600_000L, 3)))
        assertEquals(3, Practice.decodeLast(Practice.encodeLast(5, 9))!!.second)
        assertNull(Practice.decodeLast(null))
        assertNull(Practice.decodeLast(""))
        assertNull(Practice.decodeLast("abc:1"))
        assertNull(Practice.decodeLast("5:7"))
        assertNull(Practice.decodeLast("5:1:2"))
        assertNull(Practice.decodeLast("-5:1"))
    }
}
