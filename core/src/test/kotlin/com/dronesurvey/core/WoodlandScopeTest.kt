package com.dronesurvey.core

import org.junit.Assert.*
import org.junit.Test

class WoodlandScopeTest {
    private val origin = LatLon(40.0,-105.0)
    private val t = Telemetry(connected=true,stateFresh=true,position=origin,aircraftYawDeg=355.0,
        velE=3.0,velN=0.0,homeSet=true,home=Geo.destination(origin,5.0,50.0),gpsLevel=4,
        aircraftPitchDeg=7.0,aircraftRollDeg=-13.0,gimbalPitchDeg=-90.0,gimbalRollDeg=0.0)
    @Test fun motionIsRelativeToNoseAndRollAndHidesOutOfScale() {
        val straight = t.copy(aircraftYawDeg=90.0,aircraftPitchDeg=0.0,aircraftRollDeg=0.0)
        val a = AirReadings.of(straight, 0)!!
        assertEquals(0.0,a.motionMarker()!!.first,.0001)
        assertEquals(0.0,a.motionMarker()!!.second,.0001)
        assertEquals(-.2,a.copy(climbAngle=10.0).motionMarker()!!.second,.0001)
        assertEquals(-.2,a.copy(heading=80.0,bank=90.0).motionMarker()!!.second,.0001)
        assertEquals(.04,a.copy(track=1.0,heading=359.0).motionMarker()!!.first,.0001)
        assertNull(AirReadings.of(t,20)!!.motionMarker())
        assertNull(AirReadings.of(straight.copy(velE=.3),20)!!.motionMarker())
        assertNull(AirReadings.of(straight.copy(gpsLevel=0),20)!!.motionMarker())
    }
    @Test fun attitudeNotGimbal() {
        val a=AirReadings.of(t,20)!!
        assertEquals(7.0,a.pitch!!,.001)
        assertEquals(-13.0,a.bank!!,.001)
        assertEquals(90.0,a.track!!,.001)
        assertEquals(10.0,a.homeOffset!!,.001)
    }
    @Test fun hidesStaleAndInvalidData() {
        assertNull(AirReadings.of(t,null))
        assertNull(AirReadings.of(t,1501))
        assertNull(AirReadings.of(t.copy(stateFresh=false),20))
        assertNull(AirReadings.of(t.copy(connected=false),20))
        val a=AirReadings.of(t.copy(aircraftRollDeg=Double.NaN,aircraftPitchDeg=null,gpsLevel=1),20)!!
        assertNull(a.bank); assertNull(a.pitch); assertNull(a.position); assertNull(a.track); assertNull(a.homeOffset)
        assertNull(AirReadings.of(t.copy(velE=.01,homeSet=false),10)!!.track)
        assertNull(AirReadings.of(t.copy(homeSet=false),10)!!.homeOffset)
    }
    @Test fun eastFacingGrid() {
        val g=WoodlandScope.sample(origin,90.0,2.0){30.0}
        assertEquals(100,g.coverage)
        assertEquals(0.0,Geo.distanceM(origin,g.position(24,24)),.001)
        assertEquals(48.0,Geo.distanceM(origin,g.position(24,0)),.002)
        assertEquals(90.0,Geo.bearingDeg(origin,g.position(24,0)),.002)
        assertEquals(180.0,Geo.bearingDeg(origin,g.position(48,24)),.002)
    }
    @Test fun slopeRemovedAndAnomaliesKeepSign() {
        for(depth in listOf(-1.5,0.0,2.5)) {
            val g=WoodlandScope.sample(origin,0.0,1.0) { p ->
                val (e,n)=Geo.toEastNorth(origin,p)
                100+.2*e-.3*n+if(kotlin.math.abs(e)<.1 && kotlin.math.abs(n-12)<.1)depth else 0.0
            }
            assertEquals(depth,g.reliefM(24,12)!!,.001)
            assertEquals(24 to 12,g.pick(.5,.5))
            assertEquals(12.0,Geo.distanceM(origin,g.position(24,12)),.001)
        }
    }
    @Test fun gapsAndBoundsAreNotFeatures() {
        val g=WoodlandScope.sample(origin,0.0,1.0){ p -> if(Geo.toEastNorth(origin,p).first>2.5) Double.NaN else 25.0 }
        assertTrue(g.coverage in 40..60)
        assertNull(g.pick(.5,.5)); assertNull(g.pick(-.5,.5)); assertNull(g.pick(.1,.01))
        assertNull(g.z(49,0));assertNull(g.z(0,-1))
        assertEquals(0,WoodlandScope.sample(origin,0.0,1.0){null}.coverage)
    }
    @Test fun rejectOldGridWhenTurningOrMoving() {
        val g=WoodlandScope.sample(origin,2.0,1.0){0.0}
        assertTrue(g.current(AirReadings.of(t,10)))
        assertFalse(g.current(AirReadings.of(t.copy(aircraftYawDeg=12.0),10)))
        assertFalse(g.current(AirReadings.of(t.copy(position=Geo.destination(origin,0.0,7.0)),10)))
        assertFalse(g.current(null))
    }
}
