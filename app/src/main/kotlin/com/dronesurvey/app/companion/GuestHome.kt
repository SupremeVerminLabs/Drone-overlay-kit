package com.dronesurvey.app.companion

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.fork.ScanMapData
import com.dronesurvey.app.ui.Cockpit
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.app.ui.MapPanel
import com.dronesurvey.app.ui.RailCell
import com.dronesurvey.app.ui.StopSlot
import com.dronesurvey.app.ui.StopSlotState
import com.dronesurvey.core.CameraHolder
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CoPilot
import com.dronesurvey.core.GimbalLimits
import com.dronesurvey.core.GuestAssist
import com.dronesurvey.core.MoveDir
import com.dronesurvey.core.MoveRequest
import com.dronesurvey.core.MoveStep
import com.dronesurvey.core.PictureMode
import com.dronesurvey.core.Units
import kotlinx.coroutines.delay

/*
 * The second phone once it has joined (docs/COMPANION.md, "What the second phone shows"): the video with its age, the map, who
 * flies and STOP on the left, and one of three plain pages on the right: Watch, Camera, Assist. It opens on Watch, also after the
 * link dropped and came back. Everything here is the messages the link already had: a tap asks, the main phone decides, and
 * a move flies only on the pilot's hold there. Words and reasons are core/GuestAssist.kt's.
 */

internal enum class GuestTab(val label: String, val tag: String) {
    WATCH("Watch", "companion-tab-watch"), CAMERA("Camera", "companion-tab-camera"), ASSIST("Assist", "companion-tab-assist")
}

/** Elapsed realtime, looked at four times a second, for ages and countdowns on screen. */
@Composable
internal fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(250); now = SystemClock.elapsedRealtime() } }
    return maxOf(now, SystemClock.elapsedRealtime())
}

/** What the person picked on Assist but hasn't asked for: only this screen knows it. */
internal class AssistPick {
    var dir by mutableStateOf<MoveDir?>(null)
    /** Up, down and turns instead of the four across. */
    var more by mutableStateOf(false)
    /** The ended request the person has read and put away. */
    var closed by mutableStateOf<String?>(null)
    private var across by mutableStateOf(CoPilot.ACROSS_STEPS_M[1])
    private var upDown by mutableStateOf(CoPilot.UPDOWN_STEPS_M[0])
    private var turn by mutableStateOf(CoPilot.TURN_STEPS_DEG[0])

    fun steps(d: MoveDir): List<Double> = when { d.turn -> CoPilot.TURN_STEPS_DEG; d.vertical -> CoPilot.UPDOWN_STEPS_M; else -> CoPilot.ACROSS_STEPS_M }
    fun amount(d: MoveDir): Double = when { d.turn -> turn; d.vertical -> upDown; else -> across }
    fun set(d: MoveDir, v: Double) { when { d.turn -> turn = v; d.vertical -> upDown = v; else -> across = v } }
    fun label(d: MoveDir): String = MoveRequest("", d, amount(d), "").label
}

/**
 * [note]: a passing line from the main phone. [onPin] and [onPath] open those pages. [live] draws the live stream's surface.
 */
