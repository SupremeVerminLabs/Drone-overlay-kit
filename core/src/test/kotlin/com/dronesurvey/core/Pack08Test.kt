package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Pack 08 screen words: missing parts, library rows, battery part states, the start-from chips. Nothing here can move a drone. */
class Pack08Test {
    private fun entry(name: String, saved: Boolean, ms: Long, source: MissionSource = MissionSource.PLANNER, file: String = "$name.dsmission") =
        LibraryEntry("abcdef0123456789$ms", name, file, source, ms, 6554, "MAVIC_AIR_2", 5, "aa", saved = saved)

    @Test fun missingPreviewShowsFiveThenACount() {
        assertEquals("", Pack08.missingPreview(emptyList()))
        assertEquals("2, 6", Pack08.missingPreview(listOf(6, 2)))
        assertEquals("2, 6, 7, 12, 16 + 9", Pack08.missingPreview(listOf(2, 6, 7, 12, 16, 19, 21, 22, 25, 29, 31, 35, 38, 40)))
        assertEquals("1, 2, 3, 4, 5", Pack08.missingPreview(listOf(1, 2, 3, 4, 5)))
    }

    @Test fun libraryRowWords() {
        val cal = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 26, 15, 0) }
        val e = entry("Cedar Cut", false, cal.timeInMillis)
        assertEquals("Planner · Received Dec 26", Pack08.sourceLine(e))
        assertEquals("Field · Created Dec 26", Pack08.sourceLine(e.copy(source = MissionSource.FIELD)))
        assertEquals("6.4 KB", Pack08.sizeWords(6554))
        assertEquals("900 B", Pack08.sizeWords(900))
        assertEquals("1.8 MB", Pack08.sizeWords(1_887_437))
        assertEquals("Mavic Air 2", Pack08.droneWords("MAVIC_AIR_2"))
        assertEquals("Mini 2", Pack08.droneWords("MINI_2"))
        assertEquals("Unknown drone", Pack08.droneWords("PHANTOM"))
        assertEquals("1 spot", Pack08.spotsWords(1)); assertEquals("12 spots", Pack08.spotsWords(12))
        assertTrue(TimeZone.getDefault() != null)
    }

    @Test fun libraryTabsAndSearch() {
        val list = listOf(entry("Cedar Cut", true, 3), entry("Quarry rim", false, 5), entry("Creek line", false, 1, file = "creek.dsmission"))
        assertEquals(listOf("Quarry rim", "Cedar Cut", "Creek line"), Pack08.filter(list, savedOnly = false).map { it.name })
        assertEquals(listOf("Cedar Cut"), Pack08.filter(list, savedOnly = true).map { it.name })
        assertEquals(listOf("Quarry rim"), Pack08.filter(list, false, "QUARRY").map { it.name })
        assertEquals(listOf("Creek line"), Pack08.filter(list, false, "creek.ds").map { it.name })
        assertTrue(Pack08.filter(list, true, "quarry").isEmpty())
    }

    @Test fun partStatesFollowTheProgress() {
        val p1 = MissionPart(0, "Part 1", 0, 36); val p2 = MissionPart(1, "Part 2", 37, 78); val p3 = MissionPart(2, "Part 3", 79, 119)
        assertEquals(PartState.NEXT, Pack08.partState(p1, null))
        assertEquals(PartState.LATER, Pack08.partState(p2, null))
        val prog = MissionProgress("k", "Ridge loop", 120, (0..36).associateWith { 1L })
        assertEquals(PartState.DONE, Pack08.partState(p1, prog))
        assertEquals(PartState.NEXT, Pack08.partState(p2, prog))
        assertEquals(PartState.LATER, Pack08.partState(p3, prog))
        // done 1-10 and 50-60: resume carries on after the last done spot (61, in part 2); part 1 is part done
        val gaps = MissionProgress("k", "Ridge loop", 120, ((0..9) + (49..59)).associateWith { 1L })
        assertEquals(PartState.PARTLY, Pack08.partState(p1, gaps))
        assertEquals(PartState.NEXT, Pack08.partState(p2, gaps))
        assertEquals(PartState.LATER, Pack08.partState(p3, gaps))
    }

    @Test fun nearbyChipsStayInsideTheRoute() {
        assertEquals(38..45, Pack08.nearby(41, 120))
        assertEquals(1..8, Pack08.nearby(2, 120))
        assertEquals(113..120, Pack08.nearby(120, 120))
        assertEquals(1..5, Pack08.nearby(3, 5))
        assertTrue(Pack08.nearby(1, 0).isEmpty())
    }

    @Test fun startingLaterNeverMarksSpotsDone() {
        val prog = MissionProgress("k", "Ridge loop", 120, (0..36).associateWith { 1L })
        assertEquals("Spots 38–40 stay incomplete.", Pack08.skippedWords(40, prog))
        assertEquals("Spot 38 stays incomplete.", Pack08.skippedWords(38, prog))
        assertNull(Pack08.skippedWords(37, prog))
        assertNull(Pack08.skippedWords(0, null))
        assertEquals("Spots 1–9 stay incomplete.", Pack08.skippedWords(9, null))
    }

    @Test fun countdownRingAndShareName() {
        assertEquals(0.7f, Pack08.countdownFraction(7, 10), 0.001f)
        assertEquals(1f, Pack08.countdownFraction(null, 10), 0.001f)
        assertEquals(1f, Pack08.countdownFraction(12, 10), 0.001f)
        assertEquals("Cedar Cut.dsmission", Pack08.shareFileName("Cedar Cut"))
        assertEquals("a_b_c.dsmission", Pack08.shareFileName("a/b\\c"))
        assertEquals("mission.dsmission", Pack08.shareFileName("///".replace("/", "")))
    }

    @Test fun routeRunsDashTheFlownLegs() {
        assertTrue(Pack08.routeRuns(1, setOf(0)).isEmpty())
        assertEquals(listOf((0..3) to false), Pack08.routeRuns(5, emptySet()))
        assertEquals(listOf((0..1) to true, (2..3) to false), Pack08.routeRuns(5, setOf(0, 1, 2)))
        assertEquals(listOf((0..3) to true), Pack08.routeRuns(5, setOf(0, 1, 2, 3, 4)))
        // a done spot on its own makes no dashed leg
        assertEquals(listOf((0..0) to false, (1..1) to true, (2..3) to false), Pack08.routeRuns(5, setOf(1, 2, 4)))
    }
}
