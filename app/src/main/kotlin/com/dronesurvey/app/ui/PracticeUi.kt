package com.dronesurvey.app.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.core.EdgePhase
import com.dronesurvey.core.FlightSafety
import com.dronesurvey.core.GaugeLevel
import com.dronesurvey.core.HoldGate
import com.dronesurvey.core.Practice
import com.dronesurvey.core.PracticeRun
import com.dronesurvey.core.PracticeScene
import com.dronesurvey.core.PracticeSite
import com.dronesurvey.core.ReturnPhase
import com.dronesurvey.core.Severity
import com.dronesurvey.core.Units
import java.text.DateFormat
import java.util.Date

/*
 * Practice without a drone (Astra pack 13, round 3, frames 09-12; docs/PRACTICE.md). A full-screen practice with a violet
 * frame and DEMO badge: three exercises and a review, all from core's PracticeRun. This file takes no drone source and calls
 * nothing that reaches an aircraft: nothing here can send a command. GuideUi opens it only while no real aircraft is linked
 * and closes it if one links. What the pilot did is kept on this phone only (one line in its own private preferences; the app
 * has backup off).
 */

private const val PREFS = "practice"
private const val KEY_LAST = "last"

/** "Last practice: Jan 1, 3 of 3 done", or null before the first finished practice. */
fun practiceLastLine(ctx: Context): String? =
    Practice.decodeLast(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST, null))?.let { (at, done) ->
        "Last practice: " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at)) + ", $done of 3 done"
    }

/** The run as of frame [n]: equal only within one frame, so a composable taking it redraws every frame. */
private data class PracticeFrame(val run: PracticeRun, val n: Long)

/** The whole practice screen. [onClose] leaves it (the app's screen behind it is unchanged). */
@Composable
fun PracticeScreen(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val run = remember { PracticeRun(0L) }
    // practice time comes from the frame clock (monotonic); PracticeRun caps each step so time pauses while the app is away
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(run) { while (true) androidx.compose.runtime.withFrameMillis { run.tick(it); frame++ } }
    // a new value each frame, so every part below redraws from the run (the run itself is the same object throughout)
    val f = PracticeFrame(run, frame)
    val scene = run.scene
    LaunchedEffect(scene) {
        if (scene == PracticeScene.REVIEW) ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST, Practice.encodeLast(System.currentTimeMillis(), run.result.done)).apply()
    }
    Box(modifier.fillMaxSize().background(p.base).border(3.dp, p.demo).padding(3.dp).testTag("practice")) {
        when (scene) {
            PracticeScene.REVIEW -> PracticeReview(f, onRepeat = { run.restart() }, onDone = onClose)
            PracticeScene.STOPPED -> PracticeStopped(f, onClose)
            else -> PracticeFlight(f, onClose)
        }
    }
}

/** The three exercises: the flight-screen layout with the scene in the middle and STOP in its usual corner. */
@Composable
private fun PracticeFlight(f: PracticeFrame, onClose: () -> Unit) {
    val run = f.run
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize()) {
        PracticeTopBar(sceneTitle(run.scene), onClose)
        Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(0.9f).fillMaxHeight().clip(RoundedCornerShape(DsTokens.Radius.panel)).background(p.surface)
                .border(1.dp, p.border, RoundedCornerShape(DsTokens.Radius.panel)).testTag("practice-picture")) {
                when (run.scene) {
                    PracticeScene.MAP_EDGE -> EdgePicture(f)
                    PracticeScene.RETURN -> ReturnPicture(f)
                    else -> MovePicture(f)
                }
                DemoBadge(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp))
            }
            Column(Modifier.weight(1.3f).fillMaxHeight().clip(RoundedCornerShape(DsTokens.Radius.panel)).background(p.surface)
                .border(1.dp, p.border, RoundedCornerShape(DsTokens.Radius.panel))) {
                val s = rememberScrollState()
                Column(Modifier.weight(1f, fill = false).verticalScroll(s).padding(horizontal = 14.dp, vertical = 10.dp)) {
                    when (run.scene) {
                        PracticeScene.MAP_EDGE -> EdgeCard(f)
                        PracticeScene.RETURN -> ReturnCard(f)
                        else -> MoveCard(f)
                    }
                }
                Box(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) { SceneAction(f) }
            }
        }
        PracticeStrip(f)
    }
}

