package com.dronesurvey.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.data.VoiceCapture
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.VoiceNotes
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One spoken field note at a time (core VoiceNotes): records while the Note button is held, then turns the words into text on
 * the phone where it can and pins the note in My spots where the middle of the picture met the ground when recording began.
 * It only reads the drone's state and the microphone; it holds no way to send anything to the drone.
 */
class VoiceNoteRecorder(private val app: AppState, private val scope: CoroutineScope, private val toast: (String?) -> Unit) {
    var recording by mutableStateOf(false); private set
    private var cap: VoiceCapture? = null
    private var file: File? = null
    private var where: Deferred<Pair<LatLon, String>?>? = null
    private var autoStop: Job? = null

    /** Starts recording; [locate] finds where the note is pinned (the camera centre on the ground, else the drone). */
    fun start(locate: suspend () -> Pair<LatLon, String>?): Boolean {
        if (recording) return false
        val now = System.currentTimeMillis()
        val f = File(app.voiceNotes.dir, VoiceNotes.fileName(now))
        val c = app.voiceNotes.capture()
        // a failed write ends the note at once, so the button stops showing it as recording
        if (!c.start(f) { scope.launch { finish(keep = true) } }) { toast("The microphone couldn't be opened, so no note was recorded."); return false }
        cap = c; file = f; recording = true
        where = scope.async { locate() }
        autoStop = scope.launch { delay(VoiceNotes.MAX_RECORD_MS); finish(keep = true) }
        return true
    }

    /** Stops recording: [keep] false throws it away (the finger slid off the button). */
    fun finish(keep: Boolean) {
        if (!recording) return
        recording = false
        autoStop?.cancel()
        val c = cap ?: return; val f = file ?: return; val at = where
        cap = null; file = null; where = null
        // NonCancellable: the microphone must be stopped even when the flight screen (and its scope) has just gone
        scope.launch(NonCancellable) {
            val ms = withContext(Dispatchers.IO) { c.stop() }
            when {
                !keep -> { withContext(Dispatchers.IO) { f.delete() }; at?.cancel(); toast("Voice note thrown away.") }
                ms < 0 -> {
                    withContext(Dispatchers.IO) { f.delete() }; at?.cancel()
                    toast("The voice note couldn't be saved: the phone's storage is full or can't be written. Nothing was pinned.")
                }
                ms < VoiceNotes.MIN_RECORD_MS -> {
                    withContext(Dispatchers.IO) { f.delete() }; at?.cancel()
                    toast("Too short to keep. Hold Note, speak, then let go.")
                }
                else -> {
                    val pin = at?.await()
                    if (pin == null) { withContext(Dispatchers.IO) { f.delete() }; toast("No drone position, so the note couldn't be pinned."); return@launch }
                    val words = runCatching { app.voiceNotes.transcribe(f) }.getOrNull()
                    app.kml.addSpot(pin.first, VoiceNotes.note(words, pin.second, f.name)).join()
                    val name = app.kml.spots().lastOrNull()?.name ?: "My spots"
                    toast("Voice note pinned as $name" + (words?.let { ": \"" + it.take(60) + "\"" }
                        ?: com.dronesurvey.app.data.VoiceNoteStore.noTextWhy?.let { ". $it" } ?: " (audio only, nothing heard)"))
                }
            }
        }
    }
}

/**
 * The Note button: hold it still for [VoiceNotes.ARM_MS] (a fill runs across it) before recording starts, so a brush past it
 * records nothing; let go to pin the note, slide off to throw it away. It only calls the recorder, never a flight control.
 */
