package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import com.dronesurvey.core.VideoView
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.core.AirportDataset
import com.dronesurvey.core.NearbyAirport
import com.dronesurvey.core.OverlaySwitch
import com.dronesurvey.core.Units
import java.util.Locale

private val HUD_ICONS = mapOf(
    com.dronesurvey.core.HudGauge.HOME_BATTERY to DsIcons.Battery, com.dronesurvey.core.HudGauge.ABOVE_GROUND to DsIcons.Terrain,
    com.dronesurvey.core.HudGauge.FOOTPRINT to DsIcons.Camera, com.dronesurvey.core.HudGauge.WIND to DsIcons.Wind,
    com.dronesurvey.core.HudGauge.OVERLAP to DsIcons.Survey, com.dronesurvey.core.HudGauge.RANGE to DsIcons.Center,
)
private val COMPASS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
private fun compass(deg: Double): String = COMPASS[(((deg % 360) + 360) % 360 / 45.0 + 0.5).toInt() % 8]
private fun bearingText(deg: Double) = String.format(Locale.US, "%03.0f° %s", deg, compass(deg))

/**
 * Camera overlays (pack 06 frame 08): each switch changes only its own drawing over the video. None of them sends anything to
 * the drone, and DJI's fly-zone warnings show whichever are on.
 */
