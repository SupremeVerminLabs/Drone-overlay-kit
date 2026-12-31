package com.dronesurvey.core

/*
 * The camera's photo and video settings, as DJI Fly offers them on the Mini 2 and Mavic Air 2, in plain Kotlin.
 *
 * Option ids are the names of DJI Mobile SDK 4.18 enum values (SettingsDefinitions.*), so the DJI side can map them back with
 * valueOf(). Which options each drone has comes from DJI's spec sheets for the two drones; once a real drone is linked, what it
 * reports (its current values, the ranges it lists, and the settings it refuses to report) wins over the spec sheet.
 * Nothing is hidden: an option a drone can't use is shown greyed with the reason.
 */

enum class CamGroup(val label: String) { PHOTO("Photo"), VIDEO("Video"), EXPOSURE("Exposure"), MORE("More") }

enum class CamKey(val label: String, val group: CamGroup) {
    /** Digital zoom, shown on both the Photo and Video tabs. Values "1", "2", "4" (and others the drone reports, like "3"). */
    ZOOM("Digital zoom", CamGroup.PHOTO),
    PHOTO_MODE("Photo mode", CamGroup.PHOTO),
    PHOTO_FORMAT("Format", CamGroup.PHOTO),
    ASPECT("Aspect ratio", CamGroup.PHOTO),
    BURST_COUNT("Burst count", CamGroup.PHOTO),
    AEB_COUNT("AEB frames", CamGroup.PHOTO),
    INTERVAL_SEC("Timed shot interval", CamGroup.PHOTO),
    VIDEO_MODE("Video mode", CamGroup.VIDEO),
    RES_FPS("Resolution and frame rate", CamGroup.VIDEO),
    COLOR("Colour", CamGroup.VIDEO),
    CODEC("Coding format", CamGroup.VIDEO),
    VIDEO_FORMAT("File format", CamGroup.VIDEO),
    EXPOSURE_MODE("Exposure", CamGroup.EXPOSURE),
    ISO("ISO", CamGroup.EXPOSURE),
    SHUTTER("Shutter", CamGroup.EXPOSURE),
    EV("EV", CamGroup.EXPOSURE),
    WB("White balance", CamGroup.EXPOSURE),
    WB_KELVIN("Colour temperature", CamGroup.EXPOSURE),
    METERING("Metering", CamGroup.EXPOSURE),
    AE_LOCK("AE lock", CamGroup.EXPOSURE),
    STORAGE("Save to", CamGroup.MORE),
    HISTOGRAM("Histogram", CamGroup.MORE),
    ANTI_FLICKER("Anti-flicker", CamGroup.MORE),
    VIDEO_STANDARD("Video standard", CamGroup.MORE),
    ;
    /** On/off settings, shown as a switch. Their values are [ON] and [OFF]. */
    val toggle: Boolean get() = this == AE_LOCK || this == HISTOGRAM

    companion object {
        const val ON = "ON"
        const val OFF = "OFF"
    }
}

/** One choice of a setting. [unavailable] says why it can't be picked on this drone (null: it can). */
data class CamOption(val id: String, val label: String, val unavailable: String? = null)

/** A setting as the panel shows it. */
data class CamSetting(
    val key: CamKey,
    val options: List<CamOption>,
    /** Current option id; null while not known. */
    val value: String?,
    /** Why the whole setting can't be used on this drone (null: it can). */
    val unavailable: String? = null,
    /** Why it can't be changed right now, though the drone has it (for example ISO while exposure is Auto). */
    val locked: String? = null,
    /** True once the drone itself reported this value on the current link. */
    val confirmed: Boolean = false,
) {
    val valueLabel: String get() = options.firstOrNull { it.id == value }?.label ?: value?.let { CamLabels.label(key, it) } ?: "—"
    val usable: Boolean get() = unavailable == null && locked == null
}

/** What the camera is using right now (from the drone's exposure callback): shown as "ISO 100 · 1/1000 · EV 0". */
data class LiveExposure(val iso: Int? = null, val shutter: String? = null, val ev: String? = null)

/** The card or internal storage in use. */
data class StorageInfo(
    val location: String,
    val inserted: Boolean = true,
    val remainingMb: Int? = null,
    val photosLeft: Long? = null,
    val videoSecLeft: Int? = null,
    val problem: String? = null,
)

/**
 * Everything known about the camera's settings on one link. The panel's rows come from [CameraBook.view].
 * [droneSays] holds settings the drone refused to report or set as unsupported, with its message; [ranges] holds the option ids
 * the drone listed itself (DJI's camera capabilities), which narrow the spec sheet's list.
 */
data class CameraState(
    val model: DroneModel = DroneModel.OTHER,
    val values: Map<CamKey, String> = emptyMap(),
    val confirmed: Set<CamKey> = emptySet(),
    val droneSays: Map<CamKey, String> = emptyMap(),
    val ranges: Map<CamKey, List<String>> = emptyMap(),
    val live: LiveExposure? = null,
    val storage: StorageInfo? = null,
    /** False until a camera is linked (the panel then says so instead of showing settings as if live). */
    val linked: Boolean = false,
    /** Photo or video right now: digital zoom's limit depends on it. */
    val mode: CameraMode = CameraMode.VIDEO,
    /** Digital zoom's request in flight, kept apart from the last confirmed factor in [values] (see [ZoomFlow]). */
    val zoom: ZoomStatus = ZoomStatus(),
) {
    operator fun get(k: CamKey): String? = values[k]
}

