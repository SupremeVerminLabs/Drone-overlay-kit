package com.dronesurvey.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.fork.AutoSticksView
import com.dronesurvey.app.fork.PhotoEvidence
import com.dronesurvey.app.fork.QuickView
import com.dronesurvey.app.fork.ScanMapData
import com.dronesurvey.app.fork.SurveyMapLook
import com.dronesurvey.app.fork.photoEvidence
import com.dronesurvey.core.Authority
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.Geo
import com.dronesurvey.core.HandMapping
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.LegSupervisor
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionFormat
import com.dronesurvey.core.MissionProgress
import com.dronesurvey.core.MissionResume
import com.dronesurvey.core.MissionShape
import com.dronesurvey.core.Motion
import com.dronesurvey.core.RetracePath
import com.dronesurvey.core.RouteRun
import com.dronesurvey.core.ScanCapture
import com.dronesurvey.core.ScanPlan
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.ScanSpot
import com.dronesurvey.core.SurveyRecord
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Photos of the open mission or scan. [taken]: planned photo spots counted, which means the camera accepted the photo there.
 * [confirmed]: those whose photo also has a file name the drone reported. Null is unknown, never zero.
 */
class SurveyPhotos(val planned: Int?, val taken: Int?, val confirmed: Int?)

/** A photo spot is counted in the same moment its survey record is made; photos are at least 2 s apart. */
private const val SAME_PHOTO_MS = 1_000L

/** The spots that should have a photo; null when that isn't known (video, or nothing open). */
private fun photoSpots(mission: Mission?, session: ScanSession?): Set<Int>? {
    val capture = session?.plan?.settings?.capture
    return when {
        capture == ScanCapture.VIDEO -> null
        session != null && (mission == null || capture == ScanCapture.DISTANCE) -> session.plan.spots.indices.toSet()
        mission != null -> mission.route.indices.filter { mission.route[it].takesPhoto }.toSet()
        else -> null
    }
}

private fun photoTimes(spots: Set<Int>, session: ScanSession?, progress: MissionProgress?): Collection<Long> =
    (session?.done ?: progress?.done).orEmpty().filterKeys { it in spots }.values

/** The survey records behind [SurveyPhotos.confirmed]: a planned spot's counted photo, with a file name the drone reported. */
fun confirmedPhotos(mission: Mission?, session: ScanSession?, progress: MissionProgress?, records: List<SurveyRecord>): List<SurveyRecord> {
    val spots = photoSpots(mission, session) ?: return emptyList()
    val files = records.filter { it.kind == CaptureKind.PHOTO && it.droneFiles.isNotEmpty() }.sortedBy { it.epochMs }
    return photoTimes(spots, session, progress).mapNotNull { t ->
        val i = files.binarySearchBy(t) { it.epochMs }.let { if (it >= 0) it else -it - 1 }
        listOfNotNull(files.getOrNull(i - 1), files.getOrNull(i)).minByOrNull { abs(it.epochMs - t) }?.takeIf { abs(it.epochMs - t) <= SAME_PHOTO_MS }
    }
}

/** [records] null: survey saving is off, so there is nothing to check files against. */
fun surveyPhotos(mission: Mission?, session: ScanSession?, progress: MissionProgress?, records: List<SurveyRecord>?): SurveyPhotos {
    val spots = photoSpots(mission, session) ?: return SurveyPhotos(null, null, null)
    return SurveyPhotos(spots.size, photoTimes(spots, session, progress).size, records?.let { confirmedPhotos(mission, session, progress, it).size })
}

/** The areas the plan set out to photograph: a mission's grids, or a plain scan's own area. Lines and orbits have none. */
private fun plannedAreas(mission: Mission?, session: ScanSession?): List<List<LatLon>> =
    if (mission != null) mission.items.filter { it.type == "grid" }.mapNotNull { (MissionFormat.shapeOf(it) as? MissionShape.Area)?.ring }
    else listOfNotNull(session?.plan?.area)

/**
 * [base] with what the Survey map adds: the open mission's power lines, and the ground its confirmed photos cover (each photo's
 * own footprint, worked out from the drone's position, tilt and zoom as it was taken, on level ground). A photo with no
 * footprint, or one cut off towards the horizon, covers nothing here.
 */
