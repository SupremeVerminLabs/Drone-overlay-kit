package com.dronesurvey.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.MainActivity
import com.dronesurvey.core.AircraftRecord
import com.dronesurvey.core.BatteryRecord
import com.dronesurvey.core.Flight
import com.dronesurvey.core.FlightLogFormat
import com.dronesurvey.core.ServicePart
import com.dronesurvey.core.Units
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

private val WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.US)
private fun time(ms: Long) = WHEN.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))
private const val NONE = "not reported"

/** Flight log: every flight, each battery's history, and exports saved where the pilot picks. */
@Composable
fun FlightLogPanel(modifier: Modifier, app: AppState, onMessage: (String?) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val flights by app.flightLog.flights.collectAsState()
    val problem by app.flightLog.problem.collectAsState()
    var batteries by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Long?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val text = pending; pending = null
        if (uri != null && text != null) scope.launch {
            runCatching { app.flightLog.export(uri, text) }.onSuccess { onMessage("Saved.") }.onFailure { onMessage("Couldn't save the file: ${it.message}") }
        }
    }
    fun export(name: String, text: String) { pending = text; MainActivity.ownScreenOpen = true; saver.launch(name) }

    val f = flights.firstOrNull { it.startMs == open }
    if (f != null) {
        val stamp = "DroneSurvey-flight-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(f.startMs))
        CenterPanel(time(f.startMs), { open = null }, modifier.testTag("flight-detail"), footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DsButton("Save GPX", null, Modifier.weight(1f), style = BtnStyle.QUIET, enabled = f.track.isNotEmpty(), width = null) { export("$stamp.gpx", FlightLogFormat.gpx(f)) }
                DsButton("Save KML", null, Modifier.weight(1f), style = BtnStyle.QUIET, enabled = f.track.isNotEmpty(), width = null) { export("$stamp.kml", FlightLogFormat.kml(f)) }
                // the detailed track (five points a second, battery and signal) in Litchi's log layout: Airdata's upload page
                // takes it, and the PC planner's Flights import reads its link columns (docs/FLIGHT_IMPORT.md)
                DsButton("Save track", null, Modifier.weight(1f).testTag("flight-airdata"), style = BtnStyle.QUIET, width = null) {
                    scope.launch {
                        val csv = runCatching { app.tracks.forFlight(f.startMs, f.endMs) }.getOrNull()
                        if (csv == null) onMessage("No detailed track was recorded for this flight.") else export(csv.first, csv.second)
                    }
                }
            }
        }) { FlightFacts(f) }
        return
    }
    CenterPanel("Flight log", onClose, modifier.testTag("flight-log-panel"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DsButton(if (batteries) "Show flights" else "Show batteries", null, Modifier.weight(1f), style = BtnStyle.QUIET, width = null) { batteries = !batteries }
            DsButton("Save all as CSV", null, Modifier.weight(1f), style = BtnStyle.ACCENT, enabled = flights.isNotEmpty(), width = null) { export("DroneSurvey-flights.csv", FlightLogFormat.csv(flights)) }
        }
    }) {
        problem?.let { Text(it, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(6.dp) }
        if (batteries) {
            val books = FlightLogFormat.batteries(flights)
            if (books.isEmpty()) Text("No battery history yet. Demo flights don't count.", color = p.secondary, fontSize = 13.sp)
            for (b in books) { BatteryFacts(b); Gap(10.dp) }
        } else {
            AircraftFacts(app, onMessage)
            if (flights.isEmpty()) Text("No flights yet. Each one is saved here by itself, on this phone only.", color = p.secondary, fontSize = 13.sp)
            for (x in flights) {
                PanelRow(null, time(x.startMs) + if (x.demo) " · Demo" else "", Units.clock(x.durationSec) + " long · " + x.drone + if (x.landed) "" else " · still flying, or landing not seen",
                    Modifier.testTag("flight-row")) { open = x.startMs }
                Gap(6.dp)
            }
        }
    }
}

