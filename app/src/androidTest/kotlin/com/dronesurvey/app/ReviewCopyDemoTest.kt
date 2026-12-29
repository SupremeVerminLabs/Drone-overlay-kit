@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Models on the phone (Woodlands phase 1, docs/REVIEW_PACKAGE.md), in demo mode: the sheet is ground only, a review copy built
 * here opens to its summary (A01), then points, ground with its gaps, and the swipe between lined-up layers; when the demo
 * drone takes off the sheet closes by itself. Nothing flies because of it.
 */
@RunWith(AndroidJUnit4::class)
class ReviewCopyDemoTest {
    private val setup = object : ExternalResource() {
        override fun before() {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
                """{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","lidar":{},"footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
        }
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
    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun tap(tag: String) { compose.onNodeWithTag(tag, useUnmergedTree = true).performClick(); idle() }
    /** For controls in a column that scrolls (the side column, the sheet body). */
    private fun tapScrolled(tag: String) { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo().performClick(); idle() }

    /** A small synthetic copy: a hill of coloured points, a ground grid with a hole, both lined up, scale approximate. */
    private fun buildCopy(): File {
        val n = 6000
        val pts = ByteBuffer.allocate(8 + n * 16).order(ByteOrder.LITTLE_ENDIAN).put("DSPT".toByteArray()).putInt(n)
        for (i in 0 until n) {
            val x = (i % 80) * 1.25f; val y = (i / 80) * 0.7f
            val z = (6 + 4 * sin(x / 15.0) * cos(y / 12.0)).toFloat() + if (i % 7 == 0) 8f else 0f
            pts.putFloat(x).putFloat(y).putFloat(z).put((40 + i % 60).toByte()).put((120 + i % 90).toByte()).put(60).put(0)
        }
        val cols = 50; val rows = 26
        val gr = ByteBuffer.allocate(24 + cols * rows * 4).order(ByteOrder.LITTLE_ENDIAN).put("DSGR".toByteArray())
            .putInt(cols).putInt(rows).putFloat(2f).putFloat(0f).putFloat(52f)
        for (r in 0 until rows) for (c in 0 until cols) gr.putFloat(if (c in 20..28 && r in 8..14) Float.NaN else (5 + 3 * sin(c / 8.0)).toFloat())
        val json = """{ "format": "dronesurvey-review", "version": 1, "name": "Test hillside", "createdBy": "Emulator test",
            "createdAt": "2026-12-27T08:00:00Z", "scale": "approximate", "crs": null, "origin": { "lat": 38.9, "lon": -120.8, "altM": 820 },
            "bounds": { "minX": 0, "minY": 0, "minZ": 0, "maxX": 100, "maxY": 52, "maxZ": 20 },
            "layers": [
              { "id": "pts", "kind": "points", "name": "Photo", "file": "points.bin", "source": "Photos", "date": "2026-11-02", "aligned": true, "notes": "" },
              { "id": "gnd", "kind": "ground", "name": "Ground", "file": "ground.bin", "source": "USGS 3DEP lidar", "date": "2021-05-01", "aligned": true, "notes": "" }
            ], "findings": [] }"""
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = File(ctx.cacheDir, "test-hillside.dsreview")
        ZipOutputStream(f.outputStream()).use { z ->
            for ((k, v) in listOf("review.json" to json.toByteArray(), "points.bin" to pts.array(), "ground.bin" to gr.array())) {
                z.putNextEntry(ZipEntry(k)); z.write(v); z.closeEntry()
            }
        }
        return f
    }

    @Test fun reviewCopyOpensOnTheGroundAndClosesOnTakeoff() {
        Thread.sleep(6000)
        val copy = buildCopy()
        compose.onNodeWithTag("top-missions").performClick(); idle()
        if (Ds.app().telemetry.value.flying) {
            tapScrolled("mission-models")
            assertTrue("Models opened in the air", !hasTag("review-panel"))
        }
        Ds.withSim { sim ->
            Ds.field(sim, "phase").set(sim, com.dronesurvey.core.DemoSim.Phase.GROUND)
            Ds.field(sim, "height").set(sim, 0.0)
        }
        compose.waitUntil(5_000) { !Ds.app().telemetry.value.flying }
        idle(1500)
        if (!hasTag("mission-models")) { compose.onNodeWithTag("top-missions").performClick(); idle() }
        tapScrolled("mission-models")
        compose.waitUntil(5_000) { hasTag("review-panel") }
        assertTrue(hasTag("review-pick"))
        // the picker is the system's; hand the copy over the way the picker would
        compose.runOnUiThread { Ds.app().reviews.open(Uri.fromFile(copy)) }
        compose.waitUntil(15_000) { hasTag("review-open") }
        idle()
        assertTrue(has("Test hillside"))
        assertTrue("approximate copies say About", has("About 328"))
        assertTrue(hasTag("review-location"))
        shot("rv1_summary")

        tap("review-open")
        compose.waitUntil(5_000) { hasTag("review-points-view") }
        idle(1500)
        shot("rv2_points")
        tapScrolled("review-colors"); idle(1000)
        assertTrue(has("Blue is low"))

        tap("review-tab-ground")
        compose.waitUntil(5_000) { hasTag("review-ground-view") }
        assertTrue("the hole in the ground is reported, not filled", hasTag("review-gaps"))
        idle(1000)
        shot("rv3_ground")

        tap("review-tab-compare")
        compose.waitUntil(5_000) { hasTag("review-swipe") }
        assertTrue("different years", hasTag("review-years"))
        assertTrue(hasTag("review-scale-bar"))
        idle(1000)
        shot("rv4_compare")

        // take off: the sheet closes by itself, back to the flight screen
        Ds.withSim { sim -> Ds.field(sim, "phase").set(sim, com.dronesurvey.core.DemoSim.Phase.HOVER); Ds.field(sim, "height").set(sim, 10.0) }
        compose.waitUntil(10_000) { !hasTag("review-panel") }
        copy.delete()
    }
}
