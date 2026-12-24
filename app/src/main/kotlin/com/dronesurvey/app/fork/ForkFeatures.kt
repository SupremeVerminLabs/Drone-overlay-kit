package com.dronesurvey.app.fork

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import com.dronesurvey.app.data.Elevation
import com.dronesurvey.core.CalloutPrefs
import com.dronesurvey.core.CalloutTracker
import com.dronesurvey.core.FlightLog
import com.dronesurvey.core.FlightLogFormat
import com.dronesurvey.core.FlightLogRecorder
import com.dronesurvey.core.Footprint
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.PhotoRecord
import com.dronesurvey.core.Sight
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Terrain
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The feature fork's switches, kept apart from the main settings so the fork never changes what main saves. */
data class ForkPrefs(
    val logging: Boolean = true,
    val coverage: Boolean = true,
    val grid: Boolean = false,
    val callouts: Boolean = false,
    val calloutPrefs: CalloutPrefs = CalloutPrefs(),
    val pilotMarker: Boolean = true,
    val aboveGround: Boolean = true,
    val lineOfSight: Boolean = true,
    /** Astra pack 03 R: offer the daily checklist before the first take-off of the day. */
    val checklist: Boolean = true,
    /** The local day (yyyy-MM-dd) the checklist was last done or skipped, and which. */
    val checklistDay: String? = null,
    val checklistResult: String? = null,
    /** Astra pack 03 N: sun times banner and sun direction on the map. */
    val sun: Boolean = false,
    /** Astra pack 03 I: compare the ground along the line home with the drone's return height (read only). */
    val returnCheck: Boolean = true,
    /** Astra pack 03 Q: the repeater payload's weight in grams, as the pilot entered it; null until entered. */
    val payloadG: Int? = null,
    /** Astra pack 03 L: show how much the camera still overlaps the last photo, prompting the next one at 70%. */
    val overlap: Boolean = false,
)

class ForkPrefsStore(context: Context) {
    private val sp = context.getSharedPreferences("fork", Context.MODE_PRIVATE)
    private val _p = MutableStateFlow(load())
    val prefs: StateFlow<ForkPrefs> = _p

    fun update(f: (ForkPrefs) -> ForkPrefs) {
        val n = f(_p.value); _p.value = n
        val c = n.calloutPrefs
        runCatching {
            sp.edit().putString("json", JSONObject().put("log", n.logging).put("cov", n.coverage).put("grid", n.grid).put("voice", n.callouts)
                .put("vBat", c.battery).put("vH", c.height).put("v400", c.legalHeight).put("vLink", c.weakLink).put("vDist", c.distance)
                .put("pilot", n.pilotMarker).put("agl", n.aboveGround).put("los", n.lineOfSight)
                .put("check", n.checklist).put("checkDay", n.checklistDay ?: "").put("checkResult", n.checklistResult ?: "").put("sun", n.sun).put("rth", n.returnCheck).put("payload", n.payloadG ?: -1).put("overlap", n.overlap).toString()).apply()
        }
    }

    private fun load(): ForkPrefs = runCatching {
        val o = JSONObject(sp.getString("json", null) ?: return ForkPrefs())
        ForkPrefs(
            logging = o.optBoolean("log", true), coverage = o.optBoolean("cov", true), grid = o.optBoolean("grid", false), callouts = o.optBoolean("voice", false),
            calloutPrefs = CalloutPrefs(o.optBoolean("vBat", true), o.optBoolean("vH", true), o.optBoolean("v400", true), o.optBoolean("vLink", true), o.optBoolean("vDist", true)),
            pilotMarker = o.optBoolean("pilot", true), aboveGround = o.optBoolean("agl", true), lineOfSight = o.optBoolean("los", true),
            checklist = o.optBoolean("check", true), checklistDay = o.optString("checkDay").ifEmpty { null }, checklistResult = o.optString("checkResult").ifEmpty { null },
            sun = o.optBoolean("sun", false), returnCheck = o.optBoolean("rth", true),
            payloadG = o.optInt("payload", -1).takeIf { it >= 0 }, overlap = o.optBoolean("overlap", false),
        )
    }.getOrDefault(ForkPrefs())
}

