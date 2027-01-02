@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import com.dronesurvey.app.ui.MenuCategory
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

// ---------------------------------------------------------------- getting round the flight screen
// On the Compose rule, not the base class, so the tests with a rule of their own use the same way in.

/** The warning pill's two descriptions (ui/FlyScreen.kt's Banner had the same ones). */
internal const val WARNINGS_OPEN = "Show every warning and its action"
internal const val WARNINGS_CLOSE = "Hide the warning list"
internal val warningPill = hasContentDescription(WARNINGS_OPEN) or hasContentDescription(WARNINGS_CLOSE)

internal fun ComposeTestRule.tagUp(tag: String) = onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

private fun ComposeTestRule.settle() { waitForIdle(); Thread.sleep(300); waitForIdle() }

/** The menu drawer on its nine groups, whatever page it remembered. */
internal fun ComposeTestRule.openMenuGroups() {
    if (!tagUp("menu-panel")) { onNodeWithTag("top-menu").performClick(); settle() }
    waitUntil(5_000) { tagUp("menu-panel") }
    if (tagUp("menu-back")) { onNodeWithTag("menu-back").performClick(); settle() }
    waitUntil(5_000) { tagUp(MenuCategory.MISSIONS.tag) }
}

/** The menu drawer on [cat]'s tools. */
internal fun ComposeTestRule.openMenu(cat: MenuCategory) {
    openMenuGroups()
    // at a large font the nine may take more than one page
    onNodeWithTag(cat.tag).let { runCatching { it.performScrollTo() }; it.performClick() }; settle()
}

internal fun ComposeTestRule.openMenuTool(cat: MenuCategory, tool: String) {
    openMenu(cat)
    onNodeWithTag(tool).let { runCatching { it.performScrollTo() }; it.performClick() }; settle()
}

/** The top strip's Menu target is Close while the drawer is open. */
internal fun ComposeTestRule.closeMenu() {
    if (tagUp("menu-panel")) { onNodeWithTag("top-menu").performClick(); settle() }
    waitUntil(5_000) { !tagUp("menu-panel") }
}

/** Missions left the top bar: it is Menu > Missions > Open mission. */
internal fun ComposeTestRule.openMissions() = openMenuTool(MenuCategory.MISSIONS, "menu-mission")

/** The flyout with the tilt keys, zoom choices, zoom source and camera settings; the tilt reading and the zoom cell open it. */
internal fun ComposeTestRule.openAdjust() {
    if (!tagUp("rail-adjust")) { onNodeWithTag("zoom-now").performClick(); settle() }
    waitUntil(5_000) { tagUp("rail-adjust") }
}

internal fun ComposeTestRule.closeAdjust() {
    if (tagUp("rail-adjust")) { onNodeWithTag("rail-adjust-close").performClick(); settle() }
    waitUntil(5_000) { !tagUp("rail-adjust") }
}

/** Picks a view by its row's tag ("video-view-SURVEY", "view-map") in the list the view selector opens. */
internal fun ComposeTestRule.pickView(tag: String) {
    if (!tagUp("view-choices")) { onNodeWithTag("view-selector").performClick(); settle() }
    waitUntil(5_000) { tagUp("view-choices") }
    onNodeWithTag(tag).performClick(); settle()
}

/**
 * Shared set-up for the whole-app emulator tests (Astra pack 02): the app in demo mode on the CI emulator (1170 x 540 px
 * at 240 dpi = 780 x 360 dp), the demo drone put into states by reflection on its simulation (test code only), and checks
 * on where the safety targets sit. Evidence for the screen's layout and the demo's isolation, not for anything that talks
 * to a drone.
 */
