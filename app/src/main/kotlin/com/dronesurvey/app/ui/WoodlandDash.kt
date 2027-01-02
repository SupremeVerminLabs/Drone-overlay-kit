package com.dronesurvey.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.dronesurvey.app.AppState
import com.dronesurvey.core.*
import kotlinx.coroutines.*
import kotlin.math.*

private fun bearing(d: Double?) = d?.takeIf { it.isFinite() }?.let { "%03d°".format(Geo.norm360(it).roundToInt()%360) } ?: "—"

internal fun capacity(cam: CameraState, photo: Boolean): String {
    val s = cam.storage?.takeIf { cam.linked } ?: return "—"
    if (s.problem != null) return "Check media"
    if (!s.inserted) return "No media"
    return if (photo) s.photosLeft?.takeIf { it >= 0 }?.let { "$it shots" } ?: "—"
        else s.videoSecLeft?.takeIf { it >= 0 }?.let { Units.clock(it) + " left" } ?: "—"
}

@Composable
internal fun FlightDetails(modifier: Modifier, t: Telemetry, cam: CameraState, onCamera: () -> Unit,
                           onLayers: () -> Unit, onSpots: () -> Unit, onClose: () -> Unit, overlays: OverlayControls? = null) {
    val p = LocalPalette.current
    val live = t.connected && t.stateFresh
    fun pct(n: Int?) = n?.takeIf { it in 0..100 }?.let { "$it%" } ?: "—"
    val name = if (t.connected) t.modelName ?: t.model.label else "Disconnected"
    CenterPanel("Flight status", onClose, modifier, tag = if (live) "DATA" else "NO LIVE DATA") {
        Text(name, color = p.text, fontWeight = FontWeight.Bold)
        Text(when(t.model) {
            DroneModel.MINI_2 -> "Mini 2 · No forward obstacle sensing."
            DroneModel.MINI_SE -> "Mini SE · No forward obstacle sensing."
            DroneModel.MAVIC_AIR_2, DroneModel.AIR_2S, DroneModel.MAVIC_2_PRO, DroneModel.MAVIC_2_ZOOM, DroneModel.PHANTOM_4_PRO_V2 -> "${t.model.short} · Avoidance status unverified. Branches may be missed."
            DroneModel.DEMO -> "Practice flight · Simulated values only."
            else -> "Obstacle sensing unknown."
        }, color = p.caution, fontSize = 13.sp)
        if (live) {
            val home = if (!t.homeSet || t.home?.valid != true) "Unconfirmed" else "Set"
            val time = if (t.flying) Units.clock(t.flightTimeSec) else "—"
            Text("Home $home   ·   Airborne $time   ·   Battery ${pct(t.batteryPct)}", color = p.text, fontSize = 13.sp)
            val eta = t.estimatedHomeSec?.takeIf { t.flying && t.homeSet }?.let(Units::clock) ?: "—"
            Text("DJI return estimate $eta   ·   Battery needed ${pct(t.rthBatteryNeededPct)}", color = p.secondary, fontSize = 13.sp)
            Text("GPS ${t.gpsLevel ?: "—"}/5   ·   ${t.satellites ?: "—"} satellites   ·   Up ${pct(t.uplinkPct)}   Down ${pct(t.downlinkPct)}", color = p.text, fontSize = 13.sp)
        }
        overlays?.radio?.let { Gap(6.dp); RadioLines(it, overlays.on(OverlaySwitch.MAP_WEAK_LINK)) }
        Gap()
        if (live && cam.linked) {
            val ae = when(cam[CamKey.AE_LOCK]) { CamKey.ON -> "AE locked"; CamKey.OFF -> "AE unlocked"; else -> "AE —" }
            val exposure = when(cam[CamKey.EXPOSURE_MODE]) { "PROGRAM" -> "Auto"; "MANUAL" -> "Manual"; else -> "Mode —" }
            val reading = if (cam.live != null || cam[CamKey.EXPOSURE_MODE] != null) CameraBook.readout(cam) else "—"
            PanelRow(DsIcons.Exposure, "$exposure · $ae", reading, onClick = onCamera)
            val storage = cam.storage
            Text(listOfNotNull(storage?.location, storage?.problem ?: capacity(cam, t.cameraMode == CameraMode.PHOTO),
                storage?.remainingMb?.takeIf { it >= 0 }?.let { "$it MB free" }).joinToString(" · "), color = p.text, fontSize = 13.sp)
        }
        PanelRow(DsIcons.Terrain, "Woodland map", "Hillshade, slope and contours", onClick = onLayers)
        PanelRow(DsIcons.Center, "My spots", "Review or export saved leads", onClick = onSpots)
        Text("The cyan ring shows ground-relative motion within the attitude dial. SVS shows saved bare ground, including where trees may stand. Keep visual contact. No obstacle or instrument-flight guidance.", color=p.caution, fontSize=13.sp)
    }
}

