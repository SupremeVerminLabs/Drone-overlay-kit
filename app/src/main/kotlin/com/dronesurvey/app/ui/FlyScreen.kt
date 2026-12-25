package com.dronesurvey.app.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.dronesurvey.app.AppState
import com.dronesurvey.app.DjiSupport
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.app.drone.HandoffInfo
import com.dronesurvey.core.ActionCheck
import com.dronesurvey.core.CameraFov
import com.dronesurvey.core.CameraBook
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.FlightSafety
import com.dronesurvey.core.FlyZone
import com.dronesurvey.core.FlyZones
import com.dronesurvey.core.FootprintCalc
import com.dronesurvey.core.Geo
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Severity
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import com.dronesurvey.core.Warning
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Sheet { NONE, MENU, LAYERS, KML, SAFETY, ABOUT, ZONES, OFFLINE, CAMERA, TOOLS, LOGS, SIGHT, VOICE, EXPORT, DELETE, MARK, CHECKLIST, STICKS, SCAN, MODELS, RETURN, REPEATER, MESH, MISSION, BUILDER }

// Layout from Astra pack 01 tokens.json (dp, on a 780 x 360 dp landscape screen); other screens stretch the gaps.
private val STATUS_H = 48.dp
private val BANNER_H = 36.dp
private val RAIL_START = 22.dp
private val RIGHT_RAIL_END = 10.dp
private val PREVIEW_W = 158.dp
private val PREVIEW_H = 90.dp
private val EDGE = 8.dp
private val STRIP_H = 54.dp

/**
 * The one flying screen (pack 01): status bar on top, warning banner under it, flight buttons on the left rail, gimbal and
 * camera on the right rail, numbers along the bottom, a small preview of the other view bottom left, and every menu or
 * confirm as a panel in the middle, so the rails and numbers stay in sight.
 */
@Composable
fun FlyScreen(app: AppState) {
    val settings by app.settings.settings.collectAsState()
    // feature fork: a 3D result opens in place of the flying screen (only on the ground; it closes if the drone takes off)
    val model by app.scan.openModel.collectAsState()
    CompositionLocalProvider(LocalPalette provides if (settings.brightSun) Palette.BrightSun else Palette.Day) {
        val m = model
        if (m != null) {
            BackHandler { app.scan.openModel.value = null }
            com.dronesurvey.app.fork.ModelViewerScreen(m) { app.scan.openModel.value = null }
        } else FlyScreenBody(app)
    }
}

