package com.dronesurvey.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.core.BatteryBook
import com.dronesurvey.core.BatteryNotes
import com.dronesurvey.core.Flight
import com.dronesurvey.core.Pack
import com.dronesurvey.core.PackMark
import com.dronesurvey.core.Units

private const val NONE = "not reported"
private const val SHORT = 10

/**
 * Flight log > Show batteries: each battery's history with the pilot's own name, flag and retired mark (core/BatteryBook.kt).
 * [onExport] null: nothing to export. Every child is one short row, so the panel can scroll or page.
 */
@Composable
fun BatteryBookPanel(modifier: Modifier, app: AppState, onFlights: () -> Unit, onExport: (() -> Unit)?, onClose: () -> Unit) {
    val p = LocalPalette.current
    val flights by app.flightLog.flights.collectAsState()
    val notes by app.flightLog.batteryNotes.collectAsState()
    val t by app.telemetry.collectAsState()
    val connected = BatteryBook.connected(t)
    val n = notes ?: BatteryNotes()
    val packs = remember(flights, n, connected) { BatteryBook.packs(flights, n, connected) }
    var open by remember { mutableStateOf<String?>(null) }
    // a battery with no flights or notes leaves the list when the link drops; its page stays, so nothing typed is lost
    val pack = packs.firstOrNull { key(it) == open } ?: open?.takeIf { it.isNotEmpty() }?.let { Pack(it, n.of(it), emptyList(), false) }
    BackHandler(enabled = pack != null) { open = null }
    if (pack != null) {
        CenterPanel(pack.title, { open = null }, modifier.imePadding().testTag("battery-page")) { PackPage(app, pack, n, ready = notes != null) }
        return
    }
    CenterPanel("Batteries", onClose, modifier.testTag("battery-book"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DsButton("Show flights", null, Modifier.weight(1f), style = BtnStyle.QUIET, width = null, onClick = onFlights)
            DsButton("Save all as CSV", null, Modifier.weight(1f), style = BtnStyle.ACCENT, enabled = onExport != null, width = null) { onExport?.invoke() }
        }
    }) {
        Problems(app)
        if (n.lost) {
            Text("Your saved battery names and flags couldn't be read. The damaged file is kept on this phone and nothing was written over it. Check your batteries and mark them again.",
                color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("battery-lost"))
            Gap(6.dp)
            DsButton("I've checked my batteries", null, Modifier.fillMaxWidth().testTag("battery-lost-seen"), style = BtnStyle.QUIET, width = null) { app.flightLog.lostNotesSeen() }
            Gap(6.dp)
        }
        if (BatteryBook.unreported(t)) { Text("The drone hasn't said which battery is in it.", color = p.secondary, fontSize = 13.sp); Gap(6.dp) }
        if (packs.isEmpty()) Text("No battery history yet. Demo flights don't count.", color = p.secondary, fontSize = 13.sp)
        for (b in packs) {
            PanelRow(DsIcons.Battery, listOfNotNull(b.title, "in the drone now".takeIf { b.inDrone }).joinToString(" · "),
                listOfNotNull("Retired".takeIf { b.mark.retiredMs != null }, "Flagged".takeIf { b.mark.flaggedMs != null }, flown(b)).joinToString(" · "),
                Modifier.testTag("battery-row")) { open = key(b) }
            Gap(6.dp)
        }
        Text("Names and marks are your own notes, kept on this phone and left out of the CSV. The app doesn't test batteries.", color = p.secondary, fontSize = 12.sp)
    }
}

/** Batteries with no serial number share one entry, so "" is free for it. */
private fun key(b: Pack) = b.serial ?: ""

private fun flown(b: Pack) = if (b.flights.isEmpty()) "No flights in the log" else "${b.flights.size} flight${if (b.flights.size == 1) "" else "s"}, ${Units.clock(b.totalSec)} in the air"

