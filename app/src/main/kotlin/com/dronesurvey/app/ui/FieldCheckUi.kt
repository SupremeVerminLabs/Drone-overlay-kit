package com.dronesurvey.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.FieldCheck
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MissionShape
import com.dronesurvey.core.ReshootSpot
import com.dronesurvey.core.SurveyRecord
import com.dronesurvey.core.Units
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow

/** Blur scores read so far (record id to score), kept while the app runs so closing the panel doesn't lose them. */
private val readScores = MutableStateFlow<Map<String, Double>>(emptyMap())

/** The drone file to read a record's preview from: its JPEG when it has one (a RAW + JPEG photo has two files). */
internal fun previewFile(r: SurveyRecord): String? =
    r.droneFiles.firstOrNull { it.endsWith(".JPG", ignoreCase = true) || it.endsWith(".JPEG", ignoreCase = true) } ?: r.droneFiles.firstOrNull()

/** The area to check against and what to call it: the open mission's area, the guided scan's, or the one being drawn. */
@Composable
private fun plannedArea(app: AppState): Pair<List<LatLon>, String>? {
    val open by app.missions.open.collectAsState()
    val session by app.scan.session.collectAsState()
    val preview by app.scan.preview.collectAsState()
    open?.mission?.shapes()?.filterIsInstance<MissionShape.Area>()?.firstOrNull { it.ring.size >= 3 }?.let { return it.ring to "the open mission's area" }
    session?.takeIf { !it.id.endsWith("-mission") }?.plan?.area?.takeIf { it.size >= 3 }?.let { return it to "the guided scan's area" }
    preview?.area?.takeIf { it.size >= 3 }?.let { return it to "the scan area on the map" }
    return null
}

/**
 * After landing (Survey records › Field check): today's photos checked for blur (from the drone's small previews, on the
 * pilot's tap) and for parts of the planned area that fewer than two sharp photos cover, with the spots to reshoot and a
 * button that pins them to My spots for the map and the AR view. Reading previews puts the camera in playback for a moment;
 * nothing else is sent to the drone and no file on it is copied, changed or deleted.
 */