@Composable
private fun FlyScreenBody(app: AppState) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    val settings by app.settings.settings.collectAsState()
    val source by app.source.collectAsState()
    val t by app.telemetry.collectAsState()
    val status by app.status.collectAsState()
    val track by app.track.collectAsState()
    val kmlFiles by app.kml.files.collectAsState()
    val pins by app.kml.pins.collectAsState()
    val kmlMessage by app.kml.message.collectAsState()
    val handoff by source.handoff.collectAsState()
    val remoteBusy by source.remoteBusy.collectAsState()
    val real by DjiDrone.telemetry.collectAsState()
    // feature fork
    val forkPrefs by app.fork.prefs.prefs.collectAsState()
    val returnCheck by app.fork.returnCheck.collectAsState()
    // feature fork (pack 03 O/P): mesh nodes from the pilot's radio, and how old the drone's position is (for Send)
    val meshView by app.mesh.view.collectAsState()
    var meshNow by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(meshView.nodes.isNotEmpty()) { while (meshView.nodes.isNotEmpty()) { meshNow = System.currentTimeMillis(); kotlinx.coroutines.delay(10_000) } }
    var lastFixAt by remember { mutableStateOf<Long?>(null) }
    // a new telemetry snapshot with a valid position is a fresh fix; with no link the age only grows
    LaunchedEffect(t.timestampMs, t.position, t.connected) { if (t.connected && t.position?.valid == true) lastFixAt = android.os.SystemClock.elapsedRealtime() }
    // feature fork (pack 03 Q): repeater estimates, sites the pilot picked and their bare-earth links
    var repChosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var repLinks by remember { mutableStateOf<Map<String, com.dronesurvey.app.fork.ForkFeatures.SiteLink>>(emptyMap()) }
    val terrain by app.fork.terrain.collectAsState()
    val pilot by app.fork.pilot.collectAsState()
    val coverage by app.fork.coverage.collectAsState()
    val recording by app.fork.recording.collectAsState()
    val flightLogs by app.fork.logs.collectAsState()
    val forkMessage by app.fork.message.collectAsState()
    val speechProblem by app.fork.speechProblem.collectAsState()
    var chosenLog by remember { mutableStateOf<com.dronesurvey.app.fork.LogSummary?>(null) }
    // feature fork, later frames: site marks (J), measuring (K), daily checklist (R)
    var markAt by remember { mutableStateOf(com.dronesurvey.app.fork.MarkAt.CAMERA) }
    var marksMade by remember { mutableStateOf(0) }
    var measuring by remember { mutableStateOf(false) }
    var measurePts by remember { mutableStateOf<List<LatLon>>(emptyList()) }
    var measureClosed by remember { mutableStateOf(false) }
    var checkTicks by remember { mutableStateOf<Set<Int>>(emptySet()) }
    // feature fork: guided scan and 3D results
    val scanSession by app.scan.session.collectAsState()
    val scanDraft by app.scan.draft.collectAsState()
    val scanDrawing by app.scan.drawing.collectAsState()
    val scanPreview by app.scan.preview.collectAsState()
    val scanSettings by app.scan.settings.collectAsState()
    val scanTerrain by app.scan.terrainStatus.collectAsState()
    val scanGuiding by app.scan.guiding.collectAsState()
    val scanMessage by app.scan.message.collectAsState()
    val scanPast by app.scan.past.collectAsState()
    val scanReceipt by app.scan.receipt.collectAsState()
    val models by app.scan.models.models.collectAsState()
    val modelsMessage by app.scan.models.message.collectAsState()
    val upd by app.updater.state.collectAsState()
    val sticksView by app.sticks.view.collectAsState()
    // feature fork: a planner mission (.dsmission) being reviewed or flown as a guided route
    val missionOpen by app.missions.open.collectAsState()
    val missionMessage by app.missions.message.collectAsState()
    val missionSessionId by app.missions.sessionId.collectAsState()
    val missionRunning = missionOpen != null && missionSessionId != null && scanSession?.id == missionSessionId
    val missionShift by app.missions.shift.collectAsState()
    val missionTakeoff by app.missions.takeoff.collectAsState()
    val missionFirstSpot by app.missions.firstSpot.collectAsState()
    // feature fork: the field mission builder (the planner's four modes, tapped out on the map)
    val fieldTap by app.fieldMissions.tap.collectAsState()
    val fieldDraft by app.fieldMissions.draft.collectAsState()
    val fieldResult by app.fieldMissions.result.collectAsState()
    val cam by source.camera.collectAsState()
    val histogram by source.histogram.collectAsState()
    val phoneFix by app.phoneGps.fix.collectAsState()
    val zv by app.flyZones.collectAsState()
    val ackedZones by app.acknowledgedZoneNotices.collectAsState()
    // the zone whose unlock statement is open, and how that unlock went
    var unlockZone by remember { mutableStateOf<FlyZone?>(null) }
    var unlockBusy by remember { mutableStateOf(false) }
    var unlockError by remember { mutableStateOf<String?>(null) }

    var mapMain by remember { mutableStateOf(false) }
    // a pin tapped on the map: its distance and direction show at the top, and the AR view rings it
    var target by remember { mutableStateOf<Pair<String, LatLon>?>(null) }
    var sheet by remember { mutableStateOf(if (settings.safetyAcknowledged) Sheet.NONE else Sheet.SAFETY) }
    var confirm by remember { mutableStateOf<ActionCheck?>(null) }
    // a new number for every confirm panel opened, so each gets its own HoldGate even when two checks are equal
    var confirmSeq by remember { mutableStateOf(0) }
    var cmd by remember { mutableStateOf<CommandState>(CommandState.Ready) }
    var videoAspect by remember { mutableStateOf(16f / 9f) }
    // true once the decoder has reported a picture size on this link; until then the screen says "Waiting for video"
    var videoSeen by remember { mutableStateOf(false) }
    var showAllWarnings by remember { mutableStateOf(false) }
    // the Mini 2 may not report its gimbal angle, so the up/down buttons step from the last angle asked for
    var lastPitch by remember { mutableStateOf(0.0) }
    var lastBackMs by remember { mutableStateOf(0L) }
    val flash = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    val toast: (String?) -> Unit = { e -> if (e != null) Toast.makeText(ctx, e, Toast.LENGTH_LONG).show() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.kml.import(uri) }
    val spotSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.google-earth.kml+xml")) { uri -> if (uri != null) app.kml.exportSpots(uri) }
    // feature fork: one save-as screen per file type, for exporting a flight log
    var pendingExport by remember { mutableStateOf<Pair<String, com.dronesurvey.app.fork.ExportFormat>?>(null) }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.scan.models.import(uri) }
    val missionPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.missions.openFile(uri) }
    // the builder's save screen; once saved, the mission opens in the review
    val missionSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) { app.fieldMissions.save(uri); sheet = Sheet.MISSION }
    }
    // which scan the save-as screen is for: "" = the scan in progress
    var pendingScan by remember { mutableStateOf<String?>(null) }
    val scanSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id = pendingScan; pendingScan = null
        if (uri != null && id != null) app.scan.export(id.ifEmpty { null }, uri)
    }
    val logSavers = com.dronesurvey.app.fork.ExportFormat.entries.associateWith { f ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(f.mime)) { uri -> val pe = pendingExport; pendingExport = null; if (uri != null && pe != null) app.fork.export(pe.first, pe.second, uri) }
    }

    val model = if (t.model == DroneModel.OTHER) DroneModel.MINI_2 else t.model
    val fov = CameraFov.of(model, t.cameraMode)
    // ground heights (USGS lidar, cached on the phone) at home and under the drone, so the footprint knows the height above the
    // ground below even over a valley or before take-off from a deck; looked up again every ~10 m of movement
    var homeGround by remember { mutableStateOf<Double?>(null) }
    var groundBelow by remember { mutableStateOf<Double?>(null) }
    val homeKey = t.home?.let { "%.4f,%.4f".format(java.util.Locale.ROOT, it.lat, it.lon) }
    val belowKey = t.position?.let { "%.4f,%.4f".format(java.util.Locale.ROOT, it.lat, it.lon) }
    LaunchedEffect(homeKey) { homeGround = t.home?.let { app.elevation.cached(it) ?: app.elevation.height(it) } }
    LaunchedEffect(belowKey) { val pos = t.position; groundBelow = pos?.let { app.elevation.cached(it) ?: app.elevation.height(it) } }
    // AR pins are placed relative to the take-off ground, so the AR view keeps height above take-off
    val pose = t.cameraPose()
    val groundPose = t.heightM?.let { h -> t.cameraPose(com.dronesurvey.core.GroundHeight.groundOffsetM(h, settings.map.takeoffAboveGroundM, homeGround, groundBelow)) }
    val footprint = groundPose?.let { FootprintCalc.compute(it, fov) }
    // a wedge always shows which way the camera faces, even on the ground or looking at the horizon where no footprint exists
    val viewCone = t.position?.takeIf { it.valid }?.let { pos ->
        (t.gimbalYawDeg ?: t.aircraftYawDeg)?.let { yaw -> com.dronesurvey.core.ViewCone.wedge(pos, yaw, fov.hDeg) } } ?: emptyList()
    // feature fork: the pilot as an AR pin ("You"), at the pilot's ground height when lidar knows it
    val pilotPin = pilot?.takeIf { forkPrefs.pilotMarker }?.let {
        com.dronesurvey.core.ArPin("fork-pilot", com.dronesurvey.app.fork.pilotLabel(t.position, it), it, terrain.pilotAboveHomeM ?: 0.0, terrain.pilotAboveHomeM != null,
            com.dronesurvey.app.fork.ForkColors.PILOT_HEX)
    }
    // feature fork: the next scan spot as an AR pin, at the height the drone should be (so it sits where the drone goes)
    val scanTarget = scanSession?.targetSpot?.takeIf { scanGuiding }
    val scanPin = scanTarget?.let { com.dronesurvey.core.ArPin("scan-target", "${it.index + 1} · ${it.pass.short}", it.position, it.heightM, true, com.dronesurvey.app.fork.ScanColors.TARGET) }
    // feature fork (pack 03 O05): fresh mesh nodes as AR pins at an unknown height (old fixes stay on the map only)
    val meshPins = meshView.nodes.filter { !it.stale(meshNow) }.take(10).map {
        com.dronesurvey.core.ArPin("mesh-${it.num}", it.name, it.position, 0.0, false, com.dronesurvey.app.fork.MeshColors.LIVE_HEX)
    }
    val arPins = (if (pilotPin != null) pins + pilotPin else pins) + listOfNotNull(scanPin) + meshPins
    // feature fork (pack 03 N): sun times for the picked pin, else home, else the drone, else the phone; refreshed each minute
    var sunMinute by remember { mutableStateOf(System.currentTimeMillis() / 60_000) }
    LaunchedEffect(forkPrefs.sun) { while (forkPrefs.sun) { sunMinute = System.currentTimeMillis() / 60_000; kotlinx.coroutines.delay(30_000) } }
    val homeOk = t.home?.takeIf { t.homeSet && it.valid }
    val sunSite: Pair<String, LatLon>? = when {
        target != null -> target
        homeOk != null -> "home" to homeOk
        t.position?.valid == true -> "the drone" to t.position!!
        pilot != null -> "your phone" to pilot!!
        else -> null
    }
    val sunKey = sunSite?.second?.let { LatLon(Math.round(it.lat * 1000) / 1000.0, Math.round(it.lon * 1000) / 1000.0) }
    val sunDay = remember(forkPrefs.sun, sunKey, sunMinute / 60) {
        if (forkPrefs.sun && sunKey != null) com.dronesurvey.core.Sun.day(sunMinute * 60_000, sunKey, java.util.TimeZone.getDefault()) else null
    }
    val sunMap = if (forkPrefs.sun && sunSite != null) com.dronesurvey.core.Sun.position(sunMinute * 60_000, sunSite.second).let {
        com.dronesurvey.app.fork.SunMapData(sunSite.second, it.azimuthDeg, com.dronesurvey.app.fork.sunLabel(it.azimuthDeg, it.elevationDeg), it.elevationDeg > com.dronesurvey.core.Sun.HORIZON_DEG)
    } else null
    val repCandidates = remember(kmlFiles, sheet == Sheet.REPEATER) {
        val pts = kmlFiles.filter { it.visible }.flatMap { f -> f.doc.placemarks.flatMap { pm ->
            pm.geometries.filterIsInstance<com.dronesurvey.core.KmlGeometry.Point>().map { pm.name to it.coord.latLon } } }
        com.dronesurvey.core.Repeater.nearestSites(pts, t.position ?: t.home)
    }
    LaunchedEffect(sheet == Sheet.REPEATER, repChosen) {
        if (sheet != Sheet.REPEATER) return@LaunchedEffect
        while (true) {
            val sites = repCandidates.filter { it.first in repChosen }
            repLinks = if (sites.isEmpty()) emptyMap() else app.fork.siteLinks(sites).associateBy { it.name }
            kotlinx.coroutines.delay(10_000)
        }
    }
    // feature fork (pack 03 S): a saved flight being played back; closes itself the moment a live flight starts
    var replay by remember { mutableStateOf<com.dronesurvey.core.ReplayTrack?>(null) }
    var replayPos by remember { mutableStateOf(0L) }
    LaunchedEffect(t.flying, recording) { if (replay != null && (t.flying || recording)) { replay = null; toast("A flight is live, so the replay closed.") } }
    // pack 04: the dashed aim line runs from the drone to the next spot while the guide is on
    val scanAimFrom = if (scanGuiding) t.position?.takeIf { it.valid } else null
    val builderOnMap = sheet == Sheet.BUILDER
    val scanMap = remember(scanSession, scanDraft, scanDrawing, scanPreview, scanAimFrom, missionOpen, missionRunning, builderOnMap, fieldDraft, fieldResult) {
        val ses = scanSession
        // a planner mission adds its takeoff, its route in order and the shapes it came from (drawn only)
        val mis = missionOpen?.mission
        fun withMission(d: com.dronesurvey.app.fork.ScanMapData) = if (mis == null) d else d.copy(takeoff = mis.takeoff.position, route = mis.route.map { it.position }, shapes = mis.shapes())
        when {
            // the field mission builder draws its own points, takeoff and route over everything else while it's open
            builderOnMap -> com.dronesurvey.app.fork.fieldMapData(fieldDraft, fieldResult)
            ses != null -> com.dronesurvey.app.fork.ScanMapData.of(ses, scanAimFrom).let { if (missionRunning) withMission(it) else it }
            scanDraft.isNotEmpty() -> com.dronesurvey.app.fork.ScanMapData(scanDraft, closed = !scanDrawing, spots = if (scanDrawing) emptyList() else scanPreview?.spots.orEmpty())
            mis != null -> com.dronesurvey.core.MissionRoute.plan(mis).let { pl -> withMission(com.dronesurvey.app.fork.ScanMapData(pl.area, true, pl.spots)) }
            else -> null
        }
    }

    // the last warnings and position from the real drone, kept (labeled as not current) while the remote is handed off (pack 02)
    var lastKnownWarnings by remember { mutableStateOf<List<Warning>>(emptyList()) }
    var lastPos by remember { mutableStateOf<LatLon?>(null) }
    var lastYaw by remember { mutableStateOf<Double?>(null) }
    // DJI's fly-zone messages go in the banner with the app's own warnings
    val liveWarnings = FlightSafety.warnings(t) + FlyZones.warnings(zv)
    SideEffect {
        if (t.connected && t.stateFresh && !settings.demo) lastKnownWarnings = liveWarnings.filter { it.severity != Severity.INFO }
        if (t.connected && t.position != null) { lastPos = t.position; lastYaw = t.aircraftYawDeg }
    }
    val switching = handoff != null && !t.connected
    val staleWarnings = if (switching) lastKnownWarnings.map { it.copy(text = it.text + " (before switching)") } else emptyList()

    // back from DJI Fly: say so once the link is back (pack 01 frame 10), and only claim video if this build can show it
    var wasSwitching by remember { mutableStateOf(false) }
    var restored by remember { mutableStateOf(false) }
    LaunchedEffect(t.connected, handoff != null) { if (!t.connected || handoff != null) videoSeen = false }
    LaunchedEffect(handoff != null, t.connected) {
        if (handoff != null) wasSwitching = true
        else if (wasSwitching && t.connected) { wasSwitching = false; restored = true; delay(6000); restored = false }
    }

    val warnings = listOfNotNull(
        // the remote is plugged in but DJI Fly still has it: one warning with a Close DJI Fly button replaces the slow-switch one
        if (remoteBusy && !t.connected) Warning(REMOTE_BUSY, Severity.CAUTION, "DJI Fly still has the remote. Tap Close DJI Fly, then Force stop; this app connects by itself. The drone keeps flying on the sticks.")
        else handoff?.let { Warning("handoff", if (it.slow) Severity.CAUTION else Severity.INFO, it.message) },
        if (restored) Warning("restored", Severity.INFO, if (videoSeen && DjiSupport.available) "Remote connected • Live video restored." else "Remote connected.") else null,
        // demo shows a pretend drone; say so if a real one is linked at the same time
        if (settings.demo && real.connected) Warning("realdrone", Severity.CAUTION, "A real drone is connected. Demo mode sends nothing to it; turn demo off to fly it.") else null,
    ) + staleWarnings +
        // feature fork (pack 03 I): ridge above the return height along the straight line home (terrain estimate only)
        listOfNotNull(if (t.connected && t.flying && returnCheck?.state == com.dronesurvey.core.ReturnState.BELOW)
            Warning("fork-return", Severity.CAUTION, com.dronesurvey.app.fork.RETURN_CAUTION) else null) + liveWarnings
    // most serious first; the order within a level stays as FlightSafety gives it
    val sorted = warnings.sortedBy { when (it.severity) { Severity.DANGER -> 0; Severity.CAUTION -> 1; Severity.INFO -> 2 } }

    fun openDjiFly() {
        val i = ctx.packageManager.getLaunchIntentForPackage(DJI_FLY_PACKAGE)
        if (i == null) toast("DJI Fly isn't installed on this phone.")
        else runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { toast("Couldn't open DJI Fly: ${it.message}") }
    }

    // feature fork (pack 03 R): offer the daily checklist once per local day, on the ground with a real drone whose state is known
    val checklistNow = forkPrefs.checklist && forkPrefs.checklistDay != app.fork.today() && !settings.demo && settings.safetyAcknowledged &&
        t.connected && t.stateFresh && !t.flying && handoff == null
    LaunchedEffect(checklistNow, sheet, confirm) { if (checklistNow && sheet == Sheet.NONE && confirm == null) { checkTicks = emptySet(); sheet = Sheet.CHECKLIST } }

    // DJI Fly's app info page, where Force stop is. Android only lets the pilot stop another app, so this is one tap away
    fun closeDjiFly() {
        runCatching {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$DJI_FLY_PACKAGE"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { toast("Couldn't open DJI Fly's app info: ${it.message}") }
    }
    val warningAction: (Warning) -> Pair<String, () -> Unit>? = { w -> if (w.key == REMOTE_BUSY) "Close DJI Fly" to ::closeDjiFly else null }

    fun pitchTo(deg: Double) { val d = deg.coerceIn(-90.0, 0.0); lastPitch = d; app.scan.assumedPitchDeg = d; source.setGimbalPitch(d, toast) }
    val pitchNow = t.gimbalPitchDeg ?: lastPitch

    // a stray back press mustn't close the app mid-flight; with a panel open, back closes the panel
    BackHandler(enabled = t.flying || sheet != Sheet.NONE || confirm != null || scanDrawing || measuring || replay != null || unlockZone != null) {
        when {
            replay != null -> replay = null
            fieldTap != com.dronesurvey.app.fork.FieldTap.NONE -> app.fieldMissions.stopTapping()
            sheet == Sheet.BUILDER -> { app.fieldMissions.clearMessage(); sheet = Sheet.TOOLS }
            unlockZone != null && confirm == null -> { unlockZone = null; unlockError = null }
            confirm != null -> confirm = null
            // drawing a scan area: back keeps the corners and goes back to the scan panel
            scanDrawing -> { app.scan.finishDrawing(); sheet = Sheet.SCAN }
            sheet == Sheet.SCAN || sheet == Sheet.MODELS -> { app.scan.models.clearMessage(); sheet = Sheet.TOOLS }
            sheet == Sheet.CHECKLIST -> { app.fork.finishChecklist(false); sheet = Sheet.NONE }
            sheet == Sheet.MARK -> sheet = Sheet.TOOLS
            sheet == Sheet.RETURN -> sheet = Sheet.NONE
            sheet == Sheet.REPEATER -> sheet = Sheet.TOOLS
            sheet == Sheet.MESH -> sheet = Sheet.TOOLS
            sheet == Sheet.MISSION -> { app.missions.clearMessage(); sheet = Sheet.TOOLS }
            measuring && sheet == Sheet.NONE -> measuring = false
            // fork panels step back one level (Voice and Logs to Tools, Export and Delete to Logs)
            sheet == Sheet.VOICE || sheet == Sheet.LOGS || sheet == Sheet.STICKS -> sheet = Sheet.TOOLS
            sheet == Sheet.EXPORT || sheet == Sheet.DELETE -> sheet = Sheet.LOGS
            sheet != Sheet.NONE && (sheet != Sheet.SAFETY || settings.safetyAcknowledged) -> sheet = Sheet.NONE
            t.flying -> {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastBackMs < 2500) (ctx as? Activity)?.finish()
                else { lastBackMs = now; toast(if (settings.demo) "Press back again to leave." else "The drone is still flying. Press back again to leave the app.") }
            }
        }
    }

    fun ask(action: FlightAction) {
        // the first-run safety notes have to be read before any flight command
        if (!settings.safetyAcknowledged) { sheet = Sheet.SAFETY; toast("Read the safety notes first."); return }
        // a command still waiting for the drone's answer keeps its panel
        if (confirm != null && cmd is CommandState.Sending) { toast("Waiting for the drone to answer the last command."); return }
        val c0 = FlightSafety.check(action, t)
        // say before take-off if DJI's zones will stop it, so a refusal is never a surprise
        val zoneNote = if (c0.allowed && action == FlightAction.TAKEOFF) FlyZones.takeoffNote(zv, t.position ?: t.home) else null
        val c = if (zoneNote != null) c0.copy(confirmText = c0.confirmText + "\n\nFly zone: " + zoneNote) else c0
        if (c.allowed) { sheet = Sheet.NONE; cmd = CommandState.Ready; confirmSeq++; confirm = c } else toast(c.reason)
    }

    Box(Modifier.fillMaxSize().background(p.base)) {
        // ---- the two views: one full screen, the other as the preview bottom left ----
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val preview = Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(start = RAIL_START - 1.dp, bottom = EDGE).size(PREVIEW_W, PREVIEW_H)
                .clip(RoundedCornerShape(8.dp)).border(1.5.dp, p.border, RoundedCornerShape(8.dp))
            // Both views stay alive; only their size and stacking change when swapped, so the map and video don't restart.
            Box((if (mapMain) Modifier.fillMaxSize() else preview.align(Alignment.BottomStart)).zIndex(if (mapMain) 0f else 2f)) {
                MapPanel(Modifier.fillMaxSize(), settings.map, t, footprint, track, kmlFiles, viewCone = viewCone,
                    onUserMovedMap = { if (settings.map.follow) app.settings.update { it.copy(map = it.map.copy(follow = false)) } }, interactive = mapMain,
                    lastKnown = if (switching) lastPos else null, lastKnownYaw = lastYaw,
                    coverage = if (forkPrefs.coverage) coverage.map { it.footprint } else emptyList(), pilot = if (forkPrefs.pilotMarker) pilot else null,
                    target = target?.second ?: scanTarget?.position, onPinTapped = { name, pos -> target = name to pos },
                    scan = scanMap, sun = sunMap, meshNodes = meshView.nodes, meshNowMs = meshNow,
                    measure = if (measuring) measurePts else emptyList(), measureClosed = measureClosed,
                    onMapTap = if (builderOnMap && fieldTap != com.dronesurvey.app.fork.FieldTap.NONE) ({ ll: LatLon -> app.fieldMissions.onMapTap(ll) })
                        else if (scanDrawing) ({ ll: LatLon -> app.scan.addCorner(ll) })
                        else if (measuring && mapMain && sheet == Sheet.NONE && confirm == null) ({ ll: LatLon -> if (!measureClosed) measurePts = measurePts + ll }) else null,
                    zones = zv.zones, onZoneTapped = { if (confirm == null) sheet = Sheet.ZONES },
                    phone = phoneFix?.position, phoneAccuracyM = phoneFix?.accuracyM,
                    onLongPress = { ll -> app.kml.addSpot(ll, "dropped on the map" + if (settings.demo) " (demo)" else ""); toast("Pin added to My spots.") })
                if (!mapMain) PreviewTap("pip-map", "Show the map full screen") { mapMain = true }
            }
            Box((if (mapMain) preview.align(Alignment.BottomStart) else Modifier.fillMaxSize()).zIndex(if (mapMain) 2f else 0f).background(p.base), contentAlignment = Alignment.Center) {
                VideoArea(t, status, source.hasLiveVideo, videoAspect, { w, h -> videoAspect = w.toFloat() / h; videoSeen = true }, pose, fov, arPins,
                    settings.arPins, settings.arMaxRangeM, settings.demo, switching, small = mapMain, target = target?.second, videoSeen = videoSeen,
                    grid = settings.cameraGrid, forkGrid = forkPrefs.grid && !mapMain)
                if (mapMain) PreviewTap("pip-video", "Show the video full screen") { mapMain = false }
            }
        }

        // demo mode: a yellow edge round the whole screen, so a pretend flight never looks like a real one (pack 01 frame 8)
        if (settings.demo) Box(Modifier.fillMaxSize().zIndex(4f).border(3.dp, p.demo))

        // ---- everything drawn over the views keeps clear of the camera cutout ----
        BoxWithConstraints(Modifier.fillMaxSize().zIndex(5f).windowInsetsPadding(WindowInsets.displayCutout)) {
            val screenH = maxHeight
            val banner = sorted.firstOrNull()
            val railTop = STATUS_H + (if (banner != null) BANNER_H else 0.dp) + EDGE
            val centreBottom = STRIP_H + EDGE + 6.dp

            Column(Modifier.fillMaxWidth()) {
                // the 48 dp top bar and 54 dp numbers strip are fixed heights, so very large phone font sizes are capped there
                CappedFont { StatusBar(t, status, settings.demo, handoff, onDjiFly = ::openDjiFly, logging = recording) {
                    // a confirm panel stays on top; Menu waits until it is closed
                    if (confirm == null) sheet = if (sheet == Sheet.MENU) Sheet.NONE else Sheet.MENU
                } }
                if (banner != null) Banner(banner, sorted.size, showAllWarnings, warningAction(banner)) { showAllWarnings = !showAllWarnings }
            }

            // ---- flight buttons (left rail) ----
            Column(Modifier.padding(start = RAIL_START, top = railTop), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    // after switching back from DJI Fly the buttons wait for the drone; Take off would be wrong if it's in the air
                    switching -> DsButton("Reconnecting…", DsIcons.Link, enabled = false) {}
                    // linked but the flight controller hasn't reported yet: the drone's state is unknown, so nothing is offered
                    t.connected && !t.stateFresh -> DsButton("Waiting for drone state…", DsIcons.Time, enabled = false) {}
                    else -> {
                        if (t.landingConfirmationNeeded) DsButton("Confirm landing", DsIcons.Check, style = BtnStyle.DANGER) { ask(FlightAction.CONFIRM_LANDING) }
                        if (!t.flying) DsButton("Take off", DsIcons.Takeoff, enabled = t.connected) { ask(FlightAction.TAKEOFF) }
                        else if (t.landing) DsButton("Stop landing", DsIcons.Stop) { ask(FlightAction.CANCEL_LANDING) }
                        else DsButton("Land", DsIcons.Land) { ask(FlightAction.LAND) }
                        if (t.goingHome) DsButton("Stop return home", DsIcons.Stop, style = BtnStyle.GOING_HOME) { ask(FlightAction.CANCEL_RETURN_HOME) }
                        else DsButton("Return home", DsIcons.Home, enabled = t.flying) { ask(FlightAction.RETURN_HOME) }
                    }
                }
            }

            // ---- gimbal and camera (right rail) ----
            Row(Modifier.align(Alignment.TopEnd).padding(end = RIGHT_RAIL_END, top = railTop), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val on = t.connected
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SquareButton(DsIcons.Up, null, enabled = on, description = "Tilt camera up") { pitchTo(pitchNow + 10) }
                    SquareButton(DsIcons.Level, "Level", enabled = on) { pitchTo(0.0) }
                    SquareButton(DsIcons.Down, null, enabled = on, description = "Tilt camera down") { pitchTo(pitchNow - 10) }
                    SquareButton(DsIcons.Nadir, "-90°", enabled = on, description = "Point camera straight down") { pitchTo(-90.0) }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val photo = t.cameraMode == CameraMode.PHOTO
                    SquareButton(if (photo) DsIcons.Camera else DsIcons.Video, if (photo) "Photo" else "Video", width = 60.dp, enabled = on && !t.recording,
                        description = if (photo) "Photo mode, tap for video" else "Video mode, tap for photo") {
                        source.setCameraMode(if (photo) CameraMode.VIDEO else CameraMode.PHOTO, toast)
                    }
                    Shutter(photo, t.recording || (photo && t.shootingTimed), on) {
                        when {
                            // a Timed shot series runs until the shutter is pressed again
                            photo && t.shootingTimed -> source.stopShootPhoto(toast)
                            photo -> source.shootPhoto { e -> if (e != null) toast(e) else { app.fork.photoTaken(app.telemetry.value, footprint); app.scan.photoTaken(app.telemetry.value, lastPitch); scope.launch { flash.snapTo(0.8f); flash.animateTo(0f, tween(350)) } } }
                            else -> source.setRecording(!t.recording, toast)
                        }
                    }
                    // what the camera is set to ("4K 30", "Single"); a tap opens the camera settings, as in DJI Fly
                    Box(Modifier.width(60.dp).height(28.dp).clip(RoundedCornerShape(6.dp)).background(if (t.recording) p.rec else p.surface.copy(alpha = 0.92f))
                        .border(1.dp, if (sheet == Sheet.CAMERA) p.accent else Color.Transparent, RoundedCornerShape(6.dp))
                        .clickable { if (confirm == null) sheet = if (sheet == Sheet.CAMERA) Sheet.NONE else Sheet.CAMERA }
                        .testTag("camera-settings").semantics { contentDescription = "Camera settings" },
                        contentAlignment = Alignment.Center) {
                        val summary = CameraBook.summary(cam, t.cameraMode)
                        Text(when { t.recording -> Units.clock(t.recordingSec); t.shootingTimed -> "TIMED"; summary.isNotEmpty() -> summary; photo -> "PHOTO"; else -> "VIDEO" },
                            color = p.text, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Column(Modifier.width(60.dp).clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.92f)).padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Tilt", color = p.secondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(t.gimbalPitchDeg?.let { "%.0f°".format(it) } ?: "—", color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // ---- numbers along the bottom ----
            Box(Modifier.align(Alignment.BottomEnd)) {
                CappedFont {
                    TelemetryStrip(t, groundEst = if (forkPrefs.aboveGround) (terrain.aboveGroundM?.let { "≈" + Units.ft(it) } ?: if (t.connected && t.flying) "Unknown" else "—") else null,
                        modifier = Modifier.padding(start = RAIL_START + PREVIEW_W + 19.dp, end = 12.dp, bottom = EDGE).fillMaxWidth().height(STRIP_H))
                }
            }

            // feature fork (Astra pack 03 E, C): line-of-sight badge and photo-coverage badge at the top of the view, between the rails
            // (below the target chip when a pin is picked)
            if (measuring && confirm == null && sheet == Sheet.NONE) {
                Row(Modifier.fillMaxWidth().padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp, top = railTop - 9.dp + (if (target != null) 44.dp else 0.dp)).clipToBounds()) {
                    com.dronesurvey.app.fork.MeasureBadge(measurePts, measureClosed)
                }
                com.dronesurvey.app.fork.MeasureControls(Modifier.align(Alignment.BottomStart).padding(start = RAIL_START + PREVIEW_W + 19.dp, bottom = STRIP_H + EDGE + 10.dp),
                    measurePts.size, measureClosed, onUndo = { if (measureClosed) measureClosed = false else measurePts = measurePts.dropLast(1) },
                    onClose = { measureClosed = !measureClosed }, onDone = { measuring = false })
            } else if (confirm == null && sheet == Sheet.NONE && !showAllWarnings && t.connected && t.flying) {
                Row(Modifier.fillMaxWidth().padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp,
                    top = railTop - 9.dp + (if (target != null) 44.dp else 0.dp) + (if (forkPrefs.sun) 54.dp else 0.dp)).clipToBounds(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (forkPrefs.lineOfSight) com.dronesurvey.app.fork.SightBadge(terrain) { sheet = Sheet.SIGHT }
                    if (forkPrefs.returnCheck && returnCheck != null) com.dronesurvey.app.fork.ReturnBadge(returnCheck) { app.sticks.refreshFailSafe(); sheet = Sheet.RETURN }
                    if (forkPrefs.coverage && mapMain && coverage.isNotEmpty()) com.dronesurvey.app.fork.CoverageBadge(coverage.size)
                }
            }

            // feature fork (pack 03 N01): sun times across the top, between the rails
            if (forkPrefs.sun && !measuring && !scanDrawing && confirm == null && sheet == Sheet.NONE && !showAllWarnings) {
                Box(Modifier.fillMaxWidth().padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp, top = railTop - 9.dp + (if (target != null) 44.dp else 0.dp)),
                    contentAlignment = Alignment.TopCenter) {
                    com.dronesurvey.app.fork.SunBanner(sunDay, sunSite?.first ?: "—")
                }
            }

            // feature fork, field missions: while the builder is on the map, its bar takes the bottom centre slot
            if (builderOnMap && fieldTap != com.dronesurvey.app.fork.FieldTap.NONE && confirm == null) {
                com.dronesurvey.app.fork.FieldTapBar(Modifier.align(Alignment.BottomCenter).padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp,
                    bottom = STRIP_H + EDGE + 6.dp).widthIn(max = 520.dp), app.fieldMissions, onDone = {})
            }
            // the full map, standing still, while points are tapped
            LaunchedEffect(builderOnMap && fieldTap != com.dronesurvey.app.fork.FieldTap.NONE) {
                if (builderOnMap && fieldTap != com.dronesurvey.app.fork.FieldTap.NONE) {
                    mapMain = true
                    if (settings.map.follow) app.settings.update { it.copy(map = it.map.copy(follow = false)) }
                }
            }
            // option A of the takeoff check: a live readout toward the first spot on the flying screen
            val fs = missionFirstSpot
            if (missionRunning && missionTakeoff.choice == com.dronesurvey.core.TakeoffChoice.FLY_TO_FIRST && !missionTakeoff.confirmed && confirm == null && sheet == Sheet.NONE) {
                val txt = if (fs == null) "Takeoff check: fly by hand to spot 1 · waiting for position" else {
                    val up = when { kotlin.math.abs(fs.heightErrorM) <= com.dronesurvey.core.TakeoffCheck.SPOT_VERTICAL_M -> "height OK"
                        fs.heightErrorM < 0 -> "climb " + com.dronesurvey.core.Units.ft(-fs.heightErrorM); else -> "descend " + com.dronesurvey.core.Units.ft(fs.heightErrorM) }
                    "Takeoff check: fly by hand to spot 1 · " + com.dronesurvey.core.Units.ft(fs.horizontalM) + " away · " + up + if (fs.within) " · holding…" else ""
                }
                Text(txt, color = if (fs?.within == true) p.accent else com.dronesurvey.app.fork.ScanColors.target, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = railTop + 44.dp).clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.9f))
                        .padding(horizontal = 10.dp, vertical = 4.dp).testTag("takeoff-banner"))
            }
            // feature fork, guided scan: the corner bar while drawing the area, and the lead-to-spot card while a scan runs
            if (scanDrawing && confirm == null) {
                // pack 04 frames 04-05: the bottom centre slot, the same place the guide card uses
                com.dronesurvey.app.fork.ScanDrawBar(Modifier.align(Alignment.BottomCenter).padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp,
                    bottom = STRIP_H + EDGE + 6.dp).widthIn(max = 470.dp), scanDraft.size,
                    com.dronesurvey.core.ScanPlanner.problem(scanDraft), onUndo = { app.scan.undoCorner() }, onClear = { app.scan.clearArea() },
                    onDone = { app.scan.finishDrawing(); sheet = Sheet.SCAN },
                    areaM2 = if (scanDraft.size >= 3) com.dronesurvey.core.ScanPlanner.areaM2(scanDraft) else null)
            }
            // feature fork (pack 03 L): overlap with the last photo of this flight, in the bottom centre slot when the scan guide
            // and the measuring controls aren't using it; only with a ground patch the camera really sees (not cut at the sky)
            val fp = footprint
            val overlapNow = if (forkPrefs.overlap && t.connected && t.flying && coverage.isNotEmpty() && fp != null && !fp.clipped && !coverage.last().footprint.isEmpty())
                com.dronesurvey.core.Overlap.fraction(fp.outline, coverage.last().footprint) else null
            if (overlapNow != null && !scanGuiding && !scanDrawing && !measuring && confirm == null && sheet == Sheet.NONE) {
                com.dronesurvey.app.fork.OverlapBar(overlapNow, Modifier.align(Alignment.BottomCenter).padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp,
                    bottom = STRIP_H + EDGE + 6.dp).widthIn(max = 520.dp))
            }
            val ss = scanSession
            if (ss != null && scanGuiding && !scanDrawing && confirm == null && sheet == Sheet.NONE) {
                val spot = ss.targetSpot
                val guide = spot?.let { com.dronesurvey.core.ScanGuide.guide(it, t, assumedPitchDeg = lastPitch) }
                com.dronesurvey.app.fork.ScanGuideCard(Modifier.align(Alignment.BottomCenter).padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp,
                    bottom = STRIP_H + EDGE + 6.dp).widthIn(max = 470.dp), ss, guide, ss.plan.settings.capture == com.dronesurvey.core.ScanCapture.VIDEO,
                    onBack = { app.scan.back() }, onSkip = { app.scan.skip() }, onTilt = { d -> if (t.connected) pitchTo(d) else toast("Connect the drone to set the tilt.") },
                    onHide = { app.scan.setGuiding(false) }, onOpen = { app.scan.clearMessage(); sheet = Sheet.SCAN })
            }

            // pack 04 frame 34: while a confirmation (landing) has the screen, the guide steps aside and a small chip keeps the count
            if (ss != null && scanGuiding && confirm != null) {
                com.dronesurvey.app.fork.ScanPausedChip(Modifier.align(Alignment.TopCenter).padding(top = railTop), ss)
            }

            // one tap for lidar on the big map: turns the all-sides hillshade on, or every lidar layer off
            // (hidden while the bottom slot is drawing, measuring or guiding: pack 04 keeps one tool there at a time)
            if (mapMain && confirm == null && sheet == Sheet.NONE && !measuring && !scanDrawing && !(scanGuiding && scanSession != null)) {
                val lidarOn = settings.map.lidarOn.isNotEmpty()
                SquareButton(DsIcons.Layers, if (lidarOn) "Lidar on" else "Lidar", Modifier.align(Alignment.BottomStart)
                    .padding(start = RAIL_START + PREVIEW_W + 19.dp, bottom = STRIP_H + EDGE + 8.dp), width = 72.dp,
                    description = if (lidarOn) "Turn lidar layers off" else "Turn on lidar hillshade") {
                    app.settings.update { it.copy(map = it.map.copy(lidarOn = if (lidarOn) emptyMap() else mapOf("lidar:multi" to 0.6f))) }
                }
                SquareButton(DsIcons.Layers, "Layers", Modifier.align(Alignment.BottomStart)
                    .padding(start = RAIL_START + PREVIEW_W + 19.dp + 80.dp, bottom = STRIP_H + EDGE + 8.dp), width = 72.dp,
                    description = "Open map layers") { sheet = Sheet.LAYERS }
            }
            // after dragging the big map, one tap puts the drone back in the middle (hidden while the bottom slot is drawing or guiding)
            if (mapMain && !settings.map.follow && t.position != null && confirm == null && sheet == Sheet.NONE && !(scanGuiding && scanSession != null) && !scanDrawing) {
                DsButton("Re-center", DsIcons.Center, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = STRIP_H + EDGE + 8.dp), width = 172.dp) {
                    app.settings.update { it.copy(map = it.map.copy(follow = true)) }
                }
            }

            // the picked pin: direction from the drone's nose, name and distance; tap to clear (shown when no panel is open)
            val tg = target
            if (tg != null && confirm == null && sheet == Sheet.NONE) {
                // distance from the drone, or from the phone when no drone is linked
                val fromPhone = t.position == null && phoneFix != null
                val pos = t.position ?: phoneFix?.position
                Row(Modifier.align(Alignment.TopCenter).padding(top = railTop).height(36.dp).clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.92f))
                    .border(1.5.dp, p.accent, RoundedCornerShape(6.dp)).clickable { target = null }.semantics { contentDescription = "Target ${tg.first}, tap to clear" }
                    .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val yaw = if (fromPhone) null else t.aircraftYawDeg
                    if (pos != null && yaw != null) Icon(DsIcons.Drone, null, Modifier.size(18.dp).rotate(Geo.norm180(Geo.bearingDeg(pos, tg.second) - yaw).toFloat()), tint = p.accent)
                    Text(tg.first.take(24), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(if (pos != null) Units.distance(Geo.distanceM(pos, tg.second)) + " · " + "%03.0f°".format(Geo.norm360(Geo.bearingDeg(pos, tg.second))) + (if (fromPhone) " from you" else "") else "no position yet",
                        color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Icon(DsIcons.Close, null, Modifier.size(16.dp), tint = p.secondary)
                }
            }

            // demo label in the picture (pack 01 frame 8)
            if (settings.demo && !mapMain && confirm == null && sheet == Sheet.NONE) {
                Box(Modifier.align(Alignment.TopCenter).padding(top = railTop + if (tg != null) 44.dp else 40.dp).clip(RoundedCornerShape(6.dp)).background(p.demo).padding(horizontal = 32.dp, vertical = 8.dp)) {
                    Text("DEMO / SIMULATED FLIGHT", color = p.onLight, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            // ---- camera readout and histogram over the video (DJI Fly keeps these on screen) ----
            if (!mapMain && t.connected && confirm == null && sheet == Sheet.NONE && !showAllWarnings) {
                Text(CameraBook.readout(cam), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = RIGHT_RAIL_END + 130.dp, bottom = STRIP_H + EDGE + 4.dp).clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 6.dp, vertical = 2.dp).testTag("camera-readout"))
                histogram?.let { h ->
                    HistogramView(h, Modifier.align(Alignment.TopEnd).padding(end = RIGHT_RAIL_END + 130.dp, top = railTop).size(110.dp, 54.dp).testTag("histogram"))
                }
            }

            // ---- the middle: the open panel, between the rails and above the numbers ----
            // A confirm panel may grow down over the numbers strip when its text needs the room (large font sizes, U03); at
            // normal sizes it ends above the strip like the other panels, because it only takes the height its content needs.
            val centre = Modifier.padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp, top = railTop - 1.dp,
                bottom = if (confirm != null) EDGE else centreBottom)
            Box(centre.fillMaxSize().zIndex(if (confirm != null) 1f else 0f), contentAlignment = Alignment.TopCenter) {
                val panel = Modifier.widthIn(max = 520.dp).fillMaxWidth()
                val zoneNotice = FlyZones.nextToAcknowledge(zv, ackedZones)
                // a DJI fly-zone message that needs "I understand" comes first (but never over a command waiting for its answer)
                if (zoneNotice != null && cmd !is CommandState.Sending) ZoneNoticePanel(panel.heightIn(max = screenH), zoneNotice, zv,
                    onUnderstood = { app.acknowledgeZoneNotice(zoneNotice.key) },
                    onOpenZones = { app.acknowledgeZoneNotice(zoneNotice.key); if (confirm == null) sheet = Sheet.ZONES })
                else if (unlockZone != null && confirm == null) {
                    val z = unlockZone!!
                    UnlockPanel(panel, z, zv, t.connected, unlockBusy, unlockError,
                        onConfirm = {
                            unlockBusy = true; unlockError = null
                            source.unlockZone(z.id) { e ->
                                unlockBusy = false
                                if (e == null) { unlockZone = null; toast("${z.name} unlocked. If the drone still refuses, restart it so it reloads the unlock.") } else unlockError = e
                            }
                        },
                        onSignIn = {
                            val act = ctx as? Activity
                            if (act == null) toast("Couldn't open DJI's sign-in.")
                            else { com.dronesurvey.app.MainActivity.ownScreenOpen = true; source.signIn(act) { e -> if (e != null) unlockError = e } }
                        },
                        onCancel = { unlockZone = null; unlockError = null; unlockBusy = false })
                }
                else if (showAllWarnings && sorted.size > 1 && confirm == null) WarningList(sorted, panel.heightIn(max = screenH), warningAction) { showAllWarnings = false }
                else if (confirm != null) {
                    val c = confirm!!
                    val live = FlightSafety.check(c.action, t)
                    val gate = remember(confirmSeq) { HoldGate() }
                    // anything that changes whether this command makes sense cancels a hold in progress (pack 02, H03)
                    val key = listOf(source, t.connected, t.stateFresh, t.flying, t.landing, t.goingHome, t.landingConfirmationNeeded, live.allowed, settings.demo)
                    HoldPanel(c, live, gate, key, cmd, settings.demo, panel, onFire = {
                        cmd = CommandState.Sending
                        source.perform(c.action) { e ->
                            scope.launch {
                                gate.result(e)
                                val label = c.action.label
                                // a refusal gets DJI's fly-zone reason with it when there is one
                                val why = if (e != null) FlyZones.explainRefusal(app.flyZones.value, app.telemetry.value.position ?: app.telemetry.value.home) else null
                                val err = e?.let { if (why != null) "$it\n\nFly zones: $why" else it }
                                if (confirm === c) { if (err == null) { confirm = null; cmd = CommandState.Ready } else cmd = CommandState.Failed(err) }
                                toast(err?.let { "$label failed: $it" } ?: "$label: sent" + if (settings.demo) " to the demo drone" else "")
                            }
                        }
                    }, onCancel = { confirm = null; cmd = CommandState.Ready })
                } else when (sheet) {
                    Sheet.MENU -> MenuPanel(panel, settings.demo, settings.arPins, t.simulatorActive, t.connected, settings.freeRemoteOnLeave, settings.brightSun,
                        onLayers = { sheet = Sheet.LAYERS }, onKml = { sheet = Sheet.KML },
                        onToggleAr = { app.settings.update { it.copy(arPins = !it.arPins) } },
                        onToggleDemo = {
                            // never swap the screen to (or away from) the pretend drone while a real one is in the air
                            if (DjiDrone.telemetry.value.flying) toast("Demo mode can't be switched while the real drone is flying.")
                            else { app.setDemo(!settings.demo); sheet = Sheet.NONE }
                        },
                        onToggleFreeRemote = { app.settings.update { it.copy(freeRemoteOnLeave = !it.freeRemoteOnLeave) } },
                        onToggleSun = { app.settings.update { it.copy(brightSun = !it.brightSun) } },
                        onSimulator = { app.phoneLocation(); ask(if (t.simulatorActive) FlightAction.STOP_SIMULATOR else FlightAction.START_SIMULATOR) },
                        onSafety = { sheet = Sheet.SAFETY }, onAbout = { sheet = Sheet.ABOUT }, onClose = { sheet = Sheet.NONE }, onOffline = { sheet = Sheet.OFFLINE },
                        onFlyZones = { sheet = Sheet.ZONES }, zoneNote = zv.stateText, onTools = { sheet = Sheet.TOOLS })
                    Sheet.ZONES -> FlyZonesPanel(panel, zv, t.position ?: t.home ?: zv.loadedAt, t.connected,
                        onUnlock = { z -> unlockError = null; unlockBusy = false; unlockZone = z },
                        onSignIn = {
                            val act = ctx as? Activity
                            if (act == null) toast("Couldn't open DJI's sign-in.")
                            else { com.dronesurvey.app.MainActivity.ownScreenOpen = true; source.signIn(act, toast) }
                        },
                        onSignOut = { source.signOut(toast) },
                        onRefresh = { (t.position ?: zv.loadedAt ?: app.phoneLocation())?.let { source.refreshZones(it) } ?: toast("No position yet.") },
                        onLoadCustom = { source.loadCustomUnlocks { e -> toast(e ?: "Custom unlocks loaded onto the drone.") } },
                        onSetCustom = { id, on -> source.setCustomUnlock(id, on, toast) },
                        onSample = { source.sampleZoneWarning() },
                        onClose = { sheet = Sheet.NONE })
                    Sheet.LAYERS -> LayersPanel(panel, settings.map, { m -> app.settings.update { it.copy(map = m) } }) { sheet = Sheet.NONE }
                    Sheet.KML -> KmlPanel(panel, kmlFiles, kmlMessage, onImport = { app.kml.clearMessage(); com.dronesurvey.app.MainActivity.ownScreenOpen = true; picker.launch(arrayOf("*/*")) },
                        onVisible = { id, v -> app.kml.setVisible(id, v) }, onRemove = { app.kml.remove(it) }, onClose = { app.kml.clearMessage(); sheet = Sheet.NONE },
                        spotCount = kmlFiles.firstOrNull { it.id == "myspots" }?.doc?.pointCount ?: 0,
                        canMarkDrone = t.connected && t.position != null, canMarkCentre = t.connected && footprint?.center != null,
                        onMarkDrone = { t.position?.let { pos -> app.kml.addSpot(pos, "drone position" + (t.heightM?.let { h -> ", " + Units.ft(h) + " up" } ?: "") + if (settings.demo) " (demo)" else "") } },
                        onMarkCentre = { footprint?.center?.let { c -> app.kml.addSpot(c, "camera centre on the ground" + if (settings.demo) " (demo)" else "") } },
                        canMarkPhone = phoneFix != null,
                        onMarkPhone = { phoneFix?.let { f -> app.kml.addSpot(f.position, "where I stood (phone GPS" + (f.accuracyM?.let { a -> ", about " + Units.ft(a.toDouble()) } ?: "") + ")") } },
                        onExportSpots = { com.dronesurvey.app.MainActivity.ownScreenOpen = true; spotSaver.launch("My spots.kml") })
                    Sheet.SAFETY -> SafetyPanel(panel, !settings.safetyAcknowledged) { app.settings.update { it.copy(safetyAcknowledged = true) }; sheet = Sheet.NONE }
                    Sheet.ABOUT -> AboutPanel(panel, status, onClose = { sheet = Sheet.NONE }, update = upd, flying = t.flying || real.flying, onUpdate = {
                        val u = app.updater
                        when (val st = upd) {
                            is com.dronesurvey.app.update.Updater.State.Available -> scope.launch { u.download(st) }
                            is com.dronesurvey.app.update.Updater.State.Ready ->
                                if (!u.canInstall()) { toast("Allow DroneSurvey to install updates, then tap Install again."); u.openInstallPermission() }
                                else runCatching { u.install(st) }.onFailure { toast("Couldn't open the installer: ${it.message}") }
                            is com.dronesurvey.app.update.Updater.State.Checking, is com.dronesurvey.app.update.Updater.State.Downloading -> {}
                            else -> scope.launch { u.check() }
                        }
                    }, onSwitchChannel = { scope.launch { app.updater.check(app.updater.channel.other) } })
                    Sheet.TOOLS -> com.dronesurvey.app.fork.ToolsPanel(panel, forkPrefs, onChange = { n -> app.fork.prefs.update { n } },
                        onLogs = { app.fork.clearMessage(); sheet = Sheet.LOGS }, onVoice = { sheet = Sheet.VOICE }, onClose = { sheet = Sheet.NONE },
                        onMark = { app.kml.clearMessage(); marksMade = 0; sheet = Sheet.MARK },
                        onMeasure = {
                            // measuring happens on the big map, which stops following the drone so taps land where they're meant
                            sheet = Sheet.NONE; mapMain = true; measuring = true; measurePts = emptyList(); measureClosed = false
                            if (settings.map.follow) app.settings.update { it.copy(map = it.map.copy(follow = false)) }
                        },
                        onChecklist = { checkTicks = emptySet(); sheet = Sheet.CHECKLIST },
                        onSticks = { app.sticks.refreshFailSafe(); sheet = Sheet.STICKS }, sticksOn = sticksView.on,
                        onReturn = { app.sticks.refreshFailSafe(); sheet = Sheet.RETURN },
                        onRepeater = { sheet = Sheet.REPEATER },
                        onMesh = {
                            // demo mode shows three sample nodes and never connects to anything
                            if (settings.demo && meshView.nodes.isEmpty()) (t.home ?: t.position)?.let { c -> app.mesh.demoNodes(com.dronesurvey.app.fork.demoMeshNodes(c)) }
                            meshNow = System.currentTimeMillis(); sheet = Sheet.MESH
                        },
                        onScan = { app.scan.clearMessage(); sheet = Sheet.SCAN }, onModels = { app.scan.models.clearMessage(); sheet = Sheet.MODELS }, scanning = scanSession != null,
                        onMission = { app.missions.clearMessage(); sheet = Sheet.MISSION }, missionOpen = missionOpen != null,
                        onNewMission = { app.fieldMissions.clearMessage(); sheet = Sheet.BUILDER })
                    Sheet.VOICE -> com.dronesurvey.app.fork.VoicePanel(panel, forkPrefs, speechProblem, onChange = { n -> app.fork.prefs.update { n } },
                        onTest = { app.fork.testVoice() }, onClose = { sheet = Sheet.TOOLS })
                    Sheet.LOGS -> com.dronesurvey.app.fork.LogsPanel(panel, flightLogs, recording, forkMessage,
                        onExport = { app.fork.clearMessage(); chosenLog = it; sheet = Sheet.EXPORT },
                        onDelete = { if (app.fork.isActive(it.id)) toast("This flight is still being recorded.") else { chosenLog = it; sheet = Sheet.DELETE } },
                        onClose = { app.fork.clearMessage(); sheet = Sheet.TOOLS },
                        onReplay = { l ->
                            if (t.flying || recording) toast("Replay opens once the drone has landed.")
                            else scope.launch {
                                val log = app.fork.loadForReplay(l.id)
                                val tr = log?.let { com.dronesurvey.core.ReplayTrack(it) }
                                if (tr == null || !tr.playable) toast("This flight is too short to replay.")
                                else if (!t.flying && !recording) { replayPos = 0; replay = tr; sheet = Sheet.NONE }
                            }
                        })
                    Sheet.EXPORT -> chosenLog?.let { l ->
                        com.dronesurvey.app.fork.ExportPanel(panel, l, forkMessage, onPick = { f ->
                            pendingExport = l.id to f; com.dronesurvey.app.MainActivity.ownScreenOpen = true; logSavers.getValue(f).launch(com.dronesurvey.app.fork.logFileName(l, f))
                        }, onClose = { sheet = Sheet.LOGS })
                    } ?: run { sheet = Sheet.LOGS }
                    Sheet.DELETE -> chosenLog?.let { l ->
                        com.dronesurvey.app.fork.DeletePanel(panel, l, onDelete = { app.fork.delete(l.id); chosenLog = null; sheet = Sheet.LOGS }, onCancel = { sheet = Sheet.LOGS })
                    } ?: run { sheet = Sheet.LOGS }
                    Sheet.SIGHT -> com.dronesurvey.app.fork.SightPanel(panel, terrain) { sheet = Sheet.NONE }
                    Sheet.RETURN -> com.dronesurvey.app.fork.ReturnPanel(panel, returnCheck) { sheet = Sheet.NONE }
                    Sheet.MESH -> com.dronesurvey.app.fork.MeshPanel(panel, meshView, remember(sheet) { app.mesh.pairedDevices() }, remember(sheet) { app.mesh.bluetoothProblem() },
                        drone = t.position?.takeIf { it.valid && t.connected }, fixAgeMs = lastFixAt?.let { android.os.SystemClock.elapsedRealtime() - it }, nowMs = meshNow,
                        onConnect = { d -> if (settings.demo) toast("Demo mode doesn't connect to radios.") else app.mesh.connect(d) },
                        onDisconnect = { app.mesh.disconnect() },
                        onSend = { app.mesh.sendDronePosition(lastFixAt?.let { android.os.SystemClock.elapsedRealtime() - it }) },
                        onClose = { sheet = Sheet.TOOLS })
                    Sheet.REPEATER -> com.dronesurvey.app.fork.RepeaterPanel(panel, forkPrefs.payloadG, onPayload = { g -> app.fork.prefs.update { it.copy(payloadG = g) } },
                        aboveGroundM = terrain.aboveGroundM, flying = t.connected && t.flying, candidates = repCandidates, chosen = repChosen,
                        onToggle = { n -> repChosen = if (n in repChosen) repChosen - n else (repChosen + n).let { s -> if (s.size > 3) s.drop(1).toSet() else s } },
                        links = repLinks, onClose = { sheet = Sheet.TOOLS })
                    Sheet.MARK -> {
                        val camPos = footprint?.center
                        val dronePos = t.position?.takeIf { t.connected }
                        com.dronesurvey.app.fork.MarkPanel(panel, markAt, camPos != null, dronePos != null, kmlMessage, marksMade > 0,
                            onAt = { markAt = it },
                            onMark = { type ->
                                val pos = if (markAt == com.dronesurvey.app.fork.MarkAt.CAMERA) camPos else dronePos
                                if (pos != null) {
                                    val note = (if (markAt == com.dronesurvey.app.fork.MarkAt.CAMERA) "camera centre on the ground" else "under the drone" + (t.heightM?.let { h -> ", " + Units.ft(h) + " up" } ?: "")) +
                                        if (settings.demo) " (demo)" else ""
                                    app.kml.addSpot(pos, note, type); marksMade++
                                }
                            },
                            onUndo = { if (marksMade > 0) { app.kml.removeLastSpot(); marksMade-- } },
                            onClose = { app.kml.clearMessage(); sheet = Sheet.NONE })
                    }
                    Sheet.CHECKLIST -> com.dronesurvey.app.fork.ChecklistPanel(panel, checkTicks,
                        onTick = { i ->
                            checkTicks = if (i in checkTicks) checkTicks - i else checkTicks + i
                            if (checkTicks.size == com.dronesurvey.app.fork.CHECKLIST_ITEMS.size) { app.fork.finishChecklist(true); sheet = Sheet.NONE }
                        },
                        onSkip = { app.fork.finishChecklist(false); sheet = Sheet.NONE })
                    Sheet.STICKS -> {
                        // the demo drone's telemetry updates 10 times a second, so these switches redraw with it
                        val demoControls = (source as? com.dronesurvey.app.drone.DemoDrone)?.let { d ->
                            com.dronesurvey.app.fork.DemoStickControls(d.demoLinkWeak, d.demoLinkLost,
                                onWeak = { on -> d.demoWeakLink(on) }, onLost = { on -> d.demoLoseLink(on) }, onNudge = { d.demoNudgeSticks() })
                        }
                        com.dronesurvey.app.fork.SticksPanel(panel, sticksView, settings.demo, demoControls,
                            onTurnOn = { if (!settings.safetyAcknowledged) { sheet = Sheet.SAFETY; toast("Read the safety notes first.") } else app.sticks.turnOn() },
                            onTurnOff = { app.sticks.turnOff() }, onArm = { app.sticks.arm() }, onDisarm = { app.sticks.disarm() },
                            onStartAxis = { m -> app.sticks.startAxis(m) }, onStartLeg = { app.sticks.startLeg() },
                            onStop = { app.sticks.stop() }, onClearLock = { app.sticks.clearLock() },
                            onSetFailSafe = { f -> app.sticks.setFailSafe(f) { e -> toast(e?.let { "Signal-loss setting not changed: $it" } ?: "Signal-loss setting: ${f.label}") } },
                            onClose = { sheet = Sheet.NONE })
                    }
                    Sheet.SCAN -> com.dronesurvey.app.fork.ScanPanel(panel, scanSettings, scanDraft, scanPreview, scanTerrain, scanSession, scanPast, scanMessage,
                        shapes = kmlFiles.filter { it.visible }.flatMap { f -> f.doc.placemarks.flatMap { pm -> pm.geometries.filterIsInstance<com.dronesurvey.core.KmlGeometry.Polygon>()
                            .map { g -> pm.name.ifBlank { f.name } to g.outer.map { c -> c.latLon } } } }.take(20),
                        onSettings = { f -> app.scan.updateSettings(f) },
                        onDraw = {
                            // the full map, standing still, so the corners land where they're tapped
                            app.settings.update { it.copy(map = it.map.copy(follow = false)) }
                            mapMain = true; sheet = Sheet.NONE; app.scan.startDrawing()
                        },
                        onShape = { app.scan.useShape(it) }, onClear = { app.scan.clearArea() },
                        onStart = { if (app.scan.start()) { mapMain = true; sheet = Sheet.NONE } },
                        onLead = { app.scan.setGuiding(true); sheet = Sheet.NONE },
                        onExport = { id -> pendingScan = id ?: ""; com.dronesurvey.app.MainActivity.ownScreenOpen = true; scanSaver.launch(app.scan.exportName(id)) },
                        onEnd = { app.scan.end() }, onDeletePast = { app.scan.deletePast(it) }, onClose = { app.scan.clearMessage(); sheet = Sheet.NONE },
                        receipt = scanReceipt, onReceiptDone = { app.scan.clearMessage() })
                    Sheet.MISSION -> com.dronesurvey.app.fork.MissionPanel(panel, missionOpen, missionMessage,
                        home = t.home?.takeIf { t.homeSet && t.connected && it.valid }, connected = t.model.takeIf { t.connected },
                        running = missionRunning, session = scanSession, demo = settings.demo,
                        onPick = { app.missions.clearMessage(); com.dronesurvey.app.MainActivity.ownScreenOpen = true; missionPicker.launch(arrayOf("*/*")) },
                        onSample = { (t.home ?: t.position)?.let { app.missions.openSample(it) } ?: toast("The demo drone has no position yet.") },
                        onStart = { if (app.missions.start()) { mapMain = true; sheet = Sheet.NONE } },
                        onLead = { app.scan.setGuiding(true); sheet = Sheet.NONE },
                        onSticks = { app.sticks.refreshFailSafe(); sheet = Sheet.STICKS },
                        onCloseMission = { app.missions.close() },
                        onClose = { app.missions.clearMessage(); sheet = Sheet.NONE },
                        shift = missionShift, takeoff = missionTakeoff, firstSpot = missionFirstSpot,
                        onFlyToFirst = { app.missions.chooseFlyToFirst() }, onOverride = { app.missions.overrideTakeoff() },
                        onNew = { app.fieldMissions.clearMessage(); sheet = Sheet.BUILDER })
                    Sheet.BUILDER -> {
                        if (fieldTap == com.dronesurvey.app.fork.FieldTap.NONE) com.dronesurvey.app.fork.FieldBuilderPanel(panel, app.fieldMissions,
                            onSave = { com.dronesurvey.app.MainActivity.ownScreenOpen = true; missionSaver.launch(app.fieldMissions.saveName()) },
                            onReview = { if (app.fieldMissions.review()) sheet = Sheet.MISSION },
                            onClose = { app.fieldMissions.clearMessage(); sheet = Sheet.NONE })
                    }
                    Sheet.MODELS -> com.dronesurvey.app.fork.ModelsPanel(panel, models, modelsMessage,
                        onImport = { app.scan.models.clearMessage(); com.dronesurvey.app.MainActivity.ownScreenOpen = true; modelPicker.launch(arrayOf("*/*")) },
                        onOpen = { e -> if (t.flying || real.flying) toast("Land first: the 3D viewer covers the flying screen.") else { app.scan.models.clearMessage(); app.scan.openModel.value = e } },
                        onDelete = { app.scan.models.delete(it.id) }, onClose = { app.scan.models.clearMessage(); sheet = Sheet.TOOLS },
                        flying = t.flying || real.flying,
                        onBackToFlight = { app.scan.models.clearMessage(); sheet = Sheet.NONE })
                    Sheet.CAMERA -> CameraPanel(panel, cam, t.recording, settings.demo, settings.cameraGrid,
                        onSet = { k, v -> source.setCameraSetting(k, v) { e -> if (e != null) toast("${k.label}: $e") } },
                        onGrid = { g -> app.settings.update { it.copy(cameraGrid = g) } },
                        onPreview = { m -> (source as? com.dronesurvey.app.drone.DemoDrone)?.previewModel(m) },
                        onRefresh = { source.refreshCamera() }, onInfo = { toast(it) }, onClose = { sheet = Sheet.NONE })
                    Sheet.NONE, Sheet.OFFLINE -> {}
                }
            }
        }

        // feature fork (pack 03 S01): replay of a saved flight, over the whole screen, never while a flight is live
        replay?.let { tr ->
            val frame = tr.at(replayPos)
            if (frame != null) {
                val rt = com.dronesurvey.app.fork.replayTelemetry(frame, tr.log.points.firstOrNull()?.position)
                Column(Modifier.fillMaxSize().zIndex(6f).background(p.base).testTag("replay-screen")) {
                    com.dronesurvey.app.fork.ReplayHeader(tr.startMs, onExit = { replay = null }, modifier = Modifier.windowInsetsPadding(WindowInsets.displayCutout))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        MapPanel(Modifier.fillMaxSize(), settings.map.copy(follow = true, showFootprint = false), rt, null, emptyList(), kmlFiles,
                            onUserMovedMap = {}, interactive = true, trackParts = frame.flown)
                    }
                    Gap(6.dp)
                    com.dronesurvey.app.fork.ReplayScrubber(tr, frame.offsetMs, frame.inGap, onSeek = { replayPos = it })
                    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout).padding(start = 16.dp, end = 12.dp, bottom = EDGE, top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        com.dronesurvey.app.fork.ReplayPlayhead(rt.batteryPct, frame.photosSoFar, Modifier.width(150.dp))
                        CappedFont { TelemetryStrip(rt, Modifier.weight(1f).height(STRIP_H)) }
                    }
                }
            }
        }

        // feature fork: automated sticks' countdown, stick preview and STOP stay on top of everything while a move is on
        // (the Automated sticks panel shows the same countdown, sticks and STOP itself, so the overlay waits while it is open)
        if (sheet != Sheet.STICKS || confirm != null) com.dronesurvey.app.fork.SticksOverlay(sticksView, Modifier.align(Alignment.TopCenter).zIndex(7f).windowInsetsPadding(WindowInsets.displayCutout).padding(top = 92.dp),
            onStop = { app.sticks.stop() }, onOpen = { if (confirm == null) sheet = Sheet.STICKS })

        // Going offline covers the whole screen: its own map to pick the area, and the choices beside it
        if (sheet == Sheet.OFFLINE) Box(Modifier.fillMaxSize().zIndex(7f).windowInsetsPadding(WindowInsets.displayCutout)) {
            OfflinePanel(app.offline, settings.map.baseId, t.position ?: t.home ?: lastPos ?: app.phoneLocation(), onClose = { sheet = Sheet.NONE })
        }

        // a quick white flash when a photo is taken
        if (flash.value > 0f) Box(Modifier.fillMaxSize().zIndex(8f).background(Color.White.copy(alpha = flash.value)))
    }
}

