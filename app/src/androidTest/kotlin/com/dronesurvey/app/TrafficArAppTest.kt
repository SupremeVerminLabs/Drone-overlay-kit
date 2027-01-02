package com.dronesurvey.app

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.core.AirTraffic
import com.dronesurvey.core.ArPins
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Planes and other drones on the live video and the map, in demo mode at the OnePlus Nord / Galaxy S20 FE screen size
 * (2400 x 1080 px, 420 dpi): the demo's pretend plane and its pretend Remote ID drone are pins over the video, the Camera
 * overlays switch hides only the pins, and the map shows both. Drawing only: nothing is sent to the demo drone.
 */
@RunWith(AndroidJUnit4::class)
class TrafficArAppTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun planesAndDronesShowOnTheVideoAndTheMap() {
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        if (Build.VERSION.SDK_INT >= 31) InstrumentationRegistry.getInstrumentation().let { i ->
            i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, Manifest.permission.BLUETOOTH_SCAN)
        }
        try {
            Ds.shell("wm size 1080x2400"); Ds.shell("wm density 420")
            launch()
            val app = Ds.app()
            app.settings.update { it.copy(remoteIdListen = true, arTraffic = true) }
            compose.onNodeWithContentDescription("Level the camera").performClick()
            compose.waitUntil(5_000) { (Ds.demoDrone().telemetry.value.gimbalPitchDeg ?: -1.0) == 0.0 }
            compose.waitUntil(15_000) { app.remoteId.drones.value.any { it.id == "PRETEND-DEMO" } }
            Thread.sleep(1500); compose.waitForIdle()

            // the same sums the flight screen does; the demo drone circles, so wait until it faces the pretend plane or drone
            fun inView(): List<String> {
                val t = Ds.app().telemetry.value
                val now = System.currentTimeMillis()
                val here = t.position ?: return emptyList()
                val contacts = AirTraffic.contacts(listOf(AirTraffic.demoPlane(t.home?.takeIf { t.homeSet } ?: here, null, now)), null,
                    AirTraffic.drones(app.remoteId.drones.value), here, t.heightM, null, now)
                check(contacts.count { !it.drone } == 1 && contacts.count { it.drone } == 1) { "expected one plane and one drone, got ${contacts.map { it.name }}" }
                val pose = t.cameraPose() ?: return emptyList()
                return ArPins.place(pose, com.dronesurvey.core.CameraFov.of(t.model, t.cameraMode), AirTraffic.pins(contacts), Double.MAX_VALUE)
                    .filter { it.screen.inView }.map { it.pin.name }
            }
            check(runCatching { compose.waitUntil(120_000) { inView().isNotEmpty() } }.isSuccess) { "the demo camera never faced the pretend plane or drone" }
            Ds.log("traffic pins in view: ${inView()}")
            compose.waitForIdle()
            Ds.shot("traffic_1_video_pins")

            // Camera overlays: the switch hides the pins only
            button("Menu").performClick(); compose.waitForIdle()
            compose.onNodeWithTag("menu-cat-camera").performClick(); compose.waitForIdle()
            compose.onNodeWithTag("menu-ar-layers").performScrollTo().performClick()
            compose.waitUntil(5_000) { tagged("ar-layers") }
            compose.onNodeWithTag("ar-traffic").performScrollTo(); compose.waitForIdle()
            Ds.shot("traffic_2_overlays_row")
            checkNoTextCutVertically("camera overlays with the planes and drones row")
            compose.onNodeWithTag("ar-traffic").performClick(); compose.waitForIdle()
            check(!app.settings.settings.value.arTraffic) { "the Planes and drones switch didn't turn the pins off" }
            check(app.settings.settings.value.remoteIdListen) { "turning the pins off stopped Remote ID listening" }
            compose.onNodeWithTag("ar-traffic").performClick(); compose.waitForIdle()
            check(app.settings.settings.value.arTraffic) { "the Planes and drones switch didn't turn the pins back on" }
            compose.onNodeWithContentDescription("Close").performClick(); compose.waitForIdle()

            // the map: the plane's yellow dot and the drone's pink one, each with a threat ring
            compose.onNodeWithTag("pip-map").performClick()
            compose.waitUntil(10_000) { tagged("pip-video") }
            Thread.sleep(3000)   // map tiles
            compose.waitForIdle(); Ds.shot("traffic_3_map")
            assertNoProblems("traffic AR")
        } finally {
            Ds.appOrNull()?.settings?.update { it.copy(remoteIdListen = false, arTraffic = true) }
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
        }
    }
}