@Composable
internal fun FieldCheckView(app: AppState, records: List<SurveyRecord>, nameOf: (String) -> String, onBack: () -> Unit, toast: (String) -> Unit) {
    val p = LocalPalette.current
    val t by app.telemetry.collectAsState()
    val source by app.source.collectAsState()
    val scores by readScores.collectAsState()
    var reading by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var missing by remember { mutableStateOf(0) }
    var readError by remember { mutableStateOf<String?>(null) }

    val photos = remember(records) { FieldCheck.dayPhotos(records) }
    val planned = plannedArea(app)
    val result = remember(photos, planned, scores) { FieldCheck.run(photos, planned?.first, scores) }
    val demo = source is DemoDrone
    val from = t.home?.takeIf { it.valid }?.let { it to "home" } ?: t.position?.takeIf { it.valid }?.let { it to "the drone" }
    val withFiles = photos.mapNotNull { r -> previewFile(r)?.let { r.id to it } }
    val canRead = reading == null && withFiles.isNotEmpty() && (demo || (t.connected && !t.flying && !t.motorsOn))

    CenterPanel("Field check", onBack, Modifier.testTag("field-check"), tag = "AFTER LANDING", footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DsButton(reading?.let { "Reading ${it.first} of ${it.second}…" } ?: "Check photos for blur", DsIcons.Camera,
                Modifier.weight(1f).testTag("field-check-blur"), style = BtnStyle.QUIET, enabled = canRead, width = null) {
                val byFile = withFiles.associate { it.second to it.first }
                var done = 0
                reading = 0 to byFile.size; missing = 0; readError = null
                app.source.value.fetchPhotoPreviews(byFile.keys.toList(), onPreview = { name, score ->
                    done++; reading = done to byFile.size
                    val id = byFile[name]
                    if (id != null && score != null) readScores.value = readScores.value + (id to score) else missing++
                }) { error ->
                    reading = null; readError = error
                    if (error != null) toast("Couldn't read all the photos: $error")
                }
            }
            DsButton("Pin reshoot spots", DsIcons.Pin, Modifier.weight(1f).testTag("field-check-pin"), style = BtnStyle.ACCENT,
                enabled = result.spots.isNotEmpty(), width = null) {
                app.kml.addSpots(result.spots.mapIndexed { i, s -> s.center to "Reshoot ${i + 1}: ${s.reason.label} (${size(s.areaM2)})" + if (demo) " (demo)" else "" })
                toast("Pinned ${result.spots.size} reshoot spot${if (result.spots.size == 1) "" else "s"} to My spots.")
            }
        }
    }) {
        Text("TODAY", color = p.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        if (photos.isEmpty()) {
            Text("No photos logged yet. Take survey photos from this app and they are checked here after landing.", color = p.text, fontSize = 13.sp)
            return@CenterPanel
        }
        val noFp = photos.size - result.withFootprint
        Text("${photos.size} photo${if (photos.size == 1) "" else "s"}" +
            (if (noFp > 0) ", $noFp without a footprint (tilt or zoom wasn't known), so they don't count for coverage." else "."),
            color = p.text, fontSize = 13.sp)
        Text(when {
            result.coveredPct == null -> "No area to check: no planned area is open and no photo has a footprint."
            result.planned -> "Checked against ${planned?.second} (${size(result.areaM2)})."
            else -> "No planned area is open, so this looks for holes inside the outline round today's photos (${size(result.areaM2)}). " +
                "Open the mission or scan to check its edges too."
        }, color = p.secondary, fontSize = 12.sp)
        result.coveredPct?.let { pct ->
            Gap(6.dp)
            Text(String.format(Locale.US, "%.0f%% covered by two or more sharp photos", pct), color = if (pct >= 99.5) p.accent else p.caution,
                fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("field-check-covered"))
        }

        Gap(10.dp)
        Text("RESHOOT", color = p.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        if (result.coveredPct != null && result.spots.isEmpty()) Text("No gaps found.", color = p.text, fontSize = 13.sp)
        result.spots.forEachIndexed { i, s ->
            Text("${i + 1}. ${size(s.areaM2)} · ${where(s, from)} · ${s.reason.label}", color = p.text, fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 4.dp).testTag("field-check-spot-$i"))
        }

        Gap(10.dp)
        Text("BLUR", color = p.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
        val checked = photos.count { it.id in result.sharpness }
        when {
            checked == 0 && reading == null -> Text(
                if (withFiles.isEmpty()) "Not checked: the drone hasn't reported file names for today's photos, so they can't be found on its card."
                else "Not checked yet. Check photos for blur reads the drone's small previews after landing; the camera goes into playback while it reads.",
                color = p.text, fontSize = 13.sp)
            else -> {
                Text("Checked $checked of ${photos.size} previews" + if (result.blurred.isEmpty()) "; none look blurred." else ":",
                    color = p.text, fontSize = 13.sp, modifier = Modifier.testTag("field-check-blur-summary"))
                if (result.blurred.isNotEmpty()) Text("Look blurred: " + result.blurred.joinToString(", ") { nameOf(it) } + ". Their footprints don't count as cover above.",
                    color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("field-check-blurred"))
                if (missing > 0) Text("$missing weren't found on the drone or sent no preview.", color = p.secondary, fontSize = 12.sp)
            }
        }
        readError?.let { Text("Last read stopped: $it", color = p.caution, fontSize = 12.sp) }
        Gap(8.dp)
        Text("Plain ground (water, snow, fresh tarmac) can look blurred too, so look at those yourself. Footprints come from the drone's " +
            "height, tilt and heading at each shot, so gaps next to trees or on slopes are approximate." + if (demo) " Demo: pretend photos and previews." else "",
            color = p.secondary, fontSize = 12.sp)
    }
}

private fun size(m2: Double): String {
    val acres = m2 / 4046.856
    return if (acres >= 0.1) String.format(Locale.US, "%.1f acres", acres) else String.format(Locale.US, "%,.0f sq ft", m2 * 10.7639)
}

private val COMPASS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

private fun where(s: ReshootSpot, from: Pair<LatLon, String>?): String {
    if (from == null) return String.format(Locale.US, "%.6f, %.6f", s.center.lat, s.center.lon)
    val d = Geo.distanceM(from.first, s.center)
    val dir = COMPASS[((Geo.norm360(Geo.bearingDeg(from.first, s.center)) + 22.5) / 45).toInt() % 8]
    return "${Units.distance(d)} $dir of ${from.second}"
}
