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
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.dronesurvey.app.AppState
import com.dronesurvey.app.DjiSupport
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.app.drone.HandoffInfo
import com.dronesurvey.core.ActionCheck
import com.dronesurvey.core.CameraFov
import com.dronesurvey.core.CameraBook
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.ZoomFlow
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.zoomed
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

private enum class Sheet { NONE, MENU, LAYERS, KML, SAFETY, ABOUT, ZONES, OFFLINE, CAMERA, SURVEY, SURVEY_LOGGING, ZONE_DETAIL, AR_LAYERS, AIRPORTS, AIRPORT, MISSION, BUILDER, STICKS, LEG }

// Layout from Astra pack 01 tokens.json (dp, on a 780 x 360 dp landscape screen); other screens stretch the gaps.
private val STATUS_H = 48.dp
private val BANNER_H = 36.dp
private val RAIL_START = 22.dp
private val RIGHT_RAIL_END = 10.dp
private val PREVIEW_W = 158.dp
private val PREVIEW_H = 90.dp
private val EDGE = 8.dp
private val STRIP_H = 54.dp
// the right rail: gimbal column, gap, camera column, and its margin
private val RIGHT_RAIL_W = RIGHT_RAIL_END + 48.dp + 6.dp + 60.dp

/**
 * The one flying screen (pack 01): status bar on top, warning banner under it, flight buttons on the left rail, gimbal and
 * camera on the right rail, numbers along the bottom, a small preview of the other view bottom left, and every menu or
 * confirm as a panel in the middle, so the rails and numbers stay in sight.
 */
