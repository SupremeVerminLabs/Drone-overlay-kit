package com.dronesurvey.app

import androidx.compose.ui.geometry.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Walks every menu row in demo mode, opens its panel, then each of the panel's tabs and pages, and checks that no button,
 * switch or other tappable thing runs off the 780 x 360 dp screen or is cut off by its panel, and no text is sliced at the
 * top or bottom, and no row or tab name wraps onto a second line. Nothing here is written per feature, so panels added later are checked too once they are in the menu.
 * The walk and the checks live in DemoAppTestBase (walkMenuPanels, checkFits), shared with Air2PhoneSweepTest.
 * Demo mode only: nothing here can reach a drone.
 */
@RunWith(AndroidJUnit4::class)
class ScreenFitTest : DemoAppTestBase() {
    private val known = emptyList<Regex>()

    private var shots = 0

    @Test fun everyMenuPanelTabAndPageFitsTheScreen() {
        val s = launch()
        val win = window(s)
        fitAndShot(win, "flight screen")
        walkMenuPanels(s) { where -> fitAndShot(win, where) }
        // known findings in feature panels, logged but not failing until that panel is fixed (then delete the line here)
        val knownHits = problems.filter { p -> known.any { it.containsMatchIn(p) } }
        problems.removeAll(knownHits)
        knownHits.forEach { Ds.log("KNOWN, not failing: $it") }
        assertNoProblems("Screen fit")
    }

    private fun fitAndShot(win: Rect, where: String) {
        val before = problems.size
        checkFits(win, where)
        // every screen gets a picture (printed into the CI log), numbered in the order the walk opens them
        shots++
        Ds.shot("fit_%02d_".format(shots) + where.replace(Regex("[^A-Za-z0-9]+"), "_").take(60) + if (problems.size > before) "_PROBLEM" else "")
    }
}
