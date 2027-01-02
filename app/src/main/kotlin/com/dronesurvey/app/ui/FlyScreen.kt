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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import com.dronesurvey.core.partOf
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
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.foundation.layout.Spacer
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
import com.dronesurvey.core.WarningAcks
import com.dronesurvey.core.TfrCheck
import com.dronesurvey.core.Traffic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Sheet { NONE, FLIGHT_DETAILS, MENU, LAYERS, KML, SAFETY, ABOUT, ZONES, OFFLINE, CAMERA, SURVEY, SURVEY_LOGGING, ZONE_DETAIL, AR_LAYERS, AIRPORTS, AIRPORT, MISSION, BUILDER, STICKS, LEG, QR_SCAN, REVIEW, COMPANION, COMPANION_PATH, COMPANION_MOVE, COMPANION_STICKS, WEATHER, AIRSPACE, CHECKLIST, FLIGHT_LOG, GUIDE, TFR, TRAFFIC, REMOTE_ID, GAMEPAD, LIVE, MAVLINK, INSPECT, INSPECT_MARK, POWER, SENSORS, FULL_SURVEY, MEASURE, OBSTACLES, RETRACE, QUICK_START, FLIGHT_CHECK }

/** Panels about one passing thing (a tapped zone, a scan, a request, a leg about to start): not reopened by [SheetSaver]. */
private val passingSheets = setOf(Sheet.ZONE_DETAIL, Sheet.AIRPORT, Sheet.QR_SCAN, Sheet.INSPECT_MARK, Sheet.LEG, Sheet.RETRACE, Sheet.STICKS,
    Sheet.COMPANION_PATH, Sheet.COMPANION_MOVE, Sheet.COMPANION_STICKS)

/** Keeps the open panel open when Android rebuilds the screen by itself (it does when the phone's theme colours change). */
private val SheetSaver = androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.MutableState<Sheet>, String>(
    save = { (if (it.value in passingSheets) Sheet.NONE else it.value).name },
    restore = { n -> mutableStateOf(Sheet.entries.firstOrNull { it.name == n } ?: Sheet.NONE) })

/** A routine message waiting for the toast lane, and when it was posted (only the newest is kept). */
private class Notice(val text: String, val atMs: Long)
/** A queued routine message is dropped if the lane hasn't been free for this long. */
private const val NOTICE_STALE_MS = 6000L


/** How many flight actions the column shows now (two, or three while the drone waits for a landing confirmation). */
/**
 * Sheets that keep the camera keys beside them. Any other open panel folds the right rail, the zoom source and the zoom
 * strip away so the panel gets their room: nobody changes photo mode while pairing a phone (Vermin, Dec 31).
 */
private val cameraSheets = setOf(Sheet.NONE, Sheet.CAMERA, Sheet.MEASURE, Sheet.INSPECT, Sheet.INSPECT_MARK, Sheet.STICKS, Sheet.LEG,
    Sheet.COMPANION_MOVE, Sheet.COMPANION_STICKS, Sheet.RETRACE, Sheet.FULL_SURVEY, Sheet.SURVEY, Sheet.SURVEY_LOGGING, Sheet.GUIDE, Sheet.FLIGHT_CHECK)
private fun railFolds(sheet: Sheet, confirming: Boolean) = !confirming && sheet !in cameraSheets

private fun flightActionCount(t: Telemetry, switching: Boolean): Int = when {
    switching || !t.connected || !t.stateFresh -> if (!switching && !t.connected && !t.flying) 1 else 2
    !t.flying -> 1
    t.landingConfirmationNeeded -> 3
    else -> 2
}

/**
 * The one flying screen (pack 07, after pack 01): status bar on top with DJI Fly, Missions and Menu, a full-width warning
 * band under it, flight actions down the left with the corner preview under them, tilt and camera on the right rail with the
 * zoom source under it, and the view switch, five readings and zoom along the bottom. Every menu or confirm is a sheet in the
 * centre, so the flight actions, warnings and battery stay in sight. Clean view keeps only the flight actions, warnings,
 * battery and REC.
 */
@Composable
fun FlyScreen(app: AppState) {
    val settings by app.settings.settings.collectAsState()
    // Lines 1.2 times the font size (Material's default body style keeps a fixed 24 sp line, far too tall for 10-13 sp labels,
    // which cut letters off in fixed-height bars at large phone font sizes; U03). Sizes still follow the phone's font scale.
    val night by app.surveyMode.night.collectAsState()
    CompositionLocalProvider(LocalPalette provides palette(settings.look, night),
        LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = 1.2.em), LocalViewCover provides remember { ViewCoverState() }) { FlyScreenBody(app) }
}

/** The app's palette and text style for a screen other than the flying screen (the second phone's screen). */
@Composable
fun WithPalette(app: AppState, content: @Composable () -> Unit) {
    val settings by app.settings.settings.collectAsState()
    val night by app.surveyMode.night.collectAsState()
    CompositionLocalProvider(LocalPalette provides palette(settings.look, night),
        LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = 1.2.em)) { content() }
}

/** The pilot's appearance (Outdoor, Contrast or Amber; ui/Theme.kt): Contrast wins over night colours, night colours over Amber. */
private fun palette(look: com.dronesurvey.app.data.Appearance, night: Boolean) = Palette.of(look, night)