@Composable
internal fun GuestHome(app: AppState, v: ClientView, note: String?, onPin: () -> Unit, onPath: () -> Unit, live: @Composable (Modifier) -> Unit) {
    val client = app.companionClient
    val p = LocalPalette.current
    val now = rememberNow()
    var tab by remember { mutableStateOf(GuestTab.WATCH) }
    val pick = remember { AssistPick() }
    val numbersAge = if (v.numbersAtMs > 0) (now - v.numbersAtMs).coerceAtLeast(0) else null
    val fresh = numbersAge != null && numbersAge <= GuestAssist.NUMBERS_STALE_MS
    val pictureAge = if (v.picture != null && v.frameAtMs > 0) (now - v.frameAtMs).coerceAtLeast(0) else null
    val step = v.move?.stepNow(now, v.auto != null, v.autoOffAtMs)
    // while this phone has or asks for the sticks they take the bottom corners: the pages and the map wait
    val sticksUp = v.sticks.up
    val stop = when {
        v.auto != null || step == MoveStep.APPROVED || step == MoveStep.MOVING -> StopSlotState("STOP", "Ends the move", true, "companion-stop-auto")
        // not known whether something runs: STOP stays on, it can only end an automated move
        !fresh -> StopSlotState("STOP", "State unknown", true, "companion-stop-auto")
        else -> null
    }
    Column(Modifier.fillMaxSize().background(p.base)) {
        // old numbers show as dashes, never as today's
        FlightStrip(if (fresh) v.telemetry else v.telemetry.copy(connected = false), v.delayMs, v.fps) { client.leave() }
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            val panelW = (maxWidth * 0.42f).coerceIn(300.dp, 380.dp)
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    GuestVideo(v, live)
                    if (sticksUp) SticksOverVideo(v, pictureAge, stop, client)
                    else VideoOverlays(app, v, pictureAge, numbersAge, stop, onPin)
                    if (!sticksUp && tab == GuestTab.ASSIST) pick.dir?.takeIf { step?.open != true }?.let { d ->
                        Column(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).width(118.dp).clip(RoundedCornerShape(8.dp)).background(p.base.copy(alpha = 0.92f))
                            .border(1.5.dp, SuggestPurple, RoundedCornerShape(8.dp)).padding(7.dp).testTag("companion-move-preview"), horizontalAlignment = Alignment.CenterHorizontally) {
                            MoveArrow(d, Modifier.size(68.dp))
                            Text(GuestAssist.frame(d), color = p.text, fontSize = 11.sp, lineHeight = 13.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    note?.let { GuestChip(it, DsIcons.Info, Modifier.align(Alignment.TopCenter).padding(top = 52.dp, start = 8.dp, end = 8.dp).testTag("companion-note"), p.text, p.caution) }
                }
                if (!sticksUp) Column(Modifier.width(panelW).fillMaxHeight().background(p.surface).padding(8.dp).testTag("companion-guest-panel"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (g in GuestTab.entries) SpButton(g.label, null, Modifier.weight(1f).testTag(g.tag).semantics { role = Role.Tab; selected = tab == g },
                            kind = if (tab == g) SpKind.PRIMARY else SpKind.NORMAL) { tab = g }
                    }
                    when (tab) {
                        GuestTab.WATCH -> WatchTab(v, client, onPin, onPath)
                        GuestTab.CAMERA -> CameraTab(v, client, fresh)
                        GuestTab.ASSIST -> AssistTab(v, client, pick, step, now, GuestAssist.guestBlock(v.movesAllowed, v.auto, v.telemetry, numbersAge, pictureAge))
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------- the picture

@Composable
private fun GuestVideo(v: ClientView, live: @Composable (Modifier) -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val frame = v.frame
        val cropped = Modifier.fillMaxSize().graphicsLayer { scaleX = v.crop.toFloat(); scaleY = v.crop.toFloat() }
        val isLive = v.picture == PictureMode.LIVE
        if (isLive) live(cropped.testTag("companion-live-surface"))
        when {
            v.picture == null -> Text(v.pictureWhy ?: "The main phone has no picture to send right now.", color = p.secondary, fontSize = 14.sp, modifier = Modifier.padding(16.dp))
            // the last light picture stays up until the live stream draws its first picture, so the screen never goes blank
            frame != null && (!isLive || !v.liveShowing) -> Image(frame.asImageBitmap(), "Video from the main phone", cropped, contentScale = ContentScale.Fit)
            isLive && v.liveShowing -> {}
            else -> Text("Waiting for video", color = p.secondary, fontSize = 14.sp)
        }
    }
}

/** A line over the picture that wraps instead of being cut. */
@Composable
private fun GuestChip(text: String, icon: ImageVector, modifier: Modifier, tint: Color, border: Color) {
    val shape = RoundedCornerShape(8.dp)
    Row(modifier.clip(shape).background(LocalPalette.current.base.copy(alpha = 0.92f)).border(1.dp, border, shape).padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(17.dp), tint = tint)
        Text(text, color = tint, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 7.dp))
    }
}

/** How old the picture is, always on the screen; amber once it isn't live. */
@Composable
private fun PictureAge(v: ClientView, ageMs: Long?, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val (age, old) = frameAgeText(ageMs?.let { it / 1000.0 })
    val stale = old || v.picture == null
    GuestChip(v.picture?.let { "${it.label} · $age" } ?: "No picture", DsIcons.Video, modifier.testTag("companion-frame-age"), if (stale) p.caution else p.text, if (stale) p.caution else p.border)
}

@Composable
private fun VideoOverlays(app: AppState, v: ClientView, pictureAge: Long?, numbersAge: Long?, stop: StopSlotState?, onPin: () -> Unit) {
    val p = LocalPalette.current
    val client = app.companionClient
    val settings by app.settings.settings.collectAsState()
    Box(Modifier.fillMaxSize().padding(8.dp)) {
        PictureAge(v, pictureAge, Modifier.align(Alignment.TopStart))
        videoStatus(v, pictureAge?.let { it / 1000.0 })?.let { (text, warn) ->
            GuestChip(text, if (warn) DsIcons.Warn else DsIcons.Info, Modifier.align(Alignment.Center).widthIn(max = 260.dp).testTag("companion-video-status"),
                if (warn) p.caution else p.text, if (warn) p.caution else p.border)
        }
        // this phone's own pins, its own suggested path and the drone: never anyone else's drone, plane or operator
        val scan = ScanMapData(area = emptyList(), closed = false, drone = v.telemetry.position, route = v.path?.request?.points.orEmpty(),
            labels = v.pins.map { it.first to "P" } + (v.path?.request?.points?.mapIndexed { i, ll -> ll to "${i + 1}" } ?: emptyList()))
        val shape = RoundedCornerShape(8.dp)
        Box(Modifier.align(Alignment.BottomStart).padding(bottom = Cockpit.HIT + 6.dp).size(150.dp, 92.dp).clip(shape).border(1.5.dp, p.border, shape)) {
            MapPanel(Modifier.fillMaxSize(), settings.map, v.telemetry, null, emptyList(), emptyList(), onUserMovedMap = {}, interactive = false, scan = scan)
            Box(Modifier.fillMaxSize().clickable(onClick = onPin).testTag("companion-map-small").semantics { contentDescription = "Map: open it to drop a pin" })
        }
        StopSlot(stop, Modifier.align(Alignment.BottomStart)) { client.stopAuto() }
        GuestChip(GuestAssist.whoFlies(v.auto, v.sticks.state == "live", numbersAge), DsIcons.Remote,
            Modifier.align(Alignment.BottomEnd).padding(start = Cockpit.STOP_W + 8.dp).testTag("companion-who-flies"), if (v.auto != null) p.caution else p.accent, p.border)
    }
}

/** The sticks pad's own layout: unchanged gates, the whole width, and Stop unless the run is this phone's own (Give back ends that). */
@Composable
private fun SticksOverVideo(v: ClientView, pictureAge: Long?, stop: StopSlotState?, client: CompanionClient) {
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            SpChip("${v.mode.label} · Pilot set", SpIcons.Phone, Modifier.testTag("companion-mode"))
            PictureAge(v, pictureAge)
        }
        SecondPhoneSticksPad(client, v.sticks)
        val ownRun = v.sticks.state in listOf("warn", "live", "ending")
        if (!ownRun && stop != null) StopSlot(stop, Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 52.dp)) { client.stopAuto() }
    }
}

