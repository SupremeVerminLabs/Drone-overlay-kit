package com.dronesurvey.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.core.FirstRun
import com.dronesurvey.core.FirstRun.Step
import com.dronesurvey.core.FirstRun.TourFixture
import com.dronesurvey.core.FirstRun.TourRegion
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/**
 * First run (Astra pack 13 frames 36-39, docs/FIRST_RUN.md). Shown by MainActivity in place of the flying screen on a new
 * install only. Nothing on these screens sends a flight command: the mode buttons switch demo mode as Menu does, pairing
 * offers the same "Use remote here" as the flying screen's banner, and the tour is a drawing with made-up numbers whose
 * buttons only turn pages.
 */
/**
 * Whether MainActivity shows first run instead of the flying screen: until first run is finished, and never while a real
 * drone reports that it's flying. Changes only when that answer changes, so the screens under it aren't redrawn per sample.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
fun firstRunShown(app: AppState): kotlinx.coroutines.flow.Flow<Boolean> {
    val realFlying = app.source.flatMapLatest { s -> s.telemetry.map { t -> s !is DemoDrone && t.connected && t.flying } }
    return combine(app.settings.settings.map { it.firstRunDone }, realFlying) { done, flying -> FirstRun.show(done, flying) }.distinctUntilChanged()
}

@Composable
fun FirstRunScreen(app: AppState) {
    val p = LocalPalette.current
    val settings by app.settings.settings.collectAsState()
    val demo = settings.demo
    var stepName by rememberSaveable { mutableStateOf(FirstRun.resume(settings.firstRunStep, accepted = settings.safetyReviewVersion > 0).name) }
    val step = Step.of(stepName) ?: Step.MODE

    fun finish() = app.settings.update { it.copy(firstRunDone = true, firstRunStep = "") }
    fun go(s: Step?) {
        if (s == null) { finish(); return }
        stepName = s.name
        app.settings.update { it.copy(firstRunStep = s.name) }
    }
    fun useDemo(on: Boolean) { if (settings.demo != on) app.setDemo(on) }

    val back = FirstRun.back(step, demo)
    BackHandler(enabled = back != null) { go(back) }

    Column(Modifier.fillMaxSize().background(p.base).windowInsetsPadding(WindowInsets.safeDrawing).testTag("first-run")) {
        if (step != Step.TOUR) Header(step.title, FirstRun.progress(step), onBack = back?.let { b -> { go(b) } })
        Box(Modifier.weight(1f).fillMaxWidth().testTag("first-run-step-${step.name}")) {
            when (step) {
                Step.MODE -> ModeStep(
                    onReal = { useDemo(false); go(FirstRun.next(Step.MODE, demo = false)) },
                    onDemo = { useDemo(true); go(FirstRun.next(Step.MODE, demo = true)) },
                    onNotNow = { finish() })
                Step.SAFETY -> SafetyStep(onAccept = {
                    // the same "safety notes read" flag the flying screen already checks before any command, plus the version and time
                    app.settings.update { it.copy(safetyAcknowledged = true, safetyReviewVersion = FirstRun.SAFETY_VERSION, safetyReviewAtMs = System.currentTimeMillis()) }
                    go(FirstRun.next(Step.SAFETY, demo))
                })
                Step.PAIR -> PairStep(onContinue = { go(FirstRun.next(Step.PAIR, demo = false)) },
                    onDemo = { useDemo(true); go(Step.TOUR) })
                Step.TOUR -> TourStep(crashReports = settings.crashReports, onCrashReports = { app.setCrashReports(it) },
                    onBack = back?.let { b -> { go(b) } }, onFinish = { finish() })
            }
        }
    }
}

@Composable
private fun Header(title: String, progress: String, onBack: (() -> Unit)?) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).background(p.surface).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) Box(Modifier.size(48.dp).clickable(onClick = onBack).semantics { contentDescription = "Back" }, contentAlignment = Alignment.Center) {
            Icon(FlightIcons.Back, null, Modifier.size(24.dp), tint = p.accent)
        } else Spacer(Modifier.width(16.dp))
        Text(title, color = p.text, style = DsType.title, modifier = Modifier.weight(1f).padding(start = 8.dp))
        Text(progress, color = p.accent, style = DsType.action, modifier = Modifier.padding(end = 12.dp).testTag("first-run-progress"))
    }
}

/** Two panes side by side on a landscape phone, stacked when the screen (or the text) is too narrow for that. */
@Composable
private fun TwoPane(left: @Composable () -> Unit, right: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 560.dp) Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.weight(0.42f).fillMaxHeight()) { left() }
            Column(Modifier.weight(0.58f).fillMaxHeight().verticalScroll(rememberScrollState())) { right() }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            left(); right()
        }
    }
}

