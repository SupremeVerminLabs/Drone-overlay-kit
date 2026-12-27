package com.dronesurvey.core
import org.junit.Assert.*
import org.junit.Test
class FieldShapesTest {
    val home=LatLon(39.0,-120.0)
    val draft=FieldDraft(mode=FieldMode.WAYPOINTS,center=home,takeoff=home,waypoints=listOf(FieldPoint(home),FieldPoint(Geo.destination(home,90.0,50.0))))
    fun make(kind:String)=FieldShapes.preview(draft,kind,180,2,50.0,60.0,30.0,3,-30.0,0)
    @Test fun shapes() {
        val spiral=make("Spiral").waypoints
        assertEquals(60.0,spiral.last().aglM!!,0.001)
        assertEquals(50.0,Geo.distanceM(home,spiral.last().position),0.01)
        assertTrue(make("Corridor").waypoints.size>=6)
        assertEquals(10,make("Panorama").waypoints.size)
        assertEquals(270.0,make("Face point").waypoints.last().headingDeg!!,0.1)
        val facing = FieldPlanner.build(make("Face point")).mission!!
        assertEquals("Target 1",MissionFormat.parse(MissionFormat.write(facing)).pois.single().name)
        val pano = FieldPlanner.build(make("Panorama")).mission!!
        assertEquals(8,MissionFormat.parse(MissionFormat.write(pano)).route.count { it.pano!=null })
        assertEquals(2,draft.waypoints.size)
    }
}
