package com.dronesurvey.core

import kotlin.math.ceil

/** Geometry only. Every conversion goes back through FieldPlanner and its normal checks. */
object FieldShapes {
    fun preview(d: FieldDraft, kind: String, arc: Int, laps: Int, endRadius: Double,
                endHeight: Double, width: Double, passes: Int?, tilt: Double, target: Int): FieldDraft {
        val source = d.waypoints.map { it.position }.ifEmpty { d.points }
        fun point(p: LatLon, heading: Double? = null, pitch: Double = d.gimbalPitchDeg, height: Double = d.aglM) =
            FieldPoint(p, height, heading?.let(Geo::norm360), pitch)
        val result = when (kind) {
            "Spiral" -> {
                val pin = requireNotNull(d.center) { "Set an orbit pin first." }
                require(arc in 30..360 && laps in 1..10 && endRadius in 5.0..500.0 && endHeight in 5.0..120.0)
                val n = ceil(d.orbitPhotos * arc / 360.0).toInt().coerceAtLeast(1)
                require(n * laps + 1 <= MissionFormat.MAX_WAYPOINTS) { "More than 2,000 spots." }
                val start = d.startAngleDeg ?: d.takeoff?.let { Geo.bearingDeg(pin,it) } ?: 0.0
                (0..n*laps).map { i ->
                    val fraction = i.toDouble() / (n*laps)
                    val along = if (arc < 360 && (i/n)%2 == 1) n-i%n else i%n
                    val angle = start + (if (d.clockwise) 1 else -1) * arc * along.toDouble()/n
                    val r = d.radiusM + (endRadius-d.radiusM)*fraction
                    val h = d.aglM + (endHeight-d.aglM)*fraction
                    point(Geo.destination(pin,angle,r), angle+180,
                        if (d.autoGimbal) FieldPlanner.orbitGimbalDeg(h,d.targetHeightM,r) else d.gimbalPitchDeg,h)
                }
            }
            "Corridor" -> {
                require(source.size >= 2) { "Draw a line or import one KML line." }
                val (along, across) = FieldPlanner.spacingM(d)
                require(width > 0 && along > 0 && across > 0)
                val count = passes ?: (ceil(width/across).toInt()+1)
                require(count in 1..100 && count*source.size <= MissionFormat.MAX_WAYPOINTS) { "Too many passes or points." }
                buildList {
                    repeat(count) { pass ->
                        val offset = (pass-(count-1)/2.0) * (if (passes == null) width/(count-1) else across)
                        val line = source.mapIndexed { i,p ->
                            val bearing = Geo.bearingDeg(source[maxOf(0,i-1)],source[minOf(source.lastIndex,i+1)])
                            Geo.destination(p,bearing+90,offset)
                        }.let { if(pass%2==0) it else it.reversed() }
                        add(point(line.first()))
                        for ((a,b) in line.zipWithNext()) {
                            val length = Geo.distanceM(a,b)
                            val steps = ceil(length/along).toInt().coerceAtLeast(1)
                            require(steps <= MissionFormat.MAX_WAYPOINTS-size) { "More than 2,000 spots." }
                            for (i in 1..steps) add(point(Geo.destination(a, Geo.bearingDeg(a,b), length*i/steps)))
                        }
                    }
                }
            }
            "Panorama" -> {
                require(target in d.waypoints.indices) { "Add a spot first." }
                d.waypoints.flatMapIndexed { i,w ->
                    if(i!=target) listOf(w) else listOf(w) + (0 until 8).map { shot ->
                        w.copy(headingDeg=shot*45.0,gimbalPitchDeg=tilt,photo=true,hoverS=0.0,
                            target=null,pano=MissionPano("field-${source.size}-$target",shot+1,8))
                    }
                }
            }
            else -> {
                require(target in d.waypoints.indices && d.waypoints.size>1) { "Add a target and another spot." }
                val pin = source[target]
                val poi = MissionPoi("field-target", "Target ${target+1}", pin, null, d.targetHeightM)
                d.waypoints.mapIndexed { i,w ->
                    if (i==target || w.pano!=null || w.position==pin) w.copy(target=null) else w.copy(target=poi,headingDeg=Geo.bearingDeg(w.position,pin),
                        gimbalPitchDeg=FieldPlanner.orbitGimbalDeg(w.aglM ?: d.aglM,d.targetHeightM,Geo.distanceM(w.position,pin)))
                }
            }
        }
        require(result.size <= MissionFormat.MAX_WAYPOINTS) { "More than 2,000 spots." }
        return d.copy(mode=FieldMode.WAYPOINTS,waypoints=result,points=emptyList(),center=null)
    }
}
