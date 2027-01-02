@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.graphics.RectF
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.data.AppSettings
import com.dronesurvey.app.data.KmlFile
import com.dronesurvey.app.data.SettingsStore
import com.dronesurvey.app.fork.ScanMapData
import com.dronesurvey.app.ui.ArLayersPanel
import com.dronesurvey.app.ui.ArOverlay
import com.dronesurvey.app.ui.LayersPanel
import com.dronesurvey.app.ui.MapPanel
import com.dronesurvey.app.ui.MenuCategory
import com.dronesurvey.app.ui.OverlayControls
import com.dronesurvey.app.ui.RadioLook
import com.dronesurvey.core.AirTraffic
import com.dronesurvey.core.Airport
import com.dronesurvey.core.AirportDataset
import com.dronesurvey.core.AirportKind
import com.dronesurvey.core.Airports
import com.dronesurvey.core.ArPin
import com.dronesurvey.core.ArPins
import com.dronesurvey.core.AltitudeMode
import com.dronesurvey.core.CameraFov
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CameraPose
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.FlyZone
import com.dronesurvey.core.Footprint
import com.dronesurvey.core.Geo
import com.dronesurvey.core.KmlCoord
import com.dronesurvey.core.KmlDocument
import com.dronesurvey.core.KmlGeometry
import com.dronesurvey.core.KmlPlacemark
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.NearbyAirport
import com.dronesurvey.core.Plane
import com.dronesurvey.core.RidDrone
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Tfr
import com.dronesurvey.core.WeakHistory
import com.dronesurvey.core.WeakSector
import com.dronesurvey.core.ZoneAr
import com.dronesurvey.core.ZoneCategory
import kotlin.math.abs
import kotlinx.coroutines.delay
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Q19 on the app's own camera overlay, map and two panels, joined by one real settings store, with a made-up place: each switch
 * changes its own overlay in its own view, and Declutter hides the optional ones in both while a close aircraft, a restriction
 * the drone is in and the power lines stay. What is drawn is read from the picture's pixels and the map's rendered features.
 */