@Composable
private fun FlyScreenBody(app: AppState) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    val settings by app.settings.settings.collectAsState()
    val source by app.source.collectAsState()
    val t by app.telemetry.collectAsState()
    // UI only. Neither this watchdog nor SVS changes flight-command eligibility.
    var expired by remember { mutableStateOf(false) }
    LaunchedEffect(app) {
        while (true) {
            expired = !com.dronesurvey.core.SurveyClips.fresh(app.telemetry.value, app.telemetryAgeMs())
            delay(250)
        }
    }
    val shown = if (expired && t.stateFresh) t.copy(stateFresh=false) else t
    var scopeOn by remember { mutableStateOf(false) }
    val status by app.status.collectAsState()
    val track by app.track.collectAsState()
    val kmlFiles by app.kml.files.collectAsState()
    val pins by app.kml.pins.collectAsState()
    // ---- missions (from the feature fork): the route being flown, a planner mission under review, the field builder, automated sticks ----
    val scanSession by app.scan.session.collectAsState()
    val scanGuiding by app.scan.guiding.collectAsState()
    val scanAuto by app.scan.autoPhotos.collectAsState()
    val scanNote by app.scan.note.collectAsState()
    val sticksView by app.sticks.view.collectAsState()
    // one-tap mission start (core/MissionQuickStart.kt): its bar takes the route slot while it runs
    val quick by app.quickStart.view.collectAsState()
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
    // Dronelink-style features: the open mission file's saved progress, the mission library, the run's start spot, low battery
    val missionProgress by app.missions.progress.collectAsState()
    val missionLibrary by app.missions.library.entries.collectAsState()
    val missionStartIndex by app.missions.startIndex.collectAsState()
    val wiresAccepted by app.missions.wiresAccepted.collectAsState()
    val lowBatteryNow by app.lowBattery.collectAsState()
    // the pilot can hide the drone's low-battery panel; it shows again when the drone moves from countdown to returning
    var lowBatteryHidden by remember { mutableStateOf<com.dronesurvey.core.LowBatteryAlert.Kind?>(null) }
    LaunchedEffect(lowBatteryNow == null) { if (lowBatteryNow == null) lowBatteryHidden = null }
    val lowBattery = lowBatteryNow?.takeIf { it.kind != lowBatteryHidden }
    val fieldSelected by app.fieldMissions.selected.collectAsState()
    /** A leg or a fly-through line may move: Stop leg joins the flight column (pack 07 frame 41). */
    val legStopShown = sticksView.stopShown && (sticksView.motion is com.dronesurvey.core.Motion.Leg || sticksView.motion is com.dronesurvey.core.Motion.Line)
    val kmlMessage by app.kml.message.collectAsState()
    val phoneMaps by app.phoneMaps.maps.collectAsState()
    val phoneMapMessage by app.phoneMaps.message.collectAsState()
    val phoneMapFocus by app.phoneMaps.focus.collectAsState()
    // second phone (docs/COMPANION.md): who is watching, who has the camera, a suggested path waiting
    val companionView by app.companion.view.collectAsState()
    val handoff by source.handoff.collectAsState()
    val remoteBusy by source.remoteBusy.collectAsState()
    val remoteNeedsPermission by source.remoteNeedsPermission.collectAsState()
    val real by DjiDrone.telemetry.collectAsState()
    val upd by app.updater.state.collectAsState()
    val cam by source.camera.collectAsState()
    val histogram by source.histogram.collectAsState()
    val phoneFix by app.phoneGps.fix.collectAsState()
    // the optional overlays of both views, with Declutter and Restore (ui/OverlaysUi.kt)
    val ov = rememberOverlayControls(app, settings, shown)
    val zv by app.flyZones.collectAsState()
    val surveyRecords by app.survey.records.collectAsState()
    val surveyModeState by app.surveyMode.state.collectAsState()
    val surveyClips by app.survey.clips.clips.collectAsState()
    val inspectNotes by app.inspections.notes.collectAsState()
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

    var mapMain by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // a fly zone tapped on the map (its ID and the tapped part), and a one-off move of the map for "View on map"
    var zoneSel by remember { mutableStateOf<Pair<Int, Int?>?>(null) }
    // the airport whose details are open (its id)
    var airportSel by remember { mutableStateOf<String?>(null) }
    var mapFocus by remember { mutableStateOf<Pair<Long, LatLon>?>(null) }
    // a phone map just opened, or Show pressed on one: the big map goes there
    LaunchedEffect(phoneMapFocus) {
        val f = phoneMapFocus ?: return@LaunchedEffect
        app.settings.update { it.copy(map = it.map.copy(follow = false)) }; mapMain = true; mapFocus = f; app.phoneMaps.focusDone()
    }
    // a pin tapped on the map: its distance and direction show at the top, and the AR view rings it
    var target by remember { mutableStateOf<Pair<String, LatLon>?>(null) }
    // what the AR pin labels keep clear of (gauges, Note, the open panel, the route card) and the centre they stay in, root px
    val arKeep = remember { androidx.compose.runtime.mutableStateMapOf<Any, androidx.compose.ui.geometry.Rect>() }
    var arArea by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val sheetState = androidx.compose.runtime.saveable.rememberSaveable(saver = SheetSaver) { mutableStateOf(if (settings.safetyAcknowledged) Sheet.NONE else Sheet.SAFETY) }
    var sheet by sheetState
    // Survey records opened from Full survey mode's Field check row starts on the field check
    val checkFirstState = remember { mutableStateOf(false) }
    var surveyCheckFirst by checkFirstState
    // a tool opened from Full survey mode closes back to it; opened from the menu, it closes to the flying screen
    val fromHubState = remember { mutableStateOf(false) }
    var fromHub by fromHubState
    fun closeHubTool() { sheet = if (fromHub) Sheet.FULL_SURVEY else Sheet.NONE; fromHub = false }
    LaunchedEffect(sheet) { if (sheet == Sheet.NONE || sheet == Sheet.MENU) fromHub = false }
    // inspection notes: the still frozen for marking, and whether one is being taken
    val freezeState = remember { mutableStateOf<Freeze?>(null) }
    var freeze by freezeState
    var grabbing by remember { mutableStateOf(false) }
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
    // routine messages go to the toast lane above the reticle (pack 07 frame 07), never over a hold, a warning or the numbers
    var notice by remember { mutableStateOf<Notice?>(null) }
    var shownNotice by remember { mutableStateOf<String?>(null) }
    var confirmClearOfLane by remember { mutableStateOf(false) }
    val toast: (String?) -> Unit = { e ->
        if (e != null) {
            val post = { notice = Notice(e, android.os.SystemClock.elapsedRealtime()) }
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) post() else mainHandler.post(post)
        }
    }
    NoKeyboardWhile(sticksView.stopShown || (t.flying && (t.goingHome || t.landing))) { toast("No typing while the drone moves by itself: the keyboard would cover its stop button.") }
    // spoken field notes: one recorder for the screen, so a note keeps recording if the screen redraws under the finger
    val voiceRec = remember { VoiceNoteRecorder(app, scope, toast) }
    // the screen closing mid-note (for example the activity is rebuilt) must not leave the microphone recording forever
    DisposableEffect(voiceRec) { onDispose { voiceRec.finish(keep = false) } }
    val voicePlaying by app.voiceNotes.playing.collectAsState()
    // second phone: a pin, a path request, a join or a lost link shows as a notice
    LaunchedEffect(companionView.noteSeq) { companionView.note?.let { toast(it); app.companion.clearNote() } }
    // photos by distance: a missed photo or a camera mode to change
    LaunchedEffect(scanNote) { scanNote?.let { toast(it); app.scan.clearNote() } }
    // a capture that went through is logged (survey log), with a short line of where the camera pointed
    val logCapture: (com.dronesurvey.core.CaptureKind) -> Unit = { kind ->
        // null when survey saving is off
        app.recordCapture(kind)?.let { r -> toast(com.dronesurvey.core.SurveyRecords.shortLine(r)) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.kml.import(uri) }
    val phoneMapPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.phoneMaps.import(uri) }
    val missionPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.missions.openFile(uri) }
    // Scan from planner (docs/MISSION_TRANSFER.md): the in-app scanner sheet (one code, a series, or the Wi-Fi link). It is a
    // ground-only screen: it doesn't open while the drone reports flying, and closes if it takes off. It stays inside this
    // activity, so the remote is never released while scanning.
    val qrScan = remember { com.dronesurvey.app.fork.QrScanFeatures(app.missions) }
    val qrView by qrScan.view.collectAsState()
    // Scanning is for the ground only (Astra 09's stricter gate): not with motors on, landing, going home, a landing to
    // confirm, or a connected drone whose state reports have gone stale
    fun notGrounded(s: com.dronesurvey.core.Telemetry) = s.flying || s.motorsOn || s.landing || s.goingHome ||
        s.landingConfirmationNeeded || (s.connected && !s.stateFresh)
    val droneFlying = { notGrounded(app.telemetry.value) || notGrounded(DjiDrone.telemetry.value) }
    val startQrScan = {
        if (droneFlying()) app.missions.note(com.dronesurvey.app.fork.QrScanFeatures.GROUND_ONLY)
        else { qrScan.begin(); sheet = Sheet.QR_SCAN }
    }
    val cameraAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startQrScan() else app.missions.note(com.dronesurvey.app.fork.QrScanFeatures.NEEDS_CAMERA)
    }
    LaunchedEffect(qrView.finished) { if (qrView.finished && sheet == Sheet.QR_SCAN) sheet = Sheet.MISSION }
    LaunchedEffect(t.flying, real.flying) {
        if (sheet == Sheet.QR_SCAN && (t.flying || real.flying)) { sheet = Sheet.MISSION; app.missions.note(com.dronesurvey.app.fork.QrScanFeatures.GROUND_ONLY) }
    }
    // Models (Woodlands phase 1, A01-A07): a review copy made on the PC, to look at only. Ground only, like the scanner: it
    // doesn't open (or take a picked file) unless the drone is on the ground, and it closes the moment the drone isn't, back
    // to the flight screen as it was, without moving anything. It is a centre sheet, so the flight actions stay in sight.
    val reviewState by app.reviews.state.collectAsState()
    val reviewPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { if (droneFlying()) app.reviews.refuse(com.dronesurvey.app.data.ReviewCopies.GROUND_ONLY) else app.reviews.open(uri) }
    }
    val openReview: () -> Unit = { if (droneFlying()) toast(com.dronesurvey.app.data.ReviewCopies.GROUND_ONLY) else { sheet = Sheet.REVIEW } }
    val reviewAirborne = notGrounded(t) || notGrounded(real)
    LaunchedEffect(reviewAirborne, sheet) {
        if (reviewAirborne && sheet == Sheet.REVIEW) { sheet = Sheet.NONE; toast(com.dronesurvey.app.data.ReviewCopies.CLOSED_FLYING) }
    }
    // the field builder's save screen; once saved, the mission opens in the review
    val missionSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) { app.fieldMissions.save(uri); sheet = Sheet.MISSION }
    }
    // pack 08 frame 23: Save mission file from the library writes the kept original where the pilot chooses
    var libExportId by remember { mutableStateOf<String?>(null) }
    val libSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val id = libExportId; libExportId = null
        if (uri != null && id != null) app.missions.exportLibrary(id, uri)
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
    val homeKey = t.home?.let { "%.4f,%.4f".format(java.util.Locale.ROOT, it.lat, it.lon) }
    val belowKey = t.position?.let { "%.4f,%.4f".format(java.util.Locale.ROOT, it.lat, it.lon) }
    var homeGround by remember(homeKey) { mutableStateOf<Double?>(null) }
    var groundBelow by remember(belowKey) { mutableStateOf<Double?>(null) }
    LaunchedEffect(homeKey) { homeGround = t.home?.let { app.elevation.cached(it) ?: app.elevation.height(it) } }
    LaunchedEffect(belowKey) { val pos = t.position; groundBelow = pos?.let { app.elevation.cached(it) ?: app.elevation.height(it) } }
    // AR pins are placed relative to the take-off ground, so the AR view keeps height above take-off
    val pose = t.cameraPose()
    val groundPose = t.heightM?.let { h -> t.cameraPose(com.dronesurvey.core.GroundHeight.groundOffsetM(h, settings.map.takeoffAboveGroundM, homeGround, groundBelow)) }
    // AR is drawn only from fresh drone state (pack 06 frame 14): a stale pose would put pins and zone lines in the wrong place
    val arPose = pose?.takeIf { shown.stateFresh }
    // airports round the drone, or the phone before a drone is linked (bundled list, works offline)
    val airportsNear by app.airports.nearby.collectAsState()
    val airportData by app.airports.dataset.collectAsState()
    val airportOrigin = t.position ?: phoneFix?.position
    val airportKey = airportOrigin?.let { "%.3f,%.3f".format(java.util.Locale.ROOT, it.lat, it.lon) }
    LaunchedEffect(airportKey, settings.arAirports || settings.map.showAirports) { if (settings.arAirports || settings.map.showAirports) app.airports.update(airportOrigin) }
    val airportPins = if (settings.arAirports && arPose != null && zoomNow != null) com.dronesurvey.core.Airports.arPins(airportsNear, homeGround, t.heightM) else emptyList()
    // DJI fly-zone boundaries on the video: read-only drawing; needs a reported gimbal tilt and a settled zoom
    val zoneLines = if (settings.arZones && arPose != null && t.gimbalPitchDeg != null && zoomNow != null)
        com.dronesurvey.core.ZoneAr.project(arPose, fov, zv.zones) else emptyList()
    // no footprint while the gimbal's tilt is unknown: guessing level would draw the biggest possible area
    val footprint = groundPose?.takeIf { shown.stateFresh && t.gimbalPitchDeg != null && zoomNow != null }?.let { FootprintCalc.compute(it, fov) }
    // a running mission: its next spot as an AR pin, and its route, takeoff and shapes on the map (or the field builder's points)
    val scanTarget = scanSession?.targetSpot?.takeIf { scanGuiding }
    // pack 07 frame 31: a mission's next spot carries its number, the distance across and the signed height to it
    val scanPin = scanTarget?.let { com.dronesurvey.core.ArPin("scan-target", if (missionRunning) com.dronesurvey.app.ui.mission.nextSpotTag(it, t) else "${it.index + 1} · ${it.pass.short}",
        it.position, it.heightM, true, com.dronesurvey.app.fork.ScanColors.TARGET) }
    // an open mission's points of interest as AR pins (their height from the POI's and the takeoff's ground when both are known)
    val poiPins = remember(missionOpen, missionTakeoff, missionShift) {
        missionOpen?.mission?.let { com.dronesurvey.core.MissionPois.arPins(it, com.dronesurvey.core.TakeoffCheck.offsetM(missionTakeoff, missionShift)) } ?: emptyList()
    }
    val scanAimFrom = if (scanGuiding) t.position?.takeIf { it.valid } else null
    val builderOnMap = sheet == Sheet.BUILDER
    val scanMap = remember(scanSession, scanAimFrom, missionOpen, missionRunning, builderOnMap, fieldDraft, fieldResult, fieldSelected, fieldTap, mui.pendingMove, missionProgress) {
        val ses = scanSession
        val mis = missionOpen?.mission
        // pack 07 frame 30: numbered spots, the first leg dashed, the safe start written over the takeoff
        // its points of interest and the pilot's planning zones (labelled as planning areas, never drone geofences)
        fun withMission(d: com.dronesurvey.app.fork.ScanMapData) = if (mis == null) d else d.copy(takeoff = mis.takeoff.position, route = mis.route.map { it.position }, shapes = mis.shapes(),
            numbered = true, safeStartLabel = mis.settings.safeStartM?.let { "SAFE START · Climb " + Units.ft(it) },
            pois = mis.pois.map { it.position to it.name }, zones = mis.zones)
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
            // under review: spots already flown (saved progress) filled, the ones left hollow
            mis != null -> com.dronesurvey.core.MissionRoute.plan(mis).let { pl -> withMission(com.dronesurvey.app.fork.ScanMapData(pl.area, true, pl.spots,
                done = missionProgress?.done?.keys.orEmpty())) }
            else -> null
        }
    }
    // the survey log works out each capture's ground point with these same ground values
    SideEffect { app.survey.ground = com.dronesurvey.core.SurveyGround(settings.map.takeoffAboveGroundM, homeGround, groundBelow) }
    // a wedge always shows which way the camera faces, even on the ground or looking at the horizon where no footprint exists
    // the direction cone reaches as far as the camera usefully sees from this height (25-150 m), not a fixed 150 m
    val coneLengthM = groundPose?.let { FootprintCalc.usefulRangeM(it.heightM).coerceIn(25.0, 150.0) } ?: 150.0
    val viewCone = t.position?.takeIf { shown.stateFresh && it.valid && zoomNow != null }?.let { pos ->
        (t.gimbalYawDeg ?: t.aircraftYawDeg)?.let { yaw -> com.dronesurvey.core.ViewCone.wedge(pos, yaw, fov.hDeg, coneLengthM) } } ?: emptyList()

    // the last warnings and position from the real drone, kept (labeled as not current) while the remote is handed off (pack 02)
    var lastKnownWarnings by remember { mutableStateOf<List<Warning>>(emptyList()) }
    var lastPos by remember { mutableStateOf<LatLon?>(null) }
    var lastYaw by remember { mutableStateOf<Double?>(null) }
    // DJI's fly-zone messages go in the banner with the app's own warnings
    val tfrSaved by app.tfrs.saved.collectAsState()
    val trafficSaved by app.traffic.saved.collectAsState()
    val otherDrones by app.remoteId.drones.collectAsState()
    val liveState by DjiDrone.liveStream.collectAsState()   // the real drone's: it keeps streaming if demo mode is switched on
    val mavlinkState by app.mavlink.state.collectAsState()
    // re-read every second; the clock itself is read here, so a lookup that just landed is never "from the future" (and dropped)
    val airTick by produceState(0) { while (true) { delay(1_000); value++ } }
    val airNow = airTick.let { System.currentTimeMillis() }
    val droneAltFt = homeGround?.let { g -> (g + (t.heightM ?: 0.0)) * 3.28084 }
    // temporary restrictions and planes go in the banner too: warnings only, they never touch the controls
    val airWarnings = listOfNotNull(
        TfrCheck.warning(tfrSaved, t.position, airNow),
        // the feed is asked while a real drone flies (AppState), so only then is a missing answer "unknown" rather than "not asked";
        // the first answer can take 15 s after take-off, so not in the first 30 s (it would flash on every take-off)
        if (t.connected) Traffic.warning(trafficSaved, t.position, droneAltFt, airNow, checking = t.flying && !settings.demo && t.flightTimeSec >= 30) else null,
        Traffic.airSenseWarning(t.airSense, airNow),
        if (t.connected) com.dronesurvey.core.RemoteId.warning(otherDrones, t.position, t.heightM, airNow) else null)
    // planes and other drones for the map and the video, merged so one aircraft is drawn once; drawing only (the banner warns)
    val planesNow = Traffic.online(trafficSaved, airNow).let { online ->
        val demoHome = (t.home?.takeIf { t.homeSet } ?: t.position)?.takeIf { settings.demo && it.valid }
        com.dronesurvey.core.AirTraffic.planes(online + listOfNotNull(demoHome?.let { com.dronesurvey.core.AirTraffic.demoPlane(it, homeGround, airNow) }), t.airSense, t.position, airNow)
    }
    val dronesNow = com.dronesurvey.core.AirTraffic.drones(otherDrones)
    val airContacts = t.position?.takeIf { it.valid }?.let { com.dronesurvey.core.AirTraffic.contacts(planesNow, t.airSense, dronesNow, it, t.heightM, homeGround, airNow) }.orEmpty()
    val trafficPins = if (arPose != null && zoomNow != null) com.dronesurvey.core.AirTraffic.pins(com.dronesurvey.core.AirTraffic.drawn(airContacts, settings.arTraffic, settings.arDrones)) else emptyList()
    val windAloft by app.windAloft.collectAsState()
    val savedWeather by app.weather.saved.collectAsState()
    // the sensor check's faults (compass, IMU, gimbal, DJI's diagnostics): warnings only, each can be accepted
    val sensorReadings by app.sensors.collectAsState()
    val liveWarnings = FlightSafety.warnings(t) + com.dronesurvey.core.WindAloft.warnings(windAloft, t, savedWeather?.value, System.currentTimeMillis()) + FlyZones.warnings(zv) + airWarnings +
        com.dronesurvey.core.SensorCheck.warnings(sensorReadings, t)
    // the flight gauges (core/FlightGauges.kt): estimates from the same values the map, footprint and wind warning use, only from
    // fresh drone state; drawing only, nothing here is sent to the drone
    // people and vehicle spotting (spot/PeopleSpotter): only on the real drone's picture; the demo drone has no camera
    LaunchedEffect(settings.spotting && !settings.demo) { if (settings.spotting && !settings.demo) com.dronesurvey.app.spot.PeopleSpotter.run(ctx, app) }
    val sightings by com.dronesurvey.app.spot.PeopleSpotter.spots.collectAsState()
    val centreRange = rememberCentreRange(shown.stateFresh && t.flying && com.dronesurvey.core.HudGauge.RANGE.name !in settings.hudOff) {
        locatePoint(app, t, groundPose, shown.stateFresh, fov, zoomNow != null, 0.5, 0.5, homeGround, settings.map.takeoffAboveGroundM).first
    }
    val gaugeValues = if (!shown.stateFresh) GaugeValues() else {
        val agl = com.dronesurvey.core.AboveGroundGauge.of(t, settings.map.takeoffAboveGroundM, homeGround, groundBelow)
        GaugeValues(
            home = com.dronesurvey.core.HomeBatteryGauge.of(t, windAloft, airNow),
            ground = agl,
            footprint = com.dronesurvey.core.FootprintGauge.of(footprint, groundPose),
            wind = com.dronesurvey.core.WindGauge.of(windAloft, t, airNow),
            overlap = if (zoomNow == null) null else com.dronesurvey.core.OverlapGauge.of(t, agl?.meters, fov, surveyRecords,
                cam.values[CamKey.INTERVAL_SEC]?.toDoubleOrNull(), airNow),
            range = centreRange,
        )
    }.let { v ->
        // Flight instruments on: the flagship return strip takes the home battery card's place, and stays (empty, with the
        // reason) when there is no estimate in the air or the flight data has stopped (core/ReturnGauge.kt; drawing only)
        if (settings.cockpit) v.copy(ret = com.dronesurvey.core.ReturnGaugeModel.of(shown, v.home)) else v
    }
    // the battery and when to turn back are one reading, in every view (core/ReturnGauge.kt: the gauge's own figures, nothing added)
    val returnGauge = com.dronesurvey.core.ReturnGaugeModel.of(shown, gaugeValues.home)
    SideEffect {
        if (t.connected && t.stateFresh && !settings.demo) lastKnownWarnings = liveWarnings.filter { it.severity != Severity.INFO }
        if (t.connected && t.position != null) { lastPos = t.position; lastYaw = t.aircraftYawDeg }
    }
    val switching = handoff != null && !t.connected
    val staleWarnings = if (switching) lastKnownWarnings.map { it.copy(text = it.text + " (before switching)") } else emptyList()

    // a new link (back from DJI Fly, or a dropped link) needs a newly decoded frame before the picture counts as back
    LaunchedEffect(t.connected, handoff != null) { if (!t.connected || handoff != null) videoSeen = false }

    val warnings = listOfNotNull(
        // the second phone dropped off: everything is back on this phone (Astra pack 08, M7)
        companionView.lostBanner?.let { Warning("companion-lost", Severity.CAUTION, it) },
        // the remote is plugged in but DJI Fly still has it: one warning with a Close DJI Fly button replaces the slow-switch one
        // Android gave the remote to DJI Fly at plug-in: one Allow tap lets this app use it, no replugging
        if (remoteNeedsPermission && !t.connected) Warning(REMOTE_ALLOW, Severity.CAUTION, "The remote is plugged in but Android gave it to another app. Tap Use remote here, then Allow.")
        else if (remoteBusy && !t.connected) Warning(REMOTE_BUSY, Severity.CAUTION, "DJI Fly still has the remote. Tap Close DJI Fly, then Force stop; this app connects by itself. The drone keeps flying on the sticks.")
        else handoff?.let { Warning("handoff", if (it.slow) Severity.CAUTION else Severity.INFO, it.message) },
        // demo shows a pretend drone; say so if a real one is linked at the same time
        if (settings.demo && real.connected) Warning("realdrone", Severity.CAUTION, "A real drone is connected. Demo mode sends nothing to it; turn demo off to fly it.") else null,
        surveyStorageWarning(storageProblem),
    ) + staleWarnings + liveWarnings
    // most serious first; the order within a level stays as FlightSafety gives it. A copy from before a remote switch goes only
    // when a current warning with the same key is at least as serious (core/WarningQueue.kt); current ones always stay
    val staleSet = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Warning, Boolean>()).apply { addAll(staleWarnings) }
    val allWarnings = com.dronesurvey.core.WarningQueue.order(warnings) { it in staleSet }
    // the pilot can accept any warning: it hides until it gets more serious or something new appears (a new TFR, plane, wind step)
    val acks by app.warningAcks.collectAsState()
    SideEffect { WarningAcks.refresh(acks, allWarnings, airNow).let { if (it !== acks) app.warningAcks.value = it } }
    val sorted = WarningAcks.visible(allWarnings, acks)
    val acceptedCount = allWarnings.size - sorted.size
    // the queue (Astra pack 13): when each warning first showed, its source, and one announcement when one appears or gets
    // worse. Labels only: it adds, drops or softens no warning. Its look shows while the Flight instruments are on.
    var warningQueue by remember { mutableStateOf(com.dronesurvey.core.WarningQueueState()) }
    val queueStep = if (settings.cockpit) com.dronesurvey.core.WarningQueue.step(warningQueue, sorted, airNow) else null
    SideEffect { if (queueStep != null && queueStep.state !== warningQueue) warningQueue = queueStep.state }
    if (queueStep != null) WarningAnnouncer(queueStep.announce)
    val warningMeta: ((Warning) -> String?)? = if (queueStep == null) null else ({ w -> queueStep.items.firstOrNull { it.warning.key == w.key }?.let { warningMetaLine(it, airNow) } })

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
        val d = com.dronesurvey.core.GimbalLimits.clamp(deg, up); lastPitch = d; app.scan.assumedPitchDeg = d; app.companion.mainActed(); source.setGimbalPitch(d, toast)
    }
    val pitchNow = t.gimbalPitchDeg ?: lastPitch
    // the shutter: a photo, or video start / stop, and a running Timed shot series stops (the rail's button and a game controller's A)
    fun pressShutter() {
        val photo = t.cameraMode == CameraMode.PHOTO
        app.companion.mainActed()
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
    // a Bluetooth game controller (core/Gamepad.kt): the same camera and gimbal buttons as the rail, nothing that flies
    val onPad by rememberUpdatedState { a: com.dronesurvey.core.PadAction ->
        if (!t.connected) toast("Connect the drone to use the controller's camera buttons.")
        else when (a) {
            com.dronesurvey.core.PadAction.SHUTTER -> pressShutter()
            com.dronesurvey.core.PadAction.MODE -> if (!t.recording && !t.shootingTimed) {
                app.companion.mainActed(); source.setCameraMode(if (t.cameraMode == CameraMode.PHOTO) CameraMode.VIDEO else CameraMode.PHOTO, toast)
            }
            com.dronesurvey.core.PadAction.TILT_UP -> pitchTo(pitchNow + 10)
            com.dronesurvey.core.PadAction.TILT_DOWN -> pitchTo(pitchNow - 10)
            com.dronesurvey.core.PadAction.LEVEL -> pitchTo(0.0)
            com.dronesurvey.core.PadAction.STRAIGHT_DOWN -> pitchTo(-90.0)
            com.dronesurvey.core.PadAction.ZOOM_IN, com.dronesurvey.core.PadAction.ZOOM_OUT -> if (cam.linked)
                com.dronesurvey.core.Gamepad.zoomStep(com.dronesurvey.core.ZoomFlow.factor(cam), a == com.dronesurvey.core.PadAction.ZOOM_IN)
                    ?.let { z -> app.companion.mainActed(); source.setCameraSetting(CamKey.ZOOM, z, toast) }
        }
        Unit
    }
    LaunchedEffect(app) { app.gamepad.collect { onPad(it) } }
    // the tilt scale keeps the last connected aircraft's range while there is no live data (frame 10)
    var lastUpLimit by remember { mutableStateOf(0.0) }
    SideEffect { if (t.connected) lastUpLimit = t.gimbalUpLimitDeg }
    // the camera settings sheet's first tab: the EV tile opens it on Exposure
    var cameraTab by remember { mutableStateOf(0) }

    // a stray back press mustn't close the app mid-flight; with a panel open, back closes the panel
    val inClean = settings.videoView == com.dronesurvey.core.VideoView.CLEAN.name
    BackHandler(enabled = t.flying || sheet != Sheet.NONE || confirm != null || unlockZone != null || fieldTap != com.dronesurvey.app.fork.FieldTap.NONE || inClean || scopeOn) {
        when {
            // the field builder tapping points on the map: back stops tapping and shows its panel again
            fieldTap != com.dronesurvey.app.fork.FieldTap.NONE && confirm == null -> app.fieldMissions.stopTapping()
            unlockZone != null && confirm == null -> { unlockZone = null; unlockError = null }
            confirm != null -> confirm = null
            sheet != Sheet.NONE && (sheet != Sheet.SAFETY || settings.safetyAcknowledged) -> sheet = Sheet.NONE
            scopeOn -> scopeOn = false
            // back leaves Clean view for Standard (a view change sends nothing to the drone)
            inClean -> app.settings.update { it.copy(videoView = com.dronesurvey.core.VideoView.STANDARD.name) }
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

    // ---- pack 07: which view is shown, the clean view's first-time explanation, and the Missions entry ----
    val view = com.dronesurvey.core.VideoView.of(settings.videoView)
    val clean = view == com.dronesurvey.core.VideoView.CLEAN
    // the overlay cards, the Note button and the histogram belong to the Details view; the plain camera view is the picture
    val details = view == com.dronesurvey.core.VideoView.DETAILS
    var cleanExplainOpen by remember { mutableStateOf(false) }
    // switching views is drawing only: nothing is written to the drone or its camera
    fun pickView(v: com.dronesurvey.core.VideoView) {
        scopeOn = false
        if (v == com.dronesurvey.core.VideoView.CLEAN && !settings.cleanExplained) { cleanExplainOpen = true; return }
        if (v == com.dronesurvey.core.VideoView.CLEAN) mapMain = false
        app.settings.update { it.copy(videoView = v.name) }
    }
    // Missions in the top bar opens the Missions sheet (pack 07 frame 17; also Menu > Missions > Open mission); a second tap, or a
    // tap while the builder or a leg review is open, closes it
    val missionSheets = setOf(Sheet.MISSION, Sheet.BUILDER, Sheet.LEG)
    val onMissions: () -> Unit = { if (confirm == null) { app.missions.clearMessage(); sheet = if (sheet in missionSheets) Sheet.NONE else Sheet.MISSION } }
    // Stop return home and Stop landing are immediate taps (pack 07 frames 08, 09): they only stop a movement, and a hold
    // would delay that. Everything that starts a movement still needs its one-second hold.
    var stopSending by remember { mutableStateOf(false) }
    // what became of the last flight command (core/CommandFeedback.kt): words under its button while the Flight instruments
    // are on. It only watches commands these buttons already send; it sends, retries and delays nothing
    var cmdFeedback by remember { mutableStateOf<com.dronesurvey.core.CommandFeedback?>(null) }
    LaunchedEffect(cmdFeedback != null) {
        while (cmdFeedback != null) {
            cmdFeedback = com.dronesurvey.core.CommandFeedbacks.update(cmdFeedback, app.telemetry.value, android.os.SystemClock.elapsedRealtime())
            delay(250)
        }
    }
    fun stopNow(action: FlightAction) {
        val c = FlightSafety.check(action, t)
        if (!c.allowed) { toast(c.reason); return }
        if (stopSending) return
        stopSending = true
        app.companion.mainActed()
        cmdFeedback = com.dronesurvey.core.CommandFeedbacks.sent(action, t, android.os.SystemClock.elapsedRealtime())
        source.perform(action) { e ->
            scope.launch {
                cmdFeedback = com.dronesurvey.core.CommandFeedbacks.result(cmdFeedback, action, e, android.os.SystemClock.elapsedRealtime())
                stopSending = false
                toast(e?.let { "${action.label} failed: $it" } ?: "${action.label}: sent" + if (settings.demo) " to the demo drone" else "")
            }
        }
    }

    // ---- remote handoff (frames 10-13, 49): read from what the app already watches; nothing here asks Android by itself ----
    val hasVideo = DjiSupport.available && source.hasLiveVideo
    var handoffEpisode by remember { mutableStateOf(false) }
    var remoteAskedAt by remember { mutableStateOf<Long?>(null) }
    var retryTick by remember { mutableStateOf(0) }
    var handoffDismissed by remember { mutableStateOf<HandoffStep?>(null) }
    var restoredAt by remember { mutableStateOf<Long?>(null) }
    val handingBack = !t.connected && (remoteBusy || remoteNeedsPermission || handoff != null)
    LaunchedEffect(handingBack) { if (handingBack) { handoffEpisode = true; restoredAt = null } }
    LaunchedEffect(remoteAskedAt) { if (remoteAskedAt != null) { delay(4000); retryTick++ } }
    val askedLongAgo = retryTick >= 0 && remoteAskedAt?.let { android.os.SystemClock.elapsedRealtime() - it >= 4000 } == true
    // a permission result alone is never "Picture back": current flight data, and a decoded frame where this build has video
    val dataBack = t.connected && t.stateFresh
    val pictureBack = dataBack && (videoSeen || !hasVideo)
    val handoffStep: HandoffStep? = when {
        !t.connected && remoteBusy -> HandoffStep.RELEASE
        !t.connected && remoteNeedsPermission -> if (askedLongAgo) HandoffStep.RETRY else HandoffStep.ALLOW
        !t.connected && handoff != null -> HandoffStep.RECONNECTING
        handoffEpisode && t.connected && !pictureBack -> HandoffStep.RECONNECTING
        handoffEpisode && pictureBack -> HandoffStep.RESTORED
        else -> null
    }
    LaunchedEffect(handoffStep == HandoffStep.RESTORED) {
        if (handoffStep == HandoffStep.RESTORED) { restoredAt = android.os.SystemClock.elapsedRealtime(); remoteAskedAt = null; delay(6000); handoffEpisode = false; handoffDismissed = null }
    }
    LaunchedEffect(t.connected) { if (t.connected) remoteAskedAt = null }
    val useRemote: () -> Unit = { remoteAskedAt = android.os.SystemClock.elapsedRealtime(); source.requestRemote() }

    // ---- the synthetic view (Video view: Synthetic, docs/SYNTHETIC_VIEW.md): the ground, the open mission's power lines, its
    // route and home drawn from map data in the camera's perspective, for when the video shows nothing (fog). Drawing only. ----
    val synthOn = view == com.dronesurvey.core.VideoView.SYNTHETIC
    val synthTerrain by app.synthTerrain.terrain.collectAsState()
    val synthKey = if (synthOn) t.position?.takeIf { it.valid }?.let { "%.3f,%.3f".format(java.util.Locale.ROOT, it.lat, it.lon) } else null
    // heights round the drone: sampled when it moves on, and tried again every 20 s while some are still missing
    LaunchedEffect(synthKey) {
        if (synthKey != null) while (true) { app.telemetry.value.position?.let { app.synthTerrain.update(it) }; delay(20_000) }
    }
    val synthHome = t.home?.takeIf { it.valid }
    // the takeoff's height from the same tiles as the grids (so they agree), else the lidar point lookup, plus any deck height
    val synthTakeoffMsl = synthHome?.let { h -> (app.synthTerrain.heightAt(h) ?: homeGround)?.let { it + settings.map.takeoffAboveGroundM } }
    val synthMission = missionOpen?.mission
    val synthFrame = if (synthOn && arPose != null) remember(arPose, fov, synthTerrain, synthTakeoffMsl, synthMission, t.velN, t.velE, t.velD, synthHome) {
        com.dronesurvey.core.SyntheticView.frame(com.dronesurvey.core.SyntheticInput(arPose, fov, synthTakeoffMsl, synthTerrain,
            t.velN, t.velE, -t.velD, synthHome, synthMission?.powerLines.orEmpty(), synthMission?.route?.map { it.position to it.altM }.orEmpty()))
    } else null
    val cycleSynthOpacity: () -> Unit = {
        app.settings.update { s ->
            val steps = com.dronesurvey.app.data.SYNTH_OPACITY
            s.copy(syntheticOpacity = steps[(steps.indexOf(s.syntheticOpacity) + 1) % steps.size])
        }
    }

    // the screen's size, for the full-screen map's open part (viewPadding)
    var rootSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val rootW = with(androidx.compose.ui.platform.LocalDensity.current) { rootSize.width.toDp() }
    val edges = cockpitEdges(rootW)
    // the obstacle card keeps its room whether or not a warning is up, so nothing under a finger moves when one comes
    val insetMax = if (obstacleCardShown(settings.obstacles3d, t)) Cockpit.INSET_H_LOW else Cockpit.INSET_H
    val surveyPaneW = (rootW - edges.cutLeft - edges.cutRight).coerceAtLeast(0.dp) * Cockpit.SURVEY_PANEL
    var viewOpen by remember { mutableStateOf(false) }
    // the tilt keys, zoom choices and camera settings: open until they've been left alone for a while
    var adjustOpen by remember { mutableStateOf(false) }
    var adjustUse by remember { mutableStateOf(0) }
    LaunchedEffect(adjustOpen, adjustUse) { if (adjustOpen) { delay(ADJUST_MS); adjustOpen = false } }
    LaunchedEffect(sheet, confirm != null, mapMain, clean, lowBattery?.kind, showAllWarnings) { viewOpen = false; adjustOpen = false }
    // the Survey view's right side (live camera and the mission) gives its room to any panel; the menu drawer lies over it
    val surveyPane = mapMain && !clean && (sheet == Sheet.NONE || sheet == Sheet.MENU) && confirm == null && unlockZone == null && !showAllWarnings &&
        !cleanExplainOpen && lowBattery == null && (handoffStep == null || handoffDismissed == handoffStep) &&
        storageProblem.let { it == null || storageDismissed == it.sinceMs } && FlyZones.nextToAcknowledge(zv, ackedZones) == null
    // the one Stop slot: what is running now, in the order automation, landing, return home
    val stopKind = com.dronesurvey.core.StopSlots.of(sticksView.stopShown, quick.active, t.landing, t.goingHome, t.connected)
    // also between the legs of a one-tap mission, where its Stop shows and nothing moves yet
    NoKeyboardWhile(quick.active) { toast("No typing while the mission runs: the keyboard would cover its stop button.") }
    val onStopSlot: () -> Unit = {
        when (stopKind) {
            com.dronesurvey.core.StopKind.AUTOMATION -> {
                if (quick.active) app.quickStart.stop()
                if (sticksView.stopShown || !quick.active) app.sticks.stop()
            }
            com.dronesurvey.core.StopKind.LANDING -> stopNow(FlightAction.CANCEL_LANDING)
            com.dronesurvey.core.StopKind.RETURN -> stopNow(FlightAction.CANCEL_RETURN_HOME)
            null -> Unit
        }
    }
    BackHandler(enabled = viewOpen || adjustOpen) { if (viewOpen) viewOpen = false else adjustOpen = false }
    Box(Modifier.fillMaxSize().background(p.base).onSizeChanged { rootSize = it }) {
        // ---- the two views: one full screen, the other as the corner preview in the flight column ----
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val col = cockpitColumn(maxHeight, flightActionCount(t, switching) + (if (mapMain && flightActionCount(t, switching) <= 2) 1 else 0), insetMax)
            val paneW = (maxWidth - edges.cutLeft - edges.cutRight) * Cockpit.SURVEY_PANEL
            // in Clean the preview is hidden (drawn at zero alpha, border included) but stays alive, so nothing restarts
            val previewMod = (if (surveyPane) Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.displayCutout)
                    // the zoom and shutter stand beside the picture, never on its own tap area
                    .padding(end = edges.right + Cockpit.KEYS_W + 6.dp, top = Cockpit.STATUS_H + 6.dp).size((paneW - edges.right - Cockpit.KEYS_W - 14.dp).coerceAtLeast(Cockpit.HIT), surveyVideoH(maxHeight))
                else Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.displayCutout).padding(start = edges.left, bottom = Cockpit.TELEMETRY_H + Cockpit.GAP)
                    .size(Cockpit.INSET_W, col.insetH))
                .graphicsLayer { alpha = if (clean) 0f else 1f }.clip(RoundedCornerShape(8.dp))
            if (surveyPane) Box(Modifier.align(Alignment.CenterEnd).zIndex(1f).fillMaxHeight().width(paneW + edges.cutRight).background(p.base).swallowTaps())
            // Both views stay alive; only their size and stacking change when swapped, so the map and video don't restart.
            Box((if (mapMain) Modifier.fillMaxSize() else previewMod).zIndex(if (mapMain) 0f else 2f)) {
                MapPanel(Modifier.fillMaxSize(), settings.map, t, footprint, track, kmlFiles, viewCone = viewCone,
                    tfrs = tfrSaved?.value.orEmpty(), planes = planesNow,
                    otherDrones = dronesNow, trafficRings = airContacts.associate { it.key to it.colorHex },
                    viewPadding = if (mapMain) arArea?.let { a ->
                        val box = { r: androidx.compose.ui.geometry.Rect -> com.dronesurvey.core.ArLabels.Box(r.left, r.top, r.right, r.bottom) }
                        com.dronesurvey.core.ArLabels.sidePadding(rootSize.width.toFloat(), rootSize.height.toFloat(), box(a), arKeep.values.map(box)).toList()
                    } else null,
                    onUserMovedMap = { if (settings.map.follow) app.settings.update { it.copy(map = it.map.copy(follow = false)) } }, interactive = mapMain,
                    lastKnown = if (switching) lastPos else null, lastKnownYaw = lastYaw,
                    target = target?.second ?: scanTarget?.position, onPinTapped = { name, pos -> target = name to pos },
                    zones = zv.zones, onZoneTapped = { id, part -> if (confirm == null) { zoneSel = id to part; sheet = Sheet.ZONE_DETAIL } },
                    selectedZone = zoneSel, focus = mapFocus, phoneMaps = phoneMaps,
                    phone = phoneFix?.position, phoneAccuracyM = phoneFix?.accuracyM,
                    onLongPress = { ll -> app.kml.addSpot(ll, "dropped on the map" + if (settings.demo) " (demo)" else ""); toast("Pin added to My spots.") },
                    airports = airportsNear, radio = ov.radio,
                    onAirportTapped = { id -> if (confirm == null) { airportSel = id; sheet = Sheet.AIRPORT } },
                    scan = surveyMapData(app, scanMap),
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
                if (!mapMain && !clean) ThumbFrame(if (switching || !t.connected) "Last map" else "Map", "pip-map", "Show the map full screen") { mapMain = true }
            }
            Box((if (mapMain) previewMod else Modifier.fillMaxSize()).zIndex(if (mapMain) 2f else 0f).background(p.base), contentAlignment = Alignment.Center) {
                VideoArea(t, status, source.hasLiveVideo, videoAspect, { w, h -> videoAspect = w.toFloat() / h; videoSeen = true }, arPose, fov, if (zoomNow != null) (if (settings.arKml) pins else emptyList()) + poiPins + listOfNotNull(scanPin, com.dronesurvey.core.ArPins.homePin(t)) else emptyList(),
                    settings.arPins, settings.arMaxRangeM, settings.demo, switching, small = mapMain, target = target?.second, videoSeen = videoSeen,
                    grid = settings.cameraGrid, airportPins = airportPins + trafficPins, zoneLines = zoneLines,
                    view = view,
                    hudTop = Cockpit.STATUS_H + (if (sorted.isNotEmpty()) Cockpit.WARN_BAND else 6.dp),
                    tiltDeg = t.gimbalPitchDeg, tiltReported = t.gimbalPitchReported, aglM = groundPose?.heightM,
                    onPinTap = { pin ->
                        if (confirm == null && com.dronesurvey.core.Airports.isAirportPin(pin)) { airportSel = pin.id; sheet = Sheet.AIRPORT }
                        else if (confirm == null && com.dronesurvey.core.AirTraffic.isTrafficPin(pin)) sheet = if (com.dronesurvey.core.AirTraffic.isDronePin(pin)) Sheet.REMOTE_ID else Sheet.TRAFFIC
                    },
                    onZoneTap = { id, part -> if (confirm == null) { zoneSel = id to part; sheet = Sheet.ZONE_DETAIL } },
                    viewCrop = cam.zoom.crop,
                    synth = synthFrame, synthOn = synthOn, synthOpacity = settings.syntheticOpacity, tiltKnown = t.gimbalPitchDeg != null,
                    onSynthOpacity = cycleSynthOpacity,
                    keepOut = arKeep.values, labelArea = arArea,
                    spots = if (settings.spotting) sightings else emptyList(),
                    onHoldAt = { x, y ->
                        if (confirm == null) locateAndPin(app, scope, t, groundPose, shown.stateFresh, fov, zoomNow != null, x, y, homeGround,
                            settings.map.takeoffAboveGroundM, settings.demo, toast)
                    })
                PhotoFlash(Modifier.matchParentSize(), flash)
                // under the open menu drawer the thumbnail takes no taps
                if (mapMain && !clean && !(surveyPane && sheet == Sheet.MENU)) ThumbFrame("Camera", "pip-video", "Show the video full screen") { mapMain = false }
            }
        }

        // demo mode: a yellow edge round the whole screen, so a pretend flight never looks like a real one (pack 01 frame 8)
        if (settings.demo) Box(Modifier.fillMaxSize().zIndex(5.5f).border(3.dp, p.demo))

        if (!clean) CockpitBands(Modifier.zIndex(4.5f))
        // ---- everything drawn over the views keeps clear of the camera cutout ----
        BoxWithConstraints(Modifier.fillMaxSize().zIndex(5f).windowInsetsPadding(WindowInsets.displayCutout).testTag("flight-overlays")) {
            val screenH = maxHeight
            ViewCoverArea(if (mapMain) null else arArea)   // at most half the open camera view covered (ViewCoverUi.kt)
            val banner = sorted.firstOrNull()
            val warn = banner != null
            val sp = storageProblem
            val storagePanel = sp != null && storageDismissed != sp.sinceMs && confirm == null && sheet == Sheet.NONE && !showAllWarnings
            val zoneNotice = FlyZones.nextToAcknowledge(zv, ackedZones)
            // ---- where things go (ui/CockpitHost.kt), measured from the edges they belong to ----
            val centreTop = Cockpit.STATUS_H + if (warn) Cockpit.WARN_BAND else 6.dp    // 54, or 98 with a warning
            val centreBottom = maxHeight - Cockpit.TELEMETRY_H - 6.dp                                     // 296 on the test phone
            val railOff = mapMain || showAllWarnings && confirm == null || railFolds(sheet, confirm != null)
            val paneW = maxWidth * Cockpit.SURVEY_PANEL
            val centreLeft = edges.left + (if (surveyPane) Cockpit.ACTION_W else Cockpit.INSET_W) + 8.dp
            val centreEnd = if (surveyPane) paneW + 6.dp else if (railOff) edges.right else edges.right + Cockpit.RAIL_W + 8.dp
            val centreW = maxWidth - centreLeft - centreEnd
            val col = cockpitColumn(maxHeight, flightActionCount(t, switching) + (if (mapMain && flightActionCount(t, switching) <= 2) 1 else 0), insetMax)
            // in Survey view the heading tape sits at the top of the centre, so the notices start under it
            val tapeShift = if (view.survey && !mapMain) 40.dp else 0.dp
            val handoffShown = handoffStep != null && handoffDismissed != handoffStep && confirm == null && sheet == Sheet.NONE && !showAllWarnings &&
                zoneNotice == null && unlockZone == null && !cleanExplainOpen
            // the survey strip gives way to every centre panel (zone notice, unlock, warnings, confirm, storage, handoff)
            val stripAllowed = confirm == null && unlockZone == null && !showAllWarnings && !storagePanel && zoneNotice == null && !handoffShown && !cleanExplainOpen
            val centreFree = stripAllowed && sheet == Sheet.NONE

            // ---- Clean view: a tap on the bare picture's left half goes to Standard, right half to Survey (under every control) ----
            if (clean) CleanExitLayer(Modifier.fillMaxSize(), onStandard = { pickView(com.dronesurvey.core.VideoView.STANDARD) },
                onSurvey = { pickView(com.dronesurvey.core.VideoView.SURVEY) })

            if (!clean) CockpitStatus(shown, status, settings.demo, handoff, returnGauge,
                if (details && shown.stateFresh && cam.linked) capacity(cam, t.cameraMode == CameraMode.PHOTO) else null, sheet == Sheet.MENU, edges.left, edges.right,
                onDetails = {
                    if (sheet == Sheet.FLIGHT_DETAILS) sheet = Sheet.NONE
                    else if (centreFree && lowBattery == null && !legStopShown && !scanGuiding) sheet = Sheet.FLIGHT_DETAILS
                }) {
                // a confirm panel stays on top; Menu waits until it is closed
                if (confirm == null) sheet = if (sheet == Sheet.MENU) Sheet.NONE else Sheet.MENU
            }
            // the top warning in one line; a tap lists every warning on its own row, with its action and Accept as 48 dp buttons
            if (banner != null) WarningPill(banner.text, banner.severity, warningMore(sorted.drop(1), warningAction(banner)?.first, showAllWarnings), showAllWarnings,
                Modifier.padding(start = edges.left + Cockpit.ACTION_W + 8.dp, top = Cockpit.STATUS_H + 1.dp, end = if (surveyPane) paneW + 6.dp else if (railOff) edges.right else edges.right + Cockpit.RAIL_W + 8.dp)
                    .align(if (surveyPane) Alignment.TopStart else Alignment.TopCenter).zIndex(2f).arKeepOut(arKeep)) { showAllWarnings = !showAllWarnings }
            // Clean keeps the battery with its return mark, REC and LIVE in sight
            if (clean) CleanStatus(shown, returnGauge, liveState.streaming, Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = edges.right))
            // ---- flight column (left): Land / Return home, or Take off; a third control when it's needed ----
            // with the Flight instruments on, a button's second line says what became of its last command (sent, accepted,
            // refused, no answer, not seen), only while the button still sends that command; the buttons, holds and places
            // are unchanged
            fun fbLine(button: FlightAction, usual: String): String =
                if (settings.cockpit) com.dronesurvey.core.CommandFeedbacks.line(cmdFeedback, button) ?: usual else usual
            val actionH = Cockpit.HIT
            Column(Modifier.padding(start = edges.left, top = Cockpit.STATUS_H + Cockpit.GAP), verticalArrangement = Arrangement.spacedBy(Cockpit.GAP)) {
                val noData = switching || !t.connected || !t.stateFresh
                when {
                    // no live flight data (switching back from DJI Fly, or the flight controller hasn't reported): nothing is offered
                    noData && (switching || t.connected) -> {
                        ActionButton("Land", "Unavailable", DsIcons.Land, actionH, enabled = false) {}
                        ActionButton("Return home", "Unavailable", DsIcons.Home, actionH, enabled = false) {}
                    }
                    !t.flying -> {
                        ActionButton("Take off", if (t.connected) fbLine(FlightAction.TAKEOFF, "Hold 1 s") else "Unavailable", DsIcons.Takeoff, actionH, enabled = t.connected) { ask(FlightAction.TAKEOFF) }
                    }
                    else -> {
                        // what is running is stopped from the Stop slot, so its own button here only says so; while the slot is
                        // taken by something else (automated sticks, or a return that is landing), the stop is here as before
                        if (t.landing && stopKind != com.dronesurvey.core.StopKind.LANDING) ActionButton("Stop landing", fbLine(FlightAction.CANCEL_LANDING, "Tap to stop"), DsIcons.StopSign, actionH, style = ActionStyle.STOP, enabled = !stopSending) { stopNow(FlightAction.CANCEL_LANDING) }
                        else if (t.landing) ActionButton("Land", "Landing now", DsIcons.Land, actionH, enabled = false) {}
                        else ActionButton("Land", fbLine(FlightAction.LAND, "Hold 1 s"), DsIcons.Land, actionH) { ask(FlightAction.LAND) }
                        if (t.goingHome && stopKind != com.dronesurvey.core.StopKind.RETURN) ActionButton("Stop return home", fbLine(FlightAction.CANCEL_RETURN_HOME, "Tap to stop"), DsIcons.StopSign, actionH, style = ActionStyle.STOP, enabled = !stopSending) { stopNow(FlightAction.CANCEL_RETURN_HOME) }
                        else if (t.goingHome) ActionButton("Return home", "Returning now", DsIcons.Home, actionH, enabled = false) {}
                        else ActionButton("Return home", fbLine(FlightAction.RETURN_HOME, "Hold 1 s"), DsIcons.Home, actionH) { ask(FlightAction.RETURN_HOME) }
                        if (t.landingConfirmationNeeded) ActionButton("Confirm landing", "Hold 1 s", DsIcons.Check, actionH, style = ActionStyle.CONFIRM) { ask(FlightAction.CONFIRM_LANDING) }
                    }
                }

                // on the big map: one tap for lidar, and the layers panel, above the corner preview (frame 06); they give way to the preview
                if (surveyPane || mapMain && !clean && flightActionCount(t, switching) <= 2) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val lidarOn = settings.map.lidarOn.isNotEmpty()
                    MapToggle(DsIcons.Terrain, if (lidarOn) "Lidar" else "Lidar", lidarOn, if (lidarOn) "Turn lidar layers off" else "Turn on lidar hillshade") {
                        if (confirm == null) app.settings.update { it.copy(map = it.map.copy(lidarOn = if (lidarOn) emptyMap() else mapOf("lidar:multi" to 0.6f))) }
                    }
                    MapToggle(DsIcons.Layers, "Layers", sheet == Sheet.LAYERS, "Open map layers") { if (confirm == null) sheet = if (sheet == Sheet.LAYERS) Sheet.NONE else Sheet.LAYERS }
                }
            }

            if (!clean) {
                // ---- camera rail (right): tilt and zoom readings open the adjust keys beside it ----
                val on = t.connected
                if (!railOff && !viewOpen) CameraRail(t, cam, shown.stateFresh, if (on && shown.stateFresh) t.gimbalPitchDeg else null, if (on) t.gimbalUpLimitDeg else lastUpLimit, adjustOpen,
                    Modifier.align(Alignment.TopEnd).padding(end = edges.right, top = Cockpit.STATUS_H + 6.dp).arKeepOut(arKeep), centreBottom - Cockpit.STATUS_H - 6.dp,
                    onAdjust = { if (confirm == null) adjustOpen = !adjustOpen },
                    onMode = { app.companion.mainActed(); source.setCameraMode(if (t.cameraMode == CameraMode.PHOTO) CameraMode.VIDEO else CameraMode.PHOTO, toast) },
                    onShutter = { pressShutter() },
                    onExposure = { if (confirm == null) { cameraTab = 2; sheet = if (sheet == Sheet.CAMERA) Sheet.NONE else Sheet.CAMERA } })
                // on the map too, the zoom in use and the shutter stay on screen, beside the live picture: the same keys
                if (surveyPane && sheet == Sheet.NONE && !viewOpen) CockpitText {
                    Column(Modifier.align(Alignment.TopEnd).padding(end = edges.right, top = Cockpit.STATUS_H + 6.dp).width(Cockpit.KEYS_W)
                        .clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.88f)).testTag("survey-camera-keys")) {
                        val photo = t.cameraMode == CameraMode.PHOTO
                        ZoomNow(cam, on && cam.linked, adjustOpen, Modifier.height(Cockpit.HIT)) { if (confirm == null) adjustOpen = !adjustOpen }
                        RailDivider()
                        RailShutter(photo, t.recording || (photo && t.shootingTimed), on) { pressShutter() }
                    }
                }
                if ((!railOff || surveyPane && sheet == Sheet.NONE) && !viewOpen && adjustOpen) AdjustFlyout(t, cam, videoSeen || settings.demo, on, sheet == Sheet.CAMERA && cameraTab != 2,
                    Modifier.align(Alignment.BottomEnd).padding(end = if (surveyPane) paneW + 6.dp else edges.right + Cockpit.RAIL_W + 8.dp, bottom = Cockpit.TELEMETRY_H + 6.dp).zIndex(2f).arKeepOut(arKeep),
                    onTilt = { adjustUse++; pitchTo(when (it) { TiltStep.UP -> pitchNow + 10; TiltStep.LEVEL -> 0.0; TiltStep.DOWN -> pitchNow - 10; TiltStep.NADIR -> -90.0 }) },
                    onZoom = { z -> adjustUse++; app.companion.mainActed(); source.setCameraSetting(CamKey.ZOOM, z, toast) },
                    onCamera = { if (confirm == null) { adjustOpen = false; cameraTab = 0; sheet = if (sheet == Sheet.CAMERA) Sheet.NONE else Sheet.CAMERA } },
                    onClose = { adjustOpen = false })

                // ---- bottom strip: Stop, the five readings, which view ----
                TelemetryStrip(shown, { StopSlot(stopSlotState(stopKind, sticksView, quick, stopSending), Modifier, onStopSlot) },
                    { ViewSelector(if (mapMain) "Survey" else if (scopeOn) "SVS" else if (view == com.dronesurvey.core.VideoView.SYNTHETIC) "Fog" else if (details) "Details" else "Camera",
                        if (mapMain) FlightIcons.Map else DsIcons.Camera, mapMain, viewOpen, Modifier) { if (confirm == null) viewOpen = !viewOpen } },
                    edges.left, edges.right, Modifier.align(Alignment.BottomStart))
                if (viewOpen) ViewChoices(viewChoices(view, mapMain, scopeOn,
                    onMap = { viewOpen = false; scopeOn = false; mapMain = true },
                    // Clean explains itself first and leaves the map only once that is answered
                    onPick = { v -> viewOpen = false; if (v != com.dronesurvey.core.VideoView.CLEAN) mapMain = false; pickView(v) },
                    onScope = {
                        viewOpen = false
                        if (scopeOn) scopeOn = false
                        else if (centreFree && !legStopShown && !scanGuiding && lowBattery == null && !t.landing && !t.goingHome && !t.landingConfirmationNeeded) {
                            pickView(com.dronesurvey.core.VideoView.STANDARD); mapMain = false; scopeOn = true
                        } else toast("Finish the current action before opening SVS.")
                    }), Modifier.align(Alignment.BottomEnd).padding(end = edges.right, bottom = Cockpit.TELEMETRY_H + 6.dp).heightIn(max = centreBottom - Cockpit.STATUS_H - 6.dp).zIndex(3f).arKeepOut(arKeep)) { viewOpen = false }
            } else if (stopKind != null) {
                // Clean: the slot shows, in its usual place, only while there is something to stop
                StopSlot(stopSlotState(stopKind, sticksView, quick, stopSending), Modifier.align(Alignment.BottomStart).padding(start = edges.left, bottom = 5.dp), onStopSlot)
            }
            // ---- missions (pack 07, ui/mission): what the route slot above the flight readings shows. A running leg's bar, the
            // fly-by-hand approach to spot 1, then the route bar (a plain scan keeps its guide card); the strip and chips give way ----
            val tapping = builderOnMap && fieldTap != com.dronesurvey.app.fork.FieldTap.NONE
            val legBar = com.dronesurvey.app.ui.mission.legBarShown(sticksView)
            LaunchedEffect(missionTakeoff.choice) { if (missionTakeoff.choice != com.dronesurvey.core.TakeoffChoice.FLY_TO_FIRST) mui.settledSeen = false }
            val approachShown = missionOpen != null && missionTakeoff.choice == com.dronesurvey.core.TakeoffChoice.FLY_TO_FIRST &&
                (!missionTakeoff.confirmed || !mui.settledSeen) && confirm == null && sheet == Sheet.NONE && !tapping && !legBar && !clean &&
                quick.phase == com.dronesurvey.app.fork.QuickView.Phase.IDLE
            val ss = scanSession
            val guideShown = ss != null && scanGuiding && confirm == null && sheet == Sheet.NONE && !clean && !approachShown
            val quickBar = quick.phase != com.dronesurvey.app.fork.QuickView.Phase.IDLE && confirm == null && sheet == Sheet.NONE && !tapping
            val routeSlotBusy = guideShown || approachShown || (legBar && confirm == null && sheet == Sheet.NONE) || quickBar
            if (surveyPane && sheet == Sheet.NONE) SurveyMissionPanel(app, shown, Modifier.align(Alignment.BottomEnd).width(paneW).padding(end = (edges.right - 8.dp).coerceAtLeast(0.dp), bottom = Cockpit.TELEMETRY_H)
                .heightIn(max = maxHeight - Cockpit.TELEMETRY_H - Cockpit.STATUS_H - 6.dp - surveyVideoH(maxHeight)).arKeepOut(arKeep),
                onStart = { app.missions.clearMessage(); sheet = Sheet.QUICK_START }, onMission = onMissions)
            if (surveyPane && sheet == Sheet.NONE && (missionOpen != null || scanSession != null))
                MapLegend(Modifier.align(Alignment.BottomStart).padding(start = edges.left, bottom = Cockpit.TELEMETRY_H + 6.dp).widthIn(max = Cockpit.ACTION_W))
            // after dragging the big map, one tap puts the drone back in the middle (not under a route card)
            if (mapMain && !clean && !settings.map.follow && t.position != null && centreFree && !routeSlotBusy) {
                DsButton("Re-center", DsIcons.Center, Modifier.align(Alignment.BottomEnd).padding(end = centreEnd, bottom = maxHeight - centreBottom), width = 150.dp) {
                    app.settings.update { it.copy(map = it.map.copy(follow = true)) }
                    zoneSel = null
                }
            }

            // ---- survey readings (frame 02): read-only, lower centre; a running route owns that space instead ----
            val scopeVisible = scopeOn && centreFree && !routeSlotBusy && !mapMain && !clean && !t.landing &&
                !t.goingHome && !t.landingConfirmationNeeded && lowBattery == null && !legStopShown && !tapping
            LaunchedEffect(mapMain, routeSlotBusy, t.landing, t.goingHome, lowBattery != null) {
                if (mapMain || routeSlotBusy || t.landing || t.goingHome || lowBattery != null) scopeOn=false
            }
            if (scopeVisible) {
                val room = centreBottom - centreTop - (if (settings.demo) 32.dp else 0.dp)
                WoodlandDash(app, shown, settings.demo, Modifier.align(Alignment.BottomStart)
                    .padding(start=centreLeft, bottom=maxHeight-centreBottom).width(centreW), room.coerceAtLeast(0.dp),
                    onMap = { scopeOn=false; mapMain=true; sheet=Sheet.LAYERS },
                    onSave = { pt, label ->
                        if (com.dronesurvey.core.AirReadings.of(app.telemetry.value, app.telemetryAgeMs())?.position != null) {
                            app.kml.clearMessage()
                            val saving = app.kml.addSpot(pt, label)
                            scope.launch { saving.join(); toast(app.kml.message.value) }
                        }
                    })
            }
            val stripShown = !scopeVisible && !t.landing && !t.goingHome && (view == com.dronesurvey.core.VideoView.SURVEY || settings.surveyStrip) && centreFree && !clean && !routeSlotBusy
            // Full survey mode's guide card (GuideUi.kt) sits above the strip, or alone in its place
            val surveyGuideShown = app.surveyMode.guide.collectAsState().value != null && !scopeVisible && !t.landing && !t.goingHome && centreFree && !clean && !routeSlotBusy
            // a mission open and nothing flying it: one tap to the Start mission card (it gives way to the scope, the strip and the survey guide)
            val quickChip = !surveyPane && missionOpen != null && !missionRunning && ss == null && !routeSlotBusy && !sticksView.active && confirm == null && sheet == Sheet.NONE &&
                !tapping && !clean && centreFree && !scopeVisible && !stripShown && !surveyGuideShown && !t.landing && !t.goingHome
            if (stripShown || surveyGuideShown) {
                Box(Modifier.align(Alignment.BottomStart).padding(start = centreLeft, bottom = maxHeight - centreBottom).width(centreW).arKeepOut(arKeep).coverAlways(), contentAlignment = Alignment.BottomCenter) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        // shown, not t: the watchdog marks state stale when reports stop arriving, so a dropped link never stays green
                        if (surveyGuideShown) GuideCard(app, shown, Modifier.widthIn(max = 520.dp))
                        if (stripShown) SurveyStrip(t, app::telemetryAgeMs, app.survey.ground, liveClip, settings.surveySave, Modifier.widthIn(max = 520.dp).fillMaxWidth())
                    }
                }
            }

            // a return or landing in progress says so in the lower centre (frame 09), beside its Stop in the flight column
            if ((t.goingHome || t.landing) && t.connected && centreFree && !clean && !stripShown && !routeSlotBusy) {
                Box(Modifier.align(Alignment.BottomStart).padding(start = centreLeft, bottom = maxHeight - centreBottom).width(centreW), contentAlignment = Alignment.BottomCenter) {
                    Row(Modifier.height(40.dp).arKeepOut(arKeep).clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.94f)).border(1.5.dp, p.border, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp).testTag("progress-chip").coverAlways(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(if (t.goingHome) DsIcons.Home else DsIcons.Land, null, Modifier.size(20.dp), tint = p.text)
                        Text(if (t.goingHome) "Returning home" + (t.distanceFromHomeM?.let { " · " + Units.distance(it) } ?: "")
                            else "Landing" + (t.heightM?.let { " · " + Units.ft(it) + " up" } ?: ""),
                            color = p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }

            // the picked pin: direction from the drone's nose, name and distance; tap to clear (shown when no panel is open)
            val tg = target
            // hidden while the guide card shows: it would sit on top of it and repeat its distance and direction
            if (tg != null && centreFree && !clean && !scopeVisible && !surveyGuideShown) {
                // distance from the drone, or from the phone when no drone is linked
                val fromPhone = t.position == null && phoneFix != null
                val pos = t.position ?: phoneFix?.position
                Box(Modifier.padding(start = centreLeft, top = centreTop + tapeShift + Pack07.TOAST_H + 6.dp).width(centreW), contentAlignment = Alignment.TopCenter) {
                    Row(Modifier.height(36.dp).clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.92f))
                        .border(1.5.dp, p.accent, RoundedCornerShape(6.dp)).clickable { target = null }.coverAlways().semantics { contentDescription = "Target ${tg.first}, tap to clear" }
                        .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val yaw = if (fromPhone) null else t.aircraftYawDeg
                        if (pos != null && yaw != null) Icon(DsIcons.Drone, null, Modifier.size(18.dp).rotate(Geo.norm180(Geo.bearingDeg(pos, tg.second) - yaw).toFloat()), tint = p.accent)
                        Text(tg.first.take(24), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(if (pos != null) Units.distance(Geo.distanceM(pos, tg.second)) + " · " + "%03.0f°".format(Geo.norm360(Geo.bearingDeg(pos, tg.second))) + (if (fromPhone) " from you" else "") else "no position yet",
                            color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Icon(DsIcons.Close, null, Modifier.size(16.dp), tint = p.secondary)
                    }
                }
            }

            // Clean has no top strip with its DEMO tag, so the label stands in for it
            if (settings.demo && clean) {
                Box(Modifier.align(Alignment.TopEnd).padding(end = edges.right, top = centreTop)
                    .arKeepOut(arKeep).coverAlways().clip(RoundedCornerShape(6.dp)).background(p.demo).padding(horizontal = 10.dp, vertical = 5.dp)) {
                    ChromeFont { Text("DEMO / SIMULATED FLIGHT", color = p.onLight, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
                }
            }

            // the drone's own low-battery return home (read only): its countdown, then Cancel return home through the flight
            // column's Stop return home path; at the top of the centre, clear of Return home, Stop, Land and the battery
            val lb = lowBattery
            if (lb != null && confirm == null) Box(Modifier.padding(start = centreLeft, top = centreTop).width(centreW), contentAlignment = Alignment.TopCenter) {
                com.dronesurvey.app.fork.LowBatteryBanner(Modifier.fillMaxWidth().arKeepOut(arKeep), lb, onHide = {
                    lowBatteryHidden = lb.kind; app.noteAccepted("Low-battery panel hidden: ${lb.title}")
                }) { stopNow(FlightAction.CANCEL_RETURN_HOME) }
            }
            LaunchedEffect(lb?.kind) { if (lb != null && confirm == null && sheet != Sheet.SAFETY) sheet = Sheet.NONE }

            // the builder's point editing over the map: what a tap does at the top of the centre, its actions in the route slot
            val routeSlot = Modifier.align(Alignment.BottomStart).padding(start = centreLeft, bottom = maxHeight - centreBottom).width(centreW).arKeepOut(arKeep).coverAlways()
            if (tapping && confirm == null) {
                Box(Modifier.padding(start = centreLeft, top = centreTop).width(centreW), contentAlignment = Alignment.TopStart) {
                    com.dronesurvey.app.ui.mission.FieldTapHint(Modifier, app.fieldMissions, mui)
                }
                com.dronesurvey.app.ui.mission.FieldPointBar(routeSlot, app.fieldMissions, mui, onDone = {})
            }
            // pack 08 frame 29: which battery part the running route is in, as a chip at the top left of the centre (over the map,
            // clear of the flight column, the battery and the route bar); hidden under any sheet, confirmation or low-battery banner
            val partMission = missionOpen?.mission
            val partSpot = ss?.targetSpot?.index
            if (missionRunning && partMission != null && partMission.parts.isNotEmpty() && partSpot != null && lb == null && confirm == null &&
                sheet == Sheet.NONE && !tapping) {
                Box(Modifier.padding(start = centreLeft, top = centreTop).width(centreW), contentAlignment = Alignment.TopStart) {
                    val part = partMission.partOf(partSpot)
                    com.dronesurvey.app.ui.mission.PartChip(part.index, partMission.parts.size,
                        Modifier.clip(RoundedCornerShape(7.dp)).background(p.surface.copy(alpha = 0.9f)).testTag("route-part-chip"))
                }
            }
            LaunchedEffect(tapping) {
                // the points are tapped on the full map, standing still, so they land where they're tapped
                if (tapping) { mapMain = true; app.settings.update { it.copy(map = it.map.copy(follow = false)) } }
                else mui.pendingMove = null
            }
            when {
                // the Survey view's side panel carries a run's progress and its Pause; Stop is in its own slot
                surveyPane && sheet == Sheet.NONE && (quick.active || legBar) -> {}
                quickBar -> com.dronesurvey.app.ui.mission.QuickRunBar(routeSlot, quick, ss, sticksView.legStep?.phase?.takeIf { sticksView.active && it.isNotEmpty() },
                    onStop = { app.quickStart.stop() }, onDismiss = { app.quickStart.dismiss() })
                legBar && confirm == null && sheet == Sheet.NONE -> com.dronesurvey.app.ui.mission.LegRunningBar(routeSlot, sticksView, ss, missionOpen?.mission) { app.sticks.stop() }
                approachShown -> com.dronesurvey.app.ui.mission.ApproachCard(routeSlot, missionFirstSpot, missionTakeoff,
                    onViewRoute = { mui.settledSeen = true; if (missionRunning) app.scan.setGuiding(true) else { app.missions.clearMessage(); sheet = Sheet.MISSION } },
                    startIndex = missionStartIndex)
                // photos by distance (core/HandMapping.kt): the pilot flies the lines by hand, the app takes the photos
                guideShown && ss != null && ss.plan.settings.capture == com.dronesurvey.core.ScanCapture.DISTANCE ->
                    com.dronesurvey.app.fork.HandMapCard(routeSlot, ss, com.dronesurvey.core.HandMapping.guide(ss, t, app.scan.minIntervalS()), scanAuto,
                        onAuto = { on -> app.scan.setAutoPhotos(on) }, onNextLine = { app.scan.otherLine(true) },
                        onSpots = { app.scan.setByDistance(false) }, onOpen = { app.missions.clearMessage(); sheet = Sheet.MISSION },
                        onTilt = { d -> if (t.connected) pitchTo(d) else toast("Connect the drone to set the tilt.") })
                guideShown && ss != null && missionRunning -> com.dronesurvey.app.ui.mission.RouteBar(routeSlot, ss, missionOpen?.mission,
                    onPrev = { app.scan.back() }, onNext = { app.scan.skip() }, onReview = { mui.legResult = null; sheet = Sheet.LEG },
                    onClose = { app.scan.setGuiding(false) },
                    onStart = if (!surveyPane && !sticksView.active && ss.targetSpot != null) ({ app.missions.clearMessage(); sheet = Sheet.QUICK_START }) else null,
                    onByDistance = if (remember(ss.plan) { com.dronesurvey.core.HandMapping.gridLike(ss.plan) }) ({ app.scan.setByDistance(true) }) else null)
                quickChip -> missionOpen?.let { o ->
                    val plan = com.dronesurvey.app.ui.mission.quickPlan(o.mission, ss, false, missionProgress, missionShift, missionTakeoff, t,
                        com.dronesurvey.core.AutoSpeed.topMs(t.model, settings.autoTopSpeedMs), com.dronesurvey.core.FlightFeel.of(settings.autoFeel))
                    com.dronesurvey.app.ui.mission.QuickStartChip(routeSlot, plan) { app.missions.clearMessage(); sheet = Sheet.QUICK_START }
                }
                guideShown && ss != null -> {
                    val spot = ss.targetSpot
                    val guide = spot?.let { com.dronesurvey.core.ScanGuide.guide(it, t, assumedPitchDeg = lastPitch) }
                    com.dronesurvey.app.fork.ScanGuideCard(routeSlot, ss, guide, ss.plan.settings.capture == com.dronesurvey.core.ScanCapture.VIDEO,
                        onBack = { app.scan.back() }, onSkip = { app.scan.skip() }, onTilt = { d -> if (t.connected) pitchTo(d) else toast("Connect the drone to set the tilt.") },
                        onHide = { app.scan.setGuiding(false) }, onOpen = { app.missions.clearMessage(); sheet = Sheet.MISSION })
                }
            }
            // how a reviewed leg ended (frames 42-46): shown once in the centre; the next leg always needs its own review and hold
            com.dronesurvey.app.ui.mission.LegWatcher(sticksView, ss, missionRunning) { r ->
                // a one-tap mission goes on by itself and has its own bar
                if (app.quickStart.view.value.phase != com.dronesurvey.app.fork.QuickView.Phase.IDLE) return@LegWatcher
                mui.legResult = r
                if (sheet == Sheet.NONE && confirm == null) sheet = Sheet.LEG
            }
            // while a confirmation (landing) has the screen, the guide steps aside and a small chip keeps the count
            if (ss != null && scanGuiding && confirm != null) {
                Box(Modifier.padding(start = centreLeft, top = centreTop).width(centreW), contentAlignment = Alignment.TopCenter) {
                    com.dronesurvey.app.fork.ScanPausedChip(Modifier, ss)
                }
            }

            // ---- the histogram over the video (DJI Fly keeps it on screen), top right of the centre ----
            if (!mapMain && details && t.connected && centreFree && !scopeVisible) {
                histogram?.let { h ->
                    CoveredHistogram(h, Modifier.align(Alignment.TopEnd).padding(end = centreEnd, top = centreTop + tapeShift).size(110.dp, 54.dp).arKeepOut(arKeep))
                }
            }

            // ---- flight gauges (Menu > Camera > Camera overlays): two small columns at the sides of the centre, under the
            // toast lane on the left and under the demo label and histogram on the right, stopping short of the lower slot ----
            // the cards in Details; what the pilot switched on by name (flight instruments, obstacle card) in the camera view too. Never in
            // the fog view: its ground warnings are read across the middle
            val namedCards = settings.cockpit || obstacleCardShown(settings.obstacles3d, t)
            if (!clean && !(synthOn && !mapMain) && (details || namedCards) && centreFree && !scopeVisible && lb == null && !tapping) {
                val lowerBusy = stripShown || routeSlotBusy || quickChip || t.goingHome || t.landing
                // the on-screen sticks (bottom corners of the centre, above the numbers strip) keep their room too
                val sticksUp = com.dronesurvey.app.fork.screenSticksShown(sticksView)
                val gaugeBottom = minOf(centreBottom - if (lowerBusy) 96.dp else 0.dp, if (sticksUp) centreBottom - com.dronesurvey.app.fork.SCREEN_STICKS_TALL - 6.dp else maxHeight)
                val leftTop = centreTop + tapeShift + if (target != null) 42.dp else 0.dp
                val rightTop = centreTop + tapeShift +
                    (if (!mapMain && t.connected && histogram != null) 60.dp else 0.dp)
                // the voice note button sits at the middle of the centre's right edge: the right column stops above it
                val noteShown = (details && t.connected && !sticksUp) || voiceRec.recording
                val rightBottom = if (noteShown) minOf(gaugeBottom, maxHeight / 2 - 24.dp - 6.dp) else gaugeBottom
                // the 3D obstacle sensor card (Menu > Aircraft > Obstacle sensors, off by default) takes the top of the left column
                // beside the flight buttons and above the map inset, so neither column reaches the reticle
                val gaugeLeft = edges.left + Cockpit.ACTION_W + 8.dp
                val leftBottom = minOf(gaugeBottom, maxHeight - Cockpit.TELEMETRY_H - Cockpit.GAP * 2 - insetMax)
                val obstacleCard = obstacleCardShown(settings.obstacles3d, t) && leftBottom - leftTop >= ObstacleUi.CARD_H
                val gaugesTop = if (obstacleCard) leftTop + ObstacleUi.CARD_H + FlightGaugesUi.GAP else leftTop
                if (obstacleCard) ObstacleCard(t, Modifier.padding(start = gaugeLeft, top = leftTop).arKeepOut(arKeep)) { sheet = Sheet.OBSTACLES }
                // the flight instruments (Camera overlays › Flight instruments, off by default) take the right column's room: its
                // gauges move under the left column's where they fit, and the left column (home battery first) keeps its place
                val cockpitOn = settings.cockpit
                val (leftGauges, rightGauges) = splitGauges(if (details || settings.cockpit) settings.hudOff else com.dronesurvey.core.HudGauge.entries.map { it.name }.toSet(), gaugeValues, leftBottom - gaugesTop, if (cockpitOn || surveyPane) 0.dp else rightBottom - rightTop)
                GaugeColumn(leftGauges, gaugeValues, Modifier.padding(start = gaugeLeft, top = gaugesTop).arKeepOut(arKeep).testTag("hud-left"))
                GaugeColumn(rightGauges, gaugeValues, Modifier.align(Alignment.TopEnd).padding(end = centreEnd, top = rightTop).arKeepOut(arKeep).testTag("hud-right"), rank = 1)
                if (cockpitOn) {
                    // between the left column and the voice note button, under the demo label and histogram, above the lower slot
                    // (route cards, survey strip, on-screen sticks): clear of the warning band, the flight buttons and the rail
                    val leftShown = leftGauges.isNotEmpty() || obstacleCard
                    val cockpitStart = gaugeLeft + if (leftShown) maxOf(FlightGaugesUi.W, ObstacleUi.CARD_W) + Pack07.ROW_GAP else 0.dp
                    val cockpitEnd = centreEnd + if (noteShown) 65.dp + Pack07.ROW_GAP else 0.dp
                    val cockpitW = maxWidth - cockpitStart - cockpitEnd
                    val cockpitH = gaugeBottom - rightTop
                    if (cockpitW > 0.dp && cockpitH > 0.dp)
                        CockpitOverlay(t, { app.telemetryAgeMs() }, Modifier.padding(start = cockpitStart, top = rightTop).size(cockpitW, cockpitH).arKeepOut(arKeep))
                }
            }

            // ---- spoken field notes: the centre's right edge, halfway down, across the screen from Land and Return home and clear
            // of the bottom slot (route cards, survey strip, progress chip); it gives way to every centre panel and to the on-screen
            // sticks (their right stick sits just below it) unless recording; after the gauges, so its recording line is drawn over them ----
            if ((details && centreFree && !scopeVisible && lb == null && t.connected && !com.dronesurvey.app.fork.screenSticksShown(sticksView)) || voiceRec.recording)
                VoiceNoteButton(voiceRec, app, enabled = shown.stateFresh && t.position?.valid == true,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = centreEnd).arKeepOut(arKeep).coverAlways(),
                    toast = toast) {
                    // where the middle of the picture meets the ground when the recording starts, else the drone itself
                    val (fix, _) = locatePoint(app, t, groundPose, shown.stateFresh, fov, zoomNow != null, 0.5, 0.5, homeGround, settings.map.takeoffAboveGroundM)
                    fix?.let { it.position to it.note(settings.demo, "camera centre") }
                        ?: t.position?.takeIf { it.valid }?.let { it to "at the drone (camera not on the ground)" + if (settings.demo) " (demo)" else "" }
                }
            // ---- the toast lane (frame 07): routine messages, no button, above the reticle; never over a panel, warning list or hold ----
            val laneFree = !clean && unlockZone == null && !showAllWarnings && !storagePanel && zoneNotice == null && !handoffShown && !cleanExplainOpen &&
                sheet == Sheet.NONE && (confirm == null || (confirm?.action != FlightAction.CONFIRM_LANDING && confirmClearOfLane))
            LaunchedEffect(notice, laneFree) {
                val n = notice ?: return@LaunchedEffect
                if (!laneFree) {
                    shownNotice = null
                    // queued: only the newest is kept, and it is dropped once stale
                    delay((NOTICE_STALE_MS - (android.os.SystemClock.elapsedRealtime() - n.atMs)).coerceAtLeast(0))
                    if (notice === n) notice = null
                    return@LaunchedEffect
                }
                shownNotice = n.text
                delay(Pack07.TOAST_MS)
                if (notice === n) notice = null
                shownNotice = null
            }
            shownNotice?.let { msg ->
                // beside the demo label, never under it
                if (laneFree) ToastLane(msg, Modifier.padding(start = centreLeft, top = centreTop + tapeShift).arKeepOut(arKeep)
                    .widthIn(max = minOf(456.dp, centreW)))
            }

            // ---- the middle: the open panel, between the flight column and the rail, above the bottom row ----
            val centreH = centreBottom - centreTop
            val usableW = maxWidth
            // the drawer hangs from the right edge, over the Survey view's side panel
            val panelEnd = if (surveyPane && sheet == Sheet.MENU) edges.right else centreEnd
            Box(Modifier.padding(start = centreLeft, top = centreTop, end = panelEnd, bottom = maxHeight - centreBottom).fillMaxSize()
                .zIndex(if (confirm != null) 1f else 0f).onGloballyPositioned { val r = it.boundsInRoot(); if (arArea != r) arArea = r }.testTag("view-centre"),
                contentAlignment = if (confirm != null) Alignment.BottomCenter else if (sheet == Sheet.MENU) Alignment.TopEnd else Alignment.TopCenter) {
                val panel = Modifier.fillMaxWidth().heightIn(max = centreH).arKeepOut(arKeep)
                val drawerW = drawerWidth(usableW, androidx.compose.ui.platform.LocalDensity.current.fontScale)
                // freezes the picture on screen with the drone's state at that moment (inspection notes, measuring)
                val freezeNow: ((Freeze) -> Unit) -> Unit = { then ->
                    // the drone's state is taken with the picture, so marks are placed from where the camera was looking then
                    val tNow = t; val pose = groundPose; val fovNow = fov
                    val unplaced = unplacedReason(pose, shown.stateFresh, tNow, zoomNow != null)
                    val hg = homeGround; val tk = settings.map.takeoffAboveGroundM; val demoNow = settings.demo
                    grabbing = true
                    scope.launch {
                        val atMs = System.currentTimeMillis()
                        val jpeg = grabStill(app, cam.zoom.crop)
                        val img = jpeg?.let { withContext(Dispatchers.Default) { stillImage(it) } }
                        grabbing = false
                        if (jpeg == null || img == null) toast("No picture to mark yet. Wait for the video, then try again.")
                        else then(Freeze(jpeg, img, tNow, pose, fovNow, unplaced, hg, tk, demoNow, atMs))
                    }
                }
                val canGrab = settings.demo || (source.hasLiveVideo && videoSeen && !switching)
                // a landing confirmation keeps the middle (pack 06 frame 15); a DJI message waits in the banner until it closes
                val landingConfirmOpen = confirm?.action == FlightAction.CONFIRM_LANDING
                // a DJI fly-zone message that needs "I understand" comes first (but never over a command waiting for its answer)
                if (zoneNotice != null && cmd !is CommandState.Sending && !landingConfirmOpen) ZoneNoticePanel(panel, zoneNotice, zv,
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
                else if (showAllWarnings && sorted.isNotEmpty() && confirm == null) WarningList(sorted, acceptedCount, panel, warningAction, warningMeta,
                    onAccept = { app.acceptWarning(it) }, onAcceptAll = { sorted.forEach(app::acceptWarning); showAllWarnings = false },
                    onShowAccepted = { app.warningAcks.value = emptyMap() }) { showAllWarnings = false }
                else if (confirm != null) {
                    val c = confirm!!
                    val live = FlightSafety.check(c.action, t)
                    val gate = remember(confirmSeq) { HoldGate() }
                    // anything that changes whether this command makes sense cancels a hold in progress (pack 02, H03)
                    val key = listOf(source, t.connected, t.stateFresh, t.flying, t.landing, t.goingHome, t.landingConfirmationNeeded, live.allowed, settings.demo)
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val holdWeather = if (c.action == FlightAction.TAKEOFF) weatherCall(app, model).let { w ->
                        // low sun matters for mapping photos, so it joins the weather lines only when it isn't fine
                        val sun = sunCall(app); if (sun.verdict == com.dronesurvey.core.Verdict.GO || sun.verdict == com.dronesurvey.core.Verdict.UNKNOWN) w else w.copy(reasons = w.reasons + sun.reasons.map { "For mapping: $it" })
                    } else null
                    val holdAir = if (c.action == FlightAction.TAKEOFF) airNotes(app) else emptyList()
                    HoldPanel(c, live, gate, key, cmd, settings.demo, panel.onGloballyPositioned { lc ->
                        confirmClearOfLane = with(density) { lc.positionInParent().y.toDp() } >= Pack07.TOAST_H + 6.dp
                    }, onFire = {
                        // holding anyway accepts every warning on the panel: the flight log notes each one
                        takeoffWarnings(live, holdWeather, holdAir).forEach { app.noteAccepted("Take-off, $it") }
                        cmd = CommandState.Sending
                        app.companion.mainActed()
                        cmdFeedback = com.dronesurvey.core.CommandFeedbacks.sent(c.action, t, android.os.SystemClock.elapsedRealtime())
                        source.perform(c.action) { e ->
                            scope.launch {
                                cmdFeedback = com.dronesurvey.core.CommandFeedbacks.result(cmdFeedback, c.action, e, android.os.SystemClock.elapsedRealtime())
                                gate.result(e)
                                val label = c.action.label
                                // a refusal gets DJI's fly-zone reason with it when there is one
                                val why = if (e != null) FlyZones.explainRefusal(app.flyZones.value, app.telemetry.value.position ?: app.telemetry.value.home) else null
                                val err = e?.let { if (why != null) "$it\n\nFly zones: $why" else it }
                                if (confirm === c) { if (err == null) { confirm = null; cmd = CommandState.Ready } else cmd = CommandState.Failed(err) }
                                toast(err?.let { "$label failed: $it" } ?: "$label: sent" + if (settings.demo) " to the demo drone" else "")
                            }
                        }
                    }, onCancel = { confirm = null; cmd = CommandState.Ready }, weather = holdWeather, airNotes = holdAir,
                        // switched on in Automated sticks (default off): the panel says it's stick emulation and can't be perfect
                        alternative = if (c.action == FlightAction.RETURN_HOME && settings.retraceReturn && cmd !is CommandState.Sending)
                            "Return along my path instead (stick emulation, test)" to { confirm = null; cmd = CommandState.Ready; sheet = Sheet.RETRACE } else null)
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
                else if (cleanExplainOpen) PagedSheet("Clean view", { cleanExplainOpen = false }, panel.testTag("clean-explain"), icon = DsIcons.Video,
                    footer = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DsButton("Cancel", null, Modifier.weight(1f), style = BtnStyle.QUIET, width = null) { cleanExplainOpen = false }
                            DsButton("Go to Clean", DsIcons.Check, Modifier.weight(1.4f).testTag("clean-explain-ok"), style = BtnStyle.ACCENT, width = null) {
                                cleanExplainOpen = false
                                mapMain = false
                                app.settings.update { it.copy(cleanExplained = true, videoView = com.dronesurvey.core.VideoView.CLEAN.name) }
                            }
                        }
                    }) {
                    Text("Only the flight buttons (with Stop), warnings, battery and REC stay on the picture.", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("To come back, tap the left half of the picture for Standard, or the right half for Survey. Back does the same.", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("Changing the view sends nothing to the drone.", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                else if (handoffShown && handoffStep != null) HandoffSheet(handoffStep, hasVideo, panel,
                    onCloseDjiFly = ::closeDjiFly, onUseRemote = useRemote, onDismiss = { handoffDismissed = handoffStep; if (handoffStep == HandoffStep.RESTORED) handoffEpisode = false })
                else OwnMethod { when (sheet) {
                    Sheet.FLIGHT_DETAILS -> FlightDetails(panel, shown, cam,
                        onCamera = { cameraTab=2; sheet=Sheet.CAMERA },
                        onLayers = { mapMain=true; sheet=Sheet.LAYERS },
                        onSpots = { sheet=Sheet.KML }, onClose = { sheet=Sheet.NONE }, overlays = ov)
                    Sheet.MENU -> MenuPanel(Modifier.width(drawerW).heightIn(max = centreH).arKeepOut(arKeep), settings.demo, settings.arPins, t.simulatorActive, t.connected, settings.freeRemoteOnLeave, settings.brightSun,
                        viewKey = if (mapMain) "survey" else "camera", onDjiFly = ::openDjiFly,
                        acceptedWarnings = acceptedCount, onShowAccepted = { app.warningAcks.value = emptyMap(); sheet = Sheet.NONE },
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
                        onToggleSun = { setBrightSun(app, !settings.brightSun) },
                        night = app.surveyMode.night.collectAsState().value && !settings.brightSun,
                        onToggleNight = { setNightColours(app, !app.surveyMode.night.value || settings.brightSun) },
                        onSimulator = { app.phoneLocation(); ask(if (t.simulatorActive) FlightAction.STOP_SIMULATOR else FlightAction.START_SIMULATOR) },
                        onSafety = { sheet = Sheet.SAFETY }, onAbout = { sheet = Sheet.ABOUT }, onClose = { sheet = Sheet.NONE }, onOffline = { sheet = Sheet.OFFLINE },
                        onFlyZones = { sheet = Sheet.ZONES }, zoneNote = zv.stateText,
                        onSurvey = { surveyCheckFirst = false; sheet = Sheet.SURVEY }, surveyCount = surveyRecords.count { it.kind == com.dronesurvey.core.CaptureKind.PHOTO } + surveyClips.size,
                        onSurveyLogging = { sheet = Sheet.SURVEY_LOGGING },
                        surveyLoggingNote = (if (settings.surveySave) "Saving on" else "Saving off") + " · strip " + if (settings.surveyStrip) "on" else "off",
                        offlineStatus = offlineStatus, onAirports = { sheet = Sheet.AIRPORTS },
                        onModels = openReview,
                        onDemoLowBattery = (source as? com.dronesurvey.app.drone.DemoDrone)?.let { d -> { toast(d.demoLowBattery()); sheet = Sheet.NONE } },
                        onCompanion = { sheet = Sheet.COMPANION }, companionNote = companionView.peer?.let { "$it joined" } ?: if (companionView.sharing) "Sharing" else null,
                        onChecklist = { sheet = Sheet.CHECKLIST }, onWeather = { sheet = Sheet.WEATHER }, onAirspace = { sheet = Sheet.AIRSPACE },
                        onFlightLog = { sheet = Sheet.FLIGHT_LOG }, onGuide = { sheet = Sheet.GUIDE },
                        powerOn = settings.powerTab, onPower = { sheet = Sheet.POWER },
                        onTfr = { sheet = Sheet.TFR }, onTraffic = { sheet = Sheet.TRAFFIC }, onObstacles = { sheet = Sheet.OBSTACLES }, onSensors = { sheet = Sheet.SENSORS }, onFlightCheck = { sheet = Sheet.FLIGHT_CHECK },
                        onRemoteId = { sheet = Sheet.REMOTE_ID }, remoteIdOn = settings.remoteIdListen, onGamepad = { sheet = Sheet.GAMEPAD },
                        onLiveStream = { sheet = Sheet.LIVE }, liveOn = liveState.streaming,
                        onMavlink = { sheet = Sheet.MAVLINK }, mavlinkOn = mavlinkState.sending,
                        onInspect = { sheet = Sheet.INSPECT }, inspectCount = inspectNotes.size,
                        onCamera = { cameraTab = 0; sheet = Sheet.CAMERA }, onExposure = { cameraTab = 2; sheet = Sheet.CAMERA }, onFlightStatus = { sheet = Sheet.FLIGHT_DETAILS },
                        onMeasure = { sheet = Sheet.NONE
                            if (canGrab && !grabbing) freezeNow { f -> freezeState.value = f; sheet = Sheet.MEASURE } else toast("There's no live picture to measure on.") },
                        onFullSurvey = { sheet = Sheet.FULL_SURVEY },
                        fullSurveyNote = surveyModeState.let { com.dronesurvey.core.SurveyMode.menuNote(it.job, it.stickyTags, surveyRecords) },
                        crashReports = settings.crashReports, onToggleCrashReports = { app.setCrashReports(!settings.crashReports) },
                        localData = settings.localData, onToggleLocalData = { app.setLocalData(!settings.localData) })
                    Sheet.WEATHER -> WeatherPanel(panel, app, model, onClose = { sheet = Sheet.NONE })
                    Sheet.AIRSPACE -> AirspacePanel(panel, app, onMessage = toast, onClose = { sheet = Sheet.NONE })
                    Sheet.CHECKLIST -> ChecklistPanel(panel, app, shown, model, onWeather = { sheet = Sheet.WEATHER }, onAirspace = { sheet = Sheet.AIRSPACE }, onClose = { sheet = Sheet.NONE },
                        onTfr = { sheet = Sheet.TFR }, onTraffic = { sheet = Sheet.TRAFFIC }, onSensors = { sheet = Sheet.SENSORS })
                    Sheet.TFR -> TfrPanel(panel, app, onMessage = toast, onClose = { sheet = Sheet.NONE })
                    Sheet.TRAFFIC -> TrafficPanel(panel, app, onClose = { sheet = Sheet.NONE })
                    Sheet.OBSTACLES -> ObstaclePanel(panel, app, onClose = { sheet = Sheet.NONE })
                    Sheet.SENSORS -> SensorCheckPanel(panel, app, settings.map.takeoffAboveGroundM, onMessage = toast, onClose = { sheet = Sheet.NONE })
                    Sheet.FLIGHT_CHECK -> FlightCheckPanel(panel, app, onClose = { sheet = Sheet.NONE })
                    Sheet.REMOTE_ID -> RemoteIdPanel(panel, app, onClose = { sheet = Sheet.NONE })
                    Sheet.LIVE -> LiveStreamPanel(panel, app, onClose = { sheet = Sheet.NONE })
                    Sheet.MAVLINK -> MavlinkPanel(panel, app, onClose = { sheet = Sheet.NONE })
                    Sheet.GAMEPAD -> GamepadPanel(panel, onClose = { sheet = Sheet.NONE })
                    Sheet.FLIGHT_LOG -> FlightLogPanel(panel, app, onMessage = toast, onClose = { sheet = Sheet.NONE })
                    Sheet.POWER -> PowerPanel(panel, app, onClose = { sheet = Sheet.NONE })
                    Sheet.INSPECT, Sheet.INSPECT_MARK, Sheet.FULL_SURVEY, Sheet.MEASURE -> PictureSheets(panel, app, scope, sheetState, freezeState,
                        checkFirstState, fromHubState, canGrab, grabbing, toast, freezeNow, onCloseHub = { closeHubTool() })
                    Sheet.GUIDE -> GuidePanel(panel, settings.crashReports, onCrashReports = { app.setCrashReports(it) },
                        onChecklist = { sheet = Sheet.CHECKLIST }, onClose = { sheet = Sheet.NONE })
                    Sheet.SURVEY -> SurveyPanel(panel, app, startOnCheck = surveyCheckFirst, onClose = { closeHubTool() })
                    Sheet.SURVEY_LOGGING -> SurveyLoggingPanel(panel, settings.surveySave, settings.surveyStrip,
                        onSaving = { v -> app.settings.update { it.copy(surveySave = v) } },
                        onStrip = { v -> app.settings.update { it.copy(surveyStrip = v) } }, onClose = { closeHubTool() })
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
                        offlineStatus = offlineStatus, onOffline = { sheet = Sheet.OFFLINE }, onViewZones = { sheet = Sheet.ZONES },
                        phoneMaps = phoneMaps, phoneMapMessage = phoneMapMessage,
                        onOpenMap = { app.phoneMaps.clearMessage(); com.dronesurvey.app.MainActivity.ownScreenOpen = true; phoneMapPicker.launch(arrayOf("*/*")) },
                        onMapVisible = { id, on -> app.phoneMaps.setVisible(id, on) }, onShowMap = { id -> app.phoneMaps.show(id); sheet = Sheet.NONE },
                        onRemoveMap = { id -> app.phoneMaps.remove(id) }, overlays = ov) { sheet = Sheet.NONE }
                    Sheet.AR_LAYERS -> ArLayersPanel(panel, settings.arPins, settings.arAirports, settings.arZones, airportData, airportsNear.size,
                        view = view, onView = { v -> pickView(v) }, synthOpacity = settings.syntheticOpacity, onSynthOpacity = cycleSynthOpacity,
                        onToggleKml = { app.settings.update { it.copy(arPins = !it.arPins) } },
                        onToggleAirports = { app.settings.update { it.copy(arAirports = !it.arAirports) } },
                        onToggleZones = { app.settings.update { it.copy(arZones = !it.arZones) } },
                        hudOff = settings.hudOff, onToggleHud = { g -> app.settings.update { it.copy(hudOff = if (g.name in it.hudOff) it.hudOff - g.name else it.hudOff + g.name) } },
                        onAirportList = { sheet = Sheet.AIRPORTS }, onClose = { sheet = Sheet.NONE },
                        spotOn = settings.spotting, spotLine = spottingLine(settings.spotting, settings.demo, sightings),
                        onToggleSpot = { app.settings.update { it.copy(spotting = !it.spotting) } },
                        trafficOn = settings.arTraffic, trafficLine = trafficLine(airContacts, settings.remoteIdListen),
                        onToggleTraffic = { app.settings.update { it.copy(arTraffic = !it.arTraffic) } },
                        cockpitOn = settings.cockpit, onToggleCockpit = { app.settings.update { it.copy(cockpit = !it.cockpit) } },
                        amberOn = settings.look == com.dronesurvey.app.data.Appearance.AMBER && !app.surveyMode.night.collectAsState().value,
                        onToggleAmber = {
                            val amberShown = settings.look == com.dronesurvey.app.data.Appearance.AMBER && !app.surveyMode.night.value
                            setAppearance(app, if (amberShown) com.dronesurvey.app.data.Appearance.OUTDOOR else com.dronesurvey.app.data.Appearance.AMBER)
                        }, overlays = ov)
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
                            onHide = { app.settings.update { it.copy(arAirports = false, map = it.map.copy(showAirports = false)) }; airportSel = null; sheet = Sheet.NONE },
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
                        onOffline = { sheet = Sheet.OFFLINE },
                        onVisible = { id, v -> app.kml.setVisible(id, v) }, onRemove = { app.kml.remove(it) }, onClose = { app.kml.clearMessage(); closeHubTool() },
                        spotCount = kmlFiles.firstOrNull { it.id == "myspots" }?.doc?.pointCount ?: 0,
                        canMarkDrone = shown.stateFresh && t.connected && t.position?.valid == true, canMarkCentre = t.connected && footprint?.center != null,
                        onMarkDrone = { t.position?.let { pos -> app.kml.addSpot(pos, "drone position" + (t.heightM?.let { h -> ", " + Units.ft(h) + " up" } ?: "") + if (settings.demo) " (demo)" else "") } },
                        onMarkCentre = { footprint?.center?.let { c -> app.kml.addSpot(c, "camera centre on the ground" + if (settings.demo) " (demo)" else "") } },
                        canMarkPhone = phoneFix != null,
                        onMarkPhone = { phoneFix?.let { f -> app.kml.addSpot(f.position, "where I stood (phone GPS" + (f.accuracyM?.let { a -> ", about " + Units.ft(a.toDouble()) } ?: "") + ")") } },
                        onExportSpots = { com.dronesurvey.app.MainActivity.ownScreenOpen = true; spotSaver.launch("My spots.kml") },
                        voiceNotes = remember(kmlFiles) { app.kml.spots().filter { com.dronesurvey.core.VoiceNotes.audioFile(it.note) != null }.reversed() },
                        playing = voicePlaying, onPlay = { f -> app.voiceNotes.togglePlay(f)?.let(toast) })
                    Sheet.SAFETY -> SafetyPanel(panel, !settings.safetyAcknowledged) {
                        // the guide follows the safety notes the first time only, so nobody who already accepted them sees it on an update
                        val first = !settings.safetyAcknowledged
                        app.settings.update { it.copy(safetyAcknowledged = true) }
                        sheet = if (first) Sheet.GUIDE else Sheet.NONE
                    }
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
                        onSet = { k, v -> app.companion.mainActed(); source.setCameraSetting(k, v) { e -> if (e != null) toast("${k.label}: $e") } },
                        onGrid = { g -> app.settings.update { it.copy(cameraGrid = g) } },
                        onPreview = { m -> (source as? com.dronesurvey.app.drone.DemoDrone)?.previewModel(m) },
                        onRefresh = { source.refreshCamera() }, onInfo = { toast(it) }, onClose = { sheet = Sheet.NONE }, initialTab = cameraTab)
                    Sheet.STICKS -> {
                        // the demo drone's telemetry updates 10 times a second, so these switches redraw with it
                        val demoControls = (source as? com.dronesurvey.app.drone.DemoDrone)?.let { d ->
                            com.dronesurvey.app.fork.DemoStickControls(d.demoLinkWeak, d.demoLinkLost,
                                onWeak = { on -> d.demoWeakLink(on) }, onLost = { on -> d.demoLoseLink(on) }, onNudge = { d.demoNudgeSticks() })
                        }
                        com.dronesurvey.app.fork.SticksPanel(panel, sticksView, settings.demo, demoControls,
                            onTurnOn = { if (!settings.safetyAcknowledged) { sheet = Sheet.SAFETY; toast("Read the safety notes first.") } else app.sticks.turnOn() },
                            onTurnOff = { app.sticks.turnOff() }, onArm = { app.sticks.arm() }, onDisarm = { app.sticks.disarm() },
                            onStartAxis = { m -> app.companion.mainActed(); app.sticks.startAxis(m) }, onStartLeg = { app.companion.mainActed(); app.sticks.startLeg() },
                            onStop = { app.sticks.stop() }, onClearLock = { app.sticks.clearLock() },
                            onSetFailSafe = { f -> app.sticks.setFailSafe(f) { e -> toast(e?.let { "Signal-loss setting not changed: $it" } ?: "Signal-loss setting: ${f.label}") } },
                            onClose = { sheet = Sheet.NONE },
                            linesOn = settings.flyThroughLines, onLinesOn = { on -> app.settings.update { it.copy(flyThroughLines = on) } },
                            onStartLine = { app.companion.mainActed(); app.sticks.startLine() },
                            handOn = settings.screenSticks, onHandOn = { on -> app.settings.update { it.copy(screenSticks = on) } },
                            retraceOn = settings.retraceReturn, onRetraceOn = { on -> app.settings.update { it.copy(retraceReturn = on) } },
                            topSpeedMs = settings.autoTopSpeedMs, model = t.model, onTopSpeed = { v -> app.settings.update { it.copy(autoTopSpeedMs = v) } },
                            obstacleSlow = settings.obstacleSlow, onObstacleSlow = { on -> app.settings.update { it.copy(obstacleSlow = on) } },
                            pace = com.dronesurvey.app.fork.PaceControls(com.dronesurvey.core.FlightFeel.of(settings.autoFeel), { f -> app.settings.update { it.copy(autoFeel = f.name) } },
                                settings.fightWind, { on -> app.settings.update { it.copy(fightWind = on) } }, windAloft?.speedMs),
                            // the panel closes so the sticks and the overlay's STOP have the screen
                            onStartHand = { app.companion.mainActed(); app.sticks.startHand().also { if (it == null) sheet = Sheet.NONE } })
                    }
                    Sheet.RETRACE -> com.dronesurvey.app.fork.RetracePanel(panel, sticksView, settings.demo,
                        onTurnOn = { if (!settings.safetyAcknowledged) { sheet = Sheet.SAFETY; toast("Read the safety notes first.") } else app.sticks.turnOn() },
                        onArm = { app.sticks.armRetrace() }, onDisarm = { app.sticks.disarm() },
                        // the panel closes so the overlay's countdown and STOP have the screen
                        onStart = { app.companion.mainActed(); app.sticks.startRetrace().also { if (it == null) sheet = Sheet.NONE } },
                        onClose = { sheet = Sheet.NONE })
                    // pack 07 frames 17-20, 32-33: the Missions sheet (import first) and the plan review
                    Sheet.MISSION -> com.dronesurvey.app.ui.mission.MissionsSheet(panel, missionOpen, missionMessage, missionRecent, settings.demo,
                        home = t.home?.takeIf { t.homeSet && t.connected && it.valid }, connected = t.model.takeIf { t.connected },
                        running = missionRunning, session = scanSession, sticksActive = sticksView.active,
                        shift = missionShift, takeoff = missionTakeoff, telemetry = t,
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
                        onClose = { app.missions.clearMessage(); closeHubTool() },
                        onScan = {
                            app.missions.clearMessage()
                            // the camera permission is asked at scan time, and only on the ground
                            if (droneFlying()) app.missions.note(com.dronesurvey.app.fork.QrScanFeatures.GROUND_ONLY)
                            else if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) startQrScan()
                            else cameraAsk.launch(android.Manifest.permission.CAMERA)
                        },
                        grounded = !notGrounded(t) && !notGrounded(real),
                        onReview = openReview,
                        extras = com.dronesurvey.app.ui.mission.MissionExtrasUi(missionProgress, missionLibrary,
                            onSaveFile = { id -> libExportId = id; com.dronesurvey.app.MainActivity.ownScreenOpen = true
                                libSaver.launch(com.dronesurvey.core.Pack08.shareFileName(missionLibrary.firstOrNull { it.id == id }?.name ?: "mission")) },
                            onShareFile = { id -> com.dronesurvey.app.MainActivity.ownScreenOpen = true; app.missions.shareLibrary(id) },
                            onStartFrom = { i -> if (app.missions.start(i)) { mapMain = true; sheet = Sheet.NONE } },
                            onClearProgress = { app.missions.clearProgress() }, onShareProgress = { app.missions.shareProgress() }, onSaveToLibrary = { app.missions.saveToLibrary() },
                            onOpenLibrary = { id -> app.missions.clearMessage(); app.missions.openLibrary(id) },
                            onRename = { id, n -> app.missions.library.rename(id, n) }, onSetSaved = { id, on -> app.missions.library.setSaved(id, on) },
                            onDelete = { id -> app.missions.library.delete(id) },
                            wiresAccepted = wiresAccepted, onAcceptWires = { app.missions.acceptWires() }),
                        onQuick = { app.missions.clearMessage(); sheet = Sheet.QUICK_START })
                    // Scan from planner: the scanner as a centre sheet, so the flight actions, warnings and battery stay in sight
                    Sheet.QR_SCAN -> com.dronesurvey.app.ui.mission.QrScanSheet(panel, qrView,
                        onCode = { qrScan.onScanned(it) }, onStartOver = { qrScan.startOver() }, onKeep = { qrScan.keepCurrent() },
                        onCameraFailed = { qrScan.cameraFailed() },
                        onClose = { sheet = Sheet.MISSION },
                        onFresh = { qrScan.begin() },
                        // the existing file import: the scanner closes (camera released) and the system picker opens
                        onImport = { sheet = Sheet.MISSION; app.missions.clearMessage(); com.dronesurvey.app.MainActivity.ownScreenOpen = true; missionPicker.launch(arrayOf("*/*")) })
                    // Models: open and look at a review copy (looking only; closes if the drone leaves the ground)
                    Sheet.REVIEW -> com.dronesurvey.app.ui.mission.ReviewSheet(panel, reviewState,
                        onChoose = {
                            if (droneFlying()) toast(com.dronesurvey.app.data.ReviewCopies.GROUND_ONLY)
                            else { com.dronesurvey.app.MainActivity.ownScreenOpen = true; reviewPicker.launch(arrayOf("*/*")) }
                        },
                        onCloseCopy = { app.reviews.close() }, onClose = { sheet = Sheet.NONE })
                    // pack 07 frames 21, 25-29: the field builder; while points are tapped it steps aside for the map
                    Sheet.BUILDER -> {
                        if (fieldTap == com.dronesurvey.app.fork.FieldTap.NONE) com.dronesurvey.app.ui.mission.FieldBuilderSheet(panel, app.fieldMissions, mui,
                            onSave = { com.dronesurvey.app.MainActivity.ownScreenOpen = true; missionSaver.launch(app.fieldMissions.saveName()) },
                            onReview = { if (app.fieldMissions.review()) sheet = Sheet.MISSION },
                            onEditPoints = { app.fieldMissions.startTapping(if (fieldDraft.mode == com.dronesurvey.core.FieldMode.ORBIT) com.dronesurvey.app.fork.FieldTap.PIN else com.dronesurvey.app.fork.FieldTap.POINTS) },
                            onClose = { app.fieldMissions.clearMessage(); mui.pointSettings = null; sheet = Sheet.NONE })
                    }
                    // pack 07 frames 37-46: one leg's review (the same holds fly a real drone in the air), or how the last leg ended
                    // one-tap mission start (core/MissionQuickStart.kt): one card, one hold
                    Sheet.QUICK_START -> {
                        val o = missionOpen
                        if (o == null) { LaunchedEffect(Unit) { sheet = Sheet.NONE } } else {
                            val feel = com.dronesurvey.core.FlightFeel.of(settings.autoFeel)
                            val top = com.dronesurvey.core.AutoSpeed.topMs(t.model, settings.autoTopSpeedMs)
                            val plan = com.dronesurvey.app.ui.mission.quickPlan(o.mission, scanSession, missionRunning, missionProgress, missionShift, missionTakeoff, t, top, feel)
                            val check = FlightSafety.check(FlightAction.TAKEOFF, t)
                            val air = airNotes(app)
                            val weather = weatherCall(app, model)
                            val blockers = listOfNotNull(
                                o.groundProblem,
                                "Read the safety notes first (Menu › Safety › Safety notes).".takeIf { !settings.safetyAcknowledged },
                                "This route passes under a power line. Accept that in Review first.".takeIf {
                                    !missionRunning && com.dronesurvey.core.PowerLineReview.needsAcceptance(o.mission) && !wiresAccepted },
                                check.reason.takeIf { !t.flying && !check.allowed },
                                "Battery must be over ${com.dronesurvey.core.AutoStickGuard.ARM_BATTERY}% to start.".takeIf { (t.batteryPct ?: 0) <= com.dronesurvey.core.AutoStickGuard.ARM_BATTERY },
                                "A scan is running. End it in Scan an area first.".takeIf { scanSession != null && !missionRunning },
                                // a plain lockout (the last run was stopped) is cleared by the hold; these two need the drone landed or a read-back first
                                "Automated sticks are locked: ${sticksView.reason ?: sticksView.auth.label}. Land, then clear it in Auto sticks.".takeIf { sticksView.auth == com.dronesurvey.core.Authority.LAND_FIRST },
                                "Waiting for the drone to confirm the last run's sticks are off.".takeIf { sticksView.auth == com.dronesurvey.core.Authority.UNKNOWN },
                                "The drone is landing or going home.".takeIf { t.landing || t.goingHome },
                            )
                            val warnings = listOfNotNull("The last run stopped: ${sticksView.reason ?: "Stopped."} Holding Start clears that.".takeIf { sticksView.auth == com.dronesurvey.core.Authority.LOCKED }) +
                                com.dronesurvey.core.MissionCheck.warnings(o.mission, t.home?.takeIf { t.homeSet && t.connected && it.valid }, t.model.takeIf { t.connected }) +
                                (if (!t.flying) takeoffWarnings(check, weather, air) else emptyList())
                            val startRecord by app.quickStart.record.collectAsState()
                            com.dronesurvey.app.ui.mission.QuickStartSheet(panel, o.mission, plan, t.flying, feel, top, blockers, warnings,
                                onStart = {
                                    // holding Start accepts every warning on the card: the flight log notes each one
                                    warnings.forEach { app.noteAccepted("Mission start, $it") }
                                    app.companion.mainActed()
                                    app.quickStart.start().also { e -> if (e == null) { sheet = Sheet.NONE } else toast(e) }
                                },
                                onReview = { app.missions.clearMessage(); sheet = Sheet.MISSION }, onClose = { sheet = Sheet.NONE },
                                // the persistent start diagnostic and timeline (docs/START_DIAGNOSTIC.md)
                                record = startRecord, routeRunning = missionRunning, onHold = app.quickStart::holdEvent, exportTimeline = app.quickStart::exportTimeline)
                        }
                    }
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
                            onStartLeg = { app.companion.mainActed(); app.sticks.startLeg().also { e -> if (e == null) sheet = Sheet.NONE } },
                            onClearLock = { app.sticks.clearLock() },
                            onOpenSticks = { app.sticks.refreshFailSafe(); sheet = Sheet.STICKS },
                            onClose = { sheet = Sheet.NONE })
                    }
                    Sheet.COMPANION -> com.dronesurvey.app.companion.CompanionPanel(panel, companionView,
                        onStart = { app.companion.start() }, onStop = { app.companion.stop() }, onMode = { m -> app.companion.setMode(m) },
                        onCamera = { app.companion.cameraButton() }, onReviewPath = { sheet = Sheet.COMPANION_PATH }, onPicture = { m -> app.companion.setPicture(m) },
                        onMoves = { on -> app.companion.setMovesAllowed(on) }, onReviewMove = { sheet = Sheet.COMPANION_MOVE },
                        onSticks = { on -> app.companion.setSticksAllowed(on) },
                        onReviewSticks = { sheet = Sheet.COMPANION_STICKS },
                        onAnswer = app.companion::answer, onForget = app.companion::forgetPhones, onRevoke = app.companion::revoke,
                        onJoin = { if (t.flying) toast("This phone is flying a drone. Use another phone as the second phone.") else { app.companion.stop(); sheet = Sheet.NONE; app.companionClient.open() } },
                        onClose = { sheet = Sheet.NONE })
                    Sheet.COMPANION_PATH -> {
                        val pr = companionView.path
                        if (pr == null) LaunchedEffect(Unit) { sheet = Sheet.NONE }
                        else com.dronesurvey.app.companion.PathReviewPanel(panel, pr, onDecline = { app.companion.declinePath(); sheet = Sheet.NONE },
                            onReview = { val e = app.companion.reviewPath(); if (e != null) toast(e) else { app.missions.clearMessage(); sheet = Sheet.MISSION } },
                            onClose = { sheet = Sheet.NONE })
                    }
                    Sheet.COMPANION_MOVE -> {
                        val mv = companionView.move
                        if (mv == null) LaunchedEffect(Unit) { sheet = Sheet.NONE }
                        // the hold counts as a flight command from this phone, like starting a leg: the camera comes back here
                        else com.dronesurvey.app.companion.MoveAskPanel(panel, mv,
                            onFly = { app.companion.mainActed(); app.companion.flyMove(mv.request.id).also { e -> if (e != null) toast(e) else sheet = Sheet.NONE } },
                            onDecline = { app.companion.declineMove(); sheet = Sheet.NONE }, onClose = { sheet = Sheet.NONE })
                    }
                    Sheet.COMPANION_STICKS -> {
                        val at = companionView.sticksAskAt
                        if (at == null) LaunchedEffect(Unit) { sheet = Sheet.NONE }
                        else com.dronesurvey.app.companion.SticksAskPanel(panel, companionView.peer ?: "The second phone", at, sticksView.remotePct, !settings.demo, sticksView.on,
                            onGive = { app.companion.giveSticks().also { e -> if (e != null) toast(e) else sheet = Sheet.NONE } },
                            onDecline = { app.companion.declineSticks(); sheet = Sheet.NONE }, onClose = { sheet = Sheet.NONE })
                    }
                    Sheet.NONE, Sheet.OFFLINE -> {}
                } }
            }
        }

        // automated sticks' countdown, stick preview and STOP stay on top of everything while a move is on
        // (the Automated sticks panel shows the same countdown, sticks and STOP itself, so the overlay waits while it is open)
        // (a running leg's own bar carries Stop in the route slot instead, so the two never stack; the warning, a stop in progress
        // and an unconfirmed release keep this overlay)
        if ((sheet != Sheet.STICKS || confirm != null) && !(com.dronesurvey.app.ui.mission.legBarShown(sticksView) && confirm == null && sheet == Sheet.NONE)) com.dronesurvey.app.fork.SticksOverlay(sticksView, Modifier.align(Alignment.TopCenter).zIndex(8f).windowInsetsPadding(WindowInsets.displayCutout).padding(top = if (sorted.isNotEmpty()) 104.dp else 92.dp).arKeepOut(arKeep),
            onStop = { app.sticks.stop() }, onOpen = { if (confirm == null) sheet = Sheet.STICKS })

        // on-screen sticks (default off; they fly the demo drone, DJI's simulator or a real drone in the air, untested in real
        // flight): bottom corners of the centre, above the numbers strip so height and speed stay readable, greyed until the
        // guard tracks
        if (sheet != Sheet.STICKS && confirm == null) com.dronesurvey.app.fork.ScreenStickPair(sticksView,
            Modifier.align(Alignment.BottomStart).zIndex(7f).windowInsetsPadding(WindowInsets.displayCutout).padding(start = edges.left + (if (surveyPane) Cockpit.ACTION_W else Cockpit.INSET_W) + 8.dp, bottom = Cockpit.TELEMETRY_H + 6.dp).arKeepOut(arKeep),
            Modifier.align(Alignment.BottomEnd).zIndex(7f).windowInsetsPadding(WindowInsets.displayCutout).padding(end = if (surveyPane) surveyPaneW + 6.dp else edges.right + Cockpit.RAIL_W + 8.dp, bottom = Cockpit.TELEMETRY_H + 6.dp).arKeepOut(arKeep),
        ) { app.sticks.screenSticks(it) }

        // second phone: a small chip says who is watching or has the camera; a suggested path makes it a button (never over a confirm)
        // the chip sits over the top of a sheet: hidden while the sheet it opens is already showing
        if (confirm == null && (companionView.sharing || companionView.peer != null) && !clean && sheet !in setOf(Sheet.COMPANION_STICKS, Sheet.COMPANION_MOVE, Sheet.COMPANION_PATH)) com.dronesurvey.app.companion.CompanionChip(companionView,
            Modifier.align(Alignment.TopStart).zIndex(6f).windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = edges.left + Cockpit.INSET_W + 8.dp, top = Cockpit.STATUS_H + (if (sorted.isNotEmpty()) Cockpit.WARN_BAND else 6.dp)),
            onCamera = { app.companion.cameraButton() },
            onRevoke = { app.companion.revoke() },
            onOpen = { sheet = if (companionView.sticksAskAt != null) Sheet.COMPANION_STICKS else if (companionView.move != null) Sheet.COMPANION_MOVE else if (companionView.path != null) Sheet.COMPANION_PATH else if (sheet == Sheet.COMPANION) Sheet.NONE else Sheet.COMPANION })

        if (sheet == Sheet.OFFLINE) OfflineSheet(app, settings.map.baseId, t.position ?: t.home ?: lastPos ?: app.phoneLocation(),
            blocked = notGrounded(real) || switching || sticksView.active || sticksView.stopShown || confirm != null, toast) { sheet = Sheet.NONE }
    }
}

