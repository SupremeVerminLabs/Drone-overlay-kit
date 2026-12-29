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
 * Only the airports within [REGION_M] of the drone (or phone) are kept in memory; the file is read again when it moves
 * more than [RELOAD_M] from where that region was read. [nearby] follows the drone as it moves.
 */
class AirportData(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val _dataset = MutableStateFlow<AirportDataset?>(null)
    /** Null until first read; empty (total 0) if the bundled file couldn't be read. */
    val dataset: StateFlow<AirportDataset?> = _dataset
    private val _nearby = MutableStateFlow<List<NearbyAirport>>(emptyList())
    val nearby: StateFlow<List<NearbyAirport>> = _nearby
    @Volatile private var lastOrigin: LatLon? = null
    private var regionCenter: LatLon? = null

    private suspend fun region(origin: LatLon): AirportDataset = lock.withLock {
        val c = regionCenter
        val cur = _dataset.value
        if (cur != null && c != null && cur.total > 0 && Geo.distanceM(c, origin) < RELOAD_M) return cur
        val d = runCatching {
            context.assets.open(ASSET).use { raw ->
                // gzip data; also read a plain copy, in case a build tool ever unpacks it
                val inp = java.io.BufferedInputStream(raw).apply { mark(2) }
                val gz = inp.read() == 0x1f && inp.read() == 0x8b
                inp.reset()
                (if (gz) GZIPInputStream(inp) else inp).bufferedReader().useLines { Airports.parse(it, origin, REGION_M) }
            }
        }.onFailure { Log.w(TAG, "couldn't read the airport list $ASSET", it) }
            .getOrDefault(AirportDataset("", "", emptyList(), 0))
        Log.i(TAG, "airport list: ${d.airports.size} of ${d.total} kept round the drone (${d.date})")
        regionCenter = origin
        _dataset.value = d
        d
    }

    /** The country code of the airport nearest [at], or null when there is none within [REGION_M]. */
    suspend fun nearestCountry(at: LatLon): String? = region(at).airports.minByOrNull { Geo.distanceM(it.position, at) }?.country

    /** Recomputes the airports round [origin] when it has moved more than [MOVE_M] since last time. Null clears the list. */
    fun update(origin: LatLon?) {
        if (origin == null || !origin.valid) { lastOrigin = null; _nearby.value = emptyList(); return }
        val last = lastOrigin
        if (last != null && Geo.distanceM(last, origin) < MOVE_M && _dataset.value != null) return
        lastOrigin = origin
        scope.launch { _nearby.value = Airports.nearby(region(origin).airports, origin) }
    }

    companion object {
        // gzip data under a name build tools leave alone: a ".gz" asset was left out of the app (FileNotFoundException on the emulator)
        const val ASSET = "airports.dat"
        // logged under the app's own tag so CI's log filter keeps it
        private const val TAG = "DroneSurvey/Airports"
        const val MOVE_M = 300.0
        const val REGION_M = 150_000.0
        const val RELOAD_M = 80_000.0
    }
}