@RunWith(AndroidJUnit4::class)
class OverlaySwitchesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(MainEffects.context())

    private val here = LatLon(34.0, -118.0)
    private val pose = CameraPose(here, 50.0, 0.0, -10.0)
    private val fov = CameraFov.of(DroneModel.MINI_2, CameraMode.VIDEO)
    private val problems = ArrayList<String>()
    private fun check(ok: Boolean, msg: String) { if (!ok) { problems += msg; Ds.log("PROBLEM: $msg") } }
    private fun at(bearing: Double, m: Double) = Geo.destination(here, bearing, m)

    private enum class Show { CAMERA, CAMERA_PANEL, MAP, MAP_PANEL }
    private var show by mutableStateOf(Show.CAMERA)
    private var labels by mutableStateOf(false)

    // the camera's: ahead and apart, so no mark is over another
    private val myPin = ArPin("k#0", "Pin", at(-25.0, 300.0), 20.0, true, "#FF00FF")
    private val airport = NearbyAirport(Airport("XX1", "Made Up Field", AirportKind.SMALL, at(-12.0, 900.0), null, "US"), 900.0, 348.0)
    private val zone = FlyZone(7, "Made Up Zone", ZoneCategory.RESTRICTED, center = at(0.0, 250.0), radiusM = 60.0)
    private fun planes(now: Long) = listOf(Plane("near", "N1", at(8.0, 1_500.0), null, false, 90.0, null, 0.0, category = "A7", atMs = now - 4_000),
        Plane("far", "N2", at(17.0, 6_000.0), null, false, 90.0, null, 0.0, category = "A1", atMs = now - 4_000))
    private fun drones(now: Long) = listOf(RidDrone("r1", id = "MADE-UP", pos = at(27.0, 900.0), lastMs = now - 2_000))

    // the map's: all within a couple of hundred metres of the drone
    private fun mapPlanes(now: Long) = listOf(Plane("near", "N1", at(45.0, 110.0), 900, false, 90.0, null, 0.0, category = "A7", atMs = now - 4_000),
        Plane("far", "N2", at(90.0, 110.0), 900, false, 90.0, null, 0.0, atMs = now - 4_000))
    private fun mapDrones(now: Long) = listOf(RidDrone("r1", pos = at(135.0, 110.0), lastMs = now - 2_000), RidDrone("own", pos = at(0.0, 5.0), lastMs = now - 1_000))
    private val kml = KmlFile("k", "k", true, KmlDocument("k", listOf(KmlPlacemark("Pin", null, null, AltitudeMode.CLAMP_TO_GROUND, listOf(KmlGeometry.Point(at(180.0, 90.0).let { KmlCoord(it.lat, it.lon, null) }))))))
    private fun square(bearing: Double, m: Double) = at(bearing, m).let { c -> listOf(45.0, 135.0, 225.0, 315.0).map { Geo.destination(c, it, 30.0) } }
    private val tfrs = listOf(Tfr("0/0001", null, null, listOf(listOf(45.0, 135.0, 225.0, 315.0).map { at(it, 60.0) })))
    private val weak = RadioLook("Live link 81%, steady over the last 40 s",
        WeakHistory(listOf(WeakSector(210.0, 240.0, 80.0, 140.0, 45, 3, System.currentTimeMillis() - 12 * 86_400_000L)), "Weak before: south-west, 45 samples. A record, not a range."), here)

    private fun cameraMarks(): Set<String> {
        show = Show.CAMERA; compose.waitForIdle()
        val bmp = compose.onNodeWithTag("cam").captureToImage().asAndroidBitmap()
        val now = System.currentTimeMillis()
        val d = compose.density.density
        fun near(px: Int, r: Int, g: Int, b: Int) = abs((px shr 16 and 0xFF) - r) <= 10 && abs((px shr 8 and 0xFF) - g) <= 10 && abs((px and 0xFF) - b) <= 10
        fun marked(pin: ArPin, hex: String): Boolean {
            val s = ArPins.place(pose, fov, listOf(pin), 1e9).single().screen
            check(s.inView, "test set-up: ${pin.name} isn't in the picture")
            val c = android.graphics.Color.parseColor(hex); val cx = (s.x * bmp.width).toInt(); val cy = (s.y * bmp.height).toInt(); val rr = (14 * d).toInt()
            for (y in maxOf(0, cy - rr)..minOf(bmp.height - 1, cy + rr)) for (x in maxOf(0, cx - rr)..minOf(bmp.width - 1, cx + rr))
                if (near(bmp.getPixel(x, y), c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF)) return true
            return false
        }
        val pins = AirTraffic.pins(AirTraffic.contacts(planes(now), null, drones(now), here, 50.0, null, now)).associateBy { it.id.removePrefix(AirTraffic.PIN_PREFIX) }
        var zoneLine = false
        for (y in 0 until bmp.height step 2) for (x in 0 until bmp.width step 2) if (near(bmp.getPixel(x, y), 0xE5, 0x38, 0x3B)) zoneLine = true
        return buildSet {
            if (marked(myPin, "#FF00FF")) add("pins")
            if (marked(Airports.arPins(listOf(airport), null, 50.0).single(), Airports.AR_COLOR)) add("airports")
            if (zoneLine) add("zones")
            for (k in listOf("plane:near", "plane:far", "rid:r1")) pins.getValue(k).let { if (marked(it, it.colorHex!!)) add(k) }
        }
    }

    private val mapLayers = mapOf("kml-point" to "pins", "airport-dot" to "airports", "zone-fill" to "zones", "tfr-fill" to "tfrs", "plane-dot" to "planes",
        "rid-dot" to "drones", "weak-fill" to "weak", "track" to "track", "fp-fill" to "footprint", "wire" to "wires")

    /** What the map has drawn: each overlay's name, planes and drones with how many. */
    private fun mapMarks(): Set<String> {
        val out = HashSet<String>()
        Mk.instr.runOnMainSync {
            val v = Mk.findMapView(compose.activity.window.decorView)!!
            v.getMapAsync { m ->
                for ((layer, name) in mapLayers) {
                    val n = m.queryRenderedFeatures(RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()), layer)
                    if (n.isNotEmpty()) out += if (name == "planes" || name == "drones") "$name ${n.mapNotNull { it.getStringProperty("name") }.distinct().size}" else name
                }
            }
        }
        return out
    }

    private fun waitMap(want: Set<String>, where: String) {
        show = Show.MAP; compose.waitForIdle()
        val ok = runCatching { compose.waitUntil(20_000) { mapMarks() == want } }.isSuccess
        check(ok, "$where: the map shows ${mapMarks().sorted()}, expected ${want.sorted()}")
    }

    private fun tap(panel: Show, tag: String) {
        show = panel; compose.waitForIdle()
        if (panel == Show.MAP_PANEL) { compose.onNodeWithText("Map options").performClick(); compose.waitForIdle() }
        compose.onNodeWithTag(tag).let { runCatching { it.performScrollTo() }; it.performClick() }; compose.waitForIdle()
    }

    @Test fun eachSwitchInEachViewAndDeclutterInBoth() {
        Mk.seed("""{"safetyOk":true,"demo":true,"remoteId":true,"map":{"base":"base:osm"}}""")
        val store = SettingsStore(Mk.ctx)
        compose.setContent {
            val s by store.settings.collectAsState()
            val now by produceState(System.currentTimeMillis()) { while (true) { delay(1_000); value = System.currentTimeMillis() } }
            val controls = OverlayControls(s.overlays, weak) { f -> store.update { it.withOverlays(f(it.overlays)) } }
            val contacts = AirTraffic.contacts(planes(now), null, drones(now), here, 50.0, null, now)
            Box(Modifier.fillMaxSize()) {
                MapPanel(Modifier.fillMaxSize(), s.map, Telemetry(connected = true, stateFresh = true, position = here, heightM = 50.0),
                    Footprint(square(0.0, 110.0), null, false), listOf(at(270.0, 40.0), at(270.0, 120.0)), listOf(kml), onUserMovedMap = {},
                    zones = listOf(FlyZone(7, "Made Up Zone", ZoneCategory.RESTRICTED, center = at(315.0, 110.0), radiusM = 30.0)), tfrs = tfrs,
                    airports = listOf(NearbyAirport(airport.airport.copy(position = at(160.0, 120.0)), 120.0, 160.0)), planes = mapPlanes(now), otherDrones = mapDrones(now),
                    trafficRings = mapOf("plane:near" to AirTraffic.DANGER, "plane:far" to AirTraffic.CAUTION), radio = weak,
                    scan = ScanMapData(emptyList(), true, wires = listOf(listOf(at(200.0, 120.0), at(250.0, 120.0)))))
                if (show == Show.CAMERA) Box(Modifier.fillMaxSize().background(Color.White).testTag("cam")) {
                    ArOverlay(Modifier.fillMaxSize(), pose, fov, if (s.arKml) listOf(myPin) else emptyList(), 1e9, drawSyntheticView = false,
                        extraPins = (if (s.arAirports) Airports.arPins(listOf(airport), null, 50.0) else emptyList()) + AirTraffic.pins(AirTraffic.drawn(contacts, s.arTraffic, s.arDrones)),
                        zoneLines = if (s.arZones) ZoneAr.project(pose, fov, listOf(zone)) else emptyList(),
                        // no room for labels while the marks are being looked for
                        labelArea = if (labels) null else Rect(0f, 0f, 1f, 1f))
                }
                if (show == Show.CAMERA_PANEL) ArLayersPanel(Modifier.fillMaxSize(), s.arPins, s.arAirports, s.arZones, AirportDataset("Made up", "2026-01-01", listOf(airport.airport)), 1,
                    onToggleKml = {}, onToggleAirports = { store.update { it.copy(arAirports = !it.arAirports) } }, onToggleZones = { store.update { it.copy(arZones = !it.arZones) } },
                    onAirportList = {}, onClose = {}, trafficOn = s.arTraffic, onToggleTraffic = { store.update { it.copy(arTraffic = !it.arTraffic) } }, overlays = controls)
                if (show == Show.MAP_PANEL) LayersPanel(Modifier.fillMaxSize(), s.map, { m -> store.update { it.copy(map = m) } }, overlays = controls) {}
            }
        }
        compose.waitForIdle()
        compose.waitUntil(30_000) { Mk.findMapView(compose.activity.window.decorView) != null }
        Mk.loadedStyle(Mk.mapOf(Mk.findMapView(compose.activity.window.decorView)!!))

        val camAll = setOf("pins", "airports", "zones", "plane:near", "plane:far", "rid:r1")
        // our own broadcast is in what was heard, and isn't drawn
        val mapAll = setOf("pins", "airports", "zones", "tfrs", "planes 2", "drones 1", "weak", "track", "footprint", "wires")
        cameraMarks().let { check(it == camAll, "at the start the camera shows ${it.sorted()}") }
        labels = true; compose.waitForIdle(); Ds.shot("ov_1_camera"); labels = false
        waitMap(mapAll, "at the start"); Ds.shot("ov_2_map")

        // one at a time: gone from its own view, still in the other, and back again
        for ((tag, mark) in listOf("ar-pins" to "pins", "ar-airports" to "airports", "ar-zones" to "zones", "ar-traffic" to "plane:far", "ar-drones" to "rid:r1")) {
            tap(Show.CAMERA_PANEL, tag)
            cameraMarks().let { check(it == camAll - mark, "$tag off: the camera shows ${it.sorted()}") }
            check(store.settings.value.map == AppSettings().map.copy(baseId = "base:osm"), "$tag changed the map's switches")
            tap(Show.CAMERA_PANEL, tag)
        }
        for ((tag, gone, left) in listOf(Triple("layers-airports", "airports", null), Triple("layers-planes", "planes 2", "planes 1"), Triple("layers-drones", "drones 1", null),
            Triple("layers-weak", "weak", null), Triple("layers-zones", "zones", null))) {
            tap(Show.MAP_PANEL, tag)
            waitMap(mapAll - gone + setOfNotNull(left), "$tag off")
            tap(Show.MAP_PANEL, tag)
        }
        cameraMarks().let { check(it == camAll, "after the map's switches the camera shows ${it.sorted()}") }

        // a set of its own, then Declutter from the camera's panel
        tap(Show.CAMERA_PANEL, "ar-airports"); tap(Show.MAP_PANEL, "layers-drones")
        val before = store.settings.value
        tap(Show.CAMERA_PANEL, "overlays-declutter"); Ds.shot("ov_3_decluttered_panel")
        cameraMarks().let { check(it == setOf("plane:near"), "decluttered, the camera shows ${it.sorted()}") }
        Ds.shot("ov_4_camera_decluttered")
        waitMap(setOf("tfrs", "planes 1", "wires"), "decluttered"); Ds.shot("ov_5_map_decluttered")
        check(store.settings.value.remoteIdListen && store.settings.value.arPins, "Declutter touched the listening or the AR drawing itself")
        check(SettingsStore(Mk.ctx).settings.value == store.settings.value, "the decluttered state isn't what was saved")

        // a switch used meanwhile doesn't change what comes back, here from the map's panel
        tap(Show.MAP_PANEL, "layers-zones"); Ds.shot("ov_6_map_options")
        tap(Show.MAP_PANEL, "overlays-restore")
        check(store.settings.value == before, "Restore gave ${store.settings.value.overlays.on.sorted()}, expected ${before.overlays.on.sorted()}")
        check(SettingsStore(Mk.ctx).settings.value == before, "the restored state isn't what was saved")
        cameraMarks().let { check(it == camAll - "airports", "restored, the camera shows ${it.sorted()}") }
        waitMap(mapAll - "drones 1", "restored")
        assertTrue("overlay switches: ${problems.size} problem(s): " + problems.joinToString("  ||  "), problems.isEmpty())
    }
}

