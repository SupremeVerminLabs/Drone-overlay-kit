package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.core.LiveStream

/**
 * Live stream (Menu › Share): the drone's video out to an RTMP server, for a client or a team watching on YouTube or their
 * own server. The address holds a private stream key, so it is shown dotted and kept on this phone only.
 */
@Composable
fun LiveStreamPanel(modifier: Modifier, app: AppState, onClose: () -> Unit) {
    val p = LocalPalette.current
    val settings by app.settings.settings.collectAsState()
    val shownDrone by app.source.collectAsState()
    val state by DjiDrone.liveStream.collectAsState()
    // a stream started before demo mode was switched on is still going out, so Stop has to reach the real drone's
    val source = if (state.streaming) DjiDrone else shownDrone
    var url by remember { mutableStateOf(settings.liveUrl) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val localOn by com.dronesurvey.app.data.LocalData.on.collectAsState()
    val localOff = if (localOn) com.dronesurvey.app.data.LocalData.blocked("Live streaming") else null
    val bad = localOff ?: LiveStream.problem(url)
    val focus = LocalFocusManager.current
    CenterPanel("Live stream", onClose, modifier.testTag("live-panel"), footer = {
        DsButton(when { state.streaming -> "Stop streaming"; busy -> "Starting…"; else -> "Start streaming" }, null,
            Modifier.fillMaxWidth().testTag("live-start"), style = if (state.streaming) BtnStyle.QUIET else BtnStyle.ACCENT,
            enabled = state.streaming || (!busy && bad == null), width = null) {
            if (state.streaming) { source.stopLiveStream(); return@DsButton }
            app.settings.update { it.copy(liveUrl = url.trim()) }
            busy = true; note = null
            source.startLiveStream(url) { e -> busy = false; note = e }
        }
    }) {
        Text(LiveStream.line(state), color = if (state.streaming) p.accent else p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("live-line"))
        Gap(6.dp)
        OutlinedTextField(url, { url = it.take(400) }, Modifier.fillMaxWidth().testTag("live-url"), singleLine = true, enabled = !state.streaming,
            label = { Text("Server address with stream key (rtmp://…)") },
            // the stream key is private: dotted like a password, and never shown in full anywhere else
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            // in landscape the keyboard covers the panel: Done puts it away so Start shows
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
        if (url.isNotBlank()) Text("Sends to " + LiveStream.shown(url), color = p.secondary, fontSize = 12.sp)
        localOff?.let { Text(it, color = p.caution, fontSize = 12.sp, modifier = Modifier.testTag("live-local-data")) }
        if (url.isNotBlank() && bad != null && localOff == null) Text(bad, color = p.caution, fontSize = 12.sp)
        note?.let { Text(it, color = p.caution, fontSize = 12.sp, modifier = Modifier.testTag("live-note")) }
        Gap(6.dp)
        Text("Paste the server address and stream key your streaming service gives for \"streaming software\", joined with a /. " +
            "The video goes from this phone over its internet, so it uses mobile data; the drone flies as usual and the phone's " +
            "microphone stays off. Nothing is sent until you press Start.", color = p.secondary, fontSize = 12.sp)
    }
}

/** In the top bar the whole time video is going out, in every view and over every panel (Menu › Share › Live stream stops it). */
@Composable
fun LiveBadge(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.height(32.dp).clip(RoundedCornerShape(6.dp)).background(p.rec).padding(horizontal = 8.dp).testTag("live-badge")
        .semantics(mergeDescendants = true) { contentDescription = "Live: the drone's video is being streamed" }, contentAlignment = Alignment.Center) {
        Text("LIVE", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}
