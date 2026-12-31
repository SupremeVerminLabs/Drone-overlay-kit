package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpottingTest {
    @Test fun onlyPeopleVehiclesAndBoatsAboveTheThreshold() {
        val whole = SpotTile(0f, 0f, 1f, 1f)
        assertEquals(SpotKind.PERSON, Spotting.inFrame(whole, 0, 0.9f, 0.1f, 0.1f, 0.3f, 0.2f)!!.kind)
        assertEquals(SpotKind.VEHICLE, Spotting.inFrame(whole, 7, 0.9f, 0.1f, 0.1f, 0.3f, 0.2f)!!.kind)
        assertNull(Spotting.inFrame(whole, 16, 0.9f, 0.1f, 0.1f, 0.3f, 0.2f))    // a dog
        assertNull(Spotting.inFrame(whole, 0, 0.2f, 0.1f, 0.1f, 0.3f, 0.2f))     // too unsure
        assertNull(Spotting.inFrame(whole, 0, 0.9f, 0.1f, 0.1f, 0.1f, 0.2f))     // no height
    }

    @Test fun wideFramesAreLookedAtInTwoOverlappingTilesMappedBack() {
        val t = Spotting.tiles(640, 360)
        assertEquals(2, t.size)
        assertTrue(t[0].right > t[1].left)          // they overlap in the middle
        assertEquals(1, Spotting.tiles(400, 400).size)
        // the right tile's left edge is its own 0
        val s = Spotting.inFrame(t[1], 0, 0.8f, 0f, 0f, 1f, 1f)!!
        assertEquals(t[1].left, s.left, 1e-6f); assertEquals(1f, s.right, 1e-6f)
    }

    @Test fun theSameThingInBothTilesIsKeptOnce() {
        val a = Sighting(SpotKind.PERSON, 0.9f, 0.45f, 0.4f, 0.55f, 0.6f)
        val b = a.copy(score = 0.7f, left = 0.46f)
        val car = a.copy(kind = SpotKind.VEHICLE)
        val m = Spotting.merge(listOf(b, a, car))
        assertEquals(2, m.size)
        assertEquals(0.9f, m.first().score)
        assertEquals("1 person, 1 vehicle", Spotting.summary(m))
        assertEquals("Nothing spotted", Spotting.summary(emptyList()))
    }

    @Test fun viewCropMovesBoxesOutFromTheMiddle() {
        val s = Spotting.inView(Sighting(SpotKind.PERSON, 1f, 0.5f, 0.5f, 0.75f, 0.75f), 2f)
        assertEquals(0.5f, s.left, 1e-6f); assertEquals(1f, s.right, 1e-6f)
    }
}
