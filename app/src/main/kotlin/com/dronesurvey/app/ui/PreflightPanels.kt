package com.dronesurvey.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.dronesurvey.core.BatteryBook
import com.dronesurvey.core.CheckState
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FlightWeather
import com.dronesurvey.core.Preflight
import com.dronesurvey.core.RemoteId
import com.dronesurvey.core.Sun
import com.dronesurvey.core.SunCall
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.TfrCheck
import com.dronesurvey.core.Traffic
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
    // the tick only makes it re-read: the clock is read here, so an answer that just arrived never counts as from the future
    val tick by produceState(0) { while (true) { delay(5_000); value++ } }
    return tick.let { System.currentTimeMillis() }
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
        Line(wind?.let { WindAloft.line(it, now) } ?: "No reading yet. Hover still for 5 s, 15 ft up or higher, and the app works out the wind from the drone's lean.",
            if (wind == null) p.secondary else p.text, modifier = Modifier.testTag("weather-wind-aloft"))
        Line("Rough: from DJI's top speed and tilt for this drone, not checked against a wind meter. Can be off by a third or more, most in gusts.", p.secondary, 12)
        Gap(6.dp)
        val sun = sunCall(app)
        Line(sun.line, verdictColor(p, sun.verdict), bold = true, modifier = Modifier.testTag("weather-sun"))
        for (r in sun.reasons) Line(r)
        Gap(6.dp)
        Line("Forecast for now and the next two hours, from Open-Meteo.com. Look at the sky too. Advice only: never blocks take-off.", p.secondary, 12)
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
        // four different things, each with who says it and when; never one answer
        val controlled = com.dronesurvey.core.AirspaceKinds.controlled(saved, here, now)
        Caption(controlled.title)
        AirspaceCheck.lines(saved, here, now).forEachIndexed { i, l -> Line(l, size = if (i == 0) 15 else 13, bold = i == 0) }
        Line(controlled.from, p.secondary, 12)
        val tfrs by app.tfrs.saved.collectAsState()
        val zones by app.flyZones.collectAsState()
        for (k in listOf(com.dronesurvey.core.AirspaceKinds.REGULATORY, com.dronesurvey.core.AirspaceKinds.temporary(tfrs, here, now), com.dronesurvey.core.AirspaceKinds.dji(zones, here, now))) {
            Gap(6.dp)
            Caption(k.title)
            Line(k.says, bold = true)
            Line(k.from, p.secondary, 12)
        }
        if (here == null) Line("No position yet. The app needs the drone's or the phone's GPS.", p.caution)
        problem?.let { Line(it, p.caution) }
        Gap(6.dp)
        Line("DroneSurvey can't ask the FAA for approval (LAANC); only FAA-approved companies can. The button opens the FAA's list of them.", p.secondary, 12)
    }
}

