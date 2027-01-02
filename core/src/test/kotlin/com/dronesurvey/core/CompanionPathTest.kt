package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A suggested path's failed checks reach the normal mission review and stay in the file (docs/COMPANION.md, "Requested paths"). */
class CompanionPathTest {
    private val home = LatLon(38.9, -120.84)
    private val lead = "Second phone's path, checked when it was suggested · "
    private fun east(p: LatLon) = Geo.toEastNorth(home, p).first
    private val ridge = { p: LatLon -> if (east(p) in 85.0..115.0) 550.0 else 500.0 }

    private fun request(agl: Double = 30.0) = PathRequest("p1", listOf(60.0, 140.0).map { Geo.fromEastNorth(home, it, 0.0) }, agl, "Sam")

    /** What CompanionHost.reviewPath does: the checks on the card, the field builder, then the file text. */
    private fun mission(ground: (LatLon) -> Double?, checked: Boolean = true, wind: Int? = 0, r: PathRequest = request()): Mission {
        val lines = if (checked) PathCheck.run(PathCheck.Input(r, home, home, home, 900, 80, wind), ground) else null
        val d = FieldDraft(mode = FieldMode.WAYPOINTS, name = "Path from Sam", drone = DroneModel.MAVIC_AIR_2, takeoff = home,
            waypoints = r.points.map { FieldPoint(it, aglM = r.aglM, headingDeg = null, gimbalPitchDeg = -30.0, photo = false) }, aglM = r.aglM, gimbalPitchDeg = -30.0)
        val built = FieldPlanner.build(d, ground).mission!!
        return built.copy(pathChecks = PathCheck.forReview(lines, built))
    }

    private fun warnings(m: Mission) = MissionCheck.warnings(m, home, DroneModel.MAVIC_AIR_2)
    private fun read(field: String) = MissionFormat.parse(MissionFormat.write(mission({ 500.0 })).replaceFirst("\"plan\"", "$field,\"plan\""))

    @Test fun aRidgeBetweenPointsWarnsInTheReviewAndAfterReopening() {
        val m = mission(ridge, wind = 2)
        val text = MissionFormat.write(m)
        val opened = MissionFormat.parse(text)
        val w = warnings(opened)
        assertTrue(w.toString(), w.first().startsWith(lead + "Problem · Ground clearance: Goes about 66 ft below the ground") && w.first().contains("(estimate)"))
        assertTrue(w.toString(), w.any { it.startsWith(lead + "Problem · Wind: ") })
        assertTrue(w.toString(), w.any { it.startsWith(lead + "Caution · Line of sight: ") })
        assertTrue("no data is normal for trees, so it isn't repeated", w.none { it.contains("Trees and buildings:") || it.contains("Obstacles on the path:") })
        // the library keeps the file's own bytes; reopened from them, and written again, it says the same
        val kept = text.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8)
        assertEquals(w, warnings(MissionFormat.parse(kept)))
        assertEquals(text, MissionFormat.write(MissionFormat.parse(kept)))
        // the guided route's own list has them too
        assertTrue(MissionRoute.plan(opened).warnings.containsAll(opened.pathChecks.map { lead + it }))
    }

    @Test fun goodGroundAddsNothing() {
        val text = MissionFormat.write(mission({ 500.0 }))
        assertFalse(text.contains("pathChecks"))
        assertEquals(emptyList<String>(), warnings(MissionFormat.parse(text)))
    }

    @Test fun missingGroundHeightsComeFirst() {
        // the clearance check is fine with the points' own ground, but without the takeoff's the heights are only above the takeoff
        val noTakeoff = warnings(mission({ if (east(it) < 30.0) null else 600.0 }, wind = 2))
        assertTrue(noTakeoff.toString(), noTakeoff.first().startsWith(lead + "Unknown · Takeoff ground height: Not known"))
        assertTrue(noTakeoff.none { it.contains("Ground clearance") })

        val onePoint = warnings(mission({ if (east(it) > 130.0) null else 500.0 }))
        assertTrue(onePoint.toString(), onePoint.first().startsWith(lead + "Unknown · Ground height under the route: Missing at 1 of 3 spots"))

        val none = warnings(mission({ null }))
        assertTrue(none.toString(), none[0].contains("Takeoff ground height") && none[1].startsWith(lead + "Unknown · Ground clearance: No ground heights"))
    }

    @Test fun checksThatNeverFinishedSayTheGroundWasNotChecked() {
        val w = warnings(MissionFormat.parse(MissionFormat.write(mission({ 500.0 }, checked = false))))
        assertEquals(listOf(lead + "Unknown · Ground clearance: The ground under this path wasn't checked."), w)
    }

    @Test fun aDamagedFieldNeverReadsAsFine() {
        val bad = MissionFormat.PATH_CHECKS_DAMAGED
        for (v in listOf("null", "[]", "\"Problem · Ground clearance: x\"", "{}", "7", "[7]", "[\"OK · Ground clearance: fine\"]", "[\"\"]"))
            assertEquals(v, listOf(bad), read("\"pathChecks\":$v").pathChecks)
        assertEquals(listOf("Problem · Wind: a", bad), read("\"pathChecks\":[\"Problem · Wind: a\",null]").pathChecks)
        // too many, too long
        val many = read("\"pathChecks\":[${(1..13).joinToString(",") { "\"Caution · Wind: $it\"" }}]")
        assertEquals((1..12).map { "Caution · Wind: $it" } + bad, many.pathChecks)
        assertEquals("written again, it still says so", many.pathChecks, MissionFormat.parse(MissionFormat.write(many)).pathChecks)
        val long = read("\"pathChecks\":[\"Problem · Wind: ${"x".repeat(400)}\"]").pathChecks
        assertEquals(300, long[0].length); assertEquals(bad, long[1])
        // control and direction-changing characters can't hide or split a line
        assertEquals(listOf("Problem · Wind: a b c"), read("\"pathChecks\":[\"Problem · Wind: a\\n\\u0007b\\u202ec\"]").pathChecks)
        assertEquals(1, warnings(read("\"pathChecks\":null")).count { it.startsWith(lead) })
    }

    @Test fun everyLineFitsTheFile() {
        for (g in listOf<(LatLon) -> Double?>(ridge, { null }, { if (east(it) > 130.0) null else ridge(it) })) for (l in mission(g, wind = 2).pathChecks)
            assertTrue("${l.length}: $l", l.length <= MissionFormat.MAX_PATH_CHECK_CHARS)
    }

    /** Hashes of what the writer gave for these files before `pathChecks` existed. */
    @Test fun filesWithoutTheFieldAreWrittenByteForByteAsBefore() {
        fun hash(text: String) = MissionProgressBook.sha256(MissionFormat.write(MissionFormat.parse(text)).toByteArray(Charsets.UTF_8))
        assertEquals("0703f26f9f65e4f9de04cad5a78f3ae679b27f514acc3a64fe79e859770da82e", hash(MissionDemo.sample(home)))
        assertEquals("72fa70b6c20d76c26309d085275d1cacdbc6a9a7ee3a0d02ef2943acb9414c2d", hash(CompanionPathTest::class.java.getResource("/missions/sample.dsmission")!!.readText()))
    }
}