@Composable
private fun Attitude(air: AirReadings?, modifier: Modifier) {
    val p = LocalPalette.current
    val pitch = air?.pitch
    val bank = air?.bank
    Box(modifier, contentAlignment = Alignment.Center) {
        if (pitch == null || bank == null) {
            Text("ATT —", color = p.caution, fontSize = 12.sp)
        } else Canvas(Modifier.fillMaxSize().aspectRatio(1f, matchHeightConstraintsFirst = true).clip(CircleShape)) {
            val r = size.minDimension/2
            rotate(-bank.toFloat()) {
                val y = center.y + pitch.toFloat()/50*r
                drawRect(Color(0xff215d88), Offset(-2*r,-4*r), Size(6*r,8*r))
                drawRect(Color(0xff855334), Offset(-2*r,y), Size(6*r,6*r))
                drawLine(Color.White, Offset(-r,y), Offset(3*r,y),1.4.dp.toPx())
                for (i in -4..4) if (i != 0) {
                    val yy = y + r*i/5
                    val span = if (i%2 == 0) r*.34f else r*.19f
                    drawLine(Color.White, Offset(center.x-span, yy), Offset(center.x+span,yy), 1.dp.toPx())
                }
            }
            for (sign in listOf(-1,1)) {
                drawLine(Color.Yellow,center+Offset(sign*r*.72f,0f),center+Offset(sign*r*.21f,0f),2.dp.toPx())
            }
            drawCircle(Color.Yellow,2.5.dp.toPx())
            air?.motionMarker()?.let { (x,y) ->
                val mark = center + Offset(x.toFloat()*r,y.toFloat()*r)
                drawCircle(Color.Black,4.dp.toPx(),mark,style=Stroke(3.dp.toPx()))
                drawCircle(Color.Cyan,4.dp.toPx(),mark,style=Stroke(1.5.dp.toPx()))
            }
        }
    }
}

private fun DrawScope.terrain(g: WoodlandScope, detail: Boolean, pin: Pair<Int,Int>?) {
    val w = WoodlandScope.W
    val h = WoodlandScope.H
    val path = Path()
    fun projected(x:Int,y:Int,z:Double): Offset {
        val u = x.toFloat()/w
        val v = y.toFloat()/h
        val relief = ((z - g.mean) / max(8.0*g.step, g.high-g.low)).toFloat()
        return Offset(size.width*(.5f+(u-.5f)*(.58f+.42f*v)),size.height*(.17f+.66f*v-.31f*relief))
    }
    for(y in 0 until h) for(x in 0 until w) {
        val a = g.z(x,y) ?: continue
        val b = g.z(x+1,y) ?: continue
        val c = g.z(x+1,y+1) ?: continue
        val d = g.z(x,y+1) ?: continue
        if (detail) {
            val anomaly = g.reliefM(x,y)
            val shade = if (anomaly == null) Color(0xff283843) else
                lerp(Color(0xff516664), if (anomaly>0) Color(0xffffba54) else Color(0xff40dcff),
                    (abs(anomaly)/(.8*g.step)).coerceIn(0.0,1.0).toFloat())
            drawRect(shade,Offset(size.width*(x-.5f)/w,size.height*(y-.5f)/h),Size(size.width/w+1,size.height/h+1))
        } else {
            val light = (.48 + .38*tanh((c-a)/g.step) + .1*(a-g.mean)/max(1.0,g.high-g.low)).toFloat().coerceIn(0f,1f)
            val color = lerp(Color(0xff153f4e),Color(0xffa6d290),light)
            path.reset()
            val first=projected(x,y,a)
            path.moveTo(first.x, first.y)
            for (v in listOf(projected(x+1,y,b),projected(x+1,y+1,c),projected(x,y+1,d))) path.lineTo(v.x,v.y)
            path.close()
            drawPath(path,color)
            drawPath(path,color,style=Stroke(1f))
            if(y%4==0) drawLine(Color.Black.copy(alpha=.35f),first,projected(x+1,y,b),1f)
        }
    }
    if(pin != null) {
        val at = Offset(size.width*pin.first/w,size.height*pin.second/h)
        drawCircle(Color.Black,8.dp.toPx(),at,style=Stroke(4.dp.toPx()))
        drawCircle(Color.White,8.dp.toPx(),at,style=Stroke(1.8.dp.toPx()))
    }
}