@Composable
fun ChecklistPanel(modifier: Modifier, app: AppState, t: Telemetry, model: DroneModel, onWeather: () -> Unit, onAirspace: () -> Unit, onClose: () -> Unit,
    onTfr: () -> Unit = {}, onTraffic: () -> Unit = {}, onSensors: () -> Unit = {}) {
    var flightCheck by remember { mutableStateOf(false) }
    if (flightCheck) { FlightCheckPanel(modifier, app, onClose = { flightCheck = false }); return }
    RefreshOnOpen(app)
    WantTraffic(app)
    val p = LocalPalette.current
    val ticks by app.ticks.collectAsState()
    val accepted by app.checkAccepted.collectAsState()
    val sensors by app.sensors.collectAsState()
    val airspace by app.airspace.saved.collectAsState()
    val tfrs by app.tfrs.saved.collectAsState()
    val planes by app.traffic.saved.collectAsState()
    val packNotes by app.flightLog.batteryNotes.collectAsState()
    val here = app.checkPlace()
    val now = nowMs()
    val items = Preflight.items(t, ticks, weatherCall(app, model), AirspaceCheck.lines(airspace, here, now)[0], sunCall(app),
        TfrCheck.lines(tfrs, here, now)[0], Traffic.lines(planes, here, app.droneAltFt(), now)[0], accepted,
        com.dronesurvey.core.SensorCheck.summary(com.dronesurvey.core.SensorCheck.rows(sensors, t)), BatteryBook.check(t, packNotes))
    CenterPanel("Pre-flight checklist", onClose, modifier.testTag("checklist-panel")) {
        for (i in items) {
            val word = when (i.state) {
                CheckState.OK -> "OK"; CheckState.LOOK -> "Check"; CheckState.UNKNOWN -> "Unknown"; CheckState.TICKED -> "Done"; CheckState.TO_DO -> "To do"
                CheckState.ACCEPTED -> "Accepted"
            }
            val tag = Modifier.testTag("check-${i.key}")
            // a Check or Unknown row can be accepted: it reads Accepted until its answer changes, and the flight log notes it
            if (i.state in Preflight.ACCEPTABLE) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { CheckRow(i, word, tag, ticks, app, onWeather, onAirspace, onTfr, onTraffic, onSensors) }
                DsButton("Accept", null, Modifier.testTag("check-accept-${i.key}"), style = BtnStyle.QUIET, width = 96.dp) { app.acceptCheck(i) }
            } else CheckRow(i, word, tag, ticks, app, onWeather, onAirspace, onTfr, onTraffic, onSensors)
            Gap(6.dp)
        }
        PanelRow(DsIcons.Checklist, "Flight check", "Watch the drone on the ground, motors off. Not part of this list.", Modifier.testTag("check-flight-check")) { flightCheck = true }
        Gap(6.dp)
        Line("Advice only. It never blocks take-off. Ticks and accepted rows clear when you take off.", p.secondary, 12)
    }
}

@Composable
private fun CheckRow(i: com.dronesurvey.core.CheckItem, word: String, tag: Modifier, ticks: Set<String>, app: AppState,
                     onWeather: () -> Unit, onAirspace: () -> Unit, onTfr: () -> Unit, onTraffic: () -> Unit, onSensors: () -> Unit) {
    val p = LocalPalette.current
    when {
        i.byHand -> PanelRow(null, "${i.label}: $word", i.detail, tag, checked = i.state == CheckState.TICKED) { app.ticks.value = if (i.key in ticks) ticks - i.key else ticks + i.key }
        i.key == "weather" -> PanelRow(null, "${i.label}: $word", i.detail, tag, onClick = onWeather)
        i.key == "airspace" -> PanelRow(null, "${i.label}: $word", i.detail, tag, onClick = onAirspace)
        i.key == "tfr" -> PanelRow(null, "${i.label}: $word", i.detail, tag, onClick = onTfr)
        i.key == "traffic" -> PanelRow(null, "${i.label}: $word", i.detail, tag, onClick = onTraffic)
        i.key == "sensors" -> PanelRow(null, "${i.label}: $word", i.detail, tag, onClick = onSensors)
        else -> androidx.compose.foundation.layout.Column(tag) {
            Line("${i.label}: $word", when (i.state) { CheckState.OK -> p.accent; CheckState.LOOK -> p.caution; else -> p.secondary }, bold = true)
            Line(i.detail, p.secondary, 11)
        }
    }
}

/** While shown, planes are looked up every 15 s on the ground too. */
@Composable
private fun WantTraffic(app: AppState) = DisposableEffect(app) {
    app.trafficWanted.value++
    app.refreshTraffic(force = false)
    onDispose { app.trafficWanted.value-- }
}

/** Opens a web page without handing the remote to DJI Fly. */
private fun openPage(ctx: android.content.Context, url: String, onMessage: (String?) -> Unit) {
    MainActivity.ownScreenOpen = true
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        .onFailure { MainActivity.ownScreenOpen = false; onMessage("No web browser found on this phone.") }
}

