package com.dronesurvey.app

import android.Manifest
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.Telemetry
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Astra pack 02 layout and demo tests U01 to U04, D01 and part of P02, on the whole app in demo mode on the CI emulator
 * (1170 x 540 px at 240 dpi = 780 x 360 dp). The demo drone is put into states by reflection on its simulation
 * (test code only). Evidence for the screen's layout and the demo's isolation, not for anything that talks to a drone.
 */
@RunWith(AndroidJUnit4::class)
class AcceptanceUiTest {
    private val compose = createEmptyComposeRule()
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(compose)

    private var scenario: ActivityScenario<MainActivity>? = null
    /** Problems found in one test, reported together so one CI run shows all of them. */
    private val problems = mutableListOf<String>()

    @Before fun fresh() { Ds.resetApp() }

    @After fun tidy() {
        runCatching { scenario?.close() }
        Ds.resetApp()   // so DemoModeTest (or the next test) builds its own AppState from its own seeded settings
    }

    // ---------------------------------------------------------------- helpers

    private fun check(ok: Boolean, msg: () -> String) { if (!ok) { val m = msg(); problems += m; Ds.log("PROBLEM: $m") } }
    // one line, because the CI log shows only the first lines of a failure message
    private fun assertNoProblems(test: String) = assertTrue("$test found ${problems.size} problem(s): " + problems.joinToString("  ||  "), problems.isEmpty())

    private fun launch(sun: Boolean = false): ActivityScenario<MainActivity> {
        Ds.seed(demo = true, sun = sun)
        val s = ActivityScenario.launch(MainActivity::class.java)
        scenario = s
        compose.waitUntil(30_000) { Ds.appOrNull()?.source?.value is DemoDrone && has("DEMO") }
        compose.waitForIdle()
        return s
    }

