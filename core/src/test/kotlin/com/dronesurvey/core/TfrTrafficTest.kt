package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TfrTrafficTest {
    private val here = LatLon(34.0, -118.0)

    /** A square about 2.2 km on a side round [c], as GeoServer's GeoJSON (lon,lat, or lat,lon when [latFirst]). */
    private fun square(c: LatLon, latFirst: Boolean = false): String {
        val d = 0.01
        val pts = listOf(c.lat - d to c.lon - d, c.lat - d to c.lon + d, c.lat + d to c.lon + d, c.lat + d to c.lon - d, c.lat - d to c.lon - d)
        return pts.joinToString(",", "[[", "]]") { (la, lo) -> if (latFirst) "[$la,$lo]" else "[$lo,$la]" }
    }

    private fun shapes(vararg f: String) = """{"type":"FeatureCollection","features":[${f.joinToString(",")}]}"""
    private fun feature(id: String, ring: String, type: String = "Polygon") =
        """{"type":"Feature","properties":{"NOTAM_KEY":"$id-1-FDC-F","TITLE":"Title $id"},"geometry":{"type":"$type","coordinates":${if (type == "Polygon") ring else "[$ring]"}}}"""

    @Test fun parsesShapesJoinsListAndDropsFarOnes() {
        val list = """[{"notam_id":"6/1111","type":"HAZARDS","description":"Brush fire near here, Dec 28 through Dec 30"}]"""
        val tfrs = TfrCheck.parseFaa(shapes(feature("6/1111", square(here)), feature("6/2222", square(LatLon(40.0, -100.0)))), list, here)!!
        assertEquals(listOf("6/1111"), tfrs.map { it.id })
        assertEquals("HAZARDS", tfrs[0].type)
        assertTrue(tfrs[0].text!!.startsWith("Brush fire"))
        // round trip through the phone's own saved form
        val back = TfrCheck.decode(TfrCheck.encode(tfrs))!!
        assertEquals(tfrs.map { Triple(it.id, it.type, it.text) }, back.map { Triple(it.id, it.type, it.text) })
        assertEquals(tfrs[0].rings[0][2].lat, back[0].rings[0][2].lat, 1e-5)
        assertEquals(tfrs[0].rings[0][2].lon, back[0].rings[0][2].lon, 1e-5)
    }

    @Test fun latFirstAxisOrderAndMultiPolygonsAreRead() {
        val tfrs = TfrCheck.parseFaa(shapes(feature("6/3333", square(here, latFirst = true)), feature("6/4444", square(LatLon(34.05, -118.0)), "MultiPolygon")), null, here)!!
        assertEquals(2, tfrs.size)
        assertTrue(TfrCheck.hits(tfrs, here).first().inside)
        assertEquals("Title 6/3333", tfrs.first { it.id == "6/3333" }.text)
    }

    @Test fun refusalPageIsUnknownNotNone() {
        assertNull(TfrCheck.parseFaa("<html>busy</html>", null, here))
        assertNull(TfrCheck.parseFaa("""{"error":"x"}""", null, here))
        assertEquals(emptyList<Tfr>(), TfrCheck.parseFaa(shapes(), "not json", here))
    }

    @Test fun insideNearAndClear() {
        val t = Tfr("6/1111", "SECURITY", null, listOf(listOf(LatLon(33.99, -118.01), LatLon(33.99, -117.99), LatLon(34.01, -117.99), LatLon(34.01, -118.01))))
        assertEquals(0.0, TfrCheck.distanceM(here, t.rings[0]), 0.0)
        val edge = TfrCheck.distanceM(LatLon(34.0, -117.98), t.rings[0])
        assertEquals(924.0, edge, 20.0)
        val now = 1_000_000L
        val saved = Saved(listOf(t), here, now)
        assertEquals(Severity.DANGER, TfrCheck.warning(saved, here, now)!!.severity)
        assertEquals(Severity.CAUTION, TfrCheck.warning(saved, LatLon(34.0, -117.98), now)!!.severity)
        assertNull(TfrCheck.warning(saved, LatLon(34.0, -117.9), now))
        assertTrue(TfrCheck.lines(saved, LatLon(34.0, -117.9), now)[0].startsWith("No "))
        // old or for another place: unknown, and no warning either way
        assertTrue(TfrCheck.lines(saved, here, now + TfrCheck.MAX_AGE_MS + 1)[0].startsWith("Unknown"))
        assertNull(TfrCheck.warning(saved, here, now + TfrCheck.MAX_AGE_MS + 1))
        assertTrue(TfrCheck.lines(null, here, now)[0].startsWith("Unknown"))
    }

    private val feed = """{"ac":[
        {"hex":"a1","flight":"N123AB  ","lat":34.005,"lon":-118.0,"alt_baro":1500,"gs":90,"track":180,"seen_pos":2},
        {"hex":"a2","flight":"UAL1","lat":34.03,"lon":-118.0,"alt_baro":35000,"gs":450,"track":90,"seen_pos":1},
        {"hex":"a3","lat":34.001,"lon":-118.0,"alt_baro":"ground","seen_pos":1},
        {"hex":"a4","lat":34.002,"lon":-118.0,"alt_baro":900,"seen_pos":120},
        {"hex":"a5","alt_baro":900}
    ],"now":1,"msg":"No error"}"""

    @Test fun parsesFeedAndKeepsOnlyLiveAirbornePlanes() {
        val planes = Traffic.parse(feed)!!
        assertEquals(4, planes.size)   // a5 has no position
        assertTrue(planes.first { it.hex == "a3" }.onGround)
        assertEquals("N123AB", planes[0].callsign)
        val near = Traffic.near(planes, here, droneAltFt = 400.0)
        assertEquals(listOf("a1", "a2"), near.map { it.plane.hex })
        assertEquals(1100, near[0].aboveDroneFt)
        assertTrue(near[0].closing)   // flying south, toward the drone
        assertEquals("north", Traffic.compass(near[0].bearingDeg))
        assertNull(Traffic.parse("<html>Too many requests</html>"))
        assertNull(Traffic.parse("""{"msg":"rate limited"}"""))
    }

    @Test fun trafficWarningsOnlyFromCurrentAnswers() {
        val now = 5_000_000L
        val saved = Saved(Traffic.parse(feed)!!, here, now)
        val w = Traffic.warning(saved, here, 400.0, now)!!
        assertEquals(Severity.DANGER, w.severity)
        assertTrue(w.text.contains("N123AB"))
        // the airliner is far above, so it never warns by itself
        val high = Saved(Traffic.parse(feed)!!.filter { it.hex == "a2" }, here, now)
        assertNull(Traffic.warning(high, here, 400.0, now))
        assertTrue(Traffic.lines(high, here, 400.0, now)[0].startsWith("No low planes"))
        assertNull(Traffic.warning(saved, here, 400.0, now + Traffic.MAX_AGE_MS + 1))
        assertTrue(Traffic.lines(saved, here, 400.0, now + Traffic.MAX_AGE_MS + 1)[0].startsWith("Unknown"))
        // unknown drone height: every plane counts as low
        assertNotNull(Traffic.warning(saved, here, null, now))
    }

    @Test fun lostFeedInFlightIsUnknownNotClear() {
        val now = 5_000_000L
        val old = Saved(emptyList<Plane>(), here, now - Traffic.MAX_AGE_MS - 1)
        assertNull(Traffic.warning(old, here, 400.0, now))
        val w = Traffic.warning(old, here, 400.0, now, checking = true)!!
        assertEquals(Severity.CAUTION, w.severity)
        assertTrue(w.text.startsWith("Plane check unknown"))
        assertNotNull(Traffic.warning(null, here, 400.0, now, checking = true))
    }

    @Test fun gpsHeightBeatsPressureHeight() {
        // a low-pressure day: pressure height reads 500 ft high and would put the plane past the 2,500 ft cut
        val body = """{"ac":[{"hex":"b1","lat":34.005,"lon":-118.0,"alt_baro":3000,"alt_geom":2500,"gs":90,"track":180,"seen_pos":1}]}"""
        assertEquals(2500, Traffic.parse(body)!![0].altFt)
        assertNotNull(Traffic.warning(Saved(Traffic.parse(body)!!, here, 1L), here, 400.0, 1L))
    }

    @Test fun airSenseLevels() {
        val now = 10_000L
        assertNull(Traffic.airSenseWarning(null, now))
        assertNull(Traffic.airSenseWarning(AirSense(0, emptyList(), now), now))
        val close = AirSense(3, listOf(AirSensePlane("abc", 3, "NORTH_EAST", 900, 200f)), now)
        val w = Traffic.airSenseWarning(close, now)!!
        assertEquals(Severity.DANGER, w.severity)
        assertTrue(w.text.contains("north-east"))
        assertEquals(Severity.CAUTION, Traffic.airSenseWarning(AirSense(1, emptyList(), now), now)!!.severity)
        assertFalse(Traffic.airSenseWarning(close, now + 11_000) != null)
    }

    @Test fun checklistRowsForTfrAndPlanes() {
        val w = WeatherCall(Verdict.UNKNOWN, emptyList())
        val items = Preflight.items(Telemetry(), emptySet(), w, "Unknown.", tfr = "No temporary flight restriction published within a mile.", traffic = "No low planes seen within 5 miles.")
            .associate { it.key to it.state }
        assertEquals(CheckState.OK, items["tfr"])
        assertEquals(CheckState.LOOK, items["traffic"])
        assertFalse("tfr" in Preflight.items(Telemetry(), emptySet(), w, "Unknown.").map { it.key })
    }
}
