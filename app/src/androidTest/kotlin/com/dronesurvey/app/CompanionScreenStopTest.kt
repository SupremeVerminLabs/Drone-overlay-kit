package com.dronesurvey.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.Authority
import com.dronesurvey.core.PairInfo
import com.dronesurvey.core.RemoteSticks
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The second phone's Stop (docs/COMPANION.md, "Co-pilot moves") on each of its pages: it shows while the main side runs an
 * automated move, whole and with nothing over it, and a press ends that move. The phone's keyboard goes away for it and can't
 * come back until the move has ended. Both sides on one emulator with the demo drone; not two real phones.
 */
@RunWith(AndroidJUnit4::class)
class CompanionScreenStopTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun waitFor(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }.onFailure { Ds.shot("cstop_failed"); throw AssertionError("timed out: $what", it) }
    }
    private fun node(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
    private fun tap(tag: String) { node(tag).performClick() }
    private fun keyboard(): Boolean {
        var up = false
        scenario!!.onActivity { a -> up = ViewCompat.getRootWindowInsets(a.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true }
        return up
    }
    private fun bounds(tag: String): Rect = node(tag).fetchSemanticsNode().boundsInWindow

    @After fun forgetSticks() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("autosticks", android.content.Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun join(): AppState {
        launch()
        val app = Ds.app()
        compose.runOnUiThread { app.sticks.turnOn(); app.companion.start() }
        waitFor("sharing with an address") { app.companion.view.value.pair?.addresses?.isNotEmpty() == true }
        val pair = app.companion.view.value.pair!!
        compose.runOnUiThread { app.companionClient.connect(PairInfo.fromQr(pair.toQr())!!) }
        waitFor("joined") { app.companionClient.view.value.connected && app.companion.view.value.peer != null }
        return app
    }

    private fun leave(app: AppState, test: String) {
        compose.runOnUiThread { app.sticks.turnOff(); app.companionClient.leave() }
        waitFor("left") { app.companion.view.value.peer == null }
        compose.runOnUiThread { app.companion.stop() }
        assertNoProblems(test)
    }

    private fun armAndHover(app: AppState) {
        waitFor("armed") { var e: String? = "x"; compose.runOnUiThread { e = if (app.sticks.view.value.auth == Authority.ARMED) null else app.sticks.arm() }; e == null }
        waitFor("hovering", ms = 10_000) { app.telemetry.value.horizontalSpeedMs < 0.5 }
    }

    /** The main side's on-screen sticks: an automated run that lasts long enough (a 5 s warning, then 20 s untouched) and moves nothing. */
    private fun startRun(app: AppState) {
        armAndHover(app)
        waitFor("a run started", ms = 10_000) { var e: String? = "x"; compose.runOnUiThread { e = app.sticks.startHand() }; e == null }
    }

    /** Stop shows whole, clear of [controls], and a touch at its place ends the run: that only works if nothing lies over it. */
    private fun stopWorks(app: AppState, page: String, controls: List<String>) {
        waitFor("Stop on $page") { tagged("companion-stop-auto").isNotEmpty() }
        compose.waitForIdle()
        Ds.shot("cstop_$page")
        val stop = bounds("companion-stop-auto")
        val size = node("companion-stop-auto").fetchSemanticsNode().size
        check(stop.height >= size.height - 1.5f && stop.width >= size.width - 1.5f) { "$page: Stop is cut off: $stop of $size" }
        for (c in controls) check(!stop.overlaps(bounds(c))) { "$page: Stop $stop overlaps $c ${bounds(c)}" }
        tap("companion-stop-auto")
        waitFor("the run ended from $page", ms = 5_000) { app.sticks.runningLabel() == null }
        check(app.sticks.view.value.auth != Authority.TRACK) { "$page: still flying after Stop" }
        waitFor("Stop gone again on $page") { tagged("companion-stop-auto").isEmpty() }
        clearLock(app)
    }

    private fun clearLock(app: AppState) =
        waitFor("lockout cleared", ms = 15_000) { var e: String? = "x"; compose.runOnUiThread { e = app.sticks.clearLock() }; e == null && app.sticks.view.value.auth == Authority.DISARMED }

    @Test fun stopOnThePinAndPathPages() {
        val app = join()
        for ((open, field, controls) in listOf(
            Triple("companion-pin", "companion-pin-label", listOf("companion-back-to-watch", "companion-pin-label", "companion-send-pin")),
            Triple("companion-suggest", "companion-path-note", listOf("companion-back-to-watch", "companion-path-count", "companion-path-note", "companion-send-path")),
        )) {
            waitFor("the $open button") { tagged(open).isNotEmpty() }
            tap(open)
            waitFor("the $open page") { tagged("companion-back-to-watch").isNotEmpty() }
            check(tagged("companion-stop-auto").isEmpty()) { "$open: Stop shows with nothing running" }
            // the move starts while the co-pilot types: the keyboard goes, can't come back, and the text stays
            node(field).performTextInput("Old shaft")
            waitFor("the keyboard on $open") { keyboard() }
            startRun(app)
            waitFor("the keyboard to go for Stop on $open") { tagged("companion-stop-auto").isNotEmpty() && !keyboard() }
            tap(field)
            Thread.sleep(1_500); compose.waitForIdle()
            if (keyboard()) Ds.shot("cstop_fail_keyboard_$open")
            check(!keyboard()) { "$open: the keyboard came back during the move (${app.sticks.runningLabel()}, second phone shows ${app.companionClient.view.value.auto})" }
            stopWorks(app, open, controls)
            val typed = node(field).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
            check(typed == "Old shaft") { "$open: the move lost the typed text: '$typed'" }
            tap(field)
            waitFor("the keyboard again after the move on $open") { keyboard() }
            check(tagged("companion-back-to-watch").isNotEmpty()) { "$open: Stop closed the page" }
            tap("companion-back-to-watch")
        }
        leave(app, "stopOnThePinAndPathPages")
    }

    /** Stop keeps its one place on Watch, Camera and both sets of Assist's directions, and works from there. */
    @Test fun stopStaysPutOnWatchCameraAndAssist() {
        val app = join()
        compose.runOnUiThread { app.companion.setMovesAllowed(true) }
        waitFor("the Assist page") { tagged("companion-tab-assist").isNotEmpty() }
        tap("companion-tab-assist")
        waitFor("the directions") { tagged("companion-move-fwd").isNotEmpty() }
        // the other set of directions is picked first: while a move runs the guest can't ask, so the switch isn't offered
        tap("companion-move-more")
        waitFor("the turns") { tagged("companion-move-tr").isNotEmpty() }
        startRun(app)
        waitFor("Stop on Assist") { tagged("companion-stop-auto").isNotEmpty() }
        val before = bounds("companion-stop-auto")
        for (to in listOf("companion-tab-watch", "companion-tab-camera", "companion-tab-assist")) {
            tap(to); compose.waitForIdle()
            check(tagged("companion-stop-auto").isNotEmpty() && bounds("companion-stop-auto") == before) { "Stop moved or went away after $to" }
        }
        waitFor("the turns") { tagged("companion-move-tr").isNotEmpty() }
        stopWorks(app, "companion-assist", listOf("companion-tab-assist", "companion-map-small", "companion-who-flies", "companion-move-tr", "companion-move-ask"))
        leave(app, "stopStaysPutOnWatchCameraAndAssist")
    }

    /** Asking for the sticks puts the pad up, but Give back sticks can't end another run: Stop has to show until the run is its own. */
    @Test fun stopWhileOnlyAskingForTheSticks() {
        val app = join()
        compose.runOnUiThread { app.companion.setSticksAllowed(true) }
        waitFor("the Sticks button") { tagged("companion-sticks-ask").isNotEmpty() }
        startRun(app)
        stopWorks(app, "companion-watch", listOf("companion-mode", "companion-map-small", "companion-pin", "companion-suggest"))

        startRun(app)
        waitFor("Stop while watching") { tagged("companion-stop-auto").isNotEmpty() }
        tap("companion-sticks-ask")
        // the main side takes the ask although another automated run is on
        waitFor("the ask reached the pilot during the run") { app.companion.view.value.sticksAskAt != null }
        waitFor("the pad") { app.companionClient.view.value.sticks.state == "asked" && tagged("companion-stick-left").isNotEmpty() }
        check(app.sticks.runningLabel() != null) { "the run ended by itself, so this shows nothing" }
        stopWorks(app, "companion-asking", listOf("companion-mode", "companion-stick-left", "companion-stick-right", "companion-sticks-state", "companion-sticks-give-back"))

        // handed over: now the run is this phone's own, and Give back sticks is the one that ends it
        compose.runOnUiThread { app.companionClient.endSticks() }
        waitFor("the ask withdrawn") { app.companion.view.value.sticksAskAt == null && tagged("companion-sticks-ask").isNotEmpty() }
        armAndHover(app)
        tap("companion-sticks-ask")
        waitFor("the stick link judged good", ms = 8_000) { app.companion.view.value.sticksAskAt != null && (app.sticks.view.value.remotePct ?: 0) >= RemoteSticks.HANDBACK_PCT }
        waitFor("pilot's hold accepted", ms = 10_000) { var e: String? = "x"; compose.runOnUiThread { e = app.companion.giveSticks() }; e == null }
        waitFor("the second phone's own run") { app.companionClient.view.value.let { it.auto != null && it.sticks.state in listOf("warn", "live") } }
        waitFor("only Give back sticks") { tagged("companion-stop-auto").isEmpty() && tagged("companion-sticks-give-back").isNotEmpty() }
        tap("companion-sticks-give-back")
        waitFor("given back", ms = 5_000) { !app.sticks.remoteRunning }
        clearLock(app)
        leave(app, "stopWhileOnlyAskingForTheSticks")
    }
}