/** The take-off hold's lines for temporary restrictions and planes: shown, never used to allow or block anything. */
@Composable
fun airNotes(app: AppState): List<Pair<String, Boolean>> {
    val tfrs by app.tfrs.saved.collectAsState()
    val planes by app.traffic.saved.collectAsState()
    val here = app.checkPlace()
    val now = nowMs()
    LaunchedEffect(app) { app.refreshTraffic(force = false) }
    val tfr = TfrCheck.lines(tfrs, here, now)[0]
    val traffic = Traffic.lines(planes, here, app.droneAltFt(), now)[0]
    // true: worth a caution colour
    return listOf("Temporary restrictions: $tfr" to !tfr.startsWith("No "), "Planes: $traffic" to (!traffic.startsWith("No ") && !traffic.startsWith("Unknown")))
}

@Composable
fun TfrPanel(modifier: Modifier, app: AppState, onMessage: (String?) -> Unit, onClose: () -> Unit) {
    RefreshOnOpen(app)
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val saved by app.tfrs.saved.collectAsState()
    val problem by app.tfrs.problem.collectAsState()
    val busy by app.tfrs.busy.collectAsState()
    val here = app.checkPlace()
    val now = nowMs()
    CenterPanel("Temporary restrictions", onClose, modifier.testTag("tfr-panel"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DsButton(if (busy) "Checking…" else "Check again", null, Modifier.weight(1f), style = BtnStyle.QUIET, enabled = !busy && here != null, width = null) { app.refreshChecks(force = true) }
            DsButton("FAA TFR page", null, Modifier.weight(1f), style = BtnStyle.ACCENT, width = null) { openPage(ctx, TfrCheck.PAGE_URL, onMessage) }
        }
    }) {
        TfrCheck.lines(saved, here, now).forEachIndexed { i, l -> Line(l, size = if (i == 0) 15 else 13, bold = i == 0) }
        saved?.let { Line("Checked ${it.ageText(here, now, TfrCheck.MAX_MOVE_M)}", p.secondary, 12) }
        if (here == null) Line("No position yet. The app needs the drone's or the phone's GPS.", p.caution)
        problem?.let { Line(it, p.caution) }
        Gap(6.dp)
        Line("From tfr.faa.gov, drawn in orange on the map. Advice only: never blocks take-off or changes DJI's fly zones.", p.secondary, 12)
    }
}

@Composable
fun TrafficPanel(modifier: Modifier, app: AppState, onClose: () -> Unit) {
    WantTraffic(app)
    val p = LocalPalette.current
    val saved by app.traffic.saved.collectAsState()
    val problem by app.traffic.problem.collectAsState()
    val busy by app.traffic.busy.collectAsState()
    val t by app.telemetry.collectAsState()
    val here = app.checkPlace()
    val now = nowMs()
    CenterPanel("Nearby planes", onClose, modifier.testTag("traffic-panel"), footer = {
        DsButton(if (busy) "Checking…" else "Check again", null, Modifier.fillMaxWidth(), style = BtnStyle.ACCENT, enabled = !busy && here != null, width = null) { app.refreshTraffic(force = true) }
    }) {
        val lines = Traffic.lines(saved, here, app.droneAltFt(), now)
        lines.forEachIndexed { i, l -> Line(l, size = if (i == 0) 15 else 13, bold = i == 0) }
        // an out-of-date answer already says when it was checked
        saved?.takeUnless { lines[0].startsWith("Unknown now") }?.let { Line("Checked ${it.ageText(here, now, Traffic.MAX_MOVE_M)}", p.secondary, 12) }
        if (here == null) Line("No position yet. The app needs the drone's or the phone's GPS.", p.caution)
        problem?.let { Line(it, p.caution) }
        if (t.connected && com.dronesurvey.core.DroneSpecs.of(t.model)?.airSense == true) {
            Gap(6.dp)
            val a = t.airSense
            Line(when {
                a == null -> "AirSense: no reports from the drone yet. It may not pass them to this app."
                now - a.atMs > 10_000 -> "AirSense: the last report is old."
                (a.level ?: 0) <= 0 && a.planes.isEmpty() -> "AirSense: no planes reported."
                else -> "AirSense: ${a.planes.size} ${if (a.planes.size == 1) "plane" else "planes"}, warning level ${a.level ?: "unknown"} of 4."
            }, p.text, bold = true)
        }
        Gap(6.dp)
        Line("${Traffic.ATTRIBUTION}, every 15 s in flight and while this is open; only the drone's place is sent. Advice only: give way to manned aircraft.", p.secondary, 12)
    }
}