// --------------------------------------------------------------------------------------------------------------- the pages

/** A page's body. At normal text sizes it fits; only very large text makes it scroll, so nothing is ever out of reach. */
@Composable
private fun ColumnScope.PageBody(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)

@Composable
private fun Reason(text: String, tag: String) {
    val p = LocalPalette.current
    GuestChip(text, DsIcons.Lock, Modifier.fillMaxWidth().testTag(tag), p.caution, p.caution)
}

@Composable
private fun ColumnScope.WatchTab(v: ClientView, client: CompanionClient, onPin: () -> Unit, onPath: () -> Unit) = PageBody {
    val p = LocalPalette.current
    Column {
        Text("You are watching", color = p.text, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
        Text("${v.mode.label} · the pilot set this", color = p.secondary, fontSize = 13.sp, lineHeight = 16.sp, modifier = Modifier.testTag("companion-mode"))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SpButton("Drop pin", DsIcons.Pin, Modifier.weight(1f).testTag("companion-pin"), onClick = onPin)
        SpButton("Suggest path", DsIcons.Route, Modifier.weight(1.25f).testTag("companion-suggest"), onClick = onPath)
    }
    if (v.sticks.allowed) SpButton("Ask for the sticks", DsIcons.Hand, Modifier.fillMaxWidth().testTag("companion-sticks-ask")) { client.askSticks() }
    val lost = v.lostMove
    val sp = v.path
    when {
        // the link dropped with a move open: say so here, where the phone comes back to
        lost != null -> SpCard(MoveStep.UNCONFIRMED.title, MoveStep.UNCONFIRMED.says(lost.request.label, "The link dropped."), DsIcons.Warn, p.caution,
            Modifier.fillMaxWidth().testTag("companion-move-lost"))
        sp != null -> {
            val (text, c) = when (sp.state) {
                "sending", "received" -> "Path sent. Waiting for the pilot." to SuggestPurple
                "approved" -> "The pilot opened your path in mission review." to p.accent
                else -> ("The pilot declined your path" + (sp.why?.let { ": $it" } ?: ".")) to p.caution
            }
            GuestChip(text, DsIcons.Route, Modifier.fillMaxWidth().testTag("companion-path-state"), c, c)
        }
    }
}

@Composable
private fun ColumnScope.CameraTab(v: ClientView, client: CompanionClient, fresh: Boolean) = PageBody {
    val p = LocalPalette.current
    val t = v.telemetry
    val hasCam = v.mode.camera && v.holder == CameraHolder.SECOND
    // in a camera mode the controls always work: until the pilot gives the camera they reach the pilot as suggestions
    val canSend = v.mode.camera && fresh && t.connected
    val why = if (v.mode.camera && !canSend) "The main phone has no live drone." else GuestAssist.cameraWhy(v.mode, v.holder)
    when {
        hasCam -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("You have the camera", color = p.accent, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).testTag("companion-has-camera"))
            SpButton("Give back", DsIcons.Hand, Modifier.weight(1f).testTag("companion-give-back"), kind = SpKind.TINTED) { client.giveBack() }
        }
        v.mode.camera -> SpButton("Ask pilot for camera", DsIcons.Camera, Modifier.fillMaxWidth().testTag("companion-take"), kind = SpKind.PRIMARY) { client.takeCamera() }
    }
    why?.let { Text(it, color = if (hasCam) p.secondary else p.caution, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("companion-camera-why")) }
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(p.raised).border(1.dp, p.border, shape)) {
        val pitch = t.gimbalPitchDeg ?: 0.0
        fun tilt(deg: Double) = client.tilt(deg, force = true)
        RailCell(DsIcons.Up, "Tilt up", "Tilt the camera up", 72.dp, Modifier.weight(1f), enabled = canSend) { tilt(GimbalLimits.clamp(pitch + 10, t.gimbalUpLimitDeg)) }
        RailCell(DsIcons.Level, "Level", "Level the camera, now " + (t.gimbalPitchDeg?.let { "${Math.round(it)} degrees" } ?: "unknown"), 72.dp, Modifier.weight(1f), enabled = canSend) { tilt(0.0) }
        RailCell(DsIcons.Down, "Tilt down", "Tilt the camera down", 72.dp, Modifier.weight(1f), enabled = canSend) { tilt(GimbalLimits.clamp(pitch - 10, t.gimbalUpLimitDeg)) }
        RailCell(DsIcons.Nadir, "Ground", "Point the camera straight down", 72.dp, Modifier.weight(1f), enabled = canSend) { tilt(-90.0) }
    }
    ZoomSteps(v.zoomSteps, v.zoom, canSend, Modifier.fillMaxWidth()) { client.zoom(it) }
    val photo = t.cameraMode == CameraMode.PHOTO
    val shutter = canSend && v.mode.shutter
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SpButton(if (photo) "Take photo" else if (t.recording) "Stop video" else "Start video", if (photo) DsIcons.Camera else DsIcons.Video,
            Modifier.weight(1.2f).testTag("companion-shutter"), enabled = shutter) { if (photo) client.shoot() else client.record(!t.recording) }
        SpButton(if (photo) "To video" else "To photo", DsIcons.Switch, Modifier.weight(1f).testTag("companion-cammode"), enabled = shutter && !t.recording) { client.cameraMode(!photo) }
    }
}

