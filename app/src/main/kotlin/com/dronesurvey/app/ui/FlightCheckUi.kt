package com.dronesurvey.app.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.BuildConfig
import com.dronesurvey.app.MainActivity
import com.dronesurvey.app.companion.VideoTap
import com.dronesurvey.app.data.FlightCheckStore
import com.dronesurvey.app.data.LocalData
import com.dronesurvey.app.data.VideoFrames
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.core.CheckKind
import com.dronesurvey.core.CheckReplay
import com.dronesurvey.core.CheckSession
import com.dronesurvey.core.CheckSessions
import com.dronesurvey.core.DataFrom
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FlownRun
import com.dronesurvey.core.GroundItem
import com.dronesurvey.core.GroundFinding
import com.dronesurvey.core.GroundReading
import com.dronesurvey.core.GroundState
import com.dronesurvey.core.GroundWatch
import com.dronesurvey.core.Practice
import com.dronesurvey.core.ReplayChapter
import com.dronesurvey.core.StopCause
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * Menu › Aircraft › Flight check (docs/FLIGHT_CHECK.md): the ground check, the replay of made-up data, the note of a stretch flown by
 * hand, and the saved results with what a shared copy would hold. This file reads the drone's reports and calls nothing on a drone:
 * a photo is taken only with the camera's own shutter button. No result changes a limit, a warning or a button elsewhere.
 */

enum class CheckPage { HOME, GROUND, REPLAY, FLOWN, SAVED, RESULT, COPY }

/** [start]: the page it opens on, which the close button and Back also leave it from. */
@Composable
fun FlightCheckPanel(modifier: Modifier, app: AppState, onClose: () -> Unit, start: CheckPage = CheckPage.HOME) {
    var page by remember { mutableStateOf(start) }
    var openId by remember { mutableStateOf<Long?>(null) }
    var backTo by remember { mutableStateOf(CheckPage.SAVED) }
    val sessions by app.flightChecks.sessions.collectAsState()
    val back: () -> Unit = {
        if (page == start) onClose()
        else { page = when (page) { CheckPage.RESULT -> backTo; CheckPage.COPY -> CheckPage.RESULT; else -> CheckPage.HOME } }
    }
    BackHandler(onBack = back)
    fun open(id: Long, from: CheckPage) { openId = id; backTo = from; page = CheckPage.RESULT }
    val s = sessions.firstOrNull { it.id == openId }
    // a deleted check has nothing left to show (the store is asked itself: a check just saved may not have reached [sessions] yet)
    LaunchedEffect(page, s == null) {
        if ((page == CheckPage.RESULT || page == CheckPage.COPY) && app.flightChecks.sessions.value.none { it.id == openId }) page = backTo
    }

    when (page) {
        CheckPage.HOME -> HomePage(modifier, sessions.size, back) { page = it }
        CheckPage.GROUND -> GroundPage(modifier, app, back) { app.flightChecks.save(it); open(it.id, CheckPage.HOME) }
        CheckPage.REPLAY -> {
            val real by DjiDrone.telemetry.collectAsState()
            val second by app.companionClient.view.collectAsState()
            val began = remember { System.currentTimeMillis() }
            CheckReplayPanel(modifier, allowed = Practice.available(real.connected, second.active), onClose = back) { run ->
                app.flightChecks.save(CheckSession(began, CheckKind.REPLAY, DataFrom.MADE_UP, null, BuildConfig.VERSION_NAME, run.elapsedMs, run.cause,
                    photo = run.photo, samples = run.samples.toList()))
                // left by Back or the close button: it is kept, and that page stays
                if (page == CheckPage.REPLAY) open(began, CheckPage.HOME)
            }
        }
        CheckPage.FLOWN -> FlownPage(modifier, app, sessions.firstOrNull { it.kind == CheckKind.FLOWN }, back) { open(it, CheckPage.FLOWN) }
        CheckPage.SAVED -> SavedPage(modifier, app, sessions, back) { open(it, CheckPage.SAVED) }
        CheckPage.RESULT -> if (s != null) ResultPage(modifier, app, s, back) { page = CheckPage.COPY }
        CheckPage.COPY -> if (s != null) CopyPage(modifier, app, s, back)
    }
}

@Composable
private fun CLine(text: String, color: Color = LocalPalette.current.text, size: Int = 13, bold: Boolean = false, modifier: Modifier = Modifier) =
    Text(text, color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else null, modifier = modifier)