@Composable
private fun Problems(app: AppState) {
    val log by app.flightLog.problem.collectAsState()
    val own by app.flightLog.batteryProblem.collectAsState()
    for (x in listOfNotNull(log, own)) { Text(x, color = LocalPalette.current.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(6.dp) }
}

@Composable
private fun PackPage(app: AppState, b: Pack, notes: BatteryNotes, ready: Boolean) {
    val p = LocalPalette.current
    Problems(app)
    if (b.serial == null) Text("These flights came with no battery number. They may be from several batteries, so they can't be named or flagged.", color = p.secondary, fontSize = 13.sp)
    else if (!ready) Text("Reading your battery notes.", color = p.secondary, fontSize = 13.sp)
    else Marks(app, b.serial!!, b.mark, notes)
    Gap(8.dp)
    Text(listOfNotNull("In the drone now".takeIf { b.inDrone }, b.serial?.let { "Battery number $it" }, flown(b)).joinToString(" · "), color = p.text, fontSize = 13.sp)
    if (b.flights.isEmpty()) return
    fun figure(label: String, unit: String, of: (Flight) -> Int?) = "$label: " + (b.newest(of)?.let { (v, at) -> "$v$unit, reported ${BatteryBook.time(at)}" } ?: NONE)
    for (line in listOf(figure("Charge cycles", "") { it.batteryCycles }, figure("Life left", "%") { it.batteryLifePct }, figure("Full charge", " mAh") { it.batteryCapacityMah }))
        Text(line, color = p.text, fontSize = 13.sp, modifier = Modifier.testTag("battery-figure"))
    Gap(8.dp)
    Caption("Flights")
    var all by remember(b.serial) { mutableStateOf(false) }
    for (f in b.flights.asReversed().let { if (all) it else it.take(SHORT) })
        Text("${BatteryBook.time(f.startMs)}: charge cycles ${f.batteryCycles ?: NONE}, life left ${f.batteryLifePct?.let { "$it%" } ?: NONE}, full charge ${f.batteryCapacityMah?.let { "$it mAh" } ?: NONE}",
            color = p.secondary, fontSize = 12.sp)
    if (!all && b.flights.size > SHORT) { Gap(6.dp); DsButton("Show all ${b.flights.size} flights", null, style = BtnStyle.QUIET, width = null) { all = true } }
}

/** The pilot's name, flag and retired mark. Taking a mark off needs a second tap: one stray tap would lose a warning. */
@Composable
private fun Marks(app: AppState, serial: String, mark: PackMark, notes: BatteryNotes) {
    val p = LocalPalette.current
    var name by remember(serial, mark.name) { mutableStateOf(mark.name ?: "") }
    var why by remember(serial, mark.flaggedMs, mark.retiredMs) { mutableStateOf("") }
    var sure by remember(serial, mark) { mutableStateOf<String?>(null) }
    val taken = notes.nameTaken(serial, name)
    BatteryBook.said(mark)?.let {
        Text("$it ${BatteryBook.OWN_NOTE}", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("battery-said"))
        Gap(6.dp)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it.take(BatteryBook.NAME_MAX) }, Modifier.weight(1f).testTag("battery-name"), singleLine = true, label = { Text("Your name for it") })
        DsButton("Save", null, Modifier.testTag("battery-name-save"), style = BtnStyle.ACCENT, enabled = !taken && name.trim() != (mark.name ?: ""), width = 80.dp) {
            app.flightLog.noteBattery(serial) { it.named(name) }
        }
    }
    if (taken) Text("Another battery already has this name.", color = p.caution, fontSize = 12.sp, modifier = Modifier.testTag("battery-name-taken"))
    Gap(6.dp)
    if (mark.flaggedMs == null || mark.retiredMs == null) {
        OutlinedTextField(why, { why = it.take(BatteryBook.REASON_MAX) }, Modifier.fillMaxWidth().testTag("battery-why"), singleLine = true, label = { Text("Why (you can leave this out)") })
        Gap(6.dp)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DsButton(if (mark.flaggedMs == null) "Flag it" else if (sure == "flag") "Tap again to clear" else "Clear flag", null, Modifier.weight(1f).testTag("battery-flag"), style = BtnStyle.QUIET, width = null) {
            if (mark.flaggedMs == null) app.flightLog.noteBattery(serial) { it.flag(why, System.currentTimeMillis()) }
            else if (sure == "flag") app.flightLog.noteBattery(serial) { it.clearFlag() } else sure = "flag"
        }
        DsButton(if (mark.retiredMs == null) "Mark retired" else if (sure == "retired") "Tap again to use it" else "Back in use", null, Modifier.weight(1f).testTag("battery-retire"), style = BtnStyle.QUIET, width = null) {
            if (mark.retiredMs == null) app.flightLog.noteBattery(serial) { it.retire(why, System.currentTimeMillis()) }
            else if (sure == "retired") app.flightLog.noteBattery(serial) { it.backInUse() } else sure = "retired"
        }
    }
    Gap(4.dp)
    Text("A mark only adds a line to the pre-flight checklist. It never stops a flight.", color = p.secondary, fontSize = 12.sp)
}
