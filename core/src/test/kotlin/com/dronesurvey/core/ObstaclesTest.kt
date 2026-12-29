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
        val l = Obstacles.lines(DroneModel.MAVIC_AIR_2, scan, 1.4, true, now)
        assertEquals("Front: 13 ft, a little right of the nose", l[0])
        assertEquals("Back: nothing within 77 ft", l[1])
        assertTrue(l[2].startsWith("Down: 5 ft"))
        assertTrue(l.last().contains("up, left and right"))
        assertEquals("Front: the last reading is old", Obstacles.lines(DroneModel.MAVIC_AIR_2, scan, null, true, now + 5_000)[0])
        val mini = Obstacles.lines(DroneModel.MINI_2, null, null, true, now)
        assertEquals(2, mini.size)
        assertTrue(mini[0].startsWith("Down: nothing within 26 ft"))
        assertTrue(mini[1].contains("no forward, backward or side"))
    }

    @Test fun demoTreeIsATraceNotAWall() {
        val s = Obstacles.demo(0.0, 0L) // tree straight ahead, 14 m out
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
        assertEquals(listOf("Front 72 ft · Back 77 ft", "Down 26 ft"), Obstacles.cardLines(DroneModel.MAVIC_AIR_2, scan, 7.9, now))
        assertEquals(listOf("Front – · Back –", "Down –"), Obstacles.cardLines(DroneModel.MAVIC_AIR_2, scan, null, now + 5_000))
        assertEquals(listOf("Down 5 ft"), Obstacles.cardLines(DroneModel.MINI_2, null, 1.4, now))
    }

    @Test fun sides() {
        assertEquals("straight ahead", Obstacles.side(2.0))
        assertEquals("ahead, to the left", Obstacles.side(330.0))
        assertEquals("straight behind", Obstacles.side(181.0))
        assertEquals("behind, a little to the right", Obstacles.side(170.0))
    }
}
