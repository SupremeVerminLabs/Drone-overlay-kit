package com.dronesurvey.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.fork.QuickView
import com.dronesurvey.core.Authority
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.FailSafe
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MissionAction
import com.dronesurvey.core.MissionActionType
import com.dronesurvey.core.MissionDemo
import com.dronesurvey.core.MissionFormat
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The cockpit under stress, on the demo drone: a reviewed leg and a one-tap mission stopped from the slot in both views, a second
 * finger and a lost link during a hold, and a warning that turns to danger behind the drawer and in Clean. Evidence for the
 * screen and for what reaches the demo drone, NOT for a real one.
 */
@RunWith(AndroidJUnit4::class)
class CockpitSafetyTest : DemoAppTestBase() {
    // ---------------------------------------------------------------- automation

    private fun waitFor(what: String, ms: Long = 15_000, ok: () -> Boolean) {
        if (runCatching { compose.waitUntil(ms) { ok() } }.isFailure) {
            Ds.shot("safety_failed")
            val a = Ds.app(); val v = a.sticks.view.value
            throw AssertionError("Waited for $what; quick ${a.quickStart.view.value}; sticks ${v.auth} ${v.reason} ${v.note} ${v.message} arm: ${v.armBlock} leg: ${v.legBlock}")
        }
    }

    private fun clean() {
        listOf("missions", "scan", "autosticks").forEach { Ds.ctx.getSharedPreferences(it, android.content.Context.MODE_PRIVATE).edit().clear().commit() }
        listOf("missions", "scans").forEach { java.io.File(Ds.ctx.filesDir, it).deleteRecursively() }
    }

    private lateinit var spot1: LatLon

    /** Hovering 40 m short of spot 1 at its height, so a leg there lasts long enough to press things in it. */
    private fun park() {
        Ds.withSim { sim ->
            Ds.field(sim, "pos").set(sim, Geo.destination(spot1, 180.0, 40.0))
            Ds.field(sim, "height").set(sim, 30.0)
            listOf("velN", "velE", "velD").forEach { Ds.field(sim, it).set(sim, 0.0) }
            sim.holdHere()
        }
        waitFor("the drone to hover") { Ds.app().telemetry.value.let { t -> t.horizontalSpeedMs < 0.3 && t.position?.let { Geo.distanceM(it, spot1) in 35.0..45.0 } == true } }
    }

    private fun withMission(test: String, run: (AppState) -> Unit) {
        clean()
        try {
            launch(); Thread.sleep(6000)
            val app = Ds.app()
            val home = app.telemetry.value.home ?: app.telemetry.value.position ?: LatLon(38.9071, -120.8388)
            val sample = MissionFormat.parse(MissionDemo.sample(home))
            // every spot hovers for 2 minutes, so the stop between two legs lasts
            // spot 1 in the middle of the others, so the way in and its braking room stay inside the route's own boundary
            val middle = sample.route[0].position
            val round = listOf(middle) + (1 until sample.route.size).map { Geo.destination(middle, 360.0 * (it - 1) / (sample.route.size - 1), 100.0) }
            val m = sample.copy(name = "Cockpit demo", route = sample.route.mapIndexed { i, w -> w.copy(position = round[i], altM = 30.0, actions = listOf(MissionAction(MissionActionType.HOVER, 120.0))) })
            spot1 = m.route[0].position
            park()
            compose.runOnUiThread { app.missions.openText(MissionFormat.write(m), "Cockpit demo.dsmission") }
            waitFor("the mission to open") { app.missions.open.value?.mission?.name == "Cockpit demo" }
            walkSettle()
            run(app)
        } finally {
            runCatching { compose.runOnUiThread { Ds.app().quickStart.stop(); Ds.app().sticks.turnOff(); Ds.app().scan.end(); Ds.app().missions.close() } }
            runCatching { scenario?.close() }; scenario = null
            clean()
        }
        assertNoProblems(test)
    }

    private fun onUi(what: String, f: () -> String?) { var e: String? = null; compose.runOnUiThread { e = f() }; check(e == null) { "$what was refused: $e" } }

    private fun show(map: Boolean) {
        val (tap, want) = if (map) "pip-map" to "pip-video" else "pip-video" to "pip-map"
        if (!tagUp(want)) { compose.onNodeWithTag(tap).performClick(); waitFor("the other view") { tagUp(want) } }
        walkSettle()
    }

