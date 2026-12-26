package com.dronesurvey.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.core.FlyZones
import com.dronesurvey.core.ZoneCategory
import kotlin.math.abs
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng

/**
 * Pack 06 flight-screen review, the parts outside AR and survey logging: warning rows and their 48 dp actions, a landing
 * confirmation staying on top of a DJI notice (frame 15), DJI warnings with the map's zone drawing off (frame 38), a zone
 * tapped on the map opening that zone (frame 13), the camera tile and REC in the header (frames 25, 27), and glove-sized
 * map layer controls (frames 08, 34). Demo mode only: nothing here can reach a drone.
 */
@RunWith(AndroidJUnit4::class)
class GuiAudit06Test : DemoAppTestBase() {
    private fun dp(px: Int): Float = px / Ds.ctx.resources.displayMetrics.density

    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()

    // ---------------------------------------------------------------- frames 15, 25: warning rows, landing on top

    @Test fun expandedWarningsAreFullRowsAndLandingConfirmStaysOnTop() {
        launch()
        landingRequestWithTwoWarnings()
        compose.onNode(hasText("+1 more", substring = true)).performClick()
        compose.waitUntil(5_000) { has("Warnings (2)") }
        compose.waitForIdle()
        Ds.shot("g06_1_warning_rows")
        val rows = compose.onAllNodesWithTag("warning-row", useUnmergedTree = true).fetchSemanticsNodes()
        check(rows.size == 2) { "expanded list shows ${rows.size} warning rows, expected 2" }
        for (r in rows) check(dp(r.size.height) >= 47.5f) { "a warning row is ${dp(r.size.height)} dp tall, under 48 dp" }
        check(rows.map { it.size.width }.distinct().size == 1) { "warning rows are not all full width: ${rows.map { dp(it.size.width) }} dp" }

        // a landing confirmation keeps the middle; a DJI notice that arrives meanwhile waits in the banner
        compose.onNode(hasText("Less")).performClick(); compose.waitForIdle()
        check(!has("Warnings (2)")) { "tapping Less didn't close the warning list" }
        button("Confirm landing").performClick()
        compose.waitUntil(5_000) { has("Hold to confirm landing", substring = true) }
        Ds.demoDrone().sampleZoneWarning()
        compose.waitUntil(5_000) { has("+2 more", substring = true) }
        compose.waitForIdle()
        Ds.shot("g06_2_landing_on_top")
        check(has("Hold to confirm landing", substring = true)) { "the landing confirm panel was replaced when the DJI notice came in" }
        check(tagged("zone-notice").isEmpty()) { "the DJI notice panel covered the landing confirmation" }
        // closing the confirmation brings the queued DJI notice up, and it still needs "I understand"
        button("Cancel").performClick()
        compose.waitUntil(5_000) { tagged("zone-notice").isNotEmpty() }
        check(has("Take-off blocked", substring = true)) { "the queued DJI notice didn't show after the confirmation closed" }
        compose.onNodeWithTag("zone-notice-ok").performClick(); compose.waitForIdle()
        check(has("Fly zone:", substring = true) || has("+2 more", substring = true)) { "the acknowledged DJI notice left the banner" }
        assertNoProblems("G06 warnings")
    }

    // ---------------------------------------------------------------- frame 38: zone drawing off, warnings stay

    @Test fun djiWarningsShowAndStayWithZoneDrawingOff() {
        launch()
        Ds.app().settings.update { it.copy(map = it.map.copy(showZones = false)) }
        button("Menu").performClick(); compose.waitForIdle()
        button("Map layers").performClick(); compose.waitForIdle()
        button("Map options").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { tagged("layers-zones-hidden").isNotEmpty() }
        check(has("DJI alerts and flight limits remain in effect", substring = true)) { "Map options doesn't say DJI's alerts still apply with the drawing off" }
        Ds.shot("g06_3_zones_hidden_note")
        desc("Close").performClick(); compose.waitForIdle()

        // a DJI warning while the drawing is off: it pops up, needs "I understand", and stays in the banner
        Ds.demoDrone().sampleZoneWarning()
        compose.waitUntil(5_000) { tagged("zone-notice").isNotEmpty() }
        check(!Ds.app().settings.settings.value.map.showZones) { "the zone drawing came back on by itself" }
        Ds.shot("g06_4_warning_while_hidden")
        compose.onNodeWithTag("zone-notice-ok").performClick(); compose.waitForIdle()
        check(has("Fly zone:", substring = true)) { "the DJI warning isn't in the banner with the zone drawing off" }
        Thread.sleep(3_000); compose.waitForIdle()
        check(has("Fly zone:", substring = true)) { "the DJI warning left the banner within 3 s with the zone drawing off" }
        check(Ds.app().flyZones.value.notices.isNotEmpty()) { "the DJI notice was dropped with the zone drawing off" }
        assertNoProblems("G06 hidden zones")
    }

