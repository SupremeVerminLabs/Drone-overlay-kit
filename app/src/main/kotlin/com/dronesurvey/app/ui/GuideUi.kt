package com.dronesurvey.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dronesurvey.app.AppState
import com.dronesurvey.app.data.PhotoPreviews
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.Geo
import com.dronesurvey.core.Guide
import com.dronesurvey.core.GuideTarget
import com.dronesurvey.core.Practice
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The old photo's saved preview (from the field check), for a repeat; null when there isn't one. */
@Composable
private fun rememberPreview(target: GuideTarget?): ImageBitmap? {
    val file = target?.droneFile
    val img by produceState<ImageBitmap?>(null, file) { value = withContext(Dispatchers.IO) { PhotoPreviews.load(file)?.asImageBitmap() } }
    return img
}

/**
 * Full survey mode's Guide tab: start guiding to a pinned spot (FieldSurveyCamera's Find it again) or to a logged photo to
 * take again from the same place, height, heading and tilt (its Repeat Photo). The guide card on the flying screen then
 * says how far, which way to turn, climb, yaw and tilt. Guidance only: the pilot flies; nothing is sent to the drone.
 */
@Composable
fun GuideTab(app: AppState) {
    val p = LocalPalette.current
    val target by app.surveyMode.guide.collectAsState()
    val records by app.survey.records.collectAsState()
    val files by app.kml.files.collectAsState()
    val t by app.telemetry.collectAsState()
    val phone by app.phoneGps.fix.collectAsState()
    val here = t.position?.takeIf { it.valid } ?: phone?.position
    val spots = remember(files) { app.kml.spots() }
    val target0 = target
    if (target0 != null) {
        // the drone's live reading; without one, distance from the phone only (never "in place": the phone isn't the camera)
        val now = when {
            Guide.live(target0, t) != null || t.connected -> Guide.cardLine(target0, t, takeoffSeaLevel(app, t))
            phone != null -> target0.copy(recordId = null).let { flat -> Guide.read(flat, phone!!.position, null, null, null)?.let { "From the phone: " + Guide.line(flat, it) } }
            else -> null
        }
        Text(now ?: "Guiding to ${target0.name}; no position yet.", color = p.accent, fontSize = 13.sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.testTag("fs-guide-now"))
        Gap(4.dp)
        DsButton("Stop guiding", DsIcons.Close, Modifier.testTag("fs-guide-stop"), style = BtnStyle.QUIET, width = null) { app.surveyMode.guide.value = null }
        Gap(8.dp)
    } else {
        Text("Pick a photo to take again, or a spot to fly to. A card on the flying screen then guides you; you fly as usual.",
            color = p.secondary, fontSize = 12.sp)
        Gap(6.dp)
    }
    Caption("Repeat a photo")
    Gap(4.dp)
    var showAll by remember { mutableStateOf(false) }
    val placed = records.filter { it.kind == CaptureKind.PHOTO && it.position != null }
    val photos = if (showAll) placed else placed.take(6)
    if (photos.isEmpty()) Text("No logged photos with a position yet.", color = p.secondary, fontSize = 12.sp)
    for (rec in photos) {
        val g = Guide.forRecord(rec) ?: continue
        val away = here?.let { Units.distance(Geo.distanceM(it, g.position)) + " away" }
        PanelRow(DsIcons.Camera, g.name, listOfNotNull(away, rec.heightAboveTakeoffM?.let { Units.ft(it) + " up" },
            rec.cameraHeadingDeg?.let { String.format(java.util.Locale.US, "heading %03.0f°", it) },
            rec.gimbalPitchDeg?.let { String.format(java.util.Locale.US, "tilt %.0f°", it) }).joinToString(" · "),
            Modifier.testTag("fs-repeat-${rec.id}"), checked = target?.recordId == rec.id) { app.surveyMode.guide.value = if (target?.recordId == rec.id) null else g }
        Gap(6.dp)
    }
    if (!showAll && placed.size > photos.size) {
        Text("Show all ${placed.size} photos", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clickable { showAll = true }.padding(vertical = 10.dp).testTag("fs-repeat-more"))
        Gap(6.dp)
    }
    Gap(4.dp)
    Caption("Guide to a spot")
    Gap(4.dp)
    if (spots.isEmpty()) Text("No spots in My spots yet. Tap to locate, inspection notes and measuring pin them there.", color = p.secondary, fontSize = 12.sp)
    val near = if (here == null) spots.asReversed() else spots.sortedBy { Geo.distanceM(here, it.position) }
    for ((i, s) in near.take(8).withIndex()) {
        val g = Guide.forSpot(s)
        PanelRow(DsIcons.Pin, g.name, listOfNotNull(here?.let { Units.distance(Geo.distanceM(it, s.position)) + " away" },
            g.radiusM.takeIf { it > 0 }?.let { "circle " + Units.distance(it) }).joinToString(" · ").ifBlank { null },
            Modifier.testTag("fs-spot-$i"), checked = target?.recordId == null && target?.position == s.position) {
            app.surveyMode.guide.value = if (target?.position == s.position && target?.recordId == null) null else g
        }
        Gap(6.dp)
    }
    PracticeEntry(app)
}

