package com.dronesurvey.app

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import com.dronesurvey.app.data.Elevation
import com.dronesurvey.app.data.KmlLibrary
import com.dronesurvey.app.data.SettingsStore
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.app.drone.DroneSource
import com.dronesurvey.core.FlyZoneView
import com.dronesurvey.core.FlyZones
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Everything that lives as long as the app: settings, KML files, heights, and which drone (real or demo) is shown. */
class AppState(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // Local data mode is set before anything below can go online (the map's client among them)
    val settings = SettingsStore(context).also { com.dronesurvey.app.data.LocalData.set(it.settings.value.localData) }
    val offlineHeights = com.dronesurvey.app.data.OfflineHeights(context)
    val elevation = Elevation(context, offlineHeights)
    /** Area ground heights for the synthetic view (AWS Terrain Tiles, cached on the phone; Going offline areas first). */
    val terrainTiles = com.dronesurvey.app.data.TerrainTiles(context, offlineHeights)
    val synthTerrain = com.dronesurvey.app.data.SyntheticTerrainSource(terrainTiles, scope)
    /** The phone's own GPS, shown on the map and used for pins when no drone is linked. */
    val phoneGps = com.dronesurvey.app.data.PhoneGps(context)
    val airports = com.dronesurvey.app.data.AirportData(context)
    val kml = KmlLibrary(context, elevation)
    /** Spoken field notes: the microphone, their audio files and playback. Never touches the drone. */
    val voiceNotes = com.dronesurvey.app.data.VoiceNoteStore(context)
    val offline = com.dronesurvey.app.data.GoingOffline(context, run { com.dronesurvey.app.data.MapNetwork.install(context); com.dronesurvey.app.data.OfflineMaps(context) }, offlineHeights, elevation, kml)
    val updater = com.dronesurvey.app.update.Updater(context)
    /** Where each photo and video was taken and which way the camera pointed. On the phone only. */
    val survey = com.dronesurvey.app.data.SurveyLog(context)
    /** Full survey mode: survey info, photo numbers, field tags and the way places are written, put on each new survey record. */
    val surveyMode = com.dronesurvey.app.data.SurveyModeStore(context).also { m -> survey.stamp = m::stamp }
    init { com.dronesurvey.app.data.PhotoPreviews.dir = java.io.File(context.filesDir, "survey/previews") }
    /** Ground control points placed by standing on each marker with the phone (Full survey mode). */
    val controlPoints = com.dronesurvey.app.data.ControlPoints(context)
    /** Places surveyed over several visits, with the mine form; and the survey PDF (Full survey mode). */
    val sites = com.dronesurvey.app.data.SiteStore(context)
    /** docs/FLIGHT_TESTS.md as built into the app, with the pilot's answers (Full survey mode › Flight tests). */
    val flightTests = com.dronesurvey.app.data.FlightTestStore(context)
    /** Saved flight checks (Menu › Aircraft › Flight check), and the note taken of a stretch flown by hand. Both only watch. */
    val flightChecks = com.dronesurvey.app.data.FlightCheckStore(context)
    val flownNote = com.dronesurvey.app.data.FlownNote(this)
    /** The last photo on this link: its shutter's answer and its file, for the ground check. */
    val photoProof = MutableStateFlow(com.dronesurvey.core.PhotoProof())
    /** Problems marked on stills from the video, with a box and a note, for the inspection report. On the phone only. */
    val inspections = com.dronesurvey.app.data.InspectionNotes(context)
    val weather = com.dronesurvey.app.data.WebCheck(context, "weather", com.dronesurvey.core.FlightWeather::parse) { com.dronesurvey.app.data.WebCheck.get(com.dronesurvey.core.FlightWeather.url(it)) }
    val airspace = com.dronesurvey.app.data.WebCheck(context, "airspace", com.dronesurvey.core.AirspaceCheck::parse) { at ->
        val body = com.dronesurvey.app.data.WebCheck.get(com.dronesurvey.core.AirspaceCheck.url(at))
        // the FAA answers "no grid" for the whole world, so an empty answer only counts near a US airport
        // shortcut: the nearest airport decides the country, so it can be wrong right at a border; use a border outline if that matters
        if (com.dronesurvey.core.AirspaceCheck.parse(body) == com.dronesurvey.core.Airspace.NoGrid && airports.nearestCountry(at) !in com.dronesurvey.core.AirspaceCheck.US)
            com.dronesurvey.core.AirspaceCheck.OUTSIDE_US else body
    }
    /** FAA temporary flight restrictions within 30 miles, cut down on the IO thread (the FAA sends the whole country). */
    val tfrs = com.dronesurvey.app.data.WebCheck(context, "tfrs", com.dronesurvey.core.TfrCheck::decode) { at ->
        val shapes = com.dronesurvey.app.data.WebCheck.get(com.dronesurvey.core.TfrCheck.SHAPES_URL)
        // the list only adds the type and dates; the shapes alone still warn
        val list = runCatching { com.dronesurvey.app.data.WebCheck.get(com.dronesurvey.core.TfrCheck.LIST_URL) }.getOrNull()
        com.dronesurvey.core.TfrCheck.encode(com.dronesurvey.core.TfrCheck.parseFaa(shapes, list, at) ?: throw java.io.IOException("unreadable TFR answer"))
    }
    /** Manned aircraft round the drone from adsb.lol. Only the place is sent. */
    val traffic = com.dronesurvey.app.data.WebCheck(context, "traffic", com.dronesurvey.core.Traffic::parse) { com.dronesurvey.app.data.WebCheck.get(com.dronesurvey.core.Traffic.url(it)) }
    /** Telemetry to a laptop as MAVLink (Menu › Share); off until started there, and off again after a restart. */
    // The system id comes from this install's Android ID (only 249 values, so nothing about the phone can be read back from it).
    @SuppressLint("HardwareIds")
    val mavlink = com.dronesurvey.app.data.MavlinkSender(scope, { telemetry.value }, {
        val t = telemetry.value
        t.home?.takeIf { t.homeSet && it.valid }?.let { elevation.cached(it) }?.let { it + (t.heightM ?: 0.0) }
    }, com.dronesurvey.core.MavlinkOut.systemId(android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID)))
    /** Game controller buttons (core/Gamepad.kt), from MainActivity to the flying screen, which runs them like its own buttons. */
    val gamepad = kotlinx.coroutines.flow.MutableSharedFlow<com.dronesurvey.core.PadAction>(extraBufferCapacity = 8)
    /** Other drones heard through their Remote ID, while Menu > Safety > Other drones is on. Listening only. */
    val remoteId = com.dronesurvey.app.data.RemoteIdScanner(context)
    /** Open screens that want plane positions on the ground (the feed allows 500 lookups a day, so only in flight otherwise). */
    val trafficWanted = MutableStateFlow(0)
    val flightLog = com.dronesurvey.app.data.FlightLog(context)
    /** The latest wind reading from the drone's lean while hovering ([com.dronesurvey.core.WindAloft]); null until it has hovered still. */
    val windAloft = MutableStateFlow<com.dronesurvey.core.WindReading?>(null)
    /** Each flight's detailed track (five points a second), saved from the flight log as a CSV for Airdata. On the phone only. */
    val tracks = com.dronesurvey.app.data.FlightTracks(context)
    private val recorder = com.dronesurvey.core.FlightRecorder()
    /** The flight being recorded now (with its power graph), or null on the ground. */
    val liveFlight = MutableStateFlow<com.dronesurvey.core.Flight?>(null)
    /** Power line bypass stretches already noted on this flight (core PowerLineBypassLog). */
    private val bypassLogged = HashSet<String>()
    /** Pre-flight items ticked by hand. Cleared at every take-off, so old ticks never count for the next flight. */
    val ticks = MutableStateFlow<Set<String>>(emptySet())
    /** Checklist rows the pilot accepted, with what each said then ([com.dronesurvey.core.Preflight.ackMark]). Cleared at take-off. */
    val checkAccepted = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Banner warnings the pilot accepted ([com.dronesurvey.core.WarningAcks]). Hidden only; for this run of the app. */
    val warningAcks = MutableStateFlow<Map<String, com.dronesurvey.core.WarningAck>>(emptyMap())

    /** Hides a banner warning until it changes, and notes it in the flight log. */
    fun acceptWarning(w: com.dronesurvey.core.Warning) {
        warningAcks.value = com.dronesurvey.core.WarningAcks.accept(warningAcks.value, w, System.currentTimeMillis())
        noteAccepted("${w.severity.name.lowercase().replaceFirstChar { it.uppercase() }}: ${w.text}")
    }

    /** Marks a checklist row accepted until its answer changes, and notes it in the flight log. */
    fun acceptCheck(i: com.dronesurvey.core.CheckItem) {
        checkAccepted.value = checkAccepted.value + (i.key to com.dronesurvey.core.Preflight.ackMark(i))
        noteAccepted("Checklist, ${i.label}: ${i.detail}")
    }

    /** "14:02:11 Accepted: ..." on the flight in the air, else on the next one. */
    fun noteAccepted(what: String) {
        val line = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + " Accepted: " + what
        scope.launch { if (recorder.note(line)) recorder.current?.let { flightLog.save(it) } }
    }
    private var demo: DemoDrone? = null

    private val _source = MutableStateFlow<DroneSource>(DjiDrone)
    val source: StateFlow<DroneSource> = _source

    @OptIn(ExperimentalCoroutinesApi::class)
    val telemetry = _source.flatMapLatest { it.telemetry }.stateIn(scope, SharingStarted.Eagerly, DjiDrone.telemetry.value)
    /** What the drone's sensors report about themselves, for the sensor check. Read only. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val sensors = _source.flatMapLatest { it.sensors }.stateIn(scope, SharingStarted.Eagerly, com.dronesurvey.core.SensorReadings())
    /** The last in-air hover check's results on this run of the app (null: none yet). */
    val hoverResults = MutableStateFlow<List<com.dronesurvey.core.SensorRow>?>(null)
    @OptIn(ExperimentalCoroutinesApi::class)
    val status = _source.flatMapLatest { it.status }.stateIn(scope, SharingStarted.Eagerly, "")
    @OptIn(ExperimentalCoroutinesApi::class)
    private val mediaFiles = _source.flatMapLatest { it.mediaFiles }

    /** DJI fly zones round the drone (or the phone), DJI's fly-zone messages and the pilot's DJI account. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val flyZones = _source.flatMapLatest { it.flyZones }.stateIn(scope, SharingStarted.Eagerly, FlyZoneView())
    /** Fly-zone messages the pilot tapped "I understand" on. A message that stops and comes back later is shown again. */
    private val _acked = MutableStateFlow<Set<String>>(emptySet())
    val acknowledgedZoneNotices: StateFlow<Set<String>> = _acked
    fun acknowledgeZoneNotice(key: String) { _acked.value = _acked.value + key }

    /** The drone's path this session, thinned to a point every couple of metres. */
    private val _track = MutableStateFlow<List<LatLon>>(emptyList())
    val track: StateFlow<List<LatLon>> = _track

    // ---- missions (from the feature fork): planner .dsmission files, missions made in the field, and automated sticks ----
    /** Where the pilot is standing (phone GPS), for the field mission builder and the route's takeoff guess. Read only. */
    private val pilotAt: StateFlow<com.dronesurvey.core.LatLon?> = phoneGps.fix.map { it?.position }.stateIn(scope, SharingStarted.Eagerly, null)
    /** The route being flown: a mission's waypoints become these spots. Nothing here moves the drone. */
    val scan = com.dronesurvey.app.fork.ScanFeatures(context, scope, telemetry, elevation, pilotAt)
    /** Planner missions (.dsmission). Opening one flies nothing; legs fly only through automated sticks, after the pilot's confirm. */
    val missions = com.dronesurvey.app.fork.MissionFeatures(context, scope, telemetry, scan, elevation)
    /** Make a mission in the field (the planner's four modes) and open it in the same review. Flies nothing. */
    val fieldMissions = com.dronesurvey.app.fork.FieldMissionFeatures(context, scope, telemetry, elevation, pilotAt, missions)
    /** Models: review copies (.dsreview) made on the PC, opened to look at only. Nothing here talks to the drone. */
    val reviews = com.dronesurvey.app.data.ReviewCopies(context, scope)
    /** Phone maps (.dsmap): the planner's overhead pictures, kept for offline use and drawn on the map. Looking only. */
    val phoneMaps = com.dronesurvey.app.data.PhoneMaps(context)
    /** Automated sticks: off at every start; a lockout is kept across restarts. Every move needs the pilot to arm and start it. */
    val sticks = com.dronesurvey.app.fork.AutoSticksController(scope, source, telemetry,
        context.getSharedPreferences("autosticks", Context.MODE_PRIVATE), { scan.session.value }, { i -> missions.arrivalNote(i) }, { missions.legBlock() },
        // fly-through lines: guided scans only (a planner mission's waypoints can ask for actions on arrival), and only when switched on
        linesAllowed = { settings.settings.value.flyThroughLines && scan.session.value?.id?.endsWith("-mission") == false &&
            scan.session.value?.plan?.settings?.capture != com.dronesurvey.core.ScanCapture.DISTANCE },
        shoot = { i -> linePhoto(i) },
        wires = { missions.open.value?.mission?.powerLines.orEmpty() },
        retraceAllowed = { settings.settings.value.retraceReturn },
        topSpeed = { settings.settings.value.autoTopSpeedMs },
        obstacleSlow = { settings.settings.value.obstacleSlow },
        feel = { com.dronesurvey.core.FlightFeel.of(settings.settings.value.autoFeel) },
        fightWind = { settings.settings.value.fightWind },
        passed = { i -> scan.markDone(i) },
        photoAt = { i -> missions.running() && missions.open.value?.mission?.route?.getOrNull(i)?.takesPhoto == true })

    /** One-tap mission start: the Start mission card's hold (core/MissionQuickStart.kt). */
    val quickStart = com.dronesurvey.app.fork.QuickStartRunner(scope, source, telemetry, missions, sticks)

    /** A fly-through line asked for spot [i]'s photo: shoot it, log it and count it for that spot; a miss goes in the run log. */
    private fun linePhoto(i: Int) {
        val asked = android.os.SystemClock.elapsedRealtime()
        _source.value.shootPhoto { e ->
            scope.launch {
                val ms = android.os.SystemClock.elapsedRealtime() - asked
                if (e != null) { sticks.record("Photo for spot ${i + 1} missed after $ms ms: $e"); return@launch }
                recordCapture(com.dronesurvey.core.CaptureKind.PHOTO)
                scan.lineShot(i, telemetry.value)
                sticks.record("Photo for spot ${i + 1} saved after $ms ms")
            }
        }
    }

    /** The drone's own low-battery return home countdown, shown and spoken (read only; core/LowBattery.kt). */
    val lowBatteryWatch = com.dronesurvey.app.fork.LowBatteryWatch(context, scope, telemetry)
    val lowBattery: StateFlow<com.dronesurvey.core.LowBatteryAlert?> get() = lowBatteryWatch.alert
    // ---- second phone (docs/COMPANION.md): sharing this phone's flight, or watching another phone's ----
    /** This phone as the main phone: shares video and telemetry, lends the camera, takes pins and suggested paths. Never flies. */
    val companion = com.dronesurvey.app.companion.CompanionHost(this, context)
    /** This phone as the second phone: watches another phone's flight. */
    val companionClient = com.dronesurvey.app.companion.CompanionClient(context)

    init {
        // photos by distance (core/HandMapping.kt): the scan asks for single photos; the pilot flies
        scan.shooter = { done -> _source.value.shootPhoto(done) }
        scan.onAutoPhoto = { recordCapture(com.dronesurvey.core.CaptureKind.PHOTO) }
        scan.minIntervalS = { _source.value.camera.value.let { com.dronesurvey.core.CameraProfiles.minIntervalSec(it.model, it.values).toDouble() } }
        scan.cameraBlock = {
            when (_source.value.camera.value[com.dronesurvey.core.CamKey.PHOTO_MODE]) {
                null, "PHOTO_SINGLE", "PHOTO_HIGH_RESOLUTION" -> null
                else -> "Set the camera to Single photo first (Camera settings › Photo): photos by distance take one photo at a time."
            }
        }
        missions.log = { line -> sticks.record(line) }
        // mission time estimates follow the pilot's Top speed and feel (core/Mission.kt FlightPace)
        scope.launch {
            settings.settings.collect { st ->
                com.dronesurvey.core.FlightPace.topMs = com.dronesurvey.core.AutoSpeed.topMs(telemetry.value.model, st.autoTopSpeedMs)
                com.dronesurvey.core.FlightPace.feel = com.dronesurvey.core.FlightFeel.of(st.autoFeel)
            }
        }
        DjiDrone.start(context)
        setDemo(settings.settings.value.demo)
        scope.launch {
            telemetry.collect { t ->
                val p = t.position ?: return@collect
                if (!t.flying) return@collect
                val last = _track.value.lastOrNull()
                if (last == null || Geo.distanceM(last, p) > 2.0) _track.value = (_track.value + p).takeLast(5000)
            }
        }
        scope.launch {
            var savedAt = 0L
            telemetry.collect { t ->
                // a last value from the drone that was just switched away from isn't this drone's flight
                val demo = t.model == com.dronesurvey.core.DroneModel.DEMO
                if (demo != (_source.value is DemoDrone)) return@collect
                val now = System.currentTimeMillis()
                val fresh = recorder.current == null
                recorder.observe(t, now, demo)?.let { flightLog.save(it) }
                liveFlight.value = recorder.current
                val f0 = recorder.current ?: return@collect
                // a hover check from before this take-off (or on the demo drone) no longer says anything about this flight
                if (fresh) { ticks.value = emptySet(); checkAccepted.value = emptyMap(); hoverResults.value = null; bypassLogged.clear() }
                // a planned under-pass on an estimated wire height (the planner's bypass): noted once per flight when the
                // drone comes near it (core PowerLineBypassLog). Watching only; nothing is sent to the drone.
                // the spot the running mission flies to next (its route index), or null when no mission is running
                val target = if (missions.running()) scan.session.value?.targetSpot?.index else null
                val due = com.dronesurvey.core.PowerLineBypassLog.due(missions.open.value?.mission, t.position?.takeIf { it.valid }, target, bypassLogged,
                    java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(now)))
                for (d in due) { bypassLogged += d.key; recorder.note(d.text) }
                val f = if (due.isEmpty()) f0 else (recorder.current ?: f0).also { liveFlight.value = it }
                if (due.isNotEmpty()) flightLog.save(f)
                // saved while flying too, so a flight isn't lost if the app stops
                if (fresh || now - savedAt > 30_000) { savedAt = now; flightLog.save(f) }
            }
        }
        // wind at the drone, from how far it leans while hovering (advice only; the last reading is kept after landing)
        scope.launch {
            val est = com.dronesurvey.core.WindAloft.Estimator()
            telemetry.collect { t -> est.feed(t, System.currentTimeMillis())?.let { windAloft.value = it } }
        }
        // weather and airspace for the next take-off: looked up on the ground only, and again when old or the place changed
        scope.launch {
            while (isActive) {
                if (!telemetry.value.flying) refreshChecks(force = false)
                delay(if (checkPlace() == null) 5_000 else 60_000)
            }
        }
        // TFRs every 15 min (in the air too: a new one can appear during a flight); planes every 15 s in flight with a real
        // drone, or while a screen asks for them. A failed try waits a minute, so no signal doesn't hammer either service.
        scope.launch {
            var tfrTriedAt = 0L
            while (isActive) {
                val at = checkPlace()
                val now = System.currentTimeMillis()
                if (at != null && now - tfrTriedAt > 2 * 60_000L && tfrs.saved.value?.current(at, now, com.dronesurvey.core.TfrCheck.REFRESH_MS, 10_000.0) != true) {
                    tfrTriedAt = now; tfrs.refresh(at)
                }
                val t = telemetry.value
                if (at != null && ((t.flying && _source.value !is DemoDrone) || trafficWanted.value > 0)) traffic.refresh(at)
                delay(if (traffic.problem.value != null) 60_000 else com.dronesurvey.core.Traffic.POLL_MS)
            }
        }
        // Remote ID listening follows its switch; the demo drone has a pretend neighbour so the screens can be tried
        scope.launch {
            while (isActive) {
                val on = settings.settings.value.remoteIdListen
                if (on && !remoteId.listening.value) remoteId.start() else if (!on && remoteId.listening.value) remoteId.stop()
                val now = System.currentTimeMillis()
                val t = telemetry.value
                if (on && _source.value is DemoDrone) (t.home?.takeIf { t.homeSet } ?: t.position)?.takeIf { it.valid }?.let { remoteId.feedDemo(it, now) }
                remoteId.tick(now)
                delay(1_000)
            }
        }
        // the Airdata track: watches the telemetry five times a second (never commands the drone)
        scope.launch {
            while (isActive) { tracks.tick(telemetry.value, telemetryAgeMs(), survey.ground, phoneGps.fix.value?.position); delay(com.dronesurvey.core.TrackRecorder.INTERVAL_MS) }
        }
        scope.launch { telemetry.map { it.home to it.position }.collect { (h, p) -> kml.setReference(h, p) } }
        // a photo from before this link, or from another drone, proves nothing about this one
        scope.launch { telemetry.map { it.connected to it.modelName }.distinctUntilChanged().collect { photoProof.value = com.dronesurvey.core.PhotoProof() } }
        // the drone's file name for each capture, matched to its survey record
        scope.launch { mediaFiles.collect { f ->
            if (f.kind == com.dronesurvey.core.SurveyRecords.FileKind.PHOTO) photoProof.value = photoProof.value.file(android.os.SystemClock.elapsedRealtime())
            survey.onMediaFile(f, telemetry.value, _source.value is DemoDrone, cameraSetting(), settings.settings.value.surveySave, zoomFactor())
        } }
        // survey samples for video clips: watches the camera's recording state a few times a second (never commands it)
        scope.launch {
            while (isActive) {
                survey.clips.tick(telemetry.value, telemetryAgeMs(), settings.settings.value.surveySave,
                    com.dronesurvey.core.ClipRecorder.Meta(_source.value is DemoDrone, BuildConfig.VERSION_NAME, cameraSetting(), survey.ground, zoomFactor()))
                delay(250)
            }
        }
        scope.launch { flyZones.collect { v -> val now = v.notices.map { it.key }.toSet(); if (!now.containsAll(_acked.value)) _acked.value = _acked.value.intersect(now) } }
        // read the fly zones round the drone, or round the phone before a drone is linked; again when it moves far or the list is old
        scope.launch {
            while (isActive) {
                val at = telemetry.value.position?.takeIf { it.valid } ?: phoneLocation()
                if (at != null && FlyZones.needsReload(flyZones.value, at, System.currentTimeMillis())) _source.value.refreshZones(at)
                delay(5_000)
            }
        }
    }

    /** Where the weather and airspace checks are for: the drone, or the phone when no drone is linked. */
    fun checkPlace(): LatLon? = telemetry.value.position?.takeIf { it.valid } ?: phoneLocation()

    fun refreshChecks(force: Boolean) {
        val at = checkPlace() ?: return
        val now = System.currentTimeMillis()
        if (force || weather.saved.value?.current(at, now, 15 * 60_000L, 5_000.0) != true) scope.launch { weather.refresh(at) }
        if (force || airspace.saved.value?.current(at, now, 60 * 60_000L, com.dronesurvey.core.AirspaceCheck.MAX_MOVE_M) != true) scope.launch { airspace.refresh(at) }
        if (force || tfrs.saved.value?.current(at, now, com.dronesurvey.core.TfrCheck.REFRESH_MS, 10_000.0) != true) scope.launch { tfrs.refresh(at) }
    }

    /** The drone's height above sea level in feet, for how high planes are above it: home ground (cached) plus its height. */
    fun droneAltFt(): Double? {
        val t = telemetry.value
        val ground = t.home?.takeIf { t.homeSet && it.valid }?.let { elevation.cached(it) } ?: return null
        return (ground + (t.heightM ?: 0.0)) * 3.28084
    }

    /** One plane lookup now (opening the take-off hold or the planes screen), unless the last one is still current. */
    fun refreshTraffic(force: Boolean) {
        val at = checkPlace() ?: return
        if (force || traffic.saved.value?.current(at, System.currentTimeMillis(), com.dronesurvey.core.Traffic.MAX_AGE_MS / 3, com.dronesurvey.core.Traffic.MAX_MOVE_M) != true)
            scope.launch { traffic.refresh(at) }
    }

    fun setCrashReports(on: Boolean) {
        settings.update { it.copy(crashReports = on) }
        CrashReports.set(context, on)
    }

    /** Local data mode on: the app's own fetches and uploads stop, and a live stream going out is stopped. DJI's SDK is left alone. */
    fun setLocalData(on: Boolean) {
        settings.update { it.copy(localData = on) }
        com.dronesurvey.app.data.LocalData.set(on)
        CrashReports.set(context, settings.settings.value.crashReports)
        if (on && DjiDrone.liveStream.value.streaming) DjiDrone.stopLiveStream()
        // the panels' "off because of Local data mode" lines go at the next lookup
        if (!on) refreshChecks(force = true)
    }

    fun setDemo(on: Boolean) {
        recorder.stop()?.let { flightLog.save(it) }
        liveFlight.value = null
        // a clip being logged belongs to the drone shown until now
        survey.clips.sourceChanged()
        tracks.sourceChanged()
        settings.update { it.copy(demo = on) }
        _track.value = emptyList()
        hoverResults.value = null
        if (on) {
            val d = DemoDrone(phoneLocation() ?: DEFAULT_DEMO_CENTER).also { it.start() }
            demo?.stop(); demo = d; _source.value = d
        } else {
            demo?.stop(); demo = null; _source.value = DjiDrone
        }
    }

    fun clearTrack() { _track.value = emptyList() }

    /** Logs a photo, or a video start or stop, that just went through, with the telemetry of this moment. Null when survey saving is off. */
    fun recordCapture(kind: com.dronesurvey.core.CaptureKind): com.dronesurvey.core.SurveyRecord? {
        if (kind == com.dronesurvey.core.CaptureKind.PHOTO) photoProof.value = photoProof.value.shutter(android.os.SystemClock.elapsedRealtime())
        return if (!settings.settings.value.surveySave) null else survey.capture(kind, telemetry.value, _source.value is DemoDrone, cameraSetting(), zoomFactor())
    }

    /**
     * How old the drone's telemetry is, for the survey log and strip: the demo drone publishes continuously; the real one
     * stamps each flight-controller update with the phone's clock. Null when unknown (treated as not live).
     */
    fun telemetryAgeMs(): Long? {
        val t = telemetry.value
        return when {
            !t.connected -> null
            _source.value is DemoDrone -> 0L
            t.timestampMs > 0 -> (System.currentTimeMillis() - t.timestampMs).coerceAtLeast(0)
            else -> null
        }
    }

    /**
     * The digital zoom in the recorded file (1.0 = none), or null while it is uncertain: saved with each survey record and
     * sample. The app's own crop of the video view isn't recorded, so it isn't counted.
     */
    private fun zoomFactor(): Double? = com.dronesurvey.core.ZoomFlow.recordedFactor(_source.value.camera.value)

    /** The photo or video mode the drone's camera is set to (PHOTO_SINGLE, VIDEO_NORMAL...), when known. */
    private fun cameraSetting(): String? {
        val c = _source.value.camera.value
        return c[if (telemetry.value.cameraMode == com.dronesurvey.core.CameraMode.PHOTO) com.dronesurvey.core.CamKey.PHOTO_MODE else com.dronesurvey.core.CamKey.VIDEO_MODE]
    }

    @SuppressLint("MissingPermission")
    fun phoneLocation(): LatLon? = (phoneGps.fix.value?.position ?: runCatching {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }?.let { LatLon(it.latitude, it.longitude) }
    }.getOrNull()?.takeIf { it.valid }).also { DjiDrone.fallbackLocation = it ?: DjiDrone.fallbackLocation }

    companion object {
        /** Georgetown, California: where demo mode circles if the phone's location isn't known. */
        val DEFAULT_DEMO_CENTER = LatLon(38.9071, -120.8388)
    }
}