    /** Arms and starts the reviewed leg to spot 1 through the calls its two holds make (FluidRunAppTest holds them by hand). */
    private fun flyLeg(app: AppState) {
        park()
        val s = app.sticks
        if (s.view.value.auth == Authority.LOCKED) { waitFor("the lockout to be clearable") { var e: String? = ""; compose.runOnUiThread { e = s.clearLock() }; e == null } }
        waitFor("arming") { s.view.value.armBlock == null }
        onUi("arming") { s.arm() }
        waitFor("the leg to be startable") { s.view.value.auth == Authority.ARMED && s.view.value.legBlock == null }
        onUi("the leg") { s.startLeg() }
        waitFor("the leg to move") { s.view.value.auth == Authority.TRACK && app.telemetry.value.horizontalSpeedMs > 0.3 }
        walkSettle()
    }

    /** What a stop left behind: the guard's state and reason, nothing flying, spot 1 not counted as done. */
    private fun outcome(app: AppState): List<Any?> {
        waitFor("the sticks to be released") { !app.sticks.view.value.active && !app.sticks.view.value.stopShown }
        waitFor("the drone to hover") { app.telemetry.value.horizontalSpeedMs < 0.3 }
        walkSettle()
        check(!tagUp("stop-automation")) { "the slot still offers a stop after it" }
        // the leg's result sheet comes up by itself
        runCatching { compose.waitUntil(5_000) { tagUp("leg-result") } }
        if (tagUp("leg-result")) closePanel(scenario!!)
        return app.sticks.view.value.let { listOf<Any?>(it.auth, it.reason, Ds.simPhase(), app.scan.session.value?.done?.keys) }
    }

    @Test fun aReviewedLegStopsFromTheSlotInBothViews() = withMission("leg and slot") { app ->
        onUi("the route") { if (app.missions.start()) null else app.missions.message.value ?: "no reason" }
        compose.runOnUiThread { app.sticks.turnOn() }
        show(map = false)
        val at = tagBox("stop-slot")

        // the leg's own bar first: the result the slot has to match
        flyLeg(app)
        compose.onNodeWithTag("leg-stop", useUnmergedTree = true).performClick()
        val bar = outcome(app)
        check(Ds.simPhase() == DemoSim.Phase.STICK_HOLD) { "the bar's Stop left the drone ${Ds.simPhase()}" }

        for (map in listOf(false, true)) {
            val where = if (map) "Survey" else "Camera"
            show(map)
            flyLeg(app)
            check(sameBox(tagBox("stop-slot"), at)) { "$where: the slot moved for the leg: ${tagBox("stop-slot")}, was $at" }
            check(has("Stop leg")) { "$where: the slot doesn't say Stop leg" }
            Ds.shot("safety_leg_${where.lowercase()}")
            compose.onNodeWithTag("stop-automation", useUnmergedTree = true).performClick()
            val got = outcome(app)
            check(got == bar) { "$where: stopped from the slot $got, from the leg's bar $bar" }
        }
    }

    @Test fun aOneTapMissionStopsFromTheSlotBetweenItsLegsInBothViews() = withMission("mission and slot") { app ->
        val at = tagBox("stop-slot")
        for (map in listOf(false, true)) {
            val where = if (map) "Survey" else "Camera"
            park()
            waitFor("centred sticks") { (app.sticks.view.value.pilot.sticks?.maxAbs ?: 0.0) < 0.01 }
            onUi("the mission") { app.quickStart.start() }
            waitFor("the first stop", 120_000) { app.sticks.view.value.auth == Authority.ARRIVED && app.sticks.quickRunning }
            show(map)
            check(app.telemetry.value.horizontalSpeedMs < 0.5) { "$where: the drone isn't at a stop, so this isn't between legs" }
            check(has("Stop mission") && sameBox(tagBox("stop-slot"), at)) { "$where: between legs the slot is ${tagBox("stop-slot")}, was $at, mission named: ${has("Stop mission")}" }
            Ds.shot("safety_between_${where.lowercase()}")
            compose.onNodeWithTag("stop-automation", useUnmergedTree = true).performClick()
            waitFor("the mission to stop", 5_000) { app.quickStart.view.value.phase == QuickView.Phase.STOPPED }
            Thread.sleep(3_000); walkSettle()
            check(!app.sticks.quickRunning && !app.sticks.view.value.active && !tagUp("stop-automation")) { "$where: the mission went on after the slot's stop (${app.sticks.view.value.auth})" }
        }
    }

    // ---------------------------------------------------------------- holds