@Composable
private fun Illustration(icon: androidx.compose.ui.graphics.vector.ImageVector, caption: String?, captionColor: Color? = null) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().heightIn(min = 140.dp).clip(RoundedCornerShape(DsTokens.Radius.sheet)).background(p.surface).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(88.dp), tint = p.accent)
        if (caption != null) { Gap(16.dp); Text(caption, color = captionColor ?: p.secondary, style = DsType.action) }
    }
}

// ---------------------------------------------------------------- 01 set up for flight

@Composable
private fun ModeStep(onReal: () -> Unit, onDemo: () -> Unit, onNotNow: () -> Unit) {
    val p = LocalPalette.current
    TwoPane(left = { Illustration(FlightIcons.Aircraft, null) }, right = {
        Text("Choose a starting mode", color = p.text, style = DsType.title)
        Gap(8.dp)
        Text("Explore with a pretend drone, or connect your remote for a real flight. You can switch any time in Menu › Settings › Demo mode.", color = p.secondary, style = DsType.body)
        Gap(16.dp)
        DsButton("Set up my drone", FlightIcons.Aircraft, Modifier.fillMaxWidth().testTag("first-run-real"), style = BtnStyle.ACCENT, width = null, onClick = onReal)
        Gap(10.dp)
        DemoButton("Explore DEMO", Modifier.fillMaxWidth().testTag("first-run-demo"), onDemo)
        Gap(10.dp)
        Text("Not now", color = p.secondary, style = DsType.label,
            modifier = Modifier.heightIn(min = 48.dp).clickable(onClick = onNotNow).padding(vertical = 14.dp, horizontal = 4.dp).testTag("first-run-not-now"))
        Text("Skipping still shows the safety notes before the first flight command.", color = p.secondary, style = DsType.caption)
    })
}

/** The violet DEMO button (simulation colour): demo is never drawn like a real-flight action. */
@Composable
private fun DemoButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.height(48.dp).clip(RoundedCornerShape(8.dp)).background(p.demo).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, color = Color(0xFF14001F), style = DsType.action)
    }
}

// ---------------------------------------------------------------- 02 safety review

@Composable
private fun SafetyStep(onAccept: () -> Unit) {
    val p = LocalPalette.current
    // ticks live only on this screen and are never saved half-done; the acceptance is what's stored
    var tickedText by rememberSaveable { mutableStateOf("") }
    val ticked = tickedText.split(',').mapNotNull { it.toIntOrNull() }.toSet()
    val ok = FirstRun.canAccept(ticked)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FirstRun.SAFETY_ITEMS.forEachIndexed { i, line ->
                val on = i in ticked
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(DsTokens.Radius.panel)).background(p.surface)
                    .toggleable(value = on, role = Role.Checkbox) { v -> tickedText = (if (v) ticked + i else ticked - i).sorted().joinToString(",") }
                    .padding(horizontal = 12.dp, vertical = 10.dp).testTag("safety-box-$i"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(28.dp).clip(RoundedCornerShape(5.dp)).background(if (on) p.accent else Color.Transparent)
                        .border(2.dp, if (on) p.accent else p.edge, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
                        if (on) Icon(FlightIcons.Check, null, Modifier.size(20.dp), tint = p.onLight)
                    }
                    Text(line, color = p.text, style = DsType.status, modifier = Modifier.weight(1f))
                }
            }
            Text("All the notes stay in Menu › Safety › Safety notes.", color = p.secondary, style = DsType.caption)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(FirstRun.acceptHint(ticked), color = if (ok) p.goingHome else p.caution, style = DsType.status, modifier = Modifier.weight(1f).testTag("safety-hint"))
            DsButton("Accept and continue", FlightIcons.Check, Modifier.widthIn(min = 220.dp).testTag("safety-accept"), style = BtnStyle.ACCENT, enabled = ok, width = null, onClick = onAccept)
        }
    }
}

// ---------------------------------------------------------------- 03 pair the remote (real drone only)

