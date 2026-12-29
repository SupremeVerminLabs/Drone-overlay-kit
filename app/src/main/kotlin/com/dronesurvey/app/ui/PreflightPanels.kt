package com.dronesurvey.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.CrashReports
import com.dronesurvey.app.MainActivity
import com.dronesurvey.core.AirspaceCheck
import com.dronesurvey.core.CheckState
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FlightWeather
import com.dronesurvey.core.Preflight
import com.dronesurvey.core.Sun
import com.dronesurvey.core.SunCall
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import com.dronesurvey.core.Verdict
import com.dronesurvey.core.WeatherCall
import com.dronesurvey.core.WindAloft
import kotlinx.coroutines.delay

/** Only Go is in the "good" colour; unknown and old are grey and say so in words. */
fun verdictColor(p: Palette, v: Verdict): Color = when (v) {
    Verdict.GO -> p.accent
    Verdict.CAUTION -> p.caution
    Verdict.NO_GO -> p.rec
    Verdict.UNKNOWN -> p.secondary
}

/** The clock, so an answer turns old on screen without a tap. */
@Composable
private fun nowMs(): Long {
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(5_000); value = System.currentTimeMillis() } }
    return now
}

@Composable
fun weatherCall(app: AppState, model: DroneModel): WeatherCall {
    val saved by app.weather.saved.collectAsState()
    return FlightWeather.call(saved, app.checkPlace(), nowMs(), model)
}

/** Whether the light suits mapping photos here and now. */
@Composable
fun sunCall(app: AppState): SunCall = Sun.call(app.checkPlace(), nowMs())

@Composable
private fun Line(text: String, color: Color = LocalPalette.current.text, size: Int = 13, bold: Boolean = false, modifier: Modifier = Modifier) =
    Text(text, color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else null, modifier = modifier)

/** Opening a panel looks up what is missing or old, in the air too. */
@Composable
private fun RefreshOnOpen(app: AppState) = LaunchedEffect(app) { app.refreshChecks(force = false) }

@Composable
fun WeatherPanel(modifier: Modifier, app: AppState, model: DroneModel, onClose: () -> Unit) {
    RefreshOnOpen(app)
    val p = LocalPalette.current
    val saved by app.weather.saved.collectAsState()
    val problem by app.weather.problem.collectAsState()
    val busy by app.weather.busy.collectAsState()
    val here = app.checkPlace()
    val now = nowMs()
    val call = weatherCall(app, model)
    CenterPanel("Flight weather", onClose, modifier.testTag("weather-panel"), footer = {
        DsButton(if (busy) "Checking…" else "Check again", null, Modifier.fillMaxWidth(), style = BtnStyle.ACCENT, enabled = !busy && here != null, width = null) { app.refreshChecks(force = true) }
    }) {
        Text(call.verdict.label, color = verdictColor(p, call.verdict), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("weather-verdict"))
        for (r in call.reasons) Line(r, bold = true)
        if (here == null) Line("No position yet. The app needs the drone's or the phone's GPS.", p.caution)
        problem?.let { Line(it, p.caution) }
        saved?.let { s ->
            val w = s.value
            fun mph(v: Double?) = v?.let { Units.mph(it) } ?: "not reported"
            Gap(6.dp)
            Line("Checked ${s.ageText(here, now, FlightWeather.MAX_MOVE_M)}", p.secondary, 12)
            Line("Wind near the ground: ${mph(w.windLowMs)}")
            Line("Wind at 260 ft: ${mph(w.wind80Ms)}")
            Line("Wind at 400 ft: ${mph(w.wind120Ms)}")
            Line("Gusts: ${mph(w.gustMs)}")
            Line("Chance of rain: ${w.rainPct?.let { "${it.toInt()}%" } ?: "not reported"}")
            Line("Temperature: ${w.tempC?.let(FlightWeather::temp) ?: "not reported"}")
            Line("Visibility: ${w.visibilityM?.let(Units::distance) ?: "not reported"}")
        }
        Gap(6.dp)
        Line("At the drone", bold = true)
        val wind by app.windAloft.collectAsState()
        Line(wind?.let { WindAloft.line(it, now) } ?: "No reading yet. Hover still for 5 seconds, 15 ft up or higher, and the app works out the wind from how far the drone leans.",
            if (wind == null) p.secondary else p.text, modifier = Modifier.testTag("weather-wind-aloft"))
        Line("A rough figure, worked out from DJI's top speed and tilt for this drone, not checked against a wind meter. It can be off by a third or more, most in gusts.", p.secondary, 12)
        Gap(6.dp)
        val sun = sunCall(app)
        Line(sun.line, verdictColor(p, sun.verdict), bold = true, modifier = Modifier.testTag("weather-sun"))
        for (r in sun.reasons) Line(r)
        Gap(6.dp)
        Line("A forecast for now and the next two hours, from Open-Meteo.com. Look at the sky too. This is advice and never blocks take-off.", p.secondary, 12)
    }
}

