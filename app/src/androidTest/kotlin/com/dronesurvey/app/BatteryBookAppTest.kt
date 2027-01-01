package com.dronesurvey.app

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.ChecklistPanel
import com.dronesurvey.app.ui.WithPalette
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.Flight
import com.dronesurvey.core.Telemetry
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Flight log > Show batteries: naming, flagging and retiring a battery, the checklist's row about it, and a damaged notes
 * file. Made-up serial numbers and flights, the flights in memory only. Demo mode: nothing here can reach a drone.
 */
@RunWith(AndroidJUnit4::class)
class BatteryBookAppTest : DemoAppTestBase() {
    private fun files() = Ds.ctx.filesDir.listFiles { f -> f.name.startsWith("batteries") }.orEmpty()
    @Before fun noNotes() { files().forEach { it.delete() } }
    @After fun noNotesLeft() { files().forEach { it.delete() } }

    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    /** Waits for [what]; on failure says what it waited for and what was there instead, and keeps a picture. */
    private fun waitFor(what: String, ok: () -> Boolean = { shown(what) }) {
        runCatching { compose.waitUntil(10_000) { ok() } }.onFailure {
            Ds.shot("battery_fail_" + what.replace(Regex("[^A-Za-z0-9]+"), "_"))
            val tags = runCatching { compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true).fetchSemanticsNodes()
                .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.TestTag) }.distinct().filter { t -> listOf("battery", "flight-log", "check", "menu-panel").any { t.startsWith(it) } } }.getOrNull()
            throw AssertionError("waited 10 s for '$what'; on screen: $tags; note: ${note()}; problems so far: $problems", it)
        }
        compose.waitForIdle()
    }

    /** Types in the bar that [open] brings up, and saves it with the keyboard still up, as a pilot would. */
    private fun type(s: ActivityScenario<MainActivity>, open: String, text: String, shot: String) {
        tap(open); waitFor("battery-type")
        compose.onNodeWithTag("battery-type-text").performTextInput(text)
        var top = 0
        fun keyboard(): Boolean {
            s.onActivity { a -> val v = a.window.decorView; top = v.height - (ViewCompat.getRootWindowInsets(v)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0); if (top == v.height) top = 0 }
            return top > 0
        }
        val up = runCatching { compose.waitUntil(5_000) { keyboard() } }.isSuccess
        Thread.sleep(700); compose.waitForIdle(); keyboard()
        Ds.shot(shot)
        check(up) { "no keyboard came up for $open" }
        for (tag in listOf("battery-type-text", "battery-type-save")) {
            val b = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
            check(b.height > 0 && (top == 0 || b.bottom <= top + 1)) { "$tag ($b) is hidden by the keyboard, which starts at $top" }
        }
        compose.onNodeWithTag("battery-type-save").performClick()
        waitFor("battery-page")
        // the keyboard goes by itself once its field is gone
        runCatching { compose.waitUntil(5_000) { !keyboard() } }.onFailure { check(false) { "the keyboard stayed up after saving $open" } }
        Thread.sleep(300); compose.waitForIdle()
    }
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performScrollTo().performClick(); compose.waitForIdle() }
    private fun menu(item: String) {
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-flight").performClick(); compose.waitForIdle()
        tap(item)
    }
    private fun note() = Ds.app().flightLog.batteryNotes.value?.packs?.get(SERIAL)

    @Test fun nameFlagAndRetireABatteryAndSeeItOnTheChecklist() {
        val s = launch()
        val app = Ds.app()
        @Suppress("UNCHECKED_CAST")
        val log = Ds.field(app.flightLog, "_flights").get(app.flightLog) as MutableStateFlow<List<Flight>>
        val t0 = System.currentTimeMillis() - 10 * 3_600_000L
        val real = List(3) { i -> Flight(t0 + i * 3_600_000L, t0 + i * 3_600_000L + 15 * 60_000L, false, "Test Mini 2", null, landed = true,
            batterySerial = SERIAL, batteryCycles = (40 + i).takeIf { i < 2 }) }
        log.value = (log.value + real).sortedByDescending { it.startMs }

        menu("menu-flight-log"); waitFor("flight-log-panel")
        button("Show batteries").performClick(); waitFor("battery-row")
        check(has("Battery $SERIAL")) { "a battery with no name doesn't show its number" }
        tap("battery-row"); waitFor("battery-page")
        check(has("Charge cycles: 41, reported", substring = true)) { "the newest reported cycles aren't shown" }
        check(has("Life left: not reported")) { "life left isn't 'not reported'" }

        type(s, "battery-name", "B02", "battery_0_typing")
        check(note()?.name == "B02" && has("Your name for it: B02")) { "the name wasn't kept: ${note()}" }
        type(s, "battery-flag", "looks swollen", "battery_0_typing_why"); waitFor("battery-said")
        check(has("You flagged B02 on", substring = true) && has("looks swollen", substring = true)) { "the flag and its reason aren't shown" }
        val win = window(s)
        checkFits(win, "battery page"); Ds.shot("battery_1_page")
        tap("battery-flag")
        check(note()?.flaggedMs != null) { "one tap took the flag off" }
        // no reason typed this time: the flag's reason stays
        tap("battery-retire"); waitFor("battery-type")
        compose.onNodeWithTag("battery-type-save").performClick(); waitFor("battery-page")
        check(note()?.retiredMs != null && note()?.reason == "looks swollen") { "retiring lost the reason: ${note()}" }
        desc("Close").performClick(); waitFor("battery-book")
        check(has("Retired · Flagged", substring = true)) { "the list doesn't show the marks" }
        checkFits(win, "battery list"); Ds.shot("battery_2_list")
        desc("Close").performClick(); compose.waitForIdle()
        waitFor("the marks in the file") { File(Ds.ctx.filesDir, "batteries.json").let { it.exists() && it.readText().contains("\"retired\":1") } }

        menu("menu-checklist"); waitFor("checklist-panel")
        check(!shown("check-pack")) { "the demo drone got a row about a real battery" }
        // the same panel with a made-up real drone's readings: the demo drone never has a battery number
        val t = Telemetry(connected = true, stateFresh = true, model = DroneModel.MINI_2, batteryPct = 90, batterySerial = SERIAL, homeSet = true, gpsLevel = 5, satellites = 15)
        s.onActivity { a -> a.setContent { MaterialTheme { WithPalette(app) { ChecklistPanel(Modifier, app, t, DroneModel.MINI_2, {}, {}, {}) } } } }
        waitFor("check-pack")
        check(has("Battery: OK")) { "the battery row changed" }
        check(has("Your note on this battery: Check")) { "the pilot's mark isn't on the checklist" }
        Ds.shot("battery_3_checklist")
        log.value = log.value - real.toSet()
        assertNoProblems("battery book")
    }

    @Test fun aDamagedNotesFileIsKeptAndSaidSo() {
        val bad = """{"$SERIAL":{"name":"B02","flag"""
        File(Ds.ctx.filesDir, "batteries.json").writeText(bad)
        launch()
        menu("menu-flight-log"); waitFor("flight-log-panel")
        button("Show batteries").performClick(); waitFor("battery-lost")
        checkNoTextCutVertically("lost battery notes"); Ds.shot("battery_4_lost")
        check(files().any { it.name.startsWith("batteries-damaged-") && it.readText() == bad }) { "the damaged file wasn't kept: ${files().map { it.name }}" }
        Ds.app().flightLog.noteBattery("TESTPACK02") { it.named("B03") }
        waitFor("the new notes file") { File(Ds.ctx.filesDir, "batteries.json").exists() }
        check(files().any { it.readText() == bad }) { "saving a new note lost the damaged file" }
        check(shown("battery-lost")) { "the notice went before the pilot answered it" }
        tap("battery-lost-seen")
        waitFor("the notice to go") { !shown("battery-lost") }
        check(files().any { it.name.startsWith("batteries-kept-") && it.readText() == bad }) { "the damaged file is gone: ${files().map { it.name }}" }
        assertNoProblems("damaged battery notes")
    }

    private companion object { const val SERIAL = "TESTPACK01" }
}
