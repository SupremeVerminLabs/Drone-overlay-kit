package com.dronesurvey.app.data

import android.content.Context
import com.dronesurvey.core.GeoBox
import com.dronesurvey.core.HeightPlan
import com.dronesurvey.core.KmlGeometry
import com.dronesurvey.core.LatLon
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The Going offline tab's work: map tiles through [maps], raw ground heights through [heights], and ground heights for the
 * KML/KMZ pins in the area through [elevation] (kept in its own cache). Tiles download inside MapLibre; heights and pins run
 * here one after the other, so USGS sees at most a few requests from the phone at once.
 */
class GoingOffline(context: Context, val maps: OfflineMaps, val heights: OfflineHeights, private val elevation: Elevation, private val kml: KmlLibrary) {
    /** What the heights and pins part is doing; null when nothing runs and there's nothing to say. */
    data class Work(val running: Boolean, val text: String, val done: Int = 0, val total: Int = 0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stop = AtomicBoolean(false)
    private var job: Job? = null
    private val _work = MutableStateFlow<Work?>(null)
    val work: StateFlow<Work?> = _work

    val running: Boolean get() = job?.isActive == true

    private val filesDir = context.filesDir
    /** Free space for app files on the phone, bytes. */
    fun freeBytes(): Long = filesDir.usableSpace

    /** Pins from the visible KML/KMZ files inside [box]. */
    fun pinsIn(box: GeoBox): List<LatLon> = kml.files.value.filter { it.visible }.flatMap { f ->
        f.doc.placemarks.flatMap { pm -> pm.geometries.filterIsInstance<KmlGeometry.Point>().map { it.coord.latLon } }
    }.filter { box.contains(it) }.distinct()

    /** Pins in [box] whose ground height isn't saved yet (no saved heights cover them and they aren't in the height cache). */
    fun pinsNeedingHeights(box: GeoBox): List<LatLon> = pinsIn(box).filter { !heights.covers(it) && elevation.cached(it) == null }

    /**
     * Starts saving [box]: tiles for [layerIds] at [zMin]..[zMax] (if any), then raw heights (if [saveHeights]), then pin
     * heights (if [savePins]). [onError] gets a message when the tile download couldn't even start.
     */
    fun start(name: String, box: GeoBox, layerIds: List<String>, zMin: Int, zMax: Int, saveHeights: Boolean, savePins: Boolean, onError: (String) -> Unit) {
        if (running) { onError("A download is already running."); return }
        LocalData.blocked("Saving areas")?.let { onError(it); return }
        if (layerIds.isNotEmpty()) maps.download(name, box, layerIds, zMin, zMax) { _, err -> if (err != null) onError(err) }
        if (!saveHeights && !savePins) return
        stop.set(false)
        job = scope.launch {
            val notes = ArrayList<String>()
            if (saveHeights) {
                val cell = HeightPlan.cellFor(box)
                if (cell == null) notes += "The area is too big for saved heights; pick a smaller one."
                else {
                    val id = "h" + System.currentTimeMillis()
                    _work.value = Work(true, "Saving ground heights…")
                    val err = heights.download(id, name, box, cell, { stop.get() }) { d, t, _ -> _work.value = Work(true, "Saving ground heights, piece $d of $t", d, t) }
                    notes += err ?: ("Ground heights saved (" + (if (cell <= 1.0) "1 m" else "${cell.toInt()} m") + " cells).")
                }
            }
            if (savePins && !stop.get()) {
                val todo = pinsNeedingHeights(box).take(MAX_PINS)
                var got = 0
                for ((i, p) in todo.withIndex()) {
                    if (stop.get()) break
                    _work.value = Work(true, "Saving pin heights, ${i + 1} of ${todo.size}", i + 1, todo.size)
                    if (elevation.height(p) != null) got++
                }
                if (todo.isNotEmpty()) notes += "Heights saved for $got of ${todo.size} pins."
            }
            _work.value = Work(false, if (stop.get()) "Stopped. What was saved so far is kept." else notes.joinToString(" "))
        }
    }

    /** Stops everything this tab started. Saved parts are kept; Resume or Download again finishes them. */
    fun stopAll() {
        stop.set(true)
        maps.areas.value.filter { it.running }.forEach { maps.pause(it.regionId) }
    }

    fun clearMessage() { if (!running) _work.value = null }

    val totalBytes: Long get() = maps.totalBytes + heights.totalBytes

    companion object { const val MAX_PINS = 2000 }
}