/** The same in the whole app, in demo mode. */
@RunWith(AndroidJUnit4::class)
class OverlaySwitchesAppTest : DemoAppTestBase() {
    private fun mapOptions() {
        openMenu(MenuCategory.LAYERS)
        button("Map layers").performClick(); walkSettle()
        button("Map options").performClick(); walkSettle()
    }
    private fun tapTag(tag: String) { compose.onNodeWithTag(tag).let { runCatching { it.performScrollTo() }; it.performClick() }; walkSettle() }

    @Test fun theMapsOwnSwitchesLeaveTheCameraAndTheListeningAlone() {
        launch()
        val app = Ds.app()
        val start = app.settings.settings.value
        mapOptions()
        for (tag in listOf("layers-airports", "layers-tfrs", "layers-planes", "layers-drones")) tapTag(tag)
        Ds.shot("ov_app_1_map_options")
        checkFits(window(scenario!!), "Map options")
        val m = app.settings.settings.value
        check(!m.map.showAirports && !m.map.showTfrs && !m.map.showPlanes && !m.map.showDrones) { "the map's switches didn't all go off: ${m.map}" }
        check(m.copy(map = start.map) == start) { "a map switch changed something outside the map" }
        for (tag in listOf("layers-airports", "layers-tfrs", "layers-planes", "layers-drones")) tapTag(tag)
        check(app.settings.settings.value == start) { "switching them back didn't give the same settings" }
        assertNoProblems("the map's switches")
    }