private fun whenText(ms: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

/** The border round anything that isn't a real drone's data. */
@Composable
private fun Modifier.demoBorder(on: Boolean): Modifier = if (on) border(3.dp, LocalPalette.current.demo, RoundedCornerShape(12.dp)) else this

private fun demoTag(from: DataFrom) = when (from) { DataFrom.REAL -> null; DataFrom.SIMULATOR -> "SIMULATOR"; else -> "DEMO" }

@Composable
private fun HomePage(modifier: Modifier, saved: Int, onClose: () -> Unit, onOpen: (CheckPage) -> Unit) {
    val p = LocalPalette.current
    CenterPanel("Flight check", onClose, modifier.testTag("fc-panel")) {
        PanelRow(DsIcons.Checklist, "Ground check", "Motors off. Watches the remote, link, position, video, gimbal and a photo.", Modifier.testTag("fc-ground")) { onOpen(CheckPage.GROUND) }
        Gap(6.dp)
        PanelRow(DsIcons.Drone, "Flown by hand", "You fly; the app notes 30 s of what the drone reports.", Modifier.testTag("fc-flown")) { onOpen(CheckPage.FLOWN) }
        Gap(6.dp)
        PanelRow(DsIcons.Play, "Replay", "30 s of made-up data, to see what a recording shows.", Modifier.testTag("fc-replay")) { onOpen(CheckPage.REPLAY) }
        Gap(6.dp)
        PanelRow(DsIcons.File, "Saved checks", if (saved == 0) "None yet" else "$saved on this phone", Modifier.testTag("fc-saved")) { onOpen(CheckPage.SAVED) }
        Gap(6.dp)
        CLine("It only watches: nothing is sent to the drone, and no result changes a limit.", p.secondary, 12)
    }
}

// ------------------------------------------------------------------------------------------------ on the ground

private const val FEED_MS = 100L
private const val SHOW_EVERY = 5

private fun reading(app: AppState): GroundReading {
    val src = app.source.value
    val t = app.telemetry.value
    val link = src.sticks
    return GroundReading(t, stateAtMs = link?.stateAtMs, sticksSupported = link != null, sticks = link?.pilot?.value?.sticks, sticksAtMs = link?.pilotAtMs,
        needsPermission = src.remoteNeedsPermission.value, remoteBusy = src.remoteBusy.value, videoSupported = t.model != DroneModel.DEMO,
        videoShown = VideoTap.hasView(), gimbalOverloaded = app.sensors.value.gimbalOverloaded == true, photo = app.photoProof.value)
}

@Composable
private fun GroundPage(modifier: Modifier, app: AppState, onClose: () -> Unit, onKeep: (CheckSession) -> Unit) {
    val p = LocalPalette.current
    val t by app.telemetry.collectAsState()
    val blocked = GroundWatch.blocked(t)
    val from = DataFrom.of(t)
    var round by remember { mutableIntStateOf(0) }
    var skipped by remember { mutableStateOf(emptySet<GroundItem>()) }
    // motors on, or Watch again: a new watch from nothing
    val watch = remember(round, blocked == null) { GroundWatch(SystemClock.elapsedRealtime()) }
    var shown by remember(watch) { mutableIntStateOf(0) }
    DisposableEffect(watch) {
        val l: (Long) -> Unit = { watch.video.note(it) }
        VideoFrames.listener = l
        onDispose { if (VideoFrames.listener === l) VideoFrames.listener = null }
    }
    LaunchedEffect(watch) {
        var n = 0
        while (GroundWatch.blocked(app.telemetry.value) == null) {
            watch.feed(reading(app), SystemClock.elapsedRealtime())
            if (n++ % SHOW_EVERY == 0) shown++
            delay(FEED_MS)
        }
    }
    val found = shown.let { watch.findings(skipped) }
    val perRow = if (LocalDensity.current.fontScale > 1.15f) 2 else 3
    CenterPanel("Ground check", onClose, modifier.demoBorder(from != DataFrom.REAL).testTag("fc-ground-panel"), tag = demoTag(from), tagColor = p.demo) {
        if (blocked != null) {
            CLine(blocked, p.caution, 15, bold = true, modifier = Modifier.testTag("fc-blocked"))
            CLine("It watches only while the drone sits with its motors off.", p.secondary)
        } else {
            for (row in GroundItem.entries.chunked(perRow)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (i in row) GroundTile(i, found.getValue(i), Modifier.weight(1f).fillMaxHeight()) { skipped = if (i in skipped) skipped - i else skipped + i }
                }
                Gap(6.dp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    CLine(GroundWatch.summary(found), if (found.values.any { it.state == GroundState.FAILED }) p.caution else p.text, 12, bold = true, modifier = Modifier.testTag("fc-summary"))
                    CLine("Not a go-ahead to fly. Tap a check to skip it.", p.secondary, 11)
                }
                DsButton("Watch again", null, Modifier.testTag("fc-again"), style = BtnStyle.QUIET, width = 104.dp) { round++ }
                DsButton("Save", null, Modifier.testTag("fc-save"), style = BtnStyle.ACCENT, width = 72.dp, enabled = watch.worthKeeping) {
                    onKeep(CheckSession(System.currentTimeMillis(), CheckKind.GROUND, from, t.modelName ?: t.model.label, BuildConfig.VERSION_NAME, watch.watchedMs,
                        ground = watch.findings(skipped)))
                }
            }
        }
    }
}