/** Readable labels for option ids. */
object CamLabels {
    private val fixed = mapOf(
        "PHOTO_SINGLE" to "Single", "PHOTO_HIGH_RESOLUTION" to "48 MP", "PHOTO_SMART" to "SmartPhoto", "PHOTO_HDR" to "HDR",
        "PHOTO_HYPER_LIGHT" to "HyperLight", "PHOTO_AEB" to "AEB", "PHOTO_BURST" to "Burst", "PHOTO_INTERVAL" to "Timed shot",
        "PHOTO_PANORAMA" to "Panorama", "PHOTO_HYPER_LAPSE" to "Hyperlapse",
        "VIDEO_NORMAL" to "Normal", "VIDEO_HDR" to "HDR video", "SLOW_MOTION" to "Slow motion",
        "JPEG" to "JPEG", "RAW_AND_JPEG" to "JPEG + RAW", "RAW" to "RAW only",
        "RATIO_4_3" to "4:3", "RATIO_3_2" to "3:2", "RATIO_16_9" to "16:9",
        "NONE" to "Normal", "D_CINELIKE" to "D-Cinelike", "D_LOG" to "D-Log", "HLG" to "HLG",
        "H264" to "H.264", "H265" to "H.265", "MP4" to "MP4", "MOV" to "MOV",
        "PROGRAM" to "Auto", "MANUAL" to "Manual",
        "AUTO" to "Auto", "SUNNY" to "Sunny", "CLOUDY" to "Cloudy", "INDOOR_INCANDESCENT" to "Incandescent",
        "INDOOR_FLUORESCENT" to "Fluorescent", "WATER_SURFACE" to "Water", "CUSTOM" to "Custom",
        "CENTER" to "Centre", "AVERAGE" to "Average", "SPOT" to "Spot",
        "SDCARD" to "SD card", "INTERNAL_STORAGE" to "Internal",
        "MANUAL_50HZ" to "50 Hz", "MANUAL_60HZ" to "60 Hz", "DISABLED" to "Off",
        "NTSC" to "NTSC", "PAL" to "PAL", CamKey.ON to "On", CamKey.OFF to "Off",
    )

    fun label(key: CamKey, id: String): String = when (key) {
        CamKey.ISO -> if (id == "AUTO") "Auto" else id.removePrefix("ISO_")
        CamKey.SHUTTER -> shutter(id)
        CamKey.EV -> ev(id)
        CamKey.RES_FPS -> resFps(id)
        CamKey.BURST_COUNT -> id.removePrefix("BURST_COUNT_")
        CamKey.AEB_COUNT -> id.removePrefix("AEB_COUNT_")
        CamKey.INTERVAL_SEC -> "$id s"
        CamKey.WB_KELVIN -> "$id K"
        CamKey.ZOOM -> (id.toDoubleOrNull()?.let { z -> if (z % 1.0 == 0.0) z.toInt().toString() else z.toString() } ?: id) + "x"
        else -> fixed[id] ?: id.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    /** "SHUTTER_SPEED_1_8000" → "1/8000", "SHUTTER_SPEED_1_12_DOT_5" → "1/12.5", "SHUTTER_SPEED_2_DOT_5" → "2.5s". */
    fun shutter(id: String): String {
        if (id == "AUTO") return "Auto"
        val s = id.removePrefix("SHUTTER_SPEED_").replace("_DOT_", ".")
        return if (s.startsWith("1_")) "1/" + s.removePrefix("1_") else s.replace('_', '.') + "s"
    }

    /** "N_1_3" → "-1.3", "P_0_7" → "+0.7", "N_0_0" → "0". */
    fun ev(id: String): String {
        val m = Regex("([NP])_(\\d)_(\\d)").matchEntire(id) ?: return id
        val v = "${m.groupValues[2]}.${m.groupValues[3]}"
        return if (v == "0.0") "0" else (if (m.groupValues[1] == "N") "-" else "+") + v
    }

    /** "RESOLUTION_3840x2160|FRAME_RATE_29_DOT_970_FPS" → "4K 30". */
    fun resFps(id: String): String {
        val (r, f) = id.split('|').let { it[0] to it.getOrElse(1) { "" } }
        val res = when (r.removePrefix("RESOLUTION_").lowercase()) {
            "5472x3078" -> "5.4K"; "3840x2160" -> "4K"; "4096x2160" -> "4K DCI"; "2720x1530", "2704x1520", "2688x1512" -> "2.7K"; "1920x1080" -> "1080p"; "1280x720" -> "720p"
            else -> r.removePrefix("RESOLUTION_")
        }
        val fps = f.removePrefix("FRAME_RATE_").removeSuffix("_FPS").replace("_DOT_", ".").toDoubleOrNull()?.let { Math.round(it).toString() } ?: f
        return "$res $fps"
    }

    /** Seconds per shutter id, for ordering and the demo's exposure numbers. Null for AUTO / unknown. */
    fun shutterSeconds(id: String): Double? {
        val s = shutter(id)
        return if (s.startsWith("1/")) s.removePrefix("1/").toDoubleOrNull()?.let { 1.0 / it } else s.removeSuffix("s").toDoubleOrNull()
    }
}

/** What each drone has, from DJI's spec sheets. A linked drone's own answers override these. */
object CameraProfiles {
    private const val NOT_MINI2 = "The Mini 2 doesn't have this."
    const val NOT_IN_SDK_MINI2 = "DJI's SDK can't do this on the Mini 2. Use DJI Fly for it."
    const val DRONE_MOVES = "The drone turns or flies by itself for this, and DroneSurvey never moves the drone on its own. Use DJI Fly for it."
    private const val SPEC_FORMATS = "DJI lists JPEG and JPEG + RAW for this drone."

    private fun opts(key: CamKey, vararg ids: String) = ids.map { CamOption(it, CamLabels.label(key, it)) }
    private fun CamOption.no(reason: String?) = if (reason == null) this else copy(unavailable = reason)