    @Test fun declutterFromTheCameraAndRestoreFromTheMap() {
        launch()
        val app = Ds.app()
        openMenuTool(MenuCategory.CAMERA, "menu-ar-layers")
        compose.waitUntil(5_000) { tagUp("ar-layers") }
        assumeTrue("FlyScreen doesn't hand the panels their overlay controls yet", tagUp("overlays-declutter"))
        val start = app.settings.settings.value
        checkFits(window(scenario!!), "Camera overlays")
        tapTag("overlays-declutter")
        check(app.settings.settings.value.overlays.let { it.decluttered && it.on.isEmpty() }) { "Declutter left ${app.settings.settings.value.overlays.on}" }
        compose.onNodeWithContentDescription("Close").performClick(); walkSettle()
        Ds.shot("ov_app_2_camera_decluttered")
        compose.onNodeWithTag("pip-map").performClick(); compose.waitUntil(10_000) { tagUp("pip-video") }
        Thread.sleep(2_000); Ds.shot("ov_app_3_map_decluttered")
        mapOptions(); tapTag("overlays-restore")
        check(app.settings.settings.value == start) { "Restore didn't bring back the same settings" }
        desc("Close").performClick(); walkSettle(); Ds.shot("ov_app_4_map_restored")
        assertNoProblems("declutter and restore")
    }
}
