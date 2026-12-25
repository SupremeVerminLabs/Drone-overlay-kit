package com.dronesurvey.app.drone

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.dronesurvey.core.CamKey
import com.dronesurvey.core.CameraBook
import com.dronesurvey.core.CameraState
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.LiveExposure
import com.dronesurvey.core.StorageInfo
import com.dronesurvey.core.ZoomFlow
import com.dronesurvey.core.ZoomPick
import com.dronesurvey.core.ZoomTicket
import dji.common.camera.ResolutionAndFrameRate
import dji.common.camera.SettingsDefinitions
import dji.common.camera.WhiteBalance
import dji.common.error.DJIError
import dji.common.util.CommonCallbacks
import dji.sdk.camera.Camera

/**
 * The camera's photo and video settings on one link, through DJI Mobile SDK 4.18. Used only by [DjiDrone].
 *
 * On a new link it asks the camera for every setting (getX) and for the ranges it lists (Camera.getCapabilities). A setting the
 * camera says it doesn't support is marked with the camera's message, not hidden. A value is written only when the pilot picks
 * it in the camera settings panel ([set]); nothing is changed on connect.
 *
 * [update] writes into DjiDrone's camera state and drops the change when the link has moved on, so a late answer from an
 * older link can't show up on a newer one. [isLive] says whether this link is still current.
 */