@Composable
fun surveyMapData(app: AppState, base: ScanMapData?): ScanMapData? {
    val open by app.missions.open.collectAsState()
    val sessionId by app.missions.sessionId.collectAsState()
    val savedProgress by app.missions.progress.collectAsState()
    val session by app.scan.session.collectAsState()
    val records by app.survey.records.collectAsState()
    val s = session
    val mission = open?.mission?.takeIf { s == null || s.id == sessionId }
    val progress = savedProgress?.takeIf { mission != null }
    // whose evidence it is: another mission's is never shown while the new one is worked out
    val owner: Any? = mission ?: s?.id
    val evidence by produceState<Pair<Any?, PhotoEvidence>?>(null, owner, s?.done, progress, records) {
        value = withContext(Dispatchers.Default) {
            owner to photoEvidence(plannedAreas(mission, s), confirmedPhotos(mission, s, progress, records)
                .filter { r -> r.footprintClipped != true && r.footprint.size >= 3 && r.footprint.all { it.valid } }.map { it.footprint })
        }
    }
    val wires = remember(open) { open?.mission?.powerLines.orEmpty().map { it.points } }
    // points being tapped out in the builder have no photos yet
    val shown = evidence?.takeIf { it.first == owner && base?.labels?.isEmpty() == true }?.second
    return remember(base, shown, wires) { base?.copy(evidence = shown, wires = wires) }
}

/** The plan's passes when it is made of lines, else null (then progress is counted in spots). */
fun surveyPasses(plan: ScanPlan?): List<List<ScanSpot>>? = plan?.takeIf { HandMapping.gridLike(it) }?.let { HandMapping.lines(it) }

/** What the Survey view's panel says. [done], [planned] and [confirmed] are photos ([SurveyPhotos]); null is unknown. */
class SurveyReadout(
    val title: String, val kind: String, val progress: String, val done: Int?, val planned: Int?, val confirmed: Int?,
    /** Distance, and time while closing on it, to the next corner of the route; null when it can't be known. */
    val nextTurn: String?,
    val running: Boolean, val note: String?,
)

private fun legMoving(v: AutoSticksView) = v.stopShown && (v.motion is Motion.Leg || v.motion is Motion.Line)
private fun releasing(v: AutoSticksView) = legMoving(v) && (v.auth == Authority.CANCELING || v.auth.latched)

/**
 * [session] is the route being guided or flown: [mission]'s own run, or a plain scan with [mission] null. Without one, the open
 * mission's saved [progress] is shown. Null when nothing is open.
 */
fun surveyReadout(
    mission: Mission?, session: ScanSession?, progress: MissionProgress?, photos: SurveyPhotos, passes: List<List<ScanSpot>>?,
    v: AutoSticksView, quick: QuickView, t: Telemetry,
): SurveyReadout? {
    if (mission == null && session == null) return null
    val target = session?.targetSpot
    val item = mission?.let { m -> m.route.getOrNull(target?.index ?: 0)?.item?.let { m.items.getOrNull(it)?.type } }
    val where = when {
        session == null -> MissionResume.resumeWords(progress) ?: if (progress?.finished == true) "All ${progress.total} spots done" else "Not started"
        target == null -> "All ${session.total} spots done"
        else -> passes?.let { ps -> ps.indexOfFirst { l -> l.any { it.index == target.index } }.takeIf { it >= 0 }?.let { "Pass ${it + 1} of ${ps.size}" } }
            ?: "Spot ${target.index + 1} of ${session.total}"
    }
    val note = when {
        releasing(v) -> "Stopping. Control not confirmed yet."
        quick.phase == QuickView.Phase.TAKING_OFF -> "Taking off"
        quick.phase == QuickView.Phase.GETTING_READY -> "Getting ready"
        quick.active || legMoving(v) -> v.missionLine ?: v.legStep?.phase?.ifBlank { null }
        v.locked -> "Stopped: ${v.reason ?: v.auth.label}"
        else -> quick.line
    }
    return SurveyReadout(mission?.name ?: "Guided scan", (item ?: if (mission == null) "scan" else "route").replace('_', ' ').uppercase(), where,
        photos.taken, photos.planned, photos.confirmed, session?.let { nextTurnWords(it, t) }, quick.active || legMoving(v), note)
}

