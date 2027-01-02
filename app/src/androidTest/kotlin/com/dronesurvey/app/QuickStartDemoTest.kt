@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.dronesurvey.app.fork.QuickView
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MissionDemo
import com.dronesurvey.core.MissionFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * One-tap mission start (core/MissionQuickStart.kt) on the demo drone, at the OnePlus Nord / S20 FE size (1080 x 2400 px,
 * 420 dpi). The drone sits on the ground 150 m south of a mission, outside its boundary. One tap on Start mission opens the
 * card; one hold takes off, climbs to the transit height, flies across, comes down onto spot 1, takes its photo and goes on to
 * spot 2 with no second hold. Stop on the bar ends it and the drone hovers.
 */
@RunWith(AndroidJUnit4::class)
class QuickStartDemoTest : DemoAppTestBase() {
    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        try { compose.waitUntil(ms, ok) } catch (e: Throwable) {
            Ds.shot("quick_failed")
            val a = Ds.appOrNull()
            throw AssertionError("Waited for $what; quick: ${a?.quickStart?.view?.value}; mission: ${a?.missions?.message?.value}; " +
                "sticks: ${a?.sticks?.view?.value?.let { "${it.auth} ${it.reason} ${it.note} ${it.message} ${it.armBlock}" }}", e)
        }
    }

    private fun clean() {
        listOf("missions", "scan", "autosticks").forEach { Ds.ctx.getSharedPreferences(it, android.content.Context.MODE_PRIVATE).edit().clear().commit() }
        listOf("missions", "scans").forEach { java.io.File(Ds.ctx.filesDir, it).deleteRecursively() }
    }

    @Test fun oneTapStartFromTheGround() {
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        clean()
        try {
            Ds.shell("wm size 1080x2400"); Ds.shell("wm density 420")
            Thread.sleep(2000)
            launch()
            Thread.sleep(6000)
            val app = Ds.app()
            val home = app.telemetry.value.home ?: app.telemetry.value.position ?: LatLon(38.9071, -120.8388)
            val away = Geo.fromEastNorth(home, 0.0, -150.0)
            // hovering 150 m south at 20 m, outside the mission's boundary
            Ds.withSim { sim ->
                Ds.field(sim, "pos").set(sim, away)
                Ds.field(sim, "height").set(sim, 20.0)
                listOf("velN", "velE", "velD").forEach { Ds.field(sim, it).set(sim, 0.0) }
                sim.holdHere()
            }
            waitFor("the drone to hover away from the mission") { app.telemetry.value.position?.let { Geo.distanceM(it, away) < 3.0 } == true && app.telemetry.value.horizontalSpeedMs < 0.3 }
            // the demo sample, with its spot above 400 ft brought down to 40 m so the whole route can be flown
            val sample = MissionFormat.parse(MissionDemo.sample(home))
            val m = sample.copy(name = "Quick start demo", route = sample.route.map { w -> if (w.altM > 100.0) w.copy(altM = 40.0) else w })
            compose.runOnUiThread { app.missions.openText(MissionFormat.write(m), "Quick start demo.dsmission") }
            waitFor("the mission to open") { app.missions.open.value?.mission?.name == "Quick start demo" }
            walkSettle()

            // the Start mission button is on the flight screen, with the distance to the start
            waitFor("the Start mission button") { hasTag("quick-chip") }
            Ds.shot("quick_1_button")
            compose.onNodeWithTag("quick-chip", useUnmergedTree = true).performClick(); walkSettle()
            waitFor("the card") { hasTag("quick-panel") }
            // the numbers' labels are drawn in capitals, so look for their values by tag
            check(hasTag("quick-distance") && hasTag("quick-climb") && hasTag("quick-battery") && has("Hold to start", substring = true)) { "the card in flight is missing its numbers or its hold" }
            Ds.shot("quick_2_card_in_flight")
            compose.onNodeWithTag("quick-review", useUnmergedTree = true).performClick(); walkSettle()
            waitFor("the review's Start mission") { hasTag("mission-quick") }
            Ds.shot("quick_3_review_button")
            compose.onNodeWithTag("mission-quick", useUnmergedTree = true).performClick(); walkSettle()
            waitFor("the card again") { hasTag("quick-panel") }
            compose.runOnUiThread { app.missions.clearMessage() }

            // now on the ground where it was: the card takes off too
            Ds.withSim { sim ->
                Ds.field(sim, "height").set(sim, 0.0)
                listOf("velN", "velE", "velD").forEach { Ds.field(sim, it).set(sim, 0.0) }
                Ds.field(sim, "phase").set(sim, DemoSim.Phase.GROUND)
            }
            waitFor("the drone on the ground") { !app.telemetry.value.flying }
            walkSettle()
            waitFor("the ground card") { has("Hold to take off and start", substring = true) }
            Ds.shot("quick_4_card_on_the_ground")
            holdBar("Hold to take off and start"); walkSettle()

            // takes off, gets ready, then the approach's 5-second warning and the climb
            waitFor("the run bar") { hasTag("quick-bar") }
            waitFor("the approach to start", 60_000) { app.quickStart.view.value.phase == QuickView.Phase.FLYING }
            waitFor("the climb", 30_000) { (app.telemetry.value.heightM ?: 0.0) > 15.0 }
            walkSettle(); Ds.shot("quick_5_climbing")
            // never goes across low: the first 20 m out is flown at or above 30 m
            val t0 = System.currentTimeMillis()
            var lowCross = false
            val done = { app.scan.session.value?.done?.keys.orEmpty() }
            while (0 !in done() && System.currentTimeMillis() - t0 < 180_000) {
                val t = app.telemetry.value
                val p = t.position
                if (p != null && Geo.distanceM(p, away) > 20.0 && Geo.distanceM(p, m.route[0].position) > 20.0 && (t.heightM ?: 0.0) < 30.0) lowCross = true
                // said at once: this check only notes a problem, and the waits below would hide which leg it was
                if (app.quickStart.view.value.phase != QuickView.Phase.FLYING) throw AssertionError("the run ended before spot 1: ${app.quickStart.view.value.line}; ${t.flightMode}, ${t.heightM} m")
                Thread.sleep(200)
            }
            if (0 !in done()) throw AssertionError("spot 1 wasn't done in 3 minutes: ${app.quickStart.view.value}")
            check(0 in done()) { "spot 1's photo wasn't taken on arrival: ${app.quickStart.view.value.line}; ${app.sticks.view.value.auth}" }
            check(!lowCross) { "the drone went across below the transit height" }
            // spot 2 follows by itself, no hold
            waitFor("spot 2, with no second hold", 120_000) { 1 in done() }
            walkSettle(); Ds.shot("quick_6_next_spot")
            check(app.quickStart.view.value.phase == QuickView.Phase.FLYING) { "the run ended: ${app.quickStart.view.value.line}" }

            // Stop ends it at once and the drone hovers
            compose.onNodeWithTag("quick-stop", useUnmergedTree = true).performClick(); walkSettle()
            waitFor("the stop") { app.quickStart.view.value.phase == QuickView.Phase.STOPPED }
            waitFor("the sticks released", 10_000) { !app.sticks.view.value.active }
            walkSettle(); Ds.shot("quick_7_stopped")
        } finally {
            runCatching { compose.runOnUiThread { Ds.app().quickStart.stop(); Ds.app().sticks.turnOff(); Ds.app().scan.end(); Ds.app().missions.close() } }
            runCatching { scenario?.close() }; scenario = null
            clean()
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        assertNoProblems("One-tap start")
    }
}
