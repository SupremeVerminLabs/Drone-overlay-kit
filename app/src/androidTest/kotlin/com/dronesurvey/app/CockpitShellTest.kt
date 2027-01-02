package com.dronesurvey.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.app.ui.setBrightSun
import com.dronesurvey.app.ui.setNightColours
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.HomeBatteryGauge
import com.dronesurvey.core.PadAction
import kotlin.math.abs
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The cockpit layout (docs/COCKPIT.md) in demo mode: the menu drawer, the one fixed stop slot, holds, the map and camera swap,
 * touch targets at three font sizes, the battery with its return threshold, and the warning pill. Screenshots ds_shell_*.png.
 * Evidence for the screen and for what reaches the demo drone, NOT for what a real drone does.
 */
@RunWith(AndroidJUnit4::class)
class CockpitShellTest : DemoAppTestBase() {
    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun full(n: SemanticsNode) = Rect(n.positionInWindow, n.size.toSize())
    private fun rect(tag: String): Rect? = nodes(tag).firstOrNull()?.let(::full)
    private fun dp(px: Float) = px / compose.density.density
    private fun placed(n: SemanticsNode) = generateSequence(n.layoutInfo) { it.parentInfo }.all { it.isPlaced }
    private fun label(n: SemanticsNode) = (n.config.getOrNull(SemanticsProperties.TestTag) ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "unnamed")
    private fun enabled(n: SemanticsNode) = SemanticsActions.OnClick in n.config && SemanticsProperties.Disabled !in n.config

    private fun same(a: Rect?, b: Rect?) = a != null && b != null &&
        abs(a.left - b.left) <= 1f && abs(a.top - b.top) <= 1f && abs(a.right - b.right) <= 1f && abs(a.bottom - b.bottom) <= 1f

    private fun atFont(scale: String, block: () -> Unit) {
        Ds.shell("settings put system font_scale $scale"); Thread.sleep(1500)
        try { block() } finally {
            runCatching { scenario?.close() }; scenario = null
            Ds.shell("settings put system font_scale 1.0"); Thread.sleep(1000)
        }
    }

    // ---------------------------------------------------------------- the drawer

