package com.dronesurvey.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.MainActivity
import com.dronesurvey.app.data.FlightTracks
import com.dronesurvey.app.data.WeatherCheck
import com.dronesurvey.core.FlightSafety
import com.dronesurvey.core.Flyability
import com.dronesurvey.core.Flyable
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Telemetry
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Flight tracks: each flight recorded from motors on to motors off, five points a second, kept on this phone. Share one as
 * CSV (Litchi's log layout, for Airdata or Open DroneLog), GPX or KML. Nothing here talks to the drone.
 */
@Composable
fun FlightTracksPanel(modifier: Modifier, app: AppState, toast: (String?) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val flights by app.tracks.flights.collectAsState()
    var picked by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { app.tracks.reload() }
    val when_ = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US).withZone(ZoneId.systemDefault())
    CenterPanel("Flight tracks", onClose, modifier.testTag("flight-tracks-panel")) {
        if (flights.isEmpty()) Text("No flights yet. Each flight is recorded from motors on to motors off, on this phone only.",
            color = p.secondary, fontSize = 13.sp)
        for (f in flights) {
            val s = f.summary
            val title = (s?.let { when_.format(Instant.ofEpochMilli(it.startEpochMs)) + " · " + minutes(it.durationMs) } ?: f.id) +
                (if (f.recording) " · recording" else "") + (if (f.demo) " · demo" else "")
            val sub = s?.let { listOfNotNull(it.maxHeightM?.let { h -> "up to " + FlightSafety.ft(h) }, it.maxDistanceM?.let { d -> FlightSafety.ft(d) + " out" },
                String.format(Locale.US, "%.2f mi flown", it.travelledM / 1609.344)).joinToString(" · ") } ?: "No points yet"
            PanelRow(DsIcons.Route, title, sub, Modifier.testTag("track-${f.id}")) { picked = if (picked == f.id) null else f.id; confirmDelete = false }
            if (picked == f.id) {
                Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (fmt in FlightTracks.Format.entries) DsButton(fmt.label, null, Modifier.weight(1f).testTag("track-share-${fmt.ext}"), enabled = !busy && s != null, width = null) {
                        busy = true
                        scope.launch {
                            runCatching { app.tracks.export(f, fmt) }
                                .onSuccess { out ->
                                    MainActivity.ownScreenOpen = true
                                    runCatching { ctx.startActivity(app.tracks.shareIntent(out, fmt)) }
                                        .onFailure { MainActivity.ownScreenOpen = false; toast("Couldn't open sharing: ${it.message}") }
                                }
                                .onFailure { toast("Couldn't write the ${fmt.label} file: ${it.message}") }
                            busy = false
                        }
                    }
                    DsButton(if (confirmDelete) "Tap again to delete" else "Delete", null, Modifier.weight(1f).testTag("track-delete"),
                        style = if (confirmDelete) BtnStyle.DANGER else BtnStyle.QUIET, enabled = !f.recording, width = null) {
                        if (confirmDelete) { app.tracks.delete(f); picked = null; confirmDelete = false } else confirmDelete = true
                    }
                }
            }
            Gap(6.dp)
        }
        Text("Kept on this phone and never uploaded. CSV uses Litchi's log layout, which Airdata's upload page takes.", color = p.secondary, fontSize = 12.sp)
    }
}

private fun minutes(ms: Long): String = if (ms < 60_000) "${ms / 1000} s" else "${ms / 60_000} min"

/**
 * Weather check before flying: wind at 10, 80 and 120 m, gusts, rain, temperature, visibility and daylight for the next
 * hours at the drone (or the phone), judged against this drone's limits. Advice only: it never stops a flight.
 */
@Composable
fun WeatherPanel(modifier: Modifier, app: AppState, t: Telemetry, onClose: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var forecast by remember { mutableStateOf<WeatherCheck.Forecast?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val drone = t.position?.takeIf { it.valid }
    val at: LatLon? = drone ?: app.phoneLocation()
    fun load(force: Boolean) {
        val spot = at ?: run { error = "No position yet: link the drone or let the phone find its location."; return }
        busy = true; error = null
        scope.launch {
            runCatching { app.weather.forecast(spot, force) }.onSuccess { forecast = it }.onFailure { error = "Couldn't get the forecast: ${it.message}" }
            busy = false
        }
    }
    LaunchedEffect(Unit) { load(false) }
    val lim = Flyability.limits(t.model)
    val hourFmt = DateTimeFormatter.ofPattern("h a", Locale.US).withZone(ZoneId.systemDefault())
    CenterPanel("Weather check", onClose, modifier.testTag("weather-panel"), tag = if (drone != null) "AT THE DRONE" else "AT YOUR PHONE", footer = {
        DsButton(if (busy) "Checking…" else "Check again", null, Modifier.testTag("weather-refresh"), style = BtnStyle.QUIET, enabled = !busy, width = null) { load(true) }
    }) {
        error?.let { Text(it, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        val f = forecast
        if (f == null && error == null) Text("Getting the forecast…", color = p.secondary, fontSize = 13.sp)
        if (f != null) {
            for (h in f.hours.take(8)) {
                val v = Flyability.judge(h, lim)
                val color = when (v.level) { Flyable.GOOD -> p.accent; Flyable.CAUTION -> p.caution; Flyable.NOT_ADVISED -> p.danger }
                Row(Modifier.padding(vertical = 3.dp).testTag("weather-hour"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(hourFmt.format(Instant.ofEpochSecond(h.epochSec)), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 2.dp))
                    Text(v.level.label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(v.reasons.joinToString("; ").ifEmpty { windLine(h) }, color = p.secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                }
            }
            Gap(6.dp)
            Text("Judged against the ${t.model.label}'s wind limit of ${Flyability.speed(lim.maxWindMs)}. Advice only: it never stops a flight.",
                color = p.secondary, fontSize = 12.sp)
            Text(Flyability.ATTRIBUTION + ". Only a rounded position (about 1 km) is sent.", color = p.secondary, fontSize = 11.sp)
        }
    }
}

private fun windLine(h: com.dronesurvey.core.ForecastHour): String =
    listOfNotNull(h.wind120Ms?.let { "wind " + Flyability.speed(it) + " at 120 m" }, h.gust10Ms?.let { "gusts " + Flyability.speed(it) }).joinToString(", ")
