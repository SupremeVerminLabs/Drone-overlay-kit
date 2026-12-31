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

    @Test fun fluidRunThroughBareWaypoints() {
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        Ds.ctx.getSharedPreferences("autosticks", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        try {
            Ds.shell("wm size 1080x2400"); Ds.shell("wm density 420")
            Thread.sleep(2000)
            launch()
            Thread.sleep(6000)
            val app = Ds.app()
            check(app.telemetry.value.flying) { "the demo drone isn't flying" }
            val home = app.telemetry.value.home ?: app.telemetry.value.position ?: LatLon(38.9071, -120.8388)
            val sample = MissionFormat.parse(MissionDemo.sample(home))
            val bare = sample.copy(name = "Fluid run demo", route = sample.route.mapIndexed { i, w -> if (i < 2) w.copy(actions = emptyList()) else w })
            compose.runOnUiThread { app.missions.openText(MissionFormat.write(bare), "Fluid run demo.dsmission") }
            compose.waitUntil(10_000) { app.missions.open.value?.mission?.name == "Fluid run demo" }

            compose.onNodeWithTag("top-missions").performClick(); walkSettle()
            compose.waitUntil(8_000) { hasTag("mission-start") }
            compose.onNodeWithTag("mission-start", useUnmergedTree = true).performClick(); walkSettle(); Thread.sleep(1500)
            compose.onNodeWithTag("route-review", useUnmergedTree = true).performClick(); walkSettle()
            compose.waitUntil(5_000) { hasTag("leg-sheet") }
            holdBar("Hold to turn on automated sticks"); walkSettle()
            compose.waitUntil(10_000) { hasTag("leg-run") }
            check(has("Fluid run to spot 3", substring = true)) { "the sheet doesn't review the run to spot 3" }
            check(has("Flies through waypoints 1 to 2 without stopping", substring = true)) { "the run note is missing" }
            Ds.shot("fluid_1_run_review")

            compose.waitUntil(15_000) { has("Hold to arm", substring = true) && app.sticks.view.value.armBlock == null }
            Thread.sleep(1500)
            holdBar("Hold to arm"); walkSettle()
            compose.waitUntil(10_000) { has("Hold to start this leg", substring = true) && app.sticks.view.value.legBlock == null }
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
            check(slowest > 0.5) { "the drone nearly stopped between waypoints 1 and 2 (slowest ${"%.1f".format(slowest)} m/s)" }
            compose.waitUntil(60_000) { app.sticks.view.value.auth == com.dronesurvey.core.Authority.ARRIVED || hasTag("leg-result") }
            walkSettle()
            Ds.shot("fluid_3_stopped_at_3")
        } finally {
            runCatching { compose.runOnUiThread { Ds.app().sticks.turnOff(); Ds.app().scan.end(); Ds.app().missions.close() } }
            runCatching { scenario?.close() }; scenario = null
            Ds.ctx.getSharedPreferences("autosticks", android.content.Context.MODE_PRIVATE).edit().clear().commit()
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        assertNoProblems("Fluid run")
    }
}
