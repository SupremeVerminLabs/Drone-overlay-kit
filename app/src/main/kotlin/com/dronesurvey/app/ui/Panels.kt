package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.data.KmlFile
import com.dronesurvey.app.data.MapSettings
import com.dronesurvey.core.GroundHeight
import com.dronesurvey.core.Units
import androidx.compose.foundation.layout.Spacer
import com.dronesurvey.core.ActionCheck
import com.dronesurvey.core.FlightAction
import androidx.compose.ui.graphics.vector.ImageVector
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.MapLayers
import com.dronesurvey.core.Severity

/** What a flight command's confirm panel shows after the hold: ready, waiting for the drone, or the drone's refusal. */
sealed interface CommandState {
    data object Ready : CommandState
    data object Sending : CommandState
    data class Failed(val error: String) : CommandState
}

/**
 * The confirm panel for every flight command (pack 07 frames 07 and 08, in the centre sheet; pack 02 hold rules). The rails,
 * the flight column and the numbers stay visible around it. The hold bar and the line that says what the bar will do are in
 * the footer, which never moves, so a hold always sits with its consequence; a long explanation pages at whole sentences
 * ("1 OF 2") instead of scrolling. [live] is the action checked again against the current telemetry: if it stops being
 * allowed, the bar turns off and says why.
 */
