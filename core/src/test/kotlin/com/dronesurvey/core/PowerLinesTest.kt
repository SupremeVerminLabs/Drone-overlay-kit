package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerLinesTest {
    private fun mission(extra: String, by: String = "DroneSurvey Planner 0.11.10") = """{
        "format":"dronesurvey-mission","version":1,"name":"T","drone":"MAVIC_AIR_2","createdBy":"$by",
        "takeoff":{"lat":38.9,"lon":-120.84,"groundM":812.0},
        "settings":{"speedMps":2.0},
        "route":[{"lat":38.9005,"lon":-120.84,"altM":48.0},{"lat":38.9020,"lon":-120.84,"altM":20.0}]$extra}"""

    private val under = """{"lat":38.901,"lon":-120.84,"fromIndex":0,"toIndex":1,"groundM":812.0,"topMslM":840.0,"bottomMslM":821.1,
        "plan":"under","droneMslM":816.1,"clearanceM":5.0,"ok":true}"""
    private val lines = ""","powerLines":[
        {"id":"osm:way/1","name":"Power line (115 kV)","pts":[{"lat":38.901,"lon":-120.845},{"lat":38.901,"lon":-120.835}],
         "topAglM":28.0,"topSource":"tower","bottomAglM":9.1,"bottomSource":"manual","crossings":[$under]},
        {"id":"osm:way/2","name":"Broken","pts":[{"lat":38.901,"lon":-120.845}]},
        "not a line",
        {"id":"osm:way/3","pts":[{"lat":38.903,"lon":-120.845},{"lat":38.903,"lon":-120.835}],
         "crossings":[{"lat":38.903,"lon":-120.84,"plan":"warn","clearanceM":-5.0,"topMslM":845.0}]}
    ]"""

    @Test fun readsLinesAndSkipsDamagedOnes() {
        val m = MissionFormat.parse(mission(lines))
        assertEquals(2, m.powerLines.size)
        val a = m.powerLines[0]
        assertEquals("osm:way/1", a.id); assertEquals("Power line (115 kV)", a.name)
        assertEquals(2, a.points.size)
        assertEquals(28.0, a.topAglM!!, 0.0); assertEquals("tower", a.topSource)
        assertEquals(9.1, a.bottomAglM!!, 0.0); assertEquals("manual", a.bottomSource)
        val c = a.crossings.single()
        assertEquals(PowerLinePlan.UNDER, c.plan); assertTrue(c.ok)
        assertEquals(0, c.fromIndex); assertEquals(1, c.toIndex)
        assertEquals(821.1, c.bottomMslM!!, 0.0); assertEquals(5.0, c.clearanceM!!, 0.0)
        val b = m.powerLines[1]
        assertEquals("Power line", b.name)
        assertNull(b.topAglM); assertNull(b.bottomAglM)
        // no "ok" in the file: never read as clear
        assertFalse(b.crossings.single().ok)
        assertEquals(PowerLinePlan.WARN, b.crossings.single().plan)
    }

    @Test fun aMissingOrDamagedSectionNeverFailsTheMission() {
        assertTrue(MissionFormat.parse(mission("")).powerLines.isEmpty())
        assertTrue(MissionFormat.parse(mission(",\"powerLines\":{\"x\":1}")).powerLines.isEmpty())
        assertTrue(MissionFormat.parse(mission(",\"powerLines\":[1,2,null]")).powerLines.isEmpty())
        assertTrue(PowerLineReview.lines(MissionFormat.parse(mission(""))).isEmpty())
    }

    @Test fun writingBackKeepsTheLines() {
        val m = MissionFormat.parse(mission(lines))
        val again = MissionFormat.parse(MissionFormat.write(m))
        assertEquals(m.powerLines, again.powerLines)
    }

    @Test fun reviewLines() {
        val r = PowerLineReview.lines(MissionFormat.parse(mission(lines)))
        assertEquals("Power lines: the route crosses 2 lines at 2 places", r.first().text)
        val u = r.first { it.text.startsWith("Power line (115 kV)") }
        assertTrue(u.text, u.text.contains("under, 16 ft below the lowest wire (measured 30 ft up)"))
        assertTrue(u.text.contains("(spot 1 to spot 2)"))
        assertEquals(SurfaceTone.CAUTION, u.tone)
        val w = r.first { it.text.startsWith("Power line:") }
        assertTrue(w.text, w.text.contains("crossing not planned, 16 ft below the top"))
        assertEquals(SurfaceTone.CAUTION, w.tone)
        assertEquals(PowerLineReview.LIMITS_TEXT, r.last().text)
    }

    @Test fun anUnderCrossingWithoutTheLowestWireIsUnknown() {
        val l = MissionPowerLine("x", "Line", listOf(LatLon(38.9, -120.8), LatLon(38.91, -120.8)), 25.0, "osm-default", null, null, emptyList())
        val c = PowerLineCrossing(LatLon(38.905, -120.8), 0, 1, 800.0, 825.0, null, PowerLinePlan.UNDER, 815.0, 5.0, true)
        assertEquals(SurfaceTone.UNKNOWN, PowerLineReview.crossingLine(l, c).tone)
    }

    @Test fun bubbleWidthsFollowTheVoltageTable() {
        assertEquals(12.5, PowerLineBubble.halfWidthM(12.0), 0.0)
        assertEquals(21.0, PowerLineBubble.halfWidthM(69.0), 0.0)
        assertEquals(25.0, PowerLineBubble.halfWidthM(115.0), 0.0)
        assertEquals(32.0, PowerLineBubble.halfWidthM(230.0), 0.0)
        assertEquals(38.0, PowerLineBubble.halfWidthM(345.0), 0.0)
        assertEquals(42.0, PowerLineBubble.halfWidthM(500.0), 0.0)
        assertEquals(32.0, PowerLineBubble.halfWidthM(null, "Power line"), 0.0)
        assertEquals(12.0, PowerLineBubble.halfWidthM(null, "Chair lift"), 0.0)
        assertEquals(115.0, PowerLineBubble.kvFromName("Power line (115 kV)")!!, 0.0)
        assertNull(PowerLineBubble.kvFromName("Power line"))
    }

    @Test fun readsTheBubbleAndLidarHintAndKeepsThemOnWriteBack() {
        val extra = ""","powerLines":[
            {"id":"osm:way/1","name":"Power line","voltageKv":230,"bubbleHalfWidthM":33.5,
             "pts":[{"lat":38.901,"lon":-120.845},{"lat":38.901,"lon":-120.835}],"topAglM":28.0,"topSource":"tower",
             "crossings":[{"lat":38.901,"lon":-120.84,"fromIndex":0,"toIndex":1,"groundM":812.0,"topMslM":840.0,"plan":"over",
               "droneMslM":860.0,"clearanceM":20.0,"ok":true,"bubbleTopMslM":855.0,"bubbleBottomMslM":812.0,
               "lidarWire":{"lowestAglM":9.4,"highestAglM":27.0,"points":31,"source":"USGS 3DEP lidar point cloud, CA_NoCAL_2018","year":2018}}]},
            {"id":"osm:way/2","name":"Power line (115 kV)","bubbleHalfWidthM":"wide","voltageKv":-3,
             "pts":[{"lat":38.903,"lon":-120.845},{"lat":38.903,"lon":-120.835}],
             "crossings":[{"lat":38.903,"lon":-120.84,"plan":"warn","lidarWire":"junk","bubbleTopMslM":"x"}]}
        ]"""
        val m = MissionFormat.parse(mission(extra))
        val a = m.powerLines[0]
        assertEquals(230.0, a.voltageKv!!, 0.0); assertEquals(33.5, a.bubbleWidthM, 0.0)
        val c = a.crossings.single()
        assertEquals(855.0, c.bubbleTopMslM!!, 0.0); assertEquals(812.0, c.bubbleBottomMslM!!, 0.0)
        assertEquals(LidarWireHint(9.4, 27.0, 31, "USGS 3DEP lidar point cloud, CA_NoCAL_2018", 2018), c.lidarWire)
        // damaged fields: dropped, and the width falls back to the name's voltage
        val b = m.powerLines[1]
        assertNull(b.voltageKv); assertNull(b.bubbleHalfWidthM); assertEquals(25.0, b.bubbleWidthM, 0.0)
        assertNull(b.crossings.single().lidarWire); assertNull(b.crossings.single().bubbleTopMslM)
        assertEquals(m.powerLines, MissionFormat.parse(MissionFormat.write(m)).powerLines)
        val r = PowerLineReview.lines(m)
        val bubble = r.first { it.text.startsWith("Keep-out bubble, Power line:") }
        assertTrue(bubble.text, bubble.text.contains("110 ft either side, from the ground up to 141 ft above the ground"))
        val hint = r.first { it.text.startsWith("Lidar wire points") }
        assertTrue(hint.text, hint.text.startsWith("Lidar wire points (CA_NoCAL_2018, 2018): lowest 31 ft, highest 89 ft above the ground. An estimate only"))
        assertFalse(hint.text, hint.text.contains("not used for planning"))
        assertEquals(SurfaceTone.UNKNOWN, hint.tone)
        assertEquals(PowerLineReview.LIMITS_TEXT, r.last().text)
    }

    private val bypassLines = ""","powerLines":[
        {"id":"osm:way/5","name":"Power line (12 kV)","pts":[{"lat":38.901,"lon":-120.845},{"lat":38.901,"lon":-120.835}],
         "topAglM":12.0,"topSource":"osm-default","bottomAglM":8.0,"bottomSource":"estimate",
         "crossings":[{"lat":38.901,"lon":-120.84,"fromIndex":0,"toIndex":1,"groundM":812.0,"topMslM":824.0,"bottomMslM":820.0,
           "plan":"under","droneMslM":815.0,"clearanceM":5.0,"ok":true,"bypass":true,"underFromIndex":0,"underToIndex":1}]},
        {"id":"osm:way/6","name":"Line B","pts":[{"lat":38.902,"lon":-120.845},{"lat":38.902,"lon":-120.835}],
         "bottomAglM":9.0,"bottomSource":"made up","lidarSurvey":"CA_NoCAL_2018","lidarYear":2018,
         "crossings":[{"lat":38.902,"lon":-120.84,"plan":"under","bypass":"yes","underFromIndex":0,"underToIndex":7}]}
    ]"""

    @Test fun readsTheBypassAndKeepsItOnWriteBack() {
        val m = MissionFormat.parse(mission(bypassLines))
        val a = m.powerLines[0]
        assertEquals("estimate", a.bottomSource)
        val c = a.crossings.single()
        assertTrue(c.bypass); assertEquals(0, c.underFromIndex); assertEquals(1, c.underToIndex)
        val b = m.powerLines[1]
        // an unknown source reads as an estimate (never measured); "yes" isn't true; an index past the route's 2 spots drops both
        assertEquals("estimate", b.bottomSource); assertEquals(WireTrust.ESTIMATE, b.trust)
        assertEquals("CA_NoCAL_2018", b.lidarSurvey); assertEquals(2018, b.lidarYear)
        assertFalse(b.crossings.single().bypass)
        assertNull(b.crossings.single().underFromIndex); assertNull(b.crossings.single().underToIndex)
        assertEquals(m.powerLines, MissionFormat.parse(MissionFormat.write(m)).powerLines)
    }

    @Test fun aBypassComesFirstInRed() {
        val r = PowerLineReview.lines(MissionFormat.parse(mission(bypassLines)))
        assertEquals(SurfaceTone.DANGER, r[1].tone)
        assertEquals("BYPASS: Spot 1 to spot 2 flies under Power line (12 kV) on an estimated wire height. Wire height isn't known: sag, wind and mapping errors.", r[1].text)
        val u = r.first { it.text.startsWith("Power line (12 kV) (spot 1 to spot 2): under") }
        assertEquals(SurfaceTone.DANGER, u.tone)
        assertTrue(u.text, u.text.contains("under by bypass") && u.text.contains("estimated 26 ft up, not measured"))
        assertTrue(r.none { it.tone == SurfaceTone.INFO && it.text.contains("bypass") })
    }

    @Test fun aLowestWireFromLidarNamesItsSurvey() {
        val l = MissionPowerLine("x", "Line", listOf(LatLon(38.9, -120.8), LatLon(38.91, -120.8)), 25.0, "tower", 9.4, "lidar", emptyList(),
            lidarSurvey = "CA_NoCAL_2018", lidarYear = 2018)
        assertEquals("lidar estimate (CA_NoCAL_2018, 2018), 31 ft up, not measured", PowerLineReview.bottomWords(l))
        val c = PowerLineCrossing(LatLon(38.905, -120.8), 0, 1, 800.0, 825.0, 809.4, PowerLinePlan.UNDER, 804.0, 5.4, true)
        assertTrue(PowerLineReview.crossingLine(l, c).text.contains("(lidar estimate (CA_NoCAL_2018, 2018), 31 ft up, not measured)"))
        // under on lidar with the pilot's bypass: red, and the bubble's raised floor says it stands on the lidar estimate
        val b = c.copy(bypass = true, bubbleTopMslM = 840.0, bubbleBottomMslM = 804.4, groundM = 800.0)
        assertEquals(SurfaceTone.DANGER, PowerLineReview.crossingLine(l, b).tone)
        val bubble = PowerLineReview.bubbleLine(l.copy(crossings = listOf(b))).text
        assertTrue(bubble, bubble.contains("(under the lidar estimate of the lowest wire, bypassed)"))
        assertFalse(bubble, bubble.contains("measured"))
        assertTrue(PowerLineReview.bubbleLine(l.copy(bottomSource = "manual", crossings = listOf(b.copy(bypass = false)))).text.contains("(under your measured lowest wire)"))
        assertEquals("measured 31 ft up", PowerLineReview.bottomWords(l.copy(bottomSource = "manual")))
        assertEquals("measured 31 ft up", PowerLineReview.bottomWords(l.copy(bottomSource = null)))
    }

    @Test fun theFlightLogNotesABypassOncePerFlight() {
        val m = MissionFormat.parse(mission(bypassLines))
        val cross = LatLon(38.901, -120.84)
        val far = LatLon(38.95, -120.84)
        // far away and heading elsewhere: nothing
        assertTrue(PowerLineBypassLog.due(m, far, null, emptySet(), "14:02:11").isEmpty())
        // heading for the spot after the line: due, with time, stretch and place
        val byLeg = PowerLineBypassLog.due(m, far, 1, emptySet(), "14:02:11").single()
        assertTrue(byLeg.text, byLeg.text.startsWith("14:02:11 Under Power line (12 kV) on an estimated wire height (bypass) (spots 1 to 2) at 38.95"))
        // near the crossing: due; once logged, not again
        val near = PowerLineBypassLog.due(m, cross, null, emptySet(), "14:03:00").single()
        assertEquals(byLeg.key, near.key)
        assertTrue(PowerLineBypassLog.due(m, cross, 1, setOf(near.key), "14:03:05").isEmpty())
        // a crossing that isn't a bypass is never noted
        assertTrue(PowerLineBypassLog.due(MissionFormat.parse(mission(lines)), LatLon(38.901, -120.84), 1, emptySet(), "t").isEmpty())
        assertTrue(PowerLineBypassLog.due(null, cross, 1, emptySet(), "t").isEmpty())
    }

    // code check findings 1 and 2 (issue 169), and the bottomTrust field from the planner's lidar-measured setting (PR 181)
    private fun line(source: String?, trust: String?, under: String = """"plan":"under","clearanceM":5.0,"ok":true""") = ""","powerLines":[
        {"id":"osm:way/7","name":"Line C","pts":[{"lat":38.901,"lon":-120.845},{"lat":38.901,"lon":-120.835}],
         "topAglM":12.0,"topSource":"tower","bottomAglM":8.0""" +
        (source?.let { ""","bottomSource":"$it"""" } ?: "") + (trust?.let { ""","bottomTrust":$it""" } ?: "") +
        ""","lidarSurvey":"CA_NoCAL_2018","lidarYear":2018,"lidarPoints":12,
         "crossings":[{"lat":38.901,"lon":-120.84,"fromIndex":0,"toIndex":1,"groundM":812.0,"topMslM":824.0,"bottomMslM":820.0,
           "droneMslM":815.0,"underFromIndex":0,"underToIndex":1,$under}]}]"""

    private fun trustOf(source: String?, trust: String?) = MissionFormat.parse(mission(line(source, trust))).powerLines.single().trust

    @Test fun wireTrustFailsSafe() {
        assertEquals(WireTrust.MEASURED, trustOf("manual", null))              // older files: a measurement
        assertEquals(WireTrust.MEASURED, trustOf(null, null))
        assertEquals(WireTrust.MEASURED, trustOf("manual", "\"measured\""))
        assertEquals(WireTrust.ESTIMATE, trustOf("lidar", null))               // lidar without the planner's say-so
        assertEquals(WireTrust.LIDAR_MEASURED, trustOf("lidar", "\"lidar-measured\""))
        assertEquals(WireTrust.ESTIMATE, trustOf("estimate", "\"measured\""))  // the weaker field wins
        assertEquals(WireTrust.LIDAR_MEASURED, trustOf("lidar", "\"measured\""))
        assertEquals(WireTrust.ESTIMATE, trustOf("manual", "\"sure\""))       // unknown trust word
        assertEquals(WireTrust.ESTIMATE, trustOf("manual", "7"))               // damaged trust value
        assertEquals(WireTrust.ESTIMATE, trustOf("guess", null))               // unknown source word
        val m = MissionFormat.parse(mission(line("lidar", "\"lidar-measured\"", """"plan":"under","clearanceM":5.0,"ok":true,"lidarMeasured":true""")))
        assertEquals(12, m.powerLines.single().lidarPoints)
        assertTrue(m.powerLines.single().crossings.single().lidarMeasured)
        assertEquals(m.powerLines, MissionFormat.parse(MissionFormat.write(m)).powerLines)
        // lidarMeasured is never read together with a bypass
        val both = MissionFormat.parse(mission(line("lidar", null, """"plan":"under","clearanceM":5.0,"ok":true,"lidarMeasured":true,"bypass":true""")))
        assertFalse(both.powerLines.single().crossings.single().lidarMeasured)
    }

    @Test fun anUnderPassOnAnEstimateIsRedWithOrWithoutTheBypassFlag() {
        for ((src, trust) in listOf("estimate" to null, "lidar" to null, "manual" to "\"estimate\"", "made up" to null)) {
            val r = PowerLineReview.lines(MissionFormat.parse(mission(line(src, trust))))
            val head = r[1]
            assertEquals("$src/$trust", SurfaceTone.DANGER, head.tone)
            assertTrue(head.text, head.text.startsWith("UNDER ON AN ESTIMATE: Spot 1 to spot 2 flies under Line C") && head.text.contains("doesn't mark it as a bypass"))
            val u = r.first { it.text.startsWith("Line C (spot 1 to spot 2): under") }
            assertEquals(SurfaceTone.DANGER, u.tone)
            assertFalse(u.text, u.text.contains("(measured"))
        }
        // lidar treated as measured: caution, names survey, year and points, never a bypass line
        val r = PowerLineReview.lines(MissionFormat.parse(mission(line("lidar", "\"lidar-measured\"", """"plan":"under","clearanceM":5.0,"ok":true,"lidarMeasured":true"""))))
        val u = r.first { it.text.startsWith("Line C (spot 1 to spot 2): under") }
        assertEquals(SurfaceTone.CAUTION, u.tone)
        assertTrue(u.text, u.text.contains("lidar wire points treated as measured (CA_NoCAL_2018, 2018, 12 points), 26 ft up"))
        assertTrue(r.none { it.tone == SurfaceTone.DANGER })
        // the pilot's own measurement stays caution
        assertTrue(PowerLineReview.lines(MissionFormat.parse(mission(line("manual", null)))).none { it.tone == SurfaceTone.DANGER })
    }

    @Test fun thePhoneAsksForItsOwnAcceptanceUnlessThePilotMeasured() {
        fun needs(src: String?, trust: String?, under: String = """"plan":"under","clearanceM":5.0,"ok":true""") =
            PowerLineReview.needsAcceptance(MissionFormat.parse(mission(line(src, trust, under))))
        assertFalse(needs("manual", null))
        assertFalse(needs("manual", "\"measured\""))
        assertTrue(needs("estimate", null))
        assertTrue(needs("estimate", null, """"plan":"under","clearanceM":5.0,"ok":true,"bypass":true"""))
        assertTrue(needs("manual", null, """"plan":"under","clearanceM":5.0,"ok":true,"bypass":true"""))
        assertTrue(needs("lidar", "\"lidar-measured\"", """"plan":"under","clearanceM":5.0,"ok":true,"lidarMeasured":true"""))
        assertTrue(needs("guess", null))
        // over or not planned never asks; a mission with no lines never asks
        assertFalse(needs("estimate", null, """"plan":"over","clearanceM":5.0,"ok":true"""))
        assertFalse(PowerLineReview.needsAcceptance(MissionFormat.parse(mission(""))))
        // an under-pass whose lowest wire height is missing asks too
        val l = MissionPowerLine("x", "Line", listOf(LatLon(38.9, -120.8), LatLon(38.91, -120.8)), 25.0, "tower", null, "manual", emptyList())
        assertTrue(PowerLineReview.needsAcceptance(l, PowerLineCrossing(LatLon(38.905, -120.8), 0, 1, 800.0, 825.0, null, PowerLinePlan.UNDER, 815.0, 5.0, true)))
    }

    @Test fun theFlightLogNotesEstimateAndLidarMeasuredStretches() {
        val est = PowerLineBypassLog.due(MissionFormat.parse(mission(line("estimate", null))), null, 1, emptySet(), "t").single()
        assertTrue(est.text, est.text.startsWith("t Under Line C on an estimated wire height (no bypass in the file) (spots 1 to 2)"))
        val lm = PowerLineBypassLog.due(MissionFormat.parse(mission(line("lidar", "\"lidar-measured\"", """"plan":"under","clearanceM":5.0,"ok":true,"lidarMeasured":true"""))), null, 1, emptySet(), "t").single()
        assertTrue(lm.text, lm.text.startsWith("t Under Line C on lidar wire points treated as measured (CA_NoCAL_2018, 2018, 12 points) (spots 1 to 2)"))
        assertTrue(PowerLineBypassLog.due(MissionFormat.parse(mission(line("manual", null))), null, 1, emptySet(), "t").isEmpty())
    }

    // review of the Dec 30 merges: older planners, damaged crossings, lidarMeasured on an estimate
    @Test fun aTypedWireFromAnOlderPlannerStillAsks() {
        fun needs(by: String, trust: String?) = PowerLineReview.needsAcceptance(MissionFormat.parse(mission(line("manual", trust), by)))
        assertTrue(needs("DroneSurvey Planner 0.11.7", "\"measured\""))   // 0.11.6-0.11.7 wrote "measured" for a guess
        assertTrue(needs("DroneSurvey Planner 0.10.3", null))
        assertTrue(needs("someone else's tool", null))
        assertFalse(needs("DroneSurvey Planner 0.11.8", null))
        assertFalse(needs("DroneSurvey Planner 0.12.0", "\"measured\""))
        assertFalse(needs("DroneSurvey Planner 1.0.0", null))
        assertTrue(PowerLineReview.olderPlanner(null))
    }

    @Test fun aCrossingThatCantBeReadMarksTheSectionDamagedAndAsks() {
        val bad = ""","powerLines":[{"id":"a","name":"Line D","pts":[{"lat":38.901,"lon":-120.845},{"lat":38.901,"lon":-120.835}],
            "bottomAglM":9.0,"bottomSource":"manual","crossings":[{"lat":"x","lon":-120.84,"plan":"under"}]}]"""
        val m = MissionFormat.parse(mission(bad))
        assertTrue(m.powerLines.single().crossings.isEmpty())
        assertTrue(MissionPowerLines.DAMAGED in m.skipped)
        assertTrue(PowerLineReview.needsAcceptance(m))
        assertFalse(MissionPowerLines.DAMAGED in MissionFormat.parse(mission(line("manual", null))).skipped)
    }

    @Test fun lidarMeasuredOnAnEstimatedLineIsStillRed() {
        val m = MissionFormat.parse(mission(line("estimate", null, """"plan":"under","clearanceM":5.0,"ok":true,"lidarMeasured":true""")))
        val l = m.powerLines.single()
        assertTrue(PowerLineReview.onEstimate(l, l.crossings.single()))
        assertTrue(PowerLineBypassLog.due(m, null, 1, emptySet(), "t").single().text.contains("on an estimated wire height (no bypass in the file)"))
    }
}