abstract class DemoAppTestBase {
    protected val compose = createEmptyComposeRule(MainEffects.context())
    // second phone: Start sharing asks for Bluetooth advertising and Nearby devices, the join screen for Bluetooth scanning
    protected val grant = GrantPermissionRule.grant(*buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.BLUETOOTH_CONNECT)
        if (android.os.Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_ADVERTISE); add(Manifest.permission.BLUETOOTH_SCAN) }
        if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
    }.toTypedArray())
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(compose)

    protected var scenario: ActivityScenario<MainActivity>? = null
    /** Problems found in one test, reported together so one CI run shows all of them. */
    protected val problems = mutableListOf<String>()

    @Before fun fresh() { Ds.resetApp() }

    @After fun tidy() {
        runCatching { scenario?.close() }
        Ds.resetApp()   // so DemoModeTest (or the next test) builds its own AppState from its own seeded settings
    }

    // ---------------------------------------------------------------- helpers

    protected fun check(ok: Boolean, msg: () -> String) { if (!ok) { val m = msg(); problems += m; Ds.log("PROBLEM: $m") } }
    // one line, because the CI log shows only the first lines of a failure message
    protected fun assertNoProblems(test: String) = assertTrue("$test found ${problems.size} problem(s): " + problems.joinToString("  ||  "), problems.isEmpty())

    protected fun launch(sun: Boolean = false): ActivityScenario<MainActivity> {
        Ds.seed(demo = true, sun = sun)
        val s = ActivityScenario.launch(MainActivity::class.java)
        scenario = s
        compose.waitUntil(30_000) { Ds.appOrNull()?.source?.value is DemoDrone && has("DEMO") }
        compose.waitForIdle()
        return s
    }

    /** The view with the overlay cards, the Note button and every arrow (the plain camera view has none of them). */
    protected fun showDetails() {
        compose.runOnUiThread { Ds.app().settings.update { it.copy(videoView = "DETAILS") } }; walkSettle()
    }

    protected fun has(text: String, substring: Boolean = false) =
        compose.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    protected fun dumpTree() = runCatching { compose.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).printToLog(Ds.TAG) }

    /** The demo drone waits for the landing confirm, far from home, so the banner shows the landing warning "+1 more". */
    protected fun landingRequestWithTwoWarnings() {
        Ds.demoWaitingForLandingConfirm(farM = 1000.0)
        compose.waitUntil(15_000) { has("Confirm landing") && has("+1 more", substring = true) }
        compose.waitForIdle()
    }

    protected fun holdBar(bar: String) {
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

    protected fun window(s: ActivityScenario<MainActivity>): Rect {
        var r = Rect.Zero
        s.onActivity { a -> val d = a.window.decorView; r = Rect(0f, 0f, d.width.toFloat(), d.height.toFloat()) }
        return r
    }

    protected fun windowOnScreen(s: ActivityScenario<MainActivity>): IntArray {
        val loc = IntArray(2)
        s.onActivity { a -> a.window.decorView.getLocationOnScreen(loc) }
        return loc
    }

    /** A safety target: its full (unclipped) rectangle and the part actually visible, both in window pixels. */
    protected class Target(val name: String, val full: Rect, val visible: Rect)

    protected fun target(name: String, i: SemanticsNodeInteraction): Target? {
        val n = runCatching { i.fetchSemanticsNode() }.getOrElse { check(false) { "$name: not on screen (${it.message?.lineSequence()?.firstOrNull()})" }; return null }
        check(runCatching { i.assertIsDisplayed() }.isSuccess) { "$name: exists but is not displayed" }
        return Target(name, Rect(n.positionInWindow, n.size.toSize()), n.boundsInWindow)
    }

    protected fun text(t: String, substring: Boolean = false) = compose.onNodeWithText(t, substring = substring, useUnmergedTree = true)
    protected fun button(t: String) = compose.onNodeWithText(t)          // merged tree: the whole clickable button
    protected fun desc(d: String) = compose.onNode(hasContentDescription(d))

    /** The pack's percentage, which has to be the drone's own reading (the link beside it is also "NN%"). */
    protected fun battery(): SemanticsNodeInteraction {
        val node = compose.onNodeWithTag("status-battery", useUnmergedTree = true)
        val shown = runCatching { node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } }.getOrNull()
        val pack = Ds.app().telemetry.value.batteryPct
        // the reading can tick down between the two looks
        check(pack != null && shown?.removeSuffix("%")?.toIntOrNull()?.let { abs(it - pack) <= 1 } == true) { "battery: the screen shows '$shown', the drone's pack is at $pack%" }
        return node
    }

    /** The warning pill, folded or opened. */
    protected fun banner() = compose.onNode(warningPill)

    protected fun warningUp() = compose.onAllNodes(warningPill).fetchSemanticsNodes().isNotEmpty()

    /** Opens the full warning list from the pill (only there can a warning be accepted). */
    protected fun openWarnings() {
        if (!tagUp("warning-list")) { compose.onNode(hasContentDescription(WARNINGS_OPEN)).performClick(); walkSettle() }
        compose.waitUntil(5_000) { tagUp("warning-list") }
    }

    protected fun closeWarnings() {
        if (tagUp("warning-list")) { compose.onNode(hasContentDescription(WARNINGS_CLOSE)).performClick(); walkSettle() }
    }

    /**
     * A current warning says [t]: on the pill, or in the list behind it (the pill may show a shorter title). Leaves the list
     * as it was.
     */
    protected fun warningSays(t: String): Boolean {
        if (!warningUp()) return false
        if (has(t, substring = true)) return true
        if (tagUp("warning-list")) return false
        openWarnings()
        return has(t, substring = true).also { closeWarnings() }
    }

    /** [warningSays], given [ms] for the warning to come up. */
    protected fun waitWarning(t: String, ms: Long = 10_000): Boolean {
        val end = System.currentTimeMillis() + ms
        while (true) {
            if (warningSays(t)) return true
            if (System.currentTimeMillis() > end) return false
            Thread.sleep(300); compose.waitForIdle()
        }
    }

    protected fun tagUp(tag: String) = compose.tagUp(tag)

    protected fun checkInsideAndUnclipped(ts: List<Target>, win: Rect, where: String) {
        for (t in ts) {
            check(t.full.left >= win.left - 1 && t.full.top >= win.top - 1 && t.full.right <= win.right + 1 && t.full.bottom <= win.bottom + 1) {
                "$where: ${t.name} ${t.full} is not fully inside the window $win"
            }
            check(abs(t.visible.width - t.full.width) <= 1.5f && abs(t.visible.height - t.full.height) <= 1.5f) {
                "$where: ${t.name} is clipped: visible ${t.visible}, full ${t.full}"
            }
        }
    }

    protected fun checkNoOverlap(ts: List<Target>, where: String) {
        for (a in ts.indices) for (b in a + 1 until ts.size) {
            val x = ts[a]; val y = ts[b]
            check(!x.full.overlaps(y.full)) { "$where: ${x.name} ${x.full} overlaps ${y.name} ${y.full}" }
        }
    }

    /** The label is shown in full: non-zero size, not ellipsized, not overflowing its box. */
    protected fun checkReadable(name: String, i: SemanticsNodeInteraction, where: String) {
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
    protected fun checkNoTextCutVertically(where: String) {
        val texts = compose.onAllNodes(SemanticsMatcher("any text") { it.config.getOrNull(SemanticsProperties.Text) != null }, useUnmergedTree = true).fetchSemanticsNodes()
        for (n in texts) {
            if (insideScroller(n)) continue                        // a panel body that scrolls: cut off by design
            if (!generateSequence(n.layoutInfo) { it.parentInfo }.all { it.isPlaced }) continue   // on another page of a paged panel
            val full = Rect(n.positionInWindow, n.size.toSize()); val vis = n.boundsInWindow
            if (vis.width <= 0f || vis.height <= 0f) continue   // scrolled out of sight sideways
            val label = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "?"
            if (vis.height < full.height - 1.5f) {
                check(false) { "$where: text '$label' is cut off at the top/bottom by its container (shows ${vis.height.toInt()} of ${full.height.toInt()} px)" }
                continue
            }
            // the text is taller than its own box (lines or letters below the box are not shown)
            val results = mutableListOf<TextLayoutResult>()
            compose.runOnIdle { n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results) }
            val r = results.firstOrNull() ?: continue
            // compare the height of the lines actually shown with the box (an ellipsized one-line label is fine here)
            check(r.multiParagraph.height <= r.size.height + 1f) {
                "$where: text '$label' is taller than its box, so its bottom is cut off (box ${r.size.height} px, text ${"%.0f".format(r.multiParagraph.height)} px)"
            }
        }
    }

    /**
     * Row names (tagged "row-label": menu rows, panel rows, offline choices) and tab names that are on screen are shown
     * whole: a long one shrinks a little and then wraps, never ends in "…" (Vermin, Dec 30: no "…" in a menu).
     */
    protected fun checkRowLabelsWhole(where: String) {
        val inTab = SemanticsMatcher("text in a tab") { n ->
            n.config.getOrNull(SemanticsProperties.Text) != null &&
                generateSequence(n.parent) { it.parent }.any { it.config.getOrNull(SemanticsProperties.Role) == androidx.compose.ui.semantics.Role.Tab }
        }
        val nodes = compose.onAllNodes(hasTestTag("row-label"), useUnmergedTree = true).fetchSemanticsNodes() +
            compose.onAllNodes(inTab, useUnmergedTree = true).fetchSemanticsNodes()
        for (n in nodes) {
            if (!generateSequence(n.layoutInfo) { it.parentInfo }.all { it.isPlaced }) continue   // on another page of a paged panel
            val results = mutableListOf<TextLayoutResult>()
            compose.runOnIdle { n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results) }
            val r = results.firstOrNull() ?: continue
            val label = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "?"
            val ellipsized = (0 until r.lineCount).any { r.isLineEllipsized(it) }
            check(!ellipsized && !r.didOverflowHeight) { "$where: row name '$label' is cut off with \"…\"" }
        }
    }

    // ---------------------------------------------------------------- every menu panel, tab and page (ScreenFitTest, Air2PhoneSweepTest)

    // switches that change the demo or the app (not panels), and Models, which opens the phone's file picker
    private val notPanels = setOf("Models", "Demo mode", "Try low battery", "AR pins", "Free the remote", "Bright-sun colours", "DJI simulator", "Stop DJI simulator",
        "Measure on a picture")   // freezes the video first (MenuGroupsTest opens it)
    private val tabRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    private val inMenu = hasAnyAncestor(hasTestTag("menu-panel"))

    protected fun walkSettle() { compose.waitForIdle(); Thread.sleep(300); compose.waitForIdle() }

    /**
     * Opens every menu row that opens a panel, then each of the panel's tabs and pages, and calls [visit] on each screen
     * with a name like "Tools > Second phone, tab 2, page 2". Nothing here is written per feature, so later panels join in.
     */
    protected fun walkMenuPanels(s: ActivityScenario<MainActivity>, cats: List<MenuCategory> = MenuCategory.entries, visit: (where: String) -> Unit) {
        for (cat in cats) {
            for (row in menuRows(cat)) {
                openMenu(cat)
                compose.onNode(hasText(row) and hasClickAction() and inMenu).let { runCatching { it.performScrollTo() }; it.performClick() }
                walkSettle()
                eachTabAndPage("${cat.label} > $row", visit)
                closePanel(s)
            }
        }
    }

    /** The open panel, then each of its tabs (the menu's own category tabs are gone once a panel replaces the menu). */
    protected fun eachTabAndPage(where: String, visit: (where: String) -> Unit) {
        eachPage(where, visit)
        val tabs = compose.onAllNodes(tabRole).fetchSemanticsNodes().size
        for (i in 0 until tabs) {
            compose.onAllNodes(tabRole)[i].performClick(); walkSettle()
            eachPage("$where, tab ${i + 1}", visit)
        }
    }

    /** Each page of a paged sheet (it places only the page shown). */
    private fun eachPage(where: String, visit: (where: String) -> Unit) {
        val pageText = compose.onAllNodes(hasTestTag("sheet-page")).fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
        val pages = Regex("""of (\d+)""").find(pageText ?: "")?.groupValues?.get(1)?.toIntOrNull() ?: 1
        Ds.log("PANEL PAGES: $where has $pages page(s)")
        visit(where)
        for (p in 2..pages) {
            compose.onNodeWithTag("sheet-page").performClick(); walkSettle()
            visit("$where, page $p")
        }
    }

    /** The labels of the menu rows in [cat] that open a panel. */
    protected fun menuRows(cat: MenuCategory): List<String> {
        openMenu(cat)
        val rows = compose.onAllNodes(hasClickAction() and inMenu).fetchSemanticsNodes()
            .filter { it.config.getOrNull(SemanticsProperties.Role) != Role.Tab && it.children.none { c -> c.config.getOrNull(SemanticsProperties.ToggleableState) != null } }
            .filter { it.config.getOrNull(SemanticsProperties.TestTag) !in setOf("sheet-page", "menu-back", "menu-djifly") }   // the page turn and All aren't rows; DJI Fly leaves the app
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }
            .filter { it !in notPanels }
        Ds.log("menu ${cat.label}: $rows")
        check(rows.isNotEmpty()) { "menu ${cat.label}: no rows found" }
        return rows
    }

    protected fun openMenu(cat: MenuCategory) = compose.openMenu(cat)
    protected fun openMenuTool(cat: MenuCategory, tool: String) = compose.openMenuTool(cat, tool)
    protected fun openMenuGroups() = compose.openMenuGroups()
    protected fun closeMenu() = compose.closeMenu()
    protected fun openMissions() = compose.openMissions()
    protected fun openAdjust() = compose.openAdjust()
    protected fun closeAdjust() = compose.closeAdjust()
    protected fun pickView(tag: String) = compose.pickView(tag)

    protected fun closePanel(s: ActivityScenario<MainActivity>) {
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        walkSettle()
    }

    /**
     * Nothing tappable runs off the window [win] or is cut off by its panel (scrolling lists excepted along their axis), no
     * text is sliced at the top or bottom, and no row or tab name wraps.
     */
    protected fun checkFits(win: Rect, where: String) {
        for (n in compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
            if (n.size.width == 0 || n.size.height == 0 || !generateSequence(n.layoutInfo) { it.parentInfo }.all { it.isPlaced }) continue
            val full = Rect(n.positionInWindow, n.size.toSize()); val vis = n.boundsInWindow
            if (vis.isEmpty && onPagedBody(n)) continue   // on another page of a paged body: checked when that page is shown
            val name = nodeLabel(n)
            val vScroll = scrollsAlong(n, SemanticsProperties.VerticalScrollAxisRange)
            val hScroll = scrollsAlong(n, SemanticsProperties.HorizontalScrollAxisRange)
            // a list that scrolls cuts its rows off at its edge, or hides them, by design; the rows must still fit the other way.
            // A paged body hides the rows of its other pages, but shows the rows of its page whole
            val scrolledAway = vis.isEmpty && (vScroll || hScroll || onPagedBody(n))
            if (!hScroll) check(full.left >= win.left - 1 && full.right <= win.right + 1 && (scrolledAway || vis.width >= full.width - 1.5f)) {
                "$where: '$name' runs off the side or is cut off sideways (shows ${vis.width.toInt()} of ${full.width.toInt()} px, at x ${full.left.toInt()}..${full.right.toInt()} of ${win.width.toInt()})"
            }
            if (!vScroll) check(full.top >= win.top - 1 && full.bottom <= win.bottom + 1 && (scrolledAway || vis.height >= full.height - 1.5f)) {
                "$where: '$name' runs off the bottom or top or is cut off (shows ${vis.height.toInt()} of ${full.height.toInt()} px, at y ${full.top.toInt()}..${full.bottom.toInt()} of ${win.height.toInt()})"
            }
        }
        checkNoTextCutVertically(where)
        checkRowLabelsWhole(where)
        checkNothingScrolls(where)
    }

    /**
     * Nothing on screen scrolls up and down (Vermin, Jan 1: "no reason I should have to scroll up and down just to see a single
     * module, especially on mobile"). A panel body flows into columns and then pages (tag "panel-pages", "1 OF 2" in its
     * title), which is fine; anything else with content out of sight above or below is a problem. A panel body only scrolls
     * when one of its parts is taller than a whole column, so the fix is to split that part.
     */
    protected fun checkNothingScrolls(where: String) {
        val scrollers = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true).fetchSemanticsNodes()
        for (n in scrollers) {
            if (n.config.getOrNull(SemanticsProperties.TestTag) == "panel-pages") continue
            if (!generateSequence(n.layoutInfo) { it.parentInfo }.all { it.isPlaced } || n.boundsInWindow.isEmpty) continue
            val out = n.config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
            if (out <= 1f) continue
            val first = generateSequence(listOf(n)) { l -> l.flatMap { it.children }.takeIf { it.isNotEmpty() } }.flatten()
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text } ?: "?"
            check(false) { "$where: a part starting '${first.take(40)}' scrolls (${out.toInt()} px out of sight); it should fit or page, not scroll" }
        }
    }

    /** Inside a body that pages (PagedColumn): the rows of its other pages are placed out of sight, not scrolled. */
    private fun onPagedBody(n: SemanticsNode): Boolean =
        generateSequence(n.parent) { it.parent }.any { it.config.getOrNull(SemanticsProperties.TestTag) == "panel-pages" }

    private fun scrollsAlong(n: SemanticsNode, axis: androidx.compose.ui.semantics.SemanticsPropertyKey<*>): Boolean =
        generateSequence(n.parent) { it.parent }.any { it.config.getOrNull(axis) != null && it.config.getOrNull(SemanticsProperties.TestTag) != "panel-pages" }

    private fun nodeLabel(n: SemanticsNode): String =
        n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }?.takeIf { it.isNotBlank() }
            ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
            ?: n.config.getOrNull(SemanticsProperties.TestTag) ?: "unnamed"

    protected fun insideScroller(n: androidx.compose.ui.semantics.SemanticsNode): Boolean {
        var p = n.parent
        while (p != null) {
            // a paged body is not a scroller: the rows of its page show whole (the other pages' rows have no visible size)
            if (p.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && p.config.getOrNull(SemanticsProperties.TestTag) != "panel-pages") return true
            p = p.parent
        }
        return false
    }

    protected fun boxOf(n: SemanticsNode) = Rect(n.positionInWindow, n.size.toSize())
    protected fun inDp(px: Float) = px / compose.density.density
    protected fun onPage(n: SemanticsNode) = generateSequence(n.layoutInfo) { it.parentInfo }.all { it.isPlaced }
    protected fun tagOrText(n: SemanticsNode) = (n.config.getOrNull(SemanticsProperties.TestTag) ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "unnamed")

    protected fun tagBox(tag: String): Rect? = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let { boxOf(it) }
    protected fun sameBox(a: Rect?, b: Rect?) = a != null && b != null &&
        abs(a.left - b.left) <= 1f && abs(a.top - b.top) <= 1f && abs(a.right - b.right) <= 1f && abs(a.bottom - b.bottom) <= 1f

    /** What takes a tap now, without layers as big as the picture (Clean's way back, the picture itself). */
    protected fun touchTargets(): List<SemanticsNode> {
        val win = window(scenario!!)
        return compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { onPage(it) && !it.boundsInWindow.isEmpty && it.size.width * it.size.height < win.width * win.height * 0.35f }
    }

    /**
     * Everything that takes a tap is at least 48 x 48 dp and lies over nothing else that does. Left out: layers as big as the
     * picture, and rows a scrolling list has cut at its edge.
     */
    protected fun checkTargets(where: String) {
        val all = touchTargets()
        check(all.size >= 6) { "$where: only ${all.size} touch targets found" }
        for (n in all) {
            val r = boxOf(n); val vis = n.boundsInWindow
            if (insideScroller(n) && (vis.height < r.height - 1.5f || vis.width < r.width - 1.5f)) continue
            check(inDp(r.width) >= 47.5f && inDp(r.height) >= 47.5f) { "$where: '${tagOrText(n)}' is ${"%.1f".format(inDp(r.width))} x ${"%.1f".format(inDp(r.height))} dp, under 48 x 48" }
        }
        fun related(a: SemanticsNode, b: SemanticsNode) = generateSequence(a.parent) { it.parent }.any { it.id == b.id } || generateSequence(b.parent) { it.parent }.any { it.id == a.id }
        for (i in all.indices) for (j in i + 1 until all.size) {
            val a = all[i].boundsInWindow; val b = all[j].boundsInWindow
            val x = a.intersect(b)
            if (x.width > 1.5f && x.height > 1.5f && !related(all[i], all[j])) check(false) { "$where: '${tagOrText(all[i])}' $a and '${tagOrText(all[j])}' $b overlap" }
        }
    }

    /** The flight targets that must stay visible: battery, landing action, Land, Return home. */
    protected fun railTargets(): List<Target> = listOfNotNull(
        target("battery", battery()),
        target("Confirm landing button", button("Confirm landing")),
        target("Land button", button("Land")),
        target("Return home button", button("Return home")),
    )

    protected fun holdTargets(verb: String): List<Target> = listOfNotNull(
        target("hold bar ($verb)", text("Hold to $verb", substring = true)),
        target("Cancel", text("Cancel")),
    )

    protected fun rotation(s: ActivityScenario<MainActivity>): Int { var r = -1; s.onActivity { r = it.display?.rotation ?: -1 }; return r }

    protected fun rotate(s: ActivityScenario<MainActivity>, orientation: Int) {
        val want = if (orientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE) Surface.ROTATION_270 else Surface.ROTATION_90
        s.onActivity { it.requestedOrientation = orientation }
        val t0 = System.currentTimeMillis()
        while (rotation(s) != want && System.currentTimeMillis() - t0 < 15_000) Thread.sleep(200)
        check(rotation(s) == want) { "rotation: asked for ${if (want == Surface.ROTATION_270) "reverse landscape" else "landscape"}, display is at rotation ${rotation(s)}" }
        Thread.sleep(1500)
        compose.waitForIdle()
    }

}
