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
}
