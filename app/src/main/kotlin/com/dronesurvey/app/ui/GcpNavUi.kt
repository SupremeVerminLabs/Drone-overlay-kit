package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.MainActivity
import com.dronesurvey.core.AveragedPoint
import com.dronesurvey.core.ControlPoint
import com.dronesurvey.core.GroundControl
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.NavCalc
import com.dronesurvey.core.PointAverager
import com.dronesurvey.core.Units
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Ground control points (Full survey mode › Tools): stand on a printed marker, let the phone's GPS average for a minute or
 * two (FieldSurveyCamera's Average here), and save it with its marker number, a ±, and the USGS ground height there.
 * Shared as tools/gcp's points.txt for find_markers.py, the planner's control file and OpenDroneMap. Phone only.
 */
@Composable
fun GcpPage(app: AppState, toast: (String) -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val points by app.controlPoints.points.collectAsState()
    var averaging by remember { mutableStateOf(false) }
    // a pilot who skipped the location prompt at start-up gets it again here instead of a dead button
    val askLocation = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) { app.phoneGps.start(); averaging = true }
        else toast("Averaging needs the phone's location. You can allow it in Android's settings for this app.")
    }
    val averager = remember { PointAverager() }
    var now by remember { mutableStateOf<AveragedPoint?>(null) }
    // starts over when a marker is added or removed, not when one's ground height arrives (that would undo a number being typed)
    var id by remember(points.map { it.id }) { mutableStateOf(GroundControl.nextId(points).toString()) }
    var name by remember { mutableStateOf("") }
    // markers saved with no signal get their ground height the next time this page opens with one
    LaunchedEffect(Unit) { app.scope.launch { for (cp in app.controlPoints.points.value) if (cp.groundMslM == null) fillGround(app, cp) } }

    if (averaging) {
        DisposableEffect(Unit) {
            // a minute or two of standing still: keep the screen on and take every fix
            view.keepScreenOn = true; app.phoneGps.everyFix(true)
            onDispose { view.keepScreenOn = false; app.phoneGps.everyFix(false) }
        }
        LaunchedEffect(Unit) {
            averager.clear(sinceMs = System.currentTimeMillis() - 2_000); now = null
            app.phoneGps.fix.collect { f -> if (f != null && averager.add(f.position, f.accuracyM?.toDouble(), f.timeMs)) now = averager.result() }
        }
    }
    val idNum = id.toIntOrNull()?.takeIf { it in 0..999 }
    Text(if (averaging) now?.let {
        String.format(Locale.US, "Averaging: %d fixes over %.0f s, spread %s, ±%s so far. Stand still on the marker's centre.", it.used, it.durationS, Units.ft(it.spreadM), Units.ft(it.estimateM))
    } ?: "Waiting for the phone's GPS. Stand on the marker's centre."
    else "Stand on a marker's centre, hold the phone level and start. A minute or two gives a better figure; walking away spoils it.",
        color = if (averaging) p.accent else p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("gcp-status"))
    Gap(6.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(id, { id = it.filter(Char::isDigit).take(3) }, Modifier.weight(0.35f).testTag("gcp-id"), singleLine = true, enabled = !averaging,
            label = { Text("Marker") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        OutlinedTextField(name, { name = it.take(32) }, Modifier.weight(0.65f).testTag("gcp-name"), singleLine = true, enabled = !averaging, label = { Text("Name (optional)") })
    }
    Gap(6.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!averaging) DsButton("Start averaging", DsIcons.Gps, Modifier.weight(1f).testTag("gcp-start"), style = BtnStyle.ACCENT, enabled = idNum != null, width = null) {
            if (app.phoneGps.hasPermission()) averaging = true
            else { MainActivity.ownScreenOpen = true; askLocation.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)) }
        } else {
            DsButton("Cancel", null, Modifier.weight(1f).testTag("gcp-cancel"), style = BtnStyle.QUIET, width = null) { averaging = false }
            DsButton("Save point", DsIcons.Pin, Modifier.weight(1f).testTag("gcp-save"), style = BtnStyle.ACCENT, enabled = now != null && idNum != null, width = null) {
                val r = now ?: return@DsButton
                val n = idNum ?: return@DsButton
                averaging = false
                // Saved first, the ground height after: with a weak signal the lookup takes many seconds, and a pilot who left
                // this page meanwhile lost the point. The app's own scope, so leaving the page doesn't stop it either.
                app.scope.launch {
                    val known = app.elevation.cached(r.position)
                    val cp = ControlPoint(n, GroundControl.cleanName(name, n), r.position, r.estimateM, r.used, r.durationS, known, System.currentTimeMillis())
                    // a full phone mustn't crash the app: say so and keep the screen
                    if (runCatching { app.controlPoints.put(cp) }.isFailure) { toast("Couldn't save marker $n: the phone's storage may be full."); return@launch }
                    app.kml.addSpot(r.position, String.format(Locale.US, "GCP %d %s, phone GPS averaged %d fixes, likely within %s", n, cp.name, r.used, Units.distance(2 * r.estimateM)))
                    name = ""
                    toast("Marker $n saved, ±${Units.ft(r.estimateM)}" + if (known == null) ". Looking up its ground height." else ".")
                    if (known == null && !fillGround(app, cp)) toast("No ground height for marker $n yet, so it stays out of points.txt. Open this page again with a signal to fill it in.")
                }
            }
        }
    }
    Gap(8.dp)
    if (points.isEmpty()) Text("No control points yet.", color = p.secondary, fontSize = 12.sp)
    for (cp in points) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(start = 10.dp)
            .testTag("gcp-row-${cp.id}"), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${cp.id} · ${cp.name}", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(app.surveyMode.coords(cp.position) + " · ±" + Units.ft(cp.estimateM) +
                    (cp.groundMslM?.let { " · ground " + Units.ft(it) } ?: " · no ground height"), color = p.secondary, fontSize = 11.sp)
            }
            Box(Modifier.size(44.dp).clickable { app.scope.launch { if (runCatching { app.controlPoints.remove(cp.id) }.isFailure) toast("Couldn't remove marker ${cp.id}: the phone's storage may be full.") } }.semantics { contentDescription = "Remove marker ${cp.id}" },
                contentAlignment = Alignment.Center) { Icon(DsIcons.Close, null, Modifier.size(18.dp), tint = p.secondary) }
        }
        Gap(6.dp)
    }
    if (points.isNotEmpty()) DsButton("Share points.txt", DsIcons.File, Modifier.fillMaxWidth().testTag("gcp-share"), style = BtnStyle.QUIET, width = null) {
        scope.launch {
            val out = GroundControl.leftOut(points)
            if (out > 0) toast("$out marker${if (out == 1) "" else "s"} with no ground height left out of points.txt.")
            runCatching { app.controlPoints.shareIntent() }
                .onSuccess { MainActivity.ownScreenOpen = true; runCatching { ctx.startActivity(it) }.onFailure { e -> MainActivity.ownScreenOpen = false; toast("Couldn't open sharing: ${e.message}") } }
                .onFailure { toast("Couldn't write points.txt: ${it.message}") }
        }
    }
    Gap(4.dp)
    Text("Phone GPS is good to a few feet at best; a survey-grade receiver is better for accurate maps. Open points.txt in the planner: Models › Scale › Surveyed control.",
        color = p.secondary, fontSize = 11.sp)
}