/** Lidar answers for the screen: height above the ground under the drone, and line of sight from the pilot (or home). */
data class TerrainInfo(
    val aboveGroundM: Double? = null,
    val sight: Sight? = null,
    /** True when the line of sight starts at the phone; false when the phone's position isn't known and it starts at home. */
    val fromPilot: Boolean = false,
    val lengthM: Double? = null,
    /** The pilot's height above the home point's ground, for the AR pin. */
    val pilotAboveHomeM: Double? = null,
    /** The straight line's ends, metres above sea level: the pilot's eyes (or home) and the drone. */
    val startAltM: Double? = null,
    val endAltM: Double? = null,
)

data class LogSummary(val id: String, val title: String, val startMs: Long, val durationSec: Int, val maxHeightM: Double?, val maxHomeDistM: Double?, val photos: Int, val demo: Boolean)

enum class ExportFormat(val ext: String, val mime: String) { GPX("gpx", "application/gpx+xml"), KML("kml", "application/vnd.google-earth.kml+xml"), CSV("csv", "text/csv") }

/** Everything the feature fork adds, started once with the app. */
class ForkFeatures(private val context: Context, private val scope: CoroutineScope, private val telemetry: StateFlow<Telemetry>, private val elevation: Elevation) {
    val prefs = ForkPrefsStore(context)

    // ---------------- flight logs ----------------

    private val dir = File(context.filesDir, "flightlogs").apply { mkdirs() }
    private var recorder: FlightLogRecorder? = null
    private var lastSaveMs = 0L
    private val _logs = MutableStateFlow<List<LogSummary>>(emptyList())
    val logs: StateFlow<List<LogSummary>> = _logs
    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording
    /** Photos of the flight in progress, or of the last flight until the next take-off: drawn on the map as coverage. */
    private val _coverage = MutableStateFlow<List<PhotoRecord>>(emptyList())
    val coverage: StateFlow<List<PhotoRecord>> = _coverage
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    // ---------------- pilot, terrain, voice ----------------

    private val _pilot = MutableStateFlow<LatLon?>(null)
    val pilot: StateFlow<LatLon?> = _pilot
    private var locationStarted = false
    private val _terrain = MutableStateFlow(TerrainInfo())
    val terrain: StateFlow<TerrainInfo> = _terrain
    /** Pack 03 I: the drone's return-home height as last read from it (set by the app from the drone link; never written). */
    @Volatile var returnSettingM: Int? = null
    private val _returnCheck = MutableStateFlow<com.dronesurvey.core.ReturnCheck?>(null)
    /** Ground along the line home against the return height; null when not flying or switched off. */
    val returnCheck: StateFlow<com.dronesurvey.core.ReturnCheck?> = _returnCheck
    private var lastReturnKey: String? = null
    private var lastReturnMs = 0L
    private val tracker = CalloutTracker()
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val _speechProblem = MutableStateFlow<String?>(null)
    /** Set when the phone has no working text-to-speech, so the voice panel can say so. */
    val speechProblem: StateFlow<String?> = _speechProblem

    init {
        scope.launch { reloadLogs() }
        scope.launch { telemetry.collect { t -> onTelemetry(t) } }
        scope.launch { terrainLoop() }
    }

    private fun onTelemetry(t: Telemetry) {
        val p = prefs.prefs.value
        val now = System.currentTimeMillis()
        // a flight starts with the drone in the air and ends when it reports it's on the ground; a lost link keeps the log open
        if (t.connected && t.flying && p.logging) {
            val r = recorder ?: FlightLogRecorder(newId(now), now, modelLabel(t)).also { recorder = it; _recording.value = true; _coverage.value = emptyList(); lastSaveMs = now }
            r.add(t, now)
            if (now - lastSaveMs > 20_000) { lastSaveMs = now; save(r.snapshot()) }
        } else if (recorder != null && (t.connected && !t.flying || !p.logging)) {
            finishFlight()
        }
        if (p.callouts) {
            tracker.setPrefs(p.calloutPrefs)
            val lines = tracker.update(t)
            if (lines.isNotEmpty()) speak(lines.joinToString(". "))
        } else tracker.update(Telemetry())   // keeps it fresh, so turning it on mid-flight doesn't read out old steps
    }