    private val fps24to30 = listOf("FRAME_RATE_23_DOT_976_FPS", "FRAME_RATE_25_FPS", "FRAME_RATE_29_DOT_970_FPS")
    private val fps24to60 = fps24to30 + listOf("FRAME_RATE_47_DOT_950_FPS", "FRAME_RATE_50_FPS", "FRAME_RATE_59_DOT_940_FPS")
    private fun rf(res: String, fps: List<String>) = fps.map { "RESOLUTION_$res|$it" }

    val isoSteps = listOf("ISO_100", "ISO_200", "ISO_400", "ISO_800", "ISO_1600", "ISO_3200", "ISO_6400", "ISO_12800")
    val shutterSteps = listOf(
        "1_8000", "1_6400", "1_5000", "1_4000", "1_3200", "1_2500", "1_2000", "1_1600", "1_1250", "1_1000", "1_800", "1_640", "1_500", "1_400",
        "1_320", "1_240", "1_200", "1_160", "1_120", "1_100", "1_80", "1_60", "1_50", "1_40", "1_30", "1_25", "1_20", "1_15", "1_12_DOT_5", "1_10",
        "1_8", "1_6_DOT_25", "1_5", "1_4", "1_3", "1_2_DOT_5", "1_2", "1_1_DOT_67", "1_1_DOT_25", "1", "1_DOT_3", "1_DOT_6", "2", "2_DOT_5", "3",
        "3_DOT_2", "4", "5", "6", "7", "8",
    ).map { "SHUTTER_SPEED_$it" }
    val evSteps = listOf(
        "N_3_0", "N_2_7", "N_2_3", "N_2_0", "N_1_7", "N_1_3", "N_1_0", "N_0_7", "N_0_3", "N_0_0",
        "P_0_3", "P_0_7", "P_1_0", "P_1_3", "P_1_7", "P_2_0", "P_2_3", "P_2_7", "P_3_0",
    )
    val kelvinSteps = (2000..10000 step 500).map { it.toString() }
    val intervalSteps = listOf("2", "3", "5", "7", "10", "15", "20", "30", "60")

    /**
     * The shortest gap DJI lists between photos for this drone and format (the Timed shot steps on the spec sheet): 2 s for
     * JPEG, 5 s with RAW, 7 s for the Air 2's 48 MP mode. DJI's SDK also refuses a new photo while the last one is still
     * being saved (SystemState.isStoringPhoto), so photos the app fires one by one can't come faster than this either.
     */
    fun minIntervalSec(model: DroneModel, values: Map<CamKey, String>): Int = when {
        !isMini2(model) && values[CamKey.PHOTO_MODE] == "PHOTO_HIGH_RESOLUTION" -> 7
        values[CamKey.PHOTO_FORMAT] == "RAW_AND_JPEG" || values[CamKey.PHOTO_FORMAT] == "RAW" -> 5
        else -> 2
    }

    /**
     * The profile used for a model. The Mini 2 and Mini SE share the small one (the Mini SE's own list, which DJI's camera
     * capabilities narrow further, is shorter still); everything else, the demo drone and unknown aircraft included, uses the
     * Mavic Air 2's (the primary test drone). Only the Air 2 has the 48 MP mode.
     */
    private fun isMini2(model: DroneModel) = model == DroneModel.MINI_2 || model == DroneModel.MINI_SE
    private fun has48Mp(model: DroneModel) = model == DroneModel.MAVIC_AIR_2 || model == DroneModel.OTHER || model == DroneModel.DEMO
    private fun isP4p(model: DroneModel) = model == DroneModel.PHANTOM_4_PRO_V2
    private fun notOn(model: DroneModel) = if (model == DroneModel.MINI_2) NOT_MINI2 else "The ${model.short} doesn't have this."

    /** Why a whole setting doesn't exist on this drone, by spec sheet. */
    fun missing(model: DroneModel, key: CamKey): String? = if (isMini2(model) && key == CamKey.BURST_COUNT) notOn(model) else null

    /** The spec-sheet options for [key], given the other current values (some lists depend on the video mode or format). */
    /**
     * The largest digital zoom DJI lists for the Mini 2 and Mavic Air 2 in the current mode, and the reason when 2x or 4x is
     * past it: 12 MP photos 2x, 4K 2x, 2.7K 3x, 1080p 4x; the Air 2's 48 MP photos have none.
     */
    fun zoomLimit(values: Map<CamKey, String>, mode: CameraMode, model: DroneModel = DroneModel.MAVIC_AIR_2): Pair<Int, String> = if (mode == CameraMode.PHOTO) {
        if (values[CamKey.PHOTO_MODE] == "PHOTO_HIGH_RESOLUTION") 1 to "No digital zoom in 48 MP photos."
        else 2 to "Photos zoom up to 2x."
    } else {
        val res = values[CamKey.RES_FPS]?.substringBefore('|')?.removePrefix("RESOLUTION_")?.lowercase()
        // the Air 2S: 4K 4x, 2.7K 4x to 6x, 1080p 6x to 8x (the app offers up to 4x); none in 5.4K
        if (model == DroneModel.AIR_2S) when (res) {
            "5472x3078" -> 1 to "No zoom in 5.4K video. Pick 4K for 4x."
            else -> 4 to "Up to 4x."
        } else when (res) {
            "3840x2160", "4096x2160" -> 2 to "4K video zooms up to 2x. Pick 2.7K for 3x or 1080p for 4x."
            "2720x1530", "2704x1520", "2688x1512" -> 3 to "2.7K video zooms up to 3x. Pick 1080p for 4x."
            else -> 4 to "Up to 4x."
        }
    }