@Composable
fun ArLayersPanel(
    modifier: Modifier, kmlOn: Boolean, airportsOn: Boolean, zonesOn: Boolean, dataset: AirportDataset?, nearbyCount: Int,
    view: VideoView = VideoView.STANDARD, onView: (VideoView) -> Unit = {}, synthOpacity: Int = 70, onSynthOpacity: () -> Unit = {},
    onToggleKml: () -> Unit, onToggleAirports: () -> Unit, onToggleZones: () -> Unit, onAirportList: () -> Unit, onClose: () -> Unit,
    hudOff: Set<String> = emptySet(), onToggleHud: (com.dronesurvey.core.HudGauge) -> Unit = {},
    spotOn: Boolean = false, spotLine: String? = null, onToggleSpot: () -> Unit = {},
    trafficOn: Boolean = true, trafficLine: String? = null, onToggleTraffic: () -> Unit = {},
    cockpitOn: Boolean = false, onToggleCockpit: () -> Unit = {}, amberOn: Boolean = false, onToggleAmber: () -> Unit = {},
    /** Declutter, and the switches that are this view's own (ui/OverlaysUi.kt); the map's are in Map layers › Map options. */
    overlays: OverlayControls? = null,
) {
    CenterPanel("Camera overlays", onClose, modifier.testTag("ar-layers")) {
        Caption("On the camera picture only · nothing is sent to the drone")
        Gap(6.dp)
        if (overlays != null) DeclutterRow(overlays)
        // the view itself (Standard / Survey / Clean) is switched from the view selector at the bottom right
        Text("Video view: ${view.label} · switch it at the bottom right",
            color = LocalPalette.current.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Gap(8.dp)
        // flagship cockpit (Astra pack 13): the flight instruments over the video, and the amber colours for dusk
        PanelRow(FlightIcons.Horizon, "Flight instruments", "Attitude, heading, speed, height and obstacle sensing from the drone; in place of the right-hand gauges",
            modifier = Modifier.testTag("ar-cockpit"), checked = cockpitOn, onClick = onToggleCockpit)
        Gap(6.dp)
        PanelRow(FlightIcons.Night, "Amber colours", "Dim warm colours for dusk · warnings and Stop keep their colours",
            modifier = Modifier.testTag("ar-amber"), checked = amberOn, onClick = onToggleAmber)
        Gap(6.dp)
        // the synthetic view: Survey plus the ground drawn from map data, for when the video shows nothing (fog)
        val synth = view == VideoView.SYNTHETIC
        PanelRow(DsIcons.Terrain, "Synthetic ground (fog view)", "Ground, power lines, route and home drawn from map data over the video",
            modifier = Modifier.testTag("ar-synthetic"), checked = synth, onClick = { onView(if (synth) VideoView.STANDARD else VideoView.SYNTHETIC) })
        if (synth) {
            Gap(6.dp)
            PanelRow(null, "Cover the video: ${if (synthOpacity >= 100) "Full" else "$synthOpacity%"}", "Tap for 40%, 70% or Full (for thick fog)",
                modifier = Modifier.testTag("ar-synthetic-strength"), onClick = onSynthOpacity)
        }
        Gap(6.dp)
        PanelRow(DsIcons.Pin, "AR on the video", "KML and My spots pins and the home point; off hides every overlay below too",
            modifier = Modifier.testTag("ar-kml"), checked = kmlOn, onClick = onToggleKml)
        Gap(6.dp)
        if (overlays != null) {
            PanelRow(DsIcons.Pin, "My pins", "KML and My spots pins on their own", modifier = Modifier.testTag("ar-pins"),
                checked = overlays.on(OverlaySwitch.CAM_PINS)) { overlays.toggle(OverlaySwitch.CAM_PINS) }
            Gap(6.dp)
        }
        PanelRow(DsIcons.Airport, "Airports", when {
            dataset == null -> "Loading the airport list"
            dataset.total == 0 -> "The airport list couldn't be read"
            // the bundled list has no runway ends, so no runway is ever drawn
            else -> "Points, not zones · the list has no runway ends · from ${dataset.date}"
        }, modifier = Modifier.testTag("ar-airports"), checked = airportsOn, onClick = onToggleAirports)
        Gap(6.dp)
        PanelRow(DsIcons.Warn, "DJI fly zones", "Approximate boundary lines · DJI's warnings show either way",
            modifier = Modifier.testTag("ar-zones"), checked = zonesOn, onClick = onToggleZones)
        Gap(6.dp)
        // planes and other drones as pins; their banner warnings show whether this is on or off
        PanelRow(DsIcons.Airport, if (overlays == null) "Planes and drones" else "Aircraft reports", trafficLine ?: "Online plane feed, AirSense and Remote ID · warnings show either way",
            modifier = Modifier.testTag("ar-traffic"), checked = trafficOn, onClick = onToggleTraffic)
        Gap(6.dp)
        if (overlays != null) {
            PanelRow(FlightIcons.Aircraft, "Drone reports", DRONES_NOTE, modifier = Modifier.testTag("ar-drones"),
                checked = overlays.on(OverlaySwitch.CAM_DRONES)) { overlays.toggle(OverlaySwitch.CAM_DRONES) }
            Gap(6.dp)
        }
        PanelRow(DsIcons.Airport, "Nearby airports", if (nearbyCount == 0) "None in range" else "$nearbyCount in range",
            modifier = Modifier.testTag("ar-airport-list"), onClick = onAirportList)
        Gap(6.dp)
        // on-phone detection of people and vehicles on the live picture; nothing leaves the phone or goes to the drone
        PanelRow(DsIcons.Center, "Spot people and vehicles", spotLine ?: "Boxes on the live video · runs on the phone, nothing is sent",
            modifier = Modifier.testTag("ar-spotting"), checked = spotOn, onClick = onToggleSpot)
        // the flight gauges: each shows only in flight and when it has something to show; all are the phone's estimates
        Gap(12.dp)
        Caption("Flight gauges · estimates only · DJI's own warnings and return home are unchanged")
        for (g in com.dronesurvey.core.HudGauge.entries) {
            Gap(6.dp)
            PanelRow(HUD_ICONS.getValue(g), g.label, g.detail, modifier = Modifier.testTag("hud-switch-${g.name.lowercase()}"),
                checked = g.name !in hudOff, onClick = { onToggleHud(g) })
        }
    }
}

/** Nearby airports (frame 31), nearest first, in large rows; a row opens its details. */
@Composable
fun AirportListPanel(modifier: Modifier, nearby: List<NearbyAirport>, fromLabel: String, onPick: (String) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    CenterPanel("Nearby airports (${nearby.size})", onClose, modifier.testTag("airport-list")) {
        if (nearby.isEmpty()) {
            Text("No airports in range of the drone or the phone. Large airports show out to 25 mi, small ones 9 mi, heliports 3 mi.",
                color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            return@CenterPanel
        }
        for (n in nearby) {
            PanelRow(DsIcons.Airport, "${n.airport.ident} · ${n.airport.name}",
                "${n.airport.kind.label} · ${Units.distance(n.distanceM)} $fromLabel · ${bearingText(n.bearingDeg)}",
                modifier = Modifier.testTag("airport-row-${n.airport.ident}")) { onPick(n.airport.id) }
            Gap(6.dp)
        }
    }
}

/**
 * One airport (frame 10): range and bearing from the drone, elevation and where the list came from. A reference point only:
 * nothing here says whether flying is allowed; DJI's fly zones decide that.
 */
@Composable
fun AirportDetailPanel(
    modifier: Modifier, n: NearbyAirport?, dataset: AirportDataset?, fromLabel: String, homeGroundKnown: Boolean,
    onShowOnMap: () -> Unit, onHide: () -> Unit, onClose: () -> Unit,
) {
    val p = LocalPalette.current
    CenterPanel(n?.airport?.ident ?: "Airport", onClose, modifier.testTag("airport-detail"), footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (n != null) DsButton("Show on map", DsIcons.Center, Modifier.weight(1f).testTag("airport-map"), style = BtnStyle.ACCENT, width = null, onClick = onShowOnMap)
            DsButton("Hide airports", DsIcons.Close, Modifier.weight(1f).testTag("airport-hide"), style = BtnStyle.QUIET, width = null, onClick = onHide)
        }
    }) {
        Caption("Reference point · not a fly zone")
        Gap(6.dp)
        if (n == null) {
            Text("This airport is no longer in range.", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            return@CenterPanel
        }
        val a = n.airport
        DetailRow("Name", a.name)
        DetailRow("Kind", a.kind.label)
        DetailRow("Distance", "${Units.distance(n.distanceM)} $fromLabel")
        DetailRow("Bearing", bearingText(n.bearingDeg))
        DetailRow("Elevation", a.elevationM?.let { Units.ft(it) + " above sea level" } ?: "Not in the list")
        if (a.elevationM == null || !homeGroundKnown)
            DetailRow("On the video", "Direction only: shown on the horizon", p.caution)
        DetailRow("List", (dataset?.source?.substringBefore(",") ?: "Bundled list") + (dataset?.date?.let { " · $it" } ?: ""))
        Gap(6.dp)
        Text("Whether you may fly here comes from DJI's fly zones and local rules, not from this point.",
            color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** Beside every switch that only shows or hides other drones: the listening has its own. */
const val DRONES_NOTE = "Shows or hides only · listening for Remote ID is its own switch in Menu › Safety › Other drones"

/** The Planes and drones row's second line: what is reported now, and that Remote ID needs switching on to hear drones. */
fun trafficLine(contacts: List<com.dronesurvey.core.AirContact>, remoteIdOn: Boolean): String {
    val placed = contacts.filter { it.opacity > 0f }
    val planes = placed.count { !it.drone }; val drones = placed.count { it.drone }
    val old = contacts.size - placed.size
    val now = (if (placed.isEmpty()) "None reported now, which isn't an empty sky" else listOfNotNull(
        planes.takeIf { it > 0 }?.let { "$it aircraft" },
        drones.takeIf { it > 0 }?.let { "$it ${if (it == 1) "drone" else "drones"}" }).joinToString(" and ") + " reported") +
        if (old > 0) " · $old too old to place" else ""
    return now + if (remoteIdOn) " · warnings show either way" else " · drones need Remote ID on (Menu › Safety › Other drones)"
}