@Composable
private fun PairStep(onContinue: () -> Unit, onDemo: () -> Unit) {
    val p = LocalPalette.current
    val t by DjiDrone.telemetry.collectAsState()
    val status by DjiDrone.status.collectAsState()
    val needsPermission by DjiDrone.remoteNeedsPermission.collectAsState()
    val busy by DjiDrone.remoteBusy.collectAsState()
    val s = FirstRun.pair(t.connected, t.modelName ?: t.model.label.takeIf { t.connected }, needsPermission, busy, status)
    val colour = when (s.level) { FirstRun.PairLevel.CONNECTED -> p.goingHome; FirstRun.PairLevel.ACTION -> p.caution; FirstRun.PairLevel.WAITING -> p.caution }
    TwoPane(left = {
        Column(Modifier.fillMaxSize().heightIn(min = 160.dp).clip(RoundedCornerShape(DsTokens.Radius.sheet)).background(p.surface).padding(16.dp).testTag("pair-state"),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(if (s.level == FirstRun.PairLevel.CONNECTED) FlightIcons.Aircraft else FlightIcons.Remote, null, Modifier.size(80.dp), tint = p.accent)
            Gap(10.dp)
            Icon(FlightIcons.Usb, null, Modifier.size(32.dp), tint = p.secondary)
            Gap(12.dp)
            Text(s.headline, color = colour, style = DsType.action)
            Gap(4.dp)
            Text(s.detail, color = p.secondary, style = DsType.body)
        }
    }, right = {
        for ((i, line) in FirstRun.PAIR_STEPS.withIndex()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(DsTokens.Radius.panel)).background(p.surface).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${i + 1}", color = p.accent, style = DsType.action)
                Text(line, color = p.text, style = DsType.status, modifier = Modifier.weight(1f))
            }
            Gap(6.dp)
        }
        Gap(6.dp)
        if (s.offerUseRemote) {
            // the same request as the flying screen's "Use remote here" banner button: Android's prompt, nothing to the drone
            DsButton("Use remote here", FlightIcons.Remote, Modifier.fillMaxWidth().testTag("pair-use-remote"), width = null) { DjiDrone.requestRemote() }
            Gap(8.dp)
        }
        val connected = s.level == FirstRun.PairLevel.CONNECTED
        DsButton(if (connected) "Continue" else "Continue without the drone", if (connected) FlightIcons.Check else null,
            Modifier.fillMaxWidth().testTag("pair-continue"), style = if (connected) BtnStyle.ACCENT else BtnStyle.QUIET, width = null, onClick = onContinue)
        Gap(8.dp)
        DemoButton("Use DEMO instead", Modifier.fillMaxWidth().testTag("pair-demo"), onDemo)
        Gap(6.dp)
        Text("Connecting never takes off or moves the drone.", color = p.secondary, style = DsType.caption)
    })
}

// ---------------------------------------------------------------- 04 tour (made-up numbers, nothing live)

