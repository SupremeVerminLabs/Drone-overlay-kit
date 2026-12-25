package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AirportsTest {
    private val data = Airports.parse(sequenceOf(
        "#source=OurAirports (ourairports.com), public domain",
        "#date=2026-12-25",
        "KSMF\tL\t38.69540\t-121.59100\t27\tUS\tSacramento International Airport",
        "KPVF\tS\t38.72420\t-120.75300\t2253\tUS\tPlacerville Airport",
        "CA99\tH\t38.90500\t-120.80000\t\tUS\tSome Heliport",
        "BAD\tX\t1\t2\t3\tUS\tUnknown kind",
        "TOOFEW\tS\t1",
    ).asSequence())
    private val georgetown = LatLon(38.9068, -120.8385)

    @Test fun parsesHeaderAndRowsAndSkipsBadOnes() {
        assertEquals("2026-12-25", data.date)
        assertTrue(data.source.startsWith("OurAirports"))
        assertEquals(3, data.airports.size)
        assertEquals(27 * 0.3048, data.airports[0].elevationM!!, 1e-6)
        assertNull(data.airports[2].elevationM)          // blank elevation stays unknown, not 0
    }

    @Test fun regionKeepsOnlyNearbyButCountsAll() {
        val lines = sequenceOf(
            "#date=2026-12-25",
            "KSMF\tL\t38.69540\t-121.59100\t27\tUS\tSacramento International Airport",
            "KPVF\tS\t38.72420\t-120.75330\t2253\tUS\tPlacerville Airport",
            "EGLL\tL\t51.47060\t-0.46194\t83\tGB\tLondon Heathrow Airport",
        )
        val d = Airports.parse(lines, LatLon(38.9, -120.8), 150_000.0)
        assertEquals(3, d.total)
        assertEquals(listOf("KSMF", "KPVF"), d.airports.map { it.ident })
    }

    @Test fun nearbyUsesEachKindsRangeNearestFirst() {
        val n = Airports.nearby(data.airports, georgetown)
        // the heliport is 3.3 km away (inside 5 km), Placerville about 21 km (outside a small airport's 15 km),
        // Sacramento about 80 km (outside 40 km)
        assertEquals(listOf("CA99"), n.map { it.airport.ident })
        val far = Airports.nearby(data.airports, LatLon(38.75, -120.80))
        assertEquals("KPVF", far.first().airport.ident)
        assertTrue(far.first().distanceM < 15_000)
    }

    @Test fun bearingIsFromTheOrigin() {
        val n = Airports.nearby(data.airports, LatLon(38.69540, -121.80))   // due west of KSMF
        assertEquals(90.0, n.first { it.airport.ident == "KSMF" }.bearingDeg, 1.0)
    }

    @Test fun pinHeightKnownOnlyWithElevationAndHomeGround() {
        val n = Airports.nearby(data.airports, LatLon(38.75, -120.80)) + Airports.nearby(data.airports, georgetown)
        val pins = Airports.arPins(n, homeGroundM = 800.0, cameraHeightAboveHomeM = 50.0)
        val pvf = pins.first { it.name.startsWith("KPVF") }
        assertTrue(pvf.heightKnown); assertEquals(2253 * 0.3048 - 800.0, pvf.heightAboveHomeM, 1e-6)
        val heli = pins.first { it.name.startsWith("CA99") }
        assertFalse(heli.heightKnown); assertEquals(50.0, heli.heightAboveHomeM, 1e-9)   // on the horizon, direction only
        assertTrue(Airports.isAirportPin(heli))
        // no camera height either: no pin rather than a guess
        assertTrue(Airports.arPins(n, null, null).isEmpty())
    }
}
