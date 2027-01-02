package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The battery swap walkthrough, resume preview and coverage review (display helpers, no drone involved). */
class MissionResumeSwapTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)

    private fun wp(i: Int, p: LatLon, alt: Double) =
        linkedMapOf<String, Any?>("index" to i, "lat" to p.lat, "lon" to p.lon, "altM" to alt, "speedMps" to 2.0,
            "gimbalPitchDeg" to -90.0, "actions" to listOf(mapOf("type" to "photo")))

    private fun line(n: Int, safe: Boolean = false): Mission = MissionFormat.parse(MissionJson.write(linkedMapOf<String, Any?>(
        "format" to "dronesurvey-mission", "version" to 1, "name" to "Test", "drone" to "MAVIC_AIR_2",
        "takeoff" to mapOf("lat" to home.lat, "lon" to home.lon, "groundM" to 800.0),
        "settings" to mapOf("speedMps" to 2.0, "safeStartM" to if (safe) 40.0 else null),
        "route" to (0 until n).map { i -> wp(i, at(0.0, if (safe && i == 0) 0.0 else 10.0 * i), 40.0) })))

    private fun progress(total: Int, done: Set<Int>, key: String = "k") = MissionProgress(key, "Test", total, done.associateWith { 1000L + it })

    private val landed = Telemetry(connected = true, stateFresh = true, batteryPct = 31, batterySerial = "ABC1234", gpsLevel = 4, satellites = 18,
        homeSet = true, home = home)

    @Test fun airStateNeverCallsALostLinkLanded() {
        assertEquals(AirState.UNKNOWN, SwapWalk.air(null))
        assertEquals(AirState.UNKNOWN, SwapWalk.air(landed.copy(connected = false)))
        assertEquals(AirState.UNKNOWN, SwapWalk.air(landed.copy(stateFresh = false)))
        assertEquals(AirState.LANDED, SwapWalk.air(landed))
        assertEquals(AirState.FLYING, SwapWalk.air(landed.copy(flying = true, motorsOn = true)))
        assertEquals(AirState.COMING_DOWN, SwapWalk.air(landed.copy(flying = true, goingHome = true)))
        assertEquals(AirState.COMING_DOWN, SwapWalk.air(landed.copy(flying = true, landing = true)))
        assertEquals(AirState.MOTORS_ON, SwapWalk.air(landed.copy(motorsOn = true)))
        // the coarse form from what the flight screen already passes
        assertEquals(AirState.UNKNOWN, SwapWalk.air(connected = false, grounded = true))
        assertEquals(AirState.LANDED, SwapWalk.air(connected = true, grounded = true))
        assertEquals(AirState.NOT_LANDED, SwapWalk.air(connected = true, grounded = false))
    }

    @Test fun packIsRememberedOnlyWhileLanded() {
        assertEquals(PackSeen("ABC1234", 31), SwapWalk.packSeen(landed))
        assertNull(SwapWalk.packSeen(landed.copy(flying = true)))
        assertNull(SwapWalk.packSeen(landed.copy(connected = false)))
        assertNull(SwapWalk.packSeen(landed.copy(batteryPct = null, batterySerial = null)))
    }

    @Test fun keptPackSurvivesTheSwapAndClearsInFlight() {
        var kept: PackSeen? = null
        kept = SwapWalk.keepPack(kept, landed.copy(flying = true)); assertNull(kept)
        kept = SwapWalk.keepPack(kept, landed); assertEquals(PackSeen("ABC1234", 31), kept)
        // powered off for the swap, then the new pack connects: the landed pack is kept
        kept = SwapWalk.keepPack(kept, landed.copy(connected = false)); assertEquals(PackSeen("ABC1234", 31), kept)
        kept = SwapWalk.keepPack(kept, landed.copy(batterySerial = "XYZ9999", batteryPct = 97)); assertEquals(PackSeen("ABC1234", 31), kept)
        // the next takeoff clears it
        kept = SwapWalk.keepPack(kept, landed.copy(motorsOn = true)); assertNull(kept)
    }

    @Test fun packChangeBySerialOrAClearRise() {
        val seen = PackSeen("ABC1234", 31)
        assertEquals(true, SwapWalk.packChanged(seen, landed.copy(batterySerial = "XYZ9999", batteryPct = 97)))
        assertEquals(false, SwapWalk.packChanged(seen, landed))
        // no serials: only a clear rise counts, anything else can't be told
        val noSerial = PackSeen(null, 31)
        assertEquals(true, SwapWalk.packChanged(noSerial, landed.copy(batterySerial = null, batteryPct = 97)))
        assertNull(SwapWalk.packChanged(noSerial, landed.copy(batterySerial = null, batteryPct = 35)))
        assertNull(SwapWalk.packChanged(seen, landed.copy(connected = false)))
        assertNull(SwapWalk.packChanged(null, landed))
    }

    @Test fun suggestedPageFollowsTheDrone() {
        val seen = PackSeen("ABC1234", 31)
        assertEquals(SwapStep.RETURN, SwapWalk.suggest(AirState.FLYING, null, null))
        assertEquals(SwapStep.LAND, SwapWalk.suggest(AirState.COMING_DOWN, null, null))
        assertEquals(SwapStep.LAND, SwapWalk.suggest(AirState.MOTORS_ON, null, null))
        // a lost link with no landing seen: the landing page, which says a lost link isn't a landing
        assertEquals(SwapStep.LAND, SwapWalk.suggest(AirState.UNKNOWN, null, null))
        assertEquals(SwapStep.SWAP, SwapWalk.suggest(AirState.UNKNOWN, seen, null))
        assertEquals(SwapStep.SWAP, SwapWalk.suggest(AirState.LANDED, seen, landed))
        assertEquals(SwapStep.CHECK, SwapWalk.suggest(AirState.LANDED, seen, landed.copy(batterySerial = "XYZ9999", batteryPct = 97)))
        assertEquals("03 / 05", SwapStep.SWAP.counter)
    }

    @Test fun batteryRowIsHonestAboutWhichPack() {
        val seen = PackSeen("ABC1234", 31)
        assertEquals(SwapTone.UNKNOWN, SwapWalk.packRow(seen, null).tone)
        assertEquals(SwapTone.UNKNOWN, SwapWalk.packRow(seen, landed.copy(connected = false)).tone)
        SwapWalk.packRow(seen, landed.copy(batterySerial = "XYZ9999", batteryPct = 97)).let { assertEquals(SwapTone.OK, it.tone); assertEquals("97% · pack ending 9999", it.value) }
        // a low pack (the app's own battery line): low wins, amber
        SwapWalk.packRow(seen, landed.copy(batteryPct = FlightSafety.LOW_BATTERY)).let { assertEquals(SwapTone.LOOK, it.tone); assertEquals("${FlightSafety.LOW_BATTERY}% · low", it.value) }
        assertEquals(SwapTone.LOOK, SwapWalk.packRow(seen, landed.copy(batteryPct = 90, batteryLow = true)).tone)
        SwapWalk.packRow(seen, landed.copy(batteryPct = 80)).let { assertEquals(SwapTone.LOOK, it.tone); assertTrue(it.value.contains("same pack")) }
        // no serials: never shown as a verified new pack
        SwapWalk.packRow(PackSeen(null, 31), landed.copy(batterySerial = null, batteryPct = 97)).let { assertEquals(SwapTone.INFO, it.tone); assertTrue(it.value.contains("not verified")) }
        SwapWalk.packRow(PackSeen(null, 31), landed.copy(batterySerial = null, batteryPct = 36)).let { assertEquals(SwapTone.LOOK, it.tone) }
    }

    @Test fun checkRowsReportUnknownsAsUnknown() {
        val p = progress(10, (0..5).toSet())
        val rows = SwapWalk.checkRows(null, null, null, null, TakeoffState(), "k", p).associateBy { it.key }
        assertEquals(listOf("battery", "link", "gps", "home", "takeoff", "mission", "checkpoint"), SwapWalk.checkRows(null, null, null, null, TakeoffState(), "k", p).map { it.key })
        for (k in listOf("battery", "link", "gps", "home", "takeoff")) assertEquals(k, SwapTone.UNKNOWN, rows.getValue(k).tone)
        assertEquals(SwapTone.OK, rows.getValue("mission").tone)
        assertEquals("Spot 6 counted last · 6 of 10 counted", rows.getValue("checkpoint").value)
        // with live telemetry and a matching takeoff
        val shift = TakeoffShift(TakeoffRef.HOME, home, 0.0, 0.0)
        val live = SwapWalk.checkRows(PackSeen("ABC1234", 31), landed.copy(batterySerial = "XYZ9999", batteryPct = 97), null, shift, TakeoffState(), "k", p).associateBy { it.key }
        for (k in listOf("battery", "link", "gps", "home", "takeoff", "mission")) assertEquals(k, SwapTone.OK, live.getValue(k).tone)
        assertEquals("Level 4 of 5 · 18 satellites", live.getValue("gps").value)
        // weak GPS, no home yet, moved takeoff, progress from another file
        val moved = TakeoffShift(TakeoffRef.HOME, home, 500.0, null)
        val bad = SwapWalk.checkRows(null, landed.copy(gpsLevel = 1, homeSet = false), null, moved, TakeoffState(), "other", p).associateBy { it.key }
        for (k in listOf("gps", "home", "takeoff", "mission")) assertEquals(k, SwapTone.LOOK, bad.getValue(k).tone)
        assertEquals(SwapTone.UNKNOWN, SwapWalk.checkRows(null, null, null, null, TakeoffState(), "k", null).first { it.key == "checkpoint" }.tone)
    }

    @Test fun lastCountedIsTheLatestSaved() {
        assertNull(SwapWalk.lastCounted(null))
        val p = MissionProgress("k", "Test", 10, mapOf(0 to 100L, 1 to 200L, 7 to 150L))
        assertEquals(1, SwapWalk.lastCounted(p))
        assertTrue(SwapWalk.returnLines(null).first().startsWith("Nothing is counted"))
        assertTrue(SwapWalk.returnLines(p).first().contains("Spot 2 counted last"))
    }

    @Test fun previewRepeatsCountedSpotsForOverlap() {
        val m = line(200)
        val p = progress(200, (0 until 84).toSet())
        val plain = SwapWalk.preview(m, p, 0)
        assertEquals(84, plain.from); assertEquals(84, plain.resume); assertNull(plain.repeat)
        assertEquals("Restart at spot 85", plain.headline)
        assertEquals(MissionResume.plan(m, 84, p).target, plain.from)
        val r = SwapWalk.preview(m, p, 3)
        assertEquals(81, r.from); assertEquals(81..83, r.repeat)
        assertEquals("Restart at spot 82", r.headline)
        assertEquals(listOf("Re-fly spots 82–84 for overlap.", "New spots begin at 85.", "Repeated spots don't add to the count.",
            "Takeoff stays its own step, and every leg keeps its review and hold."), r.lines)
        assertEquals(listOf(80 to SpotMark.DONE, 81 to SpotMark.REPEAT, 82 to SpotMark.REPEAT, 83 to SpotMark.REPEAT, 84 to SpotMark.NEXT,
            85 to SpotMark.LATER, 86 to SpotMark.LATER), r.strip)
        // overlap is capped, and never reaches before spot 1
        assertEquals(84 - SwapWalk.MAX_OVERLAP, SwapWalk.preview(m, p, 9).from)
        assertEquals(0, SwapWalk.preview(m, progress(200, setOf(0)), 3).from)
    }

    @Test fun previewKeepsGapsOpenAndNamesTheSafeStart() {
        val m = line(20, safe = true)
        val p = progress(20, (0..9).toSet() - setOf(4, 5))
        val r = SwapWalk.preview(m, p, 1)
        assertEquals(9, r.from)
        assertTrue(r.lines.contains("Spots 5–6 stay incomplete."))
        assertTrue(r.lines.contains("The safe start climb (spot 1) comes first."))
        // nothing counted: start at spot 1; everything counted: nothing to resume
        val fresh = SwapWalk.preview(m, null, 3)
        assertEquals("Start at spot 1", fresh.headline); assertEquals(0, fresh.from); assertFalse(fresh.finished)
        val all = SwapWalk.preview(m, progress(20, (0 until 20).toSet()), 0)
        assertTrue(all.finished); assertEquals("All 20 spots counted", all.headline)
    }

    @Test fun coverageSplitsCountedGapsAndLeft() {
        val c = SwapWalk.coverage(12, progress(12, (0..7).toSet() - setOf(3, 5, 6)))
        assertEquals(listOf(0..2 to CoverMark.COUNTED, 3..3 to CoverMark.GAP, 4..4 to CoverMark.COUNTED, 5..6 to CoverMark.GAP,
            7..7 to CoverMark.COUNTED, 8..11 to CoverMark.LEFT), c.runs)
        assertEquals(listOf(3..3, 5..6), c.gaps)
        assertEquals("5 of 12 spots counted · 2 gaps", c.headline)
        assertEquals("Spot 4", SwapWalk.gapWords(3..3)); assertEquals("Spots 6–7", SwapWalk.gapWords(5..6))
        val none = SwapWalk.coverage(4, null)
        assertEquals(listOf(0..3 to CoverMark.LEFT), none.runs); assertEquals("0 of 4 spots counted", none.headline)
        assertEquals("The plan has no spots", SwapWalk.coverage(0, null).headline)
    }
}
