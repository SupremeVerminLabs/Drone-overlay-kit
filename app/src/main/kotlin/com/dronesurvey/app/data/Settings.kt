package com.dronesurvey.app.data

import android.content.Context
import com.dronesurvey.core.GoogleTiles
import com.dronesurvey.core.GroundHeight
import com.dronesurvey.core.MapLayers
import com.dronesurvey.core.OverlaySet
import com.dronesurvey.core.OverlaySwitch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

data class MapSettings(
    val baseId: String = "base:topo",
    /** Lidar layer id to opacity, for the layers that are on. */
    val lidarOn: Map<String, Float> = emptyMap(),
    val showFootprint: Boolean = true,
    val showTrack: Boolean = true,
    val showKml: Boolean = true,
    val follow: Boolean = true,
    /** DJI fly zones on the map. */
    val showZones: Boolean = true,
    /** The map's own switches for what the camera has its own for ([AppSettings.arAirports] and the rest). Drawing only. */
    val showAirports: Boolean = true,
    val showTfrs: Boolean = true,
    val showPlanes: Boolean = true,
    val showDrones: Boolean = true,
    /** "Weak here before" from earlier flights' link records (core RadioHistory.kt). */
    val showWeakLink: Boolean = true,
    /** How far the take-off spot is above the ground below it (a deck or rooftop), in metres; 0 for normal ground. */
    val takeoffAboveGroundM: Double = 0.0,
    /** The pilot's own Google Maps Platform key, for the Google satellite background (core GoogleTiles); "" for none. */
    val googleKey: String = "",
)