@Composable
private fun FlightFacts(f: Flight) {
    val p = LocalPalette.current
    val lines = listOfNotNull(
        if (f.demo) "Demo or simulator flight. Not counted in the battery book." else null,
        if (f.landed) "Landed ${time(f.endMs)}" else "Still flying, or landing not seen. Last saved ${time(f.endMs)}",
        "Drone: ${f.drone}",
        "Flight time: ${Units.clock(f.durationSec)}",
        "Highest: ${f.maxHeightM?.let(Units::ft) ?: NONE}",
        "Farthest from home: ${f.maxDistanceM?.let(Units::distance) ?: NONE}",
        "Take-off place: ${f.takeoff?.let { "%.5f, %.5f".format(Locale.US, it.lat, it.lon) } ?: "not seen"}",
        "Battery: ${f.startBatteryPct?.let { "$it%" } ?: NONE} to ${f.endBatteryPct?.let { "$it%" } ?: NONE}",
        "Battery number: ${f.batterySerial ?: NONE}",
        "Battery power: " + (com.dronesurvey.core.PowerSummary.of(f)?.let { "%.2f Wh used, %d W average, %d W peak".format(Locale.US, it.energyWh, it.avgW.toInt(), it.peakW.toInt()) } ?: NONE),
    )
    for (l in lines) Text(l, color = p.text, fontSize = 13.sp)
    if (f.notes.isNotEmpty()) {
        Text("Warnings accepted and notes (${f.notes.size})", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("flight-accepted"))
        for (n in f.notes) Text(n, color = p.secondary, fontSize = 12.sp)
    }
}

@Composable
private fun BatteryFacts(b: BatteryRecord) {
    val p = LocalPalette.current
    Text(b.serial?.let { "Battery $it" } ?: "Battery number not reported", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth())
    Text("${b.flights.size} flight${if (b.flights.size == 1) "" else "s"}, ${Units.clock(b.totalSec)} in the air", color = p.text, fontSize = 13.sp)
    for (f in b.flights.asReversed()) Text("${time(f.startMs)}: charge cycles ${f.batteryCycles ?: NONE}, life left ${f.batteryLifePct?.let { "$it%" } ?: NONE}, full charge ${f.batteryCapacityMah?.let { "$it mAh" } ?: NONE}",
        color = p.secondary, fontSize = 12.sp)
}

/** Matrice-style maintenance record per drone: totals, and flight hours since each part was marked serviced. On the phone only. */
@Composable
private fun AircraftFacts(app: AppState, onMessage: (String?) -> Unit) {
    val p = LocalPalette.current
    val flights by app.flightLog.flights.collectAsState()
    val serviced by app.flightLog.serviced.collectAsState()
    val drones = remember(flights) { AircraftRecord.of(flights) }
    Text("Aircraft", color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("aircraft"))
    if (drones.isEmpty()) { Text("No aircraft record yet. Demo flights don't count.", color = p.secondary, fontSize = 13.sp); Gap(10.dp); return }
    for (a in drones) {
        Text(a.drone, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("${a.flights.size} flight${if (a.flights.size == 1) "" else "s"}, %.1f h in the air, ${Units.distance(a.flownM)} flown".format(Locale.US, a.totalSec / 3600.0),
            color = p.text, fontSize = 13.sp)
        for (part in ServicePart.entries) {
            val at = serviced[part.key(a.drone)]
            val due = a.due(part, at)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${part.label}: %.1f h since ".format(Locale.US, a.hoursSince(at)) + (at?.let { "serviced ${time(it)}" } ?: "the first flight (not marked yet)") +
                    if (due) " · check due" else "", color = if (due) p.caution else p.secondary, fontSize = 12.sp,
                    fontWeight = if (due) FontWeight.Bold else null, modifier = Modifier.weight(1f).testTag("aircraft-part"))
                DsButton("Mark serviced", null, Modifier.testTag("aircraft-mark"), style = BtnStyle.QUIET, width = null) {
                    app.flightLog.markServiced(part.key(a.drone), System.currentTimeMillis()); onMessage("${part.label} marked serviced.")
                }
            }
            Gap(4.dp)
        }
        Gap(10.dp)
    }
    Text("Check due after about ${ServicePart.entries.joinToString(", ") { "%.0f h (%s)".format(Locale.US, it.everyH, it.label.lowercase(Locale.US)) }} of flying. " +
        "Rules of thumb, not DJI figures: DJI publishes no service hours for these drones. Still check propellers before every flight.",
        color = p.secondary, fontSize = 12.sp)
    Gap(10.dp)
}
