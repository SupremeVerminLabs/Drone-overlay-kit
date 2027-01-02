package com.dronesurvey.app

import android.content.pm.ActivityInfo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.Telemetry
import kotlin.math.abs
import org.junit.Test
import org.junit.runner.RunWith

/** U01, U03, U04, D01 and part of P02 (U02 is in ZzCutoutRotationTest, which must run last). */
@RunWith(AndroidJUnit4::class)
class AcceptanceUiTest : DemoAppTestBase() {
    // ---------------------------------------------------------------- U01

    @Test fun u01_expandedWarningsWithLandingRequestAt780x360() {
        val s = launch()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val wDp = (root.right - root.left).value; val hDp = (root.bottom - root.top).value
        Ds.log("U01 screen ${wDp}x$hDp dp")
        check(abs(wDp - 780f) <= 2f && abs(hDp - 360f) <= 2f) { "U01 needs a 780x360 dp window; this one is ${wDp}x$hDp dp" }

        landingRequestWithTwoWarnings()
        openWarnings()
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

    // ---------------------------------------------------------------- U03

    // Pack 02 U03, restored in pack 06: every label is laid out at the real font scale 1.3 (no font cap on the bars), so the
    // telemetry values, the status labels and the button captions must all show in full.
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
            for (l in listOf("Confirm landing", "Land", "Return home")) checkReadable(l, text(l), "U03")
            checkWarningReadable("U03")
            // the numbers along the bottom are shown in full at the real font size, not capped and not cut off sideways
            for (l in listOf("Height", "To home", "Speed", "Climb", "Heading")) checkReadable("$l value", compose.onNodeWithTag("tele-$l", useUnmergedTree = true), "U03")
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

    /** The pill shows the level as shape and colour; the list behind it spells it out, whole. */
    private fun checkWarningReadable(where: String) {
        check(warningUp()) { "$where: no warning pill" }
        openWarnings()
        checkReadable("DANGER", compose.onNode(hasText("DANGER") and hasAnyAncestor(hasTestTag("warning-list")), useUnmergedTree = true), where)
        closeWarnings()
    }

    // ---------------------------------------------------------------- U03b

    // Android's largest font (200%): the flight screen's fixed-size controls stop growing at 1.3x (ChromeFont), so the top
    // bar's Menu, Land, Return home, the landing action, the warning and the numbers along the bottom still show in full.
    @Test fun u03b_largestFont() {
        Ds.shell("settings put system font_scale 2.0")
        try {
            Thread.sleep(1500)
            val s = launch()
            var scale = 0f
            s.onActivity { scale = it.resources.configuration.fontScale }
            Ds.log("U03b font scale in the activity: $scale")
            check(abs(scale - 2.0f) < 0.01f) { "U03b: the activity runs at font scale $scale, not 2.0, so this test didn't test the largest font" }
            Ds.shot("u03b_0_largest_font")
            for (l in listOf("Menu", "Land", "Return home")) checkReadable(l, text(l), "U03b")
            for (l in listOf("Height", "To home", "Speed", "Climb", "Heading")) checkReadable("$l value", compose.onNodeWithTag("tele-$l", useUnmergedTree = true), "U03b")
            check(runCatching { compose.onNodeWithTag("status-time", useUnmergedTree = true).assertIsDisplayed() }.isSuccess) { "U03b: the flight time left the status bar" }
            val holds = compose.onAllNodesWithText("Hold 1 s", useUnmergedTree = true).fetchSemanticsNodes().size
            check(holds >= 2) { "U03b: Land and Return home should both still say Hold 1 s, found $holds" }
            landingRequestWithTwoWarnings()
            Ds.shot("u03b_1_largest_font_landing")
            val win = window(s)
            val rail = railTargets()
            checkInsideAndUnclipped(rail, win, "U03b")
            checkNoOverlap(rail, "U03b")
            checkReadable("battery", battery(), "U03b")
            for (l in listOf("Confirm landing", "Land", "Return home")) checkReadable(l, text(l), "U03b")
            checkWarningReadable("U03b")
            checkNoTextCutVertically("U03b")
            if (problems.isNotEmpty()) dumpTree()
        } finally {
            runCatching { scenario?.close() }; scenario = null
            Ds.shell("settings put system font_scale 1.0")
            Thread.sleep(1000)
        }
        assertNoProblems("U03b")
    }

    // ---------------------------------------------------------------- U04

    @Test fun u04_insetWithMapVideoSwapAndWarningBanner() {
        val s = launch()
        landingRequestWithTwoWarnings()
        val win = window(s)
        fun controls() = railTargets() + listOfNotNull(
            target("warning pill", banner()),
            target("Menu", compose.onNodeWithTag("top-menu")),
            // the whole numbers strip (its labels may shorten, so it is found by its tag, not by the word HEIGHT)
            target("telemetry strip", compose.onNodeWithTag("telemetry-strip", useUnmergedTree = true)),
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
            val others = controls() + if (tag == "pip-map") listOfNotNull(target("tilt reading", compose.onNodeWithTag("tilt-scale")), target("shutter", desc("Start recording"))) else emptyList()
            checkInsideAndUnclipped(listOf(inset) + others, win, where)
            for (o in others) check(!inset.full.overlaps(o.full)) { "$where: the inset ${inset.full} overlaps ${o.name} ${o.full}" }
        }
        if (problems.isNotEmpty()) dumpTree()
        assertNoProblems("U04")
    }

    // ---------------------------------------------------------------- D01

    @Test fun d01_demoCommandsGoToTheDemoDroneOnly() {
        launch()
        // DjiDrone.start runs as the app opens (it sets the "can't run DJI's SDK" status on x86_64), so read it after that
        Thread.sleep(1000)
        val djiBefore = DjiDrone.telemetry.value
        val djiStatus = DjiDrone.status.value
        check(djiBefore == Telemetry()) { "D01: DjiDrone reports a link on the emulator: $djiBefore" }
        val demo = Ds.demoDrone()
        check(Ds.app().source.value !== DjiDrone) { "D01: the screen's drone is DjiDrone with demo on" }
        compose.waitUntil(10_000) { has("Return home") }
        button("Return home").performClick()
        compose.waitUntil(5_000) { has("Hold to return home", substring = true) }
        check(has("Demo mode: this goes to the pretend drone only.")) { "D01: the confirm panel doesn't say the command goes to the pretend drone" }
        Ds.shot("d01_1_confirm")
        holdBar("Hold to return home")
        runCatching { compose.waitUntil(10_000) { tagUp("stop-return") } }
        check(tagUp("stop-return") && has("Cancel return")) { "D01: the demo drone did not answer Return home" }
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
