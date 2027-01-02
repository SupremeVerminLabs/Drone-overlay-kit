@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.fork.QuickView
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionDemo
import com.dronesurvey.core.MissionFormat
import org.junit.Test
import org.junit.runner.RunWith

/** A mission whose route goes into the ground: the review says so, and neither way of flying it automatically starts. Demo drone only. */
@RunWith(AndroidJUnit4::class)
class RouteGroundAppTest : DemoAppTestBase() {
    private fun clean() {
        listOf("missions", "scan", "autosticks").forEach { Ds.ctx.getSharedPreferences(it, android.content.Context.MODE_PRIVATE).edit().clear().commit() }
        listOf("missions", "scans").forEach { java.io.File(Ds.ctx.filesDir, it).deleteRecursively() }
    }

    private fun <T> onUi(f: () -> T): T { var r: Result<T>? = null; compose.runOnUiThread { r = runCatching(f) }; return r!!.getOrThrow() }

    private fun open(app: AppState, m: Mission) {
        onUi { app.missions.openText(MissionFormat.write(m), "${m.name}.dsmission") }
        compose.waitUntil(10_000) { app.missions.open.value?.mission?.name == m.name }
        walkSettle()
    }

    @Test fun aRouteIntoTheGroundIsRefused() {
        clean()
        try {
            launch()
            Thread.sleep(6000)
            val app = Ds.app()
            val home = app.telemetry.value.home ?: app.telemetry.value.position ?: LatLon(38.9071, -120.8388)
            val sample = MissionFormat.parse(MissionDemo.sample(home))
            fun mission(name: String, hillM: Double) = sample.copy(name = name, takeoff = sample.takeoff.copy(groundM = 500.0),
                // spots 10 m apart: nothing is looked up, so the real ground at the demo place doesn't come into it
                route = sample.route.map { it.copy(position = Geo.destination(home, 0.0, 10.0 * (it.index + 1)), altM = 30.0, groundM = if (it.index == 2) hillM else 500.0) })

            open(app, mission("Flat ground demo", 500.0))
            check(app.missions.open.value?.groundProblem == null) { "flat ground was refused: ${app.missions.open.value?.groundProblem}" }

            open(app, mission("Into the hill demo", 560.0))
            val why = app.missions.open.value?.groundProblem
            check(why != null && "below the ground at spot 3" in why) { "the hill wasn't seen: $why" }

            // with a signal the demo place's real ground differs from this plan's: decide the takeoff, so the review opens either way
            onUi { app.missions.chooseFlyToFirst() }
            openMissions()
            try { compose.waitUntil(10_000) { compose.onAllNodesWithTag("plan-ground", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() } }
            catch (e: Throwable) { Ds.shot("ground_refused_failed"); throw AssertionError("The review doesn't show the refusal; shift ${app.missions.shift.value}, takeoff ${app.missions.takeoff.value}", e) }
            compose.onNodeWithTag("plan-ground", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            Ds.shot("ground_refused_review")

            // one tap: refused before anything starts, and the drone keeps doing what it did
            val flying = app.telemetry.value.flying
            val err = onUi { app.quickStart.start() }
            check(err == why) { "one-tap start said: $err" }
            check(!app.quickStart.view.value.active && app.quickStart.view.value.phase != QuickView.Phase.FLYING) { "one-tap start is running" }
            check(!app.missions.running() && !app.sticks.quickRunning && app.telemetry.value.flying == flying) { "something started" }

            // leg by leg: the route can be guided by hand, but every automated leg is refused
            check(onUi { app.missions.start() }) { "the guided route didn't start: ${app.missions.message.value}" }
            check(app.missions.legBlock() == why) { "a leg would be allowed: ${app.missions.legBlock()}" }
        } finally {
            runCatching { compose.runOnUiThread { Ds.app().quickStart.stop(); Ds.app().sticks.turnOff(); Ds.app().scan.end(); Ds.app().missions.close() } }
            runCatching { scenario?.close() }; scenario = null
            clean()
        }
        assertNoProblems("aRouteIntoTheGroundIsRefused")
    }
}