private fun sceneTitle(s: PracticeScene) = when (s) {
    PracticeScene.MAP_EDGE -> "1 of 3 · Edge of the saved heights"
    PracticeScene.RETURN -> "2 of 3 · Time to head back"
    PracticeScene.INTERRUPT -> "3 of 3 · Stop an automated move"
    PracticeScene.REVIEW -> "Practice review"
    PracticeScene.STOPPED -> "Practice stopped"
}

@Composable
private fun PracticeTopBar(title: String, onClose: (() -> Unit)?, back: Boolean = false) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (back && onClose != null) Box(Modifier.size(44.dp).clickable(onClick = onClose).semantics { contentDescription = "Back" }, contentAlignment = Alignment.Center) {
            Icon(FlightIcons.Back, null, Modifier.size(22.dp), tint = p.accent)
        }
        Box(Modifier.clip(RoundedCornerShape(DsTokens.Radius.chip)).background(p.demo).padding(horizontal = 10.dp, vertical = 4.dp)) {
            Text("DEMO", color = p.onBright, style = DsType.badge)
        }
        Text(title, color = p.text, style = DsType.action, maxLines = 1, modifier = Modifier.weight(1f).semantics { heading() }.testTag("practice-title"))
        Text("No drone · nothing is sent", color = p.accent, style = DsType.badge, maxLines = 1)
        if (!back && onClose != null) Box(Modifier.size(44.dp).clickable(onClick = onClose).semantics { contentDescription = "Close practice" }.testTag("practice-close"),
            contentAlignment = Alignment.Center) {
            Icon(DsIcons.Close, null, Modifier.size(20.dp), tint = p.text)
        }
    }
}

@Composable
private fun DemoBadge(modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(modifier.clip(RoundedCornerShape(DsTokens.Radius.chip)).background(p.demo).padding(horizontal = 12.dp, vertical = 3.dp)) {
        Text("DEMO / SIMULATED", color = p.onBright, style = DsType.badge)
    }
}

/** A banner line over the card: info (accent), caution (yellow) or danger (red), as the flying screen colours them. */
@Composable
private fun Banner(text: String, severity: Severity, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val (bg, fg) = when (severity) {
        Severity.DANGER -> p.danger to p.onDanger
        Severity.CAUTION -> p.caution to p.onBright
        Severity.INFO -> p.accent to p.onBright
    }
    Row(modifier.fillMaxWidth().heightIn(min = DsTokens.Size.banner).clip(RoundedCornerShape(DsTokens.Radius.button)).background(bg)
        .padding(horizontal = 10.dp, vertical = 6.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (severity == Severity.INFO) DsIcons.Info else DsIcons.Warn, null, Modifier.size(18.dp), tint = fg)
        Text(text, color = fg, style = DsType.warning)
    }
}

@Composable
private fun CardTitle(text: String) {
    Text(text, color = LocalPalette.current.text, style = DsType.title, modifier = Modifier.semantics { heading() })
}

@Composable
private fun CardBody(text: String, color: Color = LocalPalette.current.secondary, tag: String? = null) {
    Text(text, color = color, style = DsType.body, modifier = if (tag != null) Modifier.testTag(tag) else Modifier)
}

@Composable
private fun NoteLine(f: PracticeFrame) {
    val run = f.run
    val note = run.note ?: return
    Gap(6.dp)
    Text(note, color = LocalPalette.current.demo, style = DsType.label, modifier = Modifier.testTag("practice-note").semantics { liveRegion = LiveRegionMode.Polite })
}

// ---- exercise 1: the edge of the saved heights ----

