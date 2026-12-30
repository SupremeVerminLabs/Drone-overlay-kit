package com.dronesurvey.app.fork

import android.content.Context
import android.net.Uri
import android.util.Log
import com.dronesurvey.app.data.Elevation
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.Geo
import com.dronesurvey.core.HandMapping
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.PhotoTrigger
import com.dronesurvey.core.ScanCapture
import com.dronesurvey.core.ScanFormat
import com.dronesurvey.core.ScanGuide
import com.dronesurvey.core.ScanPattern
import com.dronesurvey.core.ScanPlan
import com.dronesurvey.core.ScanPlanner
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.ScanSettings
import com.dronesurvey.core.ScanShot
import com.dronesurvey.core.ScanSpot
import com.dronesurvey.core.Telemetry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A finished scan kept for exporting later. */
data class ScanSummary(val id: String, val createdMs: Long, val done: Int, val total: Int, val photos: Int)

/** Pack 04 frame 17: what a hand-over zip held, shown only after the file was really written (never on a picker cancel). */
data class ScanReceipt(val id: String, val files: List<String>, val photos: Int)

/**
 * Guided scan (feature fork): the area being drawn, the plan for it with lidar heights, the scan in progress, and the
 * hand-over files. Nothing here sends anything to the drone: the pilot flies, the app only points the way and keeps count.
 */