/** A soft flash when a photo is taken, on the video only: never over the flight buttons, warnings or STOP. */
@Composable
private fun PhotoFlash(modifier: Modifier, flash: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>) {
    Box(modifier.testTag("photo-flash").drawBehind { if (flash.value > 0f) drawRect(Color.White.copy(alpha = flash.value * 0.25f)) })
}

/**
 * Going offline covers the whole screen, flight buttons and STOP included: its own map to pick the area, and the choices beside
 * it. So it is for the ground: [blocked] (the real drone isn't known to be down, or something needs the flight buttons) closes
 * it, and the same rule holds from the menu, Map layers and the checklist. Downloads already started carry on.
 */
@Composable
private fun OfflineSheet(app: AppState, baseId: String, at: LatLon?, blocked: Boolean, toast: (String?) -> Unit, onClose: () -> Unit) {
    if (blocked) LaunchedEffect(Unit) { onClose(); toast("Going offline covers the flight buttons, so it opens once the drone is on the ground.") }
    else Box(Modifier.fillMaxSize().zIndex(7f).windowInsetsPadding(WindowInsets.displayCutout)) { OfflinePanel(app.offline, baseId, at, onClose = onClose) }
}

/**
 * Runs [content] in a lambda of its own, so its code compiles into a separate JVM method. FlyScreenBody's layout
 * lambda is at the 64 KB limit for one method; its list of sheets runs through this. Adds no layout.
 */
