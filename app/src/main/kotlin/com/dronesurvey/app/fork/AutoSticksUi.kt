package com.dronesurvey.app.fork

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.HoldBar
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.Authority
import com.dronesurvey.core.AutoSpeed
import com.dronesurvey.core.AutoStickGuard
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FailSafe
import com.dronesurvey.core.FlightFeel
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.Motion
import com.dronesurvey.core.StickCommand
import com.dronesurvey.core.StickMove
import com.dronesurvey.core.StickPositions
import com.dronesurvey.core.TestMoves
import com.dronesurvey.core.Units
import java.util.Locale

/** Astra pack 05 tokens: the preview's yellow, STOP's red, and the grey-blue of anything still waiting for the drone. */
private val PreviewYellow = Color(0xFFFFDA47)
private val StopRed = Color(0xFFBF162D)
private val Pending = Color(0xFFC5D7E5)

/**
 * What to try if the sticks don't respond after a release (pack 05: this is not verified for Mini 2 or Mavic Air 2, so it's
 * shown as something to try, never as a guaranteed escape).
 */
/** DJI documents obstacle braking under virtual sticks only for the Phantom 4: said in every warning, never assumed. */
const val NO_BRAKE = "The drone won't stop for obstacles by itself. Keep the path clear and the drone in sight."

const val ESCAPE = "If the sticks don't respond: press the remote's pause button, then fly by hand. If they still don't respond, " +
    "pilots report that flipping the mode switch away from Normal and back hands the sticks back; that isn't verified for this drone."

/** Demo-only buttons for trying the fallbacks with no drone. */
data class DemoStickControls(
    val weak: Boolean, val lost: Boolean,
    val onWeak: (Boolean) -> Unit, val onLost: (Boolean) -> Unit, val onNudge: () -> Unit,
)

