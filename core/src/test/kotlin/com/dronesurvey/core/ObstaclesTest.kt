package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObstaclesTest {
    private val air2 = Obstacles.sensors(DroneModel.MAVIC_AIR_2)
    private val front = air2.first { it.dir == SensorDir.FRONT }
    private val back = air2.first { it.dir == SensorDir.BACK }

    @Test fun sensorLayouts() {
        assertEquals(listOf(SensorDir.FRONT, SensorDir.BACK, SensorDir.DOWN), air2.map { it.dir })
        assertEquals(listOf(SensorDir.DOWN), Obstacles.sensors(DroneModel.MINI_2).map { it.dir })
        assertTrue(Obstacles.sensors(DroneModel.OTHER).isEmpty())
        assertTrue(front.sees(35.0) && front.sees(-35.0) && !front.sees(40.0))
        assertTrue(back.sees(180.0) && back.sees(152.0) && !back.sees(140.0))
    }

    @Test fun perceptionMillimetresAndNone() {
        val mm = IntArray(360) { Obstacles.PERCEPTION_NONE_MM }.also { it[0] = 6200; it[10] = 0; it[180] = 15000; it[350] = 2500 }
        val s = Obstacles.fromPerception(mm, 1f, 5L)!!
        assertEquals(6.2, s.at(0.0)!!, 1e-9)
        assertNull(s.at(10.0))
        assertNull(s.at(90.0))
        assertEquals(2.5, Obstacles.nearest(s, front)!!.second, 1e-9)
        assertEquals(350.0, Obstacles.nearest(s, front)!!.first, 1e-9)
        assertEquals(15.0, Obstacles.nearest(s, back)!!.second, 1e-9)
        assertNull(Obstacles.fromPerception(IntArray(0), 1f, 0L))
        assertNull(Obstacles.fromPerception(mm, 0f, 0L))
    }

    @Test fun sectorsSpreadLeftToRightAndKeepTheOtherSensor() {
        // four front sectors: far left 10 m, left 5, right nothing, far right 2
        val f = Obstacles.fromSectors(null, front, listOf(10.0, 5.0, null, 2.0), 1L)
        assertEquals(10.0, f.at(-30.0)!!, 1e-9)
        assertEquals(5.0, f.at(-5.0)!!, 1e-9)
        assertNull(f.at(5.0))
        assertEquals(2.0, f.at(30.0)!!, 1e-9)
        assertNull(f.at(90.0))
        // back sensor: its left is the drone's right (bearings below 180 first)
        val both = Obstacles.fromSectors(f, back, listOf(3.0, 8.0), 2L)
        assertEquals(3.0, both.at(160.0)!!, 1e-9)
        assertEquals(8.0, both.at(200.0)!!, 1e-9)
        assertEquals(2.0, both.at(30.0)!!, 1e-9)
        // readings beyond DJI's furthest detection are noise
        assertNull(Obstacles.fromSectors(null, front, listOf(100.0), 3L).at(0.0))
    }

    @Test fun linesAreHonestAboutWhatIsSensed() {
        val now = 10_000L
        val scan = Obstacles.fromPerception(IntArray(360) { if (it == 12) 4000 else Obstacles.PERCEPTION_NONE_MM }, 1f, now - 100)
        val l = Obstacles.lines(DroneModel.MAVIC_AIR_2, scan, 1.4, DownTof.IN_USE, now - 50, now)
        assertEquals("Front: 13 ft, a little right of the nose", l[0])
        assertEquals("Back: nothing within 77 ft", l[1])
        assertTrue(l[2].startsWith("Down: 5 ft"))
        assertTrue(l.any { it.contains("up, left and right") })
        // the perception data's left and right aren't checked on a real Air 2 yet (FLIGHT_TESTS.md O3)
        assertEquals(Obstacles.sidesNote(scan), l.last())
        assertTrue(l.last().contains("Left and right aren't confirmed"))
        val old = Obstacles.lines(DroneModel.MAVIC_AIR_2, scan, 1.4, DownTof.IN_USE, now - 50, now + 5_000)
        assertEquals("Front: no recent reading", old[0])
        assertEquals("Down: no recent reading", old[2])
        val mini = Obstacles.lines(DroneModel.MINI_2, null, null, null, null, now)
        assertEquals(2, mini.size)
        assertEquals("Down: no reading from the drone yet", mini[0])
        assertTrue(mini[1].contains("no forward, backward or side"))
    }

    @Test fun aSensorThatNeverReportedIsNotClear() {
        val now = 10_000L
        // sectors: only the front sensor reported (nothing seen); the back never did
        val f = Obstacles.fromSectors(null, front, listOf(null, null, null, null), now)
        assertEquals(SensorState.FRESH, Obstacles.state(f, front, now))
        assertEquals(SensorState.NO_READING, Obstacles.state(f, back, now))
        val l = Obstacles.lines(DroneModel.MAVIC_AIR_2, f, null, null, null, now)
        assertEquals("Front: nothing within 72 ft", l[0])
        assertEquals("Back: no reading from the drone yet", l[1])
        assertEquals(listOf("Front >72 ft · Back –", "Down –"), Obstacles.cardLines(DroneModel.MAVIC_AIR_2, f, null, null, null, now))
        // the back reports later: both now count, each with its own time
        val both = Obstacles.fromSectors(f, back, listOf(null, null), now + 1_500)
        assertEquals(SensorState.OLD, Obstacles.state(both, front, now + 3_000))
        assertEquals(SensorState.FRESH, Obstacles.state(both, back, now + 3_000))
        // an empty sector list is no report
        assertEquals(SensorState.NO_READING, Obstacles.state(Obstacles.fromSectors(null, back, emptyList(), now), back, now))
        // a scan with no per-sensor times (no source said which views it covered) is no reading for every sensor
        val bare = ObstacleScan(List(360) { null }, 1.0, ObstacleSource.SECTORS, now)
        assertEquals("Front: no reading from the drone yet", Obstacles.lines(DroneModel.MAVIC_AIR_2, bare, null, null, null, now)[0])
    }

    @Test fun perceptionOnlyCoversTheBearingsItSent() {
        val now = 10_000L
        // only the first 90 degrees sent: the front view (-35..35) is mostly missing, the back entirely
        val part = Obstacles.fromPerception(IntArray(90) { Obstacles.PERCEPTION_NONE_MM }, 1f, now)!!
        assertNull(part.at(200.0))
        assertEquals(SensorState.NO_READING, Obstacles.state(part, back, now))
        assertEquals(SensorState.NO_READING, Obstacles.state(part, front, now))
        // the full circle, but the back half sent as 0 (no value): front covered, back not
        val halfEmpty = Obstacles.fromPerception(IntArray(360) { if (it in 90..270) 0 else Obstacles.PERCEPTION_NONE_MM }, 1f, now)!!
        assertEquals(SensorState.FRESH, Obstacles.state(halfEmpty, front, now))
        assertEquals(SensorState.NO_READING, Obstacles.state(halfEmpty, back, now))
        assertEquals("Back: no reading from the drone yet", Obstacles.lines(DroneModel.MAVIC_AIR_2, halfEmpty, null, null, null, now)[1])
    }

    @Test fun downSensorErrorOrNotInUseIsNotClear() {
        val now = 10_000L
        val notUsed = Obstacles.lines(DroneModel.MINI_2, null, null, DownTof.NOT_IN_USE, now, now)
        assertEquals("Down: sensor not in use, no reading", notUsed[0])
        val error = Obstacles.lines(DroneModel.MINI_2, null, 2.0, DownTof.ERROR, now, now)
        assertEquals("Down: sensor error, no reading", error[0])
        assertEquals(listOf("Down –"), Obstacles.cardLines(DroneModel.MINI_2, null, null, DownTof.NOT_IN_USE, now, now))
        assertEquals(listOf("Down error"), Obstacles.cardLines(DroneModel.MINI_2, null, 2.0, DownTof.ERROR, now, now))
        assertNull(Obstacles.downReading(2.0, DownTof.ERROR, now, now))
        assertNull(Obstacles.downReading(2.0, DownTof.NOT_IN_USE, now, now))
        assertNull(Obstacles.downReading(2.0, DownTof.IN_USE, now - 5_000, now))
        assertEquals(2.0, Obstacles.downReading(2.0, DownTof.IN_USE, now, now)!!, 1e-9)
        assertTrue(error.none { it.contains("nothing within") } && notUsed.none { it.contains("nothing within") })
    }

    @Test fun demoTreeIsATraceNotAWall() {
        val s = Obstacles.demo(0.0, 0L) // tree straight ahead, 14 m out
        assertEquals(SensorState.FRESH, Obstacles.state(s, front, 0L))
        assertEquals(SensorState.FRESH, Obstacles.state(s, back, 0L))
        val hits = s.hits().filter { front.sees(it.first) }
        assertTrue(hits.size in 3..8)
        assertEquals(13.4, hits.minOf { it.second }, 0.05)
        assertEquals(15.0, s.at(180.0)!!, 1e-9)
        assertNull(s.at(90.0))
        assertNotNull(Obstacles.ray(0.0, 1.0, 0.0, 5.0, 0.5))
        assertNull(Obstacles.ray(0.0, -1.0, 0.0, 5.0, 0.5))
    }

    @Test fun orbitPutsTheNoseAwayAndUpIsUp() {
        val o = Orbit(0.0, 30.0)
        val nose = o.project(0.0, 1.0, 0.0); val tail = o.project(0.0, -1.0, 0.0); val top = o.project(0.0, 0.0, 1.0)
        assertTrue(nose.third > tail.third)
        assertTrue(top.second < 0)
        assertTrue(o.project(1.0, 0.0, 0.0).first > 0)
    }

    @Test fun cardLinesInFeet() {
        val now = 10_000L
        val scan = Obstacles.fromPerception(IntArray(360) { if (it == 0) 22_000 else if (it == 180) 23_500 else Obstacles.PERCEPTION_NONE_MM }, 1f, now)
        assertEquals(listOf("Front 72 ft · Back 77 ft", "Down 26 ft"), Obstacles.cardLines(DroneModel.MAVIC_AIR_2, scan, 7.9, DownTof.IN_USE, now, now))
        // old readings are no reading ("–"), not clear
        assertEquals(listOf("Front – · Back –", "Down –"), Obstacles.cardLines(DroneModel.MAVIC_AIR_2, scan, 7.9, DownTof.IN_USE, now, now + 5_000))
        assertEquals(listOf("Down 5 ft"), Obstacles.cardLines(DroneModel.MINI_2, null, 1.4, DownTof.IN_USE, now, now))
        // fresh and nothing seen: ">" the sensor's range
        val clear = Obstacles.fromPerception(IntArray(360) { Obstacles.PERCEPTION_NONE_MM }, 1f, now)
        assertEquals("Front >72 ft · Back >77 ft", Obstacles.cardLines(DroneModel.MAVIC_AIR_2, clear, null, null, null, now)[0])
    }

    @Test fun sides() {
        assertEquals("straight ahead", Obstacles.side(2.0))
        assertEquals("ahead, to the left", Obstacles.side(330.0))
        assertEquals("straight behind", Obstacles.side(181.0))
        assertEquals("behind, a little to the right", Obstacles.side(170.0))
    }
}