@Composable
fun HoldPanel(
    check: ActionCheck, live: ActionCheck, gate: HoldGate, eligibilityKey: Any, state: CommandState, demo: Boolean,
    modifier: Modifier, onFire: () -> Unit, onCancel: () -> Unit,
    /** The go / no-go weather line, on take-off only. Shown, never used: it doesn't touch the hold bar. */
    weather: com.dronesurvey.core.WeatherCall? = null,
    /** Temporary restrictions and planes on take-off (text, worth a caution colour). Shown only, like [weather]. */
    airNotes: List<Pair<String, Boolean>> = emptyList(),
    /** Another way to do this, under the text (Return home: Return along my path, once switched on). Opens its own panel. */
    alternative: Pair<String, () -> Unit>? = null,
) {
    val p = LocalPalette.current
    val verb = check.action.label.lowercase()
    val icon = when (check.action) {
        FlightAction.TAKEOFF -> DsIcons.Takeoff; FlightAction.LAND, FlightAction.CONFIRM_LANDING -> DsIcons.Land
        FlightAction.RETURN_HOME -> DsIcons.Home; else -> DsIcons.Drone
    }
    PagedSheet(check.action.label + "?", onClose = onCancel, modifier = modifier.testTag("hold-panel"), icon = icon, pageKey = check.confirmText,
        tag = if (demo) "PRETEND DRONE" else null, tagColor = p.demo,
        footer = {
            Column {
                val (line, color) = when {
                    state is CommandState.Failed -> "Nothing was retried. Hold again only if you still want this." to p.caution
                    state is CommandState.Sending -> "Sent. Waiting for the drone to answer…" to p.secondary
                    !live.allowed -> (live.reason ?: "Not available right now.") to p.caution
                    takeoffWarnings(live, weather, airNotes).isNotEmpty() -> "Holding accepts the warnings above; the flight log notes them. Release early to cancel." to p.caution
                    else -> "Release early to cancel the hold." to p.accent
                }
                Text(line, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                // in the footer, so it never sits on a later page of the explanation
                alternative?.let { (label, open) ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = open).testTag("hold-alternative"), contentAlignment = Alignment.CenterStart) {
                        Text("$label ›", color = p.accent, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                    }
                }
                Gap(6.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val anyway = takeoffWarnings(live, weather, airNotes).isNotEmpty()
                    HoldBar(
                        if (state is CommandState.Sending) "Sending…" else "Hold to $verb${if (anyway) " anyway" else ""} · 1 s", gate, eligibilityKey,
                        Modifier.weight(1f), enabled = live.allowed && state !is CommandState.Sending, onFire = onFire,
                    )
                    Box(
                        Modifier.width(104.dp).height(50.dp).clip(RoundedCornerShape(8.dp)).background(p.raised).border(1.5.dp, p.border, RoundedCornerShape(8.dp))
                            .clickable(onClick = onCancel),
                        contentAlignment = Alignment.Center,
                    ) { Text("Cancel", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }) {
        if (state is CommandState.Failed) Text("The drone said no: ${state.error}", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        if (weather != null) Text(weather.line, color = verdictColor(p, weather.verdict), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("takeoff-weather"))
        for (part in pageParts(check.confirmText)) Text(part, color = p.text, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
        // after the safety text, so long reasons never push that to a second page
        weather?.reasons?.forEach { Text("Weather: $it", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        for ((note, look) in airNotes) Text(note, color = if (look) p.caution else p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("takeoff-air"))
        if (demo) Text("Demo mode: this goes to the pretend drone only.", color = p.demo, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * What holding take-off anyway accepts: the check's own warnings (a low battery), a weather call that isn't Go, and the TFR and
 * plane lines worth a caution colour. Empty when there is nothing to accept, and for every other action.
 */
fun takeoffWarnings(check: ActionCheck, weather: com.dronesurvey.core.WeatherCall?, airNotes: List<Pair<String, Boolean>>): List<String> {
    if (check.action != FlightAction.TAKEOFF) return emptyList()
    val w = weather?.takeIf { it.verdict == com.dronesurvey.core.Verdict.CAUTION || it.verdict == com.dronesurvey.core.Verdict.NO_GO }
    return check.accepting + listOfNotNull(w?.let { (listOf("Weather ${it.verdict.label}") + it.reasons).joinToString(". ") { r -> r.trimEnd('.') } + "." }) +
        airNotes.filter { it.second }.map { it.first }
}

/** Splits text into the pieces a paged sheet moves between pages: paragraphs, and a long paragraph into its sentences. */
fun pageParts(text: String): List<String> = text.split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }.flatMap { para ->
    if (para.length <= 100) listOf(para)
    else Regex("""(?<=[.!?])\s+(?=[A-Z0-9"(])""").split(para).map { it.trim() }.filter { it.isNotEmpty() }
}

/** The menu's nine groups (Astra's flight redesign, 2027-01): what a pilot is doing, not where the code lives. */
enum class MenuCategory(val label: String, val tag: String, val icon: ImageVector) {
    MISSIONS("Missions", "menu-cat-missions", FlightIcons.Route), LAYERS("Layers", "menu-cat-layers", FlightIcons.Layers),
    CAMERA("Camera", "menu-cat-camera", FlightIcons.Camera), SAFETY("Safety", "menu-cat-safety", FlightIcons.Checklist),
    INSPECT("Inspect", "menu-cat-inspect", FlightIcons.Mark), SHARE("Share", "menu-cat-share", FlightIcons.Share),
    AIRCRAFT("Aircraft", "menu-cat-aircraft", FlightIcons.Aircraft), RECORDS("Records", "menu-cat-records", FlightIcons.Log),
    SETTINGS("Settings", "menu-cat-settings", FlightIcons.Settings),
}

/** Where the menu was left in each view: the open group (null on the nine), its page, and the group opened last, outlined on the nine. */
internal object MenuPlace {
    class Place(val last: MenuCategory? = null, val open: MenuCategory? = null) { val pages = PanelPages() }
    private val places = mutableStateMapOf<String, Place>()
    fun of(view: String): Place = places.getOrPut(view) { Place() }
    fun show(view: String, group: MenuCategory?) { places[view] = Place(group ?: of(view).last, group) }
    /** For tests: the app's process, and so this, outlives one test. */
    fun reset() = places.clear()
}

private class MenuItem(val icon: ImageVector, val label: String, val sub: String? = null, val checked: Boolean? = null, val tag: String? = null, val onClick: () -> Unit)

/**
 * Menu, in the right-hand drawer: nine groups, three to a row, all in reach with no scrolling; a group opens its tools as
 * full-width rows, with "All" in the title row (or Back) to return to the nine. It opens where it was left in this view
 * ([viewKey]). The top bar's button closes it. Opening a group or the menu sends nothing.
 */
@Composable
fun MenuPanel(
    modifier: Modifier, demo: Boolean, arOn: Boolean, simulatorActive: Boolean, connected: Boolean, freeRemote: Boolean, brightSun: Boolean,
    offlineStatus: String? = null,
    onLayers: () -> Unit, onKml: () -> Unit, onToggleAr: () -> Unit, onToggleDemo: () -> Unit, onToggleFreeRemote: () -> Unit, onToggleSun: () -> Unit,
    onSimulator: () -> Unit, onSafety: () -> Unit, onAbout: () -> Unit, onClose: () -> Unit, onOffline: () -> Unit = {}, onFlyZones: () -> Unit = {}, zoneNote: String? = null,
    onSurvey: () -> Unit = {}, surveyCount: Int = 0, onSurveyLogging: () -> Unit = {}, surveyLoggingNote: String? = null, onArLayers: () -> Unit = {},
    onMission: () -> Unit = {}, missionNote: String? = null, onNewMission: () -> Unit = {}, onSticks: () -> Unit = {}, sticksOn: Boolean = false,
    onAirports: () -> Unit = {},
    /** Night colours (red on black), beside Bright-sun; the two turn each other off. */
    night: Boolean = false, onToggleNight: () -> Unit = {},
    /** Models: open a review copy made on the PC (looking only, on the ground). */
    onModels: () -> Unit = {},
    /** Demo only: the demo drone's low battery, to try the return home countdown. */
    onDemoLowBattery: (() -> Unit)? = null,
    onCompanion: () -> Unit = {}, companionNote: String? = null,
    onChecklist: () -> Unit = {}, onWeather: () -> Unit = {}, onAirspace: () -> Unit = {}, onFlightLog: () -> Unit = {}, onGuide: () -> Unit = {},
    crashReports: Boolean = false, onToggleCrashReports: () -> Unit = {},
    /** Local data mode: the app's own internet use is off ([com.dronesurvey.app.data.LocalData]). */
    localData: Boolean = false, onToggleLocalData: () -> Unit = {},
    onTfr: () -> Unit = {}, onTraffic: () -> Unit = {},
    /** Obstacle sensors: the drone's sensor readings on a 3D drone. */
    onObstacles: () -> Unit = {},
    /** Sensor check: compass, IMU, gimbal readings, the hover check, DJI's calibrations and the gimbal check. */
    onSensors: () -> Unit = {},
    /** Flight check: on the ground, motors off; only watches. */
    onFlightCheck: () -> Unit = {},
    /** Which game controller button does what. */
    onGamepad: () -> Unit = {},
    /** Other drones heard through their Remote ID; [remoteIdOn]: listening is switched on. */
    onRemoteId: () -> Unit = {}, remoteIdOn: Boolean = false,
    /** Live stream of the drone's video to an RTMP server; [liveOn]: streaming now. */
    onLiveStream: () -> Unit = {}, liveOn: Boolean = false,
    /** Telemetry to a laptop (MAVLink); [mavlinkOn]: sending now. */
    onMavlink: () -> Unit = {}, mavlinkOn: Boolean = false,
    /** Inspection notes: box a problem on a still from the video, note it, share a report. */
    onInspect: () -> Unit = {}, inspectCount: Int = 0,
    /** Warnings accepted and hidden now; when there are any, a row brings them back. */
    acceptedWarnings: Int = 0, onShowAccepted: () -> Unit = {},
    /** Battery power (opt-in): live watts and a graph of the flight. */
    powerOn: Boolean = false, onPower: () -> Unit = {},
    /** Full survey mode: every survey tool in one place, with job info, field tags and coordinate formats (FullSurveyUi.kt). */
    onFullSurvey: () -> Unit = {}, fullSurveyNote: String? = null,
    /** The camera panel's modes and its exposure tab; a still from the video to measure on; the link and flight readings. */
    onCamera: () -> Unit = {}, onExposure: () -> Unit = {}, onMeasure: () -> Unit = {}, onFlightStatus: () -> Unit = {},
    /** Hands the remote to DJI's own app, as the top bar's button did. */
    onDjiFly: () -> Unit = {},
    /** The view the menu was opened from; each keeps its own place in the menu. */
    viewKey: String = "camera",
) {
    val place = MenuPlace.of(viewKey)
    val group = place.open
    androidx.activity.compose.BackHandler { if (group != null) MenuPlace.show(viewKey, null) else onClose() }
    val items = when (group) {
        null -> emptyList<MenuItem>()
        MenuCategory.MISSIONS -> listOfNotNull(
            // missions from the Windows planner (.dsmission) or made here; reviewing flies nothing, legs fly only through automated sticks
            MenuItem(DsIcons.Route, "Open mission", missionNote ?: "A .dsmission file", tag = "menu-mission", onClick = onMission),
            MenuItem(DsIcons.Pin, "New mission", "Make one here", tag = "menu-new-mission", onClick = onNewMission),
            MenuItem(DsIcons.Survey, "Full survey mode", fullSurveyNote ?: "Every survey tool, job info, tags", tag = "menu-full-survey", onClick = onFullSurvey),
            MenuItem(DsIcons.Drone, "Automated sticks", if (sticksOn) "On · each move waits for you" else "Off", tag = "menu-sticks", onClick = onSticks),
        )
        MenuCategory.LAYERS -> listOfNotNull(
            MenuItem(DsIcons.Layers, "Map layers", "Choose the background map", onClick = onLayers),
            MenuItem(DsIcons.File, "KML / KMZ files", "Show your own map files", onClick = onKml),
            MenuItem(DsIcons.Pin, "AR pins", "Pins on the video", checked = arOn, onClick = onToggleAr),
            MenuItem(DsIcons.Airport, "Airports", "Nearby airports", tag = "menu-airports", onClick = onAirports),
            MenuItem(DsIcons.Shield, "Fly zones", zoneNote ?: "Read-only", tag = "menu-flyzones", onClick = onFlyZones),
            MenuItem(DsIcons.Download, "Going offline", offlineStatus ?: "Save maps for no signal", tag = "menu-offline", onClick = onOffline),
        )
        MenuCategory.CAMERA -> listOfNotNull(
            MenuItem(DsIcons.Camera, "Camera settings", "Photo and video modes, grid", tag = "menu-camera", onClick = onCamera),
            MenuItem(FlightIcons.Ev, "Exposure", "ISO, shutter, EV", tag = "menu-exposure", onClick = onExposure),
            // airports and DJI zone lines over the video, each with its own switch (pack 06 frame 08)
            MenuItem(DsIcons.Survey, "Camera overlays", "Airports, zones", tag = "menu-ar-layers", onClick = onArLayers),
        )
        MenuCategory.SAFETY -> listOfNotNull(
            MenuItem(DsIcons.Checklist, "Pre-flight checklist", "Battery, GPS, weather", tag = "menu-checklist", onClick = onChecklist),
            MenuItem(DsIcons.Sun, "Flight weather", "Wind, rain, go or no-go", tag = "menu-weather", onClick = onWeather),
            MenuItem(DsIcons.Shield, "Airspace", "FAA grid and ceiling", tag = "menu-airspace", onClick = onAirspace),
            MenuItem(DsIcons.Warn, "Temporary restrictions", "FAA TFRs: fires, stadiums, VIPs", tag = "menu-tfr", onClick = onTfr),
            MenuItem(DsIcons.Airport, "Nearby planes", "Manned aircraft round you", tag = "menu-traffic", onClick = onTraffic),
            MenuItem(DsIcons.Drone, "Other drones", if (remoteIdOn) "Listening for Remote ID" else "Remote ID round you · off", tag = "menu-remote-id", onClick = onRemoteId),
            if (acceptedWarnings > 0) MenuItem(DsIcons.Warn, "Show accepted warnings", "$acceptedWarnings hidden now", tag = "menu-show-accepted", onClick = onShowAccepted) else null,
            MenuItem(DsIcons.Checklist, "Safety notes", "Checklist before flying", onClick = onSafety),
        )
        MenuCategory.INSPECT -> listOfNotNull(
            MenuItem(DsIcons.Warn, "Inspection notes", if (inspectCount == 0) "Box problems, share a report" else "$inspectCount marked · report", tag = "menu-inspect", onClick = onInspect),
            MenuItem(FlightIcons.Distance, "Measure on a picture", "Freezes the video, then sizes", tag = "menu-measure", onClick = onMeasure),
        )
        MenuCategory.SHARE -> listOfNotNull(
            // a second phone watches over Wi-Fi, borrows the camera when allowed, drops pins, suggests paths (docs/COMPANION.md)
            MenuItem(DsIcons.Link, "Second phone", companionNote ?: "Watch, camera, pins", tag = "menu-companion", onClick = onCompanion),
            MenuItem(DsIcons.Video, "Live stream", if (liveOn) "Streaming now" else "Video to YouTube or a server", tag = "menu-live", onClick = onLiveStream),
            MenuItem(DsIcons.Link, "Telemetry to a laptop", if (mavlinkOn) "Sending now" else "QGroundControl over Wi-Fi", tag = "menu-mavlink", onClick = onMavlink),
        )
        MenuCategory.AIRCRAFT -> listOfNotNull(
            MenuItem(FlightIcons.Signal, "Flight status", "Link, GPS, battery, home", tag = "menu-flight-status", onClick = onFlightStatus),
            MenuItem(DsIcons.Switch, "Open DJI Fly", "Hands the remote over to DJI's app", tag = "menu-djifly", onClick = onDjiFly),
            MenuItem(DsIcons.Compass, "Sensor check", "Compass, motion sensors, gimbal", tag = "menu-sensors", onClick = onSensors),
            MenuItem(DsIcons.Checklist, "Flight check", "On the ground, motors off; only watches", tag = "menu-flight-check", onClick = onFlightCheck),
            MenuItem(DsIcons.Drone, "Obstacle sensors", "3D view, distances only", tag = "menu-obstacles", onClick = onObstacles),
            MenuItem(DsIcons.Battery, "Battery power", if (powerOn) "On · live watts, graph" else "Off · watts from the battery", tag = "menu-power", onClick = onPower),
            MenuItem(DsIcons.Switch, "Free the remote", "For DJI Fly", checked = freeRemote, onClick = onToggleFreeRemote),
        )
        MenuCategory.RECORDS -> listOfNotNull(
            MenuItem(DsIcons.Camera, "Survey records", if (surveyCount == 0) "Where each photo was taken" else "$surveyCount logged · export", tag = "menu-survey", onClick = onSurvey),
            MenuItem(DsIcons.File, "Survey logging", surveyLoggingNote, tag = "menu-survey-logging", onClick = onSurveyLogging),
            MenuItem(DsIcons.File, "Flight log", "Flights, batteries, export", tag = "menu-flight-log", onClick = onFlightLog),
            // Woodlands phase 1: a model review copy (.dsreview) from the planner's Models; on the ground only, flies nothing
            MenuItem(com.dronesurvey.app.ui.mission.MIcons.Cube, "Models", "Review copies from the PC", tag = "menu-models", onClick = onModels),
        )
        MenuCategory.SETTINGS -> listOfNotNull(
            MenuItem(DsIcons.Sun, "Bright-sun colours", "Black panels, white text", checked = brightSun, onClick = onToggleSun),
            MenuItem(DsIcons.Sun, "Night colours", "Red on black for the dark", checked = night, tag = "menu-night", onClick = onToggleNight),
            MenuItem(DsIcons.Camera, "Game controller", "Camera buttons on a Bluetooth pad", tag = "menu-gamepad", onClick = onGamepad),
            MenuItem(DsIcons.Info, "About", "Version and updates", onClick = onAbout),
            MenuItem(DsIcons.Info, "Quick guide", "How the app works", tag = "menu-guide", onClick = onGuide),
            MenuItem(DsIcons.Video, "Demo mode", "A pretend flight", checked = demo, onClick = onToggleDemo),
            if (demo && onDemoLowBattery != null) MenuItem(DsIcons.Battery, "Try low battery", "Demo drone, while flying", tag = "menu-demo-low-battery", onClick = onDemoLowBattery) else null,
            if (connected && !demo) MenuItem(DsIcons.Drone, if (simulatorActive) "Stop DJI simulator" else "DJI simulator", "Bench test, props off", onClick = onSimulator) else null,
            MenuItem(DsIcons.Shield, com.dronesurvey.core.LocalDataMode.TITLE, com.dronesurvey.core.LocalDataMode.CAPTION, checked = localData, tag = "menu-local-data", onClick = onToggleLocalData),
            MenuItem(DsIcons.Warn, "Send crash reports", if (localData) "Not sent in Local data mode" else "No location or names", checked = crashReports, tag = "menu-crash-reports", onClick = onToggleCrashReports),
        )
    }
    // whether it has to scroll is found out again each time it opens: the font or the height may have changed since
    val pages = remember(place) { place.pages.also { it.scroll = false } }
    BoxWithConstraints(modifier) {
        val columns = groupColumns(maxWidth - 16.dp)
        DrawerFrame(group?.label ?: "Flight tools", group?.icon, Modifier, pageKey = group, back = if (group != null) ({ MenuPlace.show(viewKey, null) }) else null,
            tag = "menu-panel", pages = pages) {
            // rows of the grid are the body's own rows, so a large font pages between them
            if (group == null) for (row in MenuCategory.entries.chunked(columns))
                Row(Modifier.fillMaxWidth().padding(bottom = DRAWER_ROW_GAP), horizontalArrangement = Arrangement.spacedBy(DRAWER_ROW_GAP)) {
                    for (c in row) GroupTile(c, place.last == c, Modifier.weight(1f)) { MenuPlace.show(viewKey, c) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            // one full-width row each: the name shrinks a little at a large font and then wraps, the note wraps
            for (m in items) MenuTile(m, Modifier.fillMaxWidth().padding(bottom = DRAWER_ROW_GAP))
        }
    }
}

/** Three groups to a row in [width]; fewer where the longest name at the phone's font size doesn't fit a third of it. */
@Composable
private fun groupColumns(width: androidx.compose.ui.unit.Dp): Int {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold))
    return with(LocalDensity.current) {
        val widest = MenuCategory.entries.maxOf { measurer.measure(it.label, style, maxLines = 1, softWrap = false).size.width }.toDp() + 10.dp
        (3 downTo 2).firstOrNull { widest <= (width - DRAWER_ROW_GAP * (it - 1)) / it } ?: 1
    }
}

/** One of the nine groups: its icon over its name; the one opened last has an outline. */
@Composable
private fun GroupTile(c: MenuCategory, last: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Column(modifier.heightIn(min = 48.dp).clip(shape).background(p.raised.copy(alpha = 0.8f))
        .then(if (last) Modifier.border(1.5.dp, p.accent, shape) else Modifier)
        .clickable(role = Role.Button, onClick = onClick).testTag(c.tag).padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(c.icon, null, Modifier.size(20.dp), tint = p.accent)
        Text(c.label, color = p.text, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MenuTile(m: MenuItem, modifier: Modifier) {
    val p = LocalPalette.current
    Row(modifier.heightIn(min = 54.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.8f)).clickable(onClick = m.onClick)
        .let { if (m.tag != null) it.testTag(m.tag) else it }.padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(m.icon, null, Modifier.size(20.dp), tint = p.accent)
        Column(Modifier.weight(1f)) {
            FitText(m.label, p.text, 13.5f, minSp = 11f, textTag = "row-label", wrap = true)
            if (m.sub != null) Text(m.sub, color = p.secondary, fontSize = 11.sp, lineHeight = 13.sp)
        }
        if (m.checked != null) DsSwitch(m.checked) { m.onClick() }
    }
}

/**
 * Map layers (pack 01 frames 17 to 19, pack 06 frames 08 and 34): Background, Lidar and Map options tabs, using the app's
 * real layers. Tabs and rows are glove-sized (48 dp and up): a whole row switches its layer, and each lidar layer's opacity
 * has a full-width track, step buttons and its value. [offlineStatus] says what is saved for offline, next to Going offline.
 */
@Composable
fun LayersPanel(
    modifier: Modifier, s: MapSettings, onChange: (MapSettings) -> Unit,
    offlineStatus: String? = null, onOffline: (() -> Unit)? = null, onViewZones: (() -> Unit)? = null,
    /** Phone maps from the planner (docs/PHONE_MAP.md); [onOpenMap] null hides the section. */
    phoneMaps: List<com.dronesurvey.app.data.PhoneMap> = emptyList(), phoneMapMessage: String? = null, onOpenMap: (() -> Unit)? = null,
    onMapVisible: (String, Boolean) -> Unit = { _, _ -> }, onShowMap: (String) -> Unit = {}, onRemoveMap: (String) -> Unit = {},
    /** Declutter for both views, and the radio record's line (ui/OverlaysUi.kt). */
    overlays: OverlayControls? = null,
    onClose: () -> Unit,
) {
    val p = LocalPalette.current
    var tab by remember { mutableStateOf(if (s.lidarOn.isEmpty()) 0 else 1) }
    CenterPanel("Map layers", onClose, modifier, pageKey = tab) {
        Row(Modifier.panelTop(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Background", "Lidar", "Map options").forEachIndexed { i, label ->
                val on = tab == i
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.6f))
                        .selectable(selected = on, role = Role.Tab) { tab = i }.padding(horizontal = 4.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = if (on) p.onLight else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
            }
        }
        Gap(10.dp)
        when (tab) {
            0 -> {
                for (b in MapLayers.bases) {
                    PanelRow(null, b.label, checked = s.baseId == b.id) { onChange(s.copy(baseId = b.id)) }
                    Gap(6.dp)
                }
                PanelRow(null, com.dronesurvey.core.GoogleTiles.LABEL, checked = s.baseId == com.dronesurvey.core.GoogleTiles.ID,
                    modifier = Modifier.testTag("google-base")) { onChange(s.copy(baseId = com.dronesurvey.core.GoogleTiles.ID)) }
                if (s.baseId == com.dronesurvey.core.GoogleTiles.ID) {
                    var key by remember(s.googleKey) { mutableStateOf(s.googleKey) }
                    Gap(4.dp)
                    Text("Needs your own Google Maps Platform key with billing set up and the Map Tiles API on. Google gives 100,000 map tiles free a month, then charges your account. Online only.",
                        color = p.secondary, fontSize = 11.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.OutlinedTextField(key, { key = it.trim().take(100) }, Modifier.weight(1f).testTag("google-key"), singleLine = true,
                            label = { Text("API key") }, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                        Text("Save", color = if (key != s.googleKey) p.accent else p.secondary, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.heightIn(min = 48.dp).clickable(enabled = key != s.googleKey) { onChange(s.copy(googleKey = key)) }
                                .padding(12.dp).testTag("google-key-save"))
                    }
                }
                Gap(6.dp)
                if (onOpenMap != null) {
                    Gap(4.dp)
                    Caption("Phone maps from the planner · work offline")
                    Gap(4.dp)
                    phoneMapMessage?.let { Text(it, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("pmap-message")); Gap(6.dp) }
                    for (m in phoneMaps) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f))
                            .toggleable(m.visible, role = Role.Switch) { onMapVisible(m.id, !m.visible) }.padding(start = 10.dp).testTag("pmap-row"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DsSwitch(m.visible, onChange = null)
                            Column(Modifier.weight(1f)) {
                                Text(m.info.name, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(listOfNotNull(m.info.date, m.info.box.sizeText()).joinToString(" · "), color = p.secondary, fontSize = 11.sp, maxLines = 1)
                            }
                            Text("Show", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { onShowMap(m.id) }.padding(10.dp).testTag("pmap-show"))
                            Text("Remove", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { onRemoveMap(m.id) }.padding(10.dp).testTag("pmap-remove"))
                        }
                        Gap(6.dp)
                    }
                    PanelRow(DsIcons.MapIcon, "Open phone map", "A .dsmap from the planner's Models › Export › Phone map", modifier = Modifier.testTag("pmap-open"), onClick = onOpenMap)
                    // downloads sit beside the import (docs/AREA_DOWNLOADS.md): Going offline saves map tiles and USGS lidar heights
                    // Going offline is on the Lidar tab (and Menu › Layers): one row, not the same row on two tabs
                }
            }
            1 -> {
                Caption("USGS 3DEP · US only · needs signal")
                Text("Detail depends on USGS coverage. Save heights for SVS using Going offline.", color = p.secondary, fontSize = 11.sp)
                Gap(6.dp)
                PanelRow(DsIcons.Terrain, "Woodland detail", "Add hillshade, slope and 5 ft contours · no canopy", modifier=Modifier.testTag("woodland-layers")) {
                    onChange(s.copy(lidarOn = s.lidarOn + mapOf("lidar:multi" to .78f, "lidar:slope" to .24f, "lidar:c5" to .45f)))
                }
                Gap(6.dp)
                // lidar needs signal, so what is saved for offline sits right here
                if (onOffline != null) { PanelRow(DsIcons.Download, "Going offline", offlineStatus, modifier = Modifier.testTag("layers-offline"), onClick = onOffline); Gap(6.dp) }
                for (l in MapLayers.lidar) {
                    val on = s.lidarOn.containsKey(l.id)
                    val op = s.lidarOn[l.id] ?: l.defaultOpacity
                    fun setOp(v: Float) = onChange(s.copy(lidarOn = s.lidarOn + (l.id to (Math.round(v.coerceIn(0.1f, 1f) * 100) / 100f))))
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f))) {
                        // the whole row is the switch
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .toggleable(on, role = Role.Switch) { onChange(s.copy(lidarOn = if (on) s.lidarOn - l.id else s.lidarOn + (l.id to l.defaultOpacity))) }
                            .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(l.label, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 2)
                            DsSwitch(on, onChange = null)
                        }
                        // opacity: step buttons either side of a full-width track, and the value
                        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SquareButton(DsIcons.Minus, null, enabled = on && op > 0.1f + 1e-3f, description = "Less opacity for ${l.label}") { setOp(op - 0.1f) }
                            Slider(op, { v -> setOp(v) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = on, valueRange = 0.1f..1f,
                                colors = SliderDefaults.colors(thumbColor = p.text, activeTrackColor = p.accent, inactiveTrackColor = p.base))
                            SquareButton(DsIcons.Plus, null, enabled = on && op < 1f - 1e-3f, description = "More opacity for ${l.label}") { setOp(op + 0.1f) }
                            Text("${Math.round(op * 100)}%", color = if (on) p.text else p.disabledText, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.widthIn(min = 44.dp), textAlign = TextAlign.End, maxLines = 1, softWrap = false)
                        }
                    }
                    Gap(6.dp)
                }
            }
            else -> {
                if (overlays != null) DeclutterRow(overlays)
                PanelRow(null, "Camera footprint", "What the camera sees and which way it faces", checked = s.showFootprint) { onChange(s.copy(showFootprint = !s.showFootprint)) }
                Gap(6.dp)
                // a deck or rooftop launch: GPS height is too rough to tell a few metres, so the pilot sets it
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Take-off spot above ground: " + Units.ft(s.takeoffAboveGroundM), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("For a deck or rooftop. Set before take-off; the footprint uses it.", color = p.secondary, fontSize = 11.sp)
                    }
                    SquareButton(DsIcons.Down, null, description = "Lower the take-off height", enabled = s.takeoffAboveGroundM > 0.0) {
                        onChange(s.copy(takeoffAboveGroundM = GroundHeight.step(s.takeoffAboveGroundM, -1))) }
                    Spacer(Modifier.width(6.dp))
                    SquareButton(DsIcons.Up, null, description = "Raise the take-off height", enabled = s.takeoffAboveGroundM < GroundHeight.MAX_TAKEOFF_AGL_M) {
                        onChange(s.copy(takeoffAboveGroundM = GroundHeight.step(s.takeoffAboveGroundM, +1))) }
                }
                Gap(6.dp)
                PanelRow(null, "Flight track", checked = s.showTrack) { onChange(s.copy(showTrack = !s.showTrack)) }
                Gap(6.dp)
                PanelRow(null, "KML / KMZ shapes and pins", checked = s.showKml) { onChange(s.copy(showKml = !s.showKml)) }
                Gap(6.dp)
                PanelRow(null, "DJI fly zones", "Restricted, authorization, warning and height-limit zones", checked = s.showZones,
                    modifier = Modifier.testTag("layers-zones")) { onChange(s.copy(showZones = !s.showZones)) }
                // only the drawing is off: DJI's warnings and the drone's own limits carry on (pack 06 frame 38)
                if (!s.showZones) {
                    Gap(4.dp)
                    Text("Zone drawing on the map is off. DJI alerts and flight limits remain in effect.", color = p.caution, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.testTag("layers-zones-hidden"))
                    if (onViewZones != null) { Gap(4.dp); PanelRow(DsIcons.Warn, "View DJI zones", "The list of zones nearby and DJI's messages", onClick = onViewZones) }
                }
                Gap(6.dp)
                // what the map draws only: the checks, the feeds and every warning carry on
                PanelRow(null, "Airports", "Points, not zones · the list has no runway ends", checked = s.showAirports,
                    modifier = Modifier.testTag("layers-airports")) { onChange(s.copy(showAirports = !s.showAirports)) }
                Gap(6.dp)
                PanelRow(null, "Temporary restrictions", "FAA notices · one the drone is in or near stays drawn", checked = s.showTfrs,
                    modifier = Modifier.testTag("layers-tfrs")) { onChange(s.copy(showTfrs = !s.showTfrs)) }
                Gap(6.dp)
                PanelRow(null, "Aircraft reports", "Shows or hides only · the plane check carries on, and close ones stay drawn", checked = s.showPlanes,
                    modifier = Modifier.testTag("layers-planes")) { onChange(s.copy(showPlanes = !s.showPlanes)) }
                Gap(6.dp)
                PanelRow(null, "Drone reports", DRONES_NOTE, checked = s.showDrones,
                    modifier = Modifier.testTag("layers-drones")) { onChange(s.copy(showDrones = !s.showDrones)) }
                if (overlays?.radio != null) {
                    Gap(6.dp)
                    PanelRow(null, "Weak link here before", if (s.showWeakLink) overlays.radio.history.line else "From this phone's own flight records", checked = s.showWeakLink,
                        modifier = Modifier.testTag("layers-weak")) { onChange(s.copy(showWeakLink = !s.showWeakLink)) }
                }
                Gap(6.dp)
                PanelRow(null, "Keep the drone in the middle", checked = s.follow) { onChange(s.copy(follow = !s.follow)) }
            }
        }
    }
}

/** KML / KMZ files (pack 01 frame 20). */
@Composable
fun KmlPanel(
    modifier: Modifier, files: List<KmlFile>, message: String?, onImport: () -> Unit, onVisible: (String, Boolean) -> Unit, onRemove: (String) -> Unit,
    onClose: () -> Unit, spotCount: Int = 0, canMarkDrone: Boolean = false, canMarkCentre: Boolean = false,
    onMarkDrone: () -> Unit = {}, onMarkCentre: () -> Unit = {}, onExportSpots: () -> Unit = {},
    canMarkPhone: Boolean = false, onMarkPhone: () -> Unit = {},
    /** My spots that are voice notes (newest first), the audio file playing now, and play or stop for one. */
    voiceNotes: List<com.dronesurvey.core.Spot> = emptyList(), playing: String? = null, onPlay: (String) -> Unit = {},
    /** Going offline, offered beside the import: saves ground heights for the pins and the area. */
    onOffline: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    CenterPanel("KML / KMZ files", onClose, modifier, footer = {
        DsButton("Add a KML or KMZ", DsIcons.Plus, Modifier.fillMaxWidth(), style = BtnStyle.ACCENT, width = null, onClick = onImport)
    }) {
        message?.let { Text(it, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold); Gap(8.dp) }
        // My spots: mark where the drone is, or where the middle of the picture meets the ground, for later or for DJI Fly
        Caption("My spots")
        Gap(4.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelRow(DsIcons.Drone, "Mark drone", if (canMarkDrone) null else "No drone position", modifier = Modifier.weight(1f), enabled = canMarkDrone, onClick = onMarkDrone)
            PanelRow(DsIcons.Center, "Mark centre", if (canMarkCentre) null else "Camera not on the ground", modifier = Modifier.weight(1f), enabled = canMarkCentre, onClick = onMarkCentre)
        }
        Gap(6.dp)
        // works with no drone: the phone's own GPS, or a long press on the full-screen map
        PanelRow(DsIcons.Pin, "Mark where I'm standing", if (canMarkPhone) "The phone's GPS, or long-press the big map" else "Waiting for the phone's GPS",
            enabled = canMarkPhone, onClick = onMarkPhone)
        if (spotCount > 0) {
            Gap(6.dp)
            PanelRow(DsIcons.File, "Save My spots as a KML file", "$spotCount spot${if (spotCount == 1) "" else "s"}", onClick = onExportSpots)
        }
        if (voiceNotes.isNotEmpty()) {
            Gap(10.dp)
            Caption("Voice notes")
            Gap(4.dp)
            voiceNotes.forEachIndexed { i, v ->
                val audio = com.dronesurvey.core.VoiceNotes.audioFile(v.note) ?: return@forEachIndexed
                val on = audio == playing
                if (i > 0) Gap(6.dp)
                PanelRow(if (on) DsIcons.Stop else DsIcons.Play, v.name + ": " + (com.dronesurvey.core.VoiceNotes.words(v.note)?.let { "\"$it\"" } ?: "audio only"),
                    if (on) "Playing, tap to stop" else "Tap to play. The pin is on the map and over the video.",
                    Modifier.testTag("voice-note-play-$i")) { onPlay(audio) }
            }
        }
        Gap(10.dp)
        Caption("Files")
        Gap(4.dp)
        if (files.isEmpty()) Text("No files yet. Points become AR pins on the video and pins on the map; lines and shapes show on the map. " +
            "Google Earth, Google My Maps and CalTopo exports all work.", color = p.secondary, fontSize = 13.sp)
        for (f in files) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DsSwitch(f.visible) { onVisible(f.id, it) }
                Column(Modifier.weight(1f)) {
                    Text(f.name, color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text("${f.doc.placemarks.size} places, ${f.doc.pointCount} pins", color = p.secondary, fontSize = 11.sp)
                }
                Text("Remove", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onRemove(f.id) }.padding(10.dp))
            }
            Gap(6.dp)
        }
        // Going offline saves the area the map shows (not only the pins), so it says so, under the files it serves
        if (onOffline != null) {
            Gap(4.dp)
            PanelRow(DsIcons.Download, "Going offline", "Save map tiles and USGS ground heights for the area the map shows, so pins sit right with no signal", modifier = Modifier.testTag("kml-offline"), onClick = onOffline)
        }
    }
}

/** Safety notes (pack 01 frame 21). The first time, the only way out is "I understand". */
@Composable
fun SafetyPanel(modifier: Modifier, firstTime: Boolean, onOk: () -> Unit) {
    val p = LocalPalette.current
    CenterPanel("Before you fly", if (firstTime) null else onOk, modifier, footer = if (firstTime) ({
        DsButton("I understand", DsIcons.Check, Modifier.fillMaxWidth(), style = BtnStyle.ACCENT, width = null, onClick = onOk)
    }) else null) {
        for (line in SAFETY_NOTES) {
            Row(Modifier.padding(vertical = 3.dp)) {
                Box(Modifier.padding(top = 7.dp, end = 8.dp).size(6.dp).clip(RoundedCornerShape(3.dp)).background(p.accent))
                Text(line, color = p.text, fontSize = 13.sp)
            }
        }
    }
}

val SAFETY_NOTES = listOf(
    "This is a new, untested app. Fly the first flights low, slow and close, with the DJI Fly app installed as a backup.",
    "You fly with the remote's sticks, as usual. The app only adds takeoff, landing and return home, each behind a hold-to-confirm.",
    "Automated moves (automated sticks, on-screen sticks, second phone moves, fly-through lines) don't stop for obstacles: DJI documents obstacle braking under app control only for the Phantom 4. Keep the path clear yourself.",
    "Return home and the remote's pause button always work. If anything looks wrong in this app, pause with the remote and fly back with the sticks.",
    "DJI's fly-zone limits (geofencing) stay on and the app shows DJI's zones and warnings. It unlocks a zone only when you ask, signed in to your own DJI account, for zones DJI lets pilots unlock.",
    "Keep the drone where you can see it, under 400 ft, and away from people and airports. In the US, recreational flights need the TRUST certificate and FAA rules apply.",
    "The camera footprint and AR pins are calculated from GPS, compass and gimbal angle. They can be off by several metres or degrees; never use them to fly near obstacles.",
    "Lidar layers come from USGS over the internet and only cover the US.",
)

/** About (pack 01 frame 22). */
@Composable
fun AboutPanel(
    modifier: Modifier, status: String, onClose: () -> Unit,
    update: com.dronesurvey.app.update.Updater.State = com.dronesurvey.app.update.Updater.State.Idle, flying: Boolean = false,
    onUpdate: () -> Unit = {},
) {
    val p = LocalPalette.current
    CenterPanel("About DroneSurvey", onClose, modifier) {
        UpdateRow(update, flying, onUpdate)
        Gap()
        Text("Build ${BuildConfig.VERSION_CODE} (version ${BuildConfig.VERSION_NAME})", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("For DJI Mini 2, Mini SE, Mavic Air 2, Air 2S and Mavic 2 Pro / Zoom · DJI Mobile SDK 4.18", color = p.secondary, fontSize = 13.sp)
        Gap()
        Text("DJI app key: " + if (BuildConfig.DJI_KEY_SET) "included in this build" else "MISSING. The app can't connect to the drone until a key is added (see the repo's docs/DJI_APP_KEY.md).",
            color = if (BuildConfig.DJI_KEY_SET) p.text else p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("Package name for DJI: ${BuildConfig.APPLICATION_ID}", color = p.secondary, fontSize = 13.sp)
        Gap()
        Text("Status: $status", color = p.secondary, fontSize = 13.sp)
        Gap()
        Text("Map data: OpenStreetMap contributors, USGS The National Map, USGS 3DEP lidar (public domain), OpenTopoMap.", color = p.secondary, fontSize = 11.sp)
    }
}

/** No drone yet (pack 01 frame 23). */
@Composable
fun Placeholder(text: String) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().background(p.base), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp).widthIn(max = 440.dp)) {
            Icon(DsIcons.Link, null, Modifier.size(36.dp), tint = p.secondary)
            Gap(10.dp)
            Text(text, color = p.secondary, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
    }
}

/** Banner colours by severity (pack 01 frame 11). */
fun severityColor(p: Palette, s: Severity): Color = when (s) {
    Severity.DANGER -> p.danger
    Severity.CAUTION -> p.caution
    Severity.INFO -> p.info
}

/** The update row in About: one button whose words follow the updater's state. Installing waits until the drone is down. */
@Composable
private fun UpdateRow(u: com.dronesurvey.app.update.Updater.State, flying: Boolean, onUpdate: () -> Unit) {
    val p = LocalPalette.current
    val (label, sub, enabled) = when (u) {
        is com.dronesurvey.app.update.Updater.State.Idle -> Triple("Check for updates", null, true)
        is com.dronesurvey.app.update.Updater.State.Checking -> Triple("Checking…", null, false)
        is com.dronesurvey.app.update.Updater.State.UpToDate -> Triple("Up to date", "Latest published build is ${u.latest}. Tap to check again.", true)
        is com.dronesurvey.app.update.Updater.State.Available -> Triple("Download build ${u.build}", "About 75 MB. Checked against its SHA-256 before install.", !flying)
        is com.dronesurvey.app.update.Updater.State.Downloading -> Triple("Downloading build ${u.build}… ${u.percent}%", null, false)
        is com.dronesurvey.app.update.Updater.State.Ready -> Triple("Install build ${u.build}", if (flying) "Land first: installing restarts the app." else "Android will ask you to confirm.", !flying)
        is com.dronesurvey.app.update.Updater.State.Failed -> Triple("Check for updates", u.message, true)
    }
    PanelRow(DsIcons.Download, label, sub, enabled = enabled, onClick = onUpdate)
}
