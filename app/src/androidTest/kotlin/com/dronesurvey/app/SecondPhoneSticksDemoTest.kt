package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.Authority
import com.dronesurvey.core.CompanionFrame
import com.dronesurvey.core.CompanionWire
import com.dronesurvey.core.Motion
import com.dronesurvey.core.PairInfo
import com.dronesurvey.core.RemoteSticks
import com.dronesurvey.core.StickPositions
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Second phone sticks (core/RemoteSticks.kt), demo drone only. Part 1: a scripted second phone (a plain socket speaking the
 * companion protocol) asks for the sticks; the pilot holds to hand them over on the main screen; the drone flies forward on its
 * stick frames; then frames thin out and control goes back at once. Part 2: the app's own second phone screen asks, flies
 * and gives the sticks back. Nothing here talks to a real drone or crosses real Wi-Fi.
 */
@RunWith(AndroidJUnit4::class)
class SecondPhoneSticksDemoTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun waitFor(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }.onFailure { Ds.shot("sps_failed"); throw AssertionError("timed out: $what", it) }
    }

    /** A second phone without a screen: hello, then stick frames every 100 ms; [every] > 1 drops frames to weaken the link. */
    private class FakeSecond(pair: PairInfo) {
        // the link is TLS pinned to the main phone's key (docs/COMPANION.md, "Security")
        private val s = com.dronesurvey.app.companion.LinkTls.client(Socket().apply { connect(InetSocketAddress(pair.addresses.first(), pair.port), 3_000); tcpNoDelay = true },
            pair.addresses.first(), pair.port, pair.fp).first
        private val out = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
        @Volatile var sticks = StickPositions.CENTRE
        @Volatile var every = 1
        @Volatile var running = true
        private var seq = 0L

        init {
            CompanionWire.write(out, CompanionWire.msg("hello", "code" to pair.code, "name" to "Test phone", "version" to "test", "live" to 0))
            val input = DataInputStream(BufferedInputStream(s.getInputStream()))
            thread(isDaemon = true) { runCatching { while (running) { val f = CompanionWire.read(input) ?: break; if (f is CompanionFrame.Json && f.type == "ping") send(CompanionWire.msg("pong", "echo" to f.msg["ms"])) } } }
        }
        fun send(f: CompanionFrame.Json) = runCatching { CompanionWire.write(out, f) }
        fun ask() {
            send(CompanionWire.msg("rsticks_ask"))
            thread(isDaemon = true) {
                while (running) {
                    val n = ++seq
                    if (n % every == 0L) send(RemoteSticks.frameMsg(n, System.currentTimeMillis(), sticks))
                    Thread.sleep(RemoteSticks.SEND_MS)
                }
            }
        }
        fun close() { running = false; send(CompanionWire.msg("bye", "why" to "test")); runCatching { s.close() } }
    }

    /** Arms automated sticks (the demo drone stops circling and hovers), so the hand-over's start checks see a hover. */
    private fun armAndHover(app: AppState) {
        waitFor("armed", ms = 20_000) { var e: String? = "x"; compose.runOnUiThread { e = if (app.sticks.view.value.auth == Authority.ARMED) null else app.sticks.arm() }; e == null }
        waitFor("hovering", ms = 10_000) { app.telemetry.value.horizontalSpeedMs < 0.5 }
    }

    @org.junit.After fun forgetSticks() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("autosticks", android.content.Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun handOverFlyAndHandBack() {
        launch()
        val app = Ds.app()
        compose.runOnUiThread { app.sticks.turnOn(); app.companion.start() }
        waitFor("sharing with an address") { app.companion.view.value.pair?.addresses?.isNotEmpty() == true }
        val pair = app.companion.view.value.pair!!
        compose.runOnUiThread { app.companion.setSticksAllowed(true) }

        // ---- part 1: a scripted second phone ----
        val fake = FakeSecond(pair)
        waitFor("joined") { app.companion.view.value.peer != null }
        armAndHover(app)
        fake.ask()
        waitFor("the ask reached the pilot") { app.companion.view.value.sticksAskAt != null }
        compose.onNodeWithTag("companion-chip", useUnmergedTree = true).performClick()
        waitFor("the hand-over card") { tagged("companion-sticks-card").isNotEmpty() }
        waitFor("the stick link judged good", ms = 6_000) { (app.sticks.view.value.remotePct ?: 0) >= RemoteSticks.HANDBACK_PCT }
        compose.waitForIdle(); Thread.sleep(800)
        Ds.shot("sps_1_main_card")
        holdBar("Hold to hand over")
        waitFor("tracking the second phone's sticks", ms = 15_000) { app.sticks.view.value.let { it.auth == Authority.TRACK && it.motion is Motion.Remote } }
        fake.sticks = StickPositions(rightY = 1.0)
        waitFor("flying forward on the frames", ms = 8_000) { (app.sticks.view.value.lastSubmitted?.forwardMs ?: 0.0) > 0.5 }
        compose.waitForIdle(); Thread.sleep(1200)
        Ds.shot("sps_2_main_flying")

        // two in three frames lost: well under 85 %, control goes back at once and nothing more is sent
        fake.every = 3
        waitFor("handed back on a weak link", ms = 6_000) { app.sticks.view.value.auth.let { it == Authority.CANCELING || it == Authority.LOCKED } }
        val r = app.sticks.view.value.reason.orEmpty()
        check(r.contains("Second phone link")) { "handback reason: $r" }
        check(app.sticks.view.value.locksSinceLanding == 0) { "a weak second phone link counted as a fault" }
        compose.waitForIdle(); Thread.sleep(1200)
        Ds.shot("sps_3_main_handed_back")
        fake.close()
        waitFor("the scripted phone left") { app.companion.view.value.peer == null }
        waitFor("lockout cleared", ms = 15_000) { var e: String? = "x"; compose.runOnUiThread { e = app.sticks.clearLock() }; e == null && app.sticks.view.value.auth == Authority.DISARMED }

        // ---- part 2: the app's own second phone screen ----
        compose.runOnUiThread { app.companionClient.connect(PairInfo.fromQr(pair.toQr())!!) }
        waitFor("joined again") { app.companionClient.view.value.connected && app.companion.view.value.peer != null }
        waitFor("the Sticks button") { app.companionClient.view.value.sticks.allowed && tagged("companion-sticks-ask").isNotEmpty() }
        compose.waitForIdle(); Thread.sleep(1500)
        Ds.shot("sps_4_second_watching")
        armAndHover(app)
        compose.onNodeWithTag("companion-sticks-ask", useUnmergedTree = true).performClick()
        waitFor("the pad shows") { tagged("companion-stick-right").isNotEmpty() }
        waitFor("pilot's hold accepted", ms = 10_000) { var e: String? = "x"; compose.runOnUiThread { e = app.companion.giveSticks() }; e == null }
        waitFor("live on the second phone", ms = 15_000) { app.companionClient.view.value.sticks.state == "live" }
        compose.runOnUiThread { app.companionClient.padSticks(StickPositions(leftX = 0.6, rightY = 0.8)) }
        waitFor("the second phone's sticks fly", ms = 8_000) { (app.sticks.view.value.lastSubmitted?.forwardMs ?: 0.0) > 0.5 }
        compose.waitForIdle(); Thread.sleep(1500)
        Ds.shot("sps_5_second_flying")
        compose.onNodeWithTag("companion-sticks-give-back", useUnmergedTree = true).performClick()
        waitFor("given back") { !app.sticks.remoteRunning && app.companionClient.view.value.sticks.state == "off" }
        compose.waitForIdle(); Thread.sleep(1200)
        Ds.shot("sps_6_second_gave_back")
        // giving back leaves the usual lockout; clear it so no saved latch reaches the next test's app
        waitFor("lockout cleared after giving back", ms = 15_000) { var e: String? = "x"; compose.runOnUiThread { e = app.sticks.clearLock() }; e == null && app.sticks.view.value.auth == Authority.DISARMED }
        compose.runOnUiThread { app.sticks.turnOff() }

        compose.runOnUiThread { app.companionClient.leave() }
        waitFor("left") { app.companion.view.value.peer == null }
        compose.runOnUiThread { app.companion.stop() }
        assertNoProblems("SecondPhoneSticksDemoTest")
    }
}
