package com.dronesurvey.app

import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.Geo
import com.dronesurvey.core.HandMapping
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.ScanPattern
import com.dronesurvey.core.ScanPlanner
import com.dronesurvey.core.ScanSettings
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Photos by distance (core/HandMapping.kt) on the demo drone: a straight-down grid as a guided route, switched to photos by
 * distance, the hand-mapping card with the line to follow, the app's photos as the drone is put along the line, the guide
 * moving to the next line past the end, and back to spot by spot. The demo drone is placed by reflection; nothing flies it.
 */
@RunWith(AndroidJUnit4::class)
class HandMapDemoTest : DemoAppTestBase() {
    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun textOf(tag: String): String = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }?.joinToString { it.text } ?: ""
    private fun putDrone(p: LatLon) = Ds.withSim { s ->
        Ds.field(s, "phase").set(s, DemoSim.Phase.STICK_HOLD)
        Ds.field(s, "height").set(s, 25.0)
        Ds.field(s, "pos").set(s, p)
    }

    @Test fun photosByDistanceAlongTheLines() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ctx.getSharedPreferences("scan", Context.MODE_PRIVATE).edit().clear().commit()
        File(ctx.filesDir, "scans").deleteRecursively()
        launch()
        val app = Ds.app()
        Ds.withSim { it.perform(FlightAction.TAKEOFF) }
        compose.waitUntil(8_000) { app.telemetry.value.flying }
        val home = Ds.withSim { Ds.field(it, "home").get(it) as LatLon }
        putDrone(home)
        // 80 m by 40 m, just north of home: straight-down lines run east-west
        val area = listOf(Geo.fromEastNorth(home, -40.0, 20.0), Geo.fromEastNorth(home, -40.0, 60.0), Geo.fromEastNorth(home, 40.0, 60.0), Geo.fromEastNorth(home, 40.0, 20.0))
        val plan = ScanPlanner.plan(area, ScanSettings(aboveTreesM = 25.0, pattern = ScanPattern.MAP))
        val lines = HandMapping.lines(plan)
        check(lines.size >= 3) { "the test grid has only ${lines.size} lines" }
        compose.runOnUiThread { app.scan.startRoute(plan, "handmap"); app.scan.setByDistance(true) }
        runCatching { compose.waitUntil(8_000) { hasTag("handmap-card") } }
        check(hasTag("handmap-card")) { "no hand-mapping card after switching to photos by distance" }

        // on the first line: the card says so, and nothing is shot until the pilot turns photos on
        val first = lines[0]
        putDrone(first[0].position)
        runCatching { compose.waitUntil(6_000) { textOf("handmap-title").startsWith("Line 1 /") && textOf("handmap-hint").startsWith("On the line") } }
        check(textOf("handmap-title").startsWith("Line 1 / ${lines.size}")) { "title: ${textOf("handmap-title")}" }
        check(textOf("handmap-hint").startsWith("On the line")) { "hint: ${textOf("handmap-hint")}" }
        compose.waitForIdle(); Thread.sleep(2500)
        check(app.scan.session.value?.shots.isNullOrEmpty()) { "photos were taken before Photos on" }
        Ds.shot("handmap_1_on_the_line")

        compose.onNodeWithTag("handmap-auto", useUnmergedTree = true).performClick()
        runCatching { compose.waitUntil(8_000) { (app.scan.session.value?.shots?.size ?: 0) >= 1 } }
        check((app.scan.session.value?.shots?.size ?: 0) >= 1) { "no photo once photos were on" }
        // a few spots further along: one more photo once the camera's gap is over
        putDrone(first[minOf(3, first.size - 1)].position)
        runCatching { compose.waitUntil(10_000) { (app.scan.session.value?.shots?.size ?: 0) >= 2 } }
        val s = app.scan.session.value
        check((s?.shots?.size ?: 0) >= 2) { "no second photo along the line (${s?.shots?.size})" }
        check((s?.doneCount ?: 0) >= 2) { "the photos didn't count for spots on the line (${s?.doneCount} done)" }
        compose.waitForIdle(); Thread.sleep(800)
        Ds.shot("handmap_2_photos_on")

        // past the end of the line, the guide moves to the next line
        val end = first.last().position
        val brg = Geo.rad(Geo.bearingDeg(first.first().position, end))
        putDrone(Geo.fromEastNorth(end, 15 * kotlin.math.sin(brg), 15 * kotlin.math.cos(brg)))
        runCatching { compose.waitUntil(6_000) { textOf("handmap-title").startsWith("Line 2 /") } }
        check(textOf("handmap-title").startsWith("Line 2 /")) { "the guide didn't move on past the end: ${textOf("handmap-title")}" }
        Ds.shot("handmap_3_next_line")

        // a line picked with Next line stays picked, even with the drone beyond its end (it hasn't flown that line)
        compose.onNode(hasContentDescription("Next line")).performClick(); compose.waitForIdle(); Thread.sleep(1500)
        check(textOf("handmap-title").startsWith("Line 3 /")) { "Next line didn't move the guide: ${textOf("handmap-title")}" }
        compose.onNode(hasContentDescription("Stop the app's photos")).performClick(); compose.waitForIdle()
        check(!app.scan.autoPhotos.value) { "Photos off didn't stop the app's photos" }
        compose.onNode(hasContentDescription("Back to spot by spot")).performClick()
        runCatching { compose.waitUntil(5_000) { !hasTag("handmap-card") } }
        check(!hasTag("handmap-card")) { "the hand-mapping card stayed after Back to spot by spot" }

        compose.runOnUiThread { app.scan.end() }
        assertNoProblems("photosByDistanceAlongTheLines")
    }
}
