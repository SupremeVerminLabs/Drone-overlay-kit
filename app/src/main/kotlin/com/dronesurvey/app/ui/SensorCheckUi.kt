package com.dronesurvey.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.companion.VideoTap
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.app.drone.DroneSource
import com.dronesurvey.core.Calibration
import com.dronesurvey.core.CameraFov
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.GimbalCheck
import com.dronesurvey.core.Health
import com.dronesurvey.core.HoverCheck
import com.dronesurvey.core.SensorCheck
import com.dronesurvey.core.SensorRow
import com.dronesurvey.core.Sharpness
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Menu › Aircraft › Sensor check (core/SensorHealth.kt): what the compass, IMU, GPS, downward sensor and gimbal report, the
 * hover check in the air, DJI's calibrations, and the gimbal check that tilts the camera and watches the picture. Advice
 * only: nothing here blocks anything. Calibrations go only through DJI's own calls, on the ground, after the pilot taps Start.
 */
@Composable
fun SensorCheckPanel(modifier: Modifier, app: AppState, takeoffAboveGroundM: Double, onMessage: (String?) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val t by app.telemetry.collectAsState()
    val s by app.sensors.collectAsState()
    val source by app.source.collectAsState()
    val hoverDone by app.hoverResults.collectAsState()
    val rows = SensorCheck.rows(s, t)
    val scope = rememberCoroutineScope()

    var hover by remember { mutableStateOf<HoverCheck?>(null) }
    var hoverTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(hover) {
        val h = hover ?: return@LaunchedEffect
        app.telemetry.collect { tt ->
            h.feed(tt, app.sensors.value, System.currentTimeMillis())
            hoverTick++
            if (h.phase == HoverCheck.Phase.DONE) { app.hoverResults.value = h.results(); hover = null }
        }
    }
    var confirm by remember { mutableStateOf<Calibration?>(null) }
    var started by remember { mutableStateOf<Calibration?>(null) }
    var gimbalBusy by remember { mutableStateOf<String?>(null) }
    var gimbalResult by remember { mutableStateOf<GimbalCheck.Result?>(null) }

    fun runGimbal() {
        if (gimbalBusy != null) return
        gimbalResult = null
        scope.launch {
            gimbalResult = runCatching { gimbalCheck(app, source) { gimbalBusy = it } }.getOrElse { GimbalCheck.Result(GimbalCheck.Cause.UNKNOWN, emptyList(), "The check stopped: ${it.message}") }
            gimbalBusy = null
        }
    }

    var tab by remember { mutableIntStateOf(0) }
    // four tabs, so each reads whole on a phone at large text (Vermin, Jan 1: no scrolling to see a single module)
    CenterPanel("Sensor check", onClose, modifier.testTag("sensor-panel"), pageKey = if (hover != null) -1 else tab) {
        // while the hover check runs, only its prompt and buttons show, so the pilot sees them at a glance
        val running = hover
        if (running != null) {
            hoverTick.let { }   // recompose with each telemetry update while it runs
            SLine("Hover check", bold = true, size = 15)
            SLine(running.prompt(), p.accent, bold = true, size = 16, modifier = Modifier.testTag("hover-prompt"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (running.phase == HoverCheck.Phase.FORWARD) DsButton("Skip this part", null, Modifier.testTag("hover-skip"), style = BtnStyle.QUIET, width = 150.dp) { running.skipForward() }
                DsButton("Stop", null, Modifier.testTag("hover-stop"), style = BtnStyle.QUIET, width = 110.dp) { hover = null }
            }
            SLine("You fly; the app only watches. Keep the drone in sight and clear of obstacles.", p.secondary, 12)
        } else {
        Row(Modifier.panelTop(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Now", "Hover", "Calibrate", "Gimbal").forEachIndexed { i, label ->
                val on = tab == i
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.accent else p.raised.copy(alpha = 0.6f))
                        .selectable(selected = on, role = Role.Tab) { tab = i }.padding(horizontal = 4.dp, vertical = 4.dp)
                        .testTag("sensor-tab-${label.lowercase()}"),
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = if (on) p.onLight else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
            }
        }
        Gap(8.dp)
        when (tab) {
        0 -> {
        // ---- what it means ----
        for (r in SensorCheck.readiness(rows, hoverDone)) {
            SLine("${r.what}: ${readyWord(r.health)}", healthColor(p, r.health), bold = true, modifier = Modifier.testTag("sensor-ready-${r.what.lowercase().replace(' ', '-')}"))
            SLine(r.text, p.secondary, 12)
            Gap(4.dp)
        }
        Gap(4.dp)
        SLine(if (t.flying) "Now, in the air" else "Now, on the ground", bold = true, size = 15)
        if (rows.isEmpty()) SLine("No drone linked. Turn on the drone and plug in the remote.", p.secondary)
        for (r in rows) {
            SensorRowView(r, Modifier.testTag("sensor-row-${r.key}"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                r.fix?.takeIf { r.health != Health.OK }?.let { c -> DsButton(c.label, null, Modifier.testTag("sensor-fix-${r.key}"), style = BtnStyle.QUIET, width = 250.dp) { confirm = c; tab = 2 } }
                if (r.gimbalHelp) DsButton("Check the gimbal", null, Modifier.testTag("sensor-gimbal-help-${r.key}"), style = BtnStyle.QUIET, width = 170.dp, enabled = gimbalBusy == null) { tab = 3; runGimbal() }
            }
            Gap(4.dp)
        }
        }

        // ---- the hover check ----
        1 -> {
        SLine("In the air: hover check", bold = true, size = 15)
        run {
            SLine("10 s hovering still, ${com.dronesurvey.core.Units.ft(HoverCheck.MIN_HEIGHT_M)} up or higher, then 5 s flying straight forward. It checks the drone holds its place " +
                "and height, doesn't circle, and flies where its nose points (the compass).", p.secondary, 12)
            DsButton("Start hover check", null, Modifier.testTag("hover-start"), style = BtnStyle.ACCENT, enabled = t.flying && t.stateFresh, width = 200.dp) {
                hover = HoverCheck(takeoffAboveGroundM)
            }
            if (!t.flying) SLine("Take off first.", p.secondary, 12)
        }
        hoverDone?.let { res ->
            SLine("Last hover check", p.secondary, 12, bold = true)
            for (r in res) {
                SensorRowView(r, Modifier.testTag("hover-row-${r.key}"))
                r.fix?.takeIf { r.health != Health.OK }?.let { c -> DsButton(c.label, null, Modifier.testTag("hover-fix-${r.key}"), style = BtnStyle.QUIET, width = 250.dp) { confirm = c; tab = 2 } }
            }
        }
        }

        // ---- calibrations, through DJI's own calls ----
        2 -> {
        SLine("Calibrate", bold = true, size = 15)
        val c = confirm
        if (c != null) {
            SLine(c.label, bold = true)
            SLine(SensorCheck.calibrationIntro(c), modifier = Modifier.testTag("calib-intro"))
            val block = SensorCheck.calibrationBlock(c, t, s)
            block?.let { SLine(it, p.caution, bold = true, modifier = Modifier.testTag("calib-block")) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DsButton("Start", null, Modifier.testTag("calib-start"), style = BtnStyle.ACCENT, enabled = block == null, width = 120.dp) {
                    confirm = null; started = c
                    source.startCalibration(c) { e -> if (e != null) { onMessage("${c.label}: $e"); started = null } }
                }
                DsButton("Cancel", null, Modifier.testTag("calib-cancel"), style = BtnStyle.QUIET, width = 120.dp) { confirm = null }
            }
        } else {
            for (k in Calibration.entries) {
                val progress = SensorCheck.calibrationProgress(k, s)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DsButton(k.label, null, Modifier.testTag("calib-${k.name.lowercase()}"), style = BtnStyle.QUIET, width = 250.dp) { confirm = k }
                    if (k == Calibration.COMPASS && s.compassCalibration in setOf("HORIZONTAL", "VERTICAL"))
                        DsButton("Stop", null, Modifier.testTag("calib-stop"), style = BtnStyle.QUIET, width = 90.dp) { source.stopCalibration(k) { e -> onMessage(e ?: "Compass calibration stopped.") } }
                }
                val runningNow = when (k) {
                    Calibration.COMPASS -> s.compassCalibration in setOf("HORIZONTAL", "VERTICAL")
                    Calibration.IMU -> s.imuCalibration == "CALIBRATING"
                    Calibration.GIMBAL -> s.gimbalCalibrating == true
                }
                if (progress != null && (started == k || runningNow)) SLine(progress, p.accent, bold = true, modifier = Modifier.testTag("calib-progress-${k.name.lowercase()}"))
            }
            SLine("Vision sensors: DJI's SDK has no calibration call for them, so the app can't start one. On the Air 2, Air 2S and Mavic 2, DJI Assistant 2 " +
                "on a computer does it. Wiping the sensor windows fixes most warnings.", p.secondary, 12, modifier = Modifier.testTag("calib-vision"))
        }
        }

        // ---- the gimbal ----
        else -> {
        rows.firstOrNull { it.key == "gimbal" }?.let { SensorRowView(it, Modifier.testTag("gimbal-now")) }
        SLine("The app tilts the camera 20° and back, and watches what the gimbal reports and what the picture does.", p.secondary, 12)
        DsButton(gimbalBusy ?: "Check the gimbal", null, Modifier.testTag("gimbal-check"), style = BtnStyle.ACCENT, width = 220.dp,
            enabled = gimbalBusy == null && t.connected) { runGimbal() }
        gimbalResult?.let { r ->
            SLine(r.cause.label, if (r.cause == GimbalCheck.Cause.NORMAL) p.accent else p.caution, bold = true, size = 15, modifier = Modifier.testTag("gimbal-verdict"))
            for (f in r.findings) SLine("• $f", size = 12)
            SLine(r.next, modifier = Modifier.testTag("gimbal-next"))
        }
        Gap(4.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DsButton("Roll −0.1°", null, Modifier.testTag("gimbal-roll-left"), style = BtnStyle.QUIET, width = 120.dp, enabled = t.connected) { source.fineTuneGimbalRoll(-0.1) { e -> e?.let(onMessage) } }
            DsButton("Roll +0.1°", null, Modifier.testTag("gimbal-roll-right"), style = BtnStyle.QUIET, width = 120.dp, enabled = t.connected) { source.fineTuneGimbalRoll(0.1) { e -> e?.let(onMessage) } }
        }
        SLine("Roll trim: " + (s.gimbalRollFineTuneDeg?.let { String.format(Locale.US, "%+.1f°", it) } ?: "not reported") +
            ". Use it when the horizon leans after a gimbal calibration.", p.secondary, 12)
        (source as? DemoDrone)?.let { d ->
            var stuck by remember { mutableStateOf(d.demoGimbalStuck) }
            PanelRow(null, "Try a gimbal fault", "Demo drone: the gimbal won't move", Modifier.testTag("demo-gimbal-fault"), checked = stuck) {
                stuck = !stuck; d.demoGimbalFault(stuck); gimbalResult = null
            }
        }
        }
        }
        Gap(6.dp)
        SLine("Advice only: it never blocks take-off or any button. DJI's own checks and limits still apply.", p.secondary, 12)
        }
    }
}