@Composable
fun FlyScreen(app: AppState) {
    val settings by app.settings.settings.collectAsState()
    // Lines 1.2 times the font size (Material's default body style keeps a fixed 24 sp line, far too tall for 10-13 sp labels,
    // which cut letters off in fixed-height bars at large phone font sizes; U03). Sizes still follow the phone's font scale.
    CompositionLocalProvider(LocalPalette provides if (settings.brightSun) Palette.BrightSun else Palette.Day,
        LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = 1.2.em)) { FlyScreenBody(app) }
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
    // ---- missions (from the feature fork): the route being flown, a planner mission under review, the field builder, automated sticks ----
    val scanSession by app.scan.session.collectAsState()
    val scanGuiding by app.scan.guiding.collectAsState()
    val sticksView by app.sticks.view.collectAsState()
    val missionOpen by app.missions.open.collectAsState()
    val missionMessage by app.missions.message.collectAsState()
    val missionSessionId by app.missions.sessionId.collectAsState()
    val missionRunning = missionOpen != null && missionSessionId != null && scanSession?.id == missionSessionId
    val missionShift by app.missions.shift.collectAsState()
    val missionTakeoff by app.missions.takeoff.collectAsState()
    val missionFirstSpot by app.missions.firstSpot.collectAsState()
    val fieldTap by app.fieldMissions.tap.collectAsState()
    val fieldDraft by app.fieldMissions.draft.collectAsState()
    val fieldResult by app.fieldMissions.result.collectAsState()
    // pack 07 mission screens (ui/mission): screen-only state, the last file for Recent, the builder's selected point
    val mui = remember { com.dronesurvey.app.ui.mission.MissionUiState() }
    val missionRecent by app.missions.recent.collectAsState()
    val fieldSelected by app.fieldMissions.selected.collectAsState()
    val kmlMessage by app.kml.message.collectAsState()
    val handoff by source.handoff.collectAsState()
    val remoteBusy by source.remoteBusy.collectAsState()
    val remoteNeedsPermission by source.remoteNeedsPermission.collectAsState()
    val real by DjiDrone.telemetry.collectAsState()
    val upd by app.updater.state.collectAsState()
    val cam by source.camera.collectAsState()
    val histogram by source.histogram.collectAsState()
    val phoneFix by app.phoneGps.fix.collectAsState()
    val zv by app.flyZones.collectAsState()
    val surveyRecords by app.survey.records.collectAsState()
    val surveyClips by app.survey.clips.clips.collectAsState()
    val liveClip by app.survey.clips.current.collectAsState()
    val storageProblem by app.survey.storageProblem.collectAsState()
    // the storage panel (pack 06 frame 25) shows until dismissed; the banner line stays while the problem lasts
    var storageDismissed by remember { mutableStateOf<Long?>(null) }
    var storageRetrying by remember { mutableStateOf(false) }
    var stripH by remember { mutableStateOf(0.dp) }
    val ackedZones by app.acknowledgedZoneNotices.collectAsState()
    // the zone whose unlock statement is open, and how that unlock went
    var unlockZone by remember { mutableStateOf<FlyZone?>(null) }
    var unlockBusy by remember { mutableStateOf(false) }
    var unlockError by remember { mutableStateOf<String?>(null) }

    var mapMain by remember { mutableStateOf(false) }
    // a fly zone tapped on the map (its ID and the tapped part), and a one-off move of the map for "View on map"
    var zoneSel by remember { mutableStateOf<Pair<Int, Int?>?>(null) }
    // the airport whose details are open (its id)
    var airportSel by remember { mutableStateOf<String?>(null) }
    var mapFocus by remember { mutableStateOf<Pair<Long, LatLon>?>(null) }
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

    // a message can come from any thread (a drone callback, or a coroutine resumed off the main thread); Toast needs the main one
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val toast: (String?) -> Unit = { e ->
        if (e != null) {
            val show = { Toast.makeText(ctx, e, Toast.LENGTH_LONG).show() }
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) show() else mainHandler.post(show)
        }
    }
    // a capture that went through is logged (survey log), with a short line of where the camera pointed
    val logCapture: (com.dronesurvey.core.CaptureKind) -> Unit = { kind ->
        // null when survey saving is off
        app.recordCapture(kind)?.let { r -> Toast.makeText(ctx, com.dronesurvey.core.SurveyRecords.shortLine(r), Toast.LENGTH_SHORT).show() }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.kml.import(uri) }
    val missionPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.missions.openFile(uri) }
    // the field builder's save screen; once saved, the mission opens in the review
    val missionSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) { app.fieldMissions.save(uri); sheet = Sheet.MISSION }
    }
    val spotSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.google-earth.kml+xml")) { uri -> if (uri != null) app.kml.exportSpots(uri) }

    val model = if (t.model == DroneModel.OTHER) DroneModel.MINI_2 else t.model
    // digital zoom crops the picture, so the camera view on the map and the AR pins use the zoomed field of view (applied once,
    // to the unzoomed lens). While the zoom is uncertain (a request in flight, or just after a mode change) the footprint, the
    // view wedge and the AR pins are hidden rather than drawn at a guessed size (pack 06 frames 05 and 37).
    val zoomNow = ZoomFlow.factor(cam)
    val fov = CameraFov.of(model, t.cameraMode).zoomed(zoomNow ?: 1.0)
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
    // AR is drawn only from fresh drone state (pack 06 frame 14): a stale pose would put pins and zone lines in the wrong place
    val arPose = pose?.takeIf { t.stateFresh }
    // airports round the drone, or the phone before a drone is linked (bundled list, works offline)
    val airportsNear by app.airports.nearby.collectAsState()
    val airportData by app.airports.dataset.collectAsState()
    val airportOrigin = t.position ?: phoneFix?.position
    val airportKey = airportOrigin?.let { "%.3f,%.3f".format(java.util.Locale.ROOT, it.lat, it.lon) }
    LaunchedEffect(airportKey, settings.arAirports) { if (settings.arAirports) app.airports.update(airportOrigin) }
    val airportPins = if (settings.arAirports && arPose != null && zoomNow != null) com.dronesurvey.core.Airports.arPins(airportsNear, homeGround, t.heightM) else emptyList()
    // DJI fly-zone boundaries on the video: read-only drawing; needs a reported gimbal tilt and a settled zoom
    val zoneLines = if (settings.arZones && arPose != null && t.gimbalPitchDeg != null && zoomNow != null)
        com.dronesurvey.core.ZoneAr.project(arPose, fov, zv.zones) else emptyList()
    // no footprint while the gimbal's tilt is unknown: guessing level would draw the biggest possible area
    val footprint = groundPose?.takeIf { t.gimbalPitchDeg != null && zoomNow != null }?.let { FootprintCalc.compute(it, fov) }
    // a running mission: its next spot as an AR pin, and its route, takeoff and shapes on the map (or the field builder's points)
    val scanTarget = scanSession?.targetSpot?.takeIf { scanGuiding }
    // pack 07 frame 31: a mission's next spot carries its number, the distance across and the signed height to it
    val scanPin = scanTarget?.let { com.dronesurvey.core.ArPin("scan-target", if (missionRunning) com.dronesurvey.app.ui.mission.nextSpotTag(it, t) else "${it.index + 1} · ${it.pass.short}",
        it.position, it.heightM, true, com.dronesurvey.app.fork.ScanColors.TARGET) }
    val scanAimFrom = if (scanGuiding) t.position?.takeIf { it.valid } else null
    val builderOnMap = sheet == Sheet.BUILDER
    val scanMap = remember(scanSession, scanAimFrom, missionOpen, missionRunning, builderOnMap, fieldDraft, fieldResult, fieldSelected, fieldTap, mui.pendingMove) {
        val ses = scanSession
        val mis = missionOpen?.mission
        // pack 07 frame 30: numbered spots, the first leg dashed, the safe start written over the takeoff
        fun withMission(d: com.dronesurvey.app.fork.ScanMapData) = if (mis == null) d else d.copy(takeoff = mis.takeoff.position, route = mis.route.map { it.position }, shapes = mis.shapes(),
            numbered = true, safeStartLabel = mis.settings.safeStartM?.let { "SAFE START · Climb " + Units.ft(it) })
        when {
            builderOnMap -> com.dronesurvey.app.fork.fieldMapData(fieldDraft, fieldResult).let { fd ->
                // the selected point ringed; while moving, the old place hollow and the point drawn at the proposed place
                val sel = fieldSelected?.let { "${it + 1}" }
                val pend = mui.pendingMove
                val old = fd.labels.firstOrNull { it.second == sel }?.first
                if (fieldTap == com.dronesurvey.app.fork.FieldTap.MOVE && pend != null && sel != null)
                    fd.copy(labels = fd.labels.map { if (it.second == sel) pend to sel else it }, ghost = old, selectedLabel = sel)
                else fd.copy(selectedLabel = if (fieldTap == com.dronesurvey.app.fork.FieldTap.POINTS || fieldTap == com.dronesurvey.app.fork.FieldTap.MOVE) sel else null,
                    ghost = if (fieldTap == com.dronesurvey.app.fork.FieldTap.MOVE) old else null)
            }
            ses != null -> com.dronesurvey.app.fork.ScanMapData.of(ses, scanAimFrom).let { if (missionRunning) withMission(it) else it }
            mis != null -> com.dronesurvey.core.MissionRoute.plan(mis).let { pl -> withMission(com.dronesurvey.app.fork.ScanMapData(pl.area, true, pl.spots)) }
            else -> null
        }
    }
    // the survey log works out each capture's ground point with these same ground values
    SideEffect { app.survey.ground = com.dronesurvey.core.SurveyGround(settings.map.takeoffAboveGroundM, homeGround, groundBelow) }
    // a wedge always shows which way the camera faces, even on the ground or looking at the horizon where no footprint exists
    // the direction cone reaches as far as the camera usefully sees from this height (25-150 m), not a fixed 150 m
    val coneLengthM = groundPose?.let { FootprintCalc.usefulRangeM(it.heightM).coerceIn(25.0, 150.0) } ?: 150.0
    val viewCone = t.position?.takeIf { it.valid && zoomNow != null }?.let { pos ->
        (t.gimbalYawDeg ?: t.aircraftYawDeg)?.let { yaw -> com.dronesurvey.core.ViewCone.wedge(pos, yaw, fov.hDeg, coneLengthM) } } ?: emptyList()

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
        // Android gave the remote to DJI Fly at plug-in: one Allow tap lets this app use it, no replugging
        if (remoteNeedsPermission && !t.connected) Warning(REMOTE_ALLOW, Severity.CAUTION, "The remote is plugged in but Android gave it to another app. Tap Use remote here, then Allow.")
        else if (remoteBusy && !t.connected) Warning(REMOTE_BUSY, Severity.CAUTION, "DJI Fly still has the remote. Tap Close DJI Fly, then Force stop; this app connects by itself. The drone keeps flying on the sticks.")
        else handoff?.let { Warning("handoff", if (it.slow) Severity.CAUTION else Severity.INFO, it.message) },
        if (restored) Warning("restored", Severity.INFO, if (videoSeen && DjiSupport.available) "Remote connected • Live video restored." else "Remote connected.") else null,
        // demo shows a pretend drone; say so if a real one is linked at the same time
        if (settings.demo && real.connected) Warning("realdrone", Severity.CAUTION, "A real drone is connected. Demo mode sends nothing to it; turn demo off to fly it.") else null,
        surveyStorageWarning(storageProblem),
    ) + staleWarnings + liveWarnings
    // most serious first; the order within a level stays as FlightSafety gives it
    val sorted = warnings.sortedBy { when (it.severity) { Severity.DANGER -> 0; Severity.CAUTION -> 1; Severity.INFO -> 2 } }

    fun openDjiFly() {
        val i = ctx.packageManager.getLaunchIntentForPackage(DJI_FLY_PACKAGE)
        if (i == null) toast("DJI Fly isn't installed on this phone.")
        else runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { toast("Couldn't open DJI Fly: ${it.message}") }
    }

    // DJI Fly's app info page, where Force stop is. Android only lets the pilot stop another app, so this is one tap away
    fun closeDjiFly() {
        runCatching {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$DJI_FLY_PACKAGE"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { toast("Couldn't open DJI Fly's app info: ${it.message}") }
    }
    val offlineStatus = rememberOfflineStatus(app.offline)
    // the list closes by itself once there is nothing left in it, so a later warning doesn't open it unasked
    LaunchedEffect(sorted.isEmpty()) { if (sorted.isEmpty()) showAllWarnings = false }
    val warningAction: (Warning) -> Pair<String, () -> Unit>? = { w ->
        when (w.key) { REMOTE_BUSY -> "Close DJI Fly" to ::closeDjiFly; REMOTE_ALLOW -> "Use remote here" to { source.requestRemote() }; SURVEY_STORAGE_WARNING -> "Details" to { storageDismissed = null; showAllWarnings = false }; else -> null }
    }

    // the gimbal's own range: down to -90, up to its limit above level (+24 Air 2, +20 Mini 2) or level when it can't
    fun pitchTo(deg: Double) {
        val up = t.gimbalUpLimitDeg
        if (deg > up + 0.01 && (t.gimbalPitchDeg ?: lastPitch) >= up - 0.5) {
            toast(if (up <= 0.0) "This gimbal can't tilt above level." else "The gimbal tilts up to +${up.toInt()}° at most.")
            return
        }
        val d = com.dronesurvey.core.GimbalLimits.clamp(deg, up); lastPitch = d; app.scan.assumedPitchDeg = d; source.setGimbalPitch(d, toast)
    }
    val pitchNow = t.gimbalPitchDeg ?: lastPitch

    // a stray back press mustn't close the app mid-flight; with a panel open, back closes the panel
    BackHandler(enabled = t.flying || sheet != Sheet.NONE || confirm != null || unlockZone != null || fieldTap != com.dronesurvey.app.fork.FieldTap.NONE) {
        when {
            // the field builder tapping points on the map: back stops tapping and shows its panel again
            fieldTap != com.dronesurvey.app.fork.FieldTap.NONE && confirm == null -> app.fieldMissions.stopTapping()
            unlockZone != null && confirm == null -> { unlockZone = null; unlockError = null }
            confirm != null -> confirm = null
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
                    target = target?.second ?: scanTarget?.position, onPinTapped = { name, pos -> target = name to pos },
                    zones = zv.zones, onZoneTapped = { id, part -> if (confirm == null) { zoneSel = id to part; sheet = Sheet.ZONE_DETAIL } },
                    selectedZone = zoneSel, focus = mapFocus,
                    phone = phoneFix?.position, phoneAccuracyM = phoneFix?.accuracyM,
                    onLongPress = { ll -> app.kml.addSpot(ll, "dropped on the map" + if (settings.demo) " (demo)" else ""); toast("Pin added to My spots.") },
                    airports = if (settings.arAirports) airportsNear else emptyList(),
                    onAirportTapped = { id -> if (confirm == null) { airportSel = id; sheet = Sheet.AIRPORT } },
                    scan = scanMap,
                    onMapTap = if (builderOnMap && fieldTap != com.dronesurvey.app.fork.FieldTap.NONE) ({ ll: LatLon ->
                        when {
                            // moving a point: the tap only proposes the new place; Set location commits it (pack 07 frame 24)
                            fieldTap == com.dronesurvey.app.fork.FieldTap.MOVE -> { mui.pendingMove = ll }
                            // with a point selected, a tap on the empty map lets go of it first
                            fieldTap == com.dronesurvey.app.fork.FieldTap.POINTS && fieldSelected != null -> app.fieldMissions.select(null)
                            else -> { mui.lastDeleted = null; app.fieldMissions.onMapTap(ll) }
                        }
                        Unit
                    }) else null,
                    onPointTapped = if (builderOnMap && fieldTap == com.dronesurvey.app.fork.FieldTap.POINTS) ({ n: String ->
                        n.toIntOrNull()?.let { app.fieldMissions.select(it - 1) }; Unit
                    }) else null)
                if (!mapMain) PreviewTap("pip-map", "Show the map full screen") { mapMain = true }
            }
            Box((if (mapMain) preview.align(Alignment.BottomStart) else Modifier.fillMaxSize()).zIndex(if (mapMain) 2f else 0f).background(p.base), contentAlignment = Alignment.Center) {
                VideoArea(t, status, source.hasLiveVideo, videoAspect, { w, h -> videoAspect = w.toFloat() / h; videoSeen = true }, arPose, fov, if (zoomNow != null) pins + listOfNotNull(scanPin) else emptyList(),
                    settings.arPins, settings.arMaxRangeM, settings.demo, switching, small = mapMain, target = target?.second, videoSeen = videoSeen,
                    grid = settings.cameraGrid, airportPins = airportPins, zoneLines = zoneLines,
                    view = com.dronesurvey.core.VideoView.of(settings.videoView),
                    hudTop = STATUS_H + (if (sorted.isNotEmpty()) BANNER_H else 0.dp) + 6.dp,
                    tiltDeg = t.gimbalPitchDeg, tiltReported = t.gimbalPitchReported, aglM = groundPose?.heightM,
                    onPinTap = { pin -> if (confirm == null && com.dronesurvey.core.Airports.isAirportPin(pin)) { airportSel = pin.id; sheet = Sheet.AIRPORT } },
                    onZoneTap = { id, part -> if (confirm == null) { zoneSel = id to part; sheet = Sheet.ZONE_DETAIL } },
                    viewCrop = cam.zoom.crop)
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
            val sp = storageProblem
            val storagePanel = sp != null && storageDismissed != sp.sinceMs && confirm == null && sheet == Sheet.NONE && !showAllWarnings
            // the survey strip gives way to every centre panel (zone notice, unlock, warnings, confirm, storage)
            val stripAllowed = confirm == null && unlockZone == null && !showAllWarnings && !storagePanel && FlyZones.nextToAcknowledge(zv, ackedZones) == null

            Column(Modifier.fillMaxWidth()) {
                // the top bar follows the phone's font size; its labels are measured and the secondary one gives way first
                StatusBar(t, status, settings.demo, handoff, onDjiFly = ::openDjiFly) {
                    // a confirm panel stays on top; Menu waits until it is closed
                    if (confirm == null) sheet = if (sheet == Sheet.MENU) Sheet.NONE else Sheet.MENU
                }
                // a one-line summary; tapping it lists every warning on its own row, with its action as a 48 dp button
                if (banner != null) Banner(banner, sorted.drop(1), showAllWarnings, warningAction(banner)?.first) { showAllWarnings = !showAllWarnings }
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
                // pack 07 frame 41: while a leg may move, a Stop leg in the left column too (the same immediate cancel as its bar)
                if (sticksView.stopShown && sticksView.motion is com.dronesurvey.core.Motion.Leg)
                    com.dronesurvey.app.ui.mission.StopLegButton(Modifier.width(156.dp)) { app.sticks.stop() }
            }

            // ---- gimbal and camera (right rail) ----
            Row(Modifier.align(Alignment.TopEnd).padding(end = RIGHT_RAIL_END, top = railTop), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val on = t.connected
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SquareButton(DsIcons.Up, null, enabled = on, description = "Tilt camera up") { pitchTo(pitchNow + 10) }
                    SquareButton(DsIcons.Level, "Level", enabled = on, description = "Level the camera") { pitchTo(0.0) }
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
                            photo -> source.shootPhoto { e ->
                                if (e != null) toast(e) else { logCapture(com.dronesurvey.core.CaptureKind.PHOTO); app.scan.photoTaken(app.telemetry.value, lastPitch); scope.launch { flash.snapTo(0.8f); flash.animateTo(0f, tween(350)) } }
                            }
                            else -> { val start = !t.recording; source.setRecording(start) { e ->
                                if (e != null) toast(e) else logCapture(if (start) com.dronesurvey.core.CaptureKind.VIDEO_START else com.dronesurvey.core.CaptureKind.VIDEO_STOP)
                            } }
                        }
                    }
                    // the camera tile (pack 06): the zoom over a short format ("2x" over "4K 30"), 60 x 48 dp for a glove; the mode is
                    // on the Photo/Video button above it and in the tile's description. A tap opens the camera settings, as in DJI Fly.
                    // The recording time is in the status bar, not squeezed in here
                    CameraTile(cam, photo, t.shootingTimed, CameraBook.summary(cam, t.cameraMode), open = sheet == Sheet.CAMERA) {
                        if (confirm == null) sheet = if (sheet == Sheet.CAMERA) Sheet.NONE else Sheet.CAMERA
                    }
                    // one line, so the taller camera button still clears the numbers along the bottom with a warning banner up
                    Row(Modifier.width(60.dp).height(24.dp).clip(RoundedCornerShape(6.dp)).background(p.surface.copy(alpha = 0.92f)),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Text("Tilt ", color = p.secondary, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Text(t.gimbalPitchDeg?.let { "%.0f°".format(it) } ?: "—", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // ---- numbers along the bottom ----
            // it ends before the right rail (pack 06 frames 15, 27), so the rail's lowest buttons never sit on it
            Box(Modifier.align(Alignment.BottomEnd)) {
                TelemetryStrip(t, Modifier.padding(start = RAIL_START + PREVIEW_W + 19.dp, end = RIGHT_RAIL_W + 8.dp, bottom = EDGE).fillMaxWidth().heightIn(min = STRIP_H))
            }

            // one tap for lidar on the big map: turns the all-sides hillshade on, or every lidar layer off
            if (mapMain && confirm == null && sheet == Sheet.NONE) {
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

            // after dragging the big map, one tap puts the drone back in the middle
            if (mapMain && !settings.map.follow && t.position != null && confirm == null && sheet == Sheet.NONE) {
                DsButton("Re-center", DsIcons.Center, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = STRIP_H + EDGE + 8.dp), width = 172.dp) {
                    app.settings.update { it.copy(map = it.map.copy(follow = true)) }
                    zoneSel = null
                }
            }

            // ---- survey strip (pack 06 frames 16, 17, 19): read-only, between the rails, hidden while any panel is open ----
            val stripShown = settings.surveyStrip && stripAllowed && sheet == Sheet.NONE
            val stripOffset = if (stripShown) stripH + 6.dp else 0.dp
            if (stripShown) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                Box(Modifier.fillMaxWidth().padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp, top = railTop), contentAlignment = Alignment.TopCenter) {
                    SurveyStrip(t, app::telemetryAgeMs, app.survey.ground, liveClip, settings.surveySave, Modifier.widthIn(max = 460.dp).fillMaxWidth()
                        .onSizeChanged { with(density) { stripH = it.height.toDp() } })
                }
            }

            // the picked pin: direction from the drone's nose, name and distance; tap to clear (shown when no panel is open)
            val tg = target
            if (tg != null && confirm == null && sheet == Sheet.NONE) {
                // distance from the drone, or from the phone when no drone is linked
                val fromPhone = t.position == null && phoneFix != null
                val pos = t.position ?: phoneFix?.position
                Row(Modifier.align(Alignment.TopCenter).padding(top = railTop + stripOffset).height(36.dp).clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.92f))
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
                Box(Modifier.align(Alignment.TopCenter).padding(top = railTop + stripOffset + (if (tg != null) 44.dp else 40.dp) + (if (settings.videoView == "SURVEY") 34.dp else 0.dp)).clip(RoundedCornerShape(6.dp)).background(p.demo).padding(horizontal = 32.dp, vertical = 8.dp)) {
                    Text("DEMO / SIMULATED FLIGHT", color = p.onLight, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            // ---- missions (pack 07, ui/mission): the builder's point editing over the map; in the route slot above the flight
            // readings, a running leg's bar, the fly-by-hand approach to spot 1, or the route bar; a plain scan keeps its guide card ----
            val tapping = builderOnMap && fieldTap != com.dronesurvey.app.fork.FieldTap.NONE
            val routeSlot = Modifier.align(Alignment.BottomCenter).padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp, bottom = STRIP_H + EDGE + 6.dp)
            if (tapping && confirm == null) {
                com.dronesurvey.app.ui.mission.FieldTapHint(Modifier.align(Alignment.TopCenter).padding(start = RAIL_START + 166.dp, end = RIGHT_RAIL_END + 122.dp, top = railTop)
                    .widthIn(max = 456.dp), app.fieldMissions, mui)
                com.dronesurvey.app.ui.mission.FieldPointBar(routeSlot.widthIn(max = 456.dp).fillMaxWidth(), app.fieldMissions, mui, onDone = {})
            }
            LaunchedEffect(tapping) {
                // the points are tapped on the full map, standing still, so they land where they're tapped
                if (tapping) { mapMain = true; app.settings.update { it.copy(map = it.map.copy(follow = false)) } }
                else mui.pendingMove = null
            }
            val ss = scanSession
            val legBar = com.dronesurvey.app.ui.mission.legBarShown(sticksView)
            // option A of the takeoff check: across and up or down to spot 1, and the 2-second settle (frames 34-36)
            LaunchedEffect(missionTakeoff.choice) { if (missionTakeoff.choice != com.dronesurvey.core.TakeoffChoice.FLY_TO_FIRST) mui.settledSeen = false }
            val approachShown = missionOpen != null && missionTakeoff.choice == com.dronesurvey.core.TakeoffChoice.FLY_TO_FIRST &&
                (!missionTakeoff.confirmed || !mui.settledSeen) && confirm == null && sheet == Sheet.NONE && !tapping && !legBar
            val guideShown = ss != null && scanGuiding && confirm == null && sheet == Sheet.NONE && !approachShown
            when {
                legBar && confirm == null && sheet == Sheet.NONE -> com.dronesurvey.app.ui.mission.LegRunningBar(routeSlot.widthIn(max = 456.dp).fillMaxWidth(), sticksView, ss,
                    missionOpen?.mission) { app.sticks.stop() }
                approachShown -> com.dronesurvey.app.ui.mission.ApproachCard(routeSlot.widthIn(max = 456.dp).fillMaxWidth(), missionFirstSpot, missionTakeoff,
                    onViewRoute = { mui.settledSeen = true; if (missionRunning) app.scan.setGuiding(true) else { app.missions.clearMessage(); sheet = Sheet.MISSION } })
                guideShown && ss != null && missionRunning -> com.dronesurvey.app.ui.mission.RouteBar(routeSlot.widthIn(max = 456.dp).fillMaxWidth(), ss, missionOpen?.mission,
                    onPrev = { app.scan.back() }, onNext = { app.scan.skip() }, onReview = { mui.legResult = null; sheet = Sheet.LEG },
                    onClose = { app.scan.setGuiding(false) })
                guideShown && ss != null -> {
                    val spot = ss.targetSpot
                    val guide = spot?.let { com.dronesurvey.core.ScanGuide.guide(it, t, assumedPitchDeg = lastPitch) }
                    com.dronesurvey.app.fork.ScanGuideCard(routeSlot.widthIn(max = 470.dp), ss, guide, ss.plan.settings.capture == com.dronesurvey.core.ScanCapture.VIDEO,
                        onBack = { app.scan.back() }, onSkip = { app.scan.skip() }, onTilt = { d -> if (t.connected) pitchTo(d) else toast("Connect the drone to set the tilt.") },
                        onHide = { app.scan.setGuiding(false) }, onOpen = { app.missions.clearMessage(); sheet = Sheet.MISSION })
                }
            }
            // how a reviewed leg ended (frames 42-46): shown once in the centre; the next leg always needs its own review and hold
            com.dronesurvey.app.ui.mission.LegWatcher(sticksView, ss, missionRunning) { r ->
                mui.legResult = r
                if (sheet == Sheet.NONE && confirm == null) sheet = Sheet.LEG
            }
            // while a confirmation (landing) has the screen, the guide steps aside and a small chip keeps the count
            if (ss != null && scanGuiding && confirm != null) {
                com.dronesurvey.app.fork.ScanPausedChip(Modifier.align(Alignment.TopCenter).padding(top = railTop), ss)
            }

            // ---- digital zoom: 1x / 2x / 4x always on screen over the picture (pack 06 frames 01-07), not in a menu; only an open
            // panel or a confirmation covers it. Where the drone can't zoom itself, the app crops the view instead ----
            if (!mapMain && t.connected && cam.linked && confirm == null && sheet == Sheet.NONE && !showAllWarnings && !guideShown && !tapping && !legBar && !approachShown) {
                ZoomBar(cam, Modifier.align(Alignment.BottomStart).padding(start = RAIL_START + PREVIEW_W + 19.dp, bottom = STRIP_H + EDGE + 6.dp)) { z ->
                    source.setCameraSetting(CamKey.ZOOM, z, toast)
                }
            }

            // ---- camera readout and histogram over the video (DJI Fly keeps these on screen) ----
            if (!mapMain && t.connected && confirm == null && sheet == Sheet.NONE && !showAllWarnings) {
                Text(CameraBook.readout(cam), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = RIGHT_RAIL_END + 130.dp, bottom = STRIP_H + EDGE + 4.dp).clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 6.dp, vertical = 2.dp).testTag("camera-readout"))
                histogram?.let { h ->
                    HistogramView(h, Modifier.align(Alignment.TopEnd).padding(end = RIGHT_RAIL_END + 130.dp, top = railTop + stripOffset).size(110.dp, 54.dp).testTag("histogram"))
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
                // a landing confirmation keeps the middle (pack 06 frame 15); a DJI message waits in the banner until it closes
                val landingConfirmOpen = confirm?.action == FlightAction.CONFIRM_LANDING
                // a DJI fly-zone message that needs "I understand" comes first (but never over a command waiting for its answer)
                if (zoneNotice != null && cmd !is CommandState.Sending && !landingConfirmOpen) ZoneNoticePanel(panel.heightIn(max = screenH), zoneNotice, zv,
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
                else if (showAllWarnings && sorted.isNotEmpty() && confirm == null) WarningList(sorted, panel.heightIn(max = screenH), warningAction) { showAllWarnings = false }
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
                } else if (storagePanel && sp != null) SurveyStorageErrorPanel(panel, sp, t.connected && t.recording, storageRetrying,
                    onDismiss = { storageDismissed = sp.sinceMs },
                    onRetry = {
                        storageRetrying = true
                        scope.launch {
                            // checks only the phone's storage; never the camera
                            if (!app.survey.retryStorage()) toast("Phone storage still can't be written. Free some space, then retry.")
                            storageRetrying = false
                        }
                    })
                else when (sheet) {
                    Sheet.MENU -> MenuPanel(panel, settings.demo, settings.arPins, t.simulatorActive, t.connected, settings.freeRemoteOnLeave, settings.brightSun,
                        onLayers = { sheet = Sheet.LAYERS }, onKml = { sheet = Sheet.KML },
                        onToggleAr = { app.settings.update { it.copy(arPins = !it.arPins) } },
                        onArLayers = { sheet = Sheet.AR_LAYERS },
                        onMission = { app.missions.clearMessage(); sheet = Sheet.MISSION }, missionNote = missionOpen?.let { if (missionRunning) "Flying: ${it.mission.name}" else it.mission.name },
                        onNewMission = { app.fieldMissions.clearMessage(); sheet = Sheet.BUILDER },
                        onSticks = { app.sticks.refreshFailSafe(); sheet = Sheet.STICKS }, sticksOn = sticksView.on,
                        onToggleDemo = {
                            // never swap the screen to (or away from) the pretend drone while a real one is in the air
                            if (DjiDrone.telemetry.value.flying) toast("Demo mode can't be switched while the real drone is flying.")
                            else { app.setDemo(!settings.demo); sheet = Sheet.NONE }
                        },
                        onToggleFreeRemote = { app.settings.update { it.copy(freeRemoteOnLeave = !it.freeRemoteOnLeave) } },
                        onToggleSun = { app.settings.update { it.copy(brightSun = !it.brightSun) } },
                        onSimulator = { app.phoneLocation(); ask(if (t.simulatorActive) FlightAction.STOP_SIMULATOR else FlightAction.START_SIMULATOR) },
                        onSafety = { sheet = Sheet.SAFETY }, onAbout = { sheet = Sheet.ABOUT }, onClose = { sheet = Sheet.NONE }, onOffline = { sheet = Sheet.OFFLINE },
                        onFlyZones = { sheet = Sheet.ZONES }, zoneNote = zv.stateText,
                        onSurvey = { sheet = Sheet.SURVEY }, surveyCount = surveyRecords.count { it.kind == com.dronesurvey.core.CaptureKind.PHOTO } + surveyClips.size,
                        onSurveyLogging = { sheet = Sheet.SURVEY_LOGGING },
                        surveyLoggingNote = (if (settings.surveySave) "Saving on" else "Saving off") + " · strip " + if (settings.surveyStrip) "on" else "off",
                        offlineStatus = offlineStatus)
                    Sheet.SURVEY -> SurveyPanel(panel, app, onClose = { sheet = Sheet.NONE })
                    Sheet.SURVEY_LOGGING -> SurveyLoggingPanel(panel, settings.surveySave, settings.surveyStrip,
                        onSaving = { v -> app.settings.update { it.copy(surveySave = v) } },
                        onStrip = { v -> app.settings.update { it.copy(surveyStrip = v) } }, onClose = { sheet = Sheet.NONE })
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
                    Sheet.LAYERS -> LayersPanel(panel, settings.map, { m -> app.settings.update { it.copy(map = m) } },
                        offlineStatus = offlineStatus, onOffline = { sheet = Sheet.OFFLINE }, onViewZones = { sheet = Sheet.ZONES }) { sheet = Sheet.NONE }
                    Sheet.AR_LAYERS -> ArLayersPanel(panel, settings.arPins, settings.arAirports, settings.arZones, airportData, airportsNear.size,
                        view = com.dronesurvey.core.VideoView.of(settings.videoView),
                        onView = { v -> app.settings.update { it.copy(videoView = v.name) } },
                        onToggleKml = { app.settings.update { it.copy(arPins = !it.arPins) } },
                        onToggleAirports = { app.settings.update { it.copy(arAirports = !it.arAirports) } },
                        onToggleZones = { app.settings.update { it.copy(arZones = !it.arZones) } },
                        onAirportList = { sheet = Sheet.AIRPORTS }, onClose = { sheet = Sheet.NONE })
                    Sheet.AIRPORTS -> AirportListPanel(panel, airportsNear, if (t.position == null && airportOrigin != null) "from you" else "away",
                        onPick = { id -> airportSel = id; sheet = Sheet.AIRPORT }, onClose = { sheet = Sheet.NONE })
                    Sheet.AIRPORT -> {
                        val n = airportsNear.firstOrNull { it.airport.id == airportSel }
                        AirportDetailPanel(panel, n, airportData, if (t.position == null && airportOrigin != null) "from you" else "away", homeGround != null,
                            onShowOnMap = {
                                val pos = n?.airport?.position
                                mapMain = true
                                if (pos != null) { app.settings.update { it.copy(map = it.map.copy(follow = false)) }; mapFocus = System.currentTimeMillis() to pos }
                                sheet = Sheet.NONE
                            },
                            onHide = { app.settings.update { it.copy(arAirports = false) }; airportSel = null; sheet = Sheet.NONE },
                            onClose = { airportSel = null; sheet = Sheet.NONE })
                    }
                    Sheet.ZONE_DETAIL -> {
                        val sel = zoneSel
                        val z = sel?.let { (id, _) -> zv.zones.firstOrNull { it.id == id } }
                        // distance from the drone, or from the phone when no drone is linked; no position means a dash
                        val from = t.position ?: phoneFix?.position
                        ZoneDetailPanel(panel, z, sel?.second, from, if (t.position == null && from != null) "from you" else "away",
                            onViewOnMap = {
                                val part = sel?.second?.let { z?.parts?.getOrNull(it) }
                                val c = part?.let { it.center ?: it.polygon.takeIf { ps -> ps.isNotEmpty() }?.let { ps -> FlyZones.centroid(ps) } }
                                    ?: z?.center ?: z?.parts?.firstOrNull()?.let { it.center ?: it.polygon.takeIf { ps -> ps.isNotEmpty() }?.let { ps -> FlyZones.centroid(ps) } }
                                mapMain = true
                                if (c != null) { app.settings.update { it.copy(map = it.map.copy(follow = false)) }; mapFocus = System.currentTimeMillis() to c }
                                sheet = Sheet.NONE
                            },
                            onFlyZones = { sheet = Sheet.ZONES }, onClose = { zoneSel = null; sheet = Sheet.NONE })
                    }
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
                    })
                    Sheet.CAMERA -> CameraPanel(panel, cam, t.recording, settings.demo, settings.cameraGrid,
                        onSet = { k, v -> source.setCameraSetting(k, v) { e -> if (e != null) toast("${k.label}: $e") } },
                        onGrid = { g -> app.settings.update { it.copy(cameraGrid = g) } },
                        onPreview = { m -> (source as? com.dronesurvey.app.drone.DemoDrone)?.previewModel(m) },
                        onRefresh = { source.refreshCamera() }, onInfo = { toast(it) }, onClose = { sheet = Sheet.NONE })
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
                    // pack 07 frames 17-20, 32-33: the Missions sheet (import first) and the plan review
                    Sheet.MISSION -> com.dronesurvey.app.ui.mission.MissionsSheet(panel, missionOpen, missionMessage, missionRecent, settings.demo,
                        home = t.home?.takeIf { t.homeSet && t.connected && it.valid }, connected = t.model.takeIf { t.connected },
                        running = missionRunning, session = scanSession, sticksActive = sticksView.active,
                        shift = missionShift, takeoff = missionTakeoff,
                        // the system picker owns the file choice; a cancel or a file that doesn't read keeps the current route
                        onImport = { app.missions.clearMessage(); com.dronesurvey.app.MainActivity.ownScreenOpen = true; missionPicker.launch(arrayOf("*/*")) },
                        onNew = { app.fieldMissions.clearMessage(); sheet = Sheet.BUILDER },
                        onSample = { (t.home ?: t.position)?.let { app.missions.openSample(it) } ?: toast("The demo drone has no position yet.") },
                        onRecent = { app.missions.clearMessage(); app.missions.openRecent() },
                        onUse = { if (app.missions.start()) { mapMain = true; sheet = Sheet.NONE } },
                        onCloseMission = { app.missions.close() },
                        onShowRoute = { app.scan.setGuiding(true); sheet = Sheet.NONE },
                        onEndRoute = { if (!sticksView.active) { app.scan.end(); app.missions.clearMessage() } },
                        onReviewLeg = { mui.legResult = null; sheet = Sheet.LEG },
                        onFlyByHand = { app.missions.chooseFlyToFirst(); mui.settledSeen = false; sheet = Sheet.NONE },
                        onOverride = { app.missions.overrideTakeoff() },
                        onClose = { app.missions.clearMessage(); sheet = Sheet.NONE })
                    // pack 07 frames 21, 25-29: the field builder; while points are tapped it steps aside for the map
                    Sheet.BUILDER -> {
                        if (fieldTap == com.dronesurvey.app.fork.FieldTap.NONE) com.dronesurvey.app.ui.mission.FieldBuilderSheet(panel, app.fieldMissions, mui,
                            onSave = { com.dronesurvey.app.MainActivity.ownScreenOpen = true; missionSaver.launch(app.fieldMissions.saveName()) },
                            onReview = { if (app.fieldMissions.review()) sheet = Sheet.MISSION },
                            onEditPoints = { app.fieldMissions.startTapping(if (fieldDraft.mode == com.dronesurvey.core.FieldMode.ORBIT) com.dronesurvey.app.fork.FieldTap.PIN else com.dronesurvey.app.fork.FieldTap.POINTS) },
                            onClose = { app.fieldMissions.clearMessage(); mui.pointSettings = null; sheet = Sheet.NONE })
                    }
                    // pack 07 frames 37-46: one leg's review (read-only on a real aircraft), or how the last leg ended
                    Sheet.LEG -> {
                        val r = mui.legResult
                        if (r != null) com.dronesurvey.app.ui.mission.LegResultSheet(panel, r, sticksView,
                            onReviewNext = { mui.legResult = null },
                            onFinishRoute = { if (!sticksView.active) app.scan.end(); mui.legResult = null; sheet = Sheet.NONE },
                            onClearLock = { app.sticks.clearLock() },
                            onOpenSticks = { mui.legResult = null; app.sticks.refreshFailSafe(); sheet = Sheet.STICKS },
                            onClose = { mui.legResult = null; sheet = Sheet.NONE })
                        else com.dronesurvey.app.ui.mission.LegSheet(panel, sticksView, scanSession, missionOpen?.mission, t,
                            onTurnOn = { if (!settings.safetyAcknowledged) { sheet = Sheet.SAFETY; toast("Read the safety notes first.") } else app.sticks.turnOn() },
                            onArm = { app.sticks.arm() }, onDisarm = { app.sticks.disarm() },
                            // a started leg closes the sheet: its bar with Stop takes the route slot, the left column gets Stop leg
                            onStartLeg = { app.sticks.startLeg().also { e -> if (e == null) sheet = Sheet.NONE } },
                            onClearLock = { app.sticks.clearLock() },
                            onOpenSticks = { app.sticks.refreshFailSafe(); sheet = Sheet.STICKS },
                            onClose = { sheet = Sheet.NONE })
                    }
                    Sheet.NONE, Sheet.OFFLINE -> {}
                }
            }
        }

        // automated sticks' countdown, stick preview and STOP stay on top of everything while a move is on
        // (the Automated sticks panel shows the same countdown, sticks and STOP itself, so the overlay waits while it is open)
        // (a running leg's own bar carries Stop in the route slot instead, so the two never stack; the warning, a stop in progress
        // and an unconfirmed release keep this overlay)
        if ((sheet != Sheet.STICKS || confirm != null) && !(com.dronesurvey.app.ui.mission.legBarShown(sticksView) && confirm == null && sheet == Sheet.NONE)) com.dronesurvey.app.fork.SticksOverlay(sticksView, Modifier.align(Alignment.TopCenter).zIndex(7f).windowInsetsPadding(WindowInsets.displayCutout).padding(top = 92.dp),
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
    airportPins: List<com.dronesurvey.core.ArPin> = emptyList(), zoneLines: List<com.dronesurvey.core.ZoneArLine> = emptyList(),
    onPinTap: ((com.dronesurvey.core.ArPin) -> Unit)? = null, onZoneTap: ((Int, Int) -> Unit)? = null,
    view: com.dronesurvey.core.VideoView = com.dronesurvey.core.VideoView.STANDARD, hudTop: androidx.compose.ui.unit.Dp = 56.dp,
    tiltDeg: Double? = null, tiltReported: Boolean = false, aglM: Double? = null,
    /** The app's own crop of the live picture (1.0 = none), where the drone can't zoom itself; [fov] already includes it. */
    viewCrop: Double = 1.0,
) {
    val p = LocalPalette.current
    val clean = view == com.dronesurvey.core.VideoView.CLEAN
    // the survey viewport doesn't depend on the AR pins switch; a clean view draws nothing over the picture
    val overlayOn = !clean && (arOn || view == com.dronesurvey.core.VideoView.SURVEY)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            demo -> Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true)) {
                ArOverlay(Modifier.fillMaxSize(), pose, fov, if (arOn && !clean) pins else emptyList(), arRange, drawSyntheticView = true, target = target,
                    extraPins = if (arOn && !clean) airportPins else emptyList(), zoneLines = if (arOn && !clean) zoneLines else emptyList(),
                    onPinTap = if (small) null else onPinTap, onZoneTap = if (small) null else onZoneTap,
                    view = if (!clean && !arOn && view != com.dronesurvey.core.VideoView.SURVEY) com.dronesurvey.core.VideoView.CLEAN else view,
                    hudTop = hudTop, tiltDeg = tiltDeg, tiltReported = tiltReported, aglM = aglM)
                if (!small && !clean) GridOverlay(grid, Modifier.fillMaxSize())
            }
            // while the remote is with DJI Fly there is no video here (pack 01 frame 12)
            switching -> Box(Modifier.fillMaxSize().background(p.base), contentAlignment = Alignment.Center) {
                Text("Waiting for video", color = p.text, fontSize = if (small) 13.sp else 16.sp, fontWeight = FontWeight.Bold)
            }
            live && DjiSupport.available -> Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true).clipToBounds()) {
                // a new video view for each link: after a switch back from DJI Fly (or a dropped link) DJI's video feed is
                // new, so the old view would stay on "Waiting for video" until the app was restarted.
                // A view crop enlarges the picture about its centre; the AR drawing over it uses the cropped field of view, so it isn't scaled
                androidx.compose.runtime.key(t.connected) {
                    com.dronesurvey.app.video.DjiVideoView(Modifier.fillMaxSize().graphicsLayer { val k = viewCrop.toFloat().coerceIn(1f, 8f); scaleX = k; scaleY = k }, onSize)
                }
                // linked, but no picture decoded yet: say so instead of a plain black screen
                if (!videoSeen) Box(Modifier.fillMaxSize().background(p.base), contentAlignment = Alignment.Center) {
                    Text("Waiting for video", color = p.secondary, fontSize = if (small) 13.sp else 16.sp, fontWeight = FontWeight.Bold)
                }
                // nothing is projected over "Waiting for video" (pack 06 frame 26): AR needs a decoded picture to sit on
                if (overlayOn && videoSeen) ArOverlay(Modifier.fillMaxSize(), pose, fov, if (arOn) pins else emptyList(), arRange, drawSyntheticView = false, target = target,
                    extraPins = if (arOn) airportPins else emptyList(), zoneLines = if (arOn) zoneLines else emptyList(),
                    onPinTap = if (small) null else onPinTap, onZoneTap = if (small) null else onZoneTap,
                    view = view, hudTop = hudTop, tiltDeg = tiltDeg, tiltReported = tiltReported, aglM = aglM)
                if (!small && videoSeen && !clean) GridOverlay(grid, Modifier.fillMaxSize())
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
private fun StatusBar(t: Telemetry, status: String, demo: Boolean, handoff: HandoffInfo?, onDjiFly: () -> Unit, onMenu: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().height(STATUS_H).background(p.base.copy(alpha = 0.96f)).padding(start = RAIL_START), verticalAlignment = Alignment.CenterVertically) {
        val (name, sub, nameColor) = when {
            demo -> Triple("DEMO", t.flightMode ?: "Simulation", p.demo)
            t.connected -> Triple(t.modelName ?: t.model.label,
                if (t.simulatorActive) "DJI simulator" else if (!t.stateFresh) "Waiting for state" else t.flightMode ?: if (t.flying) "In flight" else "On the ground", p.text)
            handoff != null -> Triple("Switching", "Remote", p.caution)
            else -> Triple("Not connected", status.ifEmpty { "No drone" }, p.caution)
        }
        // both lines are measured at the phone's real font size; if they can't both fit the bar, the second line gives way
        // (it stays readable to TalkBack) instead of being sliced through
        val measurer = rememberTextMeasurer()
        val base = LocalTextStyle.current
        val bothFit = with(androidx.compose.ui.platform.LocalDensity.current) {
            measurer.measure(name, base.merge(TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold)), maxLines = 1).size.height +
                measurer.measure(sub, base.merge(TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold)), maxLines = 1).size.height <= (STATUS_H - 4.dp).toPx()
        }
        Column(Modifier.widthIn(max = 128.dp).padding(end = 10.dp).semantics(mergeDescendants = !bothFit) { if (!bothFit) contentDescription = "$name, $sub" }) {
            Text(name, color = nameColor, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (bothFit) Text(sub, color = if (demo) p.demo else p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            StatusPill(DsIcons.Gps, if (gps == null) "GPS —" else "GPS $gps/5 · ${t.satellites?.toString() ?: "—"}", when { gps == null -> p.secondary; gps < 3 -> p.caution; else -> p.accent })
            if (on && t.flying) StatusPill(DsIcons.Time, Units.clock(t.flightTimeSec), p.secondary)
        }
        // recording: the time stays in the top bar, outside the scrolling pills, so it is always in sight (pack 06 frames 25, 27)
        if (t.connected && t.recording) Row(Modifier.padding(start = 6.dp).height(32.dp).clip(RoundedCornerShape(6.dp)).background(p.rec)
            .padding(horizontal = 8.dp).testTag("rec-pill"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White))
            Text("REC " + Units.clock(t.recordingSec), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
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
/** Key of the warning shown while Android hasn't let this app use the plugged-in remote yet. */
const val REMOTE_ALLOW = "remoteallow"

/**
 * The top warning (pack 01 frame 11, pack 06 frames 15 and 25): icon, level and the text on one 36 dp line, a summary only.
 * The right end says what a tap shows: "+N more" (or "+N DJI notices"), or the name of the top warning's action. The
 * actions themselves are 48 dp buttons in the expanded list, never squeezed into this line.
 */
@Composable
private fun Banner(w: Warning, rest: List<Warning>, expanded: Boolean, actionName: String?, onToggle: () -> Unit) {
    val p = LocalPalette.current
    val bg = severityColor(p, w.severity)
    val fg = if (w.severity == Severity.CAUTION) p.onLight else p.text
    val canExpand = rest.isNotEmpty() || actionName != null
    Row(Modifier.fillMaxWidth().height(BANNER_H).background(bg).clickable(enabled = canExpand, onClick = onToggle)
        .semantics { if (canExpand) contentDescription = if (expanded) "Hide the warning list" else "Show every warning and its action" }
        .padding(start = RAIL_START, end = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(if (w.severity == Severity.INFO) DsIcons.Info else DsIcons.Warn, null, Modifier.size(20.dp), tint = fg)
        Text(w.severity.name, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.widthIn(min = 64.dp))
        Text(w.text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        val more = when {
            expanded -> "Less"
            rest.isNotEmpty() && rest.all { it.key.startsWith("zone:") } -> "+${rest.size} DJI notice" + if (rest.size == 1) "" else "s"
            rest.isNotEmpty() -> "+${rest.size} more"
            actionName != null -> "$actionName ›"
            else -> null
        }
        if (more != null) Text(more, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

/**
 * Every current warning, over the middle, when the banner is tapped: each on its own full-width row (at least 48 dp tall,
 * in its level's colour), and a warning's action, such as Close DJI Fly, as its own full-width 48 dp button under it.
 */
@Composable
private fun WarningList(all: List<Warning>, modifier: Modifier, actionFor: (Warning) -> Pair<String, () -> Unit>?, onClose: () -> Unit) {
    val p = LocalPalette.current
    CenterPanel("Warnings (${all.size})", onClose, modifier) {
        for ((i, w) in all.withIndex()) {
            if (i > 0) Gap(6.dp)
            val bg = severityColor(p, w.severity)
            val fg = if (w.severity == Severity.CAUTION) p.onLight else p.text
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, p.border.copy(alpha = 0.6f), RoundedCornerShape(8.dp))) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("warning-row").padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(if (w.severity == Severity.INFO) DsIcons.Info else DsIcons.Warn, null, Modifier.size(20.dp), tint = fg)
                    Column(Modifier.weight(1f)) {
                        Text(w.severity.name, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(w.text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
                actionFor(w)?.let { (label, act) ->
                    DsButton(label, DsIcons.Right, Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp).testTag("warning-action"),
                        style = BtnStyle.QUIET, width = null, onClick = act)
                }
            }
        }
    }
}

/** One number in the strip: its label, a shorter label for when the full one doesn't fit, the value, and an optional arrow. */
private class Reading(val label: String, val short: String, val value: String, val arrowDeg: Float? = null)

/**
 * The numbers strip (pack 01: 570 x 54 on the reference screen; pack 06 frame 27 at large text). Values are measured at the
 * phone's real font size and each cell gets room in proportion to what its value needs, so a long distance isn't cut off
 * while the heading has room to spare; labels are secondary and shorten ("Hdg") when the full word doesn't fit.
 */
@Composable
private fun TelemetryStrip(t: Telemetry, modifier: Modifier) {
    val p = LocalPalette.current
    val on = t.connected
    val fresh = on && t.stateFresh
    val d = t.distanceFromHomeM
    val pos = t.position; val h = t.home; val yaw = t.aircraftYawDeg
    val homeArrow = if (d != null && d > 3.0 && pos != null && h != null && yaw != null) Geo.norm180(Geo.bearingDeg(pos, h) - yaw).toFloat() else null
    val cells = listOf(
        Reading("Height", "Ht", t.heightM?.let { Units.ft(it) } ?: "—"),
        Reading("To home", "Home", d?.let { Units.distance(it) } ?: "—", homeArrow),
        Reading("Speed", "Spd", if (fresh) Units.mph(t.horizontalSpeedMs) else "—"),
        // round tiny values to zero so it never shows "-0.0"
        Reading("Climb", "Clb", if (fresh) "%.1f ft/s".format((t.verticalSpeedMs * 3.28084).let { if (kotlin.math.abs(it) < 0.05) 0.0 else it }) else "—"),
        Reading("Heading", "Hdg", t.aircraftYawDeg?.let { "%03.0f°".format(Geo.norm360(it)) } ?: "—"),
    )
    val measurer = rememberTextMeasurer()
    val valueStyle = LocalTextStyle.current.merge(TextStyle(color = p.text, fontSize = 17.sp, fontWeight = FontWeight.Bold))
    val captionStyle = LocalTextStyle.current.merge(TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold))
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pad = 6.dp
    // a cell needs room for its value (and arrow) or its full label, whichever is wider, so a short value like "2 ft"
    // doesn't squeeze its own label down to "HT" when the strip has room for every full label
    val needs = cells.map { c ->
        val value = measurer.measure(c.value, valueStyle, maxLines = 1, softWrap = false).size.width.toFloat() +
            with(density) { (if (c.arrowDeg != null) 22.dp else 0.dp).toPx() }
        val label = measurer.measure(c.label.uppercase(), captionStyle, maxLines = 1, softWrap = false).size.width.toFloat()
        maxOf(value, label) + with(density) { (pad * 2).toPx() }
    }
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.94f)).border(1.5.dp, p.border, RoundedCornerShape(8.dp)).testTag("telemetry-strip").padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        cells.forEachIndexed { i, c ->
            if (i > 0) StripDivider()
            Column(Modifier.weight(needs[i]).padding(horizontal = pad)) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val full = measurer.measure(c.label.uppercase(), captionStyle, maxLines = 1, softWrap = false).size.width <= constraints.maxWidth
                    Caption(if (full) c.label else c.short)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    c.arrowDeg?.let { Icon(DsIcons.Drone, "Direction home", Modifier.padding(end = 4.dp).size(18.dp).rotate(it), tint = p.accent) }
                    Text(c.value, style = valueStyle, maxLines = 1, softWrap = false, modifier = Modifier.testTag("tele-${c.label}"))
                }
            }
        }
    }
}

@Composable private fun StripDivider() = Box(Modifier.width(1.dp).height(34.dp).background(LocalPalette.current.border.copy(alpha = 0.7f)))

/**
 * The camera tile under the shutter (pack 06 frames 15, 27, with the zoom from pack 06's camera frames): the verified zoom
 * factor over a short format, 60 x 48 dp. The full summary and the mode go to TalkBack; the tile shows the format's first
 * part ("Single", "4K 30") so it never has to shrink or cut its text.
 */
@Composable
private fun CameraTile(cam: CameraState, photo: Boolean, timed: Boolean, summary: String, open: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val mode = when { timed -> "TIMED"; photo -> "PHOTO"; else -> "VIDEO" }
    val short = if (timed) "TIMED" else summary.substringBefore(" · ").ifEmpty { mode }
    Box(Modifier.width(60.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(p.surface.copy(alpha = 0.92f))
        .border(1.5.dp, if (open) p.accent else p.border, RoundedCornerShape(8.dp)).clickable(onClick = onClick)
        .testTag("camera-settings").semantics(mergeDescendants = true) { contentDescription = "Camera settings, " + mode.lowercase() + (if (summary.isNotEmpty()) ", $summary" else "") }
        .padding(horizontal = 2.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center) {
        CameraTileText(cam, short)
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
