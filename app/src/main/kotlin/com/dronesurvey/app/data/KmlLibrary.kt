package com.dronesurvey.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.dronesurvey.core.ArPin
import com.dronesurvey.core.ArPins
import com.dronesurvey.core.Geo
import com.dronesurvey.core.Kml
import com.dronesurvey.core.KmlDocument
import com.dronesurvey.core.KmlException
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Spot
import com.dronesurvey.core.Spots
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One imported KML or KMZ file, kept in the app's own storage. */
data class KmlFile(val id: String, val name: String, val visible: Boolean, val doc: KmlDocument)

/**
 * KML/KMZ files picked by the person, copied into the app so they stay after the original moves. Builds the AR pins, with
 * ground heights from USGS lidar for pins near where the drone is.
 */
class KmlLibrary(context: Context, private val elevation: Elevation) {
    private val dir = File(context.filesDir, "kml").apply { mkdirs() }
    private val index = File(dir, "index.json")
    private val resolver = context.contentResolver
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _files = MutableStateFlow<List<KmlFile>>(emptyList())
    val files: StateFlow<List<KmlFile>> = _files
    private val _pins = MutableStateFlow<List<ArPin>>(emptyList())
    val pins: StateFlow<List<ArPin>> = _pins
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    @Volatile private var homeGround: Double? = null
    @Volatile private var near: LatLon? = null
    private var heightJob: Job? = null

    init { scope.launch { load() } }