/** Slower than this towards the turn, a time would be a guess. */
private const val CLOSING_FLOOR_MS = 1.0

private fun distanceAndTime(m: Double, bearingDeg: Double, t: Telemetry): String {
    val closing = t.velN * cos(Geo.rad(bearingDeg)) + t.velE * sin(Geo.rad(bearingDeg))
    if (closing < CLOSING_FLOOR_MS) return Units.distance(m)
    val s = ceil(m / closing).toInt()
    return Units.distance(m) + if (s < 60) " · ~$s s" else " · ~${Units.clock(s)}"
}

/**
 * How far along the planned route to its next corner, from the drone's own live position: "64 ft · ~5 s". Null on the ground, or
 * when the position isn't live. A route with no corner left says where it ends.
 */
internal fun nextTurnWords(session: ScanSession, t: Telemetry): String? {
    if (!t.connected || !t.stateFresh || !t.flying) return null
    val pos = t.position?.takeIf { it.valid } ?: return null
    // flown by hand, the guided spot can lag behind the drone: the line itself says what is left of it
    if (session.plan.settings.capture == ScanCapture.DISTANCE)
        return HandMapping.guide(session, t, 2.0)?.takeIf { it.onLine }?.let { distanceAndTime(it.leftM, it.bearingDeg, t) }
    val target = session.targetSpot ?: return null
    val spots = session.plan.spots
    var at: LatLon = target.position
    // the planned way in, while the drone is on it: close to the spot, the drone's own bearing to it swings about
    var from: LatLon = spots.getOrNull(target.index - 1)?.position
        ?.takeIf { Geo.distanceM(it, at) >= 1.0 && LegSupervisor.crossTrackM(it, at, pos) <= LegSupervisor.CORRIDOR_M } ?: pos
    val toTarget = Geo.bearingDeg(pos, at)
    var left = Geo.distanceM(pos, at)
    for (i in target.index + 1 until spots.size) {
        val next = spots[i].position
        // done already, or a turn on the spot or a climb: not a corner of the route
        if (i in session.done.keys || Geo.distanceM(at, next) < 1.0) continue
        if (Geo.distanceM(from, at) >= 1.0 && RetracePath.turnDeg(from, at, next) > RouteRun.CORNER_FULL_DEG) return distanceAndTime(left, toTarget, t)
        left += Geo.distanceM(at, next); from = at; at = next
    }
    return "None · ends in ${Units.distance(left)}"
}

/**
 * The panel's main button. There is no pause command in the app: Pause is the existing one-tap stop, which ends the run and
 * keeps its progress, and Resume opens the Start mission card, whose hold starts again from the next spot not counted.
 */
enum class SurveyControl(val label: String, val sub: String) {
    PAUSE("Pause", "Tap to stop"), STOPPING("Stop again", "Not confirmed yet"),
    START("Start", "Checks first"), RESUME("Resume", "Checks first"),
}

/** Null: nothing to pause, and no run of [mission] to start from here (a plain scan, lines flown by hand, a finished route). */
fun surveyControl(mission: Mission?, session: ScanSession?, progress: MissionProgress?, v: AutoSticksView, quick: QuickView): SurveyControl? = when {
    releasing(v) -> SurveyControl.STOPPING
    quick.active || legMoving(v) -> SurveyControl.PAUSE
    mission == null || v.active || v.stopShown || session?.plan?.settings?.capture == ScanCapture.DISTANCE -> null
    session != null -> if (session.targetSpot == null) null else if (session.doneCount > 0) SurveyControl.RESUME else SurveyControl.START
    progress?.finished == true -> null
    else -> if (MissionResume.resumeFrom(progress) > 0) SurveyControl.RESUME else SurveyControl.START
}

/**
 * [SurveyPanel35] fed from the app, using only the handlers the route bar and the run bars already use. [t] is the telemetry as
 * shown (marked stale when reports stop). [onStart] opens the Start mission card, [onMission] the Missions sheet.
 */
