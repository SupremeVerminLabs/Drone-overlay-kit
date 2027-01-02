package com.dronesurvey.core

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryBookTest {
    private val t0 = 1_767_016_920_000L   // 29 Dec 2025, 14:02 UTC
    private val hour = 3_600_000L
    private fun flight(h: Int, serial: String?, cycles: Int? = null, demo: Boolean = false) =
        Flight(t0 + h * hour, t0 + h * hour + 600_000, demo, "DJI Mini 2", null, landed = true, batterySerial = serial, batteryCycles = cycles)
    private val live = Telemetry(connected = true, stateFresh = true, model = DroneModel.MINI_2, batteryPct = 90, batterySerial = "SN2", homeSet = true, gpsLevel = 5)
    private val flagged = BatteryNotes(mapOf("SN2" to PackMark().named("B02").flag("swollen", t0)))
    private fun row(t: Telemetry, n: BatteryNotes?) = BatteryBook.check(t, n, ZoneOffset.UTC)

    // ---------------------------------------------------------------- notes

    @Test fun notesReadBackTheSame() {
        val packs = mapOf("SN1" to PackMark(name = "Say \"hi\" {1}"), "SN2" to PackMark("B02", t0, t0 + 5, "swollen,\nold"), "SN3" to PackMark(flaggedMs = t0))
        assertEquals(packs, BatteryBook.fromJson(BatteryBook.toJson(packs)))
        assertEquals(emptyMap<String, PackMark>(), BatteryBook.fromJson(BatteryBook.toJson(emptyMap())))
    }

    @Test fun anyDamageIsNullNotAnEmptyBook() {
        val good = BatteryBook.toJson(flagged.packs)
        for (bad in listOf("", "{", "[]", "null", good.dropLast(1), good + "x", """{"SN2":null}""", """{"SN2":{"flagged":"yes"}}""", """{"SN1":{"name":"a"},"SN2":{"name":5}}"""))
            assertNull(bad, BatteryBook.fromJson(bad))
    }

    @Test fun marksChangeOneThingAtATime() {
        val m = PackMark().named("  B02 ").flag(" swollen ", t0)
        assertEquals(PackMark("B02", t0, null, "swollen"), m)
        val r = m.retire("", t0 + 1)
        assertEquals("retiring without a reason keeps the flag's", "swollen", r.reason)
        assertEquals("the reason stays while it is still retired", "swollen", r.clearFlag().reason)
        assertEquals(m, r.backInUse())
        assertEquals("nothing left but the name", PackMark("B02"), m.clearFlag())
        assertFalse(m.clearFlag().marked)
        assertNull("a blank name takes it off", m.named("  ").name)
        assertEquals(BatteryBook.NAME_MAX, PackMark().named("x".repeat(99)).name!!.length)
        assertTrue("a battery with no notes leaves the book's file", flagged.with("SN2", PackMark()).packs.isEmpty())
    }

    @Test fun twoBatteriesCantShareAName() {
        assertTrue(flagged.nameTaken("SN1", " b02"))
        assertFalse("its own name is fine", flagged.nameTaken("SN2", "B02"))
        assertFalse(BatteryNotes(mapOf("SN3" to PackMark(flaggedMs = t0))).nameTaken("SN1", ""))
    }

    // ---------------------------------------------------------------- the book

    @Test fun bookPutsTheBatteryInTheDroneFirstAndKeepsMarkedOnesWithNoFlights() {
        val fs = listOf(flight(0, "SN1"), flight(1, "SN3"), flight(2, null), flight(3, "SN9", demo = true))
        val b = BatteryBook.packs(fs, flagged, "SN1")
        assertEquals(listOf("SN1", null, "SN3", "SN2"), b.map { it.serial })
        assertEquals(listOf(true, false, false, false), b.map { it.inDrone })
        assertEquals(listOf("Battery SN1", "Battery number not reported", "Battery SN3", "B02"), b.map { it.title })
        assertEquals("never flown, but in the drone now", "SN7", BatteryBook.packs(fs, flagged, "SN7").first().serial)
        assertTrue("no number known: no battery is called the one in the drone", BatteryBook.packs(fs, flagged, null).none { it.inDrone })
    }

    @Test fun newestReportedFigureWinsAndMissingIsNotZero() {
        val p = BatteryBook.packs(listOf(flight(0, "SN1", 80), flight(1, "SN1", 81), flight(2, "SN1", null)), BatteryNotes(), null).single()
        assertEquals(81 to t0 + hour, p.newest { it.batteryCycles })
        assertNull(p.newest { it.batteryLifePct })
    }

    @Test fun flightLogCsvHasNoNamesOrMarks() {
        val csv = FlightLogFormat.csv(listOf(flight(0, "SN2")))
        assertFalse(csv, csv.contains("B02") || csv.contains("swollen") || csv.contains("flag"))
    }

    // ---------------------------------------------------------------- the checklist row

    @Test fun rowShowsThePilotsMarkWithoutTheSerial() {
        val r = row(live, flagged)!!
        assertEquals(CheckState.LOOK, r.state)
        assertEquals("You flagged B02 on 29 Dec 2025, 14:02: swollen. Your own note: the app hasn't tested this battery.", r.detail)
        assertTrue(row(live, flagged.with("SN2", flagged.of("SN2").retire("", t0)))!!.detail.startsWith("You retired B02"))
        assertFalse("the serial number stays off the checklist", "SN2" in row(live, BatteryNotes(mapOf("SN2" to PackMark(flaggedMs = t0))))!!.detail)
    }

    @Test fun rowIsUnknownWhenItCantTellAndNeverOk() {
        val silent = live.copy(batterySerial = null)
        // a battery read before the link went quiet may have been swapped since
        val old = live.copy(stateFresh = false)
        for ((t, n) in listOf(silent to flagged, old to flagged, Telemetry() to flagged, live to null, live.copy(batterySerial = "SN1") to BatteryNotes(lost = true), silent to BatteryNotes(lost = true)))
            assertEquals("$t $n", CheckState.UNKNOWN, row(t, n)!!.state)
        assertEquals("a mark made since the damage still counts", CheckState.LOOK, row(live, flagged.copy(lost = true))!!.state)
    }

    @Test fun rowIsLeftOutWhenThereIsNothingToSay() {
        assertNull(row(live.copy(batterySerial = "SN1"), flagged))
        assertNull(row(live.copy(batterySerial = null), BatteryNotes(mapOf("SN2" to PackMark("B02")))))
        assertNull("the demo drone has no real battery", row(live.copy(model = DroneModel.DEMO), flagged))
    }

    @Test fun rowAndBatteryRowNeverHideEachOther() {
        val w = FlightWeather.call(null, null, t0, DroneModel.MINI_2)
        fun items(t: Telemetry, n: BatteryNotes, accepted: Map<String, String> = emptyMap()) =
            Preflight.items(t, emptySet(), w, "Unknown.", accepted = accepted, pack = row(t, n))
        val a = items(live, flagged)
        assertEquals(listOf("battery", BatteryBook.KEY), a.take(2).map { it.key })
        assertEquals("a full battery stays OK on its own row", CheckState.OK, a[0].state)
        assertTrue(a[0].label != a[1].label)

        val accepted = mapOf(a[1].key to Preflight.ackMark(a[1]))
        val low = items(live.copy(batteryPct = 15), flagged, accepted)
        assertEquals("accepting the note doesn't accept a low battery", CheckState.LOOK, low[0].state)
        assertEquals(CheckState.ACCEPTED, low[1].state)
        val lowAccepted = items(live.copy(batteryPct = 15), flagged, mapOf("battery" to CheckState.LOOK.name))
        assertEquals("accepting a low battery doesn't accept the note", CheckState.LOOK, lowAccepted[1].state)
        // another flagged battery goes in: its own note has to be accepted
        val both = flagged.with("SN1", PackMark().named("B01").flag("dropped", t0))
        assertEquals(CheckState.LOOK, items(live.copy(batterySerial = "SN1"), both, accepted)[1].state)
        assertTrue(Preflight.items(live, emptySet(), w, "Unknown.").none { it.key == BatteryBook.KEY })
    }
}