@Composable
private fun stateColor(s: GroundState): Color = LocalPalette.current.let { p ->
    when (s) { GroundState.SEEN -> p.goingHome; GroundState.FAILED, GroundState.NO_PERMISSION -> p.caution; else -> p.secondary }
}

@Composable
private fun GroundTile(i: GroundItem, f: GroundFinding, modifier: Modifier, onSkip: () -> Unit) {
    val p = LocalPalette.current
    Column(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f))
        .clickable(onClickLabel = if (f.state == GroundState.SKIPPED) "check it again" else "skip it", onClick = onSkip)
        .padding(horizontal = 8.dp, vertical = 4.dp).testTag("fc-item-${i.name.lowercase()}"), verticalArrangement = Arrangement.Center) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CLine(i.label, bold = true, modifier = Modifier.weight(1f))
            // the word says it, not only its colour
            CLine(f.state.word, stateColor(f.state), 12, bold = true, modifier = Modifier.testTag("fc-state-${i.name.lowercase()}"))
        }
        CLine(f.detail, p.secondary, 11)
    }
}

// ------------------------------------------------------------------------------------------------ the replay

/**
 * The replay's own screen. It takes no app state, drone, place or remote, so nothing in it can reach one. [onEnd] gets the run
 * once, however it ended: at 30 s, by the button, by a real drone linking ([allowed] turns false), or by leaving the page.
 */
@Composable
fun CheckReplayPanel(modifier: Modifier, allowed: Boolean, onClose: () -> Unit, onEnd: (CheckReplay) -> Unit) {
    val p = LocalPalette.current
    // closed when opened beside a real drone: it never began, so there is nothing to keep
    val began = remember { allowed }
    if (!began) {
        CenterPanel("Replay", onClose, modifier.testTag("fc-replay-panel")) {
            CLine("The replay is closed while a real drone is linked. It never runs beside a real flight.", p.caution, bold = true, modifier = Modifier.testTag("fc-replay-closed"))
        }
        return
    }
    val run = remember { CheckReplay(0L) }
    val told = remember { booleanArrayOf(false) }
    val end by rememberUpdatedState(onEnd)
    fun finish() { if (!told[0]) { told[0] = true; end(run) } }
    // redrawn at each new reading, not at each frame
    var at by remember { mutableLongStateOf(0L) }
    LaunchedEffect(run) {
        while (!run.over) withFrameMillis { run.tick(it); at = run.elapsedMs / CheckReplay.STEP_MS }
        finish()
    }
    LaunchedEffect(allowed) { if (!allowed) run.stop(StopCause.DRONE_LINKED) }
    DisposableEffect(run) { onDispose { run.stop(StopCause.CLOSED); finish() } }
    val now = at * CheckReplay.STEP_MS
    CenterPanel("Replay", onClose, modifier.demoBorder(true).testTag("fc-replay-panel"), tag = "DEMO · ${now / 1000} of ${CheckReplay.TOTAL_MS / 1000} s", tagColor = p.demo,
        footer = { DsButton("End the replay", DsIcons.Close, Modifier.fillMaxWidth().testTag("fc-replay-end"), style = BtnStyle.QUIET, width = null) { run.stop(StopCause.PILOT) } }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                ReplayPath(run, now)
                CLine("Made-up data. Nothing is sent.", p.demo, 12, bold = true)
            }
            Column(Modifier.weight(1f)) {
                val here = ReplayChapter.at(now)
                for (c in ReplayChapter.entries) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(when { c == here -> DsIcons.Play; c < here -> DsIcons.Check; else -> DsIcons.Time }, null, Modifier.size(14.dp), tint = if (c > here) p.secondary else p.accent)
                    CLine(c.label, if (c == here) p.text else p.secondary, bold = c == here, modifier = Modifier.weight(1f).then(if (c == here) Modifier.testTag("fc-chapter") else Modifier))
                    CLine("${c.fromMs / 1000} s", p.secondary, 12)
                }
            }
        }
    }
}

