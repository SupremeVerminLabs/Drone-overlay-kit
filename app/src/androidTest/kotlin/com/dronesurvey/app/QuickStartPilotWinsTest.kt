@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.app.fork.QuickView
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.core.Authority
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MissionAction
import com.dronesurvey.core.MissionActionType
import com.dronesurvey.core.MissionDemo
import com.dronesurvey.core.MissionFormat
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The pilot wins whenever a one-tap mission isn't flying a leg (taking off, getting ready, a stop at a spot): a touched stick,
 * STOP anywhere, leaving the app or switching drones ends it, and it never starts again by itself. Demo drone only. Every spot
 * hovers for 2 minutes, so a stop lasts long enough to press things in it. Pause, return home, the mode switch and late stick
 * reports are core tests (MissionQuickStartTest): the demo remote can't do those.
 */
@RunWith(AndroidJUnit4::class)
class QuickStartPilotWinsTest : DemoAppTestBase() {
    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun tap(tag: String) { compose.onNodeWithTag(tag, useUnmergedTree = true).performClick(); walkSettle() }

    private fun waitFor(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        try { compose.waitUntil(ms, ok) } catch (e: Throwable) {
            Ds.shot("quick_wins_failed")
            val a = Ds.appOrNull()
            throw AssertionError("Waited for $what; quick: ${a?.quickStart?.view?.value}; mission: ${a?.missions?.message?.value}; " +
                "sticks: ${a?.sticks?.view?.value?.let { "${it.auth} ${it.reason} ${it.note} ${it.message} ${it.armBlock}" }}", e)
        }
    }

    private fun clean() {
        listOf("missions", "scan", "autosticks").forEach { Ds.ctx.getSharedPreferences(it, android.content.Context.MODE_PRIVATE).edit().clear().commit() }
        listOf("missions", "scans").forEach { java.io.File(Ds.ctx.filesDir, it).deleteRecursively() }
    }

    /** The demo drone hovers beside a small mission whose spots are all at 30 m and hover for 2 minutes. */
    private fun withMission(test: String, run: (AppState) -> Unit) {
        clean()
        try {
            launch()
            Thread.sleep(6000)
            val app = Ds.app()
            val home = app.telemetry.value.home ?: app.telemetry.value.position ?: LatLon(38.9071, -120.8388)
            val sample = MissionFormat.parse(MissionDemo.sample(home))
            val hover = listOf(MissionAction(MissionActionType.HOVER, 120.0))
            val m = sample.copy(name = "Pilot wins demo", route = sample.route.map { it.copy(altM = 30.0, actions = hover) })
            Ds.withSim { sim ->
                Ds.field(sim, "pos").set(sim, Geo.destination(m.route[0].position, 180.0, 10.0))
                Ds.field(sim, "height").set(sim, 30.0)
                listOf("velN", "velE", "velD").forEach { Ds.field(sim, it).set(sim, 0.0) }
                sim.holdHere()
            }
            waitFor("the drone to hover") { app.telemetry.value.horizontalSpeedMs < 0.3 && (app.telemetry.value.heightM ?: 0.0) > 25.0 }
            compose.runOnUiThread { app.missions.openText(MissionFormat.write(m), "Pilot wins demo.dsmission") }
            waitFor("the mission to open") { app.missions.open.value?.mission?.name == "Pilot wins demo" }
            walkSettle()
            run(app)
        } finally {
            runCatching { compose.runOnUiThread { Ds.app().quickStart.stop(); Ds.app().sticks.turnOff(); Ds.app().scan.end(); Ds.app().missions.close() } }
            runCatching { scenario?.close() }; scenario = null
            clean()
        }
        assertNoProblems(test)
    }

    private fun start(app: AppState, then: () -> Unit = {}) {
        var err: String? = null
        compose.runOnUiThread { err = app.quickStart.start(); then() }
        check(err == null) { "the mission didn't start: $err" }
    }

    /** Started and waiting at its first stop, where nothing moves. */
    private fun toTheStop(app: AppState) {
        // a stick nudged before must be back at its centre
        waitFor("centred sticks") { (app.sticks.view.value.pilot.sticks?.maxAbs ?: 0.0) < 0.01 }
        start(app)
        waitFor("the first stop", 90_000) { app.sticks.view.value.auth == Authority.ARRIVED && app.sticks.quickRunning }
        walkSettle()
    }

    private fun ended(app: AppState, how: String, vararg why: String) {
        waitFor("$how to end the mission", 5_000) { app.quickStart.view.value.phase == QuickView.Phase.STOPPED }
        check(why.any { it in app.quickStart.view.value.line.orEmpty() }) { "$how: the bar says '${app.quickStart.view.value.line}'" }
        Thread.sleep(3_000); compose.waitForIdle()
        check(!app.sticks.quickRunning && !app.sticks.view.value.active) { "$how: it went on by itself: ${app.sticks.view.value.auth}" }
        check(app.sticks.runningLabel() == null) { "$how: the second phone still sees '${app.sticks.runningLabel()}'" }
        check(!app.sticks.view.value.stopShown) { "$how: STOP stays up after the end" }
    }

    /** STOP shows whole; [where] names what else is open. */
    private fun stopWhole(where: String) {
        target("$where: STOP", compose.onNodeWithTag("sticks-stop", useUnmergedTree = true))?.let { checkInsideAndUnclipped(listOf(it), window(scenario!!), where) }
    }

