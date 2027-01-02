package com.dronesurvey.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.data.LocalData
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.app.drone.DroneSource
import com.dronesurvey.app.drone.StickLink
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.CheckAnswer
import com.dronesurvey.core.CheckKind
import com.dronesurvey.core.CheckResult
import com.dronesurvey.core.CheckSession
import com.dronesurvey.core.CheckSessions
import com.dronesurvey.core.DataFrom
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.GroundItem
import com.dronesurvey.core.GroundState
import com.dronesurvey.core.PhotoSeen
import com.dronesurvey.core.ReplayChapter
import com.dronesurvey.core.StopCause
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Flight check on the demo drone: the ground check, the replay, the note of a stretch flown by hand, the saved results and the
 * copy page. The drone the app holds is wrapped so that every call that would command it is written down: none may be, in any of
 * them, however they end. Evidence for the app's side only, not for what a real drone reports (FLIGHT_TESTS.md, Flight check).
 */
@RunWith(AndroidJUnit4::class)
class FlightCheckAppTest : DemoAppTestBase() {
    /** Every function of the drone and its stick link that asks the drone, its camera or its remote for something. */
    private val commands = setOf("perform", "shootPhoto", "stopShootPhoto", "setRecording", "setCameraMode", "setGimbalPitch", "setCameraSetting", "requestRemote",
        "unlockZone", "setCustomUnlock", "loadCustomUnlocks", "fetchPhotoPreviews", "startCalibration", "stopCalibration", "fineTuneGimbalRoll", "startLiveStream",
        "armed", "setVirtualSticks", "send", "setFailSafe")
    private val sent = CopyOnWriteArrayList<String>()
    private lateinit var demo: DemoDrone

