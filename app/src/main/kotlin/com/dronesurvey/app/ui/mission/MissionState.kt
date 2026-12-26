package com.dronesurvey.app.ui.mission

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.dronesurvey.app.fork.AutoSticksView
import com.dronesurvey.app.fork.FieldMissionFeatures
import com.dronesurvey.core.Authority
import com.dronesurvey.core.FieldMode
import com.dronesurvey.core.FieldPoint
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Motion
import com.dronesurvey.core.ScanSession

/** How a reviewed leg ended (pack 07 frames 42-46). Shown once; the next leg always needs its own review and hold. */
data class LegResult(val kind: Kind, val spot: Int, val total: Int, val detail: String?, val done: Int) {
    enum class Kind { REACHED, TAKEOVER, STOPPED, LOCKED, FINISHED }
}

/** A point deleted in the builder, kept so Undo can put it back where it was. */
data class DeletedPoint(val index: Int, val point: LatLon?, val waypoint: FieldPoint?)

/**
 * Screen-only state of the mission screens that has to outlive one sheet: the builder's proposed move and last delete, which
 * point's settings are open, a leg's result, whether the settled notice was seen. Nothing here reaches the drone.
 */
@Stable
class MissionUiState {
    /** While moving a builder point: the tapped new place, not yet set (frame 24). */
    var pendingMove by mutableStateOf<LatLon?>(null)
    var lastDeleted by mutableStateOf<DeletedPoint?>(null)
    /** The waypoint whose own settings the builder sheet shows, or null. */
    var pointSettings by mutableStateOf<Int?>(null)
    var legResult by mutableStateOf<LegResult?>(null)
    /** The settled notice of the takeoff check (frame 36) was dismissed. */
    var settledSeen by mutableStateOf(false)

    /** Deletes the selected point, keeping it for Undo. */
    fun delete(f: FieldMissionFeatures, i: Int) {
        val d = f.draft.value
        lastDeleted = if (d.mode == FieldMode.WAYPOINTS) d.waypoints.getOrNull(i)?.let { DeletedPoint(i, null, it) } else d.points.getOrNull(i)?.let { DeletedPoint(i, it, null) }
        f.removePoint(i)
    }

    /** Puts the last deleted point back where it was; with none, removes the last point added. */
    fun undo(f: FieldMissionFeatures) {
        val del = lastDeleted
        if (del == null) { f.undo(); return }
        lastDeleted = null
        f.update { d ->
            when {
                del.waypoint != null && d.mode == FieldMode.WAYPOINTS -> d.copy(waypoints = d.waypoints.toMutableList().apply { add(del.index.coerceIn(0, size), del.waypoint) })
                del.point != null && d.mode != FieldMode.WAYPOINTS -> d.copy(points = d.points.toMutableList().apply { add(del.index.coerceIn(0, size), del.point) })
                else -> d
            }
        }
    }
}

private val RUNNING = setOf(Authority.WARN, Authority.ENABLING, Authority.NEUTRAL, Authority.TRACK, Authority.BRAKE, Authority.RELEASE)

/** True while a reviewed leg is under way and its running bar, not the sticks overlay, carries Stop. */
fun legBarShown(v: AutoSticksView): Boolean = v.motion is Motion.Leg && v.auth in setOf(Authority.ENABLING, Authority.NEUTRAL, Authority.TRACK, Authority.BRAKE, Authority.RELEASE)

/**
 * Watches the automated sticks for the end of a leg and reports how it ended, once: arrived, the pilot's sticks took over,
 * Stop, a lockout, or the whole route done. Stopping or an unconfirmed release is never reported as an ending; the result
 * waits for the drone's read-back (the controller's own states).
 */
@Composable
fun LegWatcher(v: AutoSticksView, session: ScanSession?, missionRunning: Boolean, onResult: (LegResult) -> Unit) {
    var leg by remember { mutableStateOf<Motion.Leg?>(null) }
    LaunchedEffect(v.auth, v.motion) {
        val m = v.motion
        if (m is Motion.Leg && v.auth in RUNNING) { leg = m; return@LaunchedEffect }
        val was = leg ?: return@LaunchedEffect
        val spot = was.spec.spotIndex + 1
        val total = session?.total ?: 0
        val done = session?.doneCount ?: 0
        when (v.auth) {
            Authority.ARRIVED, Authority.CAPTURED -> { leg = null; onResult(LegResult(LegResult.Kind.REACHED, spot, total, null, done)) }
            Authority.CANCELING, Authority.UNKNOWN -> {}   // still waiting for the drone to confirm the release
            Authority.LOCKED, Authority.LAND_FIRST -> {
                leg = null
                val why = v.reason
                val kind = when {
                    why != null && why.contains("moved the sticks") -> LegResult.Kind.TAKEOVER
                    why == null && v.auth == Authority.LOCKED -> LegResult.Kind.STOPPED
                    else -> LegResult.Kind.LOCKED
                }
                onResult(LegResult(kind, spot, total, why ?: v.note, done))
            }
            else -> { leg = null; onResult(LegResult(LegResult.Kind.STOPPED, spot, total, v.note, done)) }
        }
    }
    val finished = missionRunning && session?.finished == true
    LaunchedEffect(finished) {
        if (finished && session != null) onResult(LegResult(LegResult.Kind.FINISHED, session.total, session.total, null, session.doneCount))
    }
}