@Composable
private fun ColumnScope.EdgeCard(f: PracticeFrame) {
    val run = f.run
    val p = LocalPalette.current
    val e = run.edge()
    when (e.phase) {
        EdgePhase.FLYING -> {
            Banner("Practice: flying east over the site", Severity.INFO)
            Gap(8.dp)
            CardTitle("Watch the height card")
            Gap(4.dp)
            CardBody("The practice drone flies toward the end of the saved ground heights. Keep an eye on the height card's title at the bottom left.")
        }
        EdgePhase.AT_EDGE -> {
            Banner("The saved ground heights end here", Severity.CAUTION)
            Gap(8.dp)
            CardTitle("The height card changed")
            Gap(4.dp)
            CardBody("The practice drone has stopped over a cell with no saved heights. Look at the map, then check what the card says.")
        }
        EdgePhase.LIMITS -> {
            Banner("2 cells have no saved heights", Severity.CAUTION)
            Gap(8.dp)
            Text("The card now reads ${e.heightTitle}. What does its number measure?", color = p.text, style = DsType.action)
            Gap(8.dp)
            for ((i, c) in Practice.EDGE_CHOICES.withIndex()) {
                val picked = run.edgePick == i
                Row(Modifier.fillMaxWidth().heightIn(min = DsTokens.Size.hit).clip(RoundedCornerShape(DsTokens.Radius.button))
                    .background(if (picked) p.selected else p.raised).border(1.dp, if (picked) p.accent else p.border, RoundedCornerShape(DsTokens.Radius.button))
                    .clickable { run.answerEdge(i) }.semantics { role = Role.Button }.padding(horizontal = 12.dp, vertical = 8.dp).testTag("practice-answer-$i"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(c, color = p.text, style = DsType.label)
                }
                Gap(6.dp)
            }
        }
    }
    NoteLine(f)
}

/** The made-up site from above: the grid, the two cells with no heights hatched (outlined once the limits are shown), the drone. */
@Composable
private fun EdgePicture(f: PracticeFrame) {
    val run = f.run
    val p = LocalPalette.current
    val e = run.edge()
    val limits = e.phase == EdgePhase.LIMITS
    Canvas(Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 34.dp).semantics {
        contentDescription = "Practice site map: ${PracticeSite.MISSING.size} cells on the east side have no saved ground heights"
    }) {
        val cell = minOf(size.width / PracticeSite.COLS, size.height / PracticeSite.ROWS)
        val ox = (size.width - cell * PracticeSite.COLS) / 2; val oy = (size.height - cell * PracticeSite.ROWS) / 2
        for (c in 0 until PracticeSite.COLS) for (r in 0 until PracticeSite.ROWS) {
            val tl = Offset(ox + c * cell, oy + r * cell)
            val missing = PracticeSite.groundM(c, r) == null
            if (missing) hatch(tl, Size(cell, cell), p.caution.copy(alpha = if (limits) 0.9f else 0.55f))
            else drawRect(p.coverage.copy(alpha = 0.18f), tl, Size(cell, cell))
            drawRect(if (missing && limits) p.caution else p.area.copy(alpha = 0.7f), tl, Size(cell, cell), style = Stroke(if (missing && limits) 3.dp.toPx() else 1.dp.toPx()))
        }
        // the practice path along its row and the drone on it
        val y = oy + (PracticeSite.ROW + 0.5f) * cell
        val x = ox + (e.eastM / PracticeSite.CELL_M).toFloat() * cell
        drawLine(p.text.copy(alpha = 0.5f), Offset(ox, y), Offset(x, y), 2.dp.toPx(), StrokeCap.Round)
        drawCircle(p.base, 9.dp.toPx(), Offset(x, y))
        drawCircle(if (e.phase == EdgePhase.FLYING) p.text else p.caution, 7.dp.toPx(), Offset(x, y))
    }
}

private fun DrawScope.hatch(tl: Offset, s: Size, color: Color) {
    clipRect(tl.x, tl.y, tl.x + s.width, tl.y + s.height) {
        val step = 8.dp.toPx()
        var k = -s.height
        while (k < s.width) {
            drawLine(color, Offset(tl.x + k, tl.y + s.height), Offset(tl.x + k + s.height, tl.y), 2.dp.toPx())
            k += step
        }
    }
}

// ---- exercise 2: time to head back ----

@Composable
private fun ColumnScope.ReturnCard(f: PracticeFrame) {
    val run = f.run
    val v = run.returnView()
    val w = v.warning
    if (w != null) Banner(w.text, w.severity, Modifier.testTag("practice-warning"))
    else Banner("Practice: battery ${v.batteryPct}%. Time runs fast here.", Severity.INFO)
    Gap(8.dp)
    if (v.phase == ReturnPhase.FLYING) {
        CardTitle("Practice returning home")
        Gap(4.dp)
        CardBody("Hold Return home when it's time to head back. Letting go early cancels the request, as on the flying screen.")
        if (v.batteryPct <= FlightSafety.CRITICAL_BATTERY) {
            Gap(4.dp)
            CardBody("On a real drone, DJI's own low-battery return may be counting down by now. The app shows it; it doesn't start it.", LocalPalette.current.criticalText)
        }
    } else CardTitle("Return requested")
    NoteLine(f)
}

/**
 * The scene's main action under its card, outside the scrolling text: a hold must not share its finger with a scroll (as on
 * the flying screen, where the hold bar sits in the panel's footer).
 */