/**
 * Practice without a drone (PracticeUi.kt): offered only while no real aircraft is linked to this phone and it isn't a second
 * phone, and closed at once if a drone links. The practice itself takes no drone source and sends nothing.
 */
@Composable
private fun PracticeEntry(app: AppState) {
    val real by DjiDrone.telemetry.collectAsState()
    val second by app.companionClient.view.collectAsState()
    val allowed = Practice.available(real.connected, second.active)
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(allowed) { if (!allowed) open = false }
    if (!allowed) return
    val ctx = LocalContext.current
    val last = remember(open) { practiceLastLine(ctx) }
    Gap(4.dp)
    Caption("Practice without a drone")
    Gap(4.dp)
    PanelRow(DsIcons.Play, "Practice: map edge, return home, STOP", last ?: "Three short exercises. Demo only: nothing is sent.",
        Modifier.testTag("fs-practice")) { open = true }
    if (open) Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PracticeScreen(onClose = { open = false })
    }
}

/**
 * The guide card on the flying screen while Full survey mode guides: the line ([Guide.line]), the old photo's preview for
 * a repeat when the field check kept one, and an X to stop. Turns accent when a repeat is in place.
 */
@Composable
fun GuideCard(app: AppState, t: Telemetry, modifier: Modifier = Modifier, takeoffSeaLevelM: Double? = takeoffSeaLevel(app, t)) {
    val p = LocalPalette.current
    val target by app.surveyMode.guide.collectAsState()
    val g = target ?: return
    // only a live reading counts: after a lost link the last position stays in telemetry and must not read as in place
    val r = Guide.live(g, t, takeoffSeaLevelM)
    val img = rememberPreview(g.takeIf { it.repeat })
    val inPlace = r?.inPlace == true
    Row(modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.94f))
        .border(1.5.dp, if (inPlace) p.accent else p.border, RoundedCornerShape(8.dp)).padding(start = 8.dp).testTag("guide-card"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (img != null) Image(img, "The old photo", Modifier.width(72.dp).heightIn(max = 40.dp).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Fit)
        else Icon(if (g.repeat) DsIcons.Camera else DsIcons.Pin, null, Modifier.size(18.dp), tint = if (inPlace) p.accent else p.text)
        Column(Modifier.weight(1f, fill = false)) {
            CutText(Guide.cardLine(g, t, takeoffSeaLevelM), color = if (inPlace) p.accent else if (r == null) p.secondary else p.text, fontSize = 13.sp,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("guide-line"))
        }
        Box(Modifier.size(44.dp).clickable { app.surveyMode.guide.value = null }.semantics { contentDescription = "Stop guiding" }, contentAlignment = Alignment.Center) {
            Icon(DsIcons.Close, null, Modifier.size(18.dp), tint = p.secondary)
        }
    }
}

/** This flight's take-off height above sea level (lidar ground at home + the pilot's deck setting), when the ground is known. */
private fun takeoffSeaLevel(app: AppState, t: Telemetry): Double? =
    t.home?.takeIf { t.homeSet && it.valid }?.let { app.elevation.cached(it) }?.plus(app.settings.settings.value.map.takeoffAboveGroundM)