    private fun has(text: String, substring: Boolean = false) =
        compose.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun dumpTree() = runCatching { compose.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).printToLog(Ds.TAG) }

    /** The demo drone waits for the landing confirm, far from home, so the banner shows the landing warning "+1 more". */
    private fun landingRequestWithTwoWarnings() {
        Ds.demoWaitingForLandingConfirm(farM = 1000.0)
        compose.waitUntil(15_000) { has("Confirm landing") && has("+1 more", substring = true) }
        compose.waitForIdle()
    }

    private fun holdBar(bar: String) {
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText(bar, substring = true, useUnmergedTree = true).performTouchInput { down(center) }
            repeat(30) { compose.mainClock.advanceTimeBy(100) }
            // the bar usually closes as the command fires; then lift the finger through the root, which holds the same
            // gesture, so the next press doesn't fail with "a gesture is already in progress"
            val lifted = runCatching { compose.onNodeWithText(bar, substring = true, useUnmergedTree = true).performTouchInput { up() } }.isSuccess
            if (!lifted) runCatching { compose.onRoot().performTouchInput { up() } }.onFailure { Ds.log("could not lift the finger: ${it.message}") }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun window(s: ActivityScenario<MainActivity>): Rect {
        var r = Rect.Zero
        s.onActivity { a -> val d = a.window.decorView; r = Rect(0f, 0f, d.width.toFloat(), d.height.toFloat()) }
        return r
    }

    private fun windowOnScreen(s: ActivityScenario<MainActivity>): IntArray {
        val loc = IntArray(2)
        s.onActivity { a -> a.window.decorView.getLocationOnScreen(loc) }
        return loc
    }

    /** A safety target: its full (unclipped) rectangle and the part actually visible, both in window pixels. */
    private class Target(val name: String, val full: Rect, val visible: Rect)

    private fun target(name: String, i: SemanticsNodeInteraction): Target? {
        val n = runCatching { i.fetchSemanticsNode() }.getOrElse { check(false) { "$name: not on screen (${it.message?.lineSequence()?.firstOrNull()})" }; return null }
        check(runCatching { i.assertIsDisplayed() }.isSuccess) { "$name: exists but is not displayed" }
        return Target(name, Rect(n.positionInWindow, n.size.toSize()), n.boundsInWindow)
    }

    private fun text(t: String, substring: Boolean = false) = compose.onNodeWithText(t, substring = substring, useUnmergedTree = true)
    private fun button(t: String) = compose.onNodeWithText(t)          // merged tree: the whole clickable button
    private fun desc(d: String) = compose.onNode(hasContentDescription(d))

    /** The battery pill's value: the leftmost "NN%" text (the link pill, also "NN%", sits to its right). */
    private fun battery(): SemanticsNodeInteraction {
        val m = SemanticsMatcher("text like 95%") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { Regex("""^\d+%$""").matches(it.text) } == true }
        val nodes = compose.onAllNodes(m, useUnmergedTree = true)
        val list = nodes.fetchSemanticsNodes()
        check(list.isNotEmpty()) { "battery: no percentage on screen" }
        val i = list.indices.minByOrNull { list[it].positionInWindow.x } ?: 0
        return nodes[i]
    }

    private fun banner() = compose.onNode(hasText("waiting just above the ground", substring = true))

    private fun checkInsideAndUnclipped(ts: List<Target>, win: Rect, where: String) {
        for (t in ts) {
            check(t.full.left >= win.left - 1 && t.full.top >= win.top - 1 && t.full.right <= win.right + 1 && t.full.bottom <= win.bottom + 1) {
                "$where: ${t.name} ${t.full} is not fully inside the window $win"
            }
            check(abs(t.visible.width - t.full.width) <= 1.5f && abs(t.visible.height - t.full.height) <= 1.5f) {
                "$where: ${t.name} is clipped: visible ${t.visible}, full ${t.full}"
            }
        }
    }

    private fun checkNoOverlap(ts: List<Target>, where: String) {
        for (a in ts.indices) for (b in a + 1 until ts.size) {
            val x = ts[a]; val y = ts[b]
            check(!x.full.overlaps(y.full)) { "$where: ${x.name} ${x.full} overlaps ${y.name} ${y.full}" }
        }
    }

    /** The label is shown in full: non-zero size, not ellipsized, not overflowing its box. */
    private fun checkReadable(name: String, i: SemanticsNodeInteraction, where: String) {
        val n = runCatching { i.fetchSemanticsNode() }.getOrElse { check(false) { "$where: label $name not found" }; return }
        check(n.size.width > 0 && n.size.height > 0) { "$where: label $name has zero size ${n.size}" }
        val results = mutableListOf<TextLayoutResult>()
        compose.runOnIdle { n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results) }
        val r = results.firstOrNull() ?: run { check(false) { "$where: label $name has no text layout" }; return }
        // ellipsized ("Confirm land…"), lines past maxLines (clipped), or a one-line label wider than its box. Not
        // hasVisualOverflow: a label in a sideways-scrolling row is laid out with unbounded width and would always "overflow".
        val ellipsized = (0 until r.lineCount).any { r.isLineEllipsized(it) }
        val needs = r.multiParagraph.intrinsics.maxIntrinsicWidth
        val tooWide = r.lineCount == 1 && needs > r.size.width + 1f
        check(!ellipsized && !r.didOverflowHeight && !tooWide) {
            "$where: label '$name' is cut off (ellipsized=$ellipsized, extra lines hidden=${r.didOverflowHeight}, shown ${r.size.width} px wide, needs ${"%.0f".format(needs)} px)"
        }
    }

    /**
     * Every text on screen that a parent cuts off at the top or bottom (letters sliced through). Sideways clipping is left
     * out on purpose: the status pills scroll sideways by design.
     */
    private fun checkNoTextCutVertically(where: String) {
        val texts = compose.onAllNodes(SemanticsMatcher("any text") { it.config.getOrNull(SemanticsProperties.Text) != null }, useUnmergedTree = true).fetchSemanticsNodes()
        for (n in texts) {
            val full = Rect(n.positionInWindow, n.size.toSize()); val vis = n.boundsInWindow
            if (vis.width <= 0f || vis.height <= 0f) continue   // scrolled out of sight sideways
            if (vis.height < full.height - 1.5f) {
                val label = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "?"
                check(false) { "$where: text '$label' is cut off at the top/bottom (shows ${vis.height.toInt()} of ${full.height.toInt()} px)" }
            }
        }
    }

    /** The flight targets that must stay visible: battery, landing action, Land, Return home. */
    private fun railTargets(): List<Target> = listOfNotNull(
        target("battery", battery()),
        target("Confirm landing button", button("Confirm landing")),
        target("Land button", button("Land")),
        target("Return home button", button("Return home")),
    )

    private fun holdTargets(verb: String): List<Target> = listOfNotNull(
        target("hold bar ($verb)", text("Hold to $verb", substring = true)),
        target("Cancel", text("Cancel")),
    )

    private fun rotation(s: ActivityScenario<MainActivity>): Int { var r = -1; s.onActivity { r = it.display?.rotation ?: -1 }; return r }

    private fun rotate(s: ActivityScenario<MainActivity>, orientation: Int) {
        val want = if (orientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE) Surface.ROTATION_270 else Surface.ROTATION_90
        s.onActivity { it.requestedOrientation = orientation }
        val t0 = System.currentTimeMillis()
        while (rotation(s) != want && System.currentTimeMillis() - t0 < 15_000) Thread.sleep(200)
        check(rotation(s) == want) { "rotation: asked for ${if (want == Surface.ROTATION_270) "reverse landscape" else "landscape"}, display is at rotation ${rotation(s)}" }
        Thread.sleep(1500)
        compose.waitForIdle()
    }

    // ---------------------------------------------------------------- U01

    @Test fun u01_expandedWarningsWithLandingRequestAt780x360() {
        val s = launch()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val wDp = (root.right - root.left).value; val hDp = (root.bottom - root.top).value
        Ds.log("U01 screen ${wDp}x$hDp dp")
        check(abs(wDp - 780f) <= 2f && abs(hDp - 360f) <= 2f) { "U01 needs a 780x360 dp window; this one is ${wDp}x$hDp dp" }

        landingRequestWithTwoWarnings()
        compose.onNode(hasText("+1 more", substring = true)).performClick()
        compose.waitUntil(5_000) { has("Warnings (2)") }
        compose.waitForIdle()
        Ds.shot("u01_1_expanded_warnings")
        val win = window(s)
        val expanded = railTargets() + listOfNotNull(target("warning list title", text("Warnings (2)")))
        checkInsideAndUnclipped(expanded, win, "U01 expanded list")
        checkNoOverlap(expanded, "U01 expanded list")
        checkReadable("battery", battery(), "U01")
        checkReadable("Confirm landing", text("Confirm landing"), "U01")
        checkNoTextCutVertically("U01 expanded list")

        // open the landing confirm from the rail while the list is open: the hold footer must be there and work
        button("Confirm landing").performClick()
        compose.waitUntil(5_000) { has("Hold to confirm landing", substring = true) }
        compose.waitForIdle()
        Ds.shot("u01_2_confirm_landing_panel")
        val withHold = railTargets() + holdTargets("confirm landing")
        checkInsideAndUnclipped(withHold, win, "U01 confirm panel")
        checkNoOverlap(withHold, "U01 confirm panel")
        holdBar("Hold to confirm landing")
        runCatching { compose.waitUntil(10_000) { Ds.simPhase() in setOf(DemoSim.Phase.TOUCHDOWN, DemoSim.Phase.GROUND) } }
        check(Ds.simPhase() in setOf(DemoSim.Phase.TOUCHDOWN, DemoSim.Phase.GROUND)) { "U01: holding the footer bar did not confirm the landing (demo phase ${Ds.simPhase()})" }
        Ds.shot("u01_3_after_hold")
        if (problems.isNotEmpty()) dumpTree()
        assertNoProblems("U01")
    }

    // ---------------------------------------------------------------- U02

    @Test fun u02_bothLandscapeRotationsWithCutout() {
        // On this emulator a cutout overlay only takes effect when the display is set up again (a screen size change),
        // and the cutout then stays until the next one. So: note the CI's forced size, and after each overlay change set
        // that same size again, then check the cutout really appeared, and really went away afterwards.
        val size = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val density = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        Ds.log("U02 forced size $size, density $density")
        val baseline = rootWidthDp()
        val listing = Ds.shell("cmd overlay list")
        val overlays = Regex("""com\.android\.internal\.display\.cutout\.emulation\.\w+""").findAll(listing).map { it.value }.distinct().toList()
        Ds.log("U02 cutout overlays on this image: $overlays")
        val chosen = listOf("hole", "tall", "corner").mapNotNull { k -> overlays.firstOrNull { it.endsWith(".$k") } }.take(2)
        check(chosen.isNotEmpty()) { "U02: this emulator image has no cutout overlay; both rotations were tested without a cutout" }
        val cases: List<String?> = chosen.ifEmpty { listOf(null) }
        for (ov in cases) {
            try {
                if (ov != null) enableCutout(ov, size, density)
                runRotationCase(ov)
            } finally {
                runCatching { scenario?.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE } }
                runCatching { scenario?.close() }; scenario = null
                Ds.resetApp()
                if (ov != null) disableCutout(ov, size, density)
            }
        }
        val after = rootWidthDp()
        check(abs(after - baseline) < 1f) { "U02 cleanup: the app's window is $after dp wide after the cutout cases, $baseline dp before" }
        assertNoProblems("U02")
    }

    /** Opens the app once and returns its window width in dp. */
    private fun rootWidthDp(): Float {
        launch()
        val r = compose.onRoot().getUnclippedBoundsInRoot()
        runCatching { scenario?.close() }; scenario = null
        Ds.resetApp()
        return (r.right - r.left).value
    }

    private fun defaultDisplay(): Display = Ds.ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

    private fun overlayOn(ov: String) = Ds.shell("cmd overlay list").lines().any { it.contains("[x]") && it.contains(ov) }

    /** Sets the display up again at the same forced size and density, so the current cutout overlay is applied. */
    private fun reapplyDisplay(size: String?, density: String?) {
        Ds.shell("wm size reset")
        if (size != null) Ds.shell("wm size $size")
        if (density != null) Ds.shell("wm density $density")
    }

    private fun waitFor(ms: Long, ok: () -> Boolean): Boolean {
        val t0 = System.currentTimeMillis()
        while (!ok() && System.currentTimeMillis() - t0 < ms) Thread.sleep(250)
        return ok()
    }

    private fun enableCutout(ov: String, size: String?, density: String?) {
        Ds.shell("cmd overlay enable-exclusive --category $ov")
        if (!overlayOn(ov)) Ds.shell("cmd overlay enable $ov")
        check(waitFor(10_000) { overlayOn(ov) }) { "U02 $ov: the overlay would not turn on" }
        Thread.sleep(2000)
        var got = false
        for (attempt in 1..2) {
            reapplyDisplay(size, density)
            if (waitFor(10_000) { defaultDisplay().cutout != null }) { got = true; break }
        }
        Ds.log("U02 $ov: display cutout = ${defaultDisplay().cutout?.boundingRects}")
        check(got) { "U02 $ov: the overlay is on but the display reports no cutout, so this case tests nothing" }
        Thread.sleep(1500)
    }

    private fun disableCutout(ov: String, size: String?, density: String?) {
        Ds.shell("cmd overlay disable $ov")
        waitFor(10_000) { !overlayOn(ov) }
        Thread.sleep(2000)
        var gone = false
        for (attempt in 1..3) {
            reapplyDisplay(size, density)
            if (waitFor(10_000) { defaultDisplay().cutout == null }) { gone = true; break }
        }
        check(gone) { "U02 $ov cleanup: the display still reports a cutout ${defaultDisplay().cutout?.boundingRects} after turning the overlay off" }
        Thread.sleep(1500)
    }

    private fun runRotationCase(ov: String?) {
        val s = launch()
        landingRequestWithTwoWarnings()
        button("Confirm landing").performClick()
        compose.waitUntil(5_000) { has("Hold to confirm landing", substring = true) }
        val label = ov?.substringAfterLast('.') ?: "nocutout"
        for ((orientation, name) in listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to "landscape", ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE to "reverse")) {
            rotate(s, orientation)
            val where = "U02 $label $name"
            val win = window(s)
            val loc = windowOnScreen(s)
            // cutout rectangles on the screen: from the display, and from the window's insets moved to screen coordinates
            val cutouts = mutableListOf<Rect>()
            s.onActivity { a ->
                a.display?.cutout?.boundingRects?.forEach { r -> cutouts += Rect(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat()) }
                a.window.decorView.rootWindowInsets?.displayCutout?.boundingRects?.forEach { r ->
                    cutouts += Rect((r.left + loc[0]).toFloat(), (r.top + loc[1]).toFloat(), (r.right + loc[0]).toFloat(), (r.bottom + loc[1]).toFloat())
                }
            }
            Ds.log("$where: window ${win.width}x${win.height} at ${loc[0]},${loc[1]} on screen; cutouts $cutouts")
            if (ov != null) check(cutouts.isNotEmpty()) { "$where: no cutout reported in this rotation" }
            val ts = railTargets() + holdTargets("confirm landing") + listOfNotNull(target("warning banner", banner()))
            checkInsideAndUnclipped(ts, win, where)
            checkNoOverlap(ts.filter { it.name != "warning banner" }, where)
            for (t in ts) {
                val onScreen = t.full.translate(loc[0].toFloat(), loc[1].toFloat())
                for (c in cutouts) check(!onScreen.overlaps(c)) { "$where: ${t.name} $onScreen is under the camera cutout $c" }
            }
            Ds.shot("u02_${label}_$name")
        }
    }

    // ---------------------------------------------------------------- U03

    @Test fun u03_largeFontAndBrightSun() {
        Ds.shell("settings put system font_scale 1.3")
        try {
            Thread.sleep(1500)
            val s = launch(sun = true)
            var scale = 0f
            s.onActivity { scale = it.resources.configuration.fontScale }
            Ds.log("U03 font scale in the activity: $scale")
            check(abs(scale - 1.3f) < 0.01f) { "U03: the activity runs at font scale $scale, not 1.3, so this test didn't test large text" }
            check(Ds.app().settings.settings.value.brightSun) { "U03: bright-sun setting is not on" }
            landingRequestWithTwoWarnings()
            Ds.shot("u03_1_large_font_bright_sun")
            val win = window(s)
            val rail = railTargets()
            checkInsideAndUnclipped(rail, win, "U03")
            checkNoOverlap(rail, "U03")
            checkReadable("battery", battery(), "U03")
            for (l in listOf("Confirm landing", "Land", "Return home", "DANGER")) checkReadable(l, text(l), "U03")
            checkNoTextCutVertically("U03")

            button("Confirm landing").performClick()
            compose.waitUntil(5_000) { has("Hold to confirm landing", substring = true) }
            compose.waitForIdle()
            Ds.shot("u03_2_confirm_panel")
            val all = railTargets() + holdTargets("confirm landing")
            checkInsideAndUnclipped(all, win, "U03 confirm panel")
            checkNoOverlap(all, "U03 confirm panel")
            checkReadable("hold bar label", text("Hold to confirm landing", substring = true), "U03 confirm panel")
            checkReadable("Cancel", text("Cancel"), "U03 confirm panel")
            checkNoTextCutVertically("U03 confirm panel")
            if (problems.isNotEmpty()) dumpTree()
        } finally {
            runCatching { scenario?.close() }; scenario = null
            Ds.shell("settings put system font_scale 1.0")
            Thread.sleep(1000)
        }
        assertNoProblems("U03")
    }

    // ---------------------------------------------------------------- U04

    @Test fun u04_insetWithMapVideoSwapAndWarningBanner() {
        val s = launch()
        landingRequestWithTwoWarnings()
        val win = window(s)
        fun controls() = railTargets() + listOfNotNull(
            target("warning banner", banner()),
            target("Tilt camera up", desc("Tilt camera up")),
            target("Point camera straight down", desc("Point camera straight down")),
            target("shutter", desc("Start recording")),
            target("Menu", button("Menu")),
            target("telemetry strip (HEIGHT)", text("HEIGHT")),
        )
        for ((tag, where) in listOf("pip-map" to "U04 video main, map inset", "pip-video" to "U04 map main, video inset")) {
            if (tag == "pip-video") {
                compose.onNodeWithTag("pip-map").performClick()
                compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("pip-video")).fetchSemanticsNodes().isNotEmpty() }
                Thread.sleep(3000)   // map tiles
                compose.waitForIdle()
                check(compose.onAllNodes(hasTestTag("pip-map")).fetchSemanticsNodes().isEmpty()) { "$where: the map inset is still there after the swap" }
            }
            Ds.shot(if (tag == "pip-map") "u04_1_video_main" else "u04_2_map_main")
            val inset = target("inset ($tag)", compose.onNodeWithTag(tag)) ?: continue
            val others = controls()
            checkInsideAndUnclipped(listOf(inset) + others, win, where)
            for (o in others) check(!inset.full.overlaps(o.full)) { "$where: the inset ${inset.full} overlaps ${o.name} ${o.full}" }
        }
        if (problems.isNotEmpty()) dumpTree()
        assertNoProblems("U04")
    }

    // ---------------------------------------------------------------- D01

    @Test fun d01_demoCommandsGoToTheDemoDroneOnly() {
        val djiBefore = DjiDrone.telemetry.value
        val djiStatus = DjiDrone.status.value
        check(djiBefore == Telemetry()) { "D01: DjiDrone reports a link on the emulator before the test: $djiBefore" }
        launch()
        val demo = Ds.demoDrone()
        check(Ds.app().source.value !== DjiDrone) { "D01: the screen's drone is DjiDrone with demo on" }
        compose.waitUntil(10_000) { has("Return home") }
        button("Return home").performClick()
        compose.waitUntil(5_000) { has("Hold to return home", substring = true) }
        check(has("Demo mode: this goes to the pretend drone only.")) { "D01: the confirm panel doesn't say the command goes to the pretend drone" }
        Ds.shot("d01_1_confirm")
        holdBar("Hold to return home")
        runCatching { compose.waitUntil(10_000) { has("Stop return home") } }
        check(has("Stop return home")) { "D01: the demo drone did not answer Return home" }
        check(Ds.simPhase().name.startsWith("RTH")) { "D01: demo phase is ${Ds.simPhase()}, not return home" }
        check(Ds.app().source.value === demo) { "D01: the screen's drone changed during the command" }
        check(DjiDrone.telemetry.value == djiBefore) { "D01: DjiDrone's state changed: ${DjiDrone.telemetry.value}" }
        check(DjiDrone.status.value == djiStatus) { "D01: DjiDrone's status changed from '$djiStatus' to '${DjiDrone.status.value}'" }
        Ds.shot("d01_2_demo_returning")
        Ds.log("D01: DjiDrone status on the emulator: '$djiStatus'")
        assertNoProblems("D01")
    }

    // ---------------------------------------------------------------- P02

    @Test fun p02_rotateAndBackgroundTenTimes() {
        val s = launch()
        val app = Ds.app()
        val demo = Ds.demoDrone()
        val threadsBefore = Thread.activeCount()
        repeat(10) { i ->
            rotate(s, if (i % 2 == 0) ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            s.moveToState(Lifecycle.State.CREATED)    // onStop: the app is in the background
            Thread.sleep(500)
            s.moveToState(Lifecycle.State.RESUMED)    // back in front
            runCatching { compose.waitUntil(15_000) { has("DEMO") } }
            check(has("DEMO")) { "P02 cycle ${i + 1}: the screen didn't come back" }
        }
        check(Ds.appOrNull() === app) { "P02: a second AppState was built" }
        check(Ds.app().source.value === demo) { "P02: the demo drone was replaced" }
        // the demo drone still moves and the screen still follows it: the flight clock in the status bar keeps counting
        val clock = SemanticsMatcher("flight clock") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { Regex("""^\d+:\d\d$""").matches(it.text) } == true }
        fun clockText() = compose.onAllNodes(clock, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        val t0 = Ds.app().telemetry.value.timestampMs
        val c0 = clockText()
        Thread.sleep(3500)
        compose.waitForIdle()
        val c1 = clockText()
        check(Ds.app().telemetry.value.timestampMs > t0) { "P02: the demo drone stopped updating" }
        check(c0 != null && c1 != null && c0 != c1) { "P02: the flight clock on screen didn't move ($c0 -> $c1)" }
        check(has("Land") || has("Take off")) { "P02: no flight button on screen" }
        Ds.log("P02: threads before $threadsBefore, after ${Thread.activeCount()}; flight clock $c0 -> $c1")
        Ds.shot("p02_after_10_cycles")
        assertNoProblems("P02")
    }
}
