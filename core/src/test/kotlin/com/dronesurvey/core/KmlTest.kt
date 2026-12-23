package com.dronesurvey.core

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KmlTest {
    private val sample = """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2">
<Document><name>Bottle Hill</name>
  <Style id="red"><IconStyle><color>ff0000ff</color></IconStyle></Style>
  <StyleMap id="redMap"><Pair><key>normal</key><styleUrl>#red</styleUrl></Pair><Pair><key>highlight</key><styleUrl>#red</styleUrl></Pair></StyleMap>
  <Folder><name>Mines</name>
    <Placemark><name>Upper adit</name><description><![CDATA[Collapsed<br>portal]]></description><styleUrl>#redMap</styleUrl>
      <Point><coordinates>-120.8388,38.9071,0</coordinates></Point></Placemark>
    <Placemark><name>Mast</name><Point><altitudeMode>relativeToGround</altitudeMode><coordinates>-120.84,38.91,12</coordinates></Point></Placemark>
  </Folder>
  <Placemark><name>Road</name><LineString><coordinates>
     -120.83,38.90 -120.831,38.901 -120.832,38.902
  </coordinates></LineString></Placemark>
  <Placemark><name>Claim</name><Polygon><outerBoundaryIs><LinearRing><coordinates>-120.80,38.90,0 -120.79,38.90,0 -120.79,38.91,0 -120.80,38.90,0</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>
  <Placemark><name>Both</name><MultiGeometry><Point><coordinates>-120.7,38.8</coordinates></Point><LineString><coordinates>-120.7,38.8 -120.71,38.81</coordinates></LineString></MultiGeometry></Placemark>
  <Placemark><name>Walk</name><gx:Track><gx:coord>-120.6 38.7 400</gx:coord><gx:coord>-120.61 38.71 405</gx:coord></gx:Track></Placemark>
  <Placemark><name>No shape</name></Placemark>
</Document></kml>"""

    @Test fun readsPlacemarks() {
        val d = Kml.parse(sample.toByteArray())
        assertEquals("Bottle Hill", d.name)
        assertEquals(listOf("Upper adit", "Mast", "Road", "Claim", "Both", "Walk"), d.placemarks.map { it.name })
        val adit = d.placemarks[0]
        assertEquals("Mines", adit.folder)
        assertEquals("Collapsed\nportal", adit.description)
        assertEquals("#FF0000", adit.colorHex)                       // KML aabbggrr ff0000ff is red
        assertEquals(AltitudeMode.CLAMP_TO_GROUND, adit.altitudeMode)
        assertEquals(38.9071, (adit.geometries[0] as KmlGeometry.Point).coord.lat, 1e-9)
        assertEquals(AltitudeMode.RELATIVE_TO_GROUND, d.placemarks[1].altitudeMode)
        assertEquals(12.0, d.placemarks[1].anchor!!.altM!!, 1e-9)
        assertEquals(3, (d.placemarks[2].geometries[0] as KmlGeometry.Line).coords.size)
        assertEquals(4, (d.placemarks[3].geometries[0] as KmlGeometry.Polygon).outer.size)
        assertEquals(2, d.placemarks[4].geometries.size)
        assertEquals(2, (d.placemarks[5].geometries[0] as KmlGeometry.Line).coords.size)
        assertEquals(3, d.pointCount)
    }

    @Test fun lineAnchorIsItsMiddle() {
        val road = Kml.parse(sample.toByteArray()).placemarks.first { it.name == "Road" }
        assertEquals(38.901, road.anchor!!.lat, 1e-9)
        assertNull(road.anchor!!.altM)
    }

    @Test fun readsKmzWithDocKml() {
        val bytes = ByteArrayOutputStream().also { bo ->
            ZipOutputStream(bo).use { z ->
                z.putNextEntry(ZipEntry("files/icon.png")); z.write(byteArrayOf(1, 2, 3)); z.closeEntry()
                z.putNextEntry(ZipEntry("doc.kml")); z.write(sample.toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        assertEquals(6, Kml.parseAny(bytes).placemarks.size)
    }

    @Test fun refusesNonKml() {
        try { Kml.parseAny("hello".toByteArray()); fail() } catch (e: KmlException) { assertTrue(e.message!!.isNotEmpty()) }
        try { Kml.parse("<html><body/></html>".toByteArray()); fail() } catch (e: KmlException) { assertTrue(e.message!!.contains("KML")) }
    }

    @Test fun refusesExternalEntities() {
        val evil = """<?xml version="1.0"?><!DOCTYPE kml [<!ENTITY x SYSTEM "file:///etc/passwd">]><kml><Placemark><name>&x;</name><Point><coordinates>1,2</coordinates></Point></Placemark></kml>"""
        try { val d = Kml.parse(evil.toByteArray()); assertTrue(d.placemarks.none { it.name.contains("root") }) } catch (e: KmlException) { /* refused: fine */ }
    }

    @Test fun skipsBadCoordinates() {
        assertEquals(1, Kml.parseCoordinates("-120,38 500,38 abc -121,95").size)
    }
}
