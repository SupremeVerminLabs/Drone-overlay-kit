package com.dronesurvey.app.fork

import android.content.Context
import android.net.Uri
import android.util.Log
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.data.Elevation
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FieldDraft
import com.dronesurvey.core.FieldMode
import com.dronesurvey.core.FieldPlanner
import com.dronesurvey.core.FieldPoint
import com.dronesurvey.core.FieldResult
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MissionFormat
import com.dronesurvey.core.Telemetry
import java.util.Locale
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

/** What the next tap on the map does while the builder is on the map. */
enum class FieldTap(val label: String) {
    NONE(""),
    POINTS("Tap to add points"),
    TAKEOFF("Tap the takeoff point"),
    PIN("Tap the pin to circle"),
    MOVE("Tap the new place for the point"),
}

/**
 * Field missions (feature fork): the builder's state. The pilot picks one of the planner's four modes, taps the shape on the
 * map, sets the numbers, and the route is built in core (core/FieldMission.kt) as they go. Saving writes an ordinary
 * `.dsmission`, which then opens in the same review as a planner file (MissionFeatures), so every warning and lock applies
 * the same way. Nothing here sends anything to the drone.
 */
class FieldMissionFeatures(
    private val context: Context, private val scope: CoroutineScope, private val telemetry: StateFlow<Telemetry>,
    private val elevation: Elevation, private val pilot: StateFlow<LatLon?>, private val missions: MissionFeatures,
) {
    private val _started = MutableStateFlow(false)
    /** False until a mode is picked (the builder shows the four modes first). */
    val started: StateFlow<Boolean> = _started
    private val _draft = MutableStateFlow(FieldDraft())
    val draft: StateFlow<FieldDraft> = _draft
    private val _tap = MutableStateFlow(FieldTap.NONE)
    /** While not NONE, the builder panel steps aside and taps on the map go to the builder. */
    val tap: StateFlow<FieldTap> = _tap
    /** The point being moved (MOVE), or the waypoint whose settings are open. */
    private val _selected = MutableStateFlow<Int?>(null)
    val selected: StateFlow<Int?> = _selected
    private val _result = MutableStateFlow<FieldResult?>(null)
    /** The route for the draft as it stands, with its live numbers, or why it can't be built yet. */
    val result: StateFlow<FieldResult?> = _result
    private val _ground = MutableStateFlow<String?>(null)
    /** "Looking up ground heights…" while lookups run, or what's missing. */
    val groundStatus: StateFlow<String?> = _ground
    private val _takeoffFrom = MutableStateFlow("")
    /** Where the takeoff point came from, in plain words. */
    val takeoffFrom: StateFlow<String> = _takeoffFrom
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private var job: Job? = null
    /** Ground heights for the draft, by lookup cell. */
    private val cells = HashMap<String, Double?>()
    private var cellDeg = 25.0 / 111_320.0

    /** Starts a new mission in [mode]: the takeoff defaults to the drone's home point, else the phone, else a tap on the map. */
    fun newMission(mode: FieldMode) {
        val t = telemetry.value
        val drone = if (t.connected && (t.model == DroneModel.MINI_2 || t.model == DroneModel.MAVIC_AIR_2)) t.model else _draft.value.drone
        val home = t.home?.takeIf { t.homeSet && it.valid }
        val phone = pilot.value?.takeIf { it.valid }
        val takeoff = home ?: phone
        _takeoffFrom.value = when { home != null -> "the drone's home point"; phone != null -> "your phone's position"; else -> "" }
        _draft.value = FieldDraft(mode = mode, drone = drone, takeoff = takeoff)
        _selected.value = null; _message.value = null
        _started.value = true
        cells.clear()
        _tap.value = if (takeoff == null) FieldTap.TAKEOFF else firstTap(mode)
        rebuild()
    }

    /** Back to the four modes; the draft is dropped. */
    fun reset() {
        job?.cancel()
        _started.value = false; _tap.value = FieldTap.NONE; _selected.value = null; _message.value = null
        _draft.value = FieldDraft(drone = _draft.value.drone); _result.value = null; _ground.value = null
    }

    private fun firstTap(mode: FieldMode) = if (mode == FieldMode.ORBIT) FieldTap.PIN else FieldTap.POINTS

    /** Changes the mode and keeps the takeoff; the tapped shape starts again. */
    fun setMode(mode: FieldMode) {
        if (mode == _draft.value.mode) return
        _draft.value = _draft.value.copy(mode = mode, points = emptyList(), waypoints = emptyList(), center = null)
        _selected.value = null
        rebuild()
    }

    fun startTapping(what: FieldTap, index: Int? = null) { _tap.value = what; if (what == FieldTap.MOVE) _selected.value = index; _message.value = null }
    fun stopTapping() { _tap.value = FieldTap.NONE }

    /** A tap on the map while the builder is on the map. */
    fun onMapTap(p: LatLon) {
        if (!p.valid) return
        val d = _draft.value
        when (_tap.value) {
            FieldTap.NONE -> return
            FieldTap.TAKEOFF -> { _draft.value = d.copy(takeoff = p); _takeoffFrom.value = "a tap on the map"; _tap.value = if (shapeCount() == 0) firstTap(d.mode) else FieldTap.NONE }
            FieldTap.PIN -> { _draft.value = d.copy(center = p); _tap.value = FieldTap.NONE }
            FieldTap.POINTS -> when (d.mode) {
                FieldMode.WAYPOINTS -> if (d.waypoints.size < MAX_POINTS) _draft.value = d.copy(waypoints = d.waypoints + FieldPoint(p, gimbalPitchDeg = d.gimbalPitchDeg))
                FieldMode.ORBIT -> { _draft.value = d.copy(center = p); _tap.value = FieldTap.NONE }
                else -> if (d.points.size < MAX_POINTS) _draft.value = d.copy(points = d.points + p)
            }
            FieldTap.MOVE -> {
                val i = _selected.value
                _draft.value = when {
                    i == null -> d
                    d.mode == FieldMode.WAYPOINTS -> d.copy(waypoints = d.waypoints.mapIndexed { k, w -> if (k == i) w.copy(position = p) else w })
                    else -> d.copy(points = d.points.mapIndexed { k, q -> if (k == i) p else q })
                }
                _tap.value = FieldTap.NONE
            }
        }
        rebuild()
    }

    /** Points tapped so far (corners, path points or waypoints). */
    fun shapeCount(): Int = _draft.value.let { if (it.mode == FieldMode.WAYPOINTS) it.waypoints.size else if (it.mode == FieldMode.ORBIT) (if (it.center != null) 1 else 0) else it.points.size }

    fun undo() {
        val d = _draft.value
        _draft.value = when (d.mode) {
            FieldMode.WAYPOINTS -> d.copy(waypoints = d.waypoints.dropLast(1))
            FieldMode.ORBIT -> d.copy(center = null)
            else -> d.copy(points = d.points.dropLast(1))
        }
        if (_selected.value != null && _selected.value!! >= shapeCount()) _selected.value = null
        rebuild()
    }

    fun clearShape() { val d = _draft.value; _draft.value = d.copy(points = emptyList(), waypoints = emptyList(), center = null); _selected.value = null; rebuild() }

    fun removePoint(i: Int) {
        val d = _draft.value
        _draft.value = if (d.mode == FieldMode.WAYPOINTS) d.copy(waypoints = d.waypoints.filterIndexed { k, _ -> k != i }) else d.copy(points = d.points.filterIndexed { k, _ -> k != i })
        _selected.value = null
        rebuild()
    }

    fun select(i: Int?) { _selected.value = i }

    fun update(f: (FieldDraft) -> FieldDraft) { _draft.value = f(_draft.value); rebuild() }

    fun updatePoint(i: Int, f: (FieldPoint) -> FieldPoint) = update { d -> d.copy(waypoints = d.waypoints.mapIndexed { k, w -> if (k == i) f(w) else w }) }

    /**
     * Moves a point a little: [which] is a point index, [TAKEOFF] or [PIN]. For fine adjustment after a tap, since a finger
     * on a phone map is only good to a few metres.
     */
    fun nudge(which: Int, eastM: Double, northM: Double) {
        fun mv(p: LatLon) = Geo.fromEastNorth(p, eastM, northM)
        update { d ->
            when {
                which == TAKEOFF -> d.copy(takeoff = d.takeoff?.let(::mv))
                which == PIN -> d.copy(center = d.center?.let(::mv))
                d.mode == FieldMode.WAYPOINTS -> d.copy(waypoints = d.waypoints.mapIndexed { k, w -> if (k == which) w.copy(position = mv(w.position)) else w })
                else -> d.copy(points = d.points.mapIndexed { k, q -> if (k == which) mv(q) else q })
            }
        }
    }

    /** The drone's position (or home point) as the takeoff or the pin; the phone's position likewise. */
    fun useDrone(forPin: Boolean) {
        val t = telemetry.value
        val p = (if (forPin) t.position else t.home?.takeIf { t.homeSet } ?: t.position)?.takeIf { it.valid }
            ?: run { _message.value = "The drone's position isn't known."; return }
        if (forPin) update { it.copy(center = p) } else { _takeoffFrom.value = if (t.homeSet && t.home?.valid == true) "the drone's home point" else "the drone's position"; update { it.copy(takeoff = p) } }
    }

    fun usePhone(forPin: Boolean) {
        val p = pilot.value?.takeIf { it.valid } ?: run { _message.value = "The phone's position isn't known."; return }
        if (forPin) update { it.copy(center = p) } else { _takeoffFrom.value = "your phone's position"; update { it.copy(takeoff = p) } }
    }

    fun fitToLongestSide() {
        val pts = _draft.value.points
        if (pts.size >= 2) update { it.copy(angleDeg = FieldPlanner.longestSideDeg(pts)) }
    }

    /** The file name offered by the save screen. */
    fun saveName(): String {
        val m = _result.value?.mission ?: return "mission.${MissionFormat.EXTENSION}"
        val safe = m.name.replace(Regex("[^A-Za-z0-9 _.-]"), "").trim().ifEmpty { "mission" }.take(60)
        return "$safe.${MissionFormat.EXTENSION}"
    }

    /** Saves the mission to the place the pilot picked, then opens it in the mission review. */
    fun save(uri: Uri) = scope.launch {
        val m = _result.value?.mission ?: run { _message.value = _result.value?.problem ?: "Nothing to save yet."; return@launch }
        val text = MissionFormat.write(m)
        try {
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: throw IllegalStateException("Couldn't open that place to save.")
            }
            missions.openText(text, saveName())
            _message.value = "Saved ${saveName()}."
        } catch (e: Exception) {
            _message.value = "Couldn't save: ${e.message}"
        }
    }

    /** Opens the mission in the review without saving a copy (the app still keeps it as the open mission). */
    fun review(): Boolean {
        val m = _result.value?.mission ?: run { _message.value = _result.value?.problem ?: "Nothing to review yet."; return false }
        missions.openText(MissionFormat.write(m), saveName())
        return true
    }

    fun clearMessage() { _message.value = null }

    // ---------------- building ----------------

    /** Builds at once with the ground heights known so far, then looks up the rest and builds again. */
    private fun rebuild() {
        job?.cancel()
        val d = _draft.value
        val first = build(d)
        _result.value = first
        val m = first.mission ?: run { _ground.value = null; return }
        val takeoff = d.takeoff ?: return
        val want = (listOf(takeoff) + m.route.map { it.position }).map { cellKey(it) }.distinct().filter { !cells.containsKey(it) }
        // the takeoff's ground is looked up at its exact point, not a cell centre: the takeoff check compares it with the
        // ground at the drone's real home point, and on a slope a cell centre tens of feet away read as "Takeoff moved"
        val needTakeoff = exactGround.let { it == null || it.first != takeoff || it.second == null }
        if (want.isEmpty() && !needTakeoff) { _ground.value = groundNote(first); return }
        job = scope.launch {
            delay(500)   // wait for the pilot to stop tapping
            if (needTakeoff) exactGround = takeoff to runCatching { elevation.cached(takeoff) ?: elevation.height(takeoff) }.getOrNull()
            for ((i, k) in want.withIndex()) {
                if (!isActive) return@launch
                if (!cells.containsKey(k)) cells[k] = runCatching { elevation.cached(cellCentre(k)) ?: elevation.height(cellCentre(k)) }.getOrNull()
                if (i % 5 == 0) _ground.value = "Looking up ground heights… ${i + 1} of ${want.size}"
            }
            if (_draft.value == d) { val r = build(d); _result.value = r; _ground.value = groundNote(r) }
        }
    }

    private fun groundNote(r: FieldResult): String? {
        val m = r.mission
        return when {
        m == null -> null
        r.terrainFollow -> null
        m.takeoff.groundM == null -> "No ground height at the takeoff (USGS covers the US; needs signal the first time): heights are above the takeoff."
        else -> "Some ground heights are missing: those spots are above the takeoff."
        }
    }

    private fun build(d: FieldDraft): FieldResult {
        // lookup cells sized to the shape, so even a big area needs only a few hundred lookups
        cellDeg = cellSizeM(d) / 111_320.0
        return runCatching {
            val exact = exactGround
            FieldPlanner.build(d, { p -> if (exact != null && exact.first == p && exact.second != null) exact.second else cells[cellKey(p)] },
                "DroneSurvey app ${BuildConfig.VERSION_NAME}")
        }.getOrElse { e -> Log.w(TAG, "build", e); FieldResult(null, "Couldn't build that: ${e.message}") }
    }

    private fun cellSizeM(d: FieldDraft): Double {
        val pts = d.points + d.waypoints.map { it.position } + listOfNotNull(d.center, d.takeoff)
        if (pts.size < 2) return 20.0
        val o = pts.first()
        val en = pts.map { Geo.toEastNorth(o, it) }
        val w = en.maxOf { it.first } - en.minOf { it.first }
        val h = en.maxOf { it.second } - en.minOf { it.second }
        return max(20.0, sqrt(max(1.0, w * h) / 250.0))
    }

    /** The takeoff's ground height above sea level at its exact point (null second = not known), for the takeoff check. */
    @Volatile private var exactGround: Pair<LatLon, Double?>? = null

    private fun cellKey(p: LatLon) = "${(p.lat / cellDeg).roundToLong()},${(p.lon / cellDeg).roundToLong()}|${String.format(Locale.ROOT, "%.8f", cellDeg)}"
    private fun cellCentre(key: String): LatLon {
        val (a, b) = key.substringBefore('|').split(',')
        val deg = key.substringAfter('|').toDouble()
        return LatLon(a.toLong() * deg, b.toLong() * deg)
    }

    companion object {
        private const val TAG = "DroneSurvey/FieldMission"
        const val MAX_POINTS = 99
        const val TAKEOFF = -1
        const val PIN = -2
    }
}