/** The made-up path so far, north up. A drawing of readings, with no map and no scale of a real place. */
@Composable
private fun ReplayPath(run: CheckReplay, now: Long) {
    val p = LocalPalette.current
    Canvas(Modifier.fillMaxWidth().height(84.dp).semantics { contentDescription = "The made-up path after ${now / 1000} seconds" }) {
        val k = size.height / (CheckReplay.OUT_M.toFloat() * 1.3f)
        val o = Offset(size.width * 0.25f, size.height * 0.9f)
        val pts = run.samples.filter { it.atMs <= now && it.sampleMs == it.atMs }.map { Offset(o.x + (it.eastM ?: 0.0).toFloat() * k, o.y - (it.northM ?: 0.0).toFloat() * k) }
        for ((a, b) in pts.zipWithNext()) drawLine(p.demo, a, b, 2.5.dp.toPx(), StrokeCap.Round)
        drawCircle(p.border, 4.dp.toPx(), o)
        pts.lastOrNull()?.let { drawCircle(p.text, 5.dp.toPx(), it) }
    }
}

// ------------------------------------------------------------------------------------------------ flown by hand

@Composable
private fun FlownPage(modifier: Modifier, app: AppState, last: CheckSession?, onClose: () -> Unit, onOpen: (Long) -> Unit) {
    val p = LocalPalette.current
    val t by app.telemetry.collectAsState()
    val running by app.flownNote.elapsedMs.collectAsState()
    val sticks by app.sticks.view.collectAsState()
    val quick by app.quickStart.view.collectAsState()
    val blocked = remember(t, sticks, quick) { app.flownNote.blocked(t) }
    val from = DataFrom.of(t)
    CenterPanel("Flown by hand", onClose, modifier.demoBorder(t.connected && from != DataFrom.REAL).testTag("fc-flown-panel"), tag = if (t.connected) demoTag(from) else null, tagColor = p.demo,
        footer = {
            val ms = running
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (ms != null) {
                    CLine("Noting: ${ms / 1000} of ${FlownRun.TOTAL_MS / 1000} s", p.accent, 14, bold = true, modifier = Modifier.weight(1f).testTag("fc-flown-running"))
                    DsButton("End the note", null, Modifier.testTag("fc-flown-end"), style = BtnStyle.QUIET, width = 140.dp) { app.flownNote.stop() }
                } else DsButton("Note the next 30 s", DsIcons.Time, Modifier.fillMaxWidth().testTag("fc-flown-start"), style = BtnStyle.ACCENT, width = null, enabled = blocked == null) { app.flownNote.start() }
            }
        }) {
        if (running == null && blocked != null) { CLine(blocked, p.caution, bold = true, modifier = Modifier.testTag("fc-flown-blocked")); Gap(4.dp) }
        CLine("You fly and hover by hand as you normally do. The app notes the place and height the drone already reports.")
        Gap(4.dp)
        CLine("Keep your eyes on the drone. There is nothing to read or press: it ends by itself and waits under Saved checks.", bold = true)
        Gap(4.dp)
        CLine("It sends nothing. It ends early if the link is lost, the drone lands, or the drone starts moving by itself.", p.secondary, 12)
        if (last != null) {
            Gap(6.dp)
            PanelRow(DsIcons.File, "Last one", last.ending, Modifier.testTag("fc-flown-last")) { onOpen(last.id) }
        }
    }
}

// ------------------------------------------------------------------------------------------------ results

@Composable
private fun SavedPage(modifier: Modifier, app: AppState, sessions: List<CheckSession>, onClose: () -> Unit, onOpen: (Long) -> Unit) {
    val p = LocalPalette.current
    val problem by app.flightChecks.problem.collectAsState()
    CenterPanel("Saved checks", onClose, modifier.testTag("fc-saved-panel")) {
        problem?.let { CLine(it, p.caution, bold = true); Gap(6.dp) }
        if (sessions.isEmpty()) CLine("No checks saved yet. Menu › Aircraft › Flight check makes one.", p.secondary)
        for (s in sessions) {
            PanelRow(null, "${s.kind.label}, ${whenText(s.id)}", s.from.label + " · " + if (s.kind == CheckKind.GROUND) GroundWatch.summary(s.ground) else s.ending, Modifier.testTag("fc-row")) { onOpen(s.id) }
            Gap(6.dp)
        }
    }
}

