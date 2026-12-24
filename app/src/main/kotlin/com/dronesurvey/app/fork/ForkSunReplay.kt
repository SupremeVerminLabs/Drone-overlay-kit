package com.dronesurvey.app.fork

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.ReplayTrack
import com.dronesurvey.core.Sun
import com.dronesurvey.core.SunDay
import com.dronesurvey.core.Telemetry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** Pack 03 N and S colours: the sun's yellow and replay's lavender, kept apart from live colours so replay never looks live. */
object SunReplayColors {
    val SUN = Color(0xFFFFD54A)
    const val SUN_HEX = "#FFD54A"
    val REPLAY = Color(0xFFD7B4F8)
}

// ---------------- N: sun times ----------------

/** What the map draws for the sun: a line from the site toward the sun, a sun disc at its end and the bearing. */
data class SunMapData(val from: LatLon, val azimuthDeg: Double, val label: String, val up: Boolean)

/** The sun line's GeoJSON (300 m long, so it reads at the zooms people fly at). */
fun sunGeoJson(s: SunMapData): String {
    val end = Geo.destination(s.from, s.azimuthDeg, 300.0)
    fun c(p: LatLon) = "[${p.lon},${p.lat}]"
    return """{"type":"FeatureCollection","features":[""" +
        """{"type":"Feature","geometry":{"type":"LineString","coordinates":[${c(s.from)},${c(end)}]},"properties":{"kind":"line"}},""" +
        """{"type":"Feature","geometry":{"type":"Point","coordinates":${c(end)}},"properties":{"kind":"sun","label":${org.json.JSONObject.quote(s.label)},"up":${s.up}}}]}"""
}

private fun clock(ctx: android.content.Context, ms: Long): String =
    SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm a", Locale.US).format(Date(ms))

/** "Sunrise 7:18 AM · Golden hour ≈4:09 PM · Sunset 4:46 PM" for the chosen site's local day (pack 03 N01). */
@Composable
fun SunBanner(day: SunDay?, place: String, modifier: Modifier = Modifier) {
    val pal = LocalPalette.current
    val ctx = LocalContext.current
    val text = when {
        day == null -> "Sun times need a place: pick a pin, or wait for home or the phone's location"
        day.alwaysUp -> "The sun stays up all day here"
        day.alwaysDown -> "The sun stays down all day here"
        else -> listOfNotNull(
            day.sunriseMs?.let { "Sunrise " + clock(ctx, it) },
            day.eveningGoldenStartMs?.let { "Golden hour ≈" + clock(ctx, it) },
            day.sunsetMs?.let { "Sunset " + clock(ctx, it) },
        ).joinToString(" · ")
    }
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(pal.surface.copy(alpha = 0.94f)).border(1.5.dp, SunReplayColors.SUN, RoundedCornerShape(8.dp))
        .padding(horizontal = 14.dp, vertical = 6.dp).testTag("sun-banner"), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = SunReplayColors.SUN, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("At $place · flat horizon; a ridge can shade it sooner", color = pal.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The sun line's label: "238° SW", or "Below horizon". */
fun sunLabel(azimuthDeg: Double, elevationDeg: Double): String = if (elevationDeg < Sun.HORIZON_DEG) "Below horizon" else Sun.bearingText(azimuthDeg)

// ---------------- S: replay ----------------

/** A saved flight's playhead as the numbers the live strip shows. Not connected to anything; flying stays false. */
fun replayTelemetry(f: ReplayTrack.Frame, home: LatLon?): Telemetry {
    val p = f.point
    val yaw = p.yawDeg
    val speed = if (f.inGap) 0.0 else p.speedMs
    return Telemetry(
        connected = !f.inGap, stateFresh = !f.inGap, model = DroneModel.OTHER, position = f.position, heightM = if (f.inGap) null else p.heightM,
        home = home, homeSet = home != null, aircraftYawDeg = yaw,
        velN = if (yaw != null) speed * cos(Geo.rad(yaw)) else 0.0, velE = if (yaw != null) speed * sin(Geo.rad(yaw)) else 0.0,
        velD = if (f.inGap) 0.0 else -p.climbMs, batteryPct = p.batteryPct, gimbalPitchDeg = p.pitchDeg, gimbalYawDeg = yaw,
    )
}

/** Replay header (pack 03 S01): lavender title, the flight's date, and Exit replay. */
@Composable
fun ReplayHeader(startMs: Long, onExit: () -> Unit, modifier: Modifier = Modifier) {
    val pal = LocalPalette.current
    val ctx = LocalContext.current
    Row(modifier.fillMaxWidth().height(56.dp).background(pal.base).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(com.dronesurvey.app.ui.DsIcons.Time, null, Modifier.size(24.dp), tint = SunReplayColors.REPLAY)
        Spacer(Modifier.width(10.dp))
        Text("REPLAY / Saved flight", color = SunReplayColors.REPLAY, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(SimpleDateFormat("MMM d", Locale.US).format(Date(startMs)) + " · " + clock(ctx, startMs), color = pal.secondary, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f))
        Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onExit).padding(horizontal = 12.dp).semantics { contentDescription = "Exit replay" },
            contentAlignment = Alignment.Center) {
            Text("Exit replay", color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** The scrubber: where the playhead is, the flight's length, and a note when the playhead sits in a hole in the log. */
@Composable
fun ReplayScrubber(track: ReplayTrack, offsetMs: Long, inGap: Boolean, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val pal = LocalPalette.current
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(ReplayTrack.clock(offsetMs), color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(64.dp))
        Slider(offsetMs.toFloat(), { onSeek(it.toLong()) }, Modifier.weight(1f).testTag("replay-scrubber"), valueRange = 0f..track.durationMs.coerceAtLeast(1).toFloat(),
            colors = SliderDefaults.colors(thumbColor = SunReplayColors.REPLAY, activeTrackColor = SunReplayColors.REPLAY, inactiveTrackColor = pal.raised))
        Text(ReplayTrack.clock(track.durationMs), color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(64.dp))
    }
    if (inGap) Text("No data here: the log has a gap (lost link or no GPS). Nothing is filled in.", color = pal.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 16.dp).testTag("replay-gap"))
}

/** "PLAYHEAD / Battery 84%" beside the strip. */
@Composable
fun ReplayPlayhead(batteryPct: Int?, photos: Int, modifier: Modifier = Modifier) {
    val pal = LocalPalette.current
    Column(modifier) {
        Text("PLAYHEAD", color = SunReplayColors.REPLAY, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("Battery " + (batteryPct?.let { "$it%" } ?: "—"), color = pal.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text("$photos photo" + if (photos == 1) "" else "s", color = pal.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
