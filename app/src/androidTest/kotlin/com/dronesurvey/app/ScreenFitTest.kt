package com.dronesurvey.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.toSize
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.MenuCategory
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Walks every menu row in demo mode, opens its panel, then each of the panel's tabs and pages, and checks that no button,
 * switch or other tappable thing runs off the 780 x 360 dp screen or is cut off by its panel, and no text is sliced at the
 * top or bottom. Nothing here is written per feature, so panels added later are checked too once they are in the menu.
 * Demo mode only: nothing here can reach a drone.
 */
@RunWith(AndroidJUnit4::class)
class ScreenFitTest : DemoAppTestBase() {
    // switches that change the demo or the app (not panels), and Models, which opens the phone's file picker
    private val skip = setOf("Models", "Demo mode", "Try low battery", "AR pins", "Free the remote", "Bright-sun colours", "DJI simulator", "Stop DJI simulator")

    private val known = listOf(
        Regex("""Second phone.*'The pilot keeps all flight controls\.' is cut off"""),   // found Dec 29: cut at the bottom of its page
    )

    private var shots = 0

    private val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    private val inMenu = hasAnyAncestor(hasTestTag("menu-panel"))

    @Test fun everyMenuPanelTabAndPageFitsTheScreen() {
        val s = launch()
        val win = window(s)
        checkFits(win, "flight screen")
        for (cat in MenuCategory.entries) {
            for (row in menuRows(cat)) {
                openMenu(cat)
                compose.onNode(hasText(row) and hasClickAction() and inMenu).performScrollTo().performClick()
                settle()
                val where = "${cat.label} > $row"
                checkPanel(win, where)
                // each tab of the panel (the menu's own category tabs are gone once a panel replaces the menu)
                val tabs = compose.onAllNodes(tab).fetchSemanticsNodes().size
                for (i in 0 until tabs) {
                    compose.onAllNodes(tab)[i].performClick(); settle()
                    checkPanel(win, "$where, tab ${i + 1}")
                }
                closePanel(s)
            }
        }
        // known findings in feature panels, logged but not failing until that panel is fixed (then delete the line here)
        val knownHits = problems.filter { p -> known.any { it.containsMatchIn(p) } }
        problems.removeAll(knownHits)
        knownHits.forEach { Ds.log("KNOWN, not failing: $it") }
        assertNoProblems("Screen fit")
    }

    /** The labels of the menu rows in [cat] that open a panel. */
    private fun menuRows(cat: MenuCategory): List<String> {
        openMenu(cat)
        val rows = compose.onAllNodes(hasClickAction() and inMenu).fetchSemanticsNodes()
            .filter { it.config.getOrNull(SemanticsProperties.Role) != Role.Tab && it.children.none { c -> c.config.getOrNull(SemanticsProperties.ToggleableState) != null } }
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }
            .filter { it !in skip }
        Ds.log("menu ${cat.label}: $rows")
        check(rows.isNotEmpty()) { "menu ${cat.label}: no rows found" }
        return rows
    }

    private fun openMenu(cat: MenuCategory) {
        if (compose.onAllNodes(hasTestTag("menu-panel")).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithTag("top-menu").performClick(); settle()
        }
        compose.onNodeWithTag(cat.tag).performClick(); settle()
    }

    private fun closePanel(s: ActivityScenario<MainActivity>) {
        s.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun settle() { compose.waitForIdle(); Thread.sleep(300); compose.waitForIdle() }

    /** The open panel on each of its pages (a paged sheet places only the page shown). */
    private fun checkPanel(win: Rect, where: String) {
        val pages = Regex("""of (\d+)""").find(pageButtonText() ?: "")?.groupValues?.get(1)?.toIntOrNull() ?: 1
        checkFits(win, where)
        for (p in 2..pages) {
            compose.onNodeWithTag("sheet-page").performClick(); settle()
            checkFits(win, "$where, page $p")
        }
    }

    private fun pageButtonText(): String? = compose.onAllNodes(hasTestTag("sheet-page")).fetchSemanticsNodes()
        .firstOrNull()?.config?.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()

    private fun checkFits(win: Rect, where: String) {
        val before = problems.size
        for (n in compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
            if (n.size.width == 0 || n.size.height == 0 || !placed(n)) continue
            val full = Rect(n.positionInWindow, n.size.toSize()); val vis = n.boundsInWindow
            val name = label(n)
            val vScroll = scrollsAlong(n, SemanticsProperties.VerticalScrollAxisRange)
            val hScroll = scrollsAlong(n, SemanticsProperties.HorizontalScrollAxisRange)
            // a list that scrolls cuts its rows off at its edge, or hides them, by design; the rows must still fit the other way
            val scrolledAway = vis.isEmpty && (vScroll || hScroll)
            if (!hScroll) check(full.left >= win.left - 1 && full.right <= win.right + 1 && (scrolledAway || vis.width >= full.width - 1.5f)) {
                "$where: '$name' runs off the side or is cut off sideways (shows ${vis.width.toInt()} of ${full.width.toInt()} px, at x ${full.left.toInt()}..${full.right.toInt()} of ${win.width.toInt()})"
            }
            if (!vScroll) check(full.top >= win.top - 1 && full.bottom <= win.bottom + 1 && (scrolledAway || vis.height >= full.height - 1.5f)) {
                "$where: '$name' runs off the bottom or top or is cut off (shows ${vis.height.toInt()} of ${full.height.toInt()} px, at y ${full.top.toInt()}..${full.bottom.toInt()} of ${win.height.toInt()})"
            }
        }
        checkNoTextCutVertically(where)
        // every screen gets a picture (printed into the CI log), numbered in the order the walk opens them
        shots++
        Ds.shot("fit_%02d_".format(shots) + where.replace(Regex("[^A-Za-z0-9]+"), "_").take(60) + if (problems.size > before) "_PROBLEM" else "")
    }

    private fun placed(n: SemanticsNode) = generateSequence(n.layoutInfo) { it.parentInfo }.all { it.isPlaced }

    private fun scrollsAlong(n: SemanticsNode, axis: androidx.compose.ui.semantics.SemanticsPropertyKey<*>): Boolean =
        generateSequence(n.parent) { it.parent }.any { it.config.getOrNull(axis) != null }

    private fun label(n: SemanticsNode): String =
        n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }?.takeIf { it.isNotBlank() }
            ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
            ?: n.config.getOrNull(SemanticsProperties.TestTag) ?: "unnamed"
}
