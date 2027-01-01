@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MissionDemo
import com.dronesurvey.core.MissionFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Fluid flight (core/RouteRun.kt) on the demo drone, at the OnePlus Nord / S20 FE size (1080 x 2400 px, 420 dpi): the demo
 * sample with its first two waypoints left bare. The leg sheet reviews one fluid run through waypoints 1 and 2 that stops at 3
 * (hover and photo); holding through on, arm and start flies it, waypoints 1 and 2 are marked done as they're passed, and the
 * drone stops at 3 without having stopped on the way.
 */
@RunWith(AndroidJUnit4::class)
class FluidRunAppTest : DemoAppTestBase() {
    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Waits for [ok]; on a timeout, a shot and the app's own messages go in the failure. */
    private fun waitFor(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        try { compose.waitUntil(ms, ok) } catch (e: Throwable) {
            Ds.shot("fluid_failed")
            val a = Ds.appOrNull()
            throw AssertionError("Waited for $what; mission: ${a?.missions?.message?.value}; sticks: ${a?.sticks?.view?.value?.let { "${it.auth} ${it.message} ${it.armBlock} ${it.legBlock}" }}", e)
        }
    }

    /** No mission, route or scan from an earlier test (they share the phone's storage). */
    private fun clean() {
        listOf("missions", "scan", "autosticks").forEach { Ds.ctx.getSharedPreferences(it, android.content.Context.MODE_PRIVATE).edit().clear().commit() }
        listOf("missions", "scans").forEach { java.io.File(Ds.ctx.filesDir, it).deleteRecursively() }
    }

    @Test fun fluidRunThroughBareWaypoints() {
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        clean()
        try {
            Ds.shell("wm size 1080x2400"); Ds.shell("wm density 420")
            Thread.sleep(2000)
            launch()
            Thread.sleep(6000)
            val app = Ds.app()
            check(app.telemetry.value.flying) { "the demo drone isn't flying" }
            val home = app.telemetry.value.home ?: app.telemetry.value.position ?: LatLon(38.9071, -120.8388)
            // the demo drone circles 400 ft out; park it hovering over the takeoff, 30 m up, so the run starts within a leg's reach
            Ds.withSim { sim ->
                Ds.field(sim, "pos").set(sim, home)
                Ds.field(sim, "height").set(sim, 30.0)
                listOf("velN", "velE", "velD").forEach { Ds.field(sim, it).set(sim, 0.0) }
                sim.holdHere()
            }
            waitFor("the drone to hover over the takeoff") { app.telemetry.value.position?.let { com.dronesurvey.core.Geo.distanceM(it, home) < 2.0 } == true && app.telemetry.value.horizontalSpeedMs < 0.3 }
            val sample = MissionFormat.parse(MissionDemo.sample(home))
            val bare = sample.copy(name = "Fluid run demo", route = sample.route.mapIndexed { i, w -> if (i < 2) w.copy(actions = emptyList()) else w })
            compose.runOnUiThread { app.missions.openText(MissionFormat.write(bare), "Fluid run demo.dsmission") }
            waitFor("the mission to open") { app.missions.open.value?.mission?.name == "Fluid run demo" }

            compose.onNodeWithTag("top-missions").performClick(); walkSettle()
            waitFor("Use as guided route") { hasTag("mission-start") }
            compose.onNodeWithTag("mission-start", useUnmergedTree = true).performClick(); walkSettle(); Thread.sleep(1500)
            compose.onNodeWithTag("route-review", useUnmergedTree = true).performClick(); walkSettle()
            waitFor("the leg sheet") { hasTag("leg-sheet") }
            holdBar("Hold to turn on automated sticks"); walkSettle()
            waitFor("the run review") { hasTag("leg-run") }
            check(has("Fluid run to spot 3", substring = true)) { "the sheet doesn't review the run to spot 3" }
            check(has("Flies through waypoints 1 to 2 without stopping", substring = true)) { "the run note is missing" }
            Ds.shot("fluid_1_run_review")

            waitFor("arming", 15_000) { has("Hold to arm", substring = true) && app.sticks.view.value.armBlock == null }
            Thread.sleep(1500)
            holdBar("Hold to arm"); walkSettle()
            waitFor("the start hold") { has("Hold to start this leg", substring = true) && app.sticks.view.value.legBlock == null }
            holdBar("Hold to start this leg"); walkSettle()

            // flies through 1 and 2, never stopping between them, and stops at 3
            val done = { app.scan.session.value?.done?.keys.orEmpty() }
            var slowest = Double.MAX_VALUE
            var shotFlying = false
            val t0 = System.currentTimeMillis()
            while (1 !in done() && System.currentTimeMillis() - t0 < 120_000) {
                val v = app.telemetry.value.horizontalSpeedMs
                if (0 in done() && v.isFinite()) slowest = minOf(slowest, v)
                if (0 in done() && !shotFlying) { walkSettle(); Ds.shot("fluid_2_flying_through"); shotFlying = true }
                Thread.sleep(200)
            }
            check(0 in done() && 1 in done()) { "waypoints 1 and 2 weren't marked done as they were passed: ${done()}" }
            // waypoint 1's corner turns 135 degrees: it slows to round it but never stops
            check(slowest > 0.25) { "the drone stopped between waypoints 1 and 2 (slowest ${"%.1f".format(slowest)} m/s)" }
            waitFor("the stop at waypoint 3", 60_000) { app.sticks.view.value.auth == com.dronesurvey.core.Authority.ARRIVED || hasTag("leg-result") }
            walkSettle()
            Ds.shot("fluid_3_stopped_at_3")
        } finally {
            runCatching { compose.runOnUiThread { Ds.app().sticks.turnOff(); Ds.app().scan.end(); Ds.app().missions.close() } }
            runCatching { scenario?.close() }; scenario = null
            clean()
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        assertNoProblems("Fluid run")
    }
}