    fun options(model: DroneModel, key: CamKey, values: Map<CamKey, String>, mode: CameraMode = CameraMode.VIDEO): List<CamOption> {
        val mini = isMini2(model)
        val notHere = notOn(model)
        val name = model.short
        return when (key) {
            CamKey.ZOOM -> {
                val (max, why) = zoomLimit(values, mode, model)
                listOf("1", "2", "4").map { z -> CamOption(z, "${z}x").no(if (z.toInt() > max) why else null) }
            }
            CamKey.PHOTO_MODE -> listOf(
                CamOption("PHOTO_SINGLE", "Single"),
                CamOption("PHOTO_HIGH_RESOLUTION", "48 MP").no(if (!has48Mp(model)) notHere else null),
                CamOption("PHOTO_SMART", "SmartPhoto").no(if (mini || isP4p(model)) notHere else null),
                CamOption("PHOTO_HDR", "HDR").no(if (mini || isP4p(model)) notHere else null),
                CamOption("PHOTO_HYPER_LIGHT", "HyperLight").no(if (mini || isP4p(model)) notHere else null),
                CamOption("PHOTO_AEB", "AEB"),
                CamOption("PHOTO_BURST", "Burst").no(if (mini) notHere else null),
                CamOption("PHOTO_INTERVAL", "Timed shot"),
                CamOption("PHOTO_PANORAMA", "Panorama").no(if (mini) (if (model == DroneModel.MINI_2) NOT_IN_SDK_MINI2 else "DJI's SDK can't do this on the $name. Use DJI Fly for it.") else DRONE_MOVES),
                CamOption("PHOTO_HYPER_LAPSE", "Hyperlapse").no(DRONE_MOVES),
            )
            CamKey.PHOTO_FORMAT -> opts(key, "JPEG", "RAW_AND_JPEG", "RAW").map { if (it.id == "RAW") it.no(SPEC_FORMATS) else it }
            CamKey.ASPECT -> if (isP4p(model)) opts(key, "RATIO_3_2", "RATIO_4_3", "RATIO_16_9") else if (model.photoAspect == 1.5) opts(key, "RATIO_3_2", "RATIO_16_9") else opts(key, "RATIO_4_3", "RATIO_16_9")
            CamKey.BURST_COUNT -> opts(key, "BURST_COUNT_3", "BURST_COUNT_5", "BURST_COUNT_7")
            CamKey.AEB_COUNT -> opts(key, "AEB_COUNT_3", "AEB_COUNT_5").map { if (mini && it.id == "AEB_COUNT_5") it.no("The $name takes 3 AEB frames.") else it }
            CamKey.INTERVAL_SEC -> {
                val minSec = minIntervalSec(model, values)
                opts(key, *intervalSteps.toTypedArray()).map { if (it.id.toInt() < minSec) it.no("Needs at least $minSec s with the current format.") else it }
            }
            CamKey.VIDEO_MODE -> listOf(
                CamOption("VIDEO_NORMAL", "Normal"),
                CamOption("VIDEO_HDR", "HDR video").no(if (mini || model == DroneModel.AIR_2S || isP4p(model)) notHere else null),
                CamOption("SLOW_MOTION", "Slow motion").no(if (mini) notHere else null),
            )
            CamKey.RES_FPS -> opts(key, *resFps(model, values[CamKey.VIDEO_MODE] ?: "VIDEO_NORMAL").toTypedArray())
            // the Phantom 4 Pro V2 records D-Log instead of D-Cinelike
            CamKey.COLOR -> if (isP4p(model)) listOf(CamOption("NONE", "Normal"), CamOption("D_LOG", "D-Log"))
                else listOf(CamOption("NONE", "Normal"), CamOption("D_CINELIKE", "D-Cinelike").no(if (mini) notHere else null))
            CamKey.CODEC -> listOf(CamOption("H264", "H.264"), CamOption("H265", "H.265").no(if (mini) "The $name records H.264 only." else null))
            CamKey.VIDEO_FORMAT -> listOf(CamOption("MP4", "MP4"), CamOption("MOV", "MOV").no(if (mini) "The $name records MP4 only." else null))
            CamKey.EXPOSURE_MODE -> opts(key, "PROGRAM", "MANUAL")
            CamKey.ISO -> opts(key, *isoSteps.toTypedArray()).map { if (mini && (it.id == "ISO_6400" || it.id == "ISO_12800")) it.no("The $name goes up to ISO 3200.") else it }
            CamKey.SHUTTER -> opts(key, *shutterSteps.toTypedArray()).map {
                if (mini && (CamLabels.shutterSeconds(it.id) ?: 0.0) > 4.0) it.no("The $name's longest shutter is 4 s.") else it
            }
            CamKey.EV -> opts(key, *evSteps.toTypedArray())
            CamKey.WB -> opts(key, "AUTO", "SUNNY", "CLOUDY", "INDOOR_INCANDESCENT", "INDOOR_FLUORESCENT", "WATER_SURFACE", "CUSTOM")
            CamKey.WB_KELVIN -> opts(key, *kelvinSteps.toTypedArray())
            CamKey.METERING -> opts(key, "CENTER", "AVERAGE", "SPOT")
            CamKey.AE_LOCK, CamKey.HISTOGRAM -> opts(key, CamKey.OFF, CamKey.ON)
            CamKey.STORAGE -> listOf(CamOption("SDCARD", "SD card"), CamOption("INTERNAL_STORAGE", "Internal").no(if (mini || isP4p(model)) "The $name has no internal storage." else null))
            CamKey.ANTI_FLICKER -> opts(key, "AUTO", "MANUAL_50HZ", "MANUAL_60HZ")
            CamKey.VIDEO_STANDARD -> opts(key, "NTSC", "PAL")
        }
    }

