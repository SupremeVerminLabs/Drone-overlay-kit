@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.MapLayers
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.maplibre.android.maps.MapView

/**
 * Phone maps (docs/PHONE_MAP.md) in demo mode: a .dsmap built here around the demo drone opens from Map layers ›
 * Background, shows on the map over the background and under the lidar layers, switches off, and is removed. A file
 * that isn't a phone map is refused with a reason.
 */
@RunWith(AndroidJUnit4::class)
class PhoneMapAppTest {
    private val compose = createEmptyComposeRule(MainEffects.context())
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(compose)
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun clear() { File(Mk.ctx.filesDir, "maps").deleteRecursively() }
    @Before fun fresh() { Mk.resetApp(); clear() }
    @After fun tidy() { runCatching { scenario?.close() }; Mk.resetApp(); clear() }

    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun has(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun idle(ms: Long = 600) { compose.waitForIdle(); Thread.sleep(ms) }

    /** The map on screen now: the activity can be rebuilt during a test (a new MapView, a new style), so it is looked up each time. */
    private fun currentMap(): org.maplibre.android.maps.MapLibreMap {
        var v: MapView? = null
        compose.waitUntil(20_000) { scenario!!.onActivity { v = Mk.findMapView(it.window.decorView) }; v != null }
        return Mk.mapOf(v!!).also { Mk.loadedStyle(it) }
    }

    /** Waits for [ok] on the map; if it never comes, fails with the map's layers and the app's phone map log lines. */
    private fun waitFor(what: String, ok: (org.maplibre.android.maps.MapLibreMap) -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < end) { compose.waitForIdle(); if (ok(currentMap())) return; Thread.sleep(250) }
        Mk.shot("pm_fail")
        val map = currentMap()
        val log = Mk.shell("logcat -d -s DroneSurvey/PhoneMap:*").lines().takeLast(20).joinToString(" | ")
        throw AssertionError("$what: not after 20 s. Maps ${Mk.app().phoneMaps.maps.value.map { it.id to it.visible }}; " +
            "layers ${Mk.layers(map).map { it.id }}; sources ${Mk.sourceIds(map)}; log: $log")
    }

    /** A 400 × 300 picture (yellow and blue squares, see-through edge) over about 300 × 225 m centred on [c]. */
    private fun buildMap(c: LatLon): File {
        val bmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val g = Canvas(bmp); val paint = Paint()
        for (y in 0 until 6) for (x in 0 until 8) {
            paint.color = if ((x + y) % 2 == 0) Color.rgb(230, 200, 40) else Color.rgb(40, 90, 200)
            g.drawRect(x * 50f, y * 50f, x * 50f + 50, y * 50f + 50, paint)
        }
        paint.color = Color.TRANSPARENT; paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        g.drawRect(0f, 0f, 400f, 20f, paint)
        val pic = ByteArrayOutputStream().also {
            @Suppress("DEPRECATION") bmp.compress(if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, 85, it)
        }.toByteArray()
        val dLat = 112.5 / 111_000.0; val dLon = 150.0 / (111_000.0 * Math.cos(Math.toRadians(c.lat)))
        val n = c.lat + dLat; val s = c.lat - dLat; val w = c.lon - dLon; val e = c.lon + dLon
        val json = """{"format":"dronesurvey-map","version":1,"name":"Test field","createdBy":"Emulator test","createdAt":"2026-12-29T00:00:00Z",
            "source":"Overhead picture","date":"2026-12-20","image":"map.webp","width":400,"height":300,"metresPerPixel":0.75,
            "corners":[{"lat":$n,"lon":$w},{"lat":$n,"lon":$e},{"lat":$s,"lon":$e},{"lat":$s,"lon":$w}]}"""
        val f = File(Mk.ctx.cacheDir, "test-field.dsmap")
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("map.json")); z.write(json.toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("map.webp")); z.write(pic); z.closeEntry()
        }
        return f
    }

    @Test fun phoneMapOpensShowsOnTheMapAndIsRemoved() {
        Mk.seed("""{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","footprint":true,"track":true,"kml":true,"follow":true}}""")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(30_000) { Mk.appOrNull()?.source?.value is DemoDrone && Mk.app().telemetry.value.position != null }
        idle()
        currentMap()

        compose.onNodeWithText("Menu").performClick(); idle()
        compose.onNodeWithTag("menu-cat-layers").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Map layers").performClick(); idle()
        compose.onNodeWithTag("pmap-open", useUnmergedTree = true).performScrollTo()
        idle()
        Mk.shot("pm1_layers_empty")

        // not a map: refused with a reason, nothing added
        val bad = File(Mk.ctx.cacheDir, "bad.dsmap").apply { writeText("hello") }
        compose.runOnUiThread { Mk.app().phoneMaps.import(Uri.fromFile(bad)) }
        compose.waitUntil(10_000) { hasTag("pmap-message") }
        assertTrue(has("isn't a phone map"))
        assertTrue(Mk.app().phoneMaps.maps.value.isEmpty())

        // the picker is the system's; hand the file over the way the picker would
        val file = buildMap(Mk.app().telemetry.value.position!!)
        compose.runOnUiThread { Mk.app().phoneMaps.import(Uri.fromFile(file)) }
        compose.waitUntil(10_000) { Mk.app().phoneMaps.maps.value.size == 1 }
        val id = "pmap:" + Mk.app().phoneMaps.maps.value[0].id
        compose.waitUntil(10_000) { has("Added Test field") && hasTag("pmap-row") }
        idle()
        compose.onNodeWithTag("pmap-row", useUnmergedTree = true).performScrollTo(); idle()
        Mk.shot("pm2_layers_with_map")

        // on the map: over every background, under the first lidar layer
        waitFor("$id on the map") { m -> Mk.layers(m).any { it.id == id } }
        val order = Mk.layers(currentMap()).map { it.id }
        val at = order.indexOf(id)
        assertTrue("phone map over the backgrounds: $order", MapLayers.bases.all { order.indexOf(it.id) < at })
        assertTrue("phone map under the lidar: $order", order.indexOf(MapLayers.lidar.first().id) > at)
        assertTrue(Mk.sourceIds(currentMap()).contains(id))

        compose.onNodeWithContentDescription("Close").performClick(); idle(2500)
        Mk.shot("pm3_map_with_phone_map")

        // switched off: gone from the map; Remove: gone from the list and the phone
        compose.onNodeWithText("Menu").performClick(); idle()
        compose.onNodeWithTag("menu-cat-layers").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Map layers").performClick(); idle()
        compose.onNodeWithTag("pmap-row", useUnmergedTree = true).performScrollTo().performClick(); idle()
        assertEquals(false, Mk.app().phoneMaps.maps.value[0].visible)
        waitFor("$id off the map") { m -> Mk.layers(m).none { it.id == id } }
        compose.onNodeWithTag("pmap-remove", useUnmergedTree = true).performScrollTo().performClick(); idle()
        assertTrue(Mk.app().phoneMaps.maps.value.isEmpty())
        assertTrue(File(Mk.ctx.filesDir, "maps").listFiles().orEmpty().none { it.name.endsWith(".pic") })
        file.delete(); bad.delete()
    }
}
