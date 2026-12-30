package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Match code (same vectors as the planner's test/smallExtras.test.ts), zone override reasons, the progress record's text. */
class SmallExtrasTest {
    @Test fun matchCodeIsTheSameSixDigitsAsThePlanners() {
        assertEquals("012 610", MissionTransfer.matchCode("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"))
        assertEquals("000 001", MissionTransfer.matchCode("0000000100000000000000000000000000000000000000000000000000000000"))
        assertEquals("", MissionTransfer.matchCode("not a hash"))
    }

    private val yard = MissionZone("z1", "Neighbour's yard", ZoneKind.NO_FLY, center = LatLon(40.0, -105.0), radiusM = 30.0)

    @Test fun zoneOverridesShowTheZoneTheNoteAndThePilotsReason() {
        val st = mapOf(
            "ignoredObstacles" to listOf("zone:z1", "osm:way/1", "zone:gone"),
            "obstacleOverrideNotes" to mapOf("zone:z1" to "No-fly zone \"Neighbour's yard\": the leg from spot 1 to spot 2 goes inside it", "osm:way/1" to "Survey 1, 12 m away, -3 m"),
            "overrideReasons" to mapOf("zone:z1" to "Owner said yes\non Dec 30", "zone:gone" to "  "),
        )
        val out = MissionFormat.planningExceptions(st, listOf(yard))
        assertEquals("No-fly zone \"Neighbour's yard\": the leg from spot 1 to spot 2 goes inside it · Your reason: Owner said yes on Dec 30", out[0])
        assertEquals("osm:way/1 · Survey 1, 12 m away, -3 m", out[1])
        assertEquals("zone:gone", out[2]) // a zone no longer in the file, no note, blank reason
        // A file from an older planner: zone override with no note still names the zone.
        assertEquals(listOf("No-fly zone \"Neighbour's yard\""), MissionFormat.planningExceptions(mapOf("ignoredObstacles" to listOf("zone:z1")), listOf(yard)))
        assertEquals(emptyList<String>(), MissionFormat.planningExceptions(null, emptyList()))
    }

    @Test fun progressRecordTextIsWhatThePlannerReads() {
        val p = MissionProgress(MissionProgressBook.key("ab".repeat(32), "Barn roof.dsmission"), "Barn roof", 10, mapOf(0 to 1L, 1 to 2L, 2 to 3L, 6 to 4L), 1767100000000)
        val text = MissionProgressBook.encode(p)
        assertTrue(text.startsWith("# DroneSurvey mission progress v1\nkey,${"ab".repeat(32)}:Barn roof.dsmission\nname,Barn roof\ntotal,10\n"))
        assertEquals(7, MissionProgressBook.resumeIndex(p.done.keys, 10)) // planner's phoneResumeIndex gives 7 for the same record
    }
}
