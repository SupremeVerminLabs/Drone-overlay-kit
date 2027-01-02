@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.fork.QuickView
import com.dronesurvey.core.Geo
import com.dronesurvey.core.HoldCancel
import com.dronesurvey.core.HoldEvent
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MissionDemo
import com.dronesurvey.core.MissionFormat
import com.dronesurvey.core.MissionStartup
import com.dronesurvey.core.StartupFacts
import com.dronesurvey.core.StartupState
import com.dronesurvey.core.DemoSim
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The persistent start diagnostic (docs/START_DIAGNOSTIC.md) on the demo drone, at 2340 x 1080 px (a Galaxy S22+'s screen).
 * The drone sits on the ground near a mission. A short hold is cancelled and the card says so. Then, with the drone's telemetry
 * changing every sample and two fingers on the Start bar, one full hold makes exactly one start request: DJI's take-off (the
 * demo's), the countdown, virtual sticks confirmed, the approach. Stop ends it, the read-back shows virtual sticks off, and the
 * card's diagnostic says the pilot has the sticks. Demo mode only: no claim about a real drone.
 */
@RunWith(AndroidJUnit4::class)
class StartDiagnosticDemoTest : DemoAppTestBase() {
    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        try { compose.waitUntil(ms, ok) } catch (e: Throwable) {
            Ds.shot("startdiag_failed")
            val a = Ds.appOrNull()
            throw AssertionError("Waited for $what; quick: ${a?.quickStart?.view?.value}; timeline:\n${a?.quickStart?.exportTimeline()}; " +
                "sticks: ${a?.sticks?.view?.value?.let { "${it.auth} ${it.reason} ${it.note} ${it.message} ${it.armBlock}" }}", e)
        }
    }

    private fun clean() {
        listOf("missions", "scan", "autosticks").forEach { Ds.ctx.getSharedPreferences(it, android.content.Context.MODE_PRIVATE).edit().clear().commit() }
        listOf("missions", "scans").forEach { java.io.File(Ds.ctx.filesDir, it).deleteRecursively() }
    }

    private fun lines(text: String) = Ds.app().quickStart.record.value.entries.count { it.text.startsWith(text) }

    @Test fun cancelledHoldThenOneStartUnderFastTelemetryAndTwoFingers() {
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        clean()
        val churn = java.util.concurrent.atomic.AtomicBoolean(true)
        var churner: Thread? = null
        try {
            Ds.shell("wm size 1080x2340"); Ds.shell("wm density 420")
            Thread.sleep(2000)
            launch()
            Thread.sleep(6000)
            val app = Ds.app()
            val home = app.telemetry.value.home ?: app.telemetry.value.position ?: LatLon(38.9071, -120.8388)
            val away = Geo.fromEastNorth(home, 0.0, -150.0)
            Ds.withSim { sim ->
                Ds.field(sim, "pos").set(sim, away)
                Ds.field(sim, "height").set(sim, 0.0)
                listOf("velN", "velE", "velD").forEach { Ds.field(sim, it).set(sim, 0.0) }
                Ds.field(sim, "phase").set(sim, DemoSim.Phase.GROUND)
            }
            waitFor("the drone on the ground") { !app.telemetry.value.flying }
            val sample = MissionFormat.parse(MissionDemo.sample(home))
            val m = sample.copy(name = "Start diagnostic demo", route = sample.route.map { w -> if (w.altM > 100.0) w.copy(altM = 40.0) else w })
            compose.runOnUiThread { app.missions.openText(MissionFormat.write(m), "Start diagnostic demo.dsmission") }
            waitFor("the mission to open") { app.missions.open.value?.mission?.name == "Start diagnostic demo" }
            walkSettle()
            waitFor("the Start mission button") { hasTag("quick-chip") }
            compose.onNodeWithTag("quick-chip", useUnmergedTree = true).performClick(); walkSettle()
            waitFor("the ground card") { has("Hold to take off and start", substring = true) }

            // the telemetry changes every sample from here on (heading and wind), so the card is redrawn all through the holds
            churner = Thread {
                var i = 0
                while (churn.get()) {
                    runCatching { Ds.withSim { sim -> Ds.field(sim, "yaw").set(sim, 80.0 + (i % 20)); sim.windFromDeg = 260.0 + (i % 7) } }
                    i++; Thread.sleep(20)
                }
            }.apply { isDaemon = true; start() }

            // 1. a short hold: cancelled, nothing sent, and the card says so
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithTag("quick-start", useUnmergedTree = true).performTouchInput { down(center) }
                repeat(4) { compose.mainClock.advanceTimeBy(100) }
                compose.onNodeWithTag("quick-start", useUnmergedTree = true).performTouchInput { up() }
                repeat(5) { compose.mainClock.advanceTimeBy(100) }
            } finally { compose.mainClock.autoAdvance = true }
            walkSettle()
            val held = app.quickStart.record.value.hold?.event
            check(held == HoldEvent.Cancelled(HoldCancel.RELEASED_EARLY)) { "the short hold should read as lifted early: $held" }
            check(app.quickStart.record.value.attempt == null) { "a cancelled hold must not reach the runner" }
            waitFor("the diagnostic on the card") { hasTag("start-diag") && has("The hold didn't start it", substring = true) }
            Ds.shot("startdiag_1_hold_cancelled")

            // 2. one full hold with two fingers on the bar, telemetry still changing: exactly one start request
            compose.mainClock.autoAdvance = false
            try {
                val bar = compose.onNodeWithTag("quick-start", useUnmergedTree = true)
                bar.performTouchInput { down(0, center) }
                repeat(3) { compose.mainClock.advanceTimeBy(100) }
                bar.performTouchInput { down(1, centerLeft) }
                repeat(3) { compose.mainClock.advanceTimeBy(100) }
                bar.performTouchInput { up(1) }
                repeat(24) { compose.mainClock.advanceTimeBy(100) }
                // the card closes as the start goes through: lift the last finger through the root
                val lifted = runCatching { compose.onNodeWithTag("quick-start", useUnmergedTree = true).performTouchInput { up(0) } }.isSuccess
                if (!lifted) runCatching { compose.onRoot().performTouchInput { up(0) } }
            } finally { compose.mainClock.autoAdvance = true }
            walkSettle()
            waitFor("the run bar") { hasTag("quick-bar") }
            check(lines("Start request received") == 1) { "one hold must make one start request:\n${app.quickStart.exportTimeline()}" }
            check(lines("Hold accepted") == 1) { "one hold accepted:\n${app.quickStart.exportTimeline()}" }
            check(app.quickStart.record.value.attempt?.number == 1)
            check(lines("Take-off sent to DJI") == 1)

            waitFor("the approach's countdown", 60_000) { lines("Countdown started") == 1 }
            waitFor("virtual sticks confirmed by the drone", 30_000) { app.quickStart.record.value.attempt?.controlConfirmedAtMs != null }
            check(lines("Start request received") == 1) { "still one start request after telemetry kept changing" }
            churn.set(false); churner?.join(2000)

            // 3. Stop: the read-back shows virtual sticks off, then the diagnostic says the pilot has the sticks
            compose.onNodeWithTag("quick-stop", useUnmergedTree = true).performClick(); walkSettle()
            waitFor("the stop") { app.quickStart.view.value.phase == QuickView.Phase.STOPPED }
            waitFor("virtual sticks read back off", 15_000) { app.quickStart.record.value.attempt?.offConfirmedAtMs != null }
            val r = app.quickStart.record.value
            val s = MissionStartup.derive(StartupFacts(missionOpen = true, observation = r.observation, attempt = r.attempt, lastHold = r.hold))
            check(s?.state == StartupState.PILOT_CONTROL && s.pilotHasSticks == true) { "after Stop and the read-back: $s" }
            check(!app.sticks.view.value.active)

            // 4. the card keeps it: OK on the bar, open Start mission again, Details
            compose.onNodeWithTag("quick-ok", useUnmergedTree = true).performClick(); walkSettle()
            waitFor("the Start mission button again", 20_000) { hasTag("quick-chip") }
            compose.onNodeWithTag("quick-chip", useUnmergedTree = true).performClick(); walkSettle()
            waitFor("the last start on the card") { hasTag("start-diag") }
            Ds.shot("startdiag_2_card_after_stop")
            compose.onNodeWithTag("start-diag-details", useUnmergedTree = true).performClick(); walkSettle()
            waitFor("the diagnostic page") { hasTag("start-diag-page") && hasTag("diag-authority") }
            check(has("read back off", substring = true)) { "the page should say the read-back showed virtual sticks off" }
            Ds.shot("startdiag_3_details_2340x1080")
            check(!app.quickStart.exportTimeline().contains(Regex("""\d{1,3}\.\d{4,}"""))) { "the export must carry no coordinates" }
        } finally {
            churn.set(false)
            runCatching { churner?.join(2000) }
            runCatching { compose.runOnUiThread { Ds.app().quickStart.stop(); Ds.app().sticks.turnOff(); Ds.app().scan.end(); Ds.app().missions.close() } }
            runCatching { scenario?.close() }; scenario = null
            clean()
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        assertNoProblems("Start diagnostic")
    }
}