@Composable
private fun SensorRowView(r: SensorRow, modifier: Modifier) {
    val p = LocalPalette.current
    Column(modifier) {
        SLine("${r.name}: ${r.health.word}", healthColor(p, r.health), bold = true)
        SLine(r.text, p.secondary, 12)
    }
}

private fun readyWord(h: Health) = when (h) { Health.OK -> "ready"; Health.CAUTION -> "check first"; Health.PROBLEM -> "not advised"; Health.UNKNOWN -> "unknown" }

private fun healthColor(p: Palette, h: Health): Color = when (h) { Health.OK -> p.accent; Health.CAUTION -> p.caution; Health.PROBLEM -> p.danger; Health.UNKNOWN -> p.secondary }

@Composable
private fun SLine(text: String, color: Color = LocalPalette.current.text, size: Int = 13, bold: Boolean = false, modifier: Modifier = Modifier) =
    Text(text, color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else null, modifier = modifier)

private const val FRAME_W = 320

/** A frame of the live video as luminance, or null when there is no picture yet. */
private suspend fun lumFrame(app: AppState): Triple<IntArray, Int, Int>? {
    val jpeg = VideoTap.jpegFrame(app, FRAME_W, 80) ?: return null
    return withContext(Dispatchers.Default) {
        val b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return@withContext null
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        Triple(Sharpness.luminance(px), b.width, b.height).also { b.recycle() }
    }
}

