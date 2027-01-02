package com.dronesurvey.app

import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * U02: both landscape rotations with an emulated camera cutout. Named to run after every other test class: on the CI
 * emulator a cutout overlay only takes effect when the display is set up again, and once applied it stays even after the
 * overlay is turned off, which would make every later test's window narrower.
 */
@RunWith(AndroidJUnit4::class)
class ZzCutoutRotationTest : DemoAppTestBase() {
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
        // one overlay only: on this emulator a cutout, once applied, can't be taken away again (see the class note), so
        // a second overlay would still show the first one's cutout. "hole" is closest to the Galaxy S22+'s punch hole.
        val chosen = listOf("hole", "tall", "corner").mapNotNull { k -> overlays.firstOrNull { it.endsWith(".$k") } }.take(1)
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
        Ds.log("U02 cleanup: the app's window is $after dp wide after the cutout case, $baseline dp before (emulator limit, not the app)")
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
        if (!gone) Ds.log("U02 $ov cleanup: the display still reports a cutout ${defaultDisplay().cutout?.boundingRects} after turning the overlay off (emulator limit)")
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
            val cutouts = cutoutsOnScreen(s)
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
        button("Cancel").performClick(); walkSettle()
        cockpitCase(s, ov != null, label)
    }

    /** Cutout rectangles on the screen: from the display, and from the window's insets moved to screen coordinates. */
    private fun cutoutsOnScreen(s: ActivityScenario<MainActivity>): List<Rect> {
        val loc = windowOnScreen(s)
        val cutouts = mutableListOf<Rect>()
        s.onActivity { a ->
            a.display?.cutout?.boundingRects?.forEach { r -> cutouts += Rect(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat()) }
            a.window.decorView.rootWindowInsets?.displayCutout?.boundingRects?.forEach { r ->
                cutouts += Rect((r.left + loc[0]).toFloat(), (r.top + loc[1]).toFloat(), (r.right + loc[0]).toFloat(), (r.bottom + loc[1]).toFloat())
            }
        }
        return cutouts
    }

    /** Left to right along each edge of the cockpit, the same whichever way the phone is turned. */
    private val topRow = listOf("flight-details", "battery-return", "top-menu")
    private val bottomRow = listOf("stop-slot", "tele-Height", "tele-To home", "tele-Speed", "tele-Climb", "tele-Heading", "view-selector")

    /** The cockpit's own views in both rotations: nothing to tap under the cutout, 48 dp targets that don't overlap, the same order. */
    private fun cockpitCase(s: ActivityScenario<MainActivity>, cutoutExpected: Boolean, label: String) {
        for ((orientation, name) in listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to "landscape", ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE to "reverse")) {
            rotate(s, orientation)
            val loc = windowOnScreen(s); val cutouts = cutoutsOnScreen(s)
            if (cutoutExpected) check(cutouts.isNotEmpty()) { "U02 cockpit $name: no cutout reported in this rotation" }
            fun look(view: String, extra: List<String>) {
                val where = "U02 cockpit $label $name, $view"
                checkTargets(where)
                for (n in touchTargets()) {
                    val b = n.boundsInWindow.translate(loc[0].toFloat(), loc[1].toFloat())
                    for (c in cutouts) check(!b.overlaps(c)) { "$where: '${tagOrText(n)}' $b is under the camera cutout $c" }
                }
                for (row in listOf(topRow, bottomRow, extra)) {
                    val missing = row.filter { tagBox(it) == null }
                    check(missing.isEmpty()) { "$where: $missing not on screen" }
                    val order = (row - missing.toSet()).sortedBy { tagBox(it)!!.left }
                    check(order == row - missing.toSet()) { "$where: from the left it is $order, not $row" }
                }
                Ds.shot("u02_cockpit_${label}_${name}_$view")
            }
            look("camera", listOf("pip-map", "tilt-scale", "zoom-now"))
            openMenuGroups(); look("drawer", listOf("pip-map", "menu-panel")); closeMenu()
            compose.onNodeWithTag("pip-map").performClick(); compose.waitUntil(10_000) { tagUp("pip-video") }; walkSettle()
            look("survey", emptyList())
            compose.onNodeWithTag("pip-video").performClick(); compose.waitUntil(10_000) { tagUp("pip-map") }; walkSettle()
        }
    }
}