@Composable
private fun ResultPage(modifier: Modifier, app: AppState, s: CheckSession, onClose: () -> Unit, onCopy: () -> Unit) {
    val p = LocalPalette.current
    var sure by remember(s.id) { mutableStateOf(false) }
    var note by remember(s.id) { mutableStateOf(s.note) }
    CenterPanel(s.kind.label, onClose, modifier.demoBorder(s.from != DataFrom.REAL).testTag("fc-result"), tag = demoTag(s.from), tagColor = p.demo, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DsButton(if (sure) "Delete for good" else "Delete", null, Modifier.weight(1f).testTag("fc-delete"), style = BtnStyle.QUIET, width = null) {
                if (sure) app.flightChecks.delete(s.id) else sure = true
            }
            DsButton("What a copy holds", null, Modifier.weight(1f).testTag("fc-copy"), style = BtnStyle.ACCENT, width = null, onClick = onCopy)
        }
    }) {
        CLine(s.from.label, if (s.from == DataFrom.REAL) p.text else p.demo, 14, bold = true, modifier = Modifier.testTag("fc-from"))
        CLine(s.ending + if (s.complete) "." else ". What came before is kept.", if (s.complete) p.secondary else p.caution, 12, modifier = Modifier.testTag("fc-ending"))
        Gap(4.dp)
        if (s.kind == CheckKind.GROUND) {
            CLine(GroundWatch.summary(s.ground), bold = true)
            for (i in GroundItem.entries) s.ground[i]?.let { f -> ResultRow(i.label, f.state.word, stateColor(f.state), f.detail, "fc-line-${i.name.lowercase()}") }
        } else for (l in CheckSessions.lines(s)) ResultRow(l.label, l.value, if (l.known) p.text else p.caution, l.why, "fc-line-${l.label.lowercase().replace(' ', '-')}")
        Gap(4.dp)
        OutlinedTextField(note, { v -> note = v.take(CheckSessions.NOTE_MAX); app.flightChecks.note(s.id, note) }, Modifier.fillMaxWidth().testTag("fc-note"), maxLines = 2, label = { Text("Your note, kept on this phone") })
        CLine("Separate from your Pass, Fail and Skip answers in Flight tests. Changes no limit.", p.secondary, 11)
    }
}

@Composable
private fun ResultRow(label: String, value: String, color: Color, why: String?, tag: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag(tag)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CLine(label, LocalPalette.current.secondary, modifier = Modifier.weight(1f))
            CLine(value, color, bold = true)
        }
        if (why != null) CLine(why, LocalPalette.current.secondary, 11)
    }
}

/** Exactly what a shared copy would hold, its size, and what stays out. The list and the file are made from the same fields. */
@Composable
private fun CopyPage(modifier: Modifier, app: AppState, s: CheckSession, onClose: () -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val local by LocalData.on.collectAsState()
    var withNote by remember(s.id) { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val fields = remember(s, withNote) { CheckSessions.exportFields(s, withNote) }
    val size = remember(s, withNote) { CheckSessions.exportJson(s, withNote).toByteArray().size }
    val off = if (local) LocalData.blocked(FlightCheckStore.SHARING) else null
    CenterPanel("What a copy holds", onClose, modifier.demoBorder(s.from != DataFrom.REAL).testTag("fc-copy-panel"), tag = CheckSessions.size(size), tagColor = p.accent, pageKey = off, footer = {
        Column {
            (off ?: problem)?.let { CLine(it, p.caution, 12, bold = true, modifier = Modifier.testTag("fc-copy-problem")); Gap(4.dp) }
            DsButton("Share this copy", DsIcons.File, Modifier.fillMaxWidth().testTag("fc-share"), style = BtnStyle.ACCENT, width = null, enabled = off == null) {
                scope.launch {
                    runCatching { app.flightChecks.shareIntent(s, withNote) }
                        .onSuccess { MainActivity.ownScreenOpen = true; runCatching { ctx.startActivity(it) }.onFailure { e -> MainActivity.ownScreenOpen = false; problem = "Couldn't open sharing: ${e.message}" } }
                        .onFailure { problem = "Couldn't write the copy: ${it.message}" }
                }
            }
        }
    }) {
        Caption("In the file")
        for (f in fields) CLine("${f.label}: ${f.shown}", size = 12, modifier = Modifier.testTag("fc-field-${f.key}"))
        if (s.note.isNotBlank()) { Gap(4.dp); PanelRow(null, "Add your note", "Left out unless you switch this on", Modifier.testTag("fc-with-note"), checked = withNote) { withNote = !withNote } }
        Gap(6.dp)
        Caption("Left out")
        for (l in CheckSessions.LEFT_OUT) CLine(l, p.secondary, 12)
        Gap(6.dp)
        CLine("The app uploads nothing. Android asks where the file goes, and only when you tap Share.", p.secondary, 12)
    }
}