@Composable
private fun OwnMethod(content: @Composable () -> Unit) = content()

/**
 * The sheets that work on a picture frozen from the video (inspection notes, Full survey mode and its Measure view).
 * Kept out of FlyScreenBody, whose layout lambda is at the JVM's 64 KB limit for one method.
 */
@Composable
private fun PictureSheets(panel: Modifier, app: AppState, scope: CoroutineScope, sheet: MutableState<Sheet>, freeze: MutableState<Freeze?>,
                          checkFirst: MutableState<Boolean>, fromHub: MutableState<Boolean>, canGrab: Boolean, grabbing: Boolean,
                          toast: (String) -> Unit, freezeNow: ((Freeze) -> Unit) -> Unit, onCloseHub: () -> Unit) {
    when (sheet.value) {
        Sheet.INSPECT -> InspectionPanel(panel, app, grabbing, canGrab = canGrab,
            onMark = { freezeNow { f -> freeze.value = f; sheet.value = Sheet.INSPECT_MARK } }, onClose = onCloseHub, toast = toast)
        Sheet.INSPECT_MARK -> {
            val f = freeze.value
            if (f == null) LaunchedEffect(Unit) { sheet.value = Sheet.INSPECT }
            else MarkProblemView(panel, f, onSave = { box, note -> saveProblem(app, scope, f, box, note, toast); freeze.value = null; sheet.value = Sheet.INSPECT },
                onCancel = { freeze.value = null; sheet.value = Sheet.INSPECT })
        }
        Sheet.FULL_SURVEY -> FullSurveyPanel(panel, app, canMeasure = canGrab && !grabbing, grabbing = grabbing, toast = toast, onOpen = { tool ->
            checkFirst.value = tool == SurveyTool.FIELD_CHECK
            fromHub.value = true
            if (tool == SurveyTool.MEASURE) { freezeNow { f -> freeze.value = f; sheet.value = Sheet.MEASURE }; return@FullSurveyPanel }
            sheet.value = when (tool) {
                SurveyTool.MEASURE -> Sheet.MEASURE
                SurveyTool.GCP, SurveyTool.NAV, SurveyTool.SITES, SurveyTool.PDF, SurveyTool.TESTS -> Sheet.FULL_SURVEY
                SurveyTool.RECORDS, SurveyTool.FIELD_CHECK -> Sheet.SURVEY
                SurveyTool.INSPECT -> Sheet.INSPECT
                SurveyTool.LOGGING -> Sheet.SURVEY_LOGGING
                SurveyTool.VOICE -> Sheet.KML
                SurveyTool.BY_DISTANCE -> { app.missions.clearMessage(); Sheet.MISSION }
            }
        }, onClose = { sheet.value = Sheet.NONE })
        Sheet.MEASURE -> {
            val f = freeze.value
            if (f == null) LaunchedEffect(Unit) { onCloseHub() }
            else MeasureView(panel, app, f, onAgain = { freezeNow { n -> freeze.value = n } }, toast = toast,
                onClose = { freeze.value = null; onCloseHub() })
        }
        else -> {}
    }
}

