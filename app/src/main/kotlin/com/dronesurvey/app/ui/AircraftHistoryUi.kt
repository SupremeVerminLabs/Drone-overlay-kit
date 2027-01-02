package com.dronesurvey.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.core.AircraftHistory
import com.dronesurvey.core.Evidence
import com.dronesurvey.core.HistoryFigure

/**
 * Menu › Records › Flight log › How each drone has flown (docs/AIRCRAFT_HISTORY.md): what the saved real flights say about each
 * model on each firmware. It reads the log and nothing else: there is nothing here to press that changes anything.
 */
@Composable
fun AircraftHistoryPanel(modifier: Modifier, app: AppState, onClose: () -> Unit) {
    val p = LocalPalette.current
    val flights by app.flightLog.flights.collectAsState()
    val checks by app.flightChecks.sessions.collectAsState()
    val notes by app.flightLog.batteryNotes.collectAsState()
    val profiles = remember(flights, checks) { AircraftHistory.of(flights, checks, System.currentTimeMillis()) }
    BackHandler(onBack = onClose)
    CenterPanel("How each drone has flown", onClose, modifier.testTag("history-panel")) {
        Text(AircraftHistory.NOT_LIMITS, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("history-limits"))
        Gap(6.dp)
        if (profiles.isEmpty()) Text("No real flights yet. Demo and simulator flights don't count.", color = p.secondary, fontSize = 13.sp, modifier = Modifier.testTag("history-empty"))
        for (a in profiles) {
            Text(a.title, color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("history-aircraft"))
            Text("${a.flights} flight${if (a.flights == 1) "" else "s"}" + if (a.leftOut == 0) "" else ", ${a.leftOut} left out: under ${AircraftHistory.MIN_FLIGHT_SEC / 60} minutes, or the take-off or landing wasn't seen",
                color = p.secondary, fontSize = 12.sp)
            Gap(4.dp)
            Figure(a.power, "flight")
            Figure(a.perKm, "flight")
            for (b in a.packs) Figure(b.figure, "flight", b.serial?.let { s -> notes?.of(s)?.name ?: "battery $s" } ?: "battery number not reported")
            Figure(a.reportGap, "hand-flown check")
            Gap(8.dp)
        }
        Text("It takes at least ${AircraftHistory.MIN_SAMPLES} flights from the last ${AircraftHistory.OLD_MS / 86_400_000L} days that agree with each other. ${AircraftHistory.MIXED}",
            color = p.secondary, fontSize = 12.sp, modifier = Modifier.testTag("history-how"))
    }
}

@Composable
private fun Figure(f: HistoryFigure, what: String, of: String? = null) {
    val p = LocalPalette.current
    val enough = f.evidence == Evidence.ENOUGH
    // one block, so a page never ends between a figure and what it rests on
    Column(Modifier.testTag("history-figure")) {
        Text(f.label + (of?.let { " · $it" } ?: ""), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(f.headline, color = if (enough) p.text else p.caution, fontSize = 13.sp)
        Text(f.basis(what), color = p.secondary, fontSize = 12.sp)
    }
    Gap(6.dp)
}