/** Two stick boxes (Mode 2: left turns and climbs, right flies), a dot for each stick. */
@Composable
fun StickPair(label: String, sticks: StickPositions?, color: Color, modifier: Modifier = Modifier, note: String? = null) {
    val p = LocalPalette.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Gap(2.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StickBox(sticks?.leftX, sticks?.leftY, color)
            StickBox(sticks?.rightX, sticks?.rightY, color)
        }
        if (note != null) Text(note, color = p.secondary, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun StickBox(x: Double?, y: Double?, color: Color) {
    val p = LocalPalette.current
    Canvas(Modifier.size(46.dp).clip(RoundedCornerShape(6.dp)).background(p.raised.copy(alpha = 0.7f)).border(1.dp, p.border, RoundedCornerShape(6.dp))) {
        val c = Offset(size.width / 2, size.height / 2)
        drawLine(p.border, Offset(c.x, 4f), Offset(c.x, size.height - 4f), 1.5f)
        drawLine(p.border, Offset(4f, c.y), Offset(size.width - 4f, c.y), 1.5f)
        if (x == null || y == null) return@Canvas
        val r = size.width / 2 - 8f
        val d = Offset(c.x + (x.toFloat() * r), c.y - (y.toFloat() * r))
        if (x != 0.0 || y != 0.0) drawLine(color, c, d, 3f)
        drawCircle(color, 7f, d)
        drawCircle(p.base, 7f, d, style = Stroke(1.5f))
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, current: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(if (selected) p.accent else p.raised)
        .border(if (current) 2.dp else 1.dp, if (current) p.text else p.border, RoundedCornerShape(8.dp))
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center) {
        Text(text + if (current) " ✓" else "", color = if (!enabled) p.disabledText else if (selected) p.onLight else p.text,
            fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun BigStop(onStop: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.height(62.dp).clip(RoundedCornerShape(8.dp)).background(StopRed).clickable(onClick = onStop).padding(horizontal = 16.dp)
        .testTag("sticks-stop").semantics { contentDescription = "Stop automated sticks" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        Icon(DsIcons.Stop, null, Modifier.size(22.dp), tint = Color.White)
        Text("STOP", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun SmallButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.height(44.dp).clip(RoundedCornerShape(8.dp)).background(p.raised).border(1.dp, p.border, RoundedCornerShape(8.dp)).clickable(onClick = onClick)
        .padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** A hold bar for a local (screen-only) action: the gate is answered at once, so the next press can start. */
@Composable
private fun LocalHold(label: String, key: Any, enabled: Boolean = true, modifier: Modifier = Modifier.fillMaxWidth(), onFire: () -> String?) {
    val gate = remember(label) { HoldGate() }
    HoldBar(label, gate, key, modifier, enabled = enabled) { gate.result(onFire()) }
}

private fun ago(ms: Long?): String = when {
    ms == null -> "never"
    ms < 1_000 -> "under 1 s ago"
    ms < 120_000 -> "${ms / 1000} s ago"
    else -> "${ms / 60_000} min ago"
}

/** One stick command in words: "fwd 1.0 m/s · up 0.5 m/s". */
fun describe(c: StickCommand?): String {
    if (c == null) return "nothing"
    if (c.isZero) return "zero (hold still)"
    val parts = mutableListOf<String>()
    if (c.forwardMs != 0.0) parts += String.format(Locale.US, "%s %.1f m/s", if (c.forwardMs > 0) "fwd" else "back", kotlin.math.abs(c.forwardMs))
    if (c.rightMs != 0.0) parts += String.format(Locale.US, "%s %.1f m/s", if (c.rightMs > 0) "right" else "left", kotlin.math.abs(c.rightMs))
    if (c.upMs != 0.0) parts += String.format(Locale.US, "%s %.1f m/s", if (c.upMs > 0) "up" else "down", kotlin.math.abs(c.upMs))
    if (c.yawDegS != 0.0) parts += String.format(Locale.US, "turn %s %.0f°/s", if (c.yawDegS > 0) "right" else "left", kotlin.math.abs(c.yawDegS))
    return parts.joinToString(" · ")
}

/** The status line for each authority state: what the app may do now, never a claim about what the drone did. */
fun statusLine(v: AutoSticksView): Pair<String, String?> {
    val what = (v.motion as? Motion.Leg)?.let { "leg to spot ${it.spec.spotLabel}" } ?: (v.motion as? Motion.Line)?.let { "line, spots ${it.spec.label}" }
        ?: (v.motion as? Motion.AxisCheck)?.move?.label ?: v.motion?.label
    return when (v.auth) {
        Authority.OFF -> "Off" to null
        Authority.DISARMED -> "On, not armed" to (v.missionLine ?: v.note)
        Authority.ARMED -> "Armed: you're flying. Nothing moves until you start a move." to v.note
        Authority.WARN -> "Warning: ${v.countdownSec ?: 0} s. Nothing sent yet." to listOfNotNull(what, NO_BRAKE).joinToString(". ")
        Authority.ENABLING -> "Asking the drone for virtual sticks" to "Nothing is sent until the drone confirms."
        Authority.NEUTRAL -> "Virtual sticks confirmed. Sending zero first." to what
        Authority.TRACK -> "Sending: $what" to (v.legStep?.let { st -> if (v.motion is Motion.Retrace && st.remainingM.isFinite()) "${st.phase} · ${Units.distance(st.remainingM)} to go" else st.phase }
            ?: v.limitNote?.takeIf { v.motion is Motion.Remote })
        Authority.BRAKE -> "Braking: sending zero" to "Waiting for the drone to slow below 1 ft/s."
        Authority.RELEASE -> "Releasing virtual sticks" to "Waiting for the drone to confirm they're off."
        Authority.ARRIVED -> "Released at the spot" to when (v.motion) {
            is Motion.Leg -> v.missionLine ?: "Take the photo. The next leg needs its own review."
            is Motion.Line -> "Waiting for the last photo to save. Take it by hand if it doesn't."
            else -> v.note
        }
        Authority.CAPTURED -> "Spot saved" to (v.missionLine ?: v.note)
        Authority.CANCELING -> "Canceling: virtual sticks being released" to v.reason
        Authority.UNKNOWN -> "Control unconfirmed" to (v.reason ?: "The drone hasn't confirmed virtual sticks are off.")
        Authority.LOCKED -> "Locked" to v.reason
        Authority.LAND_FIRST -> "Land first" to v.reason
    }
}

/**
 * Automated sticks panel (feature fork, Astra pack 05). Off until the pilot holds to turn it on; then arm (hold), choose an axis
 * check or the one reviewed leg, and start it (hold). Every run waits 5 seconds with the preview before anything is sent.
 * STOP is a plain tap.
 */
@Composable
fun SticksPanel(
    modifier: Modifier, v: AutoSticksView, demo: Boolean, demoControls: DemoStickControls?,
    onTurnOn: () -> Unit, onTurnOff: () -> Unit, onArm: () -> String?, onDisarm: () -> Unit, onStartAxis: (StickMove) -> String?,
    onStartLeg: () -> String?, onStop: () -> Unit, onClearLock: () -> String?, onSetFailSafe: (FailSafe) -> Unit, onClose: () -> Unit,
    /** Fly-through lines (default off): the switch, and starting the reviewed line. */
    linesOn: Boolean = false, onLinesOn: (Boolean) -> Unit = {}, onStartLine: () -> String? = { null },
    /** On-screen sticks (default off): the switch, and starting a session. */
    handOn: Boolean = false, onHandOn: (Boolean) -> Unit = {}, onStartHand: () -> String? = { null },
    /** Return along my path (default off): the switch only; it starts from Return home's confirm. */
    retraceOn: Boolean = false, onRetraceOn: (Boolean) -> Unit = {},
    /** Top speed for automated flight, as saved (m/s), for the connected [model]. */
    topSpeedMs: Double = AutoSpeed.DEFAULT_MS, model: DroneModel = DroneModel.DEMO, onTopSpeed: (Double) -> Unit = {},
    /** Slow for what the front sensors see (off by default). */
    obstacleSlow: Boolean = false, onObstacleSlow: (Boolean) -> Unit = {},
    /** Smooth / Normal / Sport, Fight wind and the wind at the drone. */
    pace: PaceControls = PaceControls(),
) {
    val p = LocalPalette.current
    // off: the hold to turn on sits under the page, always in view, beside what it turns on
    val holdOn: (@Composable () -> Unit)? = if (!v.on && v.supported) { { LocalHold("Hold to turn on · 1 s", "on") { onTurnOn(); null } } } else null
    CenterPanel("Automated sticks", onClose, modifier.testTag("sticks-panel"), tag = "PRE-ALPHA", tagColor = p.caution, footer = holdOn) {
        if (!v.on) {
            Text("The app flies the drone with DJI's virtual sticks: short axis checks, one leg to the next scan or mission spot, lines, " +
                "on-screen sticks and Return along my path. It works on your real drone and is untested in real flight: keep your thumbs near the sticks.",
                color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Gap(6.dp)
            // one line each, so they flow into the panel's columns instead of one block taller than the panel
            for (line in listOf(
                "It never arms or takes off, and moves only on your press while the drone is already flying.",
                "Every run first shows the stick push for 5 s. STOP, your sticks, pause, return home or the mode switch stop it.",
                "A weak link either way stops and locks it; weak for 5 s after a run means land before using it again.",
                "If the signal is lost, the drone's own signal-loss setting (shown once on) decides.",
                "Close DJI Fly fully first, so only this app is in charge.",
            )) { Text("• $line", color = p.secondary, fontSize = 12.sp); Gap(3.dp) }
            if (!v.supported) Text("This drone can't take virtual sticks.", color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        } else SticksPanelOn(v, demo, demoControls, onTurnOff, onArm, onDisarm, onStartAxis, onStartLeg, onStop, onClearLock, onSetFailSafe,
            linesOn, onLinesOn, onStartLine, handOn, onHandOn, onStartHand, retraceOn, onRetraceOn, topSpeedMs, model, onTopSpeed, obstacleSlow, onObstacleSlow, pace)
    }
}

/** The pilot's feel for automated flight (Smooth, Normal, Sport), Fight wind, and the wind at the drone (null: no reading). */
data class PaceControls(
    val feel: FlightFeel = FlightFeel.NORMAL, val onFeel: (FlightFeel) -> Unit = {},
    val fightWind: Boolean = false, val onFightWind: (Boolean) -> Unit = {},
    val windMs: Double? = null,
)

/** The top speed for automated flight, in steps up to this drone's own limit, and the optional obstacle slowdown (core/AutoSpeed.kt). */
@Composable
private fun TopSpeedRow(topSpeedMs: Double, model: DroneModel, onTopSpeed: (Double) -> Unit, obstacleSlow: Boolean, onObstacleSlow: (Boolean) -> Unit,
                        pace: PaceControls = PaceControls()) {
    val p = LocalPalette.current
    val top = AutoSpeed.topMs(model, topSpeedMs)
    val max = AutoSpeed.maxMs(model)
    val name = if (model == DroneModel.DEMO) "the demo drone" else "the ${model.short}"
    val sensor = AutoSpeed.front(model)
    val safe = AutoSpeed.sensorStopMs(model)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.45f)).padding(8.dp).testTag("top-speed")) {
        // Smooth, Normal, Sport: how it speeds up, brakes, turns and climbs; picking one also sets its top speed
        Text("Flight feel", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FlightFeel.entries.forEach { f ->
                Chip(f.label, pace.feel == f, false, Modifier.weight(1f).testTag("feel-${f.name.lowercase()}")) { pace.onFeel(f); onTopSpeed(f.speedMs(model)) }
            }
        }
        Text(when (pace.feel) {
            FlightFeel.SMOOTH -> "Gentle starts, stops and turns, for steady video."
            FlightFeel.NORMAL -> "Brisk starts and stops."
            FlightFeel.SPORT -> "Fastest starts, stops, turns and climbs."
        }, color = p.secondary, fontSize = 12.sp)
        Gap(6.dp)
        Text("Top speed for automated flight", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(AutoSpeed.describe(top), color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("top-speed-value"))
        val steps = ((max - AutoSpeed.MIN_MS) / AutoSpeed.STEP_MS).toInt()
        Slider(top.toFloat(), { x -> onTopSpeed((Math.round(x / AutoSpeed.STEP_MS) * AutoSpeed.STEP_MS).coerceIn(AutoSpeed.MIN_MS, max)) },
            Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("top-speed-slider"), valueRange = AutoSpeed.MIN_MS.toFloat()..max.toFloat(),
            steps = (steps - 1).coerceAtLeast(0), colors = SliderDefaults.colors(thumbColor = p.text, activeTrackColor = p.accent, inactiveTrackColor = p.base))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Slower", false, false, Modifier.weight(1f).testTag("top-speed-down"), enabled = top > AutoSpeed.MIN_MS) {
                onTopSpeed((top - AutoSpeed.STEP_MS).coerceAtLeast(AutoSpeed.MIN_MS))
            }
            Chip("Faster", false, false, Modifier.weight(1f).testTag("top-speed-up"), enabled = top < max) { onTopSpeed((top + AutoSpeed.STEP_MS).coerceAtMost(max)) }
        }
        Gap(4.dp)
        Text("Most for $name: ${Units.mph(max)}, its Sport mode or DJI's virtual stick limit. The flight mode switch limits it further: Normal mode is slower.",
            color = p.secondary, fontSize = 12.sp)
        val warn = when {
            sensor == null -> "${name.replaceFirstChar { it.uppercase() }} has no front obstacle sensors: nothing stops it for what's ahead."
            safe != null && top > safe -> "Above ${Units.mph(safe)} it can't stop inside its front sensors' ${Units.ft(sensor.maxM)}. In Sport mode DJI turns the obstacle sensors off."
            else -> "In Sport mode DJI turns the obstacle sensors off."
        }
        Text(warn, color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("top-speed-warning"))
        Gap(4.dp)
        SmallButton(if (pace.fightWind) "Fight wind: on · tap for off" else "Fight wind: off · tap for on", Modifier.fillMaxWidth().testTag("fight-wind")) {
            pace.onFightWind(!pace.fightWind)
        }
        Text("Asks for up to ${Units.mph(max)} to hold ${Units.mph(top)} over the ground in a headwind. Flying into wind uses the battery faster.",
            color = p.secondary, fontSize = 12.sp)
        val wind = pace.windMs
        if (wind != null && wind > max - top) Text("Wind at the drone is about ${Units.mph(wind)}: even at ${Units.mph(max)} it can't hold ${Units.mph(top)} into it.",
            color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("fight-wind-warning"))
        if (sensor != null) {
            Gap(4.dp)
            SmallButton(if (obstacleSlow) "Slow for obstacles ahead: on · tap for off" else "Slow for obstacles ahead: off · tap for on",
                Modifier.fillMaxWidth().testTag("obstacle-slow")) { onObstacleSlow(!obstacleSlow) }
        }
    }
}

@Composable
private fun CheckRow(ok: Boolean?, label: String, detail: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(when (ok) { true -> "✓"; false -> "✗"; null -> "…" }, color = when (ok) { true -> p.accent; false -> p.danger; null -> Pending },
            fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 20.dp))
        Text(label, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(detail, color = p.secondary, fontSize = 12.sp, maxLines = 1)
    }
}

/** Frame 03: each independent check, with how fresh its evidence is. */
@Composable
private fun ControlChecks(v: AutoSticksView) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.45f)).padding(8.dp).testTag("control-checks")) {
        Text("Control checks", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        val up = v.uplinkPct; val down = v.downlinkPct
        CheckRow(if (up == null || down == null) false else up >= AutoStickGuard.STABLE_LINK_PCT && down >= AutoStickGuard.STABLE_LINK_PCT,
            "Remote link, both ways", "up ${up?.let { "$it%" } ?: "?"} · down ${down?.let { "$it%" } ?: "?"}")
        CheckRow(v.stateAgeMs?.let { it <= AutoStickGuard.STALE_MS } ?: false, "Flight controller reporting", ago(v.stateAgeMs))
        val sticks = v.pilot.sticks
        Box(Modifier.testTag("remote-freshness")) {
            CheckRow(sticks != null && v.pilotAgeMs != null && v.sticksSeen && sticks.maxAbs <= AutoStickGuard.PILOT_DEADBAND, "Remote sticks seen, centred",
                if (sticks == null || v.pilotAgeMs == null || !v.sticksSeen) "move one, let go" else "last change ${ago(v.pilotAgeMs)}")
        }
        CheckRow(if (v.failSafe == FailSafe.UNKNOWN) false else (v.failSafeAgeMs ?: Long.MAX_VALUE) <= AutoStickGuard.FAILSAFE_FRESH_MS,
            "Signal-loss setting read", if (v.failSafe == FailSafe.UNKNOWN) "not read" else "${v.failSafe.label}, ${ago(v.failSafeAgeMs)}")
        CheckRow(v.offVerifiedAgeMs?.let { it <= AutoStickGuard.OFF_FRESH_MS } ?: (if (v.active) null else false),
            "Virtual sticks read back off", ago(v.offVerifiedAgeMs))
    }
}

@Composable
private fun SticksPanelOn(
    v: AutoSticksView, demo: Boolean, demoControls: DemoStickControls?,
    onTurnOff: () -> Unit, onArm: () -> String?, onDisarm: () -> Unit, onStartAxis: (StickMove) -> String?,
    onStartLeg: () -> String?, onStop: () -> Unit, onClearLock: () -> String?, onSetFailSafe: (FailSafe) -> Unit,
    linesOn: Boolean, onLinesOn: (Boolean) -> Unit, onStartLine: () -> String?,
    handOn: Boolean, onHandOn: (Boolean) -> Unit, onStartHand: () -> String?,
    retraceOn: Boolean, onRetraceOn: (Boolean) -> Unit,
    topSpeedMs: Double, model: DroneModel, onTopSpeed: (Double) -> Unit,
    obstacleSlow: Boolean, onObstacleSlow: (Boolean) -> Unit,
    pace: PaceControls,
) {
    val p = LocalPalette.current
    var chosenMove by remember { mutableStateOf(TestMoves.all.first()) }
    // 0 axis check, 1 one leg, 2 fly-through line, 3 on-screen sticks
    var mode by remember { mutableStateOf(0) }
    var chosenFs by remember { mutableStateOf<FailSafe?>(null) }
    var showTrace by remember { mutableStateOf(false) }
    Column {
        // where things stand
        val (title, note) = statusLine(v)
        val bad = v.auth == Authority.LOCKED || v.auth == Authority.UNKNOWN || v.auth == Authority.LAND_FIRST
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (bad) p.danger else p.raised.copy(alpha = 0.55f)).padding(10.dp)
            .testTag("authority-status")) {
            Text(title, color = if (bad) p.onDanger else p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("sticks-state"))
            if (note != null) Text(note, color = if (bad) p.onDanger else p.secondary, fontSize = 12.sp)
            if (v.message != null && v.message != note) Text(v.message, color = if (bad) p.onDanger else p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Gap(8.dp)

        // the main action for this state
        when {
            v.stopShown -> {
                BigStop(onStop, Modifier.fillMaxWidth())
                if (v.auth == Authority.UNKNOWN || v.auth == Authority.CANCELING || v.auth == Authority.LAND_FIRST) {
                    Gap(6.dp)
                    Text(ESCAPE, color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                if (v.auth == Authority.LAND_FIRST) {
                    Gap(6.dp)
                    Text("Virtual sticks aren't confirmed off yet. Automation stays off until the drone has landed: fly it back by hand, land, and keep the motors off.",
                        color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("motion-inhibit"))
                }
            }
            v.auth == Authority.LAND_FIRST -> {
                Column(Modifier.testTag("motion-inhibit")) {
                    Text("Automation stays off until the drone has landed. Fly it back by hand, land, and keep the motors off.",
                        color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Gap(4.dp)
                    Text("The lockout clears only when the drone reports it is on the ground with motors off and virtual sticks read back off.",
                        color = p.secondary, fontSize = 12.sp, modifier = Modifier.testTag("ground-reset"))
                }
            }
            v.auth == Authority.LOCKED -> LocalHold("Hold to clear the lockout · 1 s", listOf("clear", v.reason)) { onClearLock() }
            v.auth == Authority.DISARMED || v.auth == Authority.CAPTURED -> {
                if (v.auth == Authority.CAPTURED) Text("Spot saved. Arm again to review the next leg.", color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("capture-checkpoint"))
                if (v.armBlock != null) Text(v.armBlock, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                LocalHold("Hold to arm · 1 s", listOf("arm", v.armBlock == null), enabled = v.armBlock == null) { onArm() }
            }
            v.auth == Authority.ARMED -> {
                // said before every Hold to start, not only in the countdown after it
                Text(NO_BRAKE, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("no-brake"))
                Gap(6.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Axis check", mode == 0, false, Modifier.weight(1f)) { mode = 0 }
                    Chip("One leg", mode == 1, false, Modifier.weight(1f), enabled = v.leg != null) { mode = 1 }
                    if (linesOn) Chip("Line", mode == 2, false, Modifier.weight(1f).testTag("mode-line"), enabled = v.line != null) { mode = 2 }
                    if (handOn) Chip("Screen sticks", mode == 3, false, Modifier.weight(1f).testTag("mode-hand")) { mode = 3 }
                }
                Gap(6.dp)
                if (mode == 3 && handOn) {
                    Text("Fly with two sticks on the screen: left turns and climbs, right flies. Grab each stick at its centre. " +
                        "A full stick flies your top speed (${Units.mph(AutoSpeed.topMs(model, topSpeedMs))}), softer near the centre. Your remote's sticks, pause button and STOP always win. " +
                        "It ends by itself after ${com.dronesurvey.core.ScreenSticks.IDLE_MS / 1000} s with both sticks centred. Untested in real flight.",
                        color = p.secondary, fontSize = 12.sp, modifier = Modifier.testTag("hand-about"))
                    Gap(6.dp)
                    if (v.handBlock != null) Text(v.handBlock, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    LocalHold("Hold to start on-screen sticks · 1 s", listOf("hand", v.handBlock == null), enabled = v.handBlock == null) { onStartHand() }
                } else if (mode == 2 && v.line != null) {
                    LineReviewCard(v)
                    Gap(6.dp)
                    if (v.lineBlock != null) Text(v.lineBlock, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    LocalHold("Hold to start line, spots ${v.line.spec.label} · 1 s", listOf("line", v.line.spec.label, v.lineBlock == null), enabled = v.lineBlock == null) { onStartLine() }
                } else if (mode == 0 || v.leg == null) {
                    Text("Axis checks are short timed moves to confirm each direction.", color = p.secondary, fontSize = 12.sp)
                    Gap(4.dp)
                    TestMoves.all.chunked(4).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { m -> Chip(m.label, m.id == chosenMove.id, false, Modifier.weight(1f)) { chosenMove = m } }
                        }
                        Gap(6.dp)
                    }
                    if (v.axisBlock != null) Text(v.axisBlock, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    LocalHold("Hold to start: ${chosenMove.label} · 1 s", listOf("start", chosenMove.id, v.axisBlock == null), enabled = v.axisBlock == null) { onStartAxis(chosenMove) }
                } else {
                    LegReviewCard(v)
                    Gap(6.dp)
                    if (v.legBlock != null) Text(v.legBlock, color = p.caution, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    LocalHold("Hold to start leg to spot ${v.leg.number} · 1 s", listOf("leg", v.leg.number, v.legBlock == null), enabled = v.legBlock == null) { onStartLeg() }
                }
                Gap(6.dp)
                SmallButton("Disarm", Modifier.fillMaxWidth(), onDisarm)
            }
        }
        Gap(10.dp)

        // the sticks: what's coming, what was last handed to the drone, what the pilot is doing
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            StickPair("NEXT MOVE", v.preview?.asSticks() ?: StickPositions.CENTRE, PreviewYellow)
            StickPair("LAST SENT", (v.lastSubmitted?.takeIf { v.active } ?: StickCommand.ZERO).asSticks(), p.accent)
            StickPair("YOUR STICKS", v.pilot.sticks, p.text, note = if (v.pilot.sticks == null) "not reported" else null)
        }
        LastSent(v)
        Gap(8.dp)
        if (!v.active) {
            ControlChecks(v)
            Gap(10.dp)
            FailSafeBlock(v, chosenFs, { chosenFs = it }) { f -> onSetFailSafe(f); chosenFs = null }
        }

        if (demo && demoControls != null) {
            Gap(10.dp)
            Text("Demo tests", color = p.demo, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Gap(4.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Weak link", demoControls.weak, false, Modifier.weight(1f).testTag("demo-weak")) { demoControls.onWeak(!demoControls.weak) }
                Chip("Lose link", demoControls.lost, false, Modifier.weight(1f).testTag("demo-lost")) { demoControls.onLost(!demoControls.lost) }
                Chip("Nudge sticks", false, false, Modifier.weight(1f)) { demoControls.onNudge() }
            }
        }

        Gap(10.dp)
        SmallButton(if (showTrace) "Hide run log" else "Run log (${v.trace.size})", Modifier.fillMaxWidth()) { showTrace = !showTrace }
        if (showTrace) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(p.base.copy(alpha = 0.6f)).padding(6.dp).testTag("trace-view")) {
                v.trace.takeLast(14).forEach { Text(it, color = p.secondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace) }
            }
        }

        if (!v.active && v.enabled) {
            Gap(10.dp)
            TopSpeedRow(topSpeedMs, model, onTopSpeed, obstacleSlow, onObstacleSlow, pace)
            Gap(10.dp)
            // default off: nothing here has run in DJI's simulator (docs/AUTO_STICKS.md, "Fly-through lines")
            SmallButton(if (linesOn) "Fly-through lines: on · tap for off" else "Fly-through lines: off · tap for on", Modifier.fillMaxWidth().testTag("lines-switch")) { onLinesOn(!linesOn) }
            Gap(6.dp)
            // default off: not run in DJI's simulator yet (docs/AUTO_STICKS.md, "On-screen sticks")
            SmallButton(if (handOn) "On-screen sticks: on · tap for off" else "On-screen sticks: off · tap for on", Modifier.fillMaxWidth().testTag("hand-switch")) { onHandOn(!handOn) }
            Gap(6.dp)
            // default off: untested in real flight (README, "Return along my path"); once on, Return home's confirm offers it
            SmallButton(if (retraceOn) "Return along my path: on · tap for off" else "Return along my path: off · tap for on",
                Modifier.fillMaxWidth().testTag("retrace-switch")) { onRetraceOn(!retraceOn) }
            Gap(6.dp)
            SmallButton("Turn automated sticks off", Modifier.fillMaxWidth(), onTurnOff)
        }
    }
}

/** A fly-through line, checked before it can be authorised: spots, length, speed, and every problem. */
@Composable
private fun LineReviewCard(v: AutoSticksView) {
    val p = LocalPalette.current
    val line = v.line ?: return
    val s = line.spec
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(10.dp).testTag("review-line")) {
        Text("AUTO / LINE · spots ${s.label} · ${s.spots.size} photos", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(String.format(Locale.US, "%s at %.0f mph, a photo about every %s", Units.ft(s.lengthM), s.speedMs * 2.23694,
            Units.ft((s.alongM.last() - s.alongM.first()) / (s.spots.size - 1))), color = p.secondary, fontSize = 12.sp)
        Text("Turns to face the line, speeds up, flies it steadily and asks for a photo at each spot, then stops at the last one. Untested in real flight.",
            color = p.secondary, fontSize = 12.sp)
        if (line.problems.isEmpty()) Text("Line and its overshoot room stay inside the flight boundary.", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        else line.problems.forEach { Text("✗ $it", color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
    }
}

/** Frame 07: the one leg, checked before it can be authorised. */
@Composable
private fun LegReviewCard(v: AutoSticksView) {
    val p = LocalPalette.current
    val leg = v.leg ?: return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(10.dp).testTag("review-leg")) {
        Text("AUTO / ONE LEG · spot ${leg.number} of ${leg.total}", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("${leg.pass.label} · ${Units.ft(leg.distanceM)} away · ${if (leg.climbM >= 0) "climb" else "descend"} ${Units.ft(kotlin.math.abs(leg.climbM))}",
            color = p.secondary, fontSize = 12.sp)
        Text(if (leg.spec.route != null) "Flies through the waypoints without stopping at up to ${Units.mph(leg.spec.speedCapMs)}, corners rounded, brakes before spot ${leg.number}, then releases virtual sticks. One run per authorisation."
            else "Turns to face the spot, flies at up to ${Units.mph(leg.spec.speedCapMs)}, brakes before it, then releases virtual sticks. One leg per authorisation.",
            color = p.secondary, fontSize = 12.sp)
        leg.note?.let { Text(it, color = p.text, fontSize = 12.sp, modifier = Modifier.testTag("leg-arrival")) }
        if (leg.problems.isEmpty()) Text("Path stays inside the flight boundary with braking room.", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        else leg.problems.forEach { Text("✗ $it", color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun LastSent(v: AutoSticksView, oneLine: Boolean = false) {
    val p = LocalPalette.current
    val text = if (v.lastSubmitted == null) "Last sent: nothing yet"
    else "Last sent: ${describe(v.lastSubmitted)} · ${ago(v.submittedAgoMs)} · answered ${ago(v.answeredAgoMs)}"
    com.dronesurvey.app.ui.CutText(text, color = p.secondary, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().testTag("last-submitted"), textAlign = TextAlign.Center,
        maxLines = if (oneLine) 1 else Int.MAX_VALUE, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

/** The drone's own choice when the signal is lost completely: what was asked, and what the drone reads back. */
@Composable
private fun FailSafeBlock(v: AutoSticksView, chosen: FailSafe?, onChoose: (FailSafe) -> Unit, onSet: (FailSafe) -> Unit) {
    val p = LocalPalette.current
    Text("If the signal is lost completely, the drone will:", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Gap(4.dp)
    val pick = chosen ?: v.failSafe
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(FailSafe.HOVER, FailSafe.LAND, FailSafe.RETURN_HOME).forEach { f -> Chip(f.label, f == pick, f == v.failSafe, Modifier.weight(1f)) { onChoose(f) } }
    }
    Gap(4.dp)
    v.failSafeAsked?.let { Text("Asked for ${it.label}; the drone still reads back ${v.failSafe.label}.", color = Pending, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
    Text(if (v.failSafe == FailSafe.UNKNOWN && chosen == null) FailSafe.UNKNOWN.explain else pick.explain, color = p.secondary, fontSize = 12.sp)
    if (pick == FailSafe.RETURN_HOME) {
        val h = v.returnHeightM
        Text(if (h != null) "Return height: ${Units.ft(h.toDouble())} above takeoff. Trees upslope of takeoff can be taller than that."
            else "Return height not read from the drone yet, so how high it climbs before coming home isn't known. Check it in DJI Fly.",
            color = p.caution, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
    if (chosen != null && chosen != v.failSafe) {
        Gap(6.dp)
        LocalHold("Hold to set the drone to: ${chosen.label} · 1 s", listOf("fs", chosen)) { onSet(chosen); null }
    }
    Gap(4.dp)
    Text("This is DJI's own setting on the drone; DJI Fly shows it too. The app can't run a timer after the signal is gone.",
        color = p.secondary, fontSize = 11.sp)
}

/**
 * Always on top while automation may be in charge: the countdown, NEXT MOVE and LAST SENT, what it's doing, and STOP.
 * After a lockout, a short notice that opens the panel.
 */
@Composable
fun SticksOverlay(v: AutoSticksView, modifier: Modifier, onStop: () -> Unit, onOpen: () -> Unit) {
    val p = LocalPalette.current
    if (!v.stopShown && !v.locked) return
    val bad = v.locked
    Column(modifier.widthIn(max = 480.dp).clip(RoundedCornerShape(12.dp)).background(p.surface.copy(alpha = 0.96f))
        .border(2.dp, if (bad) p.danger else PreviewYellow, RoundedCornerShape(12.dp))
        .padding(10.dp).testTag("sticks-overlay"), horizontalAlignment = Alignment.CenterHorizontally) {
        val (title, note) = statusLine(v)
        if (!v.stopShown) {
            Row(Modifier.clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(DsIcons.Warn, null, Modifier.size(20.dp), tint = p.danger)
                Column(Modifier.weight(1f, fill = false)) {
                    Text("Automated sticks: $title", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (note != null) Text(note, color = p.secondary, fontSize = 12.sp)
                }
                Icon(DsIcons.Right, null, Modifier.size(18.dp), tint = p.secondary)
            }
        } else if (v.motion == Motion.Hand) {
            // on-screen sticks: the words beside STOP in one short row, so the sticks below keep the numbers strip clear. Text grows
            // to the app's tested large font (1.3x) and no further: at Android's 200% this panel would cover the sticks entirely
            com.dronesurvey.app.ui.ChromeFont {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.CenterHorizontally) {
                    // the same red title and escape line as every other run: control unconfirmed is the one state that must stand out.
                    // The title already counts the warning down ("Warning: 5 s"), so it turns yellow then instead of a second line
                    Text(title, color = when (v.auth) { Authority.UNKNOWN -> p.danger; Authority.WARN -> PreviewYellow; else -> p.text },
                        fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        modifier = if (v.auth == Authority.WARN) Modifier.testTag("sticks-countdown") else Modifier)
                    if (note != null) Text(note, color = p.secondary, fontSize = 12.sp, textAlign = TextAlign.Center)
                    if (v.auth == Authority.UNKNOWN || v.auth == Authority.LAND_FIRST) Text(ESCAPE, color = p.danger, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    LastSent(v, oneLine = true)
                }
                BigStop(onStop, Modifier.widthIn(min = 122.dp))
            }
            }
        } else {
            if (v.auth == Authority.WARN) Text("Moving in ${v.countdownSec ?: 0} s", color = PreviewYellow, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("sticks-countdown"))
            Text(title, color = if (v.auth == Authority.UNKNOWN) p.danger else p.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            if (note != null) Text(note, color = p.secondary, fontSize = 12.sp, textAlign = TextAlign.Center)
            if (v.auth == Authority.UNKNOWN || v.auth == Authority.LAND_FIRST) Text(ESCAPE, color = p.danger, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Gap(6.dp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StickPair("NEXT MOVE", v.preview?.asSticks() ?: StickPositions.CENTRE, PreviewYellow)
                StickPair("LAST SENT", (v.lastSubmitted ?: StickCommand.ZERO).asSticks(), p.accent)
                BigStop(onStop, Modifier.widthIn(min = 122.dp))
            }
            LastSent(v)
        }
    }
}