@Composable
private fun ScopeKey(name: String, modifier: Modifier, enabled:Boolean=true, click:()->Unit) {
    val p = LocalPalette.current
    Box(modifier.height(48.dp).clip(RoundedCornerShape(6.dp)).background(p.raised)
        .clickable(enabled=enabled,onClick=click).padding(horizontal=4.dp),contentAlignment=Alignment.Center) {
        FitText(name,if(enabled)p.accent else p.disabledText,13f)
    }
}

/** Flight attitude stays live while a separate, explicitly labelled ground snapshot is inspected. */
@Composable
internal fun WoodlandDash(app: AppState, t: Telemetry, demo: Boolean, modifier: Modifier, room: Dp,
                          onMap:()->Unit, onSave:(LatLon,String)->Unit) {
    val p = LocalPalette.current
    val source = if (demo && t.model == DroneModel.DEMO) {
        // A banked turn and modest nose-down attitude only in the practice instrument.
        t.copy(aircraftPitchDeg = if(t.flying) -4.0 else 0.0, aircraftRollDeg = if(t.flying) 9.0 else 0.0)
    } else t
    val air = AirReadings.of(source, app.telemetryAgeMs())
    val areas by app.offlineHeights.areas.collectAsState()
    var wide by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(air)
    var frame by remember(areas,demo,t.model,wide) { mutableStateOf<WoodlandScope?>(null) }
    var frozen by remember(areas,demo,t.model) { mutableStateOf<WoodlandScope?>(null) }
    var pin by remember(frozen) { mutableStateOf<Pair<Int,Int>?>(null) }
    val valid = air?.position != null && air.heading != null
    LaunchedEffect(valid, areas, demo, t.model, wide) {
        frame=null
        if (!valid) { frozen=null; return@LaunchedEffect }
        while (isActive) {
            val snapshot=current
            val pos=snapshot?.position
            val yaw=snapshot?.heading
            val last = frame
            if (frozen==null && pos!=null && yaw!=null && (last == null ||
                Geo.distanceM(pos,last.origin) > .5*last.step || abs(Geo.norm180(last.yaw-yaw)) > 1.0)) {
                val cell = if(demo) 1.0 else areas.lastOrNull { it.box.contains(pos) }?.cellM
                frame = if (cell == null || cell !in 1.0..30.0) null else withContext(Dispatchers.IO) {
                    try {
                        WoodlandScope.sample(pos,yaw,if(wide) max(5.0,cell) else cell) { q ->
                            if (demo) {
                                val (x,y)=Geo.toEastNorth(pos,q)
                                120 + .08*x + 1.6*sin(y/6) - 2*exp(-((x-3).pow(2)+(y-12).pow(2))/6) + if(abs(x+y*.35)<1.6) .9 else 0.0
                            } else app.offlineHeights.heightAt(q)
                        }
                    } catch (_: java.io.IOException) { null }
                }
            }
            // a 1 m grid counts as current for only 5 m (0.6 s at the demo's 8 m/s), so look again every 300 ms of real time:
            // the old 750 ms let the sample go stale between looks, and a bare delay() runs on the slower test clock in UI tests
            withContext(Dispatchers.Default) { delay(300) }
        }
    }
    val detail=frozen!=null
    val tile=if (!valid) null else frozen ?: frame?.takeIf { it.current(air) && (!wide || it.step >= 5) }
    val g=tile?.takeIf { it.coverage>0 }
    // Inspect freezes the newest sample even when the aircraft has just moved past it: in demo (1 m grid) the live
    // sample goes stale between resamples, and a tap in that gap used to do nothing
    val newest=if (!valid || detail) null else frame?.takeIf { it.coverage>0 && (!wide || it.step >= 5) }
    val picked=pin
    val relief=if(detail && picked!=null) g?.reliefM(picked.first,picked.second) else null
    val title = when {
        !valid -> "Waiting for live GPS and heading"
        g==null && (demo || areas.any { a -> air?.position?.let { a.box.contains(it) } == true }) -> "Terrain unavailable or updating"
        g==null -> "No saved terrain here · Map for layers"
        detail && relief!=null -> "Frozen ${bearing(g.yaw)} · local rise / cut %+.2f m".format(relief)
        detail -> "Frozen ${bearing(g.yaw)} · tap amber rise / blue cut"
        else -> "${if(demo)"SIM" else "DEM"} ${bearing(g.yaw)} · ${(24*g.step).toInt()} m ahead · ${g.coverage}%"
    }
    Column(modifier.height(if(detail)room else minOf(154.dp,room)).clip(RoundedCornerShape(9.dp)).background(p.base.copy(alpha=.97f))
        .border(1.dp,p.border,RoundedCornerShape(9.dp)).padding(5.dp).testTag("woodland-scope")) {
        Row(Modifier.weight(1f), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Column(Modifier.width(90.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                FitText("AIRCRAFT",p.secondary,10f)
                Box(Modifier.weight(1f), contentAlignment=Alignment.Center) {
                    Attitude(air,Modifier.aspectRatio(1f,matchHeightConstraintsFirst=true))
                }
                val values=if(air?.pitch!=null && air.bank!=null) "P %+.0f°  R %+.0f°".format(air.pitch,air.bank) else "Attitude —"
                FitText(values,p.text,11f)
            }
            Column(Modifier.weight(1f)) {
                FitText(title,if(g==null||detail)p.caution else p.accent,12f)
                Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
                    if(g!=null) Canvas((if(detail) Modifier.aspectRatio(2f) else Modifier.fillMaxSize())
                        .clip(RoundedCornerShape(3.dp)).background(Color(0xff101e29))
                        .then(if(detail)Modifier.pointerInput(g) {
                            detectTapGestures { a -> pin=g.pick(a.x.toDouble()/size.width,a.y.toDouble()/size.height) }
                        } else Modifier)) { terrain(g,detail,picked) }
                    else FitText(if(valid)"Save ground heights in Going offline" else "Terrain hidden",p.secondary,12f)
                }
                FitText(when {
                    demo -> "SIMULATED GROUND · practice only"
                    g == null -> "BARE GROUND · no obstacle sensing"
                    else -> "Ground only · ${g.step.toInt()} m grid · no canopy"
                },p.caution,11f)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top=3.dp),horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically) {
            val arrow = air?.homeOffset
            Column(Modifier.weight(1.15f)) {
                FitText("Track "+bearing(air?.track),p.text,12f)
                FitText("Home "+(arrow?.let { if(abs(it)<2) "ahead" else "%.0f° ".format(abs(it))+if(it<0)"L" else "R" } ?: "—"),p.secondary,12f)
            }
            ScopeKey(if(detail)"Resume" else "Inspect",Modifier.weight(1f),detail||g!=null||newest!=null) { frozen=if(detail)null else g ?: newest }
            if(detail) {
                ScopeKey(if(demo)"Demo" else "Save pin",Modifier.weight(1f), !demo && relief!=null) {
                    if(g!=null && picked!=null && relief!=null) {
                        onSave(g.position(picked.first,picked.second),"Terrain lead · local difference %+.2f m · %.0f m grid · verify".format(relief,g.step))
                        pin=null
                    }
                }
            } else {
                ScopeKey(if(wide)"Near" else "Wide",Modifier.weight(.8f),g!=null || wide) { wide=!wide }
                ScopeKey("Map",Modifier.weight(.8f),click=onMap)
            }
        }
    }
}