/** Other drones heard through their Remote ID. Off until the pilot starts it here; Android asks for Nearby devices and Location first. */
@Composable
fun RemoteIdPanel(modifier: Modifier, app: AppState, onClose: () -> Unit) {
    val p = LocalPalette.current
    val settings by app.settings.settings.collectAsState()
    val drones by app.remoteId.drones.collectAsState()
    val listening by app.remoteId.listening.collectAsState()
    val problem by app.remoteId.problem.collectAsState()
    val t by app.telemetry.collectAsState()
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        refused = !r.values.all { it }
        if (!refused) app.settings.update { it.copy(remoteIdListen = true) }
    }
    val on = settings.remoteIdListen
    val now = nowMs()
    CenterPanel("Other drones", onClose, modifier.testTag("remote-id-panel"), footer = {
        DsButton(if (on) "Stop listening" else "Listen for Remote ID", null, Modifier.fillMaxWidth().testTag("remote-id-switch"),
            style = if (on) BtnStyle.QUIET else BtnStyle.ACCENT, width = null) {
            when {
                on -> app.settings.update { it.copy(remoteIdListen = false) }
                app.remoteId.allowed() -> app.settings.update { it.copy(remoteIdListen = true) }
                else -> { MainActivity.ownScreenOpen = true; ask.launch(app.remoteId.permissions()) }   // Android's prompt is not a switch to DJI Fly
            }
        }
    }) {
        val own = if (t.connected && t.stateFresh) t.position else app.checkPlace()
        RemoteId.lines(drones, own, if (t.connected) t.heightM else null, on && listening, now).forEachIndexed { i, l -> Line(l, size = if (i == 0) 15 else 13, bold = i == 0) }
        if (on) problem?.let { Line(it, p.caution) }
        if (refused) Line("Android didn't allow it. You can allow Nearby devices and Location for this app in Android's settings.", p.caution)
        if (settings.demo && on) Line("Demo mode adds a pretend drone circling to the north-east.", p.secondary, 12)
        Gap(6.dp)
        Line("Hears other drones' Remote ID over Bluetooth and Wi-Fi: pink on the map, with a line to their pilot. " +
            "Listening only: your drone's own Remote ID is unchanged. Drones without Remote ID don't show, so none heard doesn't mean none there.", p.secondary, 12)
    }
}

/** Menu › Settings › Game controller: which button does what. A paired controller just works; there is nothing to switch on. */
@Composable
fun GamepadPanel(modifier: Modifier, onClose: () -> Unit) {
    val p = LocalPalette.current
    CenterPanel("Game controller", onClose, modifier.testTag("gamepad-panel")) {
        Line("Pair a Bluetooth game controller with the phone and its buttons work the camera, like the buttons on the right of the screen.", size = 14)
        Gap(6.dp)
        for (l in com.dronesurvey.core.Gamepad.GUIDE) Line(l, size = 14, bold = true)
        Gap(6.dp)
        Line("No button flies the drone. Fly with the remote as usual.", p.secondary, 12)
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

/** The first-run guide. Crash reports stay off unless the pilot turns them on here or in Menu > Settings. */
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
