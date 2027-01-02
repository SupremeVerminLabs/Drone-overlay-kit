@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Planner missions, in demo mode: Menu › Missions › Open mission › Try the sample opens the bundled sample mission
 * around the demo drone's home; the review shows its waypoints and its two warnings (a waypoint above 394 ft and an action
 * the app doesn't know; its 11 mph is under the automated-flight ceiling now). Using it as a guided route puts the lead-to-spot card up. Nothing flies.
 */
@RunWith(AndroidJUnit4::class)
class MissionDemoTest {
    private fun clean() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ctx.getSharedPreferences("missions", Context.MODE_PRIVATE).edit().clear().commit()
        File(ctx.filesDir, "missions").deleteRecursively()
    }

    private val setup = object : ExternalResource() {
        override fun before() {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","lidar":{},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
            ctx.getSharedPreferences("scan", Context.MODE_PRIVATE).edit().clear().commit()
            File(ctx.filesDir, "scans").deleteRecursively()
            clean()
        }
        override fun after() = clean()
    }
    private val compose = createAndroidComposeRule<MainActivity>(MainEffects.context())
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.CAMERA)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(setup).around(compose)

    private fun shot(name: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("screencap -p /data/local/tmp/ds_$name.png").close()
        Thread.sleep(1500)
    }

    private fun idle(ms: Long = 600) { compose.waitForIdle(); Thread.sleep(ms) }
    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The text of the first node with [tag], or "". */
    private fun textOf(tag: String): String = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }?.joinToString { it.text } ?: ""
    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /**
     * Scan from planner (docs/MISSION_TRANSFER.md). While the demo drone flies, the scanner doesn't open and the Missions sheet
     * says to land first. On the ground it opens the in-app scanner sheet: target frame, "Point at the QR code on your PC", the
     * light and Close. The CI emulator has no back camera, so the sheet must stay up and say the camera couldn't start. No code
     * is fed here (core/MissionQrTest covers reading, collecting and checking the codes).
     */
    @Test fun scanFromPlannerIsGroundOnlyAndOpensTheScanner() {
        Thread.sleep(6000)
        compose.onNodeWithTag("top-missions").performClick(); idle()
        if (Ds.app().telemetry.value.flying) {
            compose.onNodeWithTag("mission-scan", useUnmergedTree = true).performClick(); idle()
            assertTrue("the scanner opened in the air", !hasTag("qr-scan-panel"))
            assertTrue("no ground-only note on the Missions sheet", has("Land first"))
            // pack 08 frame 02: the library is locked in the air too
            assertTrue("library not locked in flight", hasTag("mission-library-locked") && !hasTag("mission-library"))
        }
        // put the demo drone on the ground
        Ds.withSim { sim ->
            Ds.field(sim, "phase").set(sim, com.dronesurvey.core.DemoSim.Phase.GROUND)
            Ds.field(sim, "height").set(sim, 0.0)
        }
        compose.waitUntil(5_000) { !Ds.app().telemetry.value.flying }
        idle()
        compose.onNodeWithTag("mission-scan", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { hasTag("qr-scan-panel") }
        assertTrue(has("Point at the QR on your PC"))
        assertTrue(hasTag("qr-camera") && hasTag("qr-torch"))
        idle(2500)
        shot("m0_qr_scanner")
        assertTrue("the scanner sheet closed by itself", hasTag("qr-scan-panel"))
        compose.onNodeWithTag("qr-close", useUnmergedTree = true).performClick(); idle()
        compose.waitUntil(5_000) { hasTag("mission-panel") }
        assertTrue("the scanner didn't close back to Missions", !hasTag("qr-scan-panel"))
    }

    /**
     * Pack 08 frame 15: a mission received from the planner (checked) opens on Open once / Save to library first; either goes
     * on to the normal review. The QR codes themselves are covered by core/MissionQrTest; here the checked text is handed in.
     */
    @Test fun receivedMissionAsksOpenOnceOrSaveFirst() {
        Thread.sleep(6000)
        val app = Ds.app()
        compose.runOnUiThread { app.scan.end(); app.missions.close() }
        idle(600)
        try {
            val home = app.telemetry.value.home ?: app.telemetry.value.position ?: com.dronesurvey.core.LatLon(38.9071, -120.8388)
            // its own name, so its file (and SHA-256) differs from the sample another test may have saved in the library
            compose.runOnUiThread { app.missions.openReceived(com.dronesurvey.core.MissionDemo.sample(home).replace("Demo sample mission", "Cedar Cut received"), "Cedar Cut.dsmission") }
            val t0 = System.currentTimeMillis()
            while (app.missions.open.value?.checked != true && System.currentTimeMillis() - t0 < 10_000) Thread.sleep(200)
            assertTrue("received mission didn't open: ${app.missions.message.value}", app.missions.open.value?.checked == true)
            compose.onNodeWithTag("top-missions").performClick(); idle()
            compose.waitUntil(8_000) { hasTag("received-save") || hasTag("mission-start") }
            assertTrue("no received step; source: ${textOf("mission-source")}", hasTag("received-save"))
            assertTrue("source: ${textOf("mission-source")}", textOf("mission-source") == "Received from planner · Checked")
            assertTrue(hasTag("received-open-once") && hasTag("received-warnings"))
            shot("dl0_received")
            compose.onNodeWithTag("received-open-once", useUnmergedTree = true).performClick(); idle()
            compose.waitUntil(4_000) { hasTag("mission-start") }
            assertTrue("review source: ${textOf("mission-source")}", textOf("mission-source").startsWith("Received from planner · checked"))
        } finally {
            compose.runOnUiThread { app.missions.close() }
            idle(600)
        }
    }

    @Test fun sampleMissionShowsItsWarningsAndStartsAsAGuidedRoute() {
        Thread.sleep(6000)
        // the on-the-ground Missions home below: put the demo drone down here rather than rely on an earlier test having done it
        Ds.withSim { sim ->
            Ds.field(sim, "phase").set(sim, com.dronesurvey.core.DemoSim.Phase.GROUND)
            Ds.field(sim, "height").set(sim, 0.0)
        }
        compose.waitUntil(5_000) { !Ds.app().telemetry.value.flying }
        // pack 07: Missions on the top bar (Menu › Missions › Open mission leads to the same sheet)
        compose.onNodeWithTag("top-missions").performClick(); idle()
        compose.onNodeWithTag("mission-panel").assertExists()
        // pack 07 frame 17: the Windows plan import comes first
        compose.onNodeWithTag("mission-pick", useUnmergedTree = true).assertExists()
        assertTrue(has("Import plan") && has("New field mission"))
        // Scan from planner (docs/MISSION_TRANSFER.md) sits right under it
        compose.onNodeWithTag("mission-scan", useUnmergedTree = true).assertExists()
        assertTrue(has("Scan planner QR"))
        shot("m1_mission_empty")

        compose.onNodeWithTag("mission-sample", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { has("Demo sample mission") }
        idle(800)
        shot("m2_mission_review")
        compose.onNodeWithTag("mission-warnings", useUnmergedTree = true).assertExists()
        // the seven estimates in one row (frame 19)
        assertEquals("5", textOf("plan-spots"))
        assertEquals("4", textOf("plan-photos"))
        val labels = listOf("DRONE", "SPOTS", "PHOTOS", "DISTANCE", "HIGHEST", "EST. TIME", "BATTERIES").filterNot { has(it) }
        assertTrue("The review is missing the estimates: $labels", labels.isEmpty())
        assertTrue(has("2 warnings"))
        // every warning, one page at a time (frame 20): page through and read each
        val seen = ArrayList<String>()
        repeat(2) { k ->
            seen += textOf("warn-text")
            if (k < 1) { compose.onNodeWithTag("warn-next", useUnmergedTree = true).performScrollTo().performClick(); idle(300) }
        }
        val all = seen.joinToString(" | ")
        val missing = listOf("Waypoint 5 is above 394 ft", "\"panorama\"").filterNot { all.contains(it) }
        assertTrue("The warnings are missing: $missing (saw: $all)", missing.isEmpty())
        assertTrue(has("2 of 2"))
        assertTrue("11 mph is under the ceiling, so no speed warning", !all.contains("up to 11 mph"))
        // the takeoff is the demo drone's home, so there's no takeoff warning
        assertTrue("unexpected takeoff warning", !all.contains("from the drone's home point") && !hasTag("takeoff-decision"))

        // used as a guided route: the sheet closes and the route bar shows spot 1 above the flight readings (frame 30)
        compose.onNodeWithTag("mission-start", useUnmergedTree = true).performClick(); idle(2500)
        compose.onNodeWithTag("route-bar", useUnmergedTree = true).assertExists()
        assertTrue(has("Spot 1 of 5"))
        shot("m3_mission_route")

        // the centre of the route bar opens the leg review (demo: the existing automated-sticks steps, each a hold)
        compose.onNodeWithTag("route-review", useUnmergedTree = true).performClick(); idle(1200)
        compose.onNodeWithTag("leg-sheet", useUnmergedTree = true).assertExists()
        assertTrue(hasTag("leg-profile") || has("position or height isn't known"))
        assertTrue("the leg review should show the next automated-sticks step as a hold",
            listOf("leg-turn-on", "leg-arm", "leg-hold", "leg-clear").any { hasTag(it) })
        // nothing can start from a tap: the only way on is a hold
        assertTrue(!has("Start this leg") || has("Hold to"))
        assertTrue(has("DEMO / ONE LEG"))
        shot("m4_leg_review")

        // leave nothing running for the tests that follow (they share this process)
        compose.runOnUiThread { Ds.app().scan.end(); Ds.app().missions.close() }
        idle(800)
    }

    /**
     * Dronelink-style additions on the sample: its battery parts, point of interest and planning zone in the review; Save to
     * library; progress saved spot by spot and offered as Resume after the route ends; the route bar naming the part; the
     * library listing the saved mission. Spots are marked done directly (as a photo or a hold would). Nothing flies.
     */
    @Test fun sampleMissionPartsLibraryAndResume() {
        Thread.sleep(6000)
        val app = Ds.app()
        compose.onNodeWithTag("top-missions").performClick(); idle()
        compose.onNodeWithTag("mission-sample", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { has("Demo sample mission") }
        idle(800)
        // the review: source, parts with their own estimates, the POI and the planning zone
        assertTrue("source line", textOf("mission-source").startsWith("Demo sample"))
        // pack 08 frame 26: each part as a coloured chip with its spots and state
        assertTrue("parts", has("Part 1 of 2") && has("Part 2 of 2") && has("1–3") && has("4–5") && hasTag("part-start-1"))
        assertTrue("part states", textOf("part-state-0") == "Review" && textOf("part-state-1") == "Later")
        assertTrue("extras", has("1 point of interest · 1 planning zone") && has("aren't drone geofences"))
        assertTrue("no progress yet", !hasTag("plan-progress"))
        compose.onNodeWithTag("mission-save-lib", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitUntil(6_000) { has("saved in library") }
        shot("dl1_review_parts")

        // fly spots 1-3 (marked done as a photo would), then end the route: the progress is kept
        compose.onNodeWithTag("mission-start", useUnmergedTree = true).performClick(); idle(1500)
        assertTrue(has("Spot 1 of 5"))
        compose.runOnUiThread { app.scan.markDone(0); app.scan.markDone(1); app.scan.markDone(2) }
        compose.waitUntil(6_000) { app.missions.progress.value?.doneCount == 3 }
        compose.runOnUiThread { app.scan.end() }
        idle(800)
        compose.onNodeWithTag("top-missions").performClick(); idle()
        compose.waitUntil(6_000) { has("Done: spots 1–3 of 5") && hasTag("progress-resume") }
        assertTrue("part states after progress", textOf("part-state-0") == "Done" && textOf("part-state-1") == "Review")
        // the main button itself carries on from the progress
        assertTrue("main button", compose.onAllNodesWithText("Resume from spot 4", substring = false, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        shot("dl2_resume")
        // pack 08 frame 25: Start from spot is its own page; the spots before the pick stay incomplete
        compose.onNodeWithTag("start-from", useUnmergedTree = true).performScrollTo().performClick(); idle()
        compose.waitUntil(4_000) { hasTag("start-from-row") }
        compose.onNodeWithTag("start-chip-5", useUnmergedTree = true).performClick(); idle()
        assertTrue("skipped words: ${textOf("start-from-skipped")}", textOf("start-from-skipped") == "Spot 4 stays incomplete.")
        assertTrue(textOf("start-from-spot").startsWith("Spot 5 · Part 2 of 2"))
        shot("dl2b_start_from")
        compose.onNodeWithTag("start-from-back", useUnmergedTree = true).performClick(); idle()
        compose.waitUntil(4_000) { hasTag("mission-start") }
        // resume: the route bar starts at spot 4, in part 2
        compose.onNodeWithTag("mission-start", useUnmergedTree = true).performClick(); idle(1500)
        compose.waitUntil(6_000) { has("Spot 4 of 5") }
        assertTrue("route bar names the part: ${textOf("route-leg")}", textOf("route-leg").startsWith("Part 2 of 2"))
        shot("dl3_resumed_route")

        // start from a part instead, then clear the progress
        compose.runOnUiThread { app.scan.end() }
        idle(600)
        compose.onNodeWithTag("top-missions").performClick(); idle()
        compose.onNodeWithTag("part-start-0", useUnmergedTree = true).performScrollTo().performClick(); idle(1500)
        compose.waitUntil(6_000) { has("Spot 1 of 5") }
        compose.runOnUiThread { app.scan.end() }
        idle(600)
        compose.runOnUiThread { app.missions.clearProgress() }
        compose.waitUntil(4_000) { app.missions.progress.value == null }

        // the library keeps the saved mission after it's closed (a ground-only screen: put the demo drone down first)
        compose.runOnUiThread { app.missions.close() }
        Ds.withSim { sim ->
            Ds.field(sim, "phase").set(sim, com.dronesurvey.core.DemoSim.Phase.GROUND)
            Ds.field(sim, "height").set(sim, 0.0)
        }
        compose.waitUntil(5_000) { !app.telemetry.value.flying }
        idle(600)
        compose.onNodeWithTag("top-missions").performClick(); idle()
        compose.onNodeWithTag("mission-library", useUnmergedTree = true).performScrollTo().performClick(); idle()
        assertTrue("library lists the sample", has("Demo sample mission") && hasTag("library-saved-mark") && has("Demo · Opened"))
        shot("dl4_library")
        // pack 08 frame 20: a row opens its details; Open mission review goes back to the review
        compose.onAllNodesWithTag("library-entry", useUnmergedTree = true)[0].performClick(); idle()
        compose.waitUntil(4_000) { hasTag("library-open") }
        assertTrue(hasTag("library-rename") && hasTag("library-share") && hasTag("library-delete"))
        shot("dl5_library_details")
        compose.onNodeWithTag("library-open", useUnmergedTree = true).performClick()
        compose.waitUntil(6_000) { hasTag("mission-source") }
        compose.runOnUiThread { app.missions.close() }
        idle(600)
    }
}