    @Test fun nineGroupsInADrawerThatLeavesThePictureClear() {
        val s = launch()
        val reticle = window(s).center.x
        openMenuGroups()
        Ds.shot("shell_03_drawer")
        val drawer = target("drawer", compose.onNodeWithTag("menu-panel"))!!
        val usable = rect("flight-overlays")!!
        val share = drawer.full.width / usable.width
        Ds.log("SHELL drawer ${dp(drawer.full.width)} dp of ${dp(usable.width)} usable = ${"%.3f".format(share)}")
        check(share <= 0.42f) { "the drawer takes ${"%.1f".format(share * 100)}% of the usable width, over 42%" }
        check(drawer.full.left > reticle) { "the drawer (from x ${drawer.full.left}) covers the reticle at $reticle" }
        val groups = MenuCategory.entries.mapNotNull { target(it.label, compose.onNodeWithTag(it.tag)) }
        check(groups.size == 9) { "${groups.size} groups in the drawer, not nine" }
        checkInsideAndUnclipped(groups, drawer.full, "nine groups")
        checkNoOverlap(groups, "nine groups")
        checkNothingScrolls("the nine groups")
        // it stays between the status strip and the telemetry strip, off everything that stops or commands the drone
        val keep = listOfNotNull(target("stop slot", compose.onNodeWithTag("stop-slot", useUnmergedTree = true)), target("view selector", compose.onNodeWithTag("view-selector")),
            target("Close", compose.onNodeWithTag("top-menu")), target("battery", battery()), target("Land", button("Land")), target("Return home", button("Return home")))
        for (k in keep) check(!k.full.overlaps(drawer.full)) { "the drawer ${drawer.full} covers ${k.name} ${k.full}" }
        for (c in MenuCategory.entries) {
            openMenu(c)
            val rows = compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("menu-panel"))).fetchSemanticsNodes().filter { label(it) != "menu-back" }
            check(rows.isNotEmpty() && tagUp("menu-back")) { "${c.label} doesn't open its tools with a way back" }
            if (c == MenuCategory.MISSIONS) Ds.shot("shell_04_group")
        }
        // closed and opened again, it is where it was left
        closeMenu()
        compose.onNodeWithTag("top-menu").performClick(); walkSettle()
        check(tagUp("menu-back") && has(MenuCategory.entries.last().label)) { "the drawer forgot its last page" }
        closeMenu()
        assertNoProblems("drawer")
    }

    /** What the drawer lies over takes no input: gone from the tree, or not clickable, and a real touch there does nothing to the camera. */
    @Test fun cameraControlsUnderTheDrawerTakeNoInput() {
        val s = launch()
        Ds.withSim { it.cameraMode = CameraMode.VIDEO }
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Start recording")).fetchSemanticsNodes().isNotEmpty() }
        val shutter = full(desc("Start recording").fetchSemanticsNode()).center
        openAdjust()
        openMenuGroups()
        for (tag in listOf("tilt-scale", "zoom-now", "camera-exposure", "camera-settings", "zoom-bar", "rail-adjust"))
            check(nodes(tag).none { placed(it) && enabled(it) }) { "$tag still takes taps under the open drawer" }
        for (d in listOf("Start recording", "Video mode, tap for photo", "Tilt camera up", "Level the camera", "Tilt camera down", "Point camera straight down", "Zoom 4x"))
            check(compose.onAllNodes(hasContentDescription(d, substring = true)).fetchSemanticsNodes().none { placed(it) && enabled(it) }) { "'$d' still takes taps under the open drawer" }
        val before = Ds.app().telemetry.value
        val loc = windowOnScreen(s)
        Ds.shell("input tap ${(loc[0] + shutter.x).toInt()} ${(loc[1] + shutter.y).toInt()}")
        Thread.sleep(1000); compose.waitForIdle()
        val after = Ds.app().telemetry.value
        check(!after.recording && after.cameraMode == before.cameraMode && after.gimbalPitchDeg == before.gimbalPitchDeg) { "a touch on the drawer where the shutter was reached the camera" }
        closeMenu()
        check(nodes("zoom-now").any { enabled(it) } && compose.onAllNodes(hasContentDescription("Start recording")).fetchSemanticsNodes().any { enabled(it) }) { "the camera controls didn't come back" }
        assertNoProblems("under the drawer")
    }

    // ---------------------------------------------------------------- the stop slot

    private val slotTags = listOf("stop-landing", "stop-return", "stop-automation")

    private fun inSlot() = compose.onAllNodes(hasTestTag("stop-slot") or hasAnyAncestor(hasTestTag("stop-slot")), useUnmergedTree = true).fetchSemanticsNodes()

    private fun slotIdle(where: String) {
        check(nodes("stop-slot").isNotEmpty()) { "$where: no stop slot" }
        check(inSlot().none { SemanticsActions.OnClick in it.config }) { "$where: the stop slot can be tapped with nothing to stop" }
        check(slotTags.none { tagUp(it) }) { "$where: the idle stop slot names an operation" }
    }

    /** The slot is where and as big as [at], whole, and offers [tag] and no other way to stop. */
    private fun slotActive(tag: String, at: Rect?, where: String) {
        check(same(rect("stop-slot"), at)) { "$where: the stop slot moved or changed size: ${rect("stop-slot")}, was $at" }
        check(slotTags.filter { tagUp(it) } == listOf(tag)) { "$where: the slot offers ${slotTags.filter { tagUp(it) }}, not just $tag" }
        target("$where: $tag", compose.onNodeWithTag(tag, useUnmergedTree = true))?.let { t ->
            checkInsideAndUnclipped(listOf(t), window(scenario!!), where)
            check(dp(t.full.width) >= 47.5f && dp(t.full.height) >= 47.5f) { "$where: $tag is ${dp(t.full.width)} x ${dp(t.full.height)} dp" }
        }
        check(inSlot().count { enabled(it) } == 1) { "$where: ${inSlot().count { enabled(it) }} things to tap in the stop slot" }
    }

    /** A landing started on the simulation itself, for the cases about where the slot is; the way in by hand is the next test. */
    private fun startLanding() {
        val e = Ds.withSim { s ->
            // high enough that it is still on its way down when the slot is pressed
            Ds.field(s, "height").set(s, 60.0)
            s.perform(FlightAction.LAND)
        }
        check(e == null) { "the demo drone wouldn't land: $e" }
        compose.waitUntil(10_000) { tagUp("stop-landing") }; compose.waitForIdle()
    }

    /** What the demo drone does after a cancel: it hovers, then goes back to its circle by itself. Waiting for a landing confirm isn't one of them. */
    private val flyingOn = setOf(DemoSim.Phase.HOVER, DemoSim.Phase.CLIMB_OUT, DemoSim.Phase.CIRCLE)

    /** One tap, and the landing is really over. */
    private fun stopsTheLanding(where: String, clean: Boolean = false) {
        compose.onNodeWithTag("stop-landing", useUnmergedTree = true).performClick()
        runCatching { compose.waitUntil(5_000) { !Ds.app().telemetry.value.landing && !tagUp("stop-landing") } }
        check(Ds.simPhase() in flyingOn) { "$where: one tap on the stop slot left the drone ${Ds.simPhase()}" }
        compose.waitForIdle()
        // Clean shows the slot only while there is something to stop
        if (clean) check(nodes("stop-slot").isEmpty()) { "$where, after: an idle stop slot is on the clean picture" } else slotIdle("$where, after")
    }

    @Test fun stopSlotKeepsItsPlaceWhateverIsOpen() {
        launch()
        compose.waitForIdle()
        slotIdle("nothing running")
        val at = rect("stop-slot")
        check(at != null && dp(at.width) >= 47.5f && dp(at.height) >= 47.5f) { "the idle slot is $at" }

        startLanding(); slotActive("stop-landing", at, "landing"); Ds.shot("shell_09_cancel_landing")
        stopsTheLanding("landing")

        startLanding(); openMenuGroups(); slotActive("stop-landing", at, "drawer open")
        stopsTheLanding("drawer open")
        openMenu(MenuCategory.SETTINGS); slotIdle("a group open")
        closeMenu()

        startLanding(); openAdjust(); slotActive("stop-landing", at, "adjust flyout open")
        stopsTheLanding("adjust flyout open")
        closeAdjust()

        startLanding(); openWarningsIfAny(); slotActive("stop-landing", at, "warning list open")
        stopsTheLanding("warning list open")
        closeWarnings()

        compose.onNodeWithTag("pip-map").performClick(); compose.waitUntil(10_000) { tagUp("pip-video") }
        slotIdle("the map")
        startLanding(); slotActive("stop-landing", at, "the map")
        stopsTheLanding("the map")
        compose.onNodeWithTag("pip-video").performClick(); compose.waitUntil(10_000) { tagUp("pip-map") }

        // Clean keeps the same place for it
        compose.runOnUiThread { Ds.app().settings.update { it.copy(videoView = "CLEAN", cleanExplained = true) } }
        compose.waitUntil(5_000) { tagUp("clean-status") }
        startLanding(); slotActive("stop-landing", at, "Clean")
        stopsTheLanding("Clean", clean = true)
        compose.runOnUiThread { Ds.app().settings.update { it.copy(videoView = "STANDARD") } }
        assertNoProblems("stop slot")
    }

    private fun openWarningsIfAny() { if (warningUp()) openWarnings() else Ds.log("SHELL no warning up, so the list wasn't opened over the landing") }

    /** The photo flash is over the picture only: the slot takes a tap while it fades. */
    @Test fun stopSlotWorksDuringThePhotoFlash() {
        launch()
        Ds.withSim { it.cameraMode = CameraMode.PHOTO }
        compose.waitUntil(5_000) { Ds.app().telemetry.value.cameraMode == CameraMode.PHOTO }
        compose.waitForIdle()
        val at = rect("stop-slot")
        val photos = Ds.app().survey.records.value.size
        startLanding()
        compose.mainClock.autoAdvance = false
        try {
            // the same path as the shutter key
            check(Ds.app().gamepad.tryEmit(PadAction.SHUTTER)) { "the shutter press wasn't taken" }
            val end = System.currentTimeMillis() + 5_000
            while (Ds.app().survey.records.value.size == photos && System.currentTimeMillis() < end) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(20) }
            check(Ds.app().survey.records.value.size > photos) { "no photo was taken, so there was no flash to test" }
            // the flash fades over 350 ms of this clock: two frames in, it is at its brightest
            repeat(2) { compose.mainClock.advanceTimeByFrame() }
            slotActive("stop-landing", at, "photo flash")
            compose.onNodeWithTag("stop-landing", useUnmergedTree = true).performClick()
            repeat(4) { compose.mainClock.advanceTimeByFrame() }
            check(Ds.simPhase() in flyingOn) { "a tap during the flash left the drone ${Ds.simPhase()}" }
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitForIdle()
        assertNoProblems("photo flash")
    }

    /** By hand all the way: the hold starts it, the slot names it, one tap ends it, and nothing else shows a way to stop. */
    @Test fun landingAndReturnStartWithAHoldAndEndWithOneTap() {
        launch()
        Ds.withSim { Ds.field(it, "height").set(it, 60.0) }
        slotIdle("before"); val at = rect("stop-slot")

        button("Land").performClick()
        compose.waitUntil(5_000) { has("Hold to land", substring = true) }
        check(Ds.simPhase() != DemoSim.Phase.LANDING) { "a tap on Land started the landing without the hold" }
        slotIdle("the Land hold is open")
        holdBar("Hold to land")
        check(runCatching { compose.waitUntil(10_000) { tagUp("stop-landing") } }.isSuccess) { "no Cancel landing after the hold (phase ${Ds.simPhase()})" }
        slotActive("stop-landing", at, "landing by hand")
        check(has("Cancel landing")) { "the slot doesn't say Cancel landing" }
        stopsTheLanding("landing by hand")

        button("Return home").performClick()
        compose.waitUntil(5_000) { has("Hold to return home", substring = true) }
        holdBar("Hold to return home")
        check(runCatching { compose.waitUntil(10_000) { tagUp("stop-return") } }.isSuccess) { "no Cancel return after the hold (phase ${Ds.simPhase()})" }
        slotActive("stop-return", at, "returning by hand")
        check(has("Cancel return")) { "the slot doesn't say Cancel return" }
        Ds.shot("shell_10_cancel_return")
        compose.onNodeWithTag("stop-return", useUnmergedTree = true).performClick()
        runCatching { compose.waitUntil(5_000) { !Ds.app().telemetry.value.goingHome && !tagUp("stop-return") } }
        check(Ds.simPhase() in flyingOn) { "one tap on Cancel return left the drone ${Ds.simPhase()}" }
        slotIdle("after the return")
        assertNoProblems("landing and return")
    }

    // ---------------------------------------------------------------- holds
    // HoldBarTest has the bar's own rules on a hand-driven clock (976-992 ms, slide off, system cancel, eligibility), and
    // AcceptanceTest in core the exact 999 ms. These are the same rules with the whole flight screen round the bar.

    private fun pressReturnBar() {
        button("Return home").performClick()
        compose.waitUntil(5_000) { has("Hold to return home", substring = true) }; compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Hold to return home", substring = true, useUnmergedTree = true).performTouchInput { down(center) }
    }

    @Test fun aShortHoldSendsNothingAndAFullOneSendsOnce() {
        launch()
        try {
            pressReturnBar()
            repeat(60) { compose.mainClock.advanceTimeByFrame() }   // 960 ms; a 61st frame plus the press frame could reach the second
            compose.onRoot().performTouchInput { up() }
            compose.mainClock.advanceTimeBy(3_000); Thread.sleep(500)
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitForIdle()
        check(!Ds.simPhase().name.startsWith("RTH")) { "a hold let go just before a second sent the return (phase ${Ds.simPhase()})" }
        check(!tagUp("stop-return")) { "the slot offers Cancel return after a short hold" }

        // a full hold, kept down long after it fired: one return, and the same finger can't start another once it is cancelled
        try {
            compose.mainClock.autoAdvance = false
            compose.onNodeWithText("Hold to return home", substring = true, useUnmergedTree = true).performTouchInput { down(center) }
            repeat(15) { compose.mainClock.advanceTimeBy(100) }
            val end = System.currentTimeMillis() + 5_000
            while (!Ds.app().telemetry.value.goingHome && System.currentTimeMillis() < end) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(20) }
            check(Ds.app().telemetry.value.goingHome) { "a full hold didn't start the return" }
            Ds.withSim { it.perform(FlightAction.CANCEL_RETURN_HOME) }
            repeat(30) { compose.mainClock.advanceTimeBy(100) }; Thread.sleep(500)
            check(!Ds.simPhase().name.startsWith("RTH")) { "the same press sent the return a second time" }
            runCatching { compose.onRoot().performTouchInput { up() } }
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitForIdle()
        assertNoProblems("hold length")
    }

    @Test fun leavingTheAppCancelsAHold() {
        val s = launch()
        try {
            pressReturnBar()
            repeat(30) { compose.mainClock.advanceTimeByFrame() }
            s.moveToState(Lifecycle.State.CREATED); Thread.sleep(1_500)
            s.moveToState(Lifecycle.State.RESUMED); Thread.sleep(500)
        } finally { compose.mainClock.autoAdvance = true }
        compose.waitUntil(15_000) { has("DEMO") }
        compose.mainClock.advanceTimeBy(3_000); compose.waitForIdle(); Thread.sleep(500)
        runCatching { compose.onRoot().performTouchInput { up() } }
        compose.waitForIdle()
        check(!Ds.simPhase().name.startsWith("RTH")) { "a hold begun before leaving the app sent the return (phase ${Ds.simPhase()})" }
        assertNoProblems("hold and background")
    }

    // ---------------------------------------------------------------- the two views

    /** Ten swaps: the same map view and the same picture layer stay alive, and the drone and its camera are told nothing. */
    @Test fun swappingTheViewsTenTimesKeepsBothAndSendsNothing() {
        val s = launch()
        // hovering, so nothing but a command could change what is compared
        Ds.withSim { it.holdHere() }
        compose.waitUntil(5_000) { Ds.app().telemetry.value.horizontalSpeedMs < 0.3 }
        var map: org.maplibre.android.maps.MapView? = null
        compose.waitUntil(20_000) { s.onActivity { map = Mk.findMapView(it.window.decorView) }; map != null }
        val picture = nodes("photo-flash").single().id
        fun state() = Ds.app().telemetry.value.let { listOf(Ds.simPhase(), it.cameraMode, it.recording, it.shootingTimed, it.gimbalPitchDeg, it.goingHome, it.landing) } +
            Ds.demoDrone().camera.value.let { listOf(it.zoom.request, it.zoom.pending, it.values) }
        val before = state()
        repeat(10) { i ->
            val (tag, other) = if (i % 2 == 0) "pip-map" to "pip-video" else "pip-video" to "pip-map"
            compose.onNodeWithTag(tag).performClick()
            check(runCatching { compose.waitUntil(10_000) { tagUp(other) && !tagUp(tag) } }.isSuccess) { "swap ${i + 1} didn't change the view" }
            compose.waitForIdle()
            var now: org.maplibre.android.maps.MapView? = null
            s.onActivity { now = Mk.findMapView(it.window.decorView) }
            check(now === map) { "swap ${i + 1} built a new map" }
            check(nodes("photo-flash").singleOrNull()?.id == picture) { "swap ${i + 1} built a new picture layer" }
        }
        check(state() == before) { "swapping the views changed the drone or its camera: $before -> ${state()}" }
        // the same through the view selector
        pickView("view-map"); check(tagUp("pip-video")) { "the selector's map row didn't open the map" }
        pickView("video-view-STANDARD"); check(tagUp("pip-map")) { "the selector's camera row didn't open the camera" }
        check(state() == before) { "the view selector changed the drone or its camera" }
        assertNoProblems("ten swaps")
    }

    // ---------------------------------------------------------------- touch targets

    /**
     * Everything that takes a tap is at least 48 x 48 dp and lies over nothing else that does. Left out: layers as big as the
     * picture (Clean's way back, the picture itself), and rows a scrolling list has cut at its edge.
     */
    private fun checkTargets(where: String) {
        val win = window(scenario!!)
        val all = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { placed(it) && !it.boundsInWindow.isEmpty }
            .filter { it.size.width * it.size.height < win.width * win.height * 0.35f }
        check(all.size >= 6) { "$where: only ${all.size} touch targets found" }
        for (n in all) {
            val r = full(n); val vis = n.boundsInWindow
            if (insideScroller(n) && (vis.height < r.height - 1.5f || vis.width < r.width - 1.5f)) continue
            check(dp(r.width) >= 47.5f && dp(r.height) >= 47.5f) { "$where: '${label(n)}' is ${"%.1f".format(dp(r.width))} x ${"%.1f".format(dp(r.height))} dp, under 48 x 48" }
        }
        fun related(a: SemanticsNode, b: SemanticsNode) = generateSequence(a.parent) { it.parent }.any { it.id == b.id } || generateSequence(b.parent) { it.parent }.any { it.id == a.id }
        for (i in all.indices) for (j in i + 1 until all.size) {
            val a = all[i].boundsInWindow; val b = all[j].boundsInWindow
            val x = a.intersect(b)
            if (x.width > 1.5f && x.height > 1.5f && !related(all[i], all[j])) check(false) { "$where: '${label(all[i])}' $a and '${label(all[j])}' $b overlap" }
        }
    }

    private fun targetsAt(scale: String) = atFont(scale) {
        launch(); compose.waitForIdle(); Thread.sleep(800)
        val t = scale.replace('.', '_')
        checkTargets("camera, font $scale"); checkNoTextCutVertically("camera, font $scale")
        if (scale != "1.0") Ds.shot("shell_font${t}_camera")
        openMenuGroups()
        checkTargets("drawer, font $scale"); checkNoTextCutVertically("drawer, font $scale")
        if (scale != "1.0") Ds.shot("shell_font${t}_drawer")
        // whatever the drawer gives up at a large font, it never lies over the stop slot or the flight actions
        val drawer = rect("menu-panel")
        for (k in listOfNotNull(target("stop slot", compose.onNodeWithTag("stop-slot", useUnmergedTree = true)), target("Land", button("Land")), target("Return home", button("Return home"))))
            check(drawer != null && !drawer.overlaps(k.full)) { "font $scale: the drawer $drawer covers ${k.name} ${k.full}" }
        closeMenu()
        openAdjust(); checkTargets("adjust flyout, font $scale"); closeAdjust()
        compose.onNodeWithTag("pip-map").performClick(); compose.waitUntil(10_000) { tagUp("pip-video") }; walkSettle()
        checkTargets("survey, font $scale"); checkNoTextCutVertically("survey, font $scale")
        assertNoProblems("touch targets at font $scale")
    }

    @Test fun touchTargetsAtFont1_0() = targetsAt("1.0")
    @Test fun touchTargetsAtFont1_3() = targetsAt("1.3")
    @Test fun touchTargetsAtFont2_0() = targetsAt("2.0")

    // ---------------------------------------------------------------- battery, return, warnings

    /** The pack and the charge to start home at are one reading, whole, in every view in the air. */
    private fun batteryAndReturn(where: String) {
        val app = Ds.app()
        val pack = target("$where: battery", battery())
        val at = target("$where: return threshold", compose.onNodeWithTag("return-at", useUnmergedTree = true))
        checkInsideAndUnclipped(listOfNotNull(pack, at), window(scenario!!), where)
        checkReadable("battery", battery(), where); checkReadable("return threshold", compose.onNodeWithTag("return-at", useUnmergedTree = true), where)
        val shown = nodes("return-at").firstOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
        val home = HomeBatteryGauge.of(app.telemetry.value, app.windAloft.value, System.currentTimeMillis())
        val want = home?.let { it.neededPct + it.sparePct }
        val got = Regex("""(\d+)%""").find(shown)?.groupValues?.get(1)?.toInt()
        // the drone moves between the two looks, so a couple of percent either way is the same reading
        check(if (want == null) got == null else got != null && abs(got - want) <= 2) { "$where: the strip says '$shown', the estimate is $want%" }
    }

    @Test fun batteryAndReturnThresholdInEveryView() {
        launch()
        Ds.withSim { it.holdHere() }
        compose.waitUntil(10_000) { tagUp("return-at") }; compose.waitForIdle()
        batteryAndReturn("camera")
        openMenuGroups(); batteryAndReturn("camera with the drawer open"); closeMenu()
        pickView("view-map"); batteryAndReturn("survey")
        pickView("video-view-STANDARD")
        compose.runOnUiThread { Ds.app().settings.update { it.copy(videoView = "CLEAN", cleanExplained = true) } }
        compose.waitUntil(5_000) { tagUp("clean-status") }; compose.waitForIdle()
        batteryAndReturn("Clean")
        compose.runOnUiThread { Ds.app().settings.update { it.copy(videoView = "STANDARD") } }
        // near or under the threshold the two figures still belong together
        Ds.withSim { s -> Ds.field(s, "battery").set(s, 20.0) }
        compose.waitUntil(10_000) { (Ds.app().telemetry.value.batteryPct ?: 100) <= 20 }; compose.waitForIdle()
        batteryAndReturn("camera at 20%")
        assertNoProblems("battery and return")
    }

    @Test fun warningPillOpensTheListAndMovesNothing() {
        val s = launch()
        Ds.withSim { it.holdHere() }
        compose.waitForIdle()
        val land = full(button("Land").fetchSemanticsNode())
        landingRequestWithTwoWarnings()
        val win = window(s)
        val pill = target("warning pill", banner())
        if (pill != null) {
            checkInsideAndUnclipped(listOf(pill), win, "pill")
            check(dp(pill.full.height) in 47.5f..60f && pill.full.width < win.width * 0.75f) { "the warning is ${dp(pill.full.width)} x ${dp(pill.full.height)} dp, not a pill" }
            val others = railTargets() + listOfNotNull(target("Menu", compose.onNodeWithTag("top-menu")), target("tilt reading", compose.onNodeWithTag("tilt-scale")))
            for (o in others) check(!o.full.overlaps(pill.full)) { "the pill ${pill.full} covers ${o.name} ${o.full}" }
        }
        check(same(full(button("Land").fetchSemanticsNode()), land)) { "the flight actions moved when a warning came up" }
        check(!tagUp("warning-list") && !tagUp("warning-row-accept") && !tagUp("warning-accept")) { "a warning can be accepted without opening the list" }
        openWarnings()
        check(has("Warnings (2)") && nodes("warning-row").size == 2) { "the list doesn't show both warnings" }
        check(nodes("warning-row-accept").size == 2) { "the list doesn't offer Accept for each warning" }
        checkNoOverlap(railTargets() + listOfNotNull(target("warning list", compose.onNodeWithTag("warning-list"))), "warning list")
        Ds.shot("shell_08_warning_list")
        closeWarnings()
        check(warningUp()) { "closing the list took the warnings away" }
        assertNoProblems("warning pill")
    }

    // ---------------------------------------------------------------- pictures

    @Test fun picturesOfEveryView() {
        launch()
        Thread.sleep(2000); compose.waitForIdle()
        Ds.shot("shell_01_camera")
        openAdjust(); Ds.shot("shell_05_adjust"); closeAdjust()
        compose.onNodeWithTag("view-selector").performClick(); walkSettle()
        check(tagUp("view-choices")) { "the view selector didn't open its list" }
        for (row in listOf("video-view-STANDARD", "video-view-SURVEY", "video-view-CLEAN", "video-view-SVS", "view-map")) check(tagUp(row)) { "the list of views has no $row" }
        Ds.shot("shell_06_view_choices")
        compose.onNodeWithTag("view-map").performClick(); compose.waitUntil(10_000) { tagUp("pip-video") }
        check(!tagUp("view-choices")) { "the list of views stayed open after a pick" }
        Thread.sleep(5000); compose.waitForIdle()   // map tiles
        Ds.shot("shell_02_survey")
        pickView("video-view-STANDARD")
        compose.runOnUiThread { Ds.app().settings.update { it.copy(videoView = "CLEAN", cleanExplained = true) } }
        compose.waitUntil(5_000) { tagUp("clean-status") }; walkSettle()
        Ds.shot("shell_07_clean")
        compose.runOnUiThread { Ds.app().settings.update { it.copy(videoView = "STANDARD") } }
        val app = Ds.app()
        try {
            for ((name, on) in listOf<Pair<String, () -> Unit>>("contrast" to { setBrightSun(app, true) }, "night" to { setNightColours(app, true) })) {
                compose.runOnUiThread { on() }; walkSettle()
                Ds.shot("shell_${name}_camera"); checkNoTextCutVertically("$name, camera")
                openMenuGroups(); Ds.shot("shell_${name}_drawer"); checkNoTextCutVertically("$name, drawer")
                closeMenu()
            }
        } finally { compose.runOnUiThread { setNightColours(app, false); setBrightSun(app, false) } }
        assertNoProblems("pictures")
    }
}
