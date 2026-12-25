package com.dronesurvey.app.data

import android.content.Context
import android.util.Log
import com.dronesurvey.core.AirportDataset
import com.dronesurvey.core.Airports
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.NearbyAirport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.zip.GZIPInputStream

/**
 * The airport list bundled with the app (OurAirports, public domain; see tools/airports). Works offline, never downloads.
 * Loaded once in the background the first time it's needed; [nearby] follows the drone (or the phone) as it moves.
 */
class AirportData(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val _dataset = MutableStateFlow<AirportDataset?>(null)
    /** Null until loaded; empty if the bundled file couldn't be read. */
    val dataset: StateFlow<AirportDataset?> = _dataset
    private val _nearby = MutableStateFlow<List<NearbyAirport>>(emptyList())
    val nearby: StateFlow<List<NearbyAirport>> = _nearby
    private var lastOrigin: LatLon? = null

    private suspend fun load(): AirportDataset = lock.withLock {
        _dataset.value ?: runCatching {
            context.assets.open(ASSET).use { raw -> GZIPInputStream(raw).bufferedReader().useLines { Airports.parse(it) } }
        }.onFailure { Log.w("AirportData", "couldn't read $ASSET", it) }
            .getOrDefault(AirportDataset("", "", emptyList()))
            .also { _dataset.value = it }
    }

    /** Recomputes the airports round [origin] when it has moved more than [MOVE_M] since last time. Null clears the list. */
    fun update(origin: LatLon?) {
        if (origin == null || !origin.valid) { lastOrigin = null; _nearby.value = emptyList(); return }
        val last = lastOrigin
        if (last != null && Geo.distanceM(last, origin) < MOVE_M && _dataset.value != null) return
        lastOrigin = origin
        scope.launch { _nearby.value = Airports.nearby(load().airports, origin) }
    }

    companion object {
        const val ASSET = "airports.tsv.gz"
        const val MOVE_M = 300.0
    }
}