@Composable
private fun TourStep(crashReports: Boolean, onCrashReports: (Boolean) -> Unit, onBack: (() -> Unit)?, onFinish: () -> Unit) {
    val p = LocalPalette.current
    var index by rememberSaveable { mutableStateOf(0) }
    val card = FirstRun.TOUR[index.coerceIn(0, FirstRun.TOUR.lastIndex)]
    val last = index >= FirstRun.TOUR.lastIndex
    fun ring(r: TourRegion) = if (card.region == r) Modifier.border(3.dp, p.accent, RoundedCornerShape(8.dp)) else Modifier

    // a drawing of the flying screen, violet-edged like demo mode; none of it is a control
    Column(Modifier.fillMaxSize().border(3.dp, p.demo).background(p.base).testTag("tour-panel")) {
        // top bar
        Row(Modifier.fillMaxWidth().background(p.surface).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.clip(RoundedCornerShape(6.dp)).background(p.demo).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Text("DEMO", color = Color(0xFF14001F), style = DsType.badge)
            }
            Text("GPS ${TourFixture.SATELLITES}", color = p.text, style = DsType.status)
            Text("Battery ${TourFixture.BATTERY_PCT}%", color = p.goingHome, style = DsType.status)
            Spacer(Modifier.weight(1f))
            Text(FirstRun.progress(Step.TOUR), color = p.accent, style = DsType.status)
        }
        // battery to get home
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).then(ring(TourRegion.HOME_BATTERY)).padding(6.dp)) {
            Text("Battery to get home", color = p.secondary, style = DsType.caption)
            Gap(4.dp)
            HomeBar()
        }
        // warning banner
        Row(Modifier.padding(horizontal = 12.dp).then(ring(TourRegion.WARNINGS)).clip(RoundedCornerShape(8.dp)).background(p.caution.copy(alpha = 0.18f))
            .border(1.5.dp, p.caution, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(FlightIcons.Warning, null, Modifier.size(20.dp), tint = p.caution)
            Text(TourFixture.WARNING, color = p.text, style = DsType.status)
        }
        // the card being explained
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Column(Modifier.align(Alignment.Center).widthIn(max = 620.dp).clip(RoundedCornerShape(DsTokens.Radius.sheet)).background(p.surface)
                .border(1.5.dp, p.border, RoundedCornerShape(DsTokens.Radius.sheet)).verticalScroll(rememberScrollState()).padding(14.dp).testTag("tour-card")) {
                Text("${index + 1}  ${card.title}", color = if (card.region == TourRegion.STOP) p.danger else p.accent, style = DsType.action)
                Gap(6.dp)
                Text(card.text, color = p.text, style = DsType.body)
                if (last) {
                    Gap(10.dp)
                    PanelRow(null, "Send crash reports?", "If the app crashes, tell the developer what broke. No location, names or files. Change it any time in Menu › Settings.",
                        Modifier.testTag("first-run-crash-reports"), checked = crashReports) { onCrashReports(!crashReports) }
                }
                Gap(10.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        index > 0 -> DsButton("Back", null, Modifier.weight(1f).testTag("tour-back"), style = BtnStyle.QUIET, width = null) { index-- }
                        onBack != null -> DsButton("Back", null, Modifier.weight(1f).testTag("tour-back"), style = BtnStyle.QUIET, width = null, onClick = onBack)
                        else -> DsButton("Skip tour", null, Modifier.weight(1f).testTag("tour-skip"), style = BtnStyle.QUIET, width = null, onClick = onFinish)
                    }
                    if (last) DsButton("Finish tour", FlightIcons.Check, Modifier.weight(1f).testTag("tour-finish"), style = BtnStyle.ACCENT, width = null, onClick = onFinish)
                    else DsButton("Next", null, Modifier.weight(1f).testTag("tour-next"), style = BtnStyle.ACCENT, width = null) { index++ }
                }
                if (index > 0 || onBack != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (last) Text("Start again", color = p.secondary, style = DsType.label,
                            modifier = Modifier.heightIn(min = 48.dp).clickable { index = 0 }.padding(vertical = 14.dp).testTag("tour-replay"))
                        if (!last) Text("Skip tour", color = p.secondary, style = DsType.label,
                            modifier = Modifier.heightIn(min = 48.dp).clickable(onClick = onFinish).padding(vertical = 14.dp).testTag("tour-skip"))
                    }
                }
            }
        }
        // simulated label
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(p.demo).padding(horizontal = 14.dp, vertical = 4.dp)) {
                Text("DEMO / SIMULATED", color = Color(0xFF14001F), style = DsType.badge)
            }
        }
        // bottom row: flight values, the hold buttons and STOP (drawings only)
        Row(Modifier.fillMaxWidth().background(p.surface).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // two values leave room for the hold and STOP drawings on a phone at large font sizes
            Value("HEIGHT", "${TourFixture.HEIGHT_FT} ft")
            Value("DISTANCE", "${TourFixture.DISTANCE_FT} ft")
            Spacer(Modifier.weight(1f))
            Box(Modifier.then(ring(TourRegion.HOLD)).padding(3.dp)) {
                Box(Modifier.height(44.dp).clip(RoundedCornerShape(8.dp)).background(p.holdFill).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text("Hold: return home", color = p.text, style = DsType.label)
                }
            }
            Box(Modifier.then(ring(TourRegion.STOP)).padding(3.dp)) {
                Row(Modifier.height(48.dp).clip(RoundedCornerShape(8.dp)).background(p.stop).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(FlightIcons.Stop, null, Modifier.size(20.dp), tint = p.onDanger)
                    Text("STOP", color = p.onDanger, style = DsType.emergency)
                }
            }
        }
    }
}

@Composable
private fun Value(label: String, value: String) {
    val p = LocalPalette.current
    Column {
        Text(label, color = p.secondary, style = DsType.caption, maxLines = 1)
        Text(value, color = p.text, style = DsType.status, maxLines = 1)
    }
}

/** The battery-to-home bar drawn from [TourFixture]: fill is the battery, the mark is what home needs plus the spare. */
@Composable
private fun HomeBar() {
    val p = LocalPalette.current
    val battery = TourFixture.BATTERY_PCT / 100f
    val mark = (TourFixture.HOME_NEEDED_PCT + TourFixture.HOME_SPARE_PCT) / 100f
    Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(p.raised)) {
        Box(Modifier.fillMaxWidth(battery).fillMaxHeight().background(p.goingHome))
        Box(Modifier.fillMaxWidth(mark).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(p.text))
        }
    }
    Gap(2.dp)
    Text("Needs ${TourFixture.HOME_NEEDED_PCT}% + ${TourFixture.HOME_SPARE_PCT}% spare · ${TourFixture.BATTERY_PCT}% now", color = p.secondary, style = DsType.caption)
}