private suspend fun tilt(source: DroneSource, deg: Double): String? = suspendCancellableCoroutine { k -> source.setGimbalPitch(deg) { e -> if (k.isActive) k.resume(e) } }

/**
 * The gimbal check's steps: four still frames for shake, the horizon near level, then two 20° tilts, each watched for up to
 * 2.5 s in what the gimbal reports and compared frame to frame. Only tilts the camera; sends nothing else.
 */
private suspend fun gimbalCheck(app: AppState, source: DroneSource, say: (String) -> Unit): GimbalCheck.Result {
    val back = (app.telemetry.value.gimbalPitchDeg ?: -30.0).coerceIn(-85.0, 0.0)
    // closing the panel or a refused tilt still puts the camera back where it was
    try { return gimbalSteps(app, source, say) } finally { withContext(kotlinx.coroutines.NonCancellable) { tilt(source, back) } }
}

private suspend fun gimbalSteps(app: AppState, source: DroneSource, say: (String) -> Unit): GimbalCheck.Result {
    val t0 = app.telemetry.value
    val model = if (t0.model == DroneModel.OTHER) DroneModel.MINI_2 else t0.model
    val vFov = CameraFov.of(model, t0.cameraMode).vDeg
    val start = (t0.gimbalPitchDeg ?: -30.0).coerceIn(-85.0, 0.0)
    if (t0.gimbalPitchDeg == null || kotlin.math.abs(start - (t0.gimbalPitchDeg ?: start)) > 1) { tilt(source, start); delay(1_500) }
    say("Holding still…")
    val still = ArrayList<IntArray>()
    var w = 0; var h = 0
    repeat(4) { lumFrame(app)?.let { (l, fw, fh) -> still += l; w = fw; h = fh }; delay(150) }
    // the right third of the picture: any part moves the same for a tilt, and it keeps clear of the demo picture's writing
    val x0 = w * 2 / 3
    val shake = if (still.size >= 3) GimbalCheck.shake(still, w, h, x0) else null
    val tNow = app.telemetry.value
    val horizon = if (still.isNotEmpty() && (tNow.gimbalPitchDeg ?: start) > -25) GimbalCheck.horizonTilt(still.last(), w, h) else null
    val steps = ArrayList<GimbalCheck.Step>()
    var from = start
    for (to in GimbalCheck.plan(start)) {
        say(String.format(Locale.US, "Tilting to %.0f°…", to))
        val before = lumFrame(app)
        val repBefore = app.telemetry.value.takeIf { it.gimbalPitchReported }?.gimbalPitchDeg
        val err = tilt(source, to)
        if (err != null) return GimbalCheck.Result(GimbalCheck.Cause.UNKNOWN, steps.map { "${it.fromDeg}° to ${it.toDeg}°" }, "The drone refused the tilt: $err")
        val sentAt = System.currentTimeMillis()
        var reachedMs: Long? = null
        var overloaded = false; var atStop = false
        while (System.currentTimeMillis() - sentAt < 2_500) {
            delay(100)
            val tt = app.telemetry.value; val ss = app.sensors.value
            overloaded = overloaded || ss.gimbalOverloaded == true
            atStop = atStop || ((ss.gimbalPitchAtStop == true) && to > -88)
            if (reachedMs == null && tt.gimbalPitchReported && tt.gimbalPitchDeg?.let { kotlin.math.abs(it - to) <= 2.5 } == true) { reachedMs = System.currentTimeMillis() - sentAt; break }
        }
        delay(400)
        val after = lumFrame(app)
        val repAfter = app.telemetry.value.takeIf { it.gimbalPitchReported }?.gimbalPitchDeg
        val shift = if (before != null && after != null && before.second == after.second && before.third == after.third)
            GimbalCheck.shift(GimbalCheck.rowProfile(before.first, before.second, before.third, before.second * 2 / 3),
                GimbalCheck.rowProfile(after.first, after.second, after.third, after.second * 2 / 3), before.third * 2 / 3)
        else null
        val fh = after?.third ?: before?.third ?: 180
        steps += GimbalCheck.Step(from, to, repBefore, repAfter, reachedMs, shift, GimbalCheck.expectedShift(to - from, fh, vFov), overloaded, atStop)
        from = to
    }
    return GimbalCheck.judge(steps, shake, horizon, app.telemetry.value.gimbalRollDeg, if (h > 0) h else 180)
}