data class AppSettings(
    val map: MapSettings = MapSettings(),
    val arPins: Boolean = true,
    val arMaxRangeM: Double = 3000.0,
    /** Airport reference points over the video (and on the map), from the bundled airport list (pack 06 frames 08-11). */
    val arAirports: Boolean = true,
    /** DJI fly-zone boundaries over the video. Only the drawing: DJI's warnings show whether this is on or off. */
    val arZones: Boolean = true,
    /** Planes (online feed, AirSense) as pins over the video, and other drones (Remote ID). Drawing only; their warnings show either way. */
    val arTraffic: Boolean = true,
    val arDrones: Boolean = true,
    /** KML and My spots pins over the video; [arPins] is the whole AR drawing. */
    val arKml: Boolean = true,
    /** While decluttered: the overlays that were on before, for Restore. Null: not decluttered. */
    val overlaysBefore: Set<OverlaySwitch>? = null,
    /** What is drawn over the video: STANDARD, SURVEY (adds the survey viewport) or CLEAN (nothing). */
    val videoView: String = "STANDARD",
    val safetyAcknowledged: Boolean = false,
    val demo: Boolean = false,
    /** Let go of the remote's USB link when switching away, so DJI Fly can use it; take it back on return. */
    val freeRemoteOnLeave: Boolean = true,
    /**
     * The Contrast appearance (Menu › Settings › Bright-sun colours): black panels, white text and outlines for full sun. Kept as
     * its own flag so older saved settings keep working; [appearance] holds the pilot's pick and [look] is what shows.
     */
    val brightSun: Boolean = false,
    /** Outdoor (default), Contrast or Amber (Astra pack 13). Set it with ui/Theme.kt setAppearance, which keeps [brightSun] in step. */
    val appearance: Appearance = Appearance.OUTDOOR,
    /** Framing lines over the video: NONE, THIRDS, THIRDS_DIAG or CENTER (drawn by the app, not the drone). */
    val cameraGrid: String = "NONE",
    /** Survey log: save a record for each photo and samples for each video clip (on the phone only). Off deletes nothing. */
    val surveySave: Boolean = true,
    /** Survey strip on the flying screen (position, heights, camera angles). Showing it doesn't change logging. */
    val surveyStrip: Boolean = false,
    /** Clean view's way back (tap the left or right half of the picture) has been explained once (pack 07 frame 03). */
    val cleanExplained: Boolean = false,
    /** Synthetic view: how strongly the drawn ground covers the video, percent (40, 70 or 100 = full, for fog). */
    val syntheticOpacity: Int = 70,
    /** Send crash reports: off until the pilot says yes (first-run guide or Menu > Settings). */
    val crashReports: Boolean = false,
    /** Automated sticks may fly a whole scan line at a steady speed with photos on the way (LineSupervisor). Off until tried in DJI's simulator. */
    val flyThroughLines: Boolean = false,
    /** Two on-screen sticks that fly through automated sticks. Off until the pilot turns it on. */
    val screenSticks: Boolean = false,
    /** Return along my path (virtual sticks back along the recorded track). Off until the pilot turns it on: untested in real flight. */
    val retraceReturn: Boolean = false,
    /** Top speed for automated flight, m/s; each drone keeps it inside its own limit (core/AutoSpeed.kt). */
    val autoTopSpeedMs: Double = com.dronesurvey.core.AutoSpeed.DEFAULT_MS,
    /** Automated flight slows for what the front sensors see (off unless the pilot turns it on; core/AutoSpeed.kt). */
    val obstacleSlow: Boolean = false,
    /** Smooth, Normal or Sport: how automated flight speeds up, brakes, turns and climbs (core/AutoSpeed.kt FlightFeel). */
    val autoFeel: String = com.dronesurvey.core.FlightFeel.NORMAL.name,
    /** Fight wind: ask for more than Top speed, up to the drone's most, to hold Top speed over the ground (off by default). */
    val fightWind: Boolean = false,
    /** Listen for other drones' Remote ID broadcasts (Bluetooth and Wi-Fi). Off until the pilot turns it on in Menu > Safety > Other drones. */
    val remoteIdListen: Boolean = false,
    /** Telemetry to a laptop (MAVLink over Wi-Fi): where to send, "" for this Wi-Fi's broadcast. Sending itself is never remembered. */
    val mavlinkTarget: String = "",
    /** Live stream: the RTMP address the pilot typed last (it holds their stream key, so it stays on the phone). */
    val liveUrl: String = "",
    /** Flight gauges (core/FlightGauges.kt) the pilot turned off, by HudGauge name; the rest show when they have something to show. */
    val hudOff: Set<String> = emptySet(),
    /** The small 3D obstacle sensor view on the flight screen (Menu > Aircraft > Obstacle sensors). Off until the pilot turns it on. */
    val obstacles3d: Boolean = false,
    /** Menu > Aircraft > Battery power shows live watts and the graph: off until the pilot turns it on. */
    val powerTab: Boolean = false,
    /** Local data mode (Menu › Settings): the app's own internet use stops; saved maps and heights still work. DJI's SDK isn't touched. */
    val localData: Boolean = false,
    /** People and vehicle spotting on the live video (on the phone only); off until the pilot turns it on. */
    val spotting: Boolean = false,
    /** Flight instruments over the video (Menu › Camera › Camera overlays, ui/CockpitUi.kt): off until the pilot turns them on. */
    val cockpit: Boolean = false,
    /**
     * First run (ui/FirstRunUi.kt, core/FirstRun.kt) is finished. True unless this is a new install: settings saved before
     * first run existed count as finished, so an update never sends an existing pilot through it.
     */
    val firstRunDone: Boolean = true,
    /** The first-run step to resume at if the app closed part way (core FirstRun.Step name), "" when none. */
    val firstRunStep: String = "",
    /** The first-run safety review the pilot accepted (core FirstRun.SAFETY_VERSION), 0 for none; and when, phone time ms. */
    val safetyReviewVersion: Int = 0,
    val safetyReviewAtMs: Long = 0L,
) {
    /** The appearance that shows: [brightSun] always means Contrast (so a bright-sun flag set on its own still wins). */
    val look: Appearance get() = when {
        brightSun -> Appearance.CONTRAST
        appearance == Appearance.CONTRAST -> Appearance.OUTDOOR
        else -> appearance
    }

    /** Every optional overlay's switch, in both views, as one set. */
    val overlays: OverlaySet get() = OverlaySet(OverlaySwitch.entries.filterTo(HashSet()) { s ->
        when (s) {
            OverlaySwitch.CAM_PINS -> arKml; OverlaySwitch.CAM_AIRPORTS -> arAirports; OverlaySwitch.CAM_ZONES -> arZones
            OverlaySwitch.CAM_PLANES -> arTraffic; OverlaySwitch.CAM_DRONES -> arDrones
            OverlaySwitch.MAP_PINS -> map.showKml; OverlaySwitch.MAP_AIRPORTS -> map.showAirports; OverlaySwitch.MAP_ZONES -> map.showZones
            OverlaySwitch.MAP_TFRS -> map.showTfrs; OverlaySwitch.MAP_PLANES -> map.showPlanes; OverlaySwitch.MAP_DRONES -> map.showDrones
            OverlaySwitch.MAP_WEAK_LINK -> map.showWeakLink; OverlaySwitch.MAP_TRACK -> map.showTrack; OverlaySwitch.MAP_FOOTPRINT -> map.showFootprint
        }
    }, overlaysBefore)

    fun withOverlays(o: OverlaySet): AppSettings {
        fun on(s: OverlaySwitch) = s in o.on
        return copy(arKml = on(OverlaySwitch.CAM_PINS), arAirports = on(OverlaySwitch.CAM_AIRPORTS), arZones = on(OverlaySwitch.CAM_ZONES),
            arTraffic = on(OverlaySwitch.CAM_PLANES), arDrones = on(OverlaySwitch.CAM_DRONES), overlaysBefore = o.before,
            map = map.copy(showKml = on(OverlaySwitch.MAP_PINS), showAirports = on(OverlaySwitch.MAP_AIRPORTS), showZones = on(OverlaySwitch.MAP_ZONES),
                showTfrs = on(OverlaySwitch.MAP_TFRS), showPlanes = on(OverlaySwitch.MAP_PLANES), showDrones = on(OverlaySwitch.MAP_DRONES),
                showWeakLink = on(OverlaySwitch.MAP_WEAK_LINK), showTrack = on(OverlaySwitch.MAP_TRACK), showFootprint = on(OverlaySwitch.MAP_FOOTPRINT)))
    }
}