@Composable
fun AirspacePanel(modifier: Modifier, app: AppState, onMessage: (String?) -> Unit, onClose: () -> Unit) {
    RefreshOnOpen(app)
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val saved by app.airspace.saved.collectAsState()
    val problem by app.airspace.problem.collectAsState()
    val busy by app.airspace.busy.collectAsState()
    val here = app.checkPlace()
    val now = nowMs()
    CenterPanel("Airspace", onClose, modifier.testTag("airspace-panel"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DsButton(if (busy) "Checking…" else "Check again", null, Modifier.weight(1f), style = BtnStyle.QUIET, enabled = !busy && here != null, width = null) { app.refreshChecks(force = true) }
            DsButton("FAA approval page", null, Modifier.weight(1f), style = BtnStyle.ACCENT, width = null) {
                // looking at a web page isn't a switch to DJI Fly, so the remote stays with this app
                MainActivity.ownScreenOpen = true
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AirspaceCheck.LAANC_URL))) }
                    .onFailure { MainActivity.ownScreenOpen = false; onMessage("No web browser found on this phone.") }
            }
        }
    }) {
        AirspaceCheck.lines(saved, here, now).forEachIndexed { i, l -> Line(l, size = if (i == 0) 15 else 13, bold = i == 0) }
        saved?.let { Line("Checked ${it.ageText(here, now, AirspaceCheck.MAX_MOVE_M)}", p.secondary, 12) }
        if (here == null) Line("No position yet. The app needs the drone's or the phone's GPS.", p.caution)
        problem?.let { Line(it, p.caution) }
        Gap(6.dp)
        Line("DroneSurvey does not ask the FAA for approval. Only an FAA-approved company can do that (the FAA calls it LAANC). The button opens the FAA page that lists them.", p.secondary, 12)
    }
}

@Composable
fun ChecklistPanel(modifier: Modifier, app: AppState, t: Telemetry, model: DroneModel, onWeather: () -> Unit, onAirspace: () -> Unit, onClose: () -> Unit) {
    RefreshOnOpen(app)
    val p = LocalPalette.current
    val ticks by app.ticks.collectAsState()
    val airspace by app.airspace.saved.collectAsState()
    val items = Preflight.items(t, ticks, weatherCall(app, model), AirspaceCheck.lines(airspace, app.checkPlace(), nowMs())[0], sunCall(app))
    CenterPanel("Pre-flight checklist", onClose, modifier.testTag("checklist-panel")) {
        for (i in items) {
            val word = when (i.state) {
                CheckState.OK -> "OK"; CheckState.LOOK -> "Check"; CheckState.UNKNOWN -> "Unknown"; CheckState.TICKED -> "Done"; CheckState.TO_DO -> "To do"
            }
            val tag = Modifier.testTag("check-${i.key}")
            when {
                i.byHand -> PanelRow(null, "${i.label}: $word", i.detail, tag, checked = i.state == CheckState.TICKED) { app.ticks.value = if (i.key in ticks) ticks - i.key else ticks + i.key }
                i.key == "weather" -> PanelRow(null, "${i.label}: $word", i.detail, tag, onClick = onWeather)
                i.key == "airspace" -> PanelRow(null, "${i.label}: $word", i.detail, tag, onClick = onAirspace)
                else -> androidx.compose.foundation.layout.Column(tag) {
                    Line("${i.label}: $word", when (i.state) { CheckState.OK -> p.accent; CheckState.LOOK -> p.caution; else -> p.secondary }, bold = true)
                    Line(i.detail, p.secondary, 11)
                }
            }
            Gap(6.dp)
        }
        Line("Advice only. It never blocks take-off. Ticks clear when you take off.", p.secondary, 12)
    }
}

private val GUIDE = listOf(
    "What this app does" to listOf("It shows the drone's video with pins on it, and a map of what the camera sees.",
        "You fly with the remote's sticks, as usual. Take off, land and return home each need a one-second hold on screen."),
    "Connect the remote" to listOf("Turn on the drone and the remote, then plug the remote into this phone.",
        "If Android asks which app to use, pick DroneSurvey. If DJI Fly has the remote, close DJI Fly first."),
    "Try it safely" to listOf("Menu, Flight, Demo mode flies a pretend drone. Nothing is sent to a real one.",
        "Maps and layers are in Menu, Map & AR. Weather, airspace and the flight log are in Menu, Flight."),
    "Before each flight" to listOf("The pre-flight checklist shows battery, GPS, home point, weather and airspace in one place. It is in Menu, Flight."),
)

/** The first-run guide. Crash reports stay off unless the pilot turns them on here or in Menu > App. */
@Composable
fun GuidePanel(modifier: Modifier, crashReports: Boolean, onCrashReports: (Boolean) -> Unit, onChecklist: () -> Unit, onClose: () -> Unit) {
    var page by remember { mutableStateOf(0) }
    val last = page == GUIDE.size - 1
    val (title, text) = GUIDE[page]
    CenterPanel(title, onClose, modifier.testTag("guide-panel"), tag = "${page + 1} of ${GUIDE.size}", footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (page == 0) DsButton("Skip", null, Modifier.weight(1f), style = BtnStyle.QUIET, width = null, onClick = onClose)
            else DsButton("Back", null, Modifier.weight(1f), style = BtnStyle.QUIET, width = null) { page-- }
            if (last) DsButton("Open the checklist", null, Modifier.weight(1f), style = BtnStyle.ACCENT, width = null, onClick = onChecklist)
            else DsButton("Next", null, Modifier.weight(1f), style = BtnStyle.ACCENT, width = null) { page++ }
        }
    }) {
        for (l in text) { Line(l, size = 14); Gap(6.dp) }
        if (last) PanelRow(null, "Send crash reports?", "If the app crashes, tell the developer what broke. No location, names or files. Change it any time in Menu, App." +
            if (CrashReports.available) "" else " This build can't send them yet.", Modifier.testTag("guide-crash-reports"), checked = crashReports) { onCrashReports(!crashReports) }
    }
}