@Composable
fun SurveyMissionPanel(app: AppState, t: Telemetry, modifier: Modifier, onStart: () -> Unit, onMission: () -> Unit) {
    val open by app.missions.open.collectAsState()
    val sessionId by app.missions.sessionId.collectAsState()
    val savedProgress by app.missions.progress.collectAsState()
    val session by app.scan.session.collectAsState()
    val v by app.sticks.view.collectAsState()
    val quick by app.quickStart.view.collectAsState()
    val records by app.survey.records.collectAsState()
    val settings by app.settings.settings.collectAsState()
    val s = session
    // a plain scan under way while a mission is only open: the scan is what is being flown
    val mission = open?.mission?.takeIf { s == null || s.id == sessionId }
    val progress = savedProgress?.takeIf { mission != null }
    val saving = settings.surveySave
    val photos = remember(mission, s?.plan, s?.done, progress, records, saving) { surveyPhotos(mission, s, progress, records.takeIf { saving }) }
    val passes = remember(s?.plan) { surveyPasses(s?.plan) }
    val control = surveyControl(mission, s, progress, v, quick)
    SurveyPanel35(surveyReadout(mission, s, progress, photos, passes, v, quick, t), modifier, control?.label, control?.sub,
        onPause = {
            when (control) {
                SurveyControl.PAUSE, SurveyControl.STOPPING -> if (quick.active) app.quickStart.stop() else app.sticks.stop()
                SurveyControl.START, SurveyControl.RESUME -> onStart()
                null -> {}
            }
        },
        // as on the route bar: only which spot is guided next changes, and only while nothing flies the route
        onSkip = if (s != null && s.targetSpot != null && s.total > 1 && !quick.active && !v.active && !v.stopShown) ({ app.scan.skip() }) else null,
        onMission = onMission)
}

/** Under the live picture in the Survey view: the mission, where it is, its photos, the next turn, and its buttons. */
@Composable
fun SurveyPanel35(
    r: SurveyReadout?, modifier: Modifier, pauseLabel: String?, pauseSub: String?, onPause: () -> Unit, onSkip: (() -> Unit)?, onMission: () -> Unit,
) = ChromeFont {
    val p = LocalPalette.current
    ProvideTextStyle(LocalTextStyle.current.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified, fontFeatureSettings = "tnum")) {
        Column(modifier.fillMaxWidth().background(p.surface).padding(horizontal = 8.dp, vertical = 6.dp).testTag("survey-mission-panel"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // the least needed lines go when there isn't room; the buttons never leave
            LinesThatFit(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                if (r == null) Text("No mission open. Open one to see its route and progress here.", color = p.secondary, fontSize = 13.sp)
                else SurveyWords(r)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (r != null && pauseLabel != null) PanelButton(pauseLabel, pauseSub, if (r.running) FlightIcons.Pause else FlightIcons.Play, p.survey, p.onBright,
                    Modifier.weight(1.7f).testTag("survey-pause"), onPause)
                if (r != null && onSkip != null) Box(Modifier.size(Cockpit.HIT).clip(RoundedCornerShape(DsTokens.Radius.button)).background(p.raised)
                    .border(p.controlBorder, p.border, RoundedCornerShape(DsTokens.Radius.button)).clickable(role = Role.Button, onClick = onSkip)
                    .testTag("survey-skip").semantics { contentDescription = "Skip to the next spot" }, contentAlignment = Alignment.Center) {
                    Icon(FlightIcons.Skip, null, Modifier.size(20.dp), tint = p.text)
                }
                PanelButton(if (r == null) "Open mission" else "Mission", null, null, p.raised, p.text, Modifier.weight(1f).testTag("survey-mission"), onMission)
            }
        }
    }
}

