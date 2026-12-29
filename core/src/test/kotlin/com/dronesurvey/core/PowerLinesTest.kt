package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerLinesTest {
    private fun mission(extra: String) = """{
        "format":"dronesurvey-mission","version":1,"name":"T","drone":"MAVIC_AIR_2",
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
        assertTrue(hint.text, hint.text.startsWith("Lidar wire points (CA_NoCAL_2018, 2018): lowest 31 ft, highest 89 ft above the ground. Hint only"))
        assertEquals(SurfaceTone.UNKNOWN, hint.tone)
        assertEquals(PowerLineReview.LIMITS_TEXT, r.last().text)
    }
}
