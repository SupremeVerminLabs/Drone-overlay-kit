package com.dronesurvey.app.companion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.TextureView
import com.dronesurvey.app.AppState
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.max

/**
 * Copies the main phone's video for the second phone (docs/COMPANION.md, "Video relay"): DJI's decoder draws on a
 * TextureView, and [jpegFrame] takes a small copy of it. Reads the picture only; nothing here talks to the drone.
 */
object VideoTap {
    const val WIDTH = 640
    const val QUALITY = 60
    /** About 4 frames a second. */
    const val FRAME_MS = 250L

    @Volatile private var view: WeakReference<TextureView>? = null

    /** DJI's video view registers itself here while it is on screen. */
    fun attach(v: TextureView) { view = WeakReference(v) }
    fun detach(v: TextureView) { if (view?.get() === v) view = null }

    /** DJI's video view is on screen (false while the pilot is switched to DJI Fly). */
    fun hasView(): Boolean = view?.get() != null

    /** One frame as JPEG, or null when there is no picture yet. The demo drone gets a drawn picture. */
    suspend fun jpegFrame(app: AppState, width: Int = WIDTH, quality: Int = QUALITY): ByteArray? {
        val bmp = frame(app, width) ?: return null
        return try {
            ByteArrayOutputStream(48 * 1024).also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        } finally { bmp.recycle() }
    }

    /** One frame [width] wide (the whole picture DJI decodes, before any view crop), or null with no picture. The caller recycles it. */
    suspend fun frame(app: AppState, width: Int = WIDTH): Bitmap? =
        if (app.source.value is DemoDrone) demoFrame(app, width) else withContext(Dispatchers.Main) {
            val v = view?.get()?.takeIf { it.isAvailable && it.width > 0 && it.height > 0 } ?: return@withContext null
            val h = max(1, width * v.height / v.width)
            runCatching { v.getBitmap(width, h) }.getOrNull()
        }

    private val sky = Paint().apply { color = Color.rgb(96, 132, 170) }
    private val ground = Paint().apply { color = Color.rgb(98, 104, 62) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 22f }

    /** A pretend picture for demo mode: a horizon that moves with the gimbal tilt, and the demo drone's numbers. */
    private fun demoFrame(app: AppState, w: Int): Bitmap {
        val h = w * 9 / 16
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val t = app.telemetry.value
        val tilt = t.gimbalPitchDeg ?: 0.0
        // level camera: horizon in the middle; tilted down it rises, about 3 px a degree
        val k = w / WIDTH.toFloat()
        val y = (h / 2f + tilt.toFloat() * 3f * k).coerceIn(0f, h.toFloat())
        c.drawRect(0f, 0f, w.toFloat(), y, sky)
        c.drawRect(0f, y, w.toFloat(), h.toFloat(), ground)
        val text = Paint(text).apply { textSize = 22f * k }
        c.drawText("DEMO: no camera, a drawn picture", 16f * k, h / 2f - 40f * k, text)
        val line = String.format(Locale.US, "Tilt %.0f°  ·  %s up  ·  %s", tilt, t.heightM?.let { Units.ft(it) } ?: "—", java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(java.util.Date()))
        c.drawText(line, 16f * k, h / 2f - 10f * k, text)
        return b
    }
}
