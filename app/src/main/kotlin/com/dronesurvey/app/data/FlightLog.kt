package com.dronesurvey.app.data

import android.content.Context
import android.util.Log
import com.dronesurvey.core.Flight
import com.dronesurvey.core.FlightLogFormat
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

    init {
        io.launch {
            val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            val read = files.mapNotNull { f -> runCatching { f.readText() }.getOrNull()?.let(FlightLogFormat::fromJson) }
            if (read.size < files.size) _problem.value = "Flights that couldn't be read: ${files.size - read.size}."
            _flights.update { now -> merge(read, now) }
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
