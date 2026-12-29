package com.dronesurvey.app.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.dronesurvey.app.AppState
import com.dronesurvey.core.CameraPose
import com.dronesurvey.core.Fov
import com.dronesurvey.core.TapGround
import com.dronesurvey.core.TapLocate
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * Tap to locate (core TapLocate): pins where the held spot of the picture meets the ground in My spots, and says how far off it
 * is likely to be. Reads the drone's state only; nothing is sent to the drone. [pose] is the camera's height above the ground
 * below it, as the footprint uses.
 */
fun locateAndPin(
    app: AppState, scope: CoroutineScope, t: Telemetry, pose: CameraPose?, fresh: Boolean, fov: Fov, zoomKnown: Boolean,
    x: Double, y: Double, homeGroundM: Double?, takeoffAboveGroundM: Double, demo: Boolean, toast: (String?) -> Unit,
) {
    when {
        pose == null || !fresh || !pose.position.valid -> { toast("No fresh drone position, so that spot can't be placed."); return }
        t.gimbalPitchDeg == null -> { toast("The camera tilt isn't known yet, so that spot can't be placed."); return }
        !zoomKnown -> { toast("Wait for the zoom to settle, then hold the picture again."); return }
    }
    val p = pose!!
    scope.launch {
        val fix = locateSpot(app, t, p, fov, x, y, homeGroundM, takeoffAboveGroundM)
        if (fix == null) { toast("That spot is at or too near the horizon. Hold lower in the picture."); return@launch }
        app.kml.addSpot(fix.position, fix.note(demo)).join()
        toast("Pinned " + TapLocate.coords(fix.position) + ", likely within " + Units.distance(fix.likelyErrorM) +
            if (fix.ground == TapGround.FLAT) " (level ground guess)" else "")
    }
}

/**
 * Where the point (x, y) of the picture meets the ground for the camera at [p] (null at or near the horizon). Loads the ground
 * heights first; a slow network just means level ground. Reads the drone's state only; nothing is sent to the drone.
 */
suspend fun locateSpot(
    app: AppState, t: Telemetry, p: CameraPose, fov: Fov, x: Double, y: Double, homeGroundM: Double?, takeoffAboveGroundM: Double,
): com.dronesurvey.core.TapFix? {
    val home = t.home?.takeIf { it.valid }
    // load the ground heights out to the farthest spot a ray is followed
    withTimeoutOrNull(4_000) { app.terrainTiles.ensure(p.position, TapLocate.MAX_RANGE_M) }
    // the camera's height above sea level from the same tiles as the ground (as the synthetic view does), else the lidar point
    val homeMsl = home?.let { app.terrainTiles.heightAt(it) } ?: homeGroundM
    val camMsl = t.heightM?.let { h -> homeMsl?.let { it + takeoffAboveGroundM + h } }
    return withContext(Dispatchers.Default) { TapLocate.locate(p, fov, x, y, t.gimbalPitchReported, camMsl, app.terrainTiles::heightAt) }
}
