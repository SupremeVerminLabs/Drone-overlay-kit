package com.dronesurvey.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.data.AppSettings
import com.dronesurvey.core.ContactKind
import com.dronesurvey.core.ControllerPlace
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.OverlaySet
import com.dronesurvey.core.OverlaySwitch
import com.dronesurvey.core.PastLink
import com.dronesurvey.core.RadioLive
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.WeakHistory
import com.dronesurvey.core.WeakLink
import kotlinx.coroutines.delay

/** The live link in words, and what earlier flights recorded from where the controller is now ([place], null when unknown). */
class RadioLook(val live: String, val history: WeakHistory, val place: LatLon?)

/** The overlay switches of both views with their one Declutter and Restore (core Overlays.kt), and the radio lines. Drawing only. */
class OverlayControls(val set: OverlaySet, val radio: RadioLook?, private val change: ((OverlaySet) -> OverlaySet) -> Unit) {
    fun on(s: OverlaySwitch) = s in set.on
    fun toggle(s: OverlaySwitch) = change { it.toggle(s) }
    fun declutterOrRestore() = change { if (it.decluttered) it.restore() else it.declutter() }
}

/** [t]: the telemetry as shown (marked stale when the reports stop). */
@Composable
fun rememberOverlayControls(app: AppState, settings: AppSettings, t: Telemetry): OverlayControls {
    val fix by app.phoneGps.fix.collectAsState()
    val recent by app.tracks.recentLink.collectAsState()
    val weakOn = settings.map.showWeakLink
    // saved tracks are read again only about a kilometre on, or when a flight starts or ends
    val area = fix?.position?.let { "%.2f,%.2f".format(java.util.Locale.ROOT, it.lat, it.lon) }
    val past by produceState(emptyList<PastLink>(), weakOn, area, t.flying) {
        value = fix?.position?.takeIf { weakOn }?.let { app.tracks.linksNear(it) } ?: emptyList()
    }
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(5_000); value = System.currentTimeMillis() } }
    val model = t.model.takeIf { t.connected && t.stateFresh && it != DroneModel.OTHER }?.label
    val history = remember(past, fix, model, t.flightMode, t.link?.band, now) {
        WeakLink.history(past, fix?.let { ControllerPlace(it.position, it.accuracyM, it.timeMs) }, model, t.flightMode, t.link?.band, maxOf(now, fix?.timeMs ?: 0L))
    }
    return OverlayControls(settings.overlays, RadioLook(RadioLive.line(t, recent, System.currentTimeMillis()), history, fix?.position)) { f ->
        app.settings.update { it.withOverlays(f(it.overlays)) }
    }
}

/** One button for both views: hides every optional overlay, then brings back exactly those. */
@Composable
fun DeclutterRow(o: OverlayControls) {
    val off = o.set.decluttered
    DsButton(if (off) "Restore overlays" else "Declutter", if (off) FlightIcons.View else FlightIcons.Hide,
        Modifier.fillMaxWidth().testTag(if (off) "overlays-restore" else "overlays-declutter"),
        style = if (off) BtnStyle.ACCENT else BtnStyle.QUIET, enabled = off || o.set.on.isNotEmpty(), width = null, onClick = o::declutterOrRestore)
    Gap(4.dp)
    Text(if (off) "Hidden on the camera and the map. Restore brings back the same ${o.set.before?.size ?: 0}."
        else "Hides every optional overlay on the camera and the map. Warnings, power lines and close aircraft stay.",
        color = LocalPalette.current.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    Gap(8.dp)
}

/** The radio lines on Flight status. */
@Composable
fun RadioLines(r: RadioLook, weakOn: Boolean = true) {
    val p = LocalPalette.current
    Text(r.live, Modifier.testTag("radio-live"), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    if (weakOn) Text(r.history.line, Modifier.testTag("radio-history"), color = if (r.history.sectors.isEmpty()) p.secondary else p.caution, fontSize = 13.sp)
    Text("Trees, ground and interference change a link. No range is promised.", color = p.secondary, fontSize = 12.sp)
}

/** The marks aircraft are drawn with, on the picture and on the map: a plane, a helicopter, a drone, or a hollow diamond when the type isn't reported. */
object AirMarks {
    private val paths = mapOf(
        ContactKind.PLANE to "M12 2q2 0 2 3v4l8 5v2l-8-2v4l3 2v2l-5-1-5 1v-2l3-2v-4l-8 2v-2l8-5V5q0-3 2-3Z",
        ContactKind.HELICOPTER to "M4 4H20M12 4V8M2 7V11H6L10 16H20V14Q20 8 13 8H6M8 20H20M12 16V20M17 16V20",
        ContactKind.DRONE to "M6 6L18 18M18 6L6 18M9 6A3 3 0 1 1 3 6A3 3 0 1 1 9 6M21 6A3 3 0 1 1 15 6A3 3 0 1 1 21 6M9 18A3 3 0 1 1 3 18A3 3 0 1 1 9 18M21 18A3 3 0 1 1 15 18A3 3 0 1 1 21 18",
        ContactKind.UNKNOWN to "M12 3L21 12L12 21L3 12Z",
    ).mapValues { PathParser().parsePathString(it.value).toPath().asAndroidPath() }

    fun draw(c: Canvas, kind: ContactKind, x: Float, y: Float, sizePx: Float, argb: Int) {
        c.save(); c.translate(x - sizePx / 2, y - sizePx / 2); c.scale(sizePx / 24f, sizePx / 24f)
        c.drawPath(paths.getValue(kind), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = argb; style = Paint.Style.STROKE; strokeWidth = 2.4f; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
        })
        c.restore()
    }

    fun imageId(kind: ContactKind) = "air-" + kind.name.lowercase()

    fun bitmap(kind: ContactKind, sizePx: Int): Bitmap =
        Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), kind, sizePx / 2f, sizePx / 2f, sizePx * 0.9f, 0xFF000000.toInt()) }
}
