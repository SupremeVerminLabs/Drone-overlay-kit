package com.dronesurvey.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.MainActivity
import com.dronesurvey.app.companion.VideoTap
import com.dronesurvey.core.CameraPose
import com.dronesurvey.core.Fov
import com.dronesurvey.core.InspectionNote
import com.dronesurvey.core.Inspections
import com.dronesurvey.core.PicBox
import com.dronesurvey.core.TapGround
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A still from the video, frozen for marking, with the drone's state at that moment so the box lands where the camera was
 * looking then, not where it looks by the time the note is typed. [unplaced] says why the box can't be put on the ground
 * (no fresh position, tilt or zoom); the note then keeps where the drone was.
 */
class Freeze(
    val jpeg: ByteArray, val image: ImageBitmap, val t: Telemetry, val pose: CameraPose?, val fov: Fov, val unplaced: String?,
    val homeGroundM: Double?, val takeoffAboveGroundM: Double, val demo: Boolean, val atMs: Long,
)

/** Stills are kept this wide: enough to see a cracked tile in the report, small enough for an email. */
private const val STILL_W = 1280

/**
 * Takes the picture on screen as a JPEG still. [crop] is the app's own crop of the live picture (1.0 = none): the video view
 * is enlarged about its middle on screen, so the still is cut the same way and the box matches the field of view.
 */