/** A map button in the flight column (Lidar, Layers; frame 06): 65 x 48 dp, icon over its name, accent while on. */
@Composable
private fun MapToggle(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, description: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.width(65.dp).height(48.dp).clip(shape).background(if (on) p.selected else p.surface.copy(alpha = 0.94f))
        .border(1.5.dp, if (on) p.accent else p.border, shape).clickable(onClick = onClick).semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (on) p.accent else p.text)
        Text(label, color = if (on) p.accent else p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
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
    /** Synthetic view: the frame to draw (null while it can't be placed), whether the view is on, its strength and the tap to change it. */
    synth: com.dronesurvey.core.SyntheticFrame? = null, synthOn: Boolean = false, synthOpacity: Int = 70, tiltKnown: Boolean = true,
    onSynthOpacity: () -> Unit = {},
    /** Where the pin labels keep out of and stay inside ([ArOverlay]). */
    keepOut: Collection<androidx.compose.ui.geometry.Rect> = emptyList(), labelArea: androidx.compose.ui.geometry.Rect? = null,
    /** People and vehicles the spotter found on the picture ([SpotsOverlay]). */
    spots: List<com.dronesurvey.core.Sighting> = emptyList(),
    /** Tap to locate: press and hold the picture; x and y are 0..1 of the picture from its top-left. */
    onHoldAt: ((Double, Double) -> Unit)? = null,
) {
    val p = LocalPalette.current
    val clean = view == com.dronesurvey.core.VideoView.CLEAN
    val hold = Modifier.holdToLocate(onHoldAt != null && !small) { x, y -> onHoldAt?.invoke(x, y) }
    // the survey viewport doesn't depend on the AR pins switch; a clean view draws nothing over the picture
    val overlayOn = !clean && (arOn || view.survey)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            demo -> Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true).then(hold)) {
                // the synthetic view sits between the demo's pretend picture and the AR drawing
                val synthHere = synthOn && !small
                if (synthHere) {
                    ArOverlay(Modifier.fillMaxSize(), pose, fov, emptyList(), arRange, drawSyntheticView = true, view = com.dronesurvey.core.VideoView.CLEAN)
                    SyntheticOverlay(Modifier.fillMaxSize(), synth, synthOpacity)
                }
                ArOverlay(Modifier.fillMaxSize(), pose, fov, if (arOn && !clean) pins else emptyList(), arRange, drawSyntheticView = !synthHere, target = target,
                    extraPins = if (arOn && !clean) airportPins else emptyList(), zoneLines = if (arOn && !clean) zoneLines else emptyList(),
                    onPinTap = if (small) null else onPinTap, onZoneTap = if (small) null else onZoneTap,
                    view = if (!clean && !arOn && !view.survey) com.dronesurvey.core.VideoView.CLEAN else view,
                    hudTop = hudTop, tiltDeg = tiltDeg, tiltReported = tiltReported, aglM = aglM, keepOut = keepOut, labelArea = labelArea)
                if (!small && !clean) GridOverlay(grid, Modifier.fillMaxSize())
                if (!small && !clean) SpotsOverlay(Modifier.fillMaxSize(), spots)
                if (synthHere) SyntheticBadge(Modifier.fillMaxSize(), synth, synthOpacity, hudTop, tiltKnown, onSynthOpacity)
            }
            // while the remote is with DJI Fly there is no video here (pack 01 frame 12)
            switching -> Box(Modifier.fillMaxSize().background(p.base), contentAlignment = Alignment.Center) {
                Text("Waiting for video", color = p.text, fontSize = if (small) 13.sp else 16.sp, fontWeight = FontWeight.Bold)
            }
            live && DjiSupport.available -> Box(Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true).clipToBounds().then(if (videoSeen) hold else Modifier)) {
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
                // the synthetic view is drawn from map data, so it shows even over "Waiting for video" (a picture lost in fog)
                if (synthOn && !small) SyntheticOverlay(Modifier.fillMaxSize(), synth, synthOpacity)
                // nothing is projected over "Waiting for video" (pack 06 frame 26): AR needs a decoded picture to sit on
                if (overlayOn && videoSeen) ArOverlay(Modifier.fillMaxSize(), pose, fov, if (arOn) pins else emptyList(), arRange, drawSyntheticView = false, target = target,
                    extraPins = if (arOn) airportPins else emptyList(), zoneLines = if (arOn) zoneLines else emptyList(),
                    onPinTap = if (small) null else onPinTap, onZoneTap = if (small) null else onZoneTap,
                    view = view, hudTop = hudTop, tiltDeg = tiltDeg, tiltReported = tiltReported, aglM = aglM, keepOut = keepOut, labelArea = labelArea)
                if (!small && videoSeen && !clean) GridOverlay(grid, Modifier.fillMaxSize())
                if (!small && videoSeen && !clean) SpotsOverlay(Modifier.fillMaxSize(), spots, viewCrop.toFloat())
                if (synthOn && !small) SyntheticBadge(Modifier.fillMaxSize(), synth, synthOpacity, hudTop, tiltKnown, onSynthOpacity)
            }
            small -> Box(Modifier.fillMaxSize().background(p.base), contentAlignment = Alignment.Center) {
                Text(if (t.connected) "Waiting for video" else "No video", color = p.secondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            else -> Placeholder(status.ifEmpty { "Plug the remote into the phone and turn on the drone." } +
                "\n\nNo drone? Menu › Settings › Demo mode shows a pretend flight with the map, camera footprint and AR pins.")
        }
    }
}