    // ---------------------------------------------------------------- frame 13: tap a zone on the map

    @Test fun tappingAZoneOnTheMapOpensThatZoneAndPart() {
        val s = launch()
        compose.onNodeWithTag("pip-map").performClick()
        compose.waitUntil(10_000) { tagged("pip-video").isNotEmpty() }
        Ds.app().settings.update { it.copy(map = it.map.copy(follow = false)) }
        var view: org.maplibre.android.maps.MapView? = null
        compose.waitUntil(20_000) { s.onActivity { view = Mk.findMapView(it.window.decorView) }; view != null }
        val map = Mk.mapOf(view!!)
        Mk.loadedStyle(map)
        val zones = Ds.app().flyZones.value.zones
        val heli = zones.first { it.parts.isNotEmpty() }                       // one polygon part with a 60 m limit
        val airfield = zones.first { it.category == ZoneCategory.AUTHORIZATION } // one circle, no height limit

        fun tapZoneAt(lat: Double, lon: Double) {
            Ds.instr.runOnMainSync { map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), 16.0)) }
            Thread.sleep(2_500); compose.waitForIdle()
            val loc = IntArray(2); var w = 0; var h = 0
            Ds.instr.runOnMainSync { view!!.getLocationOnScreen(loc); w = view!!.width; h = view!!.height }
            Ds.shell("input tap ${loc[0] + w / 2} ${loc[1] + h / 2}")
            runCatching { compose.waitUntil(8_000) { tagged("zone-detail").isNotEmpty() } }
            compose.waitForIdle()
        }

        val c = FlyZones.centroid(heli.parts.single().polygon)
        tapZoneAt(c.lat, c.lon)
        Ds.shot("g06_5_zone_detail_polygon")
        check(tagged("zone-detail").isNotEmpty()) { "tapping the demo heliport on the map didn't open zone details" }
        check(!has("Zones within about 20 km", substring = true)) { "the map tap opened the general fly-zone list, not the zone" }
        check(has(heli.id.toString())) { "zone details don't show the tapped zone's ID ${heli.id}" }
        check(has("Part 1 of 1 · polygon")) { "zone details don't name the tapped part" }
        check(has(FlyZones.feet(60))) { "zone details don't show the part's own 60 m height limit" }
        check(has("Inside") || has(" away", substring = true) || has(" from you", substring = true)) { "zone details show no edge distance" }

        desc("Close").performClick(); compose.waitForIdle()
        tapZoneAt(airfield.center!!.lat, airfield.center!!.lon)
        Ds.shot("g06_6_zone_detail_circle")
        check(has(airfield.id.toString())) { "zone details don't show the circle zone's ID ${airfield.id}" }
        check(has("Not supplied")) { "a zone with no height limit doesn't say 'Not supplied'" }
        check(has("One circle")) { "the circle zone isn't described as one circle" }
        // View on map: the details close and the map stops following, so it stays on the zone
        compose.onNodeWithTag("zone-detail-map").performClick(); compose.waitForIdle()
        check(tagged("zone-detail").isEmpty()) { "View on map left the details open" }
        check(!Ds.app().settings.settings.value.map.follow) { "View on map left the map following the drone" }
        assertNoProblems("G06 zone tap")
    }

    // ---------------------------------------------------------------- frames 25, 27: camera tile and REC in the header

    @Test fun cameraTileIsGloveSizedAndRecTimeIsInTheHeader() {
        launch()
        val tile = compose.onNodeWithTag("camera-settings").fetchSemanticsNode()
        check(dp(tile.size.width) >= 59.5f && dp(tile.size.height) >= 47.5f) { "camera tile is ${dp(tile.size.width)} x ${dp(tile.size.height)} dp, under 60 x 48" }
        val desc = tile.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: ""
        check(desc.contains("photo") || desc.contains("video")) { "camera tile doesn't say the mode: '$desc'" }
        // start recording on the demo drone (video mode first if needed); the time shows in the top bar
        if (compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Start recording")).fetchSemanticsNodes().isEmpty()) {
            desc("Photo mode, tap for video").performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Start recording")).fetchSemanticsNodes().isNotEmpty() }
        }
        desc("Start recording").performClick()
        compose.waitUntil(5_000) { tagged("rec-pill").isNotEmpty() }
        compose.waitForIdle()
        Ds.shot("g06_7_rec_in_header")
        val pill = tagged("rec-pill").first()
        val status = compose.onNode(hasText("DJI Fly")).fetchSemanticsNode()
        check(abs(pill.boundsInWindow.center.y - status.boundsInWindow.center.y) < 30f) { "REC isn't in the top bar (REC at y ${pill.boundsInWindow.center.y}, bar at ${status.boundsInWindow.center.y})" }
        check(has("REC ", substring = true)) { "the REC pill shows no time" }
        desc("Stop recording").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { tagged("rec-pill").isEmpty() }
        assertNoProblems("G06 camera tile")
    }

    // ---------------------------------------------------------------- frames 08, 34: map layer controls

    @Test fun layerTabsAndOpacityControlsAreGloveSized() {
        launch()
        button("Menu").performClick(); compose.waitForIdle()
        check(tagged("menu-flyzones").isNotEmpty()) { "menu didn't open" }
        // pack 07 menu: Going offline is under App, Map layers under Map & AR
        compose.onNodeWithTag("menu-cat-app").performClick(); compose.waitForIdle()
        check(has("Nothing saved for offline yet") || has("saved ·", substring = true)) { "Going offline in the menu doesn't show what is saved" }
        compose.onNodeWithTag("menu-cat-map").performClick(); compose.waitForIdle()
        button("Map layers").performClick(); compose.waitForIdle()
        for (tab in listOf("Background", "Lidar", "Map options")) {
            val n = button(tab).fetchSemanticsNode()
            check(dp(n.size.height) >= 47.5f) { "tab '$tab' is ${dp(n.size.height)} dp tall, under 48" }
        }
        button("Lidar").performScrollTo().performClick(); compose.waitForIdle()
        check(tagged("layers-offline").isNotEmpty()) { "the Lidar tab has no Going offline row with the cache status" }
        // the whole row switches the layer on; then + steps its opacity by 10 % and the value shows
        val label = com.dronesurvey.core.MapLayers.lidar.first { it.id == "lidar:multi" }.label
        button(label).performScrollTo().performClick(); compose.waitForIdle()
        check(Ds.app().settings.settings.value.map.lidarOn.containsKey("lidar:multi")) { "tapping the layer's row didn't switch it on" }
        val before = Ds.app().settings.settings.value.map.lidarOn["lidar:multi"] ?: 0f
        desc("More opacity for $label").performScrollTo().performClick(); compose.waitForIdle()
        val after = Ds.app().settings.settings.value.map.lidarOn["lidar:multi"] ?: 0f
        check(abs(after - (before + 0.1f)) < 0.011f) { "the + button moved opacity from $before to $after, expected +0.1" }
        check(has("${Math.round(after * 100)}%")) { "the opacity value ${Math.round(after * 100)}% isn't shown" }
        val plus = desc("More opacity for $label").fetchSemanticsNode()
        check(dp(plus.size.height) >= 47.5f && dp(plus.size.width) >= 47.5f) { "the + step button is under 48 dp" }
        Ds.shot("g06_8_lidar_opacity")
        assertNoProblems("G06 layers")
    }
}
