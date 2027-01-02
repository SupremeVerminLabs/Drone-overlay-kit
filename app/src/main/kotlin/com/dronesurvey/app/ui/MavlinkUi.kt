package com.dronesurvey.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.core.MavlinkOut

/**
 * Telemetry to a laptop (Menu › Share): the drone's position, attitude, battery and GPS as MAVLink over Wi-Fi, for
 * QGroundControl or Mission Planner to show. Send only: nothing the laptop sends back is read.
 */
@Composable
fun MavlinkPanel(modifier: Modifier, app: AppState, onClose: () -> Unit) {
    val p = LocalPalette.current
    val settings by app.settings.settings.collectAsState()
    val state by app.mavlink.state.collectAsState()
    var target by remember { mutableStateOf(settings.mavlinkTarget) }
    val parsed = MavlinkOut.target(target)
    val focus = LocalFocusManager.current
    CenterPanel("Telemetry to a laptop", onClose, modifier.testTag("mavlink-panel"), footer = {
        DsButton(if (state.sending) "Stop sending" else "Start sending", null, Modifier.fillMaxWidth().testTag("mavlink-start"),
            style = if (state.sending) BtnStyle.QUIET else BtnStyle.ACCENT, enabled = state.sending || parsed != null, width = null) {
            if (state.sending) app.mavlink.stop()
            else parsed?.let { app.settings.update { s -> s.copy(mavlinkTarget = target.trim()) }; app.mavlink.start(it) }
        }
    }) {
        Text(when {
            state.sending && state.retrying -> "Wi-Fi lost, retrying: nothing reaches ${state.to} until the phone is back on the laptop's network."
            state.sending && state.paused -> "Paused: no fresh data from the drone, so nothing is sent and the laptop shows the link as lost."
            state.sending -> "Sending to ${state.to} · ${state.packets} messages"
            state.problem != null -> state.problem!!
            else -> "Not sending."
        }, color = when { state.sending && (state.paused || state.retrying) -> p.caution; state.sending -> p.accent; state.problem != null -> p.caution; else -> p.text }, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("mavlink-line"))
        Gap(6.dp)
        OutlinedTextField(target, { target = it.take(40) }, Modifier.fillMaxWidth().testTag("mavlink-target"), singleLine = true, enabled = !state.sending,
            // Short label so it fits on one line at large font; what blank does is said under the box when it's blank.
            label = { Text("Laptop's address") }, placeholder = { Text("192.168.1.20") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
        if (parsed == null) Text("Type the laptop's IP address, with :port if it isn't ${MavlinkOut.DEFAULT_PORT}.", color = p.caution, fontSize = 12.sp)
        else if (target.isBlank()) Text("Blank sends the drone's live position to every device on this Wi-Fi, strangers too on a public or " +
            "shared network. Type the laptop's address there.", color = p.caution, fontSize = 12.sp, modifier = Modifier.testTag("mavlink-broadcast-note"))
        Gap(6.dp)
        Text("Open QGroundControl or Mission Planner on a laptop on the same Wi-Fi (or the phone's hotspot); it listens on port " +
            "${MavlinkOut.DEFAULT_PORT} and shows the drone on its map. Watching only: nothing the laptop sends is read, so it can't fly " +
            "the drone or change a setting; its Return, Land and mode buttons do nothing, and it lists \"${MavlinkOut.WATCH_ONLY_TEXT}\" " +
            "every 10 s. This phone shows there as vehicle ${app.mavlink.sysId}. It stops when the app closes.", color = p.secondary, fontSize = 12.sp)
    }
}