/**
 * The app's three colour sets (Astra pack 13): Outdoor is the sunlight-first default, Contrast is pure black and white with
 * saturated signal colours for glare or polarised glasses, Amber is dim warm colours for dusk. Warnings and Stop stay
 * readable in all three (danger text stays white on red).
 */
enum class Appearance(val label: String) {
    OUTDOOR("Outdoor"), CONTRAST("Contrast"), AMBER("Amber");

    companion object {
        fun of(name: String?): Appearance = entries.firstOrNull { it.name == name } ?: OUTDOOR
    }
}

/** Saved choices. Small, so it's one JSON string in SharedPreferences. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _s = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _s

    fun update(f: (AppSettings) -> AppSettings) {
        val old = _s.value; val n = f(old); _s.value = n
        // who switched the video view: the fog view has been seen going back to Standard with no tap (unsolved)
        if (old.videoView != n.videoView) {
            val line = "${old.videoView}>${n.videoView}@" + System.identityHashCode(this) + " " + Throwable().stackTrace.drop(1).take(14)
                .joinToString(" < ") { "${it.className.substringAfterLast('.')}:${it.lineNumber}" }
            android.util.Log.i("DS-TREE", "view $line")
            // also kept here: the phone's log has often rolled over by the time CI saves it
            synchronized(viewChanges) { viewChanges.add(line); if (viewChanges.size > 6) viewChanges.removeAt(0) }
        }
        runCatching { prefs.edit().putString("json", toJson(n).toString()).apply() }
    }

    companion object {
        val viewChanges = mutableListOf<String>()
    }

    private fun load(): AppSettings = runCatching {
        // nothing saved yet: a new install, so first run shows
        val o = JSONObject(prefs.getString("json", null) ?: return AppSettings(firstRunDone = false))
        val m = o.optJSONObject("map") ?: JSONObject()
        val lidar = m.optJSONObject("lidar")?.let { l -> l.keys().asSequence().filter { MapLayers.byId(it) != null }.associateWith { l.getDouble(it).toFloat() } } ?: emptyMap()
        AppSettings(
            map = MapSettings(
                baseId = m.optString("base", "base:topo").takeIf { MapLayers.byId(it) != null || it == GoogleTiles.ID } ?: "base:topo",
                googleKey = m.optString("gkey", ""),
                lidarOn = lidar, showFootprint = m.optBoolean("footprint", true), showTrack = m.optBoolean("track", true),
                showKml = m.optBoolean("kml", true), follow = m.optBoolean("follow", true),
                takeoffAboveGroundM = m.optDouble("takeoffAgl", 0.0).takeIf { it.isFinite() }?.coerceIn(0.0, GroundHeight.MAX_TAKEOFF_AGL_M) ?: 0.0,
                showZones = m.optBoolean("zones", true),
                // one switch did both views before the map had its own
                showAirports = m.optBoolean("airports", o.optBoolean("arAirports", true)),
                showTfrs = m.optBoolean("tfrs", true), showPlanes = m.optBoolean("planes", true), showDrones = m.optBoolean("drones", true),
                showWeakLink = m.optBoolean("weakLink", true),
            ),
            arPins = o.optBoolean("ar", true), arMaxRangeM = o.optDouble("arRange", 3000.0),
            arAirports = o.optBoolean("arAirports", true), arZones = o.optBoolean("arZones", true), arTraffic = o.optBoolean("arTraffic", true),
            arDrones = o.optBoolean("arDrones", o.optBoolean("arTraffic", true)), arKml = o.optBoolean("arKml", true),
            overlaysBefore = o.optJSONArray("overlaysBefore")?.let { a -> (0 until a.length()).mapNotNull { OverlaySwitch.of(a.optString(it)) }.toSet() },
            videoView = com.dronesurvey.core.VideoView.of(o.optString("videoView", "STANDARD")).name,
            safetyAcknowledged = o.optBoolean("safetyOk", false), demo = o.optBoolean("demo", false),
            freeRemoteOnLeave = o.optBoolean("freeRemote", true), brightSun = o.optBoolean("sun", false),
            // settings saved before appearances existed have only "sun": Contrast if it was on, else Outdoor
            appearance = if (o.has("appearance")) Appearance.of(o.optString("appearance")) else if (o.optBoolean("sun", false)) Appearance.CONTRAST else Appearance.OUTDOOR,
            cameraGrid = o.optString("grid", "NONE").takeIf { it in GRIDS } ?: "NONE",
            surveySave = o.optBoolean("surveySave", true), surveyStrip = o.optBoolean("surveyStrip", false),
            cleanExplained = o.optBoolean("cleanExplained", false),
            syntheticOpacity = o.optInt("synthOpacity", 70).takeIf { it in SYNTH_OPACITY } ?: 70,
            crashReports = o.optBoolean("crashReports", false),
            flyThroughLines = o.optBoolean("lines", false),
            screenSticks = o.optBoolean("screenSticks", false),
            obstacles3d = o.optBoolean("obstacles3d", false),
            retraceReturn = o.optBoolean("retrace", false),
            autoTopSpeedMs = o.optDouble("autoTopMs", com.dronesurvey.core.AutoSpeed.DEFAULT_MS).takeIf { it.isFinite() } ?: com.dronesurvey.core.AutoSpeed.DEFAULT_MS,
            obstacleSlow = o.optBoolean("obstacleSlow", false),
            autoFeel = com.dronesurvey.core.FlightFeel.of(o.optString("autoFeel", "")).name,
            fightWind = o.optBoolean("fightWind", false),
            remoteIdListen = o.optBoolean("remoteId", false),
            mavlinkTarget = o.optString("mavlinkTarget", ""),
            liveUrl = o.optString("liveUrl", ""),
            hudOff = o.optJSONArray("hudOff")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { com.dronesurvey.core.HudGauge.of(it) != null }.toSet() } ?: emptySet(),
            powerTab = o.optBoolean("powerTab", false),
            localData = o.optBoolean("localData", false),
            spotting = o.optBoolean("spotting", false),
            cockpit = o.optBoolean("cockpit", false),
            firstRunDone = com.dronesurvey.core.FirstRun.doneOnLoad(savedSettings = true, savedFlag = if (o.has("firstRun")) o.optBoolean("firstRun", true) else null),
            firstRunStep = o.optString("firstRunStep", ""),
            safetyReviewVersion = o.optInt("safetyVer", 0), safetyReviewAtMs = o.optLong("safetyAt", 0L),
        )
    }.getOrDefault(AppSettings())

    private fun toJson(s: AppSettings) = JSONObject()
        .put("map", JSONObject().put("base", s.map.baseId).put("lidar", JSONObject().apply { s.map.lidarOn.forEach { (k, v) -> put(k, v.toDouble()) } })
            .put("footprint", s.map.showFootprint).put("track", s.map.showTrack).put("kml", s.map.showKml).put("follow", s.map.follow).put("takeoffAgl", s.map.takeoffAboveGroundM).put("zones", s.map.showZones)
            .put("airports", s.map.showAirports).put("tfrs", s.map.showTfrs).put("planes", s.map.showPlanes).put("drones", s.map.showDrones).put("weakLink", s.map.showWeakLink).put("gkey", s.map.googleKey))
        .put("ar", s.arPins).put("arRange", s.arMaxRangeM).put("arAirports", s.arAirports).put("arZones", s.arZones).put("arTraffic", s.arTraffic)
        .put("arDrones", s.arDrones).put("arKml", s.arKml).putOpt("overlaysBefore", s.overlaysBefore?.let { b -> org.json.JSONArray(b.map { it.name }) }).put("videoView", s.videoView).put("safetyOk", s.safetyAcknowledged).put("demo", s.demo).put("freeRemote", s.freeRemoteOnLeave).put("sun", s.brightSun).put("appearance", s.appearance.name).put("grid", s.cameraGrid)
        .put("surveySave", s.surveySave).put("surveyStrip", s.surveyStrip).put("cleanExplained", s.cleanExplained)
        .put("synthOpacity", s.syntheticOpacity).put("crashReports", s.crashReports).put("lines", s.flyThroughLines)
        .put("screenSticks", s.screenSticks).put("obstacles3d", s.obstacles3d).put("retrace", s.retraceReturn).put("autoTopMs", s.autoTopSpeedMs).put("obstacleSlow", s.obstacleSlow).put("autoFeel", s.autoFeel).put("fightWind", s.fightWind).put("remoteId", s.remoteIdListen).put("mavlinkTarget", s.mavlinkTarget).put("liveUrl", s.liveUrl)
        .put("hudOff", org.json.JSONArray(s.hudOff.sorted())).put("powerTab", s.powerTab).put("localData", s.localData)
        .put("spotting", s.spotting).put("cockpit", s.cockpit)
        .put("firstRun", s.firstRunDone).put("firstRunStep", s.firstRunStep).put("safetyVer", s.safetyReviewVersion).put("safetyAt", s.safetyReviewAtMs)
}

/** The synthetic view's three strengths over the video, percent. */
val SYNTH_OPACITY = listOf(40, 70, 100)

/** The framing grids the camera settings panel offers, with their labels. */
val GRIDS = linkedMapOf("NONE" to "Off", "THIRDS" to "Thirds", "THIRDS_DIAG" to "Thirds + diagonals", "CENTER" to "Centre")
