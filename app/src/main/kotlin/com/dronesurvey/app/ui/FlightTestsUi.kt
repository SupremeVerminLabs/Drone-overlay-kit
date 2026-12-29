package com.dronesurvey.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.AppState
import com.dronesurvey.app.MainActivity
import com.dronesurvey.core.CheckAnswer
import com.dronesurvey.core.CheckResult
import kotlinx.coroutines.launch

/**
 * In-app flight tests (Full survey mode › Tools, FieldSurveyCamera's guided test mode): the sections of docs/FLIGHT_TESTS.md
 * as built into this app, each check with Pass, Fail or Skip and a note, kept on the phone; Share results writes a Markdown
 * report. The checks themselves are done with the drone as the file says; this only records them.
 */
@Composable
fun FlightTestsPage(app: AppState, toast: (String) -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val answers by app.flightTests.answers.collectAsState()
    val t by app.telemetry.collectAsState()
    val sections = app.flightTests.sections
    var open by remember { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler(enabled = open != null) { open = null }
    if (sections.isEmpty()) { Text("This build has no copy of the flight tests.", color = p.caution, fontSize = 13.sp); return }
    val sec = sections.firstOrNull { it.title == open }
    if (sec == null) {
        val total = sections.sumOf { it.checks.size }
        val done = sections.sumOf { s -> s.checks.count { answers.containsKey(it.key(s.title)) } }
        val failed = answers.values.count { it.result == CheckResult.FAIL }
        Text("$done of $total checks answered" + if (failed > 0) ", $failed failed" else "", color = if (failed > 0) p.caution else p.accent,
            fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("ft-summary"))
        Gap(6.dp)
        DsButton("Share results", DsIcons.File, Modifier.fillMaxWidth().testTag("ft-share"), style = BtnStyle.QUIET, enabled = done > 0, width = null) {
            scope.launch {
                runCatching { app.flightTests.shareIntent(t.modelName) }
                    .onSuccess { MainActivity.ownScreenOpen = true; runCatching { ctx.startActivity(it) }.onFailure { e -> MainActivity.ownScreenOpen = false; toast("Couldn't open sharing: ${e.message}") } }
                    .onFailure { toast("Couldn't write the report: ${it.message}") }
            }
        }
        Gap(8.dp)
        for ((i, s) in sections.withIndex()) {
            val n = s.checks.count { answers.containsKey(it.key(s.title)) }
            val f = s.checks.count { answers[it.key(s.title)]?.result == CheckResult.FAIL }
            PanelRow(null, s.title, "$n of ${s.checks.size} answered" + if (f > 0) " · $f failed" else "", Modifier.testTag("ft-section-$i")) { open = s.title }
            Gap(6.dp)
        }
        return
    }
    Text(sec.title, color = p.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Gap(6.dp)
    for ((i, c) in sec.checks.withIndex()) {
        val key = c.key(sec.title)
        val a = answers[key]
        var note by remember(key) { mutableStateOf(a?.note ?: "") }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.raised.copy(alpha = 0.55f)).padding(8.dp).testTag("ft-check-$i")) {
            Text("${c.id}. ${c.title}", color = p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(c.text, color = p.secondary, fontSize = 12.sp, lineHeight = 15.sp)
            Gap(6.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for (r in CheckResult.entries) {
                    val on = a?.result == r
                    val tint = when (r) { CheckResult.PASS -> p.accent; CheckResult.FAIL -> p.danger; CheckResult.SKIP -> p.secondary }
                    Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(if (on) tint else p.surface)
                        .border(1.dp, if (on) tint else p.border, RoundedCornerShape(8.dp))
                        .clickable { app.flightTests.answer(key, if (on) null else CheckAnswer(r, note, System.currentTimeMillis())) }
                        .testTag("ft-$i-${r.name.lowercase()}"), contentAlignment = Alignment.Center) {
                        Text(r.label, color = if (on) p.onLight else p.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Gap(4.dp)
            OutlinedTextField(note, { v -> note = v.take(300); a?.let { app.flightTests.answer(key, it.copy(note = note)) } },
                Modifier.fillMaxWidth().testTag("ft-$i-note"), maxLines = 3, label = { Text("Note (drone, firmware, what you saw)") })
        }
        Gap(6.dp)
    }
}