    /** Resolution and frame rate pairs by video mode, from DJI's spec sheets. */
    fun resFps(model: DroneModel, videoMode: String): List<String> = if (model == DroneModel.MINI_SE) {
        // the Mini SE tops out at 2.7K
        rf("2720x1530", fps24to30) + rf("1920x1080", fps24to60)
    } else if (isMini2(model)) {
        rf("3840x2160", fps24to30) + rf("2720x1530", fps24to60) + rf("1920x1080", fps24to60)
    } else if (isP4p(model)) when (videoMode) {
        // DJI's Phantom 4 Pro V2.0 sheet: C4K and 4K 24-60, 2.7K 24-60, 1080p 24-60 and 120
        "SLOW_MOTION" -> rf("1920x1080", listOf("FRAME_RATE_120_FPS"))
        else -> rf("4096x2160", fps24to60) + rf("3840x2160", fps24to60) + rf("2720x1530", fps24to60) + rf("1920x1080", fps24to60)
    } else if (model == DroneModel.AIR_2S) when (videoMode) {
        // DJI's Air 2S sheet: 5.4K 24-30, 4K 24-60, 2.7K 24-60, 1080p 24-60 (120 in slow motion); HDR video isn't one of its modes
        "SLOW_MOTION" -> rf("1920x1080", listOf("FRAME_RATE_120_FPS"))
        else -> rf("5472x3078", fps24to30) + rf("3840x2160", fps24to60) + rf("2688x1512", fps24to60) + rf("1920x1080", fps24to60)
    } else when (videoMode) {
        // shortcut: the Mavic 2's own steps aren't listed; the drone's own list shows what it takes. Add them once a real one reports its ids.
        "SLOW_MOTION" -> rf("1920x1080", listOf("FRAME_RATE_120_FPS", "FRAME_RATE_240_FPS"))
        "VIDEO_HDR" -> rf("3840x2160", fps24to30) + rf("2688x1512", fps24to30) + rf("1920x1080", fps24to30)
        else -> rf("3840x2160", fps24to60) + rf("2688x1512", fps24to60) + rf("1920x1080", fps24to60)
    }

    /** Values the demo drone starts with, and what the panel shows before a real drone answers. */
    fun defaults(model: DroneModel): Map<CamKey, String> = mapOf(
        CamKey.PHOTO_MODE to "PHOTO_SINGLE", CamKey.PHOTO_FORMAT to "JPEG", CamKey.ASPECT to if (model.photoAspect == 1.5) "RATIO_3_2" else "RATIO_4_3", CamKey.BURST_COUNT to "BURST_COUNT_3",
        CamKey.AEB_COUNT to "AEB_COUNT_3", CamKey.INTERVAL_SEC to "5", CamKey.VIDEO_MODE to "VIDEO_NORMAL",
        CamKey.RES_FPS to if (model == DroneModel.MINI_SE) "RESOLUTION_2720x1530|FRAME_RATE_29_DOT_970_FPS" else "RESOLUTION_3840x2160|FRAME_RATE_29_DOT_970_FPS",
        CamKey.COLOR to "NONE", CamKey.CODEC to "H264", CamKey.VIDEO_FORMAT to "MP4", CamKey.EXPOSURE_MODE to "PROGRAM", CamKey.ISO to "ISO_100",
        CamKey.SHUTTER to "SHUTTER_SPEED_1_500", CamKey.EV to "N_0_0", CamKey.WB to "AUTO", CamKey.WB_KELVIN to "5500", CamKey.METERING to "CENTER",
        CamKey.ZOOM to "1", CamKey.AE_LOCK to CamKey.OFF, CamKey.STORAGE to "SDCARD", CamKey.HISTOGRAM to CamKey.OFF, CamKey.ANTI_FLICKER to "AUTO", CamKey.VIDEO_STANDARD to "NTSC",
    )
}

/** Turns a [CameraState] into panel rows, and checks and applies a change. Pure, so it is unit-tested. */
object CameraBook {
    /** Settings DJI won't change while a video is recording. */
    private val notWhileRecording = setOf(
        CamKey.PHOTO_MODE, CamKey.PHOTO_FORMAT, CamKey.ASPECT, CamKey.BURST_COUNT, CamKey.AEB_COUNT, CamKey.INTERVAL_SEC, CamKey.VIDEO_MODE,
        CamKey.RES_FPS, CamKey.COLOR, CamKey.CODEC, CamKey.VIDEO_FORMAT, CamKey.STORAGE, CamKey.VIDEO_STANDARD,
    )

    fun initial(model: DroneModel, linked: Boolean): CameraState = CameraState(model = model, values = CameraProfiles.defaults(model), linked = linked)

    /** Why [key] can't be changed right now, though the drone has it. */
    fun locked(s: CameraState, key: CamKey, recording: Boolean): String? = when {
        key == CamKey.ZOOM -> ZoomFlow.locked(s)
        recording && key in notWhileRecording -> "Stop recording to change this."
        (key == CamKey.ISO || key == CamKey.SHUTTER) && s[CamKey.EXPOSURE_MODE] != "MANUAL" -> "The camera sets this in Auto. Switch Exposure to Manual to choose it."
        key == CamKey.EV && s[CamKey.EXPOSURE_MODE] == "MANUAL" -> "EV is for Auto exposure. In Manual, set ISO and shutter instead."
        key == CamKey.WB_KELVIN && s[CamKey.WB] != "CUSTOM" -> "Pick Custom white balance to set the temperature."
        key == CamKey.BURST_COUNT && s[CamKey.PHOTO_MODE] != "PHOTO_BURST" -> "Used in Burst photo mode."
        key == CamKey.AEB_COUNT && s[CamKey.PHOTO_MODE] != "PHOTO_AEB" -> "Used in AEB photo mode."
        key == CamKey.INTERVAL_SEC && s[CamKey.PHOTO_MODE] != "PHOTO_INTERVAL" -> "Used in Timed shot photo mode."
        else -> null
    }