@Composable
private fun SceneAction(f: PracticeFrame) {
    val run = f.run
    when (run.scene) {
        PracticeScene.MAP_EDGE -> if (run.edgePhase == EdgePhase.AT_EDGE)
            DsButton("Show coverage limits", FlightIcons.Coverage, Modifier.fillMaxWidth().testTag("practice-limits"), style = BtnStyle.ACCENT, width = null) { run.showLimits() }
        PracticeScene.RETURN -> if (run.returnPhase == ReturnPhase.FLYING) {
            val gate = remember { HoldGate() }
            HoldBar("Hold to return home · ${gate.holdMs / 1000} s", gate, run.scene to run.returnPhase, Modifier.fillMaxWidth().testTag("practice-hold")) {
                run.returnHeld(gate.holdMs)
                // the simulated answer: nothing was sent
                gate.result(null)
            }
        } else DsButton("Next exercise", DsIcons.Right, Modifier.fillMaxWidth().testTag("practice-next"), style = BtnStyle.ACCENT, width = null) { run.toInterrupt() }
        else -> {}
    }
}

/** The practice battery bar with the app's own marks: head back (30%), land now (20%) and the home-battery gauge's red line. */
@Composable
private fun ReturnPicture(f: PracticeFrame) {
    val run = f.run
    val p = LocalPalette.current
    val v = run.returnView()
    val gauge = v.gauge
    val color = when (v.warning?.severity) { Severity.DANGER -> p.danger; Severity.CAUTION -> p.caution; else -> p.goingHome }
    Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 34.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("PRACTICE BATTERY", color = p.secondary, style = DsType.caption)
        Text("${v.batteryPct}%", color = color, style = DsType.display, modifier = Modifier.testTag("practice-battery"))
        Box(Modifier.fillMaxWidth().height(34.dp)) {
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Battery ${v.batteryPct} percent" }) {
                val h = size.height; val wpx = size.width
                drawRect(p.holdTrack, Offset.Zero, size)
                drawRect(color, Offset.Zero, Size(wpx * v.batteryPct / 100f, h))
                fun mark(pct: Int, c: Color) { val x = wpx * pct / 100f; drawLine(c, Offset(x, -2f), Offset(x, h + 2f), 3.dp.toPx()) }
                mark(FlightSafety.LOW_BATTERY, p.caution)
                mark(FlightSafety.CRITICAL_BATTERY, p.danger)
                gauge?.let { mark(it.neededPct + it.sparePct, p.text) }
            }
        }
        Text("Yellow mark ${FlightSafety.LOW_BATTERY}%: head back · Red mark ${FlightSafety.CRITICAL_BATTERY}%: land or return now", color = p.secondary, style = DsType.caption)
        if (gauge != null) {
            val verdict = when (gauge.level) { GaugeLevel.DANGER -> "SHORT"; GaugeLevel.CAUTION -> "TIGHT"; GaugeLevel.OK -> "OK" }
            Text("Home battery gauge (estimate): needs ${gauge.neededPct}% + ${gauge.sparePct}% spare · $verdict", color = p.text, style = DsType.label)
        }
    }
}

// ---- exercise 3: stop an automated move ----

@Composable
private fun ColumnScope.MoveCard(f: PracticeFrame) {
    Banner("Practice: automated move running", Severity.INFO)
    Gap(8.dp)
    CardTitle("Interrupt automation")
    Gap(4.dp)
    CardBody("Stop it now with the one-tap control. On a real flight your remote's sticks and pause button stop automation too.")
    NoteLine(f)
}

@Composable
private fun MovePicture(f: PracticeFrame) {
    val run = f.run
    val p = LocalPalette.current
    val along = run.moveProgress()
    Canvas(Modifier.fillMaxSize().padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 34.dp).semantics {
        contentDescription = "Automated move, ${(along * 100).toInt()} percent along"
    }) {
        val y = size.height / 2
        drawLine(p.holdTrack, Offset(0f, y), Offset(size.width, y), 6.dp.toPx(), StrokeCap.Round)
        drawLine(p.accent, Offset(0f, y), Offset(size.width * along, y), 6.dp.toPx(), StrokeCap.Round)
        drawCircle(p.accent, 10.dp.toPx(), Offset(size.width * along, y))
    }
}

// ---- the strip along the bottom, with STOP ----