internal class DjiCamera(
    private val cam: Camera,
    private val model: DroneModel,
    private val update: ((CameraState) -> CameraState) -> Unit,
    /** The camera state as it is now, for tagging a zoom read with the current mode's generation. */
    private val state: () -> CameraState,
    private val isLive: () -> Boolean,
    private val onHistogram: (IntArray?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    fun attach() {
        update { CameraBook.initial(model, linked = true).copy(values = emptyMap()) }
        runCatching {
            cam.setExposureSettingsCallback { es ->
                if (!isLive()) return@setExposureSettingsCallback
                val live = LiveExposure(es?.iso?.takeIf { it > 0 }, es?.shutterSpeed?.name?.takeIf { it != "UNKNOWN" }, es?.exposureCompensation?.name?.takeIf { it != "UNKNOWN" && it != "FIXED" })
                update { it.copy(live = live) }
            }
        }.onFailure { Log.w(TAG, "exposure callback", it) }
        runCatching {
            cam.setStorageStateCallBack { st ->
                if (!isLive() || st == null) return@setStorageStateCallBack
                val loc = st.storageLocation?.name ?: "SDCARD"
                val info = StorageInfo(
                    location = if (loc == "INTERNAL_STORAGE") "Internal" else "SD card",
                    inserted = st.isInserted || loc == "INTERNAL_STORAGE",
                    remainingMb = st.remainingSpaceInMB.takeIf { it >= 0 },
                    photosLeft = st.availableCaptureCount.takeIf { it >= 0 },
                    videoSecLeft = st.availableRecordingTimeInSeconds.takeIf { it >= 0 },
                    problem = when {
                        loc != "INTERNAL_STORAGE" && !st.isInserted -> "No SD card"
                        st.isFull -> "Full"
                        st.isInvalidFormat -> "Card needs formatting (do it in DJI Fly)"
                        st.isReadOnly -> "Card is read-only"
                        st.hasError() -> "Card error"
                        st.isInitializing -> "Card starting up"
                        else -> null
                    },
                )
                // show the storage being saved to; another location's report only fills in when nothing is known yet
                update { s -> val using = s[CamKey.STORAGE]; if (using == null || using == loc || s.storage == null) s.copy(storage = info) else s }
            }
        }.onFailure { Log.w(TAG, "storage callback", it) }
        runCatching {
            cam.setHistogramCallback { bins -> if (isLive()) onHistogram(bins?.let { b -> IntArray(b.size) { i -> b[i].toInt() and 0xFFFF } }) }
        }.onFailure { Log.w(TAG, "histogram callback", it) }
        // digital zoom: DJI's SDK 4 zooms the Mini 2 (and a few older cameras) itself, but not the Mavic Air 2, whose zoom
        // DJI Fly does its own way. isDigitalZoomSupported doesn't list the Mini 2 although setDigitalZoomFactor does, so the
        // Mini 2 is tried by model. Everything else is a crop of the video view, done by the app.
        val zoomOk = when (model) {
            DroneModel.MINI_2 -> true
            DroneModel.MAVIC_AIR_2 -> false
            else -> runCatching { cam.isDigitalZoomSupported }.getOrNull()
        }
        update { ZoomFlow.supported(it, zoomOk) }
        readAll()
        readRanges()
    }

    /** Asks the camera for every setting. Each answer fills one row; a refusal marks it. */
    fun readAll() = CamKey.entries.forEach { read(it) }

    /** What the camera's flat mode says it is now (from the system state callback, which fires often). */
    fun onFlatMode(name: String?) {
        if (name == null || name == "UNKNOWN") return
        val key = if (name.startsWith("PHOTO")) CamKey.PHOTO_MODE else if (name.startsWith("VIDEO") || name == "SLOW_MOTION") CamKey.VIDEO_MODE else return
        val mode = if (key == CamKey.PHOTO_MODE) com.dronesurvey.core.CameraMode.PHOTO else com.dronesurvey.core.CameraMode.VIDEO
        var changed = false
        update { s ->
            if (s[key] == name && key in s.confirmed && s.mode == mode) s
            else {
                // a new photo/video mode makes the zoom unknown until the camera reports it; nothing writes a zoom to fit it
                val moved = s.mode != mode || (s[key] != null && s[key] != name)
                changed = moved
                s.copy(values = s.values + (key to name), confirmed = s.confirmed + key, mode = mode).let { if (moved) ZoomFlow.reset(it) else it }
            }
        }
        if (changed) main.postDelayed({ if (isLive()) read(CamKey.ZOOM) }, 400)
    }

    private fun readRanges() {
        runCatching {
            val c = cam.capabilities ?: return
            val ranges = mutableMapOf<CamKey, List<String>>()
            c.FlatCameraModeRange()?.map { it.name }?.let { all ->
                ranges[CamKey.PHOTO_MODE] = all.filter { it.startsWith("PHOTO") }
                ranges[CamKey.VIDEO_MODE] = all.filter { it.startsWith("VIDEO") || it == "SLOW_MOTION" }
            }
            c.videoResolutionAndFrameRateRange()?.mapNotNull { r -> r.resolution?.name?.let { res -> r.frameRate?.name?.let { "$res|$it" } } }?.let { ranges[CamKey.RES_FPS] = it }
            c.exposureModeRange()?.map { it.name }?.let { ranges[CamKey.EXPOSURE_MODE] = it }
            c.ISORange()?.map { it.name }?.filter { it.startsWith("ISO_") }?.let { ranges[CamKey.ISO] = it }
            c.shutterSpeedRange()?.map { it.name }?.filter { it.startsWith("SHUTTER_SPEED_") }?.let { ranges[CamKey.SHUTTER] = it }
            c.exposureCompensationRange()?.map { it.name }?.filter { it.startsWith("N_") || it.startsWith("P_") }?.let { ranges[CamKey.EV] = it }
            val clean = ranges.filterValues { it.isNotEmpty() }
            if (clean.isNotEmpty() && isLive()) update { it.copy(ranges = it.ranges + clean) }
        }.onFailure { Log.w(TAG, "capabilities", it) }
    }

    private fun <T> answer(key: CamKey, ok: (T) -> Unit) = object : CommonCallbacks.CompletionCallbackWith<T> {
        override fun onSuccess(v: T) { if (isLive()) runCatching { ok(v) }.onFailure { Log.w(TAG, "read $key", it) } }
        override fun onFailure(e: DJIError?) {
            if (!isLive()) return
            val msg = e?.description.orEmpty()
            // only a plain "not supported" marks the setting; any other failure (busy, timeout) leaves it as not read yet.
            // Zoom is never marked: without the drone's own zoom, the app crops the view.
            if (msg.contains("not support", ignoreCase = true) && key == CamKey.ZOOM) update { ZoomFlow.noNative(it) }
            else if (msg.contains("not support", ignoreCase = true)) update { it.copy(droneSays = it.droneSays + (key to "This drone says it doesn't support this ($msg).")) }
            else Log.i(TAG, "read $key failed: $msg")
        }
    }

    private fun got(key: CamKey, value: String?) {
        if (value == null || value == "UNKNOWN" || value == "Unknown") return
        update { s -> s.copy(values = s.values + (key to value), confirmed = s.confirmed + key, droneSays = s.droneSays - key) }
    }

    private fun read(key: CamKey) {
        runCatching {
            when (key) {
                CamKey.PHOTO_MODE, CamKey.VIDEO_MODE -> cam.getFlatMode(answer<SettingsDefinitions.FlatCameraMode>(key) { onFlatMode(it?.name) })
                CamKey.PHOTO_FORMAT -> cam.getPhotoFileFormat(answer<SettingsDefinitions.PhotoFileFormat>(key) { got(key, it?.name) })
                CamKey.ASPECT -> cam.getPhotoAspectRatio(answer<SettingsDefinitions.PhotoAspectRatio>(key) { got(key, it?.name) })
                CamKey.BURST_COUNT -> cam.getPhotoBurstCount(answer<SettingsDefinitions.PhotoBurstCount>(key) { got(key, it?.name) })
                CamKey.AEB_COUNT -> cam.getPhotoAEBCount(answer<SettingsDefinitions.PhotoAEBCount>(key) { got(key, it?.name) })
                CamKey.INTERVAL_SEC -> cam.getPhotoTimeIntervalSettings(answer<SettingsDefinitions.PhotoTimeIntervalSettings>(key) { got(key, it?.timeIntervalInSeconds?.toString()) })
                CamKey.RES_FPS -> cam.getVideoResolutionAndFrameRate(answer<ResolutionAndFrameRate>(key) { r ->
                    got(key, r?.resolution?.name?.let { res -> r.frameRate?.name?.let { "$res|$it" } })
                })
                CamKey.COLOR -> cam.getColor(answer<SettingsDefinitions.CameraColor>(key) { got(key, it?.name) })
                CamKey.CODEC -> cam.getVideoFileCompressionStandard(answer<SettingsDefinitions.VideoFileCompressionStandard>(key) { got(key, it?.name) })
                CamKey.VIDEO_FORMAT -> cam.getVideoFileFormat(answer<SettingsDefinitions.VideoFileFormat>(key) { got(key, it?.name) })
                CamKey.EXPOSURE_MODE -> cam.getExposureMode(answer<SettingsDefinitions.ExposureMode>(key) { got(key, it?.name) })
                CamKey.ISO -> cam.getISO(answer<SettingsDefinitions.ISO>(key) { got(key, it?.name) })
                CamKey.SHUTTER -> cam.getShutterSpeed(answer<SettingsDefinitions.ShutterSpeed>(key) { got(key, it?.name) })
                CamKey.EV -> cam.getExposureCompensation(answer<SettingsDefinitions.ExposureCompensation>(key) { got(key, it?.name?.takeIf { n -> n != "FIXED" }) })
                CamKey.WB -> cam.getWhiteBalance(answer<WhiteBalance>(key) { wb ->
                    got(key, wb?.whiteBalancePreset?.name)
                    wb?.colorTemperature?.takeIf { it in 2000..10000 }?.let { got(CamKey.WB_KELVIN, it.toString()) }
                })
                CamKey.WB_KELVIN -> {} // comes with WB
                CamKey.ZOOM -> readZoom(null)
                CamKey.METERING -> cam.getMeteringMode(answer<SettingsDefinitions.MeteringMode>(key) { got(key, it?.name) })
                CamKey.AE_LOCK -> cam.getAELock(answer<Boolean>(key) { got(key, if (it == true) CamKey.ON else CamKey.OFF) })
                CamKey.STORAGE -> cam.getStorageLocation(answer<SettingsDefinitions.StorageLocation>(key) { got(key, it?.name) })
                CamKey.HISTOGRAM -> cam.getHistogramEnabled(answer<Boolean>(key) { got(key, if (it == true) CamKey.ON else CamKey.OFF) })
                CamKey.ANTI_FLICKER -> cam.getAntiFlickerFrequency(answer<SettingsDefinitions.AntiFlickerFrequency>(key) { got(key, it?.name) })
                CamKey.VIDEO_STANDARD -> cam.getVideoStandard(answer<SettingsDefinitions.VideoStandard>(key) { got(key, it?.name) })
            }
        }.onFailure { Log.w(TAG, "read $key", it) }
    }

    /** "2", "4", or "3" for a 2.7K video at 3x; nothing below 1x. */
    private fun zoomId(z: Float?): String? = z?.takeIf { it >= 1f }?.let { f -> if (f % 1f == 0f) f.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, f) }

    /**
     * Reads the zoom, tagged with the current mode's generation so an answer that comes back after a mode change is dropped.
     * With [t] it is the read-back that settles that request.
     */
    private fun readZoom(t: ZoomTicket?) {
        val gen = t?.generation ?: state().zoom.generation
        runCatching { cam.getDigitalZoomFactor(answer<Float>(CamKey.ZOOM) { z -> update { ZoomFlow.readBack(it, gen, zoomId(z), t) } }) }
            .onFailure { Log.w(TAG, "read zoom", it) }
    }

    /**
     * Digital zoom. A factor the drone zooms itself is one request: the drone's OK only starts the read-back, and the factor
     * changes when the read-back comes; no read-back in [ZoomFlow.TIMEOUT_MS] makes it unknown. A factor it can't reach, or a
     * drone without its own zoom, crops the view in the app at once. A refusal falls back to the crop. [done] gets null, or
     * the error when even that failed.
     */
    fun setZoom(value: String, recording: Boolean, done: (String?) -> Unit) {
        var ticket: ZoomTicket? = null
        update { s ->
            when (val p = ZoomFlow.pick(s, value, recording)) {
                is ZoomPick.Native -> { ticket = p.ticket; p.state }
                is ZoomPick.Crop -> { ticket = null; p.state }
                ZoomPick.Nothing -> { ticket = null; s }
            }
        }
        val t = ticket ?: run { done(null); return }
        main.postDelayed({ if (isLive()) update { ZoomFlow.timedOut(it, t) } }, ZoomFlow.TIMEOUT_MS)
        try {
            cam.setDigitalZoomFactor(value.toFloat()) { e ->
                main.post {
                    if (!isLive()) return@post
                    // a refusal turns into a view crop at the same factor, so the pilot still gets the zoom they picked
                    update { ZoomFlow.answered(it, t, e?.let { er -> er.description ?: "refused" }) }
                    if (e == null) main.postDelayed({ if (isLive()) readZoom(t) }, 300)
                    done(null)
                }
            }
        } catch (x: Throwable) {
            Log.e(TAG, "set zoom $value", x)
            update { ZoomFlow.answered(it, t, x.message ?: x.javaClass.simpleName) }
            done(null)
        }
    }

    /** Settings whose value can change when [key] changes: re-read them after a change. */
    private fun dependents(key: CamKey): List<CamKey> = when (key) {
        CamKey.VIDEO_MODE -> listOf(CamKey.VIDEO_MODE, CamKey.RES_FPS, CamKey.COLOR, CamKey.CODEC, CamKey.ZOOM)
        CamKey.PHOTO_MODE -> listOf(CamKey.PHOTO_MODE, CamKey.PHOTO_FORMAT, CamKey.ASPECT, CamKey.INTERVAL_SEC, CamKey.ZOOM)
        CamKey.EXPOSURE_MODE -> listOf(CamKey.EXPOSURE_MODE, CamKey.ISO, CamKey.SHUTTER, CamKey.EV)
        CamKey.WB_KELVIN -> listOf(CamKey.WB)
        CamKey.RES_FPS -> listOf(CamKey.RES_FPS, CamKey.ZOOM)
        CamKey.PHOTO_FORMAT -> listOf(CamKey.PHOTO_FORMAT, CamKey.INTERVAL_SEC)
        else -> listOf(key)
    }

    /**
     * Writes one setting. [current] is the state the panel checked the change against; [done] gets null when the camera
     * accepted it, or the camera's message. The value is shown at once and then read back from the camera.
     */
    fun set(key: CamKey, value: String, current: CameraState, done: (String?) -> Unit) {
        val cb = CommonCallbacks.CompletionCallback<DJIError> { e ->
            main.post {
                if (!isLive()) { done("The link changed before the drone answered. Check the setting again."); return@post }
                if (e == null) {
                    update { CameraBook.apply(it, key, value).let { n -> n.copy(confirmed = n.confirmed - dependents(key)) } }
                    main.postDelayed({ if (isLive()) { dependents(key).forEach { read(it) }; if (key == CamKey.VIDEO_MODE) readRanges() } }, 400)
                }
                done(e?.description)
            }
        }
        try {
            when (key) {
                CamKey.PHOTO_MODE, CamKey.VIDEO_MODE -> cam.setFlatMode(SettingsDefinitions.FlatCameraMode.valueOf(value), cb)
                CamKey.PHOTO_FORMAT -> cam.setPhotoFileFormat(SettingsDefinitions.PhotoFileFormat.valueOf(value), cb)
                CamKey.ASPECT -> cam.setPhotoAspectRatio(SettingsDefinitions.PhotoAspectRatio.valueOf(value), cb)
                CamKey.BURST_COUNT -> cam.setPhotoBurstCount(SettingsDefinitions.PhotoBurstCount.valueOf(value), cb)
                CamKey.AEB_COUNT -> cam.setPhotoAEBCount(SettingsDefinitions.PhotoAEBCount.valueOf(value), cb)
                // 255 shots means "keep going until the shutter is pressed again" (DJI's interval convention)
                CamKey.INTERVAL_SEC -> cam.setPhotoTimeIntervalSettings(SettingsDefinitions.PhotoTimeIntervalSettings(255, value.toInt()), cb)
                CamKey.RES_FPS -> {
                    val (r, f) = value.split('|')
                    cam.setVideoResolutionAndFrameRate(ResolutionAndFrameRate(SettingsDefinitions.VideoResolution.valueOf(r), SettingsDefinitions.VideoFrameRate.valueOf(f)), cb)
                }
                CamKey.COLOR -> cam.setColor(SettingsDefinitions.CameraColor.valueOf(value), cb)
                CamKey.CODEC -> cam.setVideoFileCompressionStandard(SettingsDefinitions.VideoFileCompressionStandard.valueOf(value), cb)
                CamKey.VIDEO_FORMAT -> cam.setVideoFileFormat(SettingsDefinitions.VideoFileFormat.valueOf(value), cb)
                CamKey.EXPOSURE_MODE -> cam.setExposureMode(SettingsDefinitions.ExposureMode.valueOf(value), cb)
                CamKey.ISO -> cam.setISO(SettingsDefinitions.ISO.valueOf(value), cb)
                CamKey.SHUTTER -> cam.setShutterSpeed(SettingsDefinitions.ShutterSpeed.valueOf(value), cb)
                CamKey.EV -> cam.setExposureCompensation(SettingsDefinitions.ExposureCompensation.valueOf(value), cb)
                CamKey.WB -> {
                    val preset = SettingsDefinitions.WhiteBalancePreset.valueOf(value)
                    val k = current[CamKey.WB_KELVIN]?.toIntOrNull() ?: 5500
                    cam.setWhiteBalance(if (preset == SettingsDefinitions.WhiteBalancePreset.CUSTOM) WhiteBalance(preset, k) else WhiteBalance(preset), cb)
                }
                CamKey.WB_KELVIN -> cam.setWhiteBalance(WhiteBalance(SettingsDefinitions.WhiteBalancePreset.CUSTOM, value.toInt()), cb)
                CamKey.ZOOM -> { setZoom(value, false, done); return }
                CamKey.METERING -> cam.setMeteringMode(SettingsDefinitions.MeteringMode.valueOf(value), cb)
                CamKey.AE_LOCK -> cam.setAELock(value == CamKey.ON, cb)
                CamKey.STORAGE -> cam.setStorageLocation(SettingsDefinitions.StorageLocation.valueOf(value), cb)
                CamKey.HISTOGRAM -> cam.setHistogramEnabled(value == CamKey.ON, cb).also { if (value != CamKey.ON) onHistogram(null) }
                CamKey.ANTI_FLICKER -> cam.setAntiFlickerFrequency(SettingsDefinitions.AntiFlickerFrequency.valueOf(value), cb)
                CamKey.VIDEO_STANDARD -> cam.setVideoStandard(SettingsDefinitions.VideoStandard.valueOf(value), cb)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "set $key=$value", t)
            done(t.message ?: t.javaClass.simpleName)
        }
    }

    private companion object { const val TAG = "DroneSurvey/DJI" }
}