/** DJI Fly's Android package name. */
const val DJI_FLY_PACKAGE = "dji.go.v5"
/** Key of the warning shown while DJI Fly still holds the remote. */
const val REMOTE_BUSY = "remotebusy"
/** Key of the warning shown while Android hasn't let this app use the plugged-in remote yet. */
const val REMOTE_ALLOW = "remoteallow"

/** The warning pill's right end: how many more there are, or what its tap offers. */
private fun warningMore(rest: List<Warning>, actionName: String?, expanded: Boolean): String = when {
    expanded -> "Less"
    rest.isNotEmpty() && rest.all { it.key.startsWith("zone:") } -> "+${rest.size} DJI notice" + if (rest.size == 1) "" else "s"
    rest.isNotEmpty() -> "+${rest.size} more"
    actionName != null -> actionName
    else -> "Open"
}

/** The Survey view's live camera: as tall as leaves the mission its room. */
private fun surveyVideoH(screenH: Dp): Dp = (screenH - Cockpit.STATUS_H - Cockpit.TELEMETRY_H - 148.dp).coerceIn(72.dp, 150.dp)

/** How long the adjust keys stay open with no tap. */
private const val ADJUST_MS = 12_000L

/** The view selector's list. A view is drawing only: none of these sends anything to the drone or its camera. */
private fun viewChoices(view: com.dronesurvey.core.VideoView, map: Boolean, scope: Boolean, onMap: () -> Unit, onPick: (com.dronesurvey.core.VideoView) -> Unit,
                        onScope: () -> Unit): List<ViewChoice> {
    val cam = !map && !scope
    val v = com.dronesurvey.core.VideoView.STANDARD; val more = com.dronesurvey.core.VideoView.DETAILS; val survey = com.dronesurvey.core.VideoView.SURVEY; val clean = com.dronesurvey.core.VideoView.CLEAN
    return listOf(
        ViewChoice("Camera", "Picture first", DsIcons.Camera, cam && view == v, "video-view-STANDARD") { onPick(v) },
        ViewChoice("Survey", "Map and mission", FlightIcons.Map, map, "view-map", onMap),
        ViewChoice("Details", "Cards and voice note", FlightIcons.Info, cam && view == more, "video-view-DETAILS") { onPick(more) },
        ViewChoice("Survey aids", "Heading and tilt lines", DsIcons.Survey, cam && view == survey, "video-view-SURVEY") { onPick(survey) },
        ViewChoice("Clean", "Flight buttons only", DsIcons.Video, cam && view == clean, "video-view-CLEAN") { onPick(clean) },
        ViewChoice("SVS", "Synthetic terrain", DsIcons.Terrain, scope, "video-view-SVS", onScope),
    )
}