private val ACROSS = listOf(MoveDir.FORWARD, MoveDir.BACK, MoveDir.LEFT, MoveDir.RIGHT)
private val OTHER = listOf(MoveDir.UP, MoveDir.DOWN, MoveDir.TURN_LEFT, MoveDir.TURN_RIGHT)

/** One labelled request: pick a direction, see its arrow, ask. Then where that request stands, until it's put away. */
@Composable
private fun ColumnScope.AssistTab(v: ClientView, client: CompanionClient, pick: AssistPick, step: MoveStep?, now: Long, why: String?) {
    val mv = v.move?.takeIf { it.request.id != pick.closed }
    if (mv != null && step != null) { MoveStanding(mv, step, now, onCancel = { client.cancelMove() }, onAgain = { pick.closed = mv.request.id }); return }
    val d = pick.dir
    PageBody {
        if (why != null) Reason(why, "companion-assist-why")
        else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val of = d ?: if (pick.more) MoveDir.UP else MoveDir.FORWARD
            for (s in pick.steps(of)) SpButton(if (of.turn) "${s.toInt()}°" else Units.ft(s), null, Modifier.weight(1f).testTag("companion-step-${s.toInt()}").semantics { selected = s == pick.amount(of) },
                kind = if (s == pick.amount(of)) SpKind.TINTED else SpKind.NORMAL) { pick.set(of, s) }
            SpButton(if (pick.more) "Across" else "Up, turn", null, Modifier.weight(1.4f).testTag("companion-move-more")) { pick.more = !pick.more; pick.dir = null }
        }
        for (pair in (if (pick.more) OTHER else ACROSS).chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in pair) SpButton(m.label, null, Modifier.weight(1f).testTag("companion-move-${m.wire}").semantics { selected = m == d; contentDescription = "${m.label}: ${GuestAssist.frame(m)}" },
                kind = if (m == d) SpKind.TINTED else SpKind.NORMAL, enabled = why == null, height = 52.dp) { pick.dir = m }
        }
    }
    SpButton(if (d == null) "Pick a direction first" else "Ask pilot: ${pick.label(d)}", SpIcons.Send, Modifier.fillMaxWidth().testTag("companion-move-ask"),
        kind = SpKind.PRIMARY, enabled = d != null && why == null) {
        // one ask per pick: the next one starts with picking again, so nothing follows by itself
        if (d != null) { client.requestMove(d, pick.amount(d)); pick.dir = null }
    }
}