    @Test fun atAStopTheSticksAndStopEndIt() = withMission("atAStopTheSticksAndStopEndIt") { app ->
        toTheStop(app)
        check(app.sticks.runningLabel() != null) { "the second phone sees nothing running at a stop" }
        check(has("The next leg starts by itself", substring = true)) { "STOP doesn't say that the mission goes on" }
        stopWhole("at a stop")
        Ds.shot("quick_wins_1_photo_stop")
        Ds.shell("settings put system font_scale 1.3")
        try {
            Thread.sleep(1500); walkSettle()
            stopWhole("at a stop, font 1.3")
            checkReadable("the mission's line", text("The next leg starts by itself", substring = true), "font 1.3")
            Ds.shot("quick_wins_2_photo_stop_font130")
        } finally { Ds.shell("settings put system font_scale 1.0"); Thread.sleep(1500); walkSettle() }
        compose.runOnUiThread { (app.source.value as DemoDrone).demoNudgeSticks() }
        ended(app, "a stick at a stop", "You moved the sticks")

        toTheStop(app)
        tap("sticks-stop")
        ended(app, "STOP at a stop", "Stopped")

        // between legs nothing moves, but the fixed stop slot still belongs to the mission, and it ends it
        toTheStop(app)
        check(hasTag("stop-automation") && !hasTag("stop-landing") && !hasTag("stop-return")) { "the stop slot doesn't offer to stop the mission between its legs" }
        target("the stop slot", compose.onNodeWithTag("stop-automation", useUnmergedTree = true))?.let { checkInsideAndUnclipped(listOf(it), window(scenario!!), "at a stop") }
        tap("stop-automation")
        ended(app, "the stop slot at a stop", "Stopped")
        check(!hasTag("stop-automation")) { "the stop slot still offers a stop after the mission ended" }

        // with the menu open, and in the Automated sticks panel's own STOP
        toTheStop(app)
        openMenu(MenuCategory.MISSIONS)
        stopWhole("menu open")
        Ds.shot("quick_wins_3_menu_open")
        tap("sticks-stop")
        ended(app, "STOP with the menu open", "Stopped")
        closePanel(scenario!!)

        toTheStop(app)
        openMenu(MenuCategory.MISSIONS)
        compose.onNodeWithTag("menu-sticks", useUnmergedTree = true).performScrollTo().performClick(); walkSettle()
        check(hasTag("sticks-panel")) { "the Automated sticks panel didn't open" }
        stopWhole("Automated sticks panel")
        Ds.shot("quick_wins_4_sticks_panel")
        tap("sticks-stop")
        ended(app, "STOP in the Automated sticks panel", "Stopped")
        closePanel(scenario!!)

        toTheStop(app)
        var stopped = false
        compose.runOnUiThread { stopped = app.sticks.stopAutomated() }
        check(stopped) { "the second phone's Stop says nothing is running" }
        ended(app, "the second phone's Stop", "Stopped")
    }

    /** Each one comes and goes before the next tick could see it, so only the latch or the event itself can end the mission. */
    @Test fun beforeTheFirstLegAndWhenTheAppLeaves() = withMission("beforeTheFirstLegAndWhenTheAppLeaves") { app ->
        start(app) { (app.source.value as DemoDrone).demoNudgeSticks() }
        ended(app, "a stick while getting ready", "You moved the sticks")
        start(app) { app.sticks.stop() }
        // with the checks already passed the first leg's 5-second warning has begun, and that is what STOP cancels
        ended(app, "STOP while getting ready", "Stopped", "Canceled. No motion submitted.")
        start(app) { app.sticks.appLeft(); app.sticks.appBack() }
        ended(app, "leaving the app while getting ready", "left the screen")
        toTheStop(app)
        compose.runOnUiThread { app.sticks.appLeft(); app.sticks.appBack() }
        ended(app, "leaving the app at a stop", "left the screen")

        // from the ground: the take-off itself isn't interrupted, but nothing follows it
        Ds.withSim { sim ->
            Ds.field(sim, "height").set(sim, 0.0)
            listOf("velN", "velE", "velD").forEach { Ds.field(sim, it).set(sim, 0.0) }
            Ds.field(sim, "phase").set(sim, DemoSim.Phase.GROUND)
        }
        waitFor("the drone on the ground") { !app.telemetry.value.flying }
        start(app)
        waitFor("the take-off") { app.telemetry.value.flying }
        compose.runOnUiThread { (app.source.value as DemoDrone).demoNudgeSticks() }
        ended(app, "a stick during take-off", "You moved the sticks")
        check(app.telemetry.value.flying) { "ending the mission interrupted the take-off" }
    }

    @Test fun switchingTheDroneEndsIt() = withMission("switchingTheDroneEndsIt") { app ->
        toTheStop(app)
        compose.runOnUiThread { app.setDemo(false) }
        try { ended(app, "switching demo off at a stop", "Switched between demo and the real drone") }
        finally { compose.runOnUiThread { app.setDemo(true) }; Thread.sleep(1000) }
        check(!app.sticks.quickRunning && !app.sticks.view.value.active) { "it went on after switching back" }
    }
}