suspend fun grabStill(app: AppState, crop: Double): ByteArray? {
    val jpeg = VideoTap.jpegFrame(app, STILL_W, 88) ?: return null
    if (crop <= 1.01) return jpeg
    return withContext(Dispatchers.Default) {
        val b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return@withContext jpeg
        val w = (b.width / crop).toInt().coerceAtLeast(1); val h = (b.height / crop).toInt().coerceAtLeast(1)
        val c = Bitmap.createBitmap(b, (b.width - w) / 2, (b.height - h) / 2, w, h)
        ByteArrayOutputStream().also { c.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
    }
}

/** Why a box on this still couldn't be put on the ground, or null when it can (the same checks as tap to locate). */
fun unplacedReason(pose: CameraPose?, fresh: Boolean, t: Telemetry, zoomKnown: Boolean): String? = when {
    pose == null || !fresh || !pose.position.valid -> "no fresh drone position"
    t.gimbalPitchDeg == null -> "the camera tilt wasn't known"
    !zoomKnown -> "the zoom was still changing"
    else -> null
}

/**
 * Saves a marked problem: puts the box's middle on the ground (tap to locate), keeps the note and still, links the newest
 * survey-log photo, and pins it to My spots so it shows on the map and in AR. Nothing is sent to the drone.
 */
fun saveProblem(app: AppState, scope: CoroutineScope, f: Freeze, box: PicBox, text: String, toast: (String) -> Unit) {
    scope.launch {
        val fix = if (f.unplaced == null && f.pose != null)
            locateSpot(app, f.t, f.pose, f.fov, box.centerX, box.centerY, f.homeGroundM, f.takeoffAboveGroundM) else null
        val n = InspectionNote(
            id = "i${f.atMs}", epochMs = f.atMs, note = text.trim().take(Inspections.NOTE_MAX), box = box,
            spot = fix?.position, likelyErrorM = fix?.likelyErrorM, levelGround = fix?.ground == TapGround.FLAT,
            drone = f.t.position?.takeIf { it.valid }, heightM = f.t.heightM, headingDeg = f.pose?.yawDeg, tiltDeg = f.t.gimbalPitchDeg,
            droneFile = Inspections.droneFileNear(app.survey.records.value, f.atMs), demo = f.demo,
        )
        app.inspections.add(n, f.jpeg)
        val number = app.inspections.notes.value.indexOfFirst { it.id == n.id } + 1
        val where = n.where
        if (where != null) app.kml.addSpot(where, Inspections.spotLabel(number, n) + if (fix == null) ", where the drone was" else "")
        toast(when {
            fix != null -> "Problem $number saved and pinned, likely within " + Units.distance(fix.likelyErrorM) + "."
            where != null -> "Problem $number saved. It couldn't be put on the ground (${f.unplaced ?: "too near the horizon"}), so it is pinned where the drone was."
            else -> "Problem $number saved without a place (no drone position)."
        })
    }
}

/** Draws [box] (0..1 of the picture) as a red frame over whatever it sits on. */
@Composable
private fun BoxFrame(box: PicBox?, modifier: Modifier, thick: Float = 3f) {
    Canvas(modifier) {
        if (box == null) return@Canvas
        val tl = Offset((box.left * size.width).toFloat(), (box.top * size.height).toFloat())
        val sz = Size(((box.right - box.left) * size.width).toFloat(), ((box.bottom - box.top) * size.height).toFloat())
        drawRect(Color.White, tl, sz, style = Stroke(thick + 2f))
        drawRect(Color(0xFFFF3B30), tl, sz, style = Stroke(thick))
    }
}

/**
 * Menu › Tools › Inspection notes: the problems marked so far (still, box, note, where) and the report. Mark a problem
 * freezes the picture on screen; the drone keeps flying as the pilot flies it.
 */
@Composable
fun InspectionPanel(modifier: Modifier, app: AppState, grabbing: Boolean, canGrab: Boolean, onMark: () -> Unit, onClose: () -> Unit, toast: (String) -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val notes by app.inspections.notes.collectAsState()
    val problem by app.inspections.problem.collectAsState()
    var title by remember { mutableStateOf("Inspection report") }
    var busy by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    fun report(open: Boolean) {
        busy = true
        scope.launch {
            runCatching { app.inspections.writeReport(title.trim().ifBlank { "Inspection report" }, BuildConfig.VERSION_NAME) }
                .onSuccess { f ->
                    MainActivity.ownScreenOpen = true
                    runCatching { ctx.startActivity(if (open) app.inspections.viewIntent(f) else app.inspections.shareIntent(f)) }
                        .onFailure { MainActivity.ownScreenOpen = false; toast(if (open) "No browser on this phone could open the report." else "Couldn't open sharing: ${it.message}") }
                }
                .onFailure { toast("Couldn't write the report: ${it.message}") }
            busy = false
        }
    }

    CenterPanel("Inspection notes", onClose, modifier.testTag("inspect-panel"), tag = if (notes.isEmpty()) null else "${notes.size} MARKED", footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DsButton(if (grabbing) "Freezing…" else "Mark a problem", DsIcons.Camera, Modifier.weight(1f).testTag("inspect-mark"),
                style = BtnStyle.ACCENT, enabled = canGrab && !grabbing, width = null, onClick = onMark)
            DsButton(if (busy) "Writing…" else "Share report", DsIcons.File, Modifier.weight(1f).testTag("inspect-share"),
                style = BtnStyle.QUIET, enabled = notes.isNotEmpty() && !busy, width = null) { report(open = false) }
            DsButton("Open report", DsIcons.Expand, Modifier.weight(1f).testTag("inspect-open"),
                style = BtnStyle.QUIET, enabled = notes.isNotEmpty() && !busy, width = null) { report(open = true) }
        }
    }) {
        if (notes.isEmpty()) {
            Text("Point the camera at a problem, tap Mark a problem, draw a box round it and type a short note. Each one is pinned " +
                "to My spots, and Share report makes one page with every still, note, place and a map.", color = p.text, fontSize = 13.sp,
                modifier = Modifier.testTag("inspect-empty"))
            if (!canGrab) Text("No picture yet: link the drone or turn on demo mode.", color = p.caution, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        } else {
            notes.forEachIndexed { i, n -> NoteRow(app, i + 1, n) { app.inspections.remove(n.id) } }
            OutlinedTextField(title, { title = it.take(80) }, Modifier.fillMaxWidth().testTag("inspect-title"), singleLine = true,
                label = { Text("Report title") })
            Text(if (confirmClear) "Tap again to remove all ${notes.size} notes and stills (their pins stay in My spots)." else "Start a new inspection",
                color = if (confirmClear) p.caution else p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { if (confirmClear) { app.inspections.clear(); confirmClear = false } else confirmClear = true }
                    .padding(vertical = 8.dp).testTag("inspect-clear"))
        }
        problem?.let { Text(it, color = p.caution, fontSize = 12.sp) }
        Text("The report is one web page with the stills inside: it opens in any browser, and the browser's Print can save it as a PDF. " +
            "Places come from the drone's GPS, compass and camera tilt, so they are approximate.", color = p.secondary, fontSize = 12.sp,
            modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun NoteRow(app: AppState, number: Int, n: InspectionNote, onRemove: () -> Unit) {
    val p = LocalPalette.current
    val thumb by produceState<ImageBitmap?>(null, n.id) {
        value = withContext(Dispatchers.IO) {
            val f = app.inspections.photoFile(n.id)
            runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap() }.getOrNull()
        }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(6.dp)
        .testTag("inspect-row-${number - 1}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(4.dp)).background(p.base)) {
            thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
            BoxFrame(n.box, Modifier.fillMaxSize(), thick = 2f)
        }
        Column(Modifier.weight(1f)) {
            Text("$number. " + n.note.ifBlank { "No note" }, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            val spot = n.spot
            Text(when {
                spot != null -> Inspections.coords(spot) + (n.likelyErrorM?.let { ", ±" + Units.distance(it) } ?: "") + if (n.levelGround) ", level ground guess" else ""
                n.drone != null -> "Not placed; drone at " + Inspections.coords(n.drone!!)
                else -> "No place"
            } + (n.droneFile?.let { " · $it" } ?: ""), color = p.secondary, fontSize = 12.sp, maxLines = 2)
        }
        Box(Modifier.size(44.dp).clickable(onClick = onRemove).semantics { contentDescription = "Remove problem $number" }, contentAlignment = Alignment.Center) {
            Icon(DsIcons.Close, null, Modifier.size(18.dp), tint = p.secondary)
        }
    }
}

/**
 * The frozen still: drag across it to draw a box round the problem, type a short note, Save. The box can be redrawn as many
 * times as needed; only Save keeps anything.
 */
@Composable
fun MarkProblemView(modifier: Modifier, f: Freeze, onSave: (PicBox, String) -> Unit, onCancel: () -> Unit) {
    val p = LocalPalette.current
    var box by remember { mutableStateOf<PicBox?>(null) }
    var note by remember { mutableStateOf("") }
    // no footer: the buttons sit beside the picture so the still gets the panel's whole height on a phone
    CenterPanel("Mark a problem", onCancel, modifier.testTag("inspect-mark-view"), tag = if (f.demo) "DEMO STILL" else "FROZEN") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val aspect = f.image.width.toFloat() / f.image.height.coerceAtLeast(1)
            Box(Modifier.height(160.dp).aspectRatio(aspect).clip(RoundedCornerShape(6.dp)).border(1.dp, p.border, RoundedCornerShape(6.dp))
                .testTag("inspect-photo").pointerInput(Unit) {
                    var start = Offset.Zero
                    fun at(o: Offset) = PicBox.of(start.x / size.width.toDouble(), start.y / size.height.toDouble(), o.x / size.width.toDouble(), o.y / size.height.toDouble())
                    detectDragGestures(onDragStart = { start = it; box = at(it) }) { change, _ -> change.consume(); box = at(change.position) }
                }) {
                Image(f.image, "Frozen still", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                BoxFrame(box, Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f)) {
                Text(when {
                    f.unplaced != null -> "Can't be put on the ground (${f.unplaced}): it will be pinned where the drone was."
                    box?.usable == true -> "Drag again to redraw the box."
                    else -> "Drag across the picture to box the problem."
                }, color = if (f.unplaced != null) p.caution else p.text, fontSize = 12.sp, lineHeight = 14.sp, modifier = Modifier.testTag("inspect-hint"))
                Gap(4.dp)
                OutlinedTextField(note, { note = it.take(Inspections.NOTE_MAX) }, Modifier.fillMaxWidth().testTag("inspect-note"), maxLines = 2,
                    label = { Text("Note") }, placeholder = { Text("Cracked tile") })
                Gap(6.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DsButton("Cancel", null, Modifier.weight(1f).testTag("inspect-cancel"), style = BtnStyle.QUIET, width = null, onClick = onCancel)
                    DsButton("Save", DsIcons.Pin, Modifier.weight(1f).testTag("inspect-save"), style = BtnStyle.ACCENT,
                        enabled = box?.usable == true, width = null) { box?.let { onSave(it, note) } }
                }
            }
        }
    }
}

/** Decodes a still for the marking screen. */
fun stillImage(jpeg: ByteArray): ImageBitmap? = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.asImageBitmap()
