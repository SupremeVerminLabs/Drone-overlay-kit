package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CockpitTest {
    private val live = Telemetry(
        connected = true, stateFresh = true, model = DroneModel.MAVIC_AIR_2, heightM = 36.0, aircraftYawDeg = 72.0,
        aircraftPitchDeg = 3.0, aircraftRollDeg = -8.0, velN = 3.0, velE = 4.0, velD = -0.5,
    )

    @Test fun liveTelemetryGivesEveryInstrument() {
        val r = Cockpit.readings(live, 100)
        assertEquals(PfdState.TRACKING, r.state)
        assertEquals(3.0, r.pitchDeg!!, 1e-9); assertEquals(-8.0, r.rollDeg!!, 1e-9)
        assertEquals(72.0, r.headingDeg!!, 1e-9); assertEquals(5.0, r.speedMs!!, 1e-9)
        assertEquals(0.5, r.climbMs!!, 1e-9); assertEquals(36.0, r.heightM!!, 1e-9)
    }

    @Test fun staleOrUnlinkedDataDrawsNothing() {
        assertEquals(PfdState.NONE, Cockpit.readings(live, SurveyClips.FRESH_MS + 1).state)
        assertEquals(PfdState.NONE, Cockpit.readings(live, null).state)
        assertEquals(PfdState.NONE, Cockpit.readings(live.copy(stateFresh = false), 0).state)
        assertEquals(PfdState.NONE, Cockpit.readings(live.copy(connected = false), 0).state)
    }

    @Test fun missingAttitudeIsNeverDrawnLevel() {
        // no roll: no horizon at all, the rest still shows
        val r = Cockpit.readings(live.copy(aircraftRollDeg = null), 0)
        assertFalse(r.attitude); assertNull(r.pitchDeg); assertNull(r.rollDeg)
        assertEquals(PfdState.DEGRADED, r.state)
        assertEquals(72.0, r.headingDeg!!, 1e-9)
        assertFalse(Cockpit.readings(live.copy(aircraftPitchDeg = Double.NaN), 0).attitude)
        assertFalse(Cockpit.readings(live.copy(aircraftPitchDeg = 120.0), 0).attitude)
        assertNull(Cockpit.readings(live.copy(heightM = null), 0).heightM)
        assertNull(Cockpit.readings(live.copy(aircraftYawDeg = null), 0).headingDeg)
    }

    @Test fun headingTapeCrossesNorthTheShortWay() {
        val m = Cockpit.headingMarks(355.0)
        assertEquals(listOf(330, 340, 350, 0, 10, 20), m.map { it.first })
        assertEquals(5.0 / 30.0, m.first { it.first == 0 }.second, 1e-9)
        assertEquals(-5.0 / 30.0, m.first { it.first == 350 }.second, 1e-9)
        assertTrue(m.all { it.second in -1.0..1.0 })
        assertEquals("072°", Cockpit.headingText(72.2)); assertEquals("000°", Cockpit.headingText(359.7))
    }

    @Test fun tapesAndPitchMarks() {
        val t = Cockpit.tapeMarks(118.0, 25.0, 10.0)
        assertEquals(listOf(100.0, 110.0, 120.0, 130.0, 140.0), t.map { it.first })
        assertEquals(0.08, t.first { it.first == 120.0 }.second, 1e-9)
        assertTrue(Cockpit.tapeMarks(Double.NaN, 25.0, 10.0).isEmpty())
        assertEquals(listOf(-15, -10, -5, 5, 10, 15, 20), Cockpit.pitchMarks(3.0))
        assertEquals("+3° pitch", Cockpit.pitchText(3.2)); assertEquals("level", Cockpit.pitchText(-0.3))
        assertEquals("8.2", Cockpit.mphValue(8.2 / 2.23694)); assertEquals("118", Cockpit.ftValue(118 / 3.28084))
    }

    @Test fun proximityMini2IsUnsupportedWithNoBands() {
        val v = Proximity.of(DroneModel.MINI_2, null, true, 1_000)
        assertEquals(ProximityState.UNSUPPORTED, v.state)
        assertFalse(v.showBands); assertTrue(v.sectors.isEmpty())
        assertEquals("No sensing", v.headline); assertEquals("Unsupported", v.detail)
        assertEquals(ProximityState.UNSUPPORTED, Proximity.of(DroneModel.OTHER, null, true, 1_000).state)
    }

    @Test fun proximityWithoutReadingsNeverReadsClear() {
        assertEquals(ProximityState.NO_DATA, Proximity.of(DroneModel.MAVIC_AIR_2, null, true, 1_000).state)
        assertEquals(ProximityState.NO_DATA, Proximity.of(DroneModel.MAVIC_AIR_2, null, false, 1_000).state)
        val old = Obstacles.demo(0.0, 1_000)
        val stale = Proximity.of(DroneModel.MAVIC_AIR_2, old, true, 1_000 + Obstacles.STALE_MS + 1)
        assertEquals(ProximityState.STALE, stale.state)
        assertTrue(stale.sectors.all { it.nearestM == null && it.hits.isEmpty() })
    }

    @Test fun proximityFreshReadingsAndPartialCover() {
        val scan = Obstacles.demo(0.0, 1_000)
        val v = Proximity.of(DroneModel.MAVIC_AIR_2, scan, true, 1_500)
        assertEquals(ProximityState.ACTIVE, v.state)
        assertEquals("Front and back only", v.detail)
        val front = v.sectors.first { it.sensor.dir == SensorDir.FRONT }
        assertEquals(SensorState.FRESH, front.state)
        assertTrue(front.nearestM!! in 3.0..15.0)
        assertTrue(front.hits.isNotEmpty() && front.hits.all { front.sensor.sees(it.first) })
        assertTrue(v.headline.endsWith("front"))
        // only the front sensor reported
        val frontOnly = scan.copy(sensorAtMs = mapOf(SensorDir.FRONT to 1_000L))
        val p = Proximity.of(DroneModel.MAVIC_AIR_2, frontOnly, true, 1_500)
        assertEquals(ProximityState.PARTIAL, p.state)
        assertEquals("Back: no reading", p.detail)
        assertNull(p.sectors.first { it.sensor.dir == SensorDir.BACK }.nearestM)
    }

    // ---------------------------------------------------------------- the stop slot

    @Test fun stopSlotForEveryCombination() {
        val tf = listOf(false, true)
        var n = 0
        for (auto in tf) for (quick in tf) for (landing in tf) for (home in tf) for (linked in tf) {
            // written as a table of its own, not the same "when" again
            val want = if (auto || quick) StopKind.AUTOMATION else if (!linked) null else mapOf(
                (false to false) to null, (true to false) to StopKind.LANDING, (false to true) to StopKind.RETURN, 
                // a return home coming down reports both: ending the return is what stops it
                (true to true) to StopKind.RETURN,
            )[landing to home]
            assertEquals("auto=$auto quick=$quick landing=$landing home=$home linked=$linked", want, StopSlots.of(auto, quick, landing, home, linked))
            n++
        }
        assertEquals(32, n)
    }

    @Test fun stopSlotKeepsAutomationBetweenLegsAndWithoutALink() {
        // waiting at a spot of a one-tap mission: no stick command is out, but the next leg starts by itself
        assertEquals(StopKind.AUTOMATION, StopSlots.of(automationStop = false, quickRunning = true, landing = false, goingHome = false, connected = true))
        // its own take-off or a landing report doesn't turn the button into another command
        assertEquals(StopKind.AUTOMATION, StopSlots.of(automationStop = false, quickRunning = true, landing = true, goingHome = true, connected = true))
        // control unconfirmed after the link dropped: still there to press
        assertEquals(StopKind.AUTOMATION, StopSlots.of(automationStop = true, quickRunning = false, landing = false, goingHome = false, connected = false))
        // a landing or return last seen before the link dropped can't be cancelled from here
        assertNull(StopSlots.of(automationStop = false, quickRunning = false, landing = true, goingHome = true, connected = false))
        assertNull(StopSlots.of(automationStop = false, quickRunning = false, landing = false, goingHome = false, connected = true))
    }
}
