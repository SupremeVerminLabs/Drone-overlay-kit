package com.dronesurvey.app.data

import android.content.Context
import android.util.Log
import com.dronesurvey.core.BatteryBook
import com.dronesurvey.core.BatteryNotes
import com.dronesurvey.core.Flight
import com.dronesurvey.core.FlightLogFormat
import com.dronesurvey.core.PackMark
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The flight log, on this phone only: one small JSON file per flight, named by its start time. */
class FlightLog(private val context: Context) {
    private val dir = File(context.filesDir, "flights")
    // one writer at a time, in order
    private val io = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor().asCoroutineDispatcher())
    private val _flights = MutableStateFlow<List<Flight>>(emptyList())
    /** Newest first. */
    val flights: StateFlow<List<Flight>> = _flights
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem
    // when each part was last marked serviced, by ServicePart.key(drone); kept beside the flights
    private val serviceFile = File(context.filesDir, "maintenance.json")
    private val _serviced = MutableStateFlow<Map<String, Long>>(emptyMap())
    val serviced: StateFlow<Map<String, Long>> = _serviced
    // the pilot's names and marks on batteries (core/BatteryBook.kt), kept beside the flights; never exported or sent
    private val notesFile = File(context.filesDir, "batteries.json")
    private val _batteryNotes = MutableStateFlow<BatteryNotes?>(null)
    /** Null until the file was read. */
    val batteryNotes: StateFlow<BatteryNotes?> = _batteryNotes
    private val _batteryProblem = MutableStateFlow<String?>(null)
    val batteryProblem: StateFlow<String?> = _batteryProblem
    /** A damaged file is still in the way: nothing is written until it was moved aside. Only on [io]. */
    private var notesBlocked = false

    init {
        io.launch {
            val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            val read = files.mapNotNull { f -> runCatching { f.readText() }.getOrNull()?.let(FlightLogFormat::fromJson) }
            if (read.size < files.size) _problem.value = "Flights that couldn't be read: ${files.size - read.size}."
            _flights.update { now -> merge(read, now) }
            val marks = runCatching { JSONObject(serviceFile.readText()).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } } }.getOrNull()
            if (marks == null && serviceFile.exists()) _problem.value = "The maintenance record couldn't be read."
            // a mark made while the file was being read wins
            _serviced.update { now -> marks.orEmpty() + now }
        }
        io.launch {
            val packs = if (notesFile.exists()) runCatching { notesFile.readText() }.getOrNull()?.let(BatteryBook::fromJson) else emptyMap()
            if (packs == null) { notesBlocked = true; setAside() }
            _batteryNotes.value = BatteryNotes(packs.orEmpty(), lost = packs == null || damaged().isNotEmpty())
        }
    }

    // a damaged file is renamed, never written over or deleted; while one is there the book says its notes were lost, also after a restart
    private fun damaged() = context.filesDir.listFiles { f -> f.name.startsWith("batteries-damaged-") }.orEmpty()
    private fun setAside() { if (notesFile.renameTo(File(context.filesDir, "batteries-damaged-${System.currentTimeMillis()}.json"))) notesBlocked = false }

    /** Changes the pilot's own notes on one battery. On this phone only; nothing goes to the drone. */
    fun noteBattery(serial: String, change: (PackMark) -> PackMark) {
        // before the file was read there is nothing to change, and saving would drop what it holds
        if (_batteryNotes.value == null) return
        _batteryNotes.update { n -> n?.with(serial, change(n.of(serial))) }
        io.launch {
            try {
                if (notesBlocked) setAside()
                if (notesBlocked) throw IOException("damaged file in the way")
                val tmp = File(context.filesDir, "batteries.tmp")
                tmp.writeText(BatteryBook.toJson(_batteryNotes.value?.packs.orEmpty()))
                if (!tmp.renameTo(notesFile)) throw IOException("rename")
                _batteryProblem.value = null
            } catch (e: IOException) {
                Log.w("DroneSurvey/FlightLog", "battery notes", e)
                _batteryProblem.value = "The phone couldn't save your battery notes. Check its free space."
            }
        }
    }

    /** The pilot has gone over the batteries after notes were lost. The damaged file stays on the phone under another name. */
    fun lostNotesSeen() = io.launch {
        if (notesBlocked) setAside()
        for (f in damaged()) f.renameTo(File(context.filesDir, f.name.replace("damaged", "kept")))
        if (notesBlocked || damaged().isNotEmpty()) _batteryProblem.value = "The phone couldn't move the damaged file aside. Check its free space."
        else _batteryNotes.update { it?.copy(lost = false) }
    }

    /** Notes that the part was serviced at [ms]. On this phone only; nothing goes to the drone. */
    fun markServiced(key: String, ms: Long) {
        _serviced.update { it + (key to ms) }
        io.launch {
            try {
                val tmp = File(context.filesDir, "maintenance.tmp")
                // read here, after the file was loaded on this same thread, so older marks are kept
                tmp.writeText(JSONObject(_serviced.value).toString())
                if (!tmp.renameTo(serviceFile)) throw IOException("rename")
            } catch (e: IOException) {
                Log.w("DroneSurvey/FlightLog", "maintenance", e)
                _problem.value = "The phone couldn't save the maintenance record. Check its free space."
            }
        }
    }

    private fun merge(old: List<Flight>, new: List<Flight>) = (new + old).distinctBy { it.startMs }.sortedByDescending { it.startMs }

    /** Adds the flight, or replaces the copy saved earlier in the same flight. */
    fun save(f: Flight) {
        _flights.update { merge(it, listOf(f)) }
        io.launch {
            try {
                dir.mkdirs()
                val tmp = File(dir, "${f.startMs}.tmp")
                tmp.writeText(FlightLogFormat.toJson(f))
                if (!tmp.renameTo(File(dir, "${f.startMs}.json"))) throw IOException("rename")
            } catch (e: IOException) {
                Log.w("DroneSurvey/FlightLog", "save", e)
                _problem.value = "The phone couldn't save a flight. Check its free space."
            }
        }
    }

    /** Writes an export to the place the pilot picked. */
    suspend fun export(uri: android.net.Uri, text: String) = withContext(Dispatchers.IO) {
        (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Couldn't open that place to save.")).use { it.write(text.toByteArray()) }
    }
}