    /** The options for [key]: the spec sheet's, narrowed by what the drone listed itself (its own extras are added). */
    fun options(s: CameraState, key: CamKey): List<CamOption> {
        if (key == CamKey.ZOOM) return ZoomFlow.options(s)
        val spec = CameraProfiles.options(s.model, key, s.values, s.mode)
        val listed = s.ranges[key]?.takeIf { it.isNotEmpty() } ?: return spec
        // the drone's own list of resolutions is for normal video; slow motion and HDR keep the spec sheet's
        if (key == CamKey.RES_FPS && (s[CamKey.VIDEO_MODE] ?: "VIDEO_NORMAL") != "VIDEO_NORMAL") return spec
        val byId = spec.associateBy { it.id }
        val narrowed = spec.map { o -> if (o.unavailable == null && o.id !in listed) o.copy(unavailable = "This drone didn't list it.") else o }
        val extras = listed.filter { it !in byId }.map { CamOption(it, CamLabels.label(key, it)) }
        return narrowed + extras
    }

    fun setting(s: CameraState, key: CamKey, recording: Boolean = false): CamSetting {
        // zoom is never unavailable: where the drone has no zoom of its own, the app crops the view instead
        val unavailable = if (key == CamKey.ZOOM) null else s.droneSays[key] ?: CameraProfiles.missing(s.model, key)

        return CamSetting(key, options(s, key), s[key], unavailable, if (unavailable == null) locked(s, key, recording) else null, key in s.confirmed)
    }

    fun view(s: CameraState, group: CamGroup, recording: Boolean = false): List<CamSetting> =
        CamKey.entries.filter { it.group == group || (it == CamKey.ZOOM && group == CamGroup.VIDEO) }.map { setting(s, it, recording) }

    /** Null if [value] can be set on [key] now, otherwise why not. */
    fun check(s: CameraState, key: CamKey, value: String, recording: Boolean = false): String? {
        val st = setting(s, key, recording)
        st.unavailable?.let { return it }
        st.locked?.let { return it }
        val o = st.options.firstOrNull { it.id == value } ?: return "That isn't one of this setting's choices."
        return o.unavailable
    }

    /**
     * Applies a change the way the camera does (used by the demo drone, and to show the new value at once after the real drone
     * accepts it): a new video mode or format moves a frame rate or interval that no longer fits to the nearest one that does.
     * Digital zoom is never written or guessed here: a mode or format change makes it unknown until the camera reports it
     * ([ZoomFlow.reset]), and a zoom itself goes through [ZoomFlow].
     */
    fun apply(s: CameraState, key: CamKey, value: String): CameraState {
        var v = s.values + (key to value)
        fun fit(k: CamKey) {
            val opts = CameraProfiles.options(s.model, k, v, s.mode).filter { it.unavailable == null }
            if (opts.isNotEmpty() && opts.none { it.id == v[k] }) v = v + (k to opts.first().id)
        }
        if (key == CamKey.VIDEO_MODE) fit(CamKey.RES_FPS)
        if (key == CamKey.PHOTO_FORMAT || key == CamKey.PHOTO_MODE) fit(CamKey.INTERVAL_SEC)
        val n = s.copy(values = v)
        return if (key in ZoomFlow.resetsZoom && s[key] != value) ZoomFlow.reset(n) else n
    }

    /**
     * What a camera does to its own zoom when the mode or format changes under it: keeps it, or brings it down to the largest
     * factor the new mode allows. Only the demo drone uses this, to play the camera's part; the app itself never writes a zoom
     * to fit a mode.
     */
    fun cameraClampsZoom(s: CameraState, was: String?): String {
        val cur = was?.toDoubleOrNull() ?: 1.0
        val max = CameraProfiles.zoomLimit(s.values, s.mode, s.model).first
        return if (cur <= max) was ?: "1" else listOf(4, 2, 1).first { it <= max }.toString()
    }

    /** The camera's state in photo or video mode. A real change makes the zoom unknown until the camera reports it again. */
    fun withMode(s: CameraState, mode: CameraMode): CameraState = if (s.mode == mode) s else ZoomFlow.reset(s.copy(mode = mode))

    /** "ISO 100 · 1/1000 · EV 0" for the strip under the shutter. */
    fun readout(s: CameraState): String {
        val live = s.live
        val iso = live?.iso?.let { "ISO $it" } ?: s[CamKey.ISO]?.takeIf { s[CamKey.EXPOSURE_MODE] == "MANUAL" }?.let { "ISO " + CamLabels.label(CamKey.ISO, it) }
        val sh = (live?.shutter ?: s[CamKey.SHUTTER]?.takeIf { s[CamKey.EXPOSURE_MODE] == "MANUAL" })?.let { CamLabels.shutter(it) }
        val ev = (live?.ev ?: s[CamKey.EV])?.let { "EV " + CamLabels.ev(it) }
        return listOfNotNull(iso, sh, ev).joinToString(" · ").ifEmpty { if (s[CamKey.EXPOSURE_MODE] == "MANUAL") "Manual" else "Auto" }
    }

    /** "4K 30" in video mode, "Single · JPEG" in photo mode: the short line next to the shutter button. */
    fun summary(s: CameraState, mode: CameraMode): String = base(s, mode)