/** Lines under each other, whole or not at all: while they are too tall together, the one with the highest [layoutId] goes. */
@Composable
private fun LinesThatFit(modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { ms, c ->
    val gap = 3.dp.roundToPx()
    var kept = ms.map { (it.layoutId as? Int ?: 0) to it.measure(Constraints(minWidth = c.minWidth, maxWidth = c.maxWidth)) }
    fun height() = kept.sumOf { it.second.height } + gap * (kept.size - 1).coerceAtLeast(0)
    while (kept.size > 1 && height() > c.maxHeight) { val least = kept.maxBy { it.first }; kept = kept.filter { it !== least } }
    layout(c.maxWidth, height().coerceIn(c.minHeight, c.maxHeight)) { var y = 0; for ((_, l) in kept) { l.placeRelative(0, y); y += l.height + gap } }
}

@Composable
private fun SurveyWords(r: SurveyReadout) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().layoutId(4), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CutText(r.title, Modifier.weight(1f), color = p.survey, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(r.kind, color = p.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
    val planned = r.planned?.takeIf { it > 0 }
    Row(Modifier.fillMaxWidth().layoutId(0), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        FitText(r.progress, p.text, 18f, Modifier.weight(1f), minSp = 13f, wrap = true)
        if (planned != null) Row(Modifier.testTag("survey-photos").semantics(mergeDescendants = true) {
            contentDescription = "${r.confirmed ?: "Unknown number"} of $planned planned photos have a file on the drone, ${r.done ?: "unknown number"} taken"
        }, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(FlightIcons.Camera, null, Modifier.size(16.dp), tint = p.secondary)
            Text("${r.confirmed ?: "—"} / $planned", color = p.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
    if (planned != null) {
        // pale: taken; tan: taken and its file reported
        Box(Modifier.layoutId(1).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(DsTokens.Radius.track)).background(p.holdTrack)) {
            for ((n, color) in listOf((r.done ?: 0) to p.edge, (r.confirmed ?: 0) to p.survey))
                Box(Modifier.fillMaxWidth((n.toFloat() / planned).coerceIn(0f, 1f)).fillMaxHeight().background(color))
        }
        val taken = r.done
        when {
            taken == null || taken == 0 -> {}
            r.confirmed == null -> SurveyNote("$taken taken · files not checked, survey saving is off", 3)
            taken > r.confirmed -> SurveyNote("$taken taken · ${taken - r.confirmed} with no file reported", 3)
        }
    }
    if (r.nextTurn == null) SurveyNote("Next turn unavailable", 2)
    else Row(Modifier.fillMaxWidth().layoutId(2), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Next turn", color = p.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(r.nextTurn, Modifier.weight(1f).testTag("survey-turn"), color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
    }
    if (r.note != null) SurveyNote(r.note, 5)
}

@Composable
private fun SurveyNote(text: String, rank: Int) = Text(text, Modifier.layoutId(rank), color = LocalPalette.current.secondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)

@Composable
private fun PanelButton(label: String, sub: String?, icon: ImageVector?, fill: Color, ink: Color, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(DsTokens.Radius.button)
    Row(modifier.height(Cockpit.HIT).clip(shape).background(fill).border(p.controlBorder, p.border, shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = ink)
        Column(if (sub != null) Modifier.weight(1f) else Modifier) {
            FitText(label, ink, 14f, minSp = 11f, wrap = true)
            if (sub != null) FitText(sub, ink, 11f, minSp = 9f, wrap = true)
        }
    }
}

/** What the Survey map's lines and fills mean, in the map's own colours. Shown only: taps go through to the map. */
@Composable
fun MapLegend(modifier: Modifier) = ChromeFont {
    val p = LocalPalette.current
    val look = SurveyMapLook
    Column(modifier.clip(RoundedCornerShape(DsTokens.Radius.button)).background(p.base.copy(alpha = 0.88f)).padding(horizontal = 8.dp, vertical = 5.dp).testTag("map-legend"),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        LegendRow("Flown") { drawLine(look.flown, Offset(0f, center.y), Offset(size.width, center.y), 3.dp.toPx()) }
        LegendRow("Planned") {
            drawLine(look.planned, Offset(0f, center.y), Offset(size.width, center.y), 2.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        }
        LegendRow("Confirmed photos") { drawRect(look.confirmed.copy(alpha = look.CONFIRMED_ALPHA)) }
        LegendRow("No confirmed photo") {
            var x = -size.height
            while (x < size.width) { drawLine(look.unknown, Offset(x, size.height), Offset(x + size.height, 0f), 1.2.dp.toPx()); x += 6.dp.toPx() }
        }
    }
}

@Composable
private fun LegendRow(text: String, draw: DrawScope.() -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    Canvas(Modifier.size(22.dp, 10.dp).clipToBounds(), draw)
    Text(text, color = LocalPalette.current.text, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
}