class ScanFeatures(
    private val context: Context, private val scope: CoroutineScope, private val telemetry: StateFlow<Telemetry>,
    private val elevation: Elevation, private val pilot: StateFlow<LatLon?>,
) {
    private val dir = File(context.filesDir, "scans").apply { mkdirs() }
    private val activeFile = File(dir, "active.scan")
    private val sp = context.getSharedPreferences("scan", Context.MODE_PRIVATE)

    /** The 3D results brought back from WebODM or Meshroom, and the one open in the viewer. */

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<ScanSettings> = _settings
    private val _draft = MutableStateFlow<List<LatLon>>(emptyList())
    /** The area's corners, in the order tapped. */
    val draft: StateFlow<List<LatLon>> = _draft
    private val _drawing = MutableStateFlow(false)
    val drawing: StateFlow<Boolean> = _drawing
    private val _preview = MutableStateFlow<ScanPlan?>(null)
    /** The plan for the drawn area and settings, before a scan starts. */
    val preview: StateFlow<ScanPlan?> = _preview
    private val _terrain = MutableStateFlow<String?>(null)
    /** "Looking up ground heights…" while lidar answers are coming in. */
    val terrainStatus: StateFlow<String?> = _terrain
    private val _session = MutableStateFlow<ScanSession?>(null)
    val session: StateFlow<ScanSession?> = _session
    private val _guiding = MutableStateFlow(false)
    /** True while the lead-to-spot card shows on the flying screen. */
    val guiding: StateFlow<Boolean> = _guiding
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private val _receipt = MutableStateFlow<ScanReceipt?>(null)
    val receipt: StateFlow<ScanReceipt?> = _receipt
    private val _past = MutableStateFlow<List<ScanSummary>>(emptyList())
    val past: StateFlow<List<ScanSummary>> = _past

    private val _autoPhotos = MutableStateFlow(false)
    /** Photos by distance: true while the app takes the photos along the line. Off at every start; the pilot turns it on. */
    val autoPhotos: StateFlow<Boolean> = _autoPhotos

    /** Asks the drone for one photo (set by AppState); the answer is null when it went through, else why not. */
    var shooter: ((done: (String?) -> Unit) -> Unit)? = null
    /** Logs a distance photo in the survey log, as the shutter button does. */
    var onAutoPhoto: () -> Unit = {}
    /** The camera's shortest gap between photos, seconds (CameraProfiles.minIntervalSec), for the drone connected. */
    var minIntervalS: () -> Double = { 2.0 }
    /** Why the camera can't take distance photos as set (a Timed shot or burst mode), or null. */
    var cameraBlock: () -> String? = { null }
    private var trigger = PhotoTrigger()
    /** The line (an index into HandMapping.lines) the drone was last seen on, for moving on past its end. */
    private var flownLine = -1
    private val _note = MutableStateFlow<String?>(null)
    /** A short note for the flying screen from photos by distance (a missed photo, a camera mode to change). */
    val note: StateFlow<String?> = _note
    fun clearNote() { _note.value = null }

    private var previewJob: Job? = null
    /** The home point the active scan's heights were last measured from. */
    private var rebasedHome: LatLon? = null

    init {
        scope.launch {
            val s = withContext(Dispatchers.IO) { runCatching { ScanFormat.read(activeFile.readText()) }.getOrNull() }
            if (s != null && _session.value == null) _session.value = s
            reloadPast()
        }
        scope.launch { telemetry.collect { onTelemetry(it) } }
        scope.launch { rebaseLoop() }
    }

    // ---------------- drawing the area ----------------

    fun startDrawing() { _drawing.value = true; _message.value = null }
    fun addCorner(p: LatLon) { if (p.valid && _draft.value.size < 30) { _draft.value = _draft.value + p; replan() } }
    fun undoCorner() { _draft.value = _draft.value.dropLast(1); replan() }
    fun clearArea() { _draft.value = emptyList(); replan() }
    fun finishDrawing() { _drawing.value = false; replan() }

    /** Takes a shape from a KML file as the area. */
    fun useShape(ring: List<LatLon>) {
        // KML rings repeat the first corner at the end
        val r = if (ring.size > 3 && Geo.distanceM(ring.first(), ring.last()) < 0.5) ring.dropLast(1) else ring
        _draft.value = r.take(30); _drawing.value = false; replan()
    }

    fun updateSettings(f: (ScanSettings) -> ScanSettings) {
        val n = f(_settings.value).clamped()
        _settings.value = n
        runCatching {
            sp.edit().putString("json", JSONObject().put("d", n.aboveTreesM).put("tree", n.treeHeightM).put("pattern", n.pattern.name).put("dense", n.dense)
                .put("capture", n.capture.name).put("model", n.model.name).toString()).apply()
        }
        replan()
    }

    private fun loadSettings(): ScanSettings = runCatching {
        val o = JSONObject(sp.getString("json", null) ?: return ScanSettings())
        ScanSettings(aboveTreesM = o.optDouble("d", 25.0), treeHeightM = o.optDouble("tree", 0.0),
            pattern = runCatching { ScanPattern.valueOf(o.optString("pattern")) }.getOrDefault(ScanPattern.THREE_D),
            capture = runCatching { ScanCapture.valueOf(o.optString("capture")) }.getOrDefault(ScanCapture.PHOTOS),
            model = runCatching { DroneModel.valueOf(o.optString("model")) }.getOrDefault(DroneModel.MAVIC_AIR_2)).withDense(o.optBoolean("dense", false)).clamped()
    }.getOrDefault(ScanSettings())

    /** Plans at once on level ground, then again with lidar heights as they come in. */
    private fun replan() {
        previewJob?.cancel()
        val area = _draft.value
        val st = _settings.value
        if (area.size < 3) { _preview.value = null; _terrain.value = null; return }
        val flat = ScanPlanner.plan(area, st)
        _preview.value = flat
        if (flat.spots.isEmpty()) { _terrain.value = null; return }
        previewJob = scope.launch {
            delay(600)   // wait for the pilot to stop tapping
            val ref = takeoffGuess()
            if (ref == null) { _terrain.value = "Take-off point unknown: heights assume level ground."; return@launch }
            _terrain.value = "Looking up ground heights…"
            val refG = elevation.height(ref)
            if (refG == null) { _terrain.value = "No lidar height at the take-off point: heights assume level ground."; return@launch }
            val cells = groundCells(flat)
            var got = 0
            for ((i, key) in cells.keys.toList().withIndex()) {
                if (!isActive) return@launch
                cells[key] = elevation.height(cellCentre(key, cellDeg(flat)))
                if (cells[key] != null) got++
                if (i % 5 == 0) _terrain.value = "Looking up ground heights… ${i + 1} of ${cells.size}"
            }
            val deg = cellDeg(flat)
            val plan = ScanPlanner.plan(area, st) { p -> cells[cellKey(p, deg)]?.minus(refG) }.copy(refGroundM = refG)
            if (_draft.value == area && _settings.value == st) {
                _preview.value = plan
                _terrain.value = if (got == 0) "No lidar heights here (USGS covers the US only; needs signal the first time)." else null
            }
        }
    }

    /** Where take-off will be: the drone's home point once it has one, else the phone. */
    private fun takeoffGuess(): LatLon? {
        val t = telemetry.value
        return t.home?.takeIf { t.homeSet && it.valid } ?: pilot.value ?: t.position?.takeIf { it.valid && !t.flying }
    }

    // Lidar lookups go to a coarse grid so a big area needs at most about 250 of them; each cell keeps one height.
    private fun cellDeg(plan: ScanPlan): Double = max(20.0, sqrt(plan.areaM2 / 150.0)) / 111_320.0
    private fun cellKey(p: LatLon, deg: Double) = "${(p.lat / deg).roundToLong()},${(p.lon / deg).roundToLong()}"
    private fun cellCentre(key: String, deg: Double): LatLon { val (a, b) = key.split(','); return LatLon(a.toLong() * deg, b.toLong() * deg) }
    private fun groundCells(plan: ScanPlan): MutableMap<String, Double?> {
        val deg = cellDeg(plan)
        val m = LinkedHashMap<String, Double?>()
        for (s in plan.spots) m.getOrPut(cellKey(s.position, deg)) { null }
        return m
    }

    // ---------------- the scan ----------------

    /** Starts a scan from the current plan. A scan already running is kept until it's ended. */
    fun start(): Boolean {
        if (_session.value != null) { _message.value = "End the scan in progress first."; return false }
        val plan = _preview.value?.takeIf { it.spots.isNotEmpty() } ?: run { _message.value = "Draw an area first."; return false }
        val now = System.currentTimeMillis()
        val s = ScanSession(SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US).format(Date(now)), now, plan)
        rebasedHome = null; _autoPhotos.value = false; trigger = PhotoTrigger()
        _session.value = s; _guiding.value = true
        save(s)
        return true
    }

    /**
     * Starts a guided route from a plan made elsewhere (a planner mission, core/Mission.kt). Same rules as [start]: a scan
     * already running is kept until it's ended. Returns the new session's id, or null.
     */
    fun startRoute(plan: ScanPlan, idSuffix: String, target: Int = 0, done: Map<Int, Long> = emptyMap()): String? {
        if (_session.value != null) { _message.value = "End the scan in progress first."; return null }
        if (plan.spots.isEmpty()) { _message.value = "That route has no spots."; return null }
        val now = System.currentTimeMillis()
        // a resumed or started-from route: only the spot guided (and reviewed) next changes; spots done earlier stay done
        val s = ScanSession(SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US).format(Date(now)) + "-" + idSuffix, now, plan,
            done = done.filterKeys { it in plan.spots.indices }, target = target.coerceIn(0, plan.spots.size - 1))
        rebasedHome = null
        _session.value = s; _guiding.value = true
        save(s)
        return s.id
    }

    /**
     * Moves every spot of the running route [id] up (or down) by [byM]: a mission's heights after the pilot's takeoff decision
     * (core/TakeoffShift.kt). Any reviewed leg is cancelled by the change, as with any plan change.
     */
    fun shiftRoute(id: String, byM: Double) = edit { s ->
        if (s.id != id || byM == 0.0) s else s.copy(plan = s.plan.copy(spots = s.plan.spots.map { it.copy(heightM = it.heightM + byM) }))
    }

    /** Marks one spot done without a photo (a mission waypoint that asks for none, once the drone has been there). */
    fun markDone(index: Int) = edit { it.markDone(index, System.currentTimeMillis()) }

    /** Guides spot [index] next (a mission run going on after its safe start climb). The drone isn't moved. */
    fun setTarget(index: Int) = edit { if (index in it.plan.spots.indices && index != it.target) it.copy(target = index) else it }

    fun setGuiding(on: Boolean) { _guiding.value = on && _session.value != null }
    fun skip() = edit { it.skip() }
    fun back() = edit { it.back() }

    /** Photos by distance: guide the next line (or the one before) from its first spot not done. Nothing is sent to the drone. */
    fun otherLine(forward: Boolean) = edit { s -> HandMapping.otherLineStart(s, forward)?.let { s.copy(target = it.index) } ?: s }

    /**
     * Switches the running route between spot by spot and photos by distance (a grid of lines only). Kept in the scan file,
     * so a restart comes back the same way; auto photos are always off after a switch.
     */
    fun setByDistance(on: Boolean) {
        val s = _session.value ?: return
        if (on && !HandMapping.gridLike(s.plan)) { _note.value = "Photos by distance need a route of lines: a grid, a corridor, a facade or an oblique pass."; return }
        _autoPhotos.value = false; trigger = PhotoTrigger()
        val capture = if (on) ScanCapture.DISTANCE else ScanCapture.PHOTOS
        edit { if (it.plan.settings.capture == capture) it else it.copy(plan = it.plan.copy(settings = it.plan.settings.copy(capture = capture))) }
    }

    fun setAutoPhotos(on: Boolean) {
        val s = _session.value
        if (on && s?.plan?.settings?.capture != ScanCapture.DISTANCE) return
        if (on) cameraBlock()?.let { _note.value = it; return }
        _autoPhotos.value = on; trigger = PhotoTrigger()
    }

    /** Called after the drone confirmed a photo. Returns the spot number it counted for (1-based), or null. */
    fun photoTaken(t: Telemetry, assumedPitchDeg: Double?): Int? {
        val s = _session.value ?: return null
        if (s.plan.settings.capture == ScanCapture.VIDEO) return null
        val pos = t.position?.takeIf { it.valid } ?: return null
        val m = ScanGuide.match(s.plan, s.done.keys, t, preferred = s.targetSpot?.index, assumedPitchDeg = assumedPitchDeg)
        val shot = ScanShot(System.currentTimeMillis(), pos, t.heightM, t.gimbalYawDeg ?: t.aircraftYawDeg, t.gimbalPitchDeg ?: assumedPitchDeg, m?.index)
        edit { it.withShot(shot) }
        return m?.index?.plus(1)
    }

    /** A fly-through line's photo, confirmed by the drone: it counts for spot [index], the spot the line asked it for. */
    fun lineShot(index: Int, t: Telemetry) {
        val pos = t.position?.takeIf { it.valid } ?: return
        edit { it.withShot(ScanShot(System.currentTimeMillis(), pos, t.heightM, t.gimbalYawDeg ?: t.aircraftYawDeg, t.gimbalPitchDeg ?: assumedPitchDeg, index)) }
    }

    /** The last tilt the app asked for, for drones that don't report theirs (the Mini 2 may not). */
    var assumedPitchDeg: Double? = null

    private fun onTelemetry(t: Telemetry) {
        // the viewer covers the flying screen, so it closes if the drone takes off
        // plan for the drone that's connected
        if (t.connected && t.model.known && _session.value == null && _settings.value.model != t.model) {
            updateSettings { it.copy(model = t.model, imageWidthPx = if (it.imageWidthPx == it.model.photoWidthPx) t.model.photoWidthPx else it.imageWidthPx) }
        }
        // video: spots count when the drone passes through them while recording
        val s = _session.value ?: return
        if (s.plan.settings.capture == ScanCapture.DISTANCE) { distanceTick(s, t); return }
        if (s.plan.settings.capture == ScanCapture.VIDEO && t.connected && t.flying && t.recording) {
            val m = ScanGuide.match(s.plan, s.done.keys, t, preferred = s.targetSpot?.index, posM = 3.0, heightM = 3.0, assumedPitchDeg = assumedPitchDeg)
            if (m != null) edit { it.markDone(m.index, System.currentTimeMillis()) }
        }
    }

    /**
     * Photos by distance: past the end of a line the guide moves to the next; on the line and at its height, with auto photos
     * on and the drone flying, a photo is asked for each time the drone has gone the spacing and the camera's gap is over.
     * The height check keeps a facade's photos off the climb between rows, which runs straight up the next row's path, and the
 * aim check holds them while the card asks to turn the nose or tilt the camera (no photos of the sky or the wrong wall).
     */
    private fun distanceTick(s: ScanSession, t: Telemetry) {
        val gap = minIntervalS()
        val g = HandMapping.guide(s, t, gap) ?: return
        if (g.onLine) flownLine = g.line
        // only a line the drone has been on moves on by itself: one picked with Next line from beyond its end stays
        if (g.pastEnd) {
            if (flownLine == g.line) HandMapping.otherLineStart(s, forward = true)?.let { n -> edit { it.copy(target = n.index) } }
            return
        }
        val pos = t.position ?: return
        val shoot = shooter ?: return
        if (!_autoPhotos.value || !t.connected || !t.flying || t.recording || t.shootingTimed || !g.onLine || !g.heightOk || !g.aimOk) return
        val now = System.currentTimeMillis()
        if (!trigger.due(pos, now, g.spacingM, gap)) return
        trigger = trigger.fired(now)
        shoot { e ->
            scope.launch {
                val at = telemetry.value
                trigger = trigger.answered(e == null, at.position)
                if (e != null) { _note.value = "Photo missed: $e"; return@launch }
                onAutoPhoto()
                val cur = _session.value ?: return@launch
                val p = at.position?.takeIf { it.valid } ?: return@launch
                val m = HandMapping.matchOnLine(cur, g.line, at, posM = g.spacingM * 0.6 + 1.5, heightM = g.heightTolM)
                edit { it.withShot(ScanShot(System.currentTimeMillis(), p, at.heightM, at.gimbalYawDeg ?: at.aircraftYawDeg, at.gimbalPitchDeg ?: assumedPitchDeg, m?.index)) }
            }
        }
    }

    /** Once the drone records its home point, heights are measured from the real take-off ground (lidar). */
    private suspend fun rebaseLoop() {
        while (true) {
            delay(5000)
            runCatching {
                val s = _session.value
                val t = telemetry.value
                val home = t.home?.takeIf { t.homeSet && it.valid }
                if (s != null && home != null && s.plan.refGroundM != null && (rebasedHome == null || Geo.distanceM(rebasedHome!!, home) > 5)) {
                    val g = elevation.height(home)
                    if (g != null) {
                        rebasedHome = home
                        val shift = s.plan.refGroundM!! - g
                        if (kotlin.math.abs(shift) >= 0.5) {
                            edit { it.copy(plan = it.plan.rebased(g)) }
                            _message.value = "Spot heights moved ${if (shift > 0) "up" else "down"} " + com.dronesurvey.core.Units.ft(kotlin.math.abs(shift)) + " to match the take-off ground."
                        }
                    }
                }
            }.onFailure { Log.w("DroneSurvey/Scan", "rebase: ${it.message}") }
        }
    }

    private fun edit(f: (ScanSession) -> ScanSession) {
        val s = _session.value ?: return
        val n = f(s)
        if (n !== s) { _session.value = n; save(n) }
    }

    private fun save(s: ScanSession) {
        val text = ScanFormat.write(s)
        scope.launch(Dispatchers.IO) {
            runCatching { File(dir, "active.scan.tmp").apply { writeText(text); renameTo(activeFile) } }.onFailure { Log.w("DroneSurvey/Scan", "save: ${it.message}") }
        }
    }

    /** Ends the scan: it's kept with the past scans for exporting, and the map is cleared for the next one. */
    fun end() {
        val s = _session.value ?: return
        _session.value = null; _guiding.value = false; rebasedHome = null; _autoPhotos.value = false
        val text = ScanFormat.write(s)
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { File(dir, s.id + ".scan").writeText(text); activeFile.delete() } }
            pruneEmpty()
            reloadPast()
        }
        _message.value = "Scan ended: ${s.doneCount} of ${s.total} spots. It's kept under Past scans for exporting."
    }

    fun clearMessage() { _message.value = null; _receipt.value = null }

    private suspend fun reloadPast() {
        _past.value = withContext(Dispatchers.IO) {
            dir.listFiles { f -> f.name.endsWith(".scan") && f.name != activeFile.name }.orEmpty().sortedByDescending { it.name }.take(20).mapNotNull { f ->
                runCatching { ScanFormat.read(f.readText()) }.getOrNull()?.let { ScanSummary(it.id, it.createdMs, it.doneCount, it.total, it.shots.size) }
            }
        }
    }

    /** Scans that ended with no photo at all aren't worth keeping; and only the newest 20 are kept. */
    private suspend fun pruneEmpty() = withContext(Dispatchers.IO) {
        val files = dir.listFiles { f -> f.name.endsWith(".scan") && f.name != activeFile.name }.orEmpty().sortedByDescending { it.name }
        files.drop(20).forEach { it.delete() }
        files.take(20).forEach { f -> runCatching { ScanFormat.read(f.readText()) }.getOrNull()?.let { if (it.shots.isEmpty() && it.done.isEmpty()) f.delete() } }
    }

    fun deletePast(id: String) = scope.launch {
        withContext(Dispatchers.IO) { File(dir, "$id.scan").takeIf { it.parentFile == dir }?.delete() }
        reloadPast()
    }

    /** Writes the hand-over folder (capture log, area, plan, steps) as one zip for the PC. [id] null = the scan in progress. */
    fun export(id: String?, uri: Uri) = scope.launch {
        try {
            val s = if (id == null) _session.value else withContext(Dispatchers.IO) { ScanFormat.read(File(dir, "$id.scan").readText()) }
            s ?: throw IllegalStateException("That scan couldn't be read.")
            val folder = "DroneSurvey scan ${s.id}/"
            val files = listOf(
                "README.txt" to ScanFormat.readme(s), "capture-log.csv" to ScanFormat.captureLogCsv(s),
                "scan-area.geojson" to ScanFormat.areaGeoJson(s), "scan-plan.kml" to ScanFormat.planKml(s),
            )
            withContext(Dispatchers.IO) {
                val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IllegalStateException("Couldn't open that place to save.")
                ZipOutputStream(out).use { z -> for ((name, text) in files) { z.putNextEntry(ZipEntry(folder + name)); z.write(text.toByteArray()); z.closeEntry() } }
            }
            _message.value = "Saved the hand-over files for scan ${s.id} (${s.shots.size} photos in the log)."
            _receipt.value = ScanReceipt(s.id, files.map { it.first }, s.shots.size)
        } catch (e: Exception) {
            _receipt.value = null
            _message.value = e.message ?: "Couldn't save the files."
        }
    }

    fun exportName(id: String?): String = "DroneSurvey scan ${id ?: _session.value?.id ?: "files"}.zip"

    /** The spot the pilot is being led to, if a scan is running. */
    fun target(): ScanSpot? = _session.value?.targetSpot

}
