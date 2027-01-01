package com.dronesurvey.core

import com.dronesurvey.core.FirstRun.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstRunTest {
    @Test fun existingInstallsNeverSeeFirstRunAgain() {
        // a new install has nothing saved yet: first run shows
        assertFalse(FirstRun.doneOnLoad(savedSettings = false, savedFlag = null))
        // saved settings from before first run existed (no flag): already done, whatever else they hold
        assertTrue(FirstRun.doneOnLoad(savedSettings = true, savedFlag = null))
        // the flag wins once it's saved
        assertFalse(FirstRun.doneOnLoad(savedSettings = true, savedFlag = false))
        assertTrue(FirstRun.doneOnLoad(savedSettings = true, savedFlag = true))
    }

    @Test fun neverShownOverARealDroneInTheAir() {
        assertTrue(FirstRun.show(done = false, realDroneFlying = false))
        assertFalse(FirstRun.show(done = false, realDroneFlying = true))
        assertFalse(FirstRun.show(done = true, realDroneFlying = false))
    }

    @Test fun demoSkipsPairingBothWays() {
        assertEquals(Step.SAFETY, FirstRun.next(Step.MODE, demo = true))
        assertEquals(Step.TOUR, FirstRun.next(Step.SAFETY, demo = true))
        assertEquals(Step.SAFETY, FirstRun.back(Step.TOUR, demo = true))
        assertEquals(Step.PAIR, FirstRun.next(Step.SAFETY, demo = false))
        assertEquals(Step.TOUR, FirstRun.next(Step.PAIR, demo = false))
        assertEquals(Step.PAIR, FirstRun.back(Step.TOUR, demo = false))
        assertNull(FirstRun.next(Step.TOUR, demo = false))
        assertNull(FirstRun.back(Step.MODE, demo = false))
    }

    @Test fun progressReadsLikeTheFrames() {
        assertEquals("01 / 04", FirstRun.progress(Step.MODE))
        assertEquals("04 / 04", FirstRun.progress(Step.TOUR))
    }

    @Test fun resumeNeverSkipsTheSafetyReview() {
        assertEquals(Step.MODE, FirstRun.resume(null, accepted = false))
        assertEquals(Step.MODE, FirstRun.resume("nonsense", accepted = false))
        assertEquals(Step.SAFETY, FirstRun.resume("PAIR", accepted = false))
        assertEquals(Step.SAFETY, FirstRun.resume("TOUR", accepted = false))
        assertEquals(Step.PAIR, FirstRun.resume("PAIR", accepted = true))
        assertEquals(Step.SAFETY, FirstRun.resume("SAFETY", accepted = false))
    }

    @Test fun everyBoxMustBeTickedOnItsOwn() {
        val all = FirstRun.SAFETY_ITEMS.indices.toSet()
        assertTrue(FirstRun.SAFETY_ITEMS.size >= 3)
        assertFalse(FirstRun.canAccept(emptySet()))
        for (i in all) assertFalse("box $i left unticked still accepted", FirstRun.canAccept(all - i))
        assertTrue(FirstRun.canAccept(all))
        // a stray index doesn't count for a real box
        assertFalse(FirstRun.canAccept(all - 0 + 99))
        assertEquals("Review each item to continue (0 of ${all.size}).", FirstRun.acceptHint(emptySet()))
        assertEquals("Every item reviewed.", FirstRun.acceptHint(all))
    }

    @Test fun safetyItemsCoverEveryRuleWithoutSoftening() {
        val text = FirstRun.SAFETY_ITEMS.joinToString(" ").lowercase()
        for (must in listOf("400 ft", "stop", "stick", "pause", "return home", "weak or lost link", "low battery", "fly-zone", "power-line", "obstacles", "see it"))
            assertTrue("safety review doesn't mention \"$must\"", must in text)
        // STOP is never promised to stop the drone
        assertTrue("can't promise" in text)
        for (soft in listOf("guarantee", "always stops", "safe to", "never crash")) assertFalse("safety review says \"$soft\"", soft in text)
    }

    @Test fun pairingSaysWhatTheRemoteHandlingReports() {
        val waiting = FirstRun.pair(false, null, needsPermission = false, remoteBusy = false, status = "Plug the remote into the phone and turn on the drone.")
        assertEquals(FirstRun.PairLevel.WAITING, waiting.level)
        assertEquals("Plug the remote into the phone and turn on the drone.", waiting.detail)
        val allow = FirstRun.pair(false, null, needsPermission = true, remoteBusy = false, status = "")
        assertEquals(FirstRun.PairLevel.ACTION, allow.level); assertTrue(allow.offerUseRemote)
        val busy = FirstRun.pair(false, null, needsPermission = false, remoteBusy = true, status = "")
        assertTrue("DJI Fly" in busy.headline); assertFalse(busy.offerUseRemote)
        val ok = FirstRun.pair(true, "DJI Mavic Air 2", needsPermission = true, remoteBusy = true, status = "")
        assertEquals(FirstRun.PairLevel.CONNECTED, ok.level)
        assertEquals("Connected: DJI Mavic Air 2", ok.headline)
    }

    @Test fun tourCoversTheThreeRegionsOfTheFrameAndTheHolds() {
        val regions = FirstRun.TOUR.map { it.region }.toSet()
        assertEquals(FirstRun.TourRegion.entries.toSet(), regions)
        // STOP is described as a request, not a promise
        val stop = FirstRun.TOUR.single { it.region == FirstRun.TourRegion.STOP }.text
        assertTrue("asks it to halt" in stop)
        assertTrue(FirstRun.TourFixture.HOME_NEEDED_PCT + FirstRun.TourFixture.HOME_SPARE_PCT < FirstRun.TourFixture.BATTERY_PCT)
    }
}
