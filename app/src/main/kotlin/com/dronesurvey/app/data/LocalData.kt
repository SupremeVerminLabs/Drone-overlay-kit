package com.dronesurvey.app.data

import com.dronesurvey.core.LocalDataMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Local data mode, the one gate the app's own fetchers ask before they go online (weather, airspace, TFRs, planes, map tiles,
 * heights, updates, crash reports, the live stream). Never asked by DJI's SDK code: registration, fly zones and Remote ID are DJI's.
 */
object LocalData {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on

    /** From the saved setting at start, and from the switch. */
    fun set(on: Boolean) {
        _on.value = on
        MapNetwork.applyLocalData(on)
    }

    /** Null when [feature] may go online; otherwise the line saying it's off because of Local data mode. */
    fun blocked(feature: String): String? = if (_on.value) LocalDataMode.off(feature) else null

    /** Throws [Off] when Local data mode is on. */
    fun check(feature: String) { blocked(feature)?.let { throw Off(it) } }

    class Off(message: String) : java.io.IOException(message)
}