@Composable
private fun ColumnScope.MoveStanding(mv: SentMove, step: MoveStep, now: Long, onCancel: () -> Unit, onAgain: () -> Unit) {
    val p = LocalPalette.current
    val (icon, color) = when (step) {
        MoveStep.REQUESTED, MoveStep.SHOWN -> DsIcons.Time to SuggestPurple
        MoveStep.APPROVED, MoveStep.MOVING -> DsIcons.Drone to p.accent
        MoveStep.DONE -> DsIcons.Check to p.accent
        else -> DsIcons.Warn to p.caution
    }
    PageBody {
        SpCard(step.title, step.says(mv.request.label, mv.why), icon, color, Modifier.fillMaxWidth().testTag("companion-move-state"))
        if (step.open) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            MoveArrow(mv.request.dir, Modifier.size(64.dp))
            val left = ((mv.untilMs - now).coerceAtLeast(0) + 999) / 1000
            Text(if (step.waiting) "The pilot has $left s to answer. No answer means no move." else GuestAssist.frame(mv.request.dir) + ".",
                color = p.text, fontSize = 13.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
        }
    }
    if (step.waiting) SpButton("Cancel request", DsIcons.Close, Modifier.fillMaxWidth().testTag("companion-move-cancel"), onClick = onCancel)
    else if (!step.open) SpButton("Ask for another", null, Modifier.fillMaxWidth().testTag("companion-move-again"), onClick = onAgain)
}