    private fun load() {
        val list = runCatching { JSONArray(index.readText()) }.getOrNull() ?: JSONArray()
        val out = ArrayList<KmlFile>()
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i); val id = o.getString("id")
            val f = File(dir, "$id.bin"); if (!f.exists()) continue
            runCatching { Kml.parseAny(f.readBytes()) }.getOrNull()?.let { out += KmlFile(id, o.getString("name"), o.optBoolean("visible", true), it) }
        }
        _files.value = out
        rebuildPins()
    }

    private fun saveIndex() {
        val a = JSONArray(); _files.value.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("visible", it.visible)) }
        runCatching { index.writeText(a.toString()) }
    }

    fun import(uri: Uri) = scope.launch {
        try {
            val name = displayName(uri) ?: "Imported file"
            val bytes = withContext(Dispatchers.IO) {
                resolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024); var total = 0L
                    while (true) { val r = input.read(buf); if (r < 0) break; total += r; if (total > Kml.MAX_BYTES) throw KmlException("That file is over 30 MB."); out.write(buf, 0, r) }
                    out.toByteArray()
                } ?: throw KmlException("Couldn't open that file.")
            }
            val doc = Kml.parseAny(bytes)
            if (doc.placemarks.isEmpty()) throw KmlException("No points, lines or shapes found in $name.")
            val id = UUID.randomUUID().toString().take(8)
            withContext(Dispatchers.IO) { File(dir, "$id.bin").writeBytes(bytes) }
            _files.value = _files.value + KmlFile(id, name, true, doc)
            saveIndex(); rebuildPins()
            _message.value = "Added $name: ${doc.placemarks.size} place${if (doc.placemarks.size == 1) "" else "s"}."
        } catch (e: KmlException) {
            _message.value = e.message
        } catch (e: Exception) {
            _message.value = "Couldn't read that file: ${e.message}"
        }
    }

    fun setVisible(id: String, visible: Boolean) { _files.value = _files.value.map { if (it.id == id) it.copy(visible = visible) else it }; saveIndex(); rebuildPins() }

    fun remove(id: String) {
        _files.value = _files.value.filterNot { it.id == id }
        File(dir, "$id.bin").delete(); saveIndex(); rebuildPins()
    }

    fun clearMessage() { _message.value = null }

    /** The "My spots" file: its id is fixed, so new spots are added to the same file and it shows once in the list. */
    private val spotsId = "myspots"

    /** Spots marked so far, oldest first. */
    fun spots(): List<Spot> = _files.value.firstOrNull { it.id == spotsId }?.let { Spots.fromDocument(it.doc) } ?: emptyList()

    /** Adds a spot to "My spots" (made on first use), shown on the map and as an AR pin like any KML pin. */
    fun addSpot(position: LatLon, what: String, type: com.dronesurvey.core.SiteType? = null) = scope.launch {
        try {
            val list = spots()
            // feature fork: a site mark is named after its type ("Shaft 2") and keeps the type in the KML
            val spot = Spot(if (type != null) com.dronesurvey.core.SiteMarks.nextName(list, type) else Spots.nextName(list), position, what, type?.id)
            val bytes = Spots.toKml(list + spot).toByteArray()
            val doc = Kml.parseAny(bytes)
            withContext(Dispatchers.IO) { File(dir, "$spotsId.bin").writeBytes(bytes) }
            val existing = _files.value.any { it.id == spotsId }
            _files.value = if (existing) _files.value.map { if (it.id == spotsId) it.copy(doc = doc, visible = true) else it }
                else _files.value + KmlFile(spotsId, Spots.FILE_NAME, true, doc)
            saveIndex(); rebuildPins(); fetchHeights()
            _message.value = "Saved ${spot.name}: $what."
        } catch (e: Exception) {
            _message.value = "Couldn't save the spot: ${e.message}"
        }
    }

    /** Feature fork: takes back the newest spot (the site-mark panel's Undo). */
    fun removeLastSpot() = scope.launch {
        try {
            val list = spots()
            if (list.isEmpty()) return@launch
            val bytes = Spots.toKml(list.dropLast(1)).toByteArray()
            val doc = Kml.parseAny(bytes)
            withContext(Dispatchers.IO) { File(dir, "$spotsId.bin").writeBytes(bytes) }
            _files.value = _files.value.map { if (it.id == spotsId) it.copy(doc = doc) else it }
            saveIndex(); rebuildPins()
            _message.value = "Removed ${list.last().name}."
        } catch (e: Exception) {
            _message.value = "Couldn't undo: ${e.message}"
        }
    }

    /** Writes "My spots" as a .kml file to where the person picked (Files, Drive, ...). */
    fun exportSpots(uri: Uri) = scope.launch {
        try {
            val bytes = File(dir, "$spotsId.bin").takeIf { it.exists() }?.readBytes() ?: throw KmlException("No spots saved yet.")
            withContext(Dispatchers.IO) { resolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: throw KmlException("Couldn't open that place to save.") }
            _message.value = "Saved My spots (${spots().size}) as a KML file."
        } catch (e: KmlException) {
            _message.value = e.message
        } catch (e: Exception) {
            _message.value = "Couldn't save the file: ${e.message}"
        }
    }

    /** Called as the drone's home point becomes known: pins are measured from that ground. */
    fun setReference(home: LatLon?, aircraft: LatLon?) {
        val ref = home ?: aircraft ?: return
        val old = near
        if (old != null && Geo.distanceM(old, ref) < 200 && homeGround != null) return
        near = ref
        scope.launch {
            homeGround = elevation.height(home ?: ref)
            rebuildPins()
            fetchHeights()
        }
    }

    private fun rebuildPins() {
        val hg = homeGround
        _pins.value = _files.value.filter { it.visible }.flatMap { f -> ArPins.fromDocument(f.id, f.doc, { elevation.cached(it) }, hg) }
    }

    /** Looks up ground heights for up to 300 pins within 6 km, nearest first, then redraws. */
    private fun fetchHeights() {
        heightJob?.cancel()
        val ref = near ?: return
        heightJob = scope.launch {
            val todo = _pins.value.filter { !it.heightKnown && Geo.distanceM(ref, it.position) < 6000 }.sortedBy { Geo.distanceM(ref, it.position) }.take(300)
            var n = 0
            for (p in todo) {
                elevation.height(p.position)
                if (++n % 10 == 0) rebuildPins()
            }
            rebuildPins()
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()
}