    private fun <T : Any> spy(type: Class<T>, real: T): T = type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, m, args ->
        if (m.name == "equals") return@newProxyInstance self === args?.get(0)
        if (m.name in commands) sent += m.name
        val r = m.invoke(real, *(args ?: emptyArray<Any?>()))
        if (r is StickLink && type != StickLink::class.java) sticks else r
    })!!
    private lateinit var sticks: StickLink

    private fun launchWatched() {
        launch()
        demo = Ds.demoDrone()
        sticks = spy(StickLink::class.java, demo.sticks)
        val watched = spy(DroneSource::class.java, demo)
        @Suppress("UNCHECKED_CAST") val src = Ds.field(Ds.app(), "_source").get(Ds.app()) as MutableStateFlow<DroneSource>
        // wrapped, it no longer counts as the demo drone everywhere: no lookups for its place and nothing in the survey log
        compose.runOnUiThread { LocalData.set(true); Ds.app().settings.update { it.copy(surveySave = false) }; src.value = watched }
        walkSettle()
        sent.clear()
        // the wrapper does write commands down
        compose.runOnUiThread { Ds.app().source.value.setGimbalPitch(-20.0) {}; Ds.app().source.value.sticks?.armed(false) }
        check(sent.toList() == listOf("setGimbalPitch", "armed")) { "the wrapped drone doesn't note its commands: $sent" }
        sent.clear()
    }

    private fun checkNothingSent(what: String) = check(sent.isEmpty()) { "$what sent the drone $sent" }
    private fun sim(block: (DemoSim) -> Unit) { val lock = Ds.field(demo, "lock").get(demo)!!; synchronized(lock) { block(Ds.field(demo, "sim").get(demo) as DemoSim) } }
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(what: String, ms: Long = 15_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }
        check(ok()) { "flight check: $what" }
    }
    private fun textOf(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: ""
    private fun tap(tag: String) { compose.onAllNodes(hasTestTag(tag)).onFirst().let { runCatching { it.performScrollTo() }; it.performClick() }; walkSettle() }
    private fun saved(): List<CheckSession> = Ds.app().flightChecks.sessions.value
    private fun clearSaved() { compose.runOnUiThread { saved().forEach { Ds.app().flightChecks.delete(it.id) } } }
    private fun fits(where: String) { checkNoTextCutVertically(where); checkNothingScrolls(where) }

    private fun openFromChecklist() {
        openMenuTool(MenuCategory.SAFETY, "menu-checklist"); waitFor("the checklist") { shown("checklist-panel") }
        tap("check-flight-check"); waitFor("the panel") { shown("fc-panel") }
    }

    private fun land() {
        sim { s -> Ds.field(s, "phase").set(s, DemoSim.Phase.GROUND); Ds.field(s, "height").set(s, 0.0) }
        waitFor("demo drone on the ground") { !Ds.app().telemetry.value.flying }
    }

    @Test fun theGroundCheckWatchesKeepsAndCopies() {
        launchWatched()
        val app = Ds.app()
        val before = app.flightTests.answers.value
        clearSaved()
        compose.runOnUiThread { app.flightTests.answer("Flight check test|1", CheckAnswer(CheckResult.FAIL, "my own words", 5)) }
        openFromChecklist()
        Ds.shot("fc_1_home"); fits("home")
        // in the air it says why not, and shows no results
        tap("fc-ground"); waitFor("refused in the air") { shown("fc-blocked") }
        check(!shown("fc-summary") && !shown("fc-save")) { "the ground check shows results for a flying drone" }

        land()
        waitFor("link seen") { textOf("fc-state-link") == "Seen" }
        waitFor("sticks seen") { textOf("fc-state-controller") == "Seen" }
        waitFor("long enough to save") { runCatching { compose.onNodeWithTag("fc-save").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) == null }.getOrDefault(false) }
        check(textOf("fc-state-video") == "Not supported") { "the demo's video is '${textOf("fc-state-video")}'" }
        check(textOf("fc-state-photo") == "Unknown") { "a photo nobody took is '${textOf("fc-state-photo")}'" }
        check(has("Latency unavailable", substring = true)) { "latency isn't said to be unavailable" }
        tap("fc-item-gimbal")
        check(textOf("fc-state-gimbal") == "Skipped") { "a tap didn't skip the gimbal" }
        checkNothingSent("watching on the ground")
        // the pilot's shutter, by the same call the button makes; then the drone's file report
        compose.runOnUiThread { app.source.value.shootPhoto { e -> if (e == null) app.recordCapture(CaptureKind.PHOTO) } }
        waitFor("photo confirmed by its file") { textOf("fc-state-photo") == "Seen" }
        check(sent.toList() == listOf("shootPhoto")) { "only the pilot's own photo should have gone out: $sent" }
        sent.clear()
        check(textOf("fc-summary") == "4 of 6 seen, 1 not supported, 1 skipped") { "summary: ${textOf("fc-summary")}" }
        Ds.shot("fc_2_ground"); fits("ground check")
        for (i in GroundItem.entries) target(i.label, compose.onNodeWithTag("fc-item-${i.name.lowercase()}"))?.let {
            checkInsideAndUnclipped(listOf(it), window(scenario!!), "ground check")
            check(inDp(it.full.height) >= 47.5f) { "${i.label} is ${inDp(it.full.height)} dp high" }
        }
        check(!shown("sheet-page")) { "the six checks don't fit on one page" }

        tap("fc-save"); waitFor("the saved result") { shown("fc-result") }
        val s = saved().first()
        check(s.kind == CheckKind.GROUND && s.from == DataFrom.DEMO && s.ground[GroundItem.GIMBAL]?.state == GroundState.SKIPPED) { "saved as $s" }
        Ds.shot("fc_3_ground_saved"); fits("saved ground check")
        val answers = app.flightTests.answers.value
        check(answers == before + ("Flight check test|1" to CheckAnswer(CheckResult.FAIL, "my own words", 5))) { "the pilot's own answers changed" }

        // the copy: the fields listed are the file's, the note only when asked for
        compose.runOnUiThread { app.flightChecks.note(s.id, "behind the barn") }; walkSettle()
        compose.runOnUiThread { LocalData.set(false) }
        tap("fc-copy"); waitFor("the copy page") { shown("fc-copy-panel") }
        val noted = saved().first()
        for (f in CheckSessions.exportFields(noted, false)) check(shown("fc-field-${f.key}")) { "${f.key} is in the file but not on the page" }
        check(!shown("fc-field-note")) { "the note is in the copy before it was asked for" }
        Ds.shot("fc_4_copy"); fits("copy page")
        val file = runBlocking { app.flightChecks.copyFile(noted, false) }.readText()
        check(file == CheckSessions.exportJson(noted, false) && "barn" !in file) { "the file isn't what the page lists" }
        tap("fc-with-note"); check(shown("fc-field-note")) { "the note's switch does nothing" }

        // Local data mode: no sharing, from the page or behind it
        compose.runOnUiThread { LocalData.set(true) }; walkSettle()
        check(textOf("fc-copy-problem").contains("Local data mode")) { "the page doesn't say sharing is off" }
        check(runCatching { runBlocking { app.flightChecks.copyFile(noted, false) } }.isFailure) { "a copy was made in Local data mode" }
        Ds.shot("fc_5_copy_local_data")
        compose.runOnUiThread { LocalData.set(false) }; walkSettle()

        desc("Close").performClick(); walkSettle()
        tap("fc-delete"); check(saved().isNotEmpty()) { "one tap deleted it" }
        tap("fc-delete"); waitFor("deleted") { saved().isEmpty() }
        checkNothingSent("saving, copying and deleting")
        compose.runOnUiThread { app.flightTests.answer("Flight check test|1", null) }
        assertNoProblems("ground check")
    }

    @Test fun theReplayCanBeEndedInEveryChapterAndNeverTouchesADrone() {
        launchWatched()
        clearSaved()
        openFromChecklist()
        val clock = compose.mainClock
        fun play(ms: Long) { var t = 0L; while (t < ms) { clock.advanceTimeBy(160); t += 160 } }
        fun press(tag: String) { compose.onAllNodes(hasTestTag(tag)).onFirst().performClick(); play(320) }
        clock.autoAdvance = false
        try {
            for (c in ReplayChapter.entries) {
                press("fc-replay")
                check(shown("fc-replay-panel")) { "${c.label}: the replay didn't open" }
                check(has("DEMO · ", substring = true)) { "${c.label}: no DEMO mark" }
                play(c.fromMs + 800)
                check(textOf("fc-chapter") == c.label) { "expected ${c.label}, the screen says ${textOf("fc-chapter")}" }
                if (c == ReplayChapter.SECOND) Ds.shot("fc_6_replay")
                press("fc-replay-end")
                check(shown("fc-result")) { "${c.label}: no partial result" }
                val s = saved().first()
                check(s.cause == StopCause.PILOT && s.from == DataFrom.MADE_UP && ReplayChapter.at(s.durationMs) == c && s.samples.isNotEmpty() && s.measures.endOffsetM == null) {
                    "${c.label}: kept ${s.cause}, ${s.from}, ${s.durationMs} ms, ${s.samples.size} readings, end ${s.measures.endOffsetM}"
                }
                check(textOf("fc-from") == "Made-up data") { "${c.label}: the result doesn't say it is made up" }
                checkNothingSent("the replay ended in ${c.label}")
                if (c == ReplayChapter.SECOND) Ds.shot("fc_7_replay_ended")
                scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }; play(320)
            }
            // left with Back: kept too
            press("fc-replay"); play(2_000)
            scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }; play(320)
            check(shown("fc-panel") && saved().first().cause == StopCause.CLOSED) { "a replay left with Back wasn't kept" }
            // and to its end
            press("fc-replay"); play(31_000)
            val full = saved().first()
            check(full.complete && full.durationMs == 30_000L && full.photo == PhotoSeen.FILE && full.measures.endOffsetM != null) { "the full replay: ${full.ending}, ${full.photo}" }
            check(saved().size == ReplayChapter.entries.size + 2) { "${saved().size} replays kept" }
            checkNothingSent("a full replay")
        } finally { clock.autoAdvance = true }
        walkSettle()
        Ds.shot("fc_8_replay_result"); fits("replay result")
        clearSaved()
        assertNoProblems("replay")
    }

    @Test fun aStretchFlownByHandIsNotedWithThePanelClosed() {
        launchWatched()
        clearSaved()
        openFromChecklist()
        tap("fc-flown"); waitFor("the page") { shown("fc-flown-panel") }
        Ds.shot("fc_9_flown"); fits("flown by hand")
        val app = Ds.app()
        tap("fc-flown-start"); waitFor("noting") { app.flownNote.elapsedMs.value != null }
        // everything closed: the pilot is looking at the drone
        repeat(3) { scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }; walkSettle() }
        check(!shown("fc-flown-panel")) { "the panel is still open" }
        waitFor("it ended by itself", 45_000) { app.flownNote.elapsedMs.value == null && saved().isNotEmpty() }
        val full = saved().first()
        check(full.kind == CheckKind.FLOWN && full.complete && full.from == DataFrom.DEMO && full.measures.endOffsetM != null && full.measures.repeats == null) {
            "noted ${full.kind}, ${full.ending}, ${full.from}, end ${full.measures.endOffsetM} (${full.measures.endWhy}), repeats ${full.measures.repeats}"
        }
        checkNothingSent("a hand-flown note")

        // it is under Records: Flight log > Flight checks
        openMenuTool(MenuCategory.RECORDS, "menu-flight-log"); waitFor("the flight log") { shown("flight-log-panel") }
        tap("flight-log-checks"); waitFor("saved checks") { shown("fc-row") }
        Ds.shot("fc_10_saved"); fits("saved checks")
        tap("fc-row"); waitFor("the result") { shown("fc-result") }
        check(textOf("fc-from").startsWith("As reported by the demo drone")) { "the source reads '${textOf("fc-from")}'" }
        Ds.shot("fc_11_flown_result"); fits("hand-flown result")

        // a lost link ends it and keeps what came before
        compose.runOnUiThread { app.flownNote.start() }
        waitFor("noting again") { (app.flownNote.elapsedMs.value ?: 0) > 1_000 }
        demo.demoLoseLink(true)
        waitFor("ended by the lost link") { saved().first().cause == StopCause.LINK_LOST }
        demo.demoLoseLink(false)
        val cut = saved().first()
        check(cut.samples.isNotEmpty() && cut.measures.endOffsetM == null) { "the cut note kept ${cut.samples.size} readings, end ${cut.measures.endOffsetM}" }
        checkNothingSent("a note cut by a lost link")
        clearSaved()
        assertNoProblems("flown by hand")
    }

    @Test fun thePagesHoldAtLargeText() {
        Ds.shell("settings put system font_scale 1.3")
        try {
            Thread.sleep(1500)
            launchWatched()
            clearSaved()
            openFromChecklist()
            fits("home, large text")
            land()
            tap("fc-ground"); waitFor("link seen") { textOf("fc-state-link") == "Seen" }
            Ds.shot("fc_12_ground_large"); fits("ground check, large text")
            desc("Close").performClick(); walkSettle()
            tap("fc-flown"); Ds.shot("fc_13_flown_large"); fits("flown by hand, large text")
        } finally {
            runCatching { scenario?.close() }; scenario = null
            Ds.shell("settings put system font_scale 1.0")
            Thread.sleep(1000)
        }
        assertNoProblems("flight check at large text")
    }
}
