package com.dronesurvey.app

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.app.ui.Pack07
import com.dronesurvey.core.RemoteId
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Other drones from Remote ID in demo mode: the demo's pretend neighbour goes through the same reader as a real Bluetooth
 * advert, then shows in the panel, on the map and as a warning. The emulator's own radios may hear nothing; that's fine.
 */
@RunWith(AndroidJUnit4::class)
class RemoteIdAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) { compose.waitUntil(10_000) { shown(tag) }; compose.waitForIdle() }
    private fun menu(item: String) {
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-flight").performClick(); compose.waitForIdle()
        compose.onNodeWithTag(item).performScrollTo().performClick(); compose.waitForIdle()
    }

    @Test fun otherDronesShowInThePanelOnTheMapAndAsAWarning() {
        // Android's prompt would cover the screen; location is granted by the base class
        if (Build.VERSION.SDK_INT >= 31) InstrumentationRegistry.getInstrumentation().let { i ->
            i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, Manifest.permission.BLUETOOTH_SCAN)
        }
        launch()
        menu("menu-remote-id"); waitFor("remote-id-panel")
        check(has("Not listening.")) { "the panel didn't start switched off" }
        Ds.shot("rid_1_off")

        compose.onNodeWithTag("remote-id-switch").performClick()
        compose.waitUntil(15_000) { Ds.app().remoteId.drones.value.any { it.id == "PRETEND-DEMO" } }
        compose.waitUntil(10_000) { has("PRETEND-DEMO", substring = true) }
        compose.waitForIdle(); Ds.shot("rid_2_listening")
        checkNoTextCutVertically("remote id panel")
        desc("Close").performClick(); compose.waitForIdle()

        val t = Ds.app().telemetry.value
        check(RemoteId.warning(Ds.app().remoteId.drones.value, t.position, t.heightM, System.currentTimeMillis()) != null) { "the pretend drone gave no warning" }
        compose.onNodeWithTag("pip-map").performClick()
        compose.waitUntil(10_000) { shown("pip-video") }
        Thread.sleep(3000)   // map tiles
        compose.waitForIdle(); Ds.shot("rid_3_map")
        Ds.log("remote id banner: ${has("Another drone", substring = true)}")
        // a dot that would sit under the right-side rail shows as a stand-in at the centre's edge, never under the rail
        val rail = listOf("tilt-scale", "zoom-source").flatMap { tag -> compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes() }
            .map { it.boundsInRoot }
        val standIns = compose.onAllNodes(hasTestTag("rid-edge"), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        Ds.log("remote id stand-ins: ${standIns.size}, rail parts: ${rail.size}")
        for (b in standIns) for (r in rail) check(!b.overlaps(r)) { "a Remote ID stand-in $b sits under the rail $r" }
        val railLeft = compose.onRoot().fetchSemanticsNode().size.width - with(compose.density) { (Pack07.RAIL_W + Pack07.EDGE).toPx() }
        for (b in standIns) check(b.right <= railLeft + 1f) { "a Remote ID stand-in $b reaches under the rail (from x $railLeft)" }

        // switching off stops listening and forgets what was heard
        menu("menu-remote-id"); waitFor("remote-id-panel")
        compose.onNodeWithTag("remote-id-switch").performClick()
        compose.waitUntil(5_000) { Ds.app().remoteId.drones.value.isEmpty() && !Ds.app().remoteId.listening.value }
        assertNoProblems("remote id")
    }
}