    private fun frames(n: Int) = repeat(n) { compose.mainClock.advanceTimeByFrame() }   // 16 ms each

    /** Opens Land's hold on a drone high enough to still be coming down when it is looked at, and returns the bar's middle. */
    private fun openLandHold(): Offset {
        Ds.withSim { Ds.field(it, "height").set(it, 60.0) }
        button("Land").performClick()
        compose.waitUntil(5_000) { has("Hold to land", substring = true) }; compose.waitForIdle()
        return compose.onNodeWithText("Hold to land", substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
    }

    /** A point in the middle of the screen that no control covers. */
    private fun emptySpot(): Offset {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val taken = touchTargets().map { it.boundsInRoot.inflate(8f) }
        for (y in listOf(0.3f, 0.4f, 0.5f, 0.25f, 0.6f)) for (x in listOf(0.55f, 0.6f, 0.5f, 0.65f, 0.45f, 0.4f)) {
            val p = Offset(root.width * x, root.height * y)
            if (taken.none { it.contains(p) }) return p
        }
        throw AssertionError("no free spot to put a finger on")
    }

    @Test fun aSecondFingerNeitherHelpsNorFiresAHold() {
        launch()
        val bar = openLandHold(); val elsewhere = emptySpot()
        val pins = Ds.app().kml.spots().size
        compose.mainClock.autoAdvance = false
        try {
            // the second finger takes over on the bar: the first one's time doesn't count for it, and neither does its own
            compose.onRoot().performTouchInput { down(0, bar) }
            frames(30)
            compose.onRoot().performTouchInput { down(1, bar + Offset(40f, 0f)) }
            frames(15)
            compose.onRoot().performTouchInput { up(0) }
            frames(90); Thread.sleep(300)
            check(Ds.simPhase() != DemoSim.Phase.LANDING) { "a second finger finished the first one's hold" }
            compose.onRoot().performTouchInput { up(1) }
            frames(5)

            // a tap elsewhere meanwhile neither fires the hold early nor stops it, and does nothing of its own
            compose.onRoot().performTouchInput { down(0, bar) }
            frames(20)
            compose.onRoot().performTouchInput { down(1, elsewhere) }
            frames(5)
            compose.onRoot().performTouchInput { up(1) }
            frames(30); Thread.sleep(300)
            check(Ds.simPhase() != DemoSim.Phase.LANDING) { "with a second finger down the hold fired before its full second" }
            frames(20)
            val end = System.currentTimeMillis() + 5_000
            while (Ds.simPhase() != DemoSim.Phase.LANDING && System.currentTimeMillis() < end) { frames(1); Thread.sleep(20) }
            check(Ds.simPhase() == DemoSim.Phase.LANDING) { "the first finger's full second didn't land the drone (phase ${Ds.simPhase()})" }
            // still down: once is once
            Ds.withSim { it.perform(FlightAction.CANCEL_LANDING) }
            frames(120); Thread.sleep(300)
            check(Ds.simPhase() != DemoSim.Phase.LANDING) { "the same hold landed the drone twice" }
            runCatching { compose.onRoot().performTouchInput { up(0) } }
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitForIdle()
        check(Ds.app().kml.spots().size == pins) { "the second finger dropped a pin" }
        assertNoProblems("second finger")
    }

    @Test fun losingTheLinkCancelsAHold() {
        launch()
        // the demo's own signal-loss return would look like a command from the hold
        Ds.withSim { it.failSafe = FailSafe.HOVER }
        val bar = openLandHold()
        compose.mainClock.autoAdvance = false
        try {
            compose.onRoot().performTouchInput { down(0, bar) }
            frames(30)
            Ds.demoDrone().demoLoseLink(true)
            // time for the report to reach the screen, without moving the hold's clock
            val end = System.currentTimeMillis() + 5_000
            while (Ds.app().telemetry.value.stateFresh && System.currentTimeMillis() < end) Thread.sleep(50)
            check(!Ds.app().telemetry.value.stateFresh) { "the link didn't drop, so this tests nothing" }
            Thread.sleep(200); frames(5)
            // back before the second would have been up, with the finger still down
            Ds.demoDrone().demoLoseLink(false); Thread.sleep(500)
            frames(150); Thread.sleep(300)
            check(Ds.simPhase() != DemoSim.Phase.LANDING) { "a hold that lost the link still landed the drone" }
            compose.onRoot().performTouchInput { up(0) }
            frames(5)
        } finally { compose.mainClock.autoAdvance = true; Ds.demoDrone().demoLoseLink(false) }
        compose.waitForIdle()
        // a fresh press with the link back works
        check(has("Hold to land", substring = true)) { "the hold closed by itself" }
        if (has("Hold to land", substring = true)) {
            holdBar("Hold to land")
            check(runCatching { compose.waitUntil(10_000) { tagUp("stop-landing") } }.isSuccess) { "a new hold after the link came back didn't land the drone (phase ${Ds.simPhase()})" }
        }
        assertNoProblems("link loss")
    }

    // ---------------------------------------------------------------- a warning that gets worse

    private fun pillSays() = compose.onAllNodesWithTag("warning-pill").fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription).orEmpty()

    /** The battery goes from caution to critical: the pill turns with it, whatever is open, and the slot stays put. */
    private fun worsens(where: String, before: () -> Unit, still: () -> Boolean) {
        Ds.withSim { Ds.field(it, "battery").set(it, 28.0) }
        check(runCatching { compose.waitUntil(10_000) { pillSays().startsWith("Caution") } }.isSuccess) { "$where: no caution at 28%: '${pillSays()}'" }
        before()
        val slot = tagBox("stop-slot")
        Ds.withSim { Ds.field(it, "battery").set(it, 15.0) }
        val end = System.currentTimeMillis() + 10_000
        while ((Ds.app().telemetry.value.batteryPct ?: 100) > 20 && System.currentTimeMillis() < end) Thread.sleep(20)
        val known = System.currentTimeMillis()
        runCatching { compose.waitUntil(10_000) { pillSays().startsWith("Danger") } }
        val took = System.currentTimeMillis() - known
        Ds.log("SAFETY $where: the pill turned to danger $took ms after the app had the reading")
        check(pillSays().startsWith("Danger") && "Battery 15%" in pillSays()) { "$where: at 15% the pill says '${pillSays()}'" }
        // the software-drawn emulator needs up to 3 s for one idle frame on this screen (WoodlandDashTest); nothing here may wait on top
        check(took < 4_000) { "$where: the pill took $took ms to turn to danger" }
        check(still()) { "$where: the warning closed what was open" }
        check(sameBox(tagBox("stop-slot"), slot) && slot != null) { "$where: the stop slot moved: ${tagBox("stop-slot")}, was $slot" }
        val pill = target("$where: pill", banner())
        if (pill != null) {
            checkInsideAndUnclipped(listOf(pill), window(scenario!!), where)
            for (tag in listOf("menu-panel", "stop-slot", "clean-status", "battery-return")) tagBox(tag)?.let { b -> check(!b.overlaps(pill.full)) { "$where: the pill ${pill.full} and $tag $b overlap" } }
        }
        Ds.shot("safety_danger_${where.lowercase().replace(' ', '_')}")
    }

    @Test fun aWarningTurnsToDangerBehindTheDrawer() {
        launch()
        Ds.withSim { it.holdHere() }
        worsens("Drawer open", { openMenuGroups() }) { tagUp("menu-panel") }
        assertNoProblems("danger with the drawer open")
    }

    @Test fun aWarningTurnsToDangerInClean() {
        launch()
        val camera = tagBox("stop-slot")
        compose.runOnUiThread { Ds.app().settings.update { it.copy(videoView = "CLEAN", cleanExplained = true) } }
        compose.waitUntil(5_000) { tagUp("clean-status") }
        try {
            // something to stop, so the slot is there to compare
            worsens("Clean", {
                Ds.withSim { Ds.field(it, "height").set(it, 100.0); it.perform(FlightAction.LAND) }
                compose.waitUntil(10_000) { tagUp("stop-landing") }; compose.waitForIdle()
                check(sameBox(tagBox("stop-slot"), camera)) { "Clean puts the slot at ${tagBox("stop-slot")}, the camera view at $camera" }
            }) { tagUp("clean-status") }
            compose.onNodeWithTag("stop-landing", useUnmergedTree = true).performClick()
            runCatching { compose.waitUntil(5_000) { !Ds.app().telemetry.value.landing } }
            check(!Ds.app().telemetry.value.landing && Ds.simPhase() != DemoSim.Phase.WAIT_CONFIRM) { "under the danger pill the slot didn't stop the landing (phase ${Ds.simPhase()})" }
        } finally { compose.runOnUiThread { Ds.app().settings.update { it.copy(videoView = "STANDARD") } } }
        assertNoProblems("danger in Clean")
    }
}
