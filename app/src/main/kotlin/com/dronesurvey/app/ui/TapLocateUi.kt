package com.dronesurvey.app.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.dronesurvey.app.AppState
import com.dronesurvey.core.CameraPose
import com.dronesurvey.core.Fov
import com.dronesurvey.core.TapFix
import com.dronesurvey.core.TapGround
import com.dronesurvey.core.TapLocate
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Press and hold anywhere on the picture: reports where, as 0..1 of its width and height from the top-left. It only watches
 * (nothing is consumed), so pin and zone taps on the picture still work. A hold rather than a tap, so a stray touch in flight
 * never drops a pin; the map's own press and hold drops one the same way.
 */
@Composable
fun Modifier.holdToLocate(enabled: Boolean, onHold: (Double, Double) -> Unit): Modifier {
    if (!enabled) return this
    val latest = rememberUpdatedState(onHold)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // null when the long-press time passed with the finger still down and still: that's a hold
            val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                }
            }
            if (ended == null && size.width > 0 && size.height > 0)
                latest.value(down.position.x.toDouble() / size.width, down.position.y.toDouble() / size.height)
        }
    }
}

/**
 * Where the point ([x], [y]) of the picture (0..1 from its top-left) meets the ground, as tap to locate finds it, or the reason
 * it can't be placed, for the pilot. Reads the drone's state only; nothing is sent to the drone. [pose] is the camera's height
 * above the ground below it, as the footprint uses.
 */
suspend fun locatePoint(
    app: AppState, t: Telemetry, pose: CameraPose?, fresh: Boolean, fov: Fov, zoomKnown: Boolean,
    x: Double, y: Double, homeGroundM: Double?, takeoffAboveGroundM: Double,
): Pair<TapFix?, String?> {
    when {
        pose == null || !fresh || !pose.position.valid -> return null to "No fresh drone position, so that spot can't be placed."
        t.gimbalPitchDeg == null -> return null to "The camera tilt isn't known yet, so that spot can't be placed."
        !zoomKnown -> return null to "Wait for the zoom to settle, then hold the picture again."
    }
    val p = pose!!
    val home = t.home?.takeIf { it.valid }
    // load the ground heights out to the farthest spot a ray is followed; a slow network just means level ground
    withTimeoutOrNull(4_000) { app.terrainTiles.ensure(p.position, TapLocate.MAX_RANGE_M) }
    // the camera's height above sea level from the same tiles as the ground (as the synthetic view does), else the lidar point
    val homeMsl = home?.let { app.terrainTiles.heightAt(it) } ?: homeGroundM
    val up = t.heightM
    val camMsl = if (homeMsl != null && up != null) homeMsl + takeoffAboveGroundM + up else null
    val fix = withContext(Dispatchers.Default) { TapLocate.locate(p, fov, x, y, t.gimbalPitchReported, camMsl, app.terrainTiles::heightAt) }
    return if (fix == null) null to "That spot is at or too near the horizon. Hold lower in the picture." else fix to null
}

/** Tap to locate (core TapLocate): pins where the held spot of the picture meets the ground in My spots, and says how far off it is likely to be. */
fun locateAndPin(
    app: AppState, scope: CoroutineScope, t: Telemetry, pose: CameraPose?, fresh: Boolean, fov: Fov, zoomKnown: Boolean,
    x: Double, y: Double, homeGroundM: Double?, takeoffAboveGroundM: Double, demo: Boolean, toast: (String?) -> Unit,
) {
    scope.launch {
        val (fix, why) = locatePoint(app, t, pose, fresh, fov, zoomKnown, x, y, homeGroundM, takeoffAboveGroundM)
        if (fix == null) { toast(why); return@launch }
        app.kml.addSpot(fix.position, fix.note(demo)).join()
        toast("Pinned " + app.surveyMode.coords(fix.position) + ", likely within " + Units.distance(fix.likelyErrorM) +
            if (fix.ground == TapGround.FLAT) " (level ground guess)" else "")
    }
}

/**
 * The rangefinder gauge's reading: where the middle of the picture meets the ground, worked out twice a second while [on]
 * (flying, gauge switched on), else null. The same sum as holding the picture's centre; reads the drone's state only.
 */
@Composable
fun rememberCentreRange(on: Boolean, read: suspend () -> TapFix?): TapFix? {
    val latest = rememberUpdatedState(read)
    return produceState<TapFix?>(null, on) {
        value = null
        while (on) { value = latest.value(); delay(500) }
    }.value
}
