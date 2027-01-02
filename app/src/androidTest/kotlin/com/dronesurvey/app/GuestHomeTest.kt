package com.dronesurvey.app

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.companion.CompanionChip
import com.dronesurvey.app.companion.CompanionScreen
import com.dronesurvey.app.companion.MoveAskPanel
import com.dronesurvey.app.ui.WithPalette
import com.dronesurvey.core.Authority
import com.dronesurvey.core.CameraHandoff
import com.dronesurvey.core.CameraHolder
import com.dronesurvey.core.CompanionMode
import com.dronesurvey.core.MoveDir
import com.dronesurvey.core.MoveStep
import com.dronesurvey.core.PairInfo
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The second phone's three pages (companion/GuestHome.kt) and the pilot's sign and card for it, both sides on one emulator with the
 * demo drone and the real link between them: Watch first, Camera with its reason, one request at a time on Assist with every end
 * it can have, Revoke, and a lost link. Evidence for one device and the demo drone; not two real phones and not a real drone.
 */
@RunWith(AndroidJUnit4::class)
class GuestHomeTest : DemoAppTestBase() {
    /** Which side fills the screen: the second phone's own screen or what the pilot sees of it. */
    private var pilotSide by mutableStateOf(false)
    private lateinit var app: AppState

    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun waitFor(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }.onFailure { Ds.shot("guest_failed"); throw AssertionError("timed out: $what", it) }
    }
    private fun node(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
    private fun tap(tag: String) { waitFor(tag) { tagged(tag).isNotEmpty() }; node(tag).performClick(); compose.waitForIdle() }
    private fun words(tag: String): String {
        fun all(n: androidx.compose.ui.semantics.SemanticsNode): String =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text } + n.children.joinToString("") { " " + all(it) }
        return tagged(tag).joinToString(" ") { all(it) }
    }
    private val client get() = app.companionClient.view.value
    private val host get() = app.companion.view.value
    private fun shot(name: String) { compose.waitForIdle(); Thread.sleep(900); Ds.shot(name) }

    @After fun forgetSticks() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("autosticks", android.content.Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun join() {
        launch()
        app = Ds.app()
        compose.runOnUiThread { app.companion.start() }
        waitFor("sharing with an address") { host.pair?.addresses?.isNotEmpty() == true }
        val pair = host.pair!!
        compose.runOnUiThread { app.companionClient.connect(PairInfo.fromQr(pair.toQr())!!) }
        waitFor("joined") { client.connected && host.peer != null }
        scenario!!.onActivity { a ->
            a.setContent {
                WithPalette(app) {
                    val h by app.companion.view.collectAsState()
                    if (!pilotSide) CompanionScreen(app)
                    else Box(Modifier.fillMaxSize()) {
                        CompanionChip(h, Modifier.padding(start = 12.dp, top = 8.dp), onCamera = { app.companion.cameraButton() }, onRevoke = { app.companion.revoke() }) {}
                        h.move?.let { MoveAskPanel(Modifier.align(Alignment.BottomCenter).width(456.dp), it, onFly = { app.companion.flyMove(it.request.id) }, onDecline = { app.companion.declineMove() }, onClose = {}) }
                    }
                }
            }
        }
        waitFor("a picture and numbers") { client.frame != null && client.numbersAtMs > 0 && tagged("companion-guest-panel").isNotEmpty() }
    }

    private fun leave(test: String) {
        compose.runOnUiThread { app.sticks.turnOff(); app.companionClient.leave() }
        waitFor("left") { host.peer == null }
        compose.runOnUiThread { app.companion.stop() }
        assertNoProblems(test)
    }

    /** Every control of a page shows whole (nothing needs scrolling) and none lies under another. */
    private fun whole(page: String, tags: List<String>) {
        compose.waitForIdle()
        val at = tags.mapNotNull { t ->
            val n = tagged(t).singleOrNull()
            check(n != null) { "$page: $t isn't there once" }
            n?.let { Triple(t, it.boundsInWindow, it.size) }
        }
        for ((t, r, size) in at) check(r.height >= size.height - 1.5f && r.width >= size.width - 1.5f) { "$page: $t is cut off: $r of $size" }
        for (i in at.indices) for (j in i + 1 until at.size) check(!Rect(at[i].second.left + 1, at[i].second.top + 1, at[i].second.right - 1, at[i].second.bottom - 1).overlaps(at[j].second)) { "$page: ${at[i].first} overlaps ${at[j].first}" }
    }

    private val always = listOf("companion-tab-watch", "companion-tab-camera", "companion-tab-assist", "stop-slot", "companion-map-small", "companion-who-flies", "companion-frame-age")

    private fun ask(d: MoveDir) {
        tap("companion-tab-assist")
        if (tagged("companion-move-again").isNotEmpty()) tap("companion-move-again")
        tap("companion-move-${d.wire}")
        check(host.move == null) { "picking a direction asked for it by itself" }
        check(tagged("companion-move-preview").isNotEmpty()) { "no arrow for the picked direction" }
        tap("companion-move-ask")
        waitFor("the request reached the pilot") { host.move?.request?.dir == d && client.move?.step == MoveStep.SHOWN }
    }

    @Test fun watchCameraAssist() {
        join()
        // ---- Watch is first, and says who flies ----
        check(words("companion-who-flies").contains("The pilot flies")) { "who flies: ${words("companion-who-flies")}" }
        check(tagged("companion-stop-auto").isEmpty()) { "STOP is red with nothing automated running" }
        whole("Watch", always + listOf("companion-pin", "companion-suggest", "companion-mode"))
        shot("guest_1_watch")

        // ---- Camera: off with its reason, then only what the pilot shares ----
        tap("companion-tab-camera")
        check(words("companion-camera-why").contains("View only")) { "no reason while the camera is off: ${words("companion-camera-why")}" }
        check(tagged("companion-take").isEmpty()) { "the camera can be asked for in View only" }
        compose.runOnUiThread { app.companion.setMode(CompanionMode.SHARED) }
        waitFor("Ask pilot for camera") { tagged("companion-take").isNotEmpty() }
        whole("Camera, not given", always + listOf("companion-take", "companion-camera-why", "companion-zoom", "companion-shutter", "companion-cammode"))
        Thread.sleep(CameraHandoff.BUSY_MS)
        compose.runOnUiThread { app.companion.give() }
        waitFor("the camera is given") { client.holder == CameraHolder.SECOND && tagged("companion-give-back").isNotEmpty() }
        check(words("companion-camera-why").contains("Photo and video")) { "no reason for the shutter: ${words("companion-camera-why")}" }
        whole("Camera, given", always + listOf("companion-give-back", "companion-zoom", "companion-shutter", "companion-cammode"))
        shot("guest_2_camera")

        // ---- Assist: off until the pilot allows it, one request at a time, and each way it can end ----
        tap("companion-tab-assist")
        check(words("companion-assist-why").contains("hasn't turned on moves")) { "no reason while moves are off: ${words("companion-assist-why")}" }
        tap("companion-move-fwd")
        check(tagged("companion-move-preview").isEmpty()) { "a direction can be picked while moves are off" }
        compose.runOnUiThread { app.companion.setMovesAllowed(true) }
        waitFor("moves allowed") { client.movesAllowed && tagged("companion-assist-why").isEmpty() }
        tap("companion-move-fwd")
        whole("Assist", always + listOf("companion-move-more", "companion-move-fwd", "companion-move-back", "companion-move-left", "companion-move-right", "companion-move-ask", "companion-move-preview"))
        check(host.move == null) { "picking a direction asked for it by itself" }
        shot("guest_3_assist")

        ask(MoveDir.FORWARD)
        check(words("companion-move-state").contains(MoveStep.SHOWN.title)) { "state words: ${words("companion-move-state")}" }
        whole("Assist, waiting", always + listOf("companion-move-state", "companion-move-cancel"))
        shot("guest_4_waiting")
        // a second ask while one waits goes nowhere
        val first = host.move?.request?.id
        compose.runOnUiThread { app.companionClient.requestMove(MoveDir.LEFT, 2.0) }
        Thread.sleep(600)
        check(host.move?.request?.id == first) { "a second request replaced the one the pilot is looking at" }
        tap("companion-move-cancel")
        waitFor("taken back") { host.move == null && client.move?.step == MoveStep.WITHDRAWN }

        // what the pilot sees of it, and Decline
        ask(MoveDir.RIGHT)
        compose.runOnUiThread { pilotSide = true }
        waitFor("the pilot's card") { tagged("companion-move-card").isNotEmpty() }
        check(words("companion-move-left").contains("Valid for")) { "the card doesn't say how long it stays valid: ${words("companion-move-left")}" }
        check(words("companion-chip").contains(host.peer ?: "?")) { "the sharing sign doesn't name the phone: ${words("companion-chip")}" }
        whole("the pilot's side", listOf("companion-chip", "companion-chip-revoke", "companion-move-decline", "companion-move-fly", "companion-move-left"))
        shot("guest_5_pilot_card")
        tap("companion-move-decline")
        waitFor("refused") { client.move?.step == MoveStep.REFUSED }

        // Revoke while one waits: it's gone, and the phone only watches
        compose.runOnUiThread { pilotSide = false }
        ask(MoveDir.BACK)
        compose.runOnUiThread { pilotSide = true }
        tap("companion-chip-revoke")
        waitFor("revoked") { client.move?.step == MoveStep.REVOKED && !client.movesAllowed }
        check(host.move == null && host.mode == CompanionMode.VIEW && host.holder == CameraHolder.MAIN && !host.sticksAllowed) { "Revoke left something on: $host" }
        check(app.sticks.runningLabel() == null) { "something started moving" }
        compose.runOnUiThread { pilotSide = false }
        tap("companion-tab-assist")
        waitFor("the words for it") { words("companion-move-state").contains(MoveStep.REVOKED.title) }

        // with only the camera given, the sign takes just the camera back
        compose.runOnUiThread { app.companion.setMode(CompanionMode.SHARED); app.companion.cameraButton(); pilotSide = true }
        waitFor("the second phone has the camera") { host.holder == CameraHolder.SECOND && tagged("companion-chip-takeback").isNotEmpty() }
        tap("companion-chip-takeback")
        waitFor("the camera is back") { host.holder == CameraHolder.MAIN }
        check(host.mode == CompanionMode.SHARED) { "taking the camera back changed what the second phone may ask for: ${host.mode}" }
        compose.runOnUiThread { pilotSide = false }
        leave("watchCameraAssist")
    }

    private fun armAndHover() {
        waitFor("armed") { var e: String? = "x"; compose.runOnUiThread { e = if (app.sticks.view.value.auth == Authority.ARMED) null else app.sticks.arm() }; e == null }
        waitFor("hovering", ms = 10_000) { app.telemetry.value.horizontalSpeedMs < 0.5 }
    }

    @Test fun approvedDoneAndStopped() {
        join()
        compose.runOnUiThread { app.sticks.turnOn(); app.companion.setMovesAllowed(true) }
        waitFor("moves allowed") { client.movesAllowed }
        armAndHover()

        ask(MoveDir.FORWARD)
        check(app.sticks.runningLabel() == null) { "asking moved something" }
        compose.runOnUiThread { pilotSide = true }
        waitFor("the pilot's card") { tagged("companion-move-card").isNotEmpty() }
        holdBar("Hold to fly")
        // (the 5 second warning can pass while a slow emulator lifts the finger)
        waitFor("approved by the hold", ms = 10_000) { client.move?.step.let { it == MoveStep.APPROVED || it == MoveStep.MOVING } }
        compose.runOnUiThread { pilotSide = false }
        waitFor("STOP during the move") { tagged("companion-stop-auto").isNotEmpty() }
        check(words("companion-who-flies").contains("The pilot's app is flying")) { "who flies during the move: ${words("companion-who-flies")}" }
        waitFor("moving", ms = 15_000) { client.move?.step == MoveStep.MOVING }
        waitFor("done", ms = 30_000) { client.move?.step == MoveStep.DONE }
        waitFor("nothing running") { app.sticks.runningLabel() == null && tagged("companion-stop-auto").isEmpty() }

        // the next one is stopped from the second phone: never called done
        armAndHover()
        ask(MoveDir.LEFT)
        var no: String? = "not run"
        // a hold made on an older card never flies the request that waits now
        compose.runOnUiThread { no = app.companion.flyMove("an-older-request") }
        check(no != null && app.sticks.runningLabel() == null && app.companion.view.value.move != null) { "a hold on an older card flew or dropped the new request: $no" }
        compose.runOnUiThread { no = app.companion.flyMove(app.companion.view.value.move!!.request.id) }
        check(no == null) { "the move didn't start: $no" }
        waitFor("moving again", ms = 15_000) { client.move?.step == MoveStep.MOVING }
        for (t in listOf("companion-tab-camera", "companion-tab-watch", "companion-tab-assist")) { tap(t); check(tagged("companion-stop-auto").isNotEmpty()) { "no STOP on $t" } }
        shot("guest_6_moving")
        tap("companion-stop-auto")
        waitFor("stopped") { client.move?.step == MoveStep.STOPPED }
        check(app.sticks.runningLabel() == null) { "still running after STOP" }
        waitFor("lockout cleared", ms = 15_000) { var e: String? = "x"; compose.runOnUiThread { e = app.sticks.clearLock() }; e == null }
        leave("approvedDoneAndStopped")
    }

    @Test fun lostLinkEndsTheRequestAndComesBackToWatch() {
        join()
        compose.runOnUiThread { app.companion.setMovesAllowed(true) }
        waitFor("moves allowed") { client.movesAllowed }
        ask(MoveDir.FORWARD)
        compose.runOnUiThread { app.companionClient.breakLinkForTest() }
        waitFor("the pilot's side dropped the request") { host.move == null }
        waitFor("joined again by itself", ms = 30_000) { client.connected && host.peer != null && client.numbersAtMs > 0 }
        waitFor("back on Watch") { tagged("companion-pin").isNotEmpty() }
        check(words("companion-move-lost").contains(MoveStep.UNCONFIRMED.title)) { "the lost request isn't named: ${words("companion-move-lost")}" }
        Thread.sleep(1_500)
        check(host.move == null && app.sticks.runningLabel() == null) { "the request came back by itself after the rejoin" }
        shot("guest_7_back_on_watch")
        leave("lostLinkEndsTheRequestAndComesBackToWatch")
    }
}
