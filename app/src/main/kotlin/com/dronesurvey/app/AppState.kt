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
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Everything that lives as long as the app: settings, KML files, heights, and which drone (real or demo) is shown. */
class AppState(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = SettingsStore(context)
    val elevation = Elevation(context)
    val kml = KmlLibrary(context, elevation)
    val updater = com.dronesurvey.app.update.Updater(context)
    private var demo: DemoDrone? = null

    private val _source = MutableStateFlow<DroneSource>(DjiDrone)
    val source: StateFlow<DroneSource> = _source

    @OptIn(ExperimentalCoroutinesApi::class)
    val telemetry = _source.flatMapLatest { it.telemetry }.stateIn(scope, SharingStarted.Eagerly, DjiDrone.telemetry.value)
    @OptIn(ExperimentalCoroutinesApi::class)
    val status = _source.flatMapLatest { it.status }.stateIn(scope, SharingStarted.Eagerly, "")

    /** The drone's path this session, thinned to a point every couple of metres. */
    private val _track = MutableStateFlow<List<LatLon>>(emptyList())
    val track: StateFlow<List<LatLon>> = _track

    /** The feature fork's additions (flight logs, call-outs, lidar line of sight, pilot marker). */
    val fork = com.dronesurvey.app.fork.ForkFeatures(context, scope, telemetry, elevation)
    /** Feature fork: automated sticks (off at every start). */
    val sticks = com.dronesurvey.app.fork.AutoSticksController(scope, source, telemetry)
    /** Feature fork: guided scan of an area for a 3D model, and the 3D results viewer. Never moves the drone. */
    /** Feature fork (pack 03 O/P): mesh nodes from the pilot's Meshtastic radio; connects only on the pilot's press. */
    val mesh = com.dronesurvey.app.fork.MeshFeatures(context, telemetry)
    val scan = com.dronesurvey.app.fork.ScanFeatures(context, scope, telemetry, elevation, fork.pilot)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val returnHeight: kotlinx.coroutines.flow.Flow<Int?> = _source.flatMapLatest { it.sticks?.returnHeightM ?: kotlinx.coroutines.flow.flowOf(null) }

    init {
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
        scope.launch { telemetry.map { it.home to it.position }.collect { (h, p) -> kml.setReference(h, p) } }
        // feature fork (pack 03 I): the return height the drone reports, for the terrain-to-home sketch (read only)
        scope.launch { returnHeight.collect { fork.returnSettingM = it } }
    }

    fun setDemo(on: Boolean) {
        settings.update { it.copy(demo = on) }
        _track.value = emptyList()
        if (on) {
            val d = DemoDrone(phoneLocation() ?: DEFAULT_DEMO_CENTER).also { it.start() }
            demo?.stop(); demo = d; _source.value = d
        } else {
            demo?.stop(); demo = null; _source.value = DjiDrone
        }
    }

    fun clearTrack() { _track.value = emptyList() }

    @SuppressLint("MissingPermission")
    fun phoneLocation(): LatLon? = runCatching {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }?.let { LatLon(it.latitude, it.longitude) }
    }.getOrNull()?.takeIf { it.valid }.also { DjiDrone.fallbackLocation = it ?: DjiDrone.fallbackLocation }

    companion object {
        /** Georgetown, California: where demo mode circles if the phone's location isn't known. */
        val DEFAULT_DEMO_CENTER = LatLon(38.9071, -120.8388)
    }
}