// --------------------------------------------------------------------------------------------------------------- the arrow

/** Which way a move goes, in the drone's own frame: seen from above with its nose up, or from the side for up and down. */
@Composable
internal fun MoveArrow(dir: MoveDir, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Canvas(modifier.clip(shape).background(p.base).border(1.dp, p.border, shape).semantics { contentDescription = "Arrow: ${GuestAssist.frame(dir)}" }) {
        val s = size.minDimension
        val w = s * 0.055f
        fun head(tip: Offset, ux: Float, uy: Float) {
            val h = s * 0.14f
            for (side in listOf(-1f, 1f)) drawLine(SuggestPurple, tip, Offset(tip.x - ux * h - side * uy * h, tip.y - uy * h + side * ux * h), w, StrokeCap.Round)
        }
        fun fromAbove(at: Offset) {
            val r = s * 0.13f
            drawPath(Path().apply { moveTo(at.x, at.y - r * 1.4f); lineTo(at.x + r, at.y + r); lineTo(at.x, at.y + r * 0.45f); lineTo(at.x - r, at.y + r); close() }, p.text)
        }
        if (dir.turn) {
            fromAbove(center)
            val r = s * 0.34f
            val sign = if (dir == MoveDir.TURN_LEFT) -1f else 1f
            // over the nose, from one side to the other
            drawArc(SuggestPurple, startAngle = -90f - sign * 70f, sweepAngle = sign * 140f, useCenter = false, topLeft = Offset(center.x - r, center.y - r), size = Size(2 * r, 2 * r),
                style = Stroke(w, cap = StrokeCap.Round))
            val end = Math.toRadians((-90f + sign * 70f).toDouble())
            head(Offset(center.x + r * kotlin.math.cos(end).toFloat(), center.y + r * kotlin.math.sin(end).toFloat()),
                -sign * kotlin.math.sin(end).toFloat(), sign * kotlin.math.cos(end).toFloat())
            return@Canvas
        }
        val (ux, uy) = when (dir) { MoveDir.BACK, MoveDir.DOWN -> 0f to 1f; MoveDir.LEFT -> -1f to 0f; MoveDir.RIGHT -> 1f to 0f; else -> 0f to -1f }
        val at = Offset(center.x - ux * s * 0.24f, center.y - uy * s * 0.24f)
        if (dir.vertical) {
            drawLine(p.text, Offset(at.x - s * 0.16f, at.y), Offset(at.x + s * 0.16f, at.y), w * 1.6f, StrokeCap.Round)
            drawLine(p.secondary, Offset(s * 0.12f, s * 0.93f), Offset(s * 0.88f, s * 0.93f), w * 0.6f)
        } else fromAbove(at)
        val from = Offset(at.x + ux * s * 0.24f, at.y + uy * s * 0.24f)
        val tip = Offset(center.x + ux * s * 0.38f, center.y + uy * s * 0.38f)
        drawLine(SuggestPurple, from, tip, w, StrokeCap.Round)
        head(tip, ux, uy)
    }
}