/**
 * Every current warning, in the centre sheet, when the band is tapped (pack 07: count, then a paged list): each on its own
 * full-width row (at least 48 dp tall, in its level's colour, with text and shape as well as colour), and a warning's action,
 * such as Close DJI Fly, as its own full-width 48 dp button under it. Rows page whole ("1 OF 2"); most serious first.
 */
@Composable
private fun WarningList(all: List<Warning>, accepted: Int, modifier: Modifier, actionFor: (Warning) -> Pair<String, () -> Unit>?,
                        meta: ((Warning) -> String?)?, onAccept: (Warning) -> Unit, onAcceptAll: () -> Unit, onShowAccepted: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    PagedSheet("Warnings (${all.size})", onClose, modifier.testTag("warning-list"), icon = DsIcons.Warn, pageKey = all.size,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (accepted > 0) DsButton("Show accepted", null, Modifier.weight(1f).testTag("warning-show-accepted"), style = BtnStyle.QUIET, width = null, onClick = onShowAccepted)
                DsButton(if (all.size == 1) "Accept" else "Accept all", null, Modifier.weight(1f).testTag("warning-accept-all"), style = BtnStyle.ACCENT, width = null, onClick = onAcceptAll)
            }
        }) {
        for (w in all) {
            val bg = severityColor(p, w.severity)
            val fg = if (w.severity == Severity.CAUTION) p.onLight else p.text
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, p.border.copy(alpha = 0.6f), RoundedCornerShape(8.dp))) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("warning-row").padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(if (w.severity == Severity.INFO) DsIcons.Info else DsIcons.Warn, null, Modifier.size(20.dp), tint = fg)
                    Column(Modifier.weight(1f)) {
                        // with the Flight instruments on, the level line also says where it comes from and for how long (same height)
                        val m = meta?.invoke(w)
                        Text(if (m != null) "${w.severity.name} · $m" else w.severity.name, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = if (m != null) Modifier.testTag("warning-meta") else Modifier)
                        Text(w.text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    // beside its warning, so a whole warning fits the list's height
                    DsButton("Accept", null, Modifier.testTag("warning-row-accept"), style = BtnStyle.QUIET, width = 96.dp) { onAccept(w) }
                }
                actionFor(w)?.let { (label, act) ->
                    DsButton(label, DsIcons.Right, Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp).testTag("warning-action"), style = BtnStyle.QUIET, width = null, onClick = act)
                }
            }
        }
        Text("Accepted warnings hide until they change or get worse; the flight log notes them." +
            if (accepted > 0) " $accepted accepted now." else "", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