/** Tap target over the preview, with the expand icon in its corner (pack 01). */
@Composable
private fun PreviewTap(tag: String, description: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().testTag(tag).semantics { contentDescription = description }.clickable(onClick = onClick), contentAlignment = Alignment.TopEnd) {
        Box(Modifier.padding(5.dp).size(30.dp).clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.85f)), contentAlignment = Alignment.Center) {
            Icon(DsIcons.Expand, null, Modifier.size(18.dp), tint = p.text)
        }
    }
}

@Composable
private fun VideoArea(
    t: Telemetry, status: String, live: Boolean, aspect: Float, onSize: (Int, Int) -> Unit,
    pose: com.dronesurvey.core.CameraPose?, fov: com.dronesurvey.core.Fov, pins: List<com.dronesurvey.core.ArPin>, arOn: Boolean, arRange: Double, demo: Boolean,
    switching: Boolean, small: Boolean, target: LatLon? = null, videoSeen: Boolean = true, grid: String = "NONE",
    /** Feature fork (pack 03 H): the framing grid. */
    forkGrid: Boolean = false,
) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            demo -> Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true)) {
                ArOverlay(Modifier.fillMaxSize(), pose, fov, emptyList(), arRange, drawSyntheticView = true)
                // the camera grid (main) and the fork's framing grid (pack 03 H) sit under the pins and warnings
                if (!small) GridOverlay(grid, Modifier.fillMaxSize())
                if (forkGrid) com.dronesurvey.app.fork.GridOverlay(Modifier.fillMaxSize())
                if (arOn) ArOverlay(Modifier.fillMaxSize(), pose, fov, pins, arRange, drawSyntheticView = false, target = target)
            }
            // while the remote is with DJI Fly there is no video here (pack 01 frame 12)
            switching -> Box(Modifier.fillMaxSize().background(p.base), contentAlignment = Alignment.Center) {
                Text("Waiting for video", color = p.text, fontSize = if (small) 13.sp else 16.sp, fontWeight = FontWeight.Bold)
            }
            live && DjiSupport.available -> Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true)) {
                com.dronesurvey.app.video.DjiVideoView(Modifier.fillMaxSize(), onSize)
                // linked, but no picture decoded yet: say so instead of a plain black screen
                if (!videoSeen) Box(Modifier.fillMaxSize().background(p.base), contentAlignment = Alignment.Center) {
                    Text("Waiting for video", color = p.secondary, fontSize = if (small) 13.sp else 16.sp, fontWeight = FontWeight.Bold)
                }
                if (!small && videoSeen) GridOverlay(grid, Modifier.fillMaxSize())
                if (forkGrid) com.dronesurvey.app.fork.GridOverlay(Modifier.fillMaxSize())
                if (arOn) ArOverlay(Modifier.fillMaxSize(), pose, fov, pins, arRange, drawSyntheticView = false, target = target)
            }
            small -> Box(Modifier.fillMaxSize().background(p.base), contentAlignment = Alignment.Center) {
                Text(if (t.connected) "Waiting for video" else "No video", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            else -> Placeholder(status.ifEmpty { "Plug the remote into the phone and turn on the drone." } +
                "\n\nNo drone? Menu › Demo mode shows a pretend flight with the map, camera footprint and AR pins.")
        }
    }
}