@Composable
private fun PracticeStrip(f: PracticeFrame) {
    val run = f.run
    val p = LocalPalette.current
    val e = if (run.scene == PracticeScene.MAP_EDGE) run.edge() else null
    val r = if (run.scene == PracticeScene.RETURN) run.returnView() else null
    Row(Modifier.fillMaxWidth().height(60.dp).background(p.surface).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        // the height card's own title in the first exercise; the others model no ground, so only the height over take-off
        val heightTitle = e?.heightTitle ?: "ABOVE TAKE-OFF"
        StripValue(heightTitle, Units.ft(Practice.HEIGHT_M), Modifier.testTag("practice-height"), if (e?.aboveGround?.terrainKnown == false) p.caution else p.secondary)
        StripValue("DISTANCE", e?.let { Units.ft(it.eastM) } ?: r?.let { Units.ft(Practice.RETURN_DISTANCE_M) } ?: "—")
        StripValue("BATTERY", r?.let { "${it.batteryPct}%" } ?: "—")
        Spacer(Modifier.weight(1f))
        // STOP: one tap, always in the same corner, never held (pack 13's 146 x 48 emergency slot)
        Row(Modifier.width(146.dp).height(48.dp).clip(RoundedCornerShape(DsTokens.Radius.button)).background(p.stop)
            .clickable { run.stop() }.semantics { contentDescription = "Stop (practice)"; role = Role.Button }.testTag("practice-stop"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(DsIcons.Stop, null, Modifier.size(18.dp), tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text("STOP", color = Color.White, style = DsType.emergency)
        }
    }
}

@Composable
private fun StripValue(title: String, value: String, modifier: Modifier = Modifier, titleColor: Color = LocalPalette.current.secondary) {
    Column(modifier) {
        Text(title, color = titleColor, style = DsType.caption, maxLines = 1)
        Text(value, color = LocalPalette.current.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

// ---- review and stopped ----

@Composable
private fun PracticeReview(f: PracticeFrame, onRepeat: () -> Unit, onDone: () -> Unit) {
    val run = f.run
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize()) {
        PracticeTopBar("Practice review", onDone, back = true)
        Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1.2f).fillMaxHeight()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val icons = listOf(FlightIcons.Coverage, DsIcons.Home, FlightIcons.Emergency, DsIcons.Check)
                    for ((i, row) in Practice.review(run.result).withIndex()) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(DsTokens.Radius.button)).background(p.surface)
                            .padding(horizontal = 12.dp, vertical = 6.dp).semantics(mergeDescendants = true) {}.testTag("practice-row-$i"), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(icons[i], null, Modifier.size(22.dp), tint = p.accent)
                            Text(row.label, color = p.text, style = DsType.label, modifier = Modifier.weight(1f))
                            Text(row.value, color = if (row.good) p.goingHome else p.caution, style = DsType.label, textAlign = TextAlign.End,
                                modifier = Modifier.weight(0.9f))
                        }
                    }
                }
                Gap(6.dp)
                DsButton("Repeat practice", DsIcons.Switch, Modifier.fillMaxWidth().testTag("practice-repeat"), style = BtnStyle.QUIET, width = null, onClick = onRepeat)
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.weight(1f).clip(RoundedCornerShape(DsTokens.Radius.panel)).background(p.surface).verticalScroll(rememberScrollState())
                    .padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(DsIcons.Info, null, Modifier.size(20.dp), tint = p.demo)
                        Text("What to remember", color = p.text, style = DsType.action, modifier = Modifier.semantics { heading() })
                    }
                    for (line in Practice.REMEMBER) Text(line, color = p.text, style = DsType.body)
                    Text("Kept on this phone only. Nothing is sent anywhere.", color = p.secondary, style = DsType.caption)
                }
                Gap(6.dp)
                DsButton("Done", DsIcons.Check, Modifier.fillMaxWidth().testTag("practice-done"), style = BtnStyle.ACCENT, width = null, onClick = onDone)
            }
        }
    }
}

@Composable
private fun PracticeStopped(f: PracticeFrame, onClose: () -> Unit) {
    val run = f.run
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize()) {
        PracticeTopBar("Practice stopped", onClose)
        Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Banner("Simulated halt", Severity.DANGER)
            Text("STOP ends the practice at once, wherever you are. Nothing was sent to any drone.", color = p.text, style = DsType.body,
                modifier = Modifier.testTag("practice-stopped"))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DsButton("Start again", DsIcons.Switch, Modifier.weight(1f).testTag("practice-restart"), style = BtnStyle.ACCENT, width = null) { run.restart() }
                DsButton("Close", DsIcons.Close, Modifier.weight(1f), style = BtnStyle.QUIET, width = null, onClick = onClose)
            }
        }
    }
}
