package com.dronesurvey.app.ui.mission

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.fork.FieldMissionFeatures
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.*
import kotlinx.coroutines.*

@Composable
internal fun FieldShapeTools(d: FieldDraft, f: FieldMissionFeatures, selected: String?, choose: (String?) -> Unit) {
    val options = if (d.mode==FieldMode.ORBIT) listOf("Spiral") else listOf("Corridor","Panorama","Face point")
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        options.forEach { name ->
            MButton(name, Modifier.weight(1f),kind=if(selected==name) MKind.OUTLINE else MKind.SECONDARY) {
                choose(if(selected==name) null else name)
            }
        }
    }
    val kind = selected?.takeIf { it in options } ?: return
    MButton("Cancel preview · keep draft",Modifier.fillMaxWidth()) { choose(null) }
    var arc by remember { mutableIntStateOf(360) }
    var laps by remember { mutableIntStateOf(1) }
    var radius by remember { mutableStateOf(d.radiusM) }
    var height by remember { mutableStateOf(d.aglM) }
    var width by remember { mutableIntStateOf(30) }
    var passes by remember { mutableIntStateOf(3) }
    var byWidth by remember { mutableStateOf(true) }
    var spot by remember(d.waypoints.size) { mutableIntStateOf(1) }
    var tilt by remember { mutableIntStateOf(-30) }
    var shot by remember(spot,tilt) { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri!=null) scope.launch {
            val before = f.draft.value
            val result = runCatching { withContext(Dispatchers.IO) {
                val bytes = requireNotNull(ctx.contentResolver.openInputStream(uri)).use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = input.read(buffer)
                        if(n<0) break
                        require(output.size()+n <= 4_000_000) { "Select a KML smaller than 4 MB." }
                        output.write(buffer,0,n)
                    }
                    output.toByteArray()
                }
                val line = Kml.parse(bytes).placemarks.flatMap { it.geometries }.filterIsInstance<KmlGeometry.Line>().singleOrNull()
                require(line!=null && line.coords.size in 2..2000) { "Choose one line with 2–2,000 vertices." }
                line.coords.map { FieldPoint(it.latLon) }
            } }
            error=result.exceptionOrNull()?.message
            if(isActive && f.draft.value==before) result.getOrNull()?.let { points -> f.update { it.copy(waypoints=points) } }
        }
    }
    when(kind) {
        "Spiral" -> {
            Step("Arc · $arc°",arc>30,arc<360){arc+=30*it}
            Step("Laps · $laps",laps>1,laps<10){laps+=it}
            Step("End radius · $radius m",radius>=10,radius<=495){radius+=5*it}
            Step("End height · $height m",height>=10,height<=115){height+=5*it}
            MButton(if(d.clockwise) "Clockwise" else "Counterclockwise") { f.update { it.copy(clockwise=!it.clockwise) } }
        }
        "Corridor" -> {
            MPair(a={ MButton("By width",it){byWidth=true} },b={ MButton("By passes",it){byWidth=false} })
            if(byWidth) Step("Width · $width m",width>5,width<500){width+=5*it}
            else Step("Passes · $passes",passes>1,passes<20){passes+=it}
            MButton("Import KML · replace drawn line", Modifier.fillMaxWidth()) { picker.launch(arrayOf("*/*")) }
            error?.let { MNote(it,tone=MTone.CAUTION) }
        }
        else -> {
            Step(if(kind=="Panorama") "At spot $spot" else "Target · spot $spot",spot>1,spot<d.waypoints.size){spot+=it}
            if(kind=="Panorama") {
                Step("Tilt · $tilt°",tilt > -90,tilt<0){tilt+=5*it}
                MNote("Manual guide · shot ${shot+1}/8", "Heading ${shot*45}° · tilt $tilt°. Existing arrival stays. Eight additional photos at 45° intervals.")
                MButton(if(shot==7) "Restart guide" else "Next shot",Modifier.testTag("guide-next")) { shot=(shot+1)%8 }
            } else MNote("Target stays on the route","Other spots face this location. Tilt uses the draft height and assumes level ground.")
        }
    }
    val candidate = remember(d,kind,arc,laps,radius,height,width,passes,byWidth,tilt,spot) {
        runCatching { FieldShapes.preview(d,kind,arc,laps,radius,height,width.toDouble(),if(byWidth) null else passes,tilt.toDouble(),spot-1) }
    }
    val draft=candidate.getOrNull()
    val preview=remember(draft) { draft?.let { FieldPlanner.build(it) } }
    val mission=preview?.mission
    if(draft!=null && mission!=null) {
        MiniMap(draft,preview,Modifier.fillMaxWidth().height(130.dp)) {}
        MNote("${mission.route.size} spots · Est. ${shortTime(mission.appTimeS)}","Level-ground preview. Converts the shape to editable waypoints. Review terrain, turns and connectors after applying.")
        MButton("Apply as waypoints",Modifier.fillMaxWidth(),kind=MKind.PRIMARY) { f.update { draft }; choose(null) }
    } else MNote(preview?.problem ?: candidate.exceptionOrNull()?.message ?: "Check the shape",tone=MTone.CAUTION)
}

@Composable
private fun Step(label:String, minus:Boolean, plus:Boolean, change:(Int)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),color=LocalPalette.current.text,fontSize=14.sp)
        MButton("−",enabled=minus){ change(-1) }
        MButton("+",enabled=plus){ change(1) }
    }
}
