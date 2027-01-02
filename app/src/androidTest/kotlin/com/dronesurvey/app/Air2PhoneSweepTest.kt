package com.dronesurvey.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.core.DroneModel
import kotlin.math.abs
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The owner's own set-up: a Mavic Air 2 (the demo drone's camera) on their test phones, a OnePlus Nord and a Galaxy S20 FE (both
 * 2400 x 1080 px at 420 dpi, about 914 x 411 dp in landscape). At the normal font (1.0) and a large one (1.3) it opens the flight screen, every menu panel,
 * tab and page (the same walk as ScreenFitTest), the Missions sheet and the second phone's sharing panel with its QR, takes
 * a picture of each (ds_phone_<scale>_<nnn>_<screen>.png) and runs ScreenFitTest's checks on each. At Android's largest font
 * (2.0) only the flight screen. Problems are collected and listed in one failure per font, so one run shows all of them.
 * One test per font, so the runner's sharding spreads them over the emulators. Demo mode only: nothing here reaches a drone.
 */
@RunWith(AndroidJUnit4::class)
class Air2PhoneSweepTest : DemoAppTestBase() {
    private var shots = 0
    private var scaleTag = ""

    // each font's walk is split in two (half the menu's groups, then the other half + the Missions sheet + second phone): one walk at this size
    // takes about half an hour on the CI's software emulator, which is too much for one shard's 45 minutes
    private val first = listOf(MenuCategory.MISSIONS, MenuCategory.LAYERS, MenuCategory.CAMERA, MenuCategory.INSPECT, MenuCategory.RECORDS)
    private val rest = listOf(MenuCategory.SAFETY, MenuCategory.SHARE, MenuCategory.AIRCRAFT, MenuCategory.SETTINGS)
    @Test fun phoneFont1_0MapAndTools() = sweep("1.0", first, extras = false)
    @Test fun phoneFont1_0FlightAppMissions() = sweep("1.0", rest, extras = true)
    @Test fun phoneFont1_3MapAndTools() = sweep("1.3", first, extras = false)
    @Test fun phoneFont1_3FlightAppMissions() = sweep("1.3", rest, extras = true)
    @Test fun phoneFont2_0FlightScreen() = sweep("2.0", emptyList(), extras = false)

    private fun sweep(scale: String, cats: List<MenuCategory>, extras: Boolean) {
        scaleTag = scale.replace('.', '_')
        // the CI sets 540x1170 at 240 dpi before the tests (build.yml); put back whatever was set, so later tests are unaffected
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        val where = "Nord/S20 FE font $scale"
        try {
            Ds.shell("wm size 1080x2400"); Ds.shell("wm density 420")
            Ds.shell("settings put system font_scale $scale")
            Thread.sleep(2000)
            val s = launch()
            val win = window(s)
            var fontScale = 0f
            s.onActivity { fontScale = it.resources.configuration.fontScale }
            val dp = compose.density.density
            Ds.log("$where: window ${win.width.toInt()}x${win.height.toInt()} px = ${(win.width / dp).toInt()}x${(win.height / dp).toInt()} dp, font scale $fontScale")
            check(abs(fontScale - scale.toFloat()) < 0.01f) { "$where: the activity runs at font scale $fontScale, not $scale" }
            // the Nord / S20 FE are about 914 dp wide in landscape; less than 880 means the size change didn't take
            check(win.width / dp > 880f) { "$where: the window is ${(win.width / dp).toInt()} dp wide, so the phone size didn't take effect" }
            val model = Ds.demoDrone().camera.value.model
            Ds.log("$where: demo camera model $model")
            check(model == DroneModel.MAVIC_AIR_2) { "$where: the demo drone's camera is $model, not the Mavic Air 2" }

            if (cats.isEmpty() || extras) screen(win, "$where: flight screen")
            walkMenuPanels(s, cats) { screen(win, "$where: $it") }
            if (extras) { missions(s, win, where); secondPhone(s, win, where) }
        } finally {
            runCatching { scenario?.close() }; scenario = null
            Ds.shell("settings put system font_scale 1.0")
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        assertNoProblems("Nord/S20 FE Air 2 sweep at font $scale")
    }

    /** Missions on the top bar: the sheet, each tab and page; a second tap closes it (Pack07FlightTest). */
    private fun missions(s: androidx.test.core.app.ActivityScenario<MainActivity>, win: Rect, where: String) {
        compose.onNodeWithTag("top-missions").performClick()
        val open = runCatching { compose.waitUntil(5_000) { tagged("mission-panel") } }.isSuccess
        check(open) { "$where: Missions didn't open its sheet" }
        if (!open) return
        walkSettle()
        eachTabAndPage("$where: Missions") { screen(win, it) }
        compose.onNodeWithTag("top-missions").performClick(); walkSettle()
        if (tagged("mission-panel")) closePanel(s)
    }

    /** Share › Second phone › Start sharing: the QR panel, and the QR whole inside it (MenuFitTest checks its size). */
    private fun secondPhone(s: androidx.test.core.app.ActivityScenario<MainActivity>, win: Rect, where: String) {
        val app = Ds.app()
        openMenu(MenuCategory.SHARE)
        compose.onNodeWithTag("menu-companion").performScrollTo().performClick(); walkSettle()
        compose.onNodeWithTag("companion-start").performClick()
        runCatching { compose.waitUntil(20_000) { app.companion.view.value.pair != null } }
        walkSettle(); Thread.sleep(600)
        try {
            val panel = node("companion-panel")?.boundsInWindow
            val qr = node("companion-qr")
            if (panel != null && qr != null) {
                val full = Rect(qr.positionInWindow, qr.size.toSize()); val vis = qr.boundsInWindow
                check(full.left >= panel.left - 1 && full.top >= panel.top - 1 && full.right <= panel.right + 1 && full.bottom <= panel.bottom + 1 &&
                    abs(vis.width - full.width) <= 1.5f && abs(vis.height - full.height) <= 1.5f) {
                    "$where: Second phone sharing: the QR $full doesn't fit its panel $panel (shows $vis)"
                }
            } else Ds.log("$where: second phone panel ${panel != null}, QR ${qr != null} (no QR when the emulator has no network address)")
            eachTabAndPage("$where: Second phone sharing") { screen(win, it) }
        } finally {
            compose.runOnUiThread { app.companion.stop() }
            walkSettle()
            closePanel(s)
        }
    }

    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun node(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()

    /** ScreenFitTest's checks on what is shown, then a picture named in walk order (marked _PROBLEM when a check failed). */
    private fun screen(win: Rect, where: String) {
        val before = problems.size
        checkFits(win, where)
        shots++
        Ds.shot("phone_${scaleTag}_%03d_".format(shots) + where.substringAfter(": ").replace(Regex("[^A-Za-z0-9]+"), "_").take(60) +
            if (problems.size > before) "_PROBLEM" else "")
    }
}