    private fun base(s: CameraState, mode: CameraMode): String = if (mode == CameraMode.VIDEO) {
        listOfNotNull(s[CamKey.RES_FPS]?.let { CamLabels.resFps(it) }, s[CamKey.VIDEO_MODE]?.takeIf { it != "VIDEO_NORMAL" }?.let { CamLabels.label(CamKey.VIDEO_MODE, it) })
            .joinToString(" · ")
    } else {
        listOfNotNull(s[CamKey.PHOTO_MODE]?.let { CamLabels.label(CamKey.PHOTO_MODE, it) }, s[CamKey.PHOTO_FORMAT]?.let { if (it == "RAW_AND_JPEG") "RAW" else null })
            .joinToString(" · ")
    }
}

/** The field of view through a digital zoom of [factor]: the picture is cropped from the middle, so each half-angle's tangent shrinks by it. */
fun Fov.zoomed(factor: Double): Fov {
    if (factor <= 1.0) return this
    return Fov(Geo.deg(2 * kotlin.math.atan(tanHalfH / factor)), Geo.deg(2 * kotlin.math.atan(tanHalfV / factor)))
}

/**
 * Where digital zoom stands (Astra pack 06, frames 01-07, 33 and 37). The drone's own zoom, when it has one, is a request and
 * a read-back: the last factor it confirmed stays in [CameraState.values], and this holds what is asked for and not yet
 * confirmed. [crop] is the app's own crop of the video view, used where the drone has no zoom of its own (the Mavic Air 2
 * through DJI's SDK 4) or refuses it: it zooms what the pilot sees, the map view and the AR pins, but not the recorded file.
 */
data class ZoomStatus(
    /** The drone's own zoom factor asked for and not yet read back. Null: nothing in flight. */
    val pending: String? = null,
    /** Id of the latest request: an answer for an older one is ignored. */
    val request: Int = 0,
    /** Why the last request didn't take, when the zoom is unknown because of it (no answer). */
    val refused: String? = null,
    /** Bumped by every photo/video, mode or format change: an answer tagged with an older one can't change anything. */
    val generation: Int = 0,
    /** Whether to try the drone's own zoom: true for a camera DJI's SDK zooms; false or null crop the view instead. */
    val supported: Boolean? = null,
    /** The drone refused its own zoom on this link, so further taps crop the view. */
    val nativeRefused: Boolean = false,
    /** The app's crop of the video view, on top of the drone's own zoom (1.0 = none). */
    val crop: Double = 1.0,
    /** A line for the pilot about how the zoom is done now (for example that the drone refused, so the view is cropped). */
    val note: String? = null,
)

/** One request for the drone's own zoom, so its answers can be matched to it. */
data class ZoomTicket(val request: Int, val generation: Int, val factor: String)

/** What a tap on a zoom factor does: nothing, an instant view crop, or a request to the drone's own zoom. */
sealed class ZoomPick {
    object Nothing : ZoomPick()
    data class Crop(val state: CameraState) : ZoomPick()
    data class Native(val state: CameraState, val ticket: ZoomTicket) : ZoomPick()
}

/**
 * Digital zoom. Where the drone zooms itself, a tap is one request and the factor changes only when the drone reads it back;
 * while it is in flight the row is locked, the last confirmed factor is still shown, and the map view and AR pins pause. Where
 * the drone has no zoom of its own, refuses it, or can't reach the factor in this mode (4x in 4K), the app crops the video view
 * instead, at once, and says so; the map view and AR pins follow the cropped view. A mode change never writes a zoom.
 */
object ZoomFlow {
    /** Settings that change what zoom the drone allows, so its zoom is checked again after them. */
    val resetsZoom = setOf(CamKey.PHOTO_MODE, CamKey.VIDEO_MODE, CamKey.RES_FPS)

    /** How long to wait for the drone's read-back before calling its zoom unknown. */
    const val TIMEOUT_MS = 4_000L

    /** The factors offered. */
    val FACTORS = listOf("1", "2", "4")

    /** Why the zoom can't take a tap right now (a request to the drone's own zoom is in flight). */
    fun locked(s: CameraState): String? =
        s.zoom.pending?.let { "Checking ${CamLabels.label(CamKey.ZOOM, it)} with the drone." }

    private fun near(a: Double, b: Double) = kotlin.math.abs(a - b) < 0.05

    /** True when [factor] would be done by the drone's own zoom (otherwise the app crops the view). */
    fun nativeFor(s: CameraState, factor: Double): Boolean =
        s.zoom.supported == true && !s.zoom.nativeRefused && factor <= CameraProfiles.zoomLimit(s.values, s.mode, s.model).first

    /** The drone's own zoom: its confirmed factor, 1.0 where it has none, or null while unknown or in flight. */
    fun native(s: CameraState): Double? {
        if (s.zoom.pending != null) return null
        val confirmed = s[CamKey.ZOOM]?.takeIf { CamKey.ZOOM in s.confirmed }?.toDoubleOrNull()?.coerceIn(1.0, 8.0)
        if (confirmed != null) return confirmed
        // a request that got no answer leaves the drone's zoom unknown until it reports it
        if (s.zoom.refused != null) return null
        return if (s.zoom.supported == true && !s.zoom.nativeRefused) null else 1.0
    }

    /**
     * The zoom the pilot sees (the drone's own times the view crop), for the map's camera view and the AR pins; null while it
     * is uncertain, when both pause. No camera linked: 1.0.
     */
    fun factor(s: CameraState): Double? {
        if (!s.linked) return 1.0
        return native(s)?.let { it * s.zoom.crop }
    }

    /** The zoom in the recorded photo or video (the drone's own only; a view crop isn't recorded), for the survey log. */
    fun recordedFactor(s: CameraState): Double? = if (!s.linked) 1.0 else native(s)

    /** True while the app is cropping the view. */
    fun cropping(s: CameraState): Boolean = s.zoom.crop > 1.0 + 1e-6

