package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Saved flight checks and the copy of one that may be shared (CheckSession.kt). */
class CheckSessionTest {
    private val samples = listOf(TraceSample(0, 0.0, 0.0, 0.0), TraceSample(100, 0.123, -4.5, null), TraceSample(250, 3.0, 4.0, 0.5))
    private val flown = CheckSession(1_799_000_000_000, CheckKind.FLOWN, DataFrom.REAL, "Mavic Air 2", "1.2", 250, samples = samples, note = "By the \"barn\"\nat 38.1234, -120.5678")
    private val ground = CheckSession(1_799_000_001_000, CheckKind.GROUND, DataFrom.DEMO, null, "1.2", 6_000,
        ground = GroundItem.entries.associateWith { GroundFinding(if (it == GroundItem.PHOTO) GroundState.SKIPPED else GroundState.SEEN, "why $it") })

    @Test fun aSavedCheckReadsBackTheSame() {
        for (s in listOf(flown, ground, flown.copy(cause = StopCause.LINK_LOST, photo = PhotoSeen.SHUTTER, samples = samples.map { it.copy(sampleMs = it.atMs, source = 2) })))
            assertEquals(s, CheckSessions.fromJson(CheckSessions.toJson(s)))
    }

    @Test fun aDamagedFileIsNotGuessedAt() {
        val good = CheckSessions.toJson(flown)
        for (bad in listOf("", "{}", "[]", good.dropLast(9), good.replace("FLOWN", "SOMETHING"), good.replace("[0,0,0,0,null,0]", "[]"))) assertNull(bad, CheckSessions.fromJson(bad))
    }

    /** The privacy page lists [CheckSessions.exportFields]; the file holds those keys and no others. */
    @Test fun theCopyHoldsExactlyTheFieldsShown() {
        for (s in listOf(flown, ground)) for (note in listOf(true, false)) {
            val file = MiniJson.parse(CheckSessions.exportJson(s, note).trim()) as Map<*, *>
            assertEquals(CheckSessions.exportFields(s, note).map { it.key }, file.keys.toList())
        }
        val checks = (MiniJson.parse(CheckSessions.exportJson(ground, false).trim()) as Map<*, *>)["checks"] as Map<*, *>
        assertEquals(6, checks.size); assertEquals("Skipped", checks["Photo"])
    }

    @Test fun theNoteStaysOutUnlessAdded() {
        val out = CheckSessions.exportJson(flown, withNote = false)
        assertFalse(out.contains("barn")); assertFalse(out.contains("38.1234")); assertFalse(out.contains("note"))
        assertTrue(CheckSessions.exportJson(flown, withNote = true).contains("barn"))
        assertFalse("no empty note", CheckSessions.exportJson(ground, withNote = true).contains("\"note\""))
    }

    /** A run near a place that would stand out: neither the saved file nor the copy has a coordinate, a serial or a date in it. */
    @Test fun noPlaceSerialOrDateReachesACopy() {
        val spot = LatLon(38.1234567, -120.7654321)
        val t = Telemetry(connected = true, stateFresh = true, flying = true, modelName = "Mavic Air 2", position = spot, home = spot, homeSet = true, heightM = 412.5, batterySerial = "SER1AL99")
        val r = FlownRun(0)
        for (now in 0L..30_000L step 100) r.feed(t.copy(position = Geo.fromEastNorth(spot, now / 5_000.0, 0.0)), now, byItself = false, sameDrone = true, nowMs = now)
        val s = CheckSession(1_799_000_000_000, CheckKind.FLOWN, DataFrom.of(t), t.modelName, "1.2", r.elapsedMs, r.cause, samples = r.samples)
        val copy = CheckSessions.exportJson(s, withNote = false)
        for (text in listOf(copy, CheckSessions.toJson(s))) for (secret in listOf("38.1", "120.7", "SER1AL99", "412")) assertFalse(secret, text.contains(secret))
        assertFalse("when it was isn't in the copy", copy.contains("1799000000000"))
        assertEquals(6.0, s.measures.endOffsetM!!, 0.05)
    }

    @Test fun theBiggestRunIsFarUnderTheLimit() {
        val big = flown.copy(durationMs = FlownRun.TOTAL_MS, note = "x".repeat(CheckSessions.NOTE_MAX), samples = List(FlownRun.MAX_READINGS) { TraceSample(it * 10L, -12345.678, -12345.678, -1234.567, 1_799_000_000_000, 9) })
        assertTrue(CheckSessions.exportJson(big, withNote = true).toByteArray().size < CheckSessions.MAX_EXPORT_BYTES / 10)
        assertEquals("999 bytes", CheckSessions.size(999)); assertEquals("2 KB", CheckSessions.size(1_001))
    }

    @Test fun unknownMeasuresSayUnknownAndWhy() {
        val cut = flown.copy(cause = StopCause.LINK_LOST)
        val end = CheckSessions.lines(cut).first { it.label == "End offset" }
        assertEquals("Unknown", end.value); assertFalse(end.known); assertEquals("The run was interrupted.", end.why)
        assertTrue(CheckSessions.exportJson(cut, false).contains("\"end_offset_m\":null"))
        assertEquals("Unknown", CheckSessions.lines(flown).first { it.label == "Repeated readings" }.value)
        assertEquals("16.4 ft (5.00 m)", CheckSessions.lines(flown).first { it.label == "End offset" }.value)
        assertEquals("Unknown", CheckSessions.lines(flown.copy(samples = emptyList())).first { it.label == "Source restarts" }.value)
        assertEquals("Ended after 0 s: the link was lost", cut.ending)
    }

    @Test fun onlyARealDronesDataIsReal() {
        assertEquals(DataFrom.DEMO, DataFrom.of(Telemetry(model = DroneModel.DEMO)))
        assertEquals(DataFrom.SIMULATOR, DataFrom.of(Telemetry(model = DroneModel.MINI_2, simulatorActive = true)))
        assertEquals(DataFrom.REAL, DataFrom.of(Telemetry(model = DroneModel.MINI_2)))
        assertEquals(listOf(DataFrom.REAL), DataFrom.entries.filter { it.real })
    }
}
