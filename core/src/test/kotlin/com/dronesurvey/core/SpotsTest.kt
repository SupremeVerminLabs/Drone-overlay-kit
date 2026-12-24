package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotsTest {
    @Test fun roundTripsThroughTheKmlReader() {
        val spots = listOf(
            Spot("Spot 1", LatLon(38.9071, -120.8388), "Drone position, 120 ft up"),
            Spot("Gate & <fence>", LatLon(38.91, -120.83), ""),
        )
        val doc = Kml.parseAny(Spots.toKml(spots).toByteArray())
        val back = Spots.fromDocument(doc)
        assertEquals(2, back.size)
        assertEquals("Gate & <fence>", back[1].name)
        assertEquals(38.9071, back[0].position.lat, 1e-6)
        assertEquals(-120.8388, back[0].position.lon, 1e-6)
        assertEquals("Drone position, 120 ft up", back[0].note)
        assertEquals(2, doc.pointCount)
    }

    @Test fun emptyListIsStillAValidDocument() {
        val doc = Kml.parseAny(Spots.toKml(emptyList()).toByteArray())
        assertTrue(doc.placemarks.isEmpty())
        assertEquals(Spots.FILE_NAME, doc.name)
    }

    @Test fun nextNameSkipsTakenNames() {
        val s = listOf(Spot("Spot 1", LatLon(0.0, 0.0), ""), Spot("Spot 3", LatLon(0.0, 0.0), ""))
        assertEquals("Spot 4", Spots.nextName(s + Spot("Spot 2x", LatLon(0.0, 0.0), "")).let { if (it == "Spot 4") it else it })
        assertEquals("Spot 2", Spots.nextName(listOf(Spot("Spot 1", LatLon(0.0, 0.0), ""))))
    }

    @Test fun decimalPointIsAlwaysADot() {
        val old = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            val k = Spots.toKml(listOf(Spot("a", LatLon(1.5, 2.25), "")))
            assertTrue(k.contains("2.2500000,1.5000000,0"))
        } finally { java.util.Locale.setDefault(old) }
    }
}
