@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.Manifest
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.dronesurvey.app.data.Elevation
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.LatLon
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Acceptance M02 (Astra pack 02) on the emulator with its network switched off: the USGS ground height comes back as
 * "unknown" (null), never 0, nothing is cached, and in demo mode every KML pin is flagged as a guessed height (which
 * ArOverlay labels "height guessed"; the drawing itself is checked in ArGuessedHeightTest).
 */
@RunWith(AndroidJUnit4::class)
class ElevationOfflineTest {
    private val compose = createEmptyComposeRule(MainEffects.context())
    private val grant = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(grant).around(compose)

    private val georgetown = LatLon(38.9071, -120.8388)
    private val cacheFile get() = File(Mk.ctx.filesDir, "elevation-cache.json")
    private var scenario: ActivityScenario<MainActivity>? = null

    /** Areas saved in Going offline answer heights with no signal, so one another test left behind would read as "known". */
    private val offlineDir get() = File(Mk.ctx.filesDir, "offline-heights")

    @Before fun fresh() { Mk.resetApp(); cacheFile.delete(); offlineDir.deleteRecursively() }

    @After fun tidy() {
        runCatching { scenario?.close() }
        Mk.resetApp()
        Mk.goOnline()
        Mk.clearKml()
        cacheFile.delete()
        offlineDir.deleteRecursively()
    }

    @Test fun m02_offlineGroundHeightIsNullNotZero() {
        assertTrue("could not take the emulator off-line (svc wifi/data disable, airplane mode); the test would not test offline", Mk.goOffline())
        // a folder of its own: a lookup still finishing from the test before can write a height into the app's own cache file
        val dir = File(Mk.ctx.cacheDir, "m02-elevation").apply { deleteRecursively(); mkdirs() }
        val ctx = object : android.content.ContextWrapper(Mk.ctx) { override fun getFilesDir() = dir }
        val cacheFile = File(dir, "elevation-cache.json")
        val e = Elevation(ctx)
        assertNull("nothing cached before the lookup", e.cached(georgetown))
        val h = runBlocking { e.height(georgetown) }
        Mk.log("M02 offline height answer: $h")
        assertNull("offline ground height must be unknown (null), got $h", h)
        assertNull("an offline failure must not be cached as a height", e.cached(georgetown))
        // asked again straight away (the app re-asks as the drone moves): still unknown, not a remembered zero
        assertNull(runBlocking { e.height(georgetown) })
        val saved = if (cacheFile.exists()) cacheFile.readText() else ""
        assertFalse("the height cache on disk has an entry after an offline lookup: $saved", saved.contains("38.90710"))
        // a fresh instance (as after an app restart) has nothing either
        assertNull(Elevation(ctx).cached(georgetown))
    }

    @Test fun m02_demoPinsOfflineAreFlaggedHeightUnknown() {
        assertTrue("could not take the emulator off-line", Mk.goOffline())
        Mk.seed("""{"safetyOk":true,"demo":true,"ar":true,"map":{"base":"base:osm","footprint":true,"track":true,"kml":true,"follow":true}}""")
        Mk.writeKml("m02pins1", "M02 pins.kml", KML)
        // A closing activity from the test before can make a new app state while still online, which looks up and keeps the
        // home ground height; start this one from nothing now that the emulator is offline.
        Mk.resetApp(); cacheFile.delete(); offlineDir.deleteRecursively()
        Mk.log("M02 online before launch: ${Mk.online()}")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(30_000) {
            Mk.appOrNull()?.source?.value is DemoDrone && compose.onAllNodesWithText("DEMO", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitUntil(15_000) { Mk.app().kml.pins.value.size == 3 }
        // give the home-ground lookup and the per-pin lookups time to fail
        Thread.sleep(8000)
        compose.waitForIdle()
        Mk.shot("m02_offline_demo_pins")
        val pins = Mk.app().kml.pins.value
        Mk.log("M02 offline pins: " + pins.joinToString { "${it.name} h=${it.heightAboveHomeM} known=${it.heightKnown}" })
        assertEquals("pins from the test KML", 3, pins.size)
        for (p in pins) assertFalse("offline, pin '${p.name}' claims a known height (${p.heightAboveHomeM} m)", p.heightKnown)
        val home = Mk.app().telemetry.value.home
        assertTrue("the demo drone has a home point", home != null)
        assertNull("offline, the home ground height must be unknown", Mk.app().elevation.cached(home!!))
    }

    companion object {
        // near the demo circle's centre (Georgetown, CA), which demo mode uses when the emulator has no location
        const val KML = """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>M02 pins</name>
<Placemark><name>M02 north</name><Point><coordinates>-120.8388,38.9100,0</coordinates></Point></Placemark>
<Placemark><name>M02 east</name><Point><altitudeMode>relativeToGround</altitudeMode><coordinates>-120.8350,38.9071,10</coordinates></Point></Placemark>
<Placemark><name>M02 abs</name><Point><altitudeMode>absolute</altitudeMode><coordinates>-120.8420,38.9050</coordinates></Point></Placemark>
</Document></kml>"""
    }
}