/** Top bar (pack 01): drone name and state, status pills, DJI Fly switch and Menu. Unknown values show a dash, never a guess. */
@Composable
private fun StatusBar(t: Telemetry, status: String, demo: Boolean, handoff: HandoffInfo?, onDjiFly: () -> Unit, logging: Boolean = false, onMenu: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().height(STATUS_H).background(p.base.copy(alpha = 0.96f)).padding(start = RAIL_START), verticalAlignment = Alignment.CenterVertically) {
        val (name, sub, nameColor) = when {
            demo -> Triple("DEMO", t.flightMode ?: "Simulation", p.demo)
            t.connected -> Triple(t.modelName ?: t.model.label,
                if (t.simulatorActive) "DJI simulator" else if (!t.stateFresh) "Waiting for state" else t.flightMode ?: if (t.flying) "In flight" else "On the ground", p.text)
            handoff != null -> Triple("Switching", "Remote", p.caution)
            else -> Triple("Not connected", status.ifEmpty { "No drone" }, p.caution)
        }
        Column(Modifier.widthIn(max = 128.dp).padding(end = 10.dp)) {
            Text(name, color = nameColor, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sub, color = if (demo) p.demo else p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false))
                // feature fork (pack 03 B): the flight log is being written, apart from the camera's REC
                if (logging) Text("  ● LOG", color = p.rec, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.testTag("log-chip"))
            }
        }
        // on a narrow phone the pills scroll sideways instead of pushing DJI Fly and Menu off the screen
        Row(Modifier.weight(1f).clipToBounds().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val on = t.connected
            val bat = if (on) t.batteryPct else null
            StatusPill(DsIcons.Battery, bat?.let { "$it%" } ?: "—", when {
                bat == null -> p.secondary; bat <= FlightSafety.CRITICAL_BATTERY -> p.rec; bat <= FlightSafety.LOW_BATTERY -> p.caution; else -> p.goingHome
            })
            val link = if (on) listOfNotNull(t.uplinkPct, t.downlinkPct).minOrNull() else null
            StatusPill(DsIcons.Signal, link?.let { "$it%" } ?: "—", when { link == null -> p.secondary; link < FlightSafety.WEAK_LINK_PCT -> p.caution; else -> p.goingHome })
            val gps = if (on) t.gpsLevel else null
            StatusPill(DsIcons.Gps, if (gps == null) "GPS —" else "GPS $gps/5 · ${t.satellites ?: 0}", when { gps == null -> p.secondary; gps < 3 -> p.caution; else -> p.accent })
            if (on && t.flying) StatusPill(DsIcons.Time, Units.clock(t.flightTimeSec), p.secondary)
        }
        // one tap to DJI Fly; this app lets go of the remote as it leaves the screen and takes it back on return
        Row(Modifier.width(108.dp).fillMaxHeight().clickable(onClick = onDjiFly), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(DsIcons.Switch, null, Modifier.padding(end = 8.dp).size(20.dp), tint = p.text)
            Text("DJI Fly", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.width(1.dp).height(28.dp).background(p.border))
        Row(Modifier.width(96.dp).fillMaxHeight().clickable(onClick = onMenu), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(DsIcons.Menu, null, Modifier.padding(end = 8.dp).size(20.dp), tint = p.text)
            Text("Menu", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** DJI Fly's Android package name. */
const val DJI_FLY_PACKAGE = "dji.go.v5"
/** Key of the warning shown while DJI Fly still holds the remote. */
const val REMOTE_BUSY = "remotebusy"

/** The top warning (pack 01 frame 11): icon, level, the text, and "+N more" / "Less". */
@Composable
private fun Banner(w: Warning, count: Int, expanded: Boolean, action: Pair<String, () -> Unit>?, onToggle: () -> Unit) {
    val p = LocalPalette.current
    val bg = severityColor(p, w.severity)
    val fg = if (w.severity == Severity.CAUTION) p.onLight else p.text
    Row(Modifier.fillMaxWidth().height(BANNER_H).background(bg).clickable(enabled = count > 1, onClick = onToggle).padding(start = RAIL_START, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(if (w.severity == Severity.INFO) DsIcons.Info else DsIcons.Warn, null, Modifier.size(20.dp), tint = fg)
        Text(w.severity.name, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(64.dp))
        Text(w.text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (action != null) WarningAction(action, fg)
        if (count > 1) Text(if (expanded) "Less" else "+${count - 1} more", color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** A warning's one button, such as Close DJI Fly: an outlined label, at least 48 dp tall to tap with a glove. */
@Composable
private fun WarningAction(action: Pair<String, () -> Unit>, fg: Color) {
    Box(Modifier.heightIn(min = 48.dp).clickable(onClick = action.second), contentAlignment = Alignment.Center) {
        Text(action.first, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.border(1.5.dp, fg, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 6.dp))
    }
}

/** Every current warning, over the middle, when the banner's "+N more" is tapped. */
@Composable
private fun WarningList(all: List<Warning>, modifier: Modifier, actionFor: (Warning) -> Pair<String, () -> Unit>?, onClose: () -> Unit) {
    val p = LocalPalette.current
    CenterPanel("Warnings (${all.size})", onClose, modifier) {
        for (w in all) {
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 4.dp, end = 10.dp).size(10.dp).clip(CircleShape).background(severityColor(p, w.severity)).border(1.dp, p.text, CircleShape))
                Column {
                    Caption(w.severity.name)
                    Text(w.text, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    actionFor(w)?.let { Box(Modifier.padding(top = 6.dp)) { WarningAction(it, p.text) } }
                }
            }
        }
    }
}

/** The numbers strip (pack 01: 570 x 54 on the reference screen). */
@Composable
private fun TelemetryStrip(t: Telemetry, modifier: Modifier, groundEst: String? = null) {
    val p = LocalPalette.current
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.94f)).border(1.5.dp, p.border, RoundedCornerShape(8.dp)),
        verticalAlignment = Alignment.CenterVertically) {
        val on = t.connected
        // six columns (with the fork's Ground est.) use the pack 03 strip value size, 15 sp
        val vs = if (groundEst != null) 15 else 17
        Cell("Height", t.heightM?.let { Units.ft(it) } ?: "—", vs)
        StripDivider()
        // feature fork (pack 03 D): estimated clearance over bare ground under the drone; never a made-up zero
        if (groundEst != null) {
            Column(Modifier.weight(1f).padding(horizontal = 12.dp).testTag("agl-chip")) {
                Caption("Ground est.")
                Text(groundEst, color = p.accent, fontSize = vs.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            StripDivider()
        }
        HomeCell(t, vs)
        StripDivider()
        val fresh = on && t.stateFresh
        Cell("Speed", if (fresh) Units.mph(t.horizontalSpeedMs) else "—", vs)
        StripDivider()
        // round tiny values to zero so it never shows "-0.0"
        Cell("Climb", if (fresh) "%.1f ft/s".format((t.verticalSpeedMs * 3.28084).let { if (kotlin.math.abs(it) < 0.05) 0.0 else it }) else "—", vs)
        StripDivider()
        Cell("Heading", t.aircraftYawDeg?.let { "%03.0f°".format(Geo.norm360(it)) } ?: "—", vs)
    }
}

@Composable private fun androidx.compose.foundation.layout.RowScope.Cell(label: String, value: String, valueSp: Int = 17) {
    val p = LocalPalette.current
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
        Caption(label)
        Text(value, color = p.text, fontSize = valueSp.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable private fun StripDivider() = Box(Modifier.width(1.dp).height(34.dp).background(LocalPalette.current.border.copy(alpha = 0.7f)))

/** Distance home, with an arrow pointing the way home relative to the drone's nose (up = straight ahead). */
@Composable private fun androidx.compose.foundation.layout.RowScope.HomeCell(t: Telemetry, valueSp: Int = 17) {
    val p = LocalPalette.current
    val d = t.distanceFromHomeM
    val pos = t.position; val h = t.home; val yaw = t.aircraftYawDeg
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
        Caption("To home")
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (d != null && d > 3.0 && pos != null && h != null && yaw != null) {
                Icon(DsIcons.Drone, "Direction home", Modifier.padding(end = 4.dp).size(18.dp).rotate(Geo.norm180(Geo.bearingDeg(pos, h) - yaw).toFloat()), tint = p.accent)
            }
            Text(d?.let { Units.distance(it) } ?: "—", color = p.text, fontSize = valueSp.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** The 60 dp shutter (pack 01): white ring; red dot for video, red square while recording, white dot for photo. */
@Composable
private fun Shutter(photo: Boolean, recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val label = when { photo -> "Take photo"; recording -> "Stop recording"; else -> "Start recording" }
    Box(Modifier.size(60.dp).clip(CircleShape).background(p.base.copy(alpha = 0.6f)).border(3.dp, if (enabled) p.text else p.disabledText, CircleShape)
        .clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        val c = if (!enabled) p.disabledText else if (photo) p.text else p.rec
        if (recording) Box(Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).background(c))
        else Box(Modifier.size(46.dp).clip(CircleShape).background(c))
    }
}

/** Caps the phone's font scale at [max] for fixed-height bars, so large font settings can't cut their numbers off. */
@Composable
private fun CappedFont(max: Float = 1.15f, content: @Composable () -> Unit) {
    val d = androidx.compose.ui.platform.LocalDensity.current
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, minOf(d.fontScale, max)), content = content)
}