    private fun finishFlight() {
        val r = recorder ?: return
        recorder = null; _recording.value = false
        val log = r.snapshot()
        scope.launch {
            if (log.points.size >= 2) { save(log); pruneDemo() } else withContext(Dispatchers.IO) { File(dir, log.id + ".csv").delete() }
            reloadLogs()
        }
    }

    /** Called after the drone confirmed a photo: keeps where it was taken and the ground it covered. */
    fun photoTaken(t: Telemetry, footprint: Footprint?) {
        val r = recorder ?: return
        r.addPhoto(t, footprint, System.currentTimeMillis())?.let { _coverage.value = _coverage.value + it }
    }

    private fun modelLabel(t: Telemetry) = if (t.model == com.dronesurvey.core.DroneModel.DEMO) DEMO_MODEL else t.modelName ?: t.model.label
    private fun newId(ms: Long) = SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US).format(Date(ms))

    private fun save(log: FlightLog) {
        val text = FlightLogFormat.toCsv(log)
        scope.launch(Dispatchers.IO) { runCatching { File(dir, log.id + ".csv.tmp").apply { writeText(text); renameTo(File(dir, log.id + ".csv")) } } }
    }

    private suspend fun read(id: String): FlightLog? = withContext(Dispatchers.IO) { runCatching { FlightLogFormat.fromCsv(File(dir, "$id.csv").readText()) }.getOrNull() }

    private suspend fun reloadLogs() {
        val list = withContext(Dispatchers.IO) {
            dir.listFiles { f -> f.name.endsWith(".csv") }.orEmpty().sortedByDescending { it.name }.take(200).mapNotNull { f ->
                runCatching { FlightLogFormat.fromCsv(f.readText()) }.getOrNull()?.let { l ->
                    LogSummary(l.id, FlightLogFormat.title(l), l.startMs, l.durationSec, l.maxHeightM, l.maxHomeDistM, l.photos.size, l.model == DEMO_MODEL)
                }
            }
        }
        _logs.value = list
        // after a restart, show the newest flight's photos until the next take-off
        if (_coverage.value.isEmpty() && recorder == null) list.firstOrNull { !it.demo || telemetry.value.model == com.dronesurvey.core.DroneModel.DEMO }?.let { s -> read(s.id)?.let { _coverage.value = it.photos } }
    }

    /** Demo flights are kept so the logs can be tried with no drone, but only the newest three. */
    private suspend fun pruneDemo() = withContext(Dispatchers.IO) {
        dir.listFiles { f -> f.name.endsWith(".csv") }.orEmpty().sortedByDescending { it.name }
            .filter { f -> runCatching { f.useLines { it.firstOrNull() } }.getOrNull()?.endsWith(",$DEMO_MODEL") == true }.drop(3).forEach { it.delete() }
    }

    /** The flight being recorded now can't be deleted. */
    fun isActive(id: String) = recorder?.id == id

    /** Pack 03 S: a saved flight for replay. Null for the flight being recorded now, or a file that can't be read. */
    suspend fun loadForReplay(id: String): FlightLog? = if (isActive(id)) null else read(id)

    fun delete(id: String) = scope.launch {
        if (recorder?.id == id) return@launch
        withContext(Dispatchers.IO) { File(dir, "$id.csv").delete() }
        reloadLogs()
    }

    fun export(id: String, format: ExportFormat, uri: Uri) = scope.launch {
        try {
            val log = read(id) ?: throw IllegalStateException("That flight log couldn't be read.")
            val text = when (format) {
                ExportFormat.CSV -> FlightLogFormat.toCsv(log)
                ExportFormat.KML -> FlightLogFormat.toKml(log)
                ExportFormat.GPX -> FlightLogFormat.toGpx(log, log.points.firstOrNull()?.let { elevation.cached(it.position) })
            }
            withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: throw IllegalStateException("Couldn't open that place to save.") }
            _message.value = "Saved ${FlightLogFormat.title(log)} as ${format.name}."
        } catch (e: Exception) {
            _message.value = e.message ?: "Couldn't save the file."
        }
    }

    fun clearMessage() { _message.value = null }

    // ---------------- pilot position ----------------

    private val listener = LocationListener { loc: Location -> if (loc.accuracy < 100f) _pilot.value = LatLon(loc.latitude, loc.longitude).takeIf { it.valid } }

    /** Starts phone location updates once location permission has been given (it may come after the first start). */
    @SuppressLint("MissingPermission")
    private fun ensureLocation() {
        if (locationStarted) return
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching {
            for (prov in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (lm.allProviders.contains(prov)) lm.requestLocationUpdates(prov, 2000L, 2f, listener, Looper.getMainLooper())
            }
            locationStarted = true
        }.onFailure { Log.i("DroneSurvey/Fork", "no location yet: ${it.message}") }
    }

    // ---------------- terrain ----------------

    private var lastSightKey: String? = null
    private var lastSightMs = 0L

    private suspend fun terrainLoop() {
        while (true) {
            val p = prefs.prefs.value
            if (p.pilotMarker || p.lineOfSight) ensureLocation()
            runCatching { updateTerrain(p) }.onFailure { Log.w("DroneSurvey/Fork", "terrain: ${it.message}") }
            delay(4000)
        }
    }

    private suspend fun updateTerrain(p: ForkPrefs) {
        val t = telemetry.value
        val pos = t.position?.takeIf { it.valid }
        val home = t.home?.takeIf { it.valid }
        if (!t.connected || pos == null || home == null) { _terrain.value = TerrainInfo(); _returnCheck.value = null; lastReturnKey = null; return }
        val homeGround = elevation.height(home)
        val pilot = _pilot.value
        val pilotGround = pilot?.let { elevation.height(snap(it)) }
        val pilotAboveHome = if (pilotGround != null && homeGround != null) pilotGround - homeGround + Terrain.EYE_M else null
        val agl = if (p.aboveGround) Terrain.aboveGroundM(t.heightM, homeGround, elevation.height(pos)) else null

        var sight = _terrain.value.sight
        var length = _terrain.value.lengthM
        var startAlt = _terrain.value.startAltM
        var endAlt = _terrain.value.endAltM
        val fromPilot = pilot != null && Geo.distanceM(pilot, home) < 5000
        if (p.lineOfSight && t.flying) {
            val from = if (fromPilot) pilot!! else home
            // recompute when the drone or the pilot has moved enough, at most every 8 s: each new point is a USGS lookup
            val key = "${(from.lat * 5000).roundToLong()},${(from.lon * 5000).roundToLong()},${(pos.lat * 3000).roundToLong()},${(pos.lon * 3000).roundToLong()},${((t.heightM ?: 0.0) / 5).roundToLong()}"
            val now = System.currentTimeMillis()
            if (key != lastSightKey && now - lastSightMs > 8000) {
                lastSightKey = key; lastSightMs = now
                val fromGround = if (fromPilot) pilotGround else homeGround
                val samples = Terrain.samples(from, pos, stepM = 30.0, maxPoints = 30)
                val ground = samples.map { (f, ll) -> f to elevation.height(snap(ll)) }
                length = Geo.distanceM(from, pos)
                val droneAlt = if (homeGround != null && t.heightM != null) homeGround + t.heightM!! else null
                startAlt = fromGround?.plus(Terrain.EYE_M); endAlt = droneAlt
                sight = Terrain.lineOfSight(startAlt, endAlt, ground, length)
            }
        } else if (!p.lineOfSight || !t.flying) { sight = null; lastSightKey = null }
        _terrain.value = TerrainInfo(agl, sight, fromPilot, length, pilotAboveHome, startAlt, endAlt)

        // pack 03 I: ground under the straight line home, against the return height; at most every 15 s, when something moved
        if (p.returnCheck && t.flying) {
            val setting = returnSettingM
            val key = "${(pos.lat * 3000).roundToLong()},${(pos.lon * 3000).roundToLong()},${((t.heightM ?: 0.0) / 5).roundToLong()},$setting"
            val now = System.currentTimeMillis()
            if (key != lastReturnKey && now - lastReturnMs > 15_000) {
                lastReturnKey = key; lastReturnMs = now
                val samples = Terrain.samples(home, pos, stepM = 30.0, maxPoints = 30)
                val ground = samples.map { (f, ll) -> f to elevation.height(snap(ll)) }
                _returnCheck.value = com.dronesurvey.core.ReturnSketch.check(setting, t.heightM, homeGround, ground, Geo.distanceM(home, pos))
            }
        } else { _returnCheck.value = null; lastReturnKey = null }
    }

    // ---------------- repeater estimates (pack 03 Q) ----------------

    /** One chosen site's bare-earth line of sight from the drone (at its height now) to an antenna 2 m above the site. */
    data class SiteLink(val name: String, val position: LatLon, val distanceM: Double, val sight: Sight?)

    /** Checks each site; read only, a few USGS lookups per site (cached). Unknown when the drone or home isn't known. */
    suspend fun siteLinks(sites: List<Pair<String, LatLon>>): List<SiteLink> {
        val t = telemetry.value
        val pos = t.position?.takeIf { it.valid }
        val home = t.home?.takeIf { it.valid }
        val homeGround = home?.let { elevation.height(it) }
        val droneAlt = if (homeGround != null && t.heightM != null && t.connected) homeGround + t.heightM!! else null
        return sites.map { (name, ll) ->
            if (pos == null || droneAlt == null) return@map SiteLink(name, ll, pos?.let { Geo.distanceM(it, ll) } ?: 0.0, null)
            val siteGround = elevation.height(snap(ll))
            val samples = Terrain.samples(pos, ll, stepM = 40.0, maxPoints = 30)
            val ground = samples.map { (f, p) -> f to elevation.height(snap(p)) }
            val length = Geo.distanceM(pos, ll)
            SiteLink(name, ll, length, Terrain.lineOfSight(droneAlt, siteGround?.plus(com.dronesurvey.core.Repeater.SITE_ANTENNA_M), ground, length))
        }
    }

    /** About 10 m steps, so nearby lookups share the phone's height cache. */
    private fun snap(p: LatLon) = LatLon(Math.round(p.lat * 10_000) / 10_000.0, Math.round(p.lon * 10_000) / 10_000.0)

    // ---------------- voice ----------------

    private fun speak(text: String) {
        val engine = tts ?: TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale.US
            _speechProblem.value = if (ttsReady) null else "Speech output is unavailable on this phone (no text-to-speech engine)."
        }.also { tts = it }
        if (ttsReady) engine.speak(text, TextToSpeech.QUEUE_ADD, null, "ds-${System.nanoTime()}")
    }

    /** Says one line so the pilot can check the volume. */
    fun testVoice() { speak("Voice call-outs are on") ; if (!ttsReady) scope.launch { delay(1500); speak("Voice call-outs are on") } }

    // ---------------- daily checklist ----------------

    /** Today in the phone's own time zone, for the once-a-day checklist. */
    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** True when the checklist should be offered now: on, not yet done or skipped today. The screen adds the drone-state checks. */
    fun checklistDue(p: ForkPrefs = prefs.prefs.value): Boolean = p.checklist && p.checklistDay != today()

    /** Done or skipped: both only close the panel for today; a skip is never recorded as passed. */
    fun finishChecklist(done: Boolean) = prefs.update { it.copy(checklistDay = today(), checklistResult = if (done) "done" else "skipped") }

    companion object { const val DEMO_MODEL = "Demo" }
}