@Composable
fun VoiceNoteButton(rec: VoiceNoteRecorder, app: AppState, enabled: Boolean, modifier: Modifier = Modifier,
                    toast: (String?) -> Unit, locate: suspend () -> Pair<LatLon, String>?) {
    val p = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    var arming by remember { mutableFloatStateOf(0f) }
    var armSince by remember { mutableLongStateOf(0L) }
    // the fill runs on the clock: a finger held still sends no touch events to move it
    LaunchedEffect(armSince) {
        arming = 0f
        if (armSince == 0L) return@LaunchedEffect
        val from = withFrameMillis { it }
        while (true) arming = ((withFrameMillis { it } - from).toFloat() / VoiceNotes.ARM_MS).coerceIn(0f, 1f)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        toast(if (ok) "Microphone allowed. Hold Note again to record." else "Voice notes need the microphone. You can allow it in Android's settings for this app.")
    }
    val latestEnabled by rememberUpdatedState(enabled)
    val latestLocate by rememberUpdatedState(locate)
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(rec.recording) {
        elapsed = 0
        if (!rec.recording) return@LaunchedEffect
        val from = withFrameMillis { it }
        while (true) elapsed = (withFrameMillis { it } - from) / 1000 * 1000
    }
    val shape = RoundedCornerShape(8.dp)
    val on = rec.recording
    // the line sits beside the button, not above it, so the button never moves under the finger when recording starts
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (on) Text("Recording " + clock(elapsed) + ". Let go to pin it, slide off to throw it away.",
            Modifier.padding(end = 6.dp).clip(RoundedCornerShape(6.dp)).background(p.surface.copy(alpha = 0.94f)).padding(horizontal = 8.dp, vertical = 4.dp)
                .testTag("voice-note-recording"),
            color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Box(Modifier.width(65.dp).height(48.dp).clip(shape)
            .background(if (on) p.rec else p.surface.copy(alpha = 0.94f))
            .border(1.5.dp, if (on) p.rec else p.border, shape)
            .testTag("voice-note")
            .semantics { contentDescription = if (on) "Recording a voice note: let go to pin it, slide off to throw it away" else "Voice note: hold to record, let go to pin it where the camera points" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    if (!latestEnabled) { toast("Voice notes need a fresh drone position."); return@awaitEachGesture }
                    if (!app.voiceNotes.micAllowed()) {
                        com.dronesurvey.app.MainActivity.ownScreenOpen = true   // the permission screen is not a switch to DJI Fly
                        ask.launch(Manifest.permission.RECORD_AUDIO); return@awaitEachGesture
                    }
                    fun outside(x: Float, y: Float, slack: Float) = x < -slack || y < -slack || x > size.width + slack || y > size.height + slack
                    // arming: the finger must stay down and on the button the whole time; a timeout (null) means it did
                    armSince = System.currentTimeMillis()
                    val broke = try {
                        withTimeoutOrNull(VoiceNotes.ARM_MS) {
                            var b = false
                            while (!b) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                c?.consume()
                                b = c == null || !c.pressed || outside(c.position.x, c.position.y, 0f)
                            }
                            b
                        }
                    } finally { armSince = 0L }
                    if (broke == true) { toast("Hold Note still to record a voice note."); return@awaitEachGesture }
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (!rec.start { latestLocate() }) return@awaitEachGesture
                    var keep = true
                    try {
                        while (rec.recording) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            c.consume()
                            if (!c.pressed) break
                            // a generous margin, so a thumb that rolls a little while talking doesn't lose the note
                            if (outside(c.position.x, c.position.y, 24.dp.toPx())) { keep = false; break }
                        }
                    } finally {
                        if (rec.recording) { rec.finish(keep); if (keep) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                    }
                }
            },
            contentAlignment = Alignment.Center) {
            // the arming fill, left to right, so the pilot sees the hold counting before anything records
            if (arming > 0f) Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(arming).background(p.accent.copy(alpha = 0.35f)))
            ChromeFont { Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(DsIcons.Mic, null, Modifier.size(18.dp), tint = if (on) p.text else if (enabled) p.text else p.secondary)
                Text(if (on) clock(elapsed) else "Note", color = if (on) p.text else if (enabled) p.text else p.secondary,
                    fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            } }
        }
    }
}

private fun clock(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }
