package com.dronesurvey.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.MenuCategory
import kotlin.math.abs
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The menu at the normal and a large font (1.3): every category's row names stay on one line, and the second phone's
 * sharing panel shows its QR, code and the three modes whole on the first page, inside the panel, without the panel falling
 * back to scrolling. Demo mode only: sharing runs on the emulator's own network and nothing talks to a drone.
 */
@RunWith(AndroidJUnit4::class)
class MenuFitTest : DemoAppTestBase() {
    private fun node(tag: String): SemanticsNode? = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
    private fun placed(n: SemanticsNode) = generateSequence(n.layoutInfo) { it.parentInfo }.all { it.isPlaced }
    private fun settle() { compose.waitForIdle(); Thread.sleep(400); compose.waitForIdle() }

    /** [tag] is on the page shown, inside [panel] and not clipped. */
    private fun shownWhole(tag: String, panel: Rect, where: String): SemanticsNode? {
        val n = node(tag) ?: run { check(false) { "$where: $tag not found" }; return null }
        check(placed(n)) { "$where: $tag is not on the first page" }
        val full = Rect(n.positionInWindow, n.size.toSize()); val vis = n.boundsInWindow
        check(full.left >= panel.left - 1 && full.top >= panel.top - 1 && full.right <= panel.right + 1 && full.bottom <= panel.bottom + 1) {
            "$where: $tag $full is not inside the panel $panel"
        }
        check(abs(vis.width - full.width) <= 1.5f && abs(vis.height - full.height) <= 1.5f) { "$where: $tag is cut off: shows $vis of $full" }
        return n
    }

    @Test fun menuRowsAndSecondPhoneQrFit() {
        for (scale in listOf("1.0", "1.3")) {
            Ds.shell("settings put system font_scale $scale")
            try {
                Thread.sleep(1500)
                Ds.resetApp()
                launch()
                val where = "font $scale"
                val app = Ds.app()

                // every category's rows
                button("Menu").performClick(); settle()
                checkNoTextCutVertically("$where, menu"); Ds.shot("menufit_${scale.replace('.', '_')}_groups")
                for (cat in MenuCategory.entries) {
                    openMenu(cat)
                    checkRowLabelsWhole("$where, menu ${cat.label}")
                    Ds.shot("menufit_${scale.replace('.', '_')}_${cat.name.lowercase()}")
                }

                // Share › Second phone › Start sharing: the QR panel
                openMenu(MenuCategory.SHARE)
                compose.onNodeWithTag("menu-companion").performScrollTo().performClick(); settle()
                compose.onNodeWithTag("companion-start").performClick()
                runCatching { compose.waitUntil(20_000) { app.companion.view.value.pair != null } }
                settle(); Thread.sleep(600)
                Ds.shot("menufit_${scale.replace('.', '_')}_second_phone_qr")
                val panel = node("companion-panel")?.boundsInWindow
                check(panel != null) { "$where: no Second phone panel" }
                if (panel != null) {
                    shownWhole("companion-pair-row", panel, where)?.let { row ->
                        check(!insideScroller(row)) { "$where: the sharing panel scrolls instead of showing the QR and modes on one page" }
                    }
                    for (m in listOf("view", "shared", "full")) shownWhole("companion-mode-$m", panel, where)
                    if (app.companion.view.value.pair != null) shownWhole("companion-code", panel, where)
                    if (app.companion.view.value.pair?.addresses?.isNotEmpty() == true) shownWhole("companion-qr", panel, where)?.let { qr ->
                        val dp = qr.size.width / compose.density.density
                        // big enough to scan from the other phone
                        check(dp >= 64f) { "$where: the QR is only ${dp.toInt()} dp" }
                        Ds.log("$where: QR ${dp.toInt()} dp")
                    } else Ds.log("$where: the emulator has no network address, so no QR was drawn")
                    check(compose.onAllNodes(hasContentDescription("More below")).fetchSemanticsNodes().isEmpty()) { "$where: the sharing panel shows a More below hint" }
                }
                checkNoTextCutVertically("$where, second phone")
                checkRowLabelsWhole("$where, second phone")
                compose.runOnUiThread { app.companion.stop() }
                settle()
            } finally {
                runCatching { scenario?.close() }; scenario = null
                Ds.shell("settings put system font_scale 1.0")
                Thread.sleep(1000)
            }
        }
        assertNoProblems("Menu fit")
    }
}