    /** The zoom choices, each saying whether it is the drone's own zoom or a view crop. None is ever greyed. */
    fun options(s: CameraState): List<CamOption> = FACTORS.map { z ->
        val f = z.toDouble()
        CamOption(z, if (f > 1.0 && !nativeFor(s, f)) "${z}x crop" else "${z}x")
    }

    /** A tap on [factor]. */
    fun pick(s: CameraState, factor: String, recording: Boolean = false): ZoomPick {
        if (s.zoom.pending != null) return ZoomPick.Nothing
        val f = factor.toDoubleOrNull() ?: return ZoomPick.Nothing
        val shown = factor(s)
        if (shown != null && near(shown, f)) return ZoomPick.Nothing
        if (nativeFor(s, f)) {
            val nat = native(s)
            // the drone is already there: only the crop has to go
            if (nat != null && near(nat, f)) return ZoomPick.Crop(s.copy(zoom = s.zoom.copy(crop = 1.0, note = null)))
            val t = ZoomTicket(s.zoom.request + 1, s.zoom.generation, factor)
            return ZoomPick.Native(s.copy(zoom = s.zoom.copy(pending = factor, request = t.request, refused = null)), t)
        }
        val nat = native(s) ?: return ZoomPick.Nothing
        if (f < nat - 0.05) {
            // the drone is zoomed past what was picked and can't be asked to go back here: the crop can't zoom out
            return ZoomPick.Nothing
        }
        return ZoomPick.Crop(s.copy(zoom = s.zoom.copy(crop = f / nat, refused = null, note = cropNote(s, f))))
    }

    private fun cropNote(s: CameraState, f: Double): String? = when {
        f <= 1.0 -> null
        s.zoom.nativeRefused -> s.zoom.note ?: "The drone refused its own zoom, so the app crops the view. The recording isn't zoomed."
        s.zoom.supported == true -> "The drone zooms up to ${CameraProfiles.zoomLimit(s.values, s.mode, s.model).first}x here, so the app crops the view the rest of the way. The recording isn't cropped."
        else -> "This drone has no zoom of its own through DJI's SDK, so the app crops the view. The recording isn't zoomed."
    }

    private fun stale(s: CameraState, t: ZoomTicket) = t.request != s.zoom.request || t.generation != s.zoom.generation || s.zoom.pending == null

    /**
     * The drone's answer to the request. Accepted ([error] null): wait for the read-back. Refused: the drone's own zoom is off
     * for this link, and the factor asked for is done as a view crop instead.
     */
    fun answered(s: CameraState, t: ZoomTicket, error: String?): CameraState {
        if (stale(s, t) || error == null) return s
        val refusedState = s.copy(zoom = s.zoom.copy(pending = null, nativeRefused = true,
            note = "The drone refused its own zoom ($error), so the app crops the view. The recording isn't zoomed."))
        val nat = native(refusedState) ?: 1.0
        val f = t.factor.toDouble()
        return refusedState.copy(zoom = refusedState.zoom.copy(crop = (f / nat).coerceAtLeast(1.0)))
    }

    /**
     * The drone reported its own zoom. With [t] it is the read-back after a request: it settles the request whatever it says,
     * and the view crop goes. Without one it is a plain read, which fills in the factor only when nothing is in flight. Either
     * way an answer from before the latest mode change is ignored.
     */
    fun readBack(s: CameraState, generation: Int, factor: String?, t: ZoomTicket? = null): CameraState {
        if (generation != s.zoom.generation || factor == null) return s
        if (t != null && stale(s, t)) return s
        if (t == null && s.zoom.pending != null) return s
        val zoom = if (t != null) s.zoom.copy(pending = null, crop = 1.0, refused = null, note = if (near(factor.toDouble(), t.factor.toDouble())) null else
            "The drone chose ${CamLabels.label(CamKey.ZOOM, factor)}, not ${CamLabels.label(CamKey.ZOOM, t.factor)}.") else s.zoom
        return s.copy(values = s.values + (CamKey.ZOOM to factor), confirmed = s.confirmed + CamKey.ZOOM, zoom = zoom)
    }

    /** No read-back in time: the drone's zoom is unknown, and later taps crop the view rather than ask it again. */
    fun timedOut(s: CameraState, t: ZoomTicket): CameraState = if (stale(s, t)) s else s.copy(
        values = s.values - CamKey.ZOOM, confirmed = s.confirmed - CamKey.ZOOM,
        zoom = s.zoom.copy(pending = null, nativeRefused = true,
            refused = "The drone didn't confirm its zoom, so it's unknown until it reports it. Taps now crop the view."))

    /** The drone's own zoom is out of reach on this link (a read said it isn't supported): crop the view from now on. */
    fun noNative(s: CameraState): CameraState = if (s.zoom.nativeRefused) s else s.copy(zoom = s.zoom.copy(nativeRefused = true))

    /**
     * A mode or format change: the drone's zoom is unknown until it reports it, and older answers can't land. The view crop
     * stays, since it is the app's own.
     */
    fun reset(s: CameraState): CameraState = s.copy(values = s.values - CamKey.ZOOM, confirmed = s.confirmed - CamKey.ZOOM,
        zoom = s.zoom.copy(pending = null, refused = null, generation = s.zoom.generation + 1))

    /** Whether to try the drone's own zoom. */
    fun supported(s: CameraState, yes: Boolean?): CameraState = s.copy(zoom = s.zoom.copy(supported = yes))

    /** "2x", or "—" while unknown, for the camera tile and the zoom buttons. */
    fun label(s: CameraState): String = factor(s)?.let { f ->
        val r = Math.round(f * 10) / 10.0
        CamLabels.label(CamKey.ZOOM, if (r % 1.0 == 0.0) r.toInt().toString() else r.toString())
    } ?: "—"
}