/** Looks up the ground height at [cp] and keeps it with the marker. False when there was no answer. */
private suspend fun fillGround(app: AppState, cp: ControlPoint): Boolean {
    val g = app.elevation.height(cp.position) ?: return false
    return runCatching { app.controlPoints.setGround(cp, g) }.isSuccess
}

/** One end of a nav calculation: the drone, the phone, or a spot in My spots. */
private data class NavEnd(val key: String, val label: String, val position: LatLon, val heightMslM: Double?)

/**
 * Nav calculator (Full survey mode › Tools, from FieldSurveyCamera): distance, bearing, back bearing and slope between two
 * of the drone, the phone and your spots (Vincenty on WGS84), and the point a bearing and distance away from the first,
 * which can be pinned. Phone only.
 */
@Composable
fun NavPage(app: AppState, toast: (String) -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val t by app.telemetry.collectAsState()
    val phone by app.phoneGps.fix.collectAsState()
    val files by app.kml.files.collectAsState()
    val ends = remember(t.position, phone, files) {
        buildList {
            t.position?.takeIf { it.valid }?.let { add(NavEnd("drone", "Drone", it, null)) }
            phone?.let { add(NavEnd("phone", "Phone", it.position, app.elevation.cached(it.position))) }
            for (s in app.kml.spots().asReversed()) add(NavEnd("spot:${s.position.lat},${s.position.lon}", s.name.ifBlank { "Spot" }, s.position, app.elevation.cached(s.position)))
        }
    }
    // kept by what they are, not their place in the list, so the drone linking or a new spot doesn't swap them
    var fromKey by remember { mutableStateOf<String?>(null) }
    var toKey by remember { mutableStateOf<String?>(null) }
    var bearing by remember { mutableStateOf("") }
    var feet by remember { mutableStateOf("") }
    if (ends.size < 2) {
        Text("Needs two places: the drone, the phone or spots in My spots.", color = p.secondary, fontSize = 12.sp)
    } else {
        val a = ends.firstOrNull { it.key == fromKey } ?: ends[0]
        val b = ends.firstOrNull { it.key == toKey && it.key != a.key } ?: ends.first { it.key != a.key }
        // the next place that isn't the other end
        fun next(cur: NavEnd, other: NavEnd): String {
            val i = ends.indexOf(cur)
            return (1..ends.size).map { ends[(i + it) % ends.size] }.first { it.key != other.key || ends.size < 2 }.key
        }
        Stepper("From", a.label, "nav-from") { fromKey = next(a, b); toKey = b.key }
        Gap(4.dp)
        Stepper("To", b.label, "nav-to") { toKey = next(b, a); fromKey = a.key }
        Gap(6.dp)
        val n = NavCalc.between(a.position, a.heightMslM, b.position, b.heightMslM)
        Text(Units.distance(n.distanceM) + String.format(Locale.US, " at %05.1f°, back %05.1f°", n.bearingDeg, n.backBearingDeg) +
            (n.heightDiffM?.let { " · " + (if (it >= 0) "rises " else "drops ") + Units.ft(kotlin.math.abs(it)) + String.format(Locale.US, " (%.1f° slope)", n.slopeDeg ?: 0.0) } ?: ""),
            color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("nav-result"))
        Gap(8.dp)
        Caption("A point from ${a.label}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(bearing, { bearing = it.filter { c -> c.isDigit() || c == '.' }.take(6) }, Modifier.weight(1f).testTag("nav-bearing"), singleLine = true,
                label = { Text("Bearing °") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(feet, { feet = it.filter { c -> c.isDigit() || c == '.' }.take(7) }, Modifier.weight(1f).testTag("nav-feet"), singleLine = true,
                label = { Text("Distance ft") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
        val bd = bearing.toDoubleOrNull()?.takeIf { it in 0.0..360.0 }; val fd = feet.toDoubleOrNull()?.takeIf { it > 0 && it < 300_000 }
        val proj = if (bd != null && fd != null) NavCalc.project(a.position, bd, fd * 0.3048) else null
        Gap(4.dp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(proj?.let { app.surveyMode.coords(it) } ?: "Type a bearing and a distance.", color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).testTag("nav-point"))
            DsButton("Pin", DsIcons.Pin, Modifier.testTag("nav-pin"), enabled = proj != null, width = null) {
                proj?.let { pt -> scope.launch { app.kml.addSpot(pt, "Projected from ${a.label}, ${bearing}° and $feet ft").join(); toast("Pinned in My spots.") } }
            }
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, tag: String, onNext: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).clickable(onClick = onNext)
        .padding(horizontal = 10.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 10.dp))
        Text(value, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text("Next", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Icon(DsIcons.Right, null, Modifier.size(16.dp), tint = p.accent)
    }
}
