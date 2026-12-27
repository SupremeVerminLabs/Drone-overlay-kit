package com.dronesurvey.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.dronesurvey.core.ReviewException
import com.dronesurvey.core.ReviewLayerKind
import com.dronesurvey.core.ReviewPackage
import com.dronesurvey.core.ReviewReader
import com.dronesurvey.core.ReviewRender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Model review copies (.dsreview, docs/REVIEW_PACKAGE.md) opened from a file (A01). Looking only: nothing here plans,
 * flies or talks to the drone, and nothing in a copy can change a setting or lift a lock. The file is copied into the
 * app's cache (capped at 200 MB while copying), read by core's [ReviewReader], thinned for the phone, and the cache copy is
 * deleted; the opened copy stays in memory until it is closed or another one is opened. Whether it may open at all (on the
 * ground only) is decided by the screen that asks, before and after the file picker.
 */
class ReviewCopies(private val context: Context, private val scope: CoroutineScope) {
    sealed interface State {
        data object Empty : State
        data class Opening(val name: String) : State
        data class Failed(val message: String) : State
        /** [overheads]: every layer that read, drawn from straight above over the copy's bounds, north up (for the swipe). */
        class Open(val copy: ReviewPackage, val fileName: String, val overheads: Map<String, Bitmap>) : State
    }

    private val _state = MutableStateFlow<State>(State.Empty)
    val state: StateFlow<State> = _state
    private var job: Job? = null

    fun open(uri: Uri) {
        job?.cancel()
        val name = displayName(uri) ?: "review.${ReviewReader.EXTENSION}"
        _state.value = State.Opening(name.removeSuffix(".${ReviewReader.EXTENSION}"))
        job = scope.launch {
            _state.value = try {
                withContext(Dispatchers.IO) { read(uri, name) }
            } catch (e: ReviewException) {
                State.Failed(e.message ?: "Couldn't open that review copy.")
            } catch (e: OutOfMemoryError) {
                State.Failed("That review copy is too big for this phone to show.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "review copy didn't open", e)
                State.Failed("Couldn't read that file: ${e.message}")
            }
        }
    }

    fun close() { job?.cancel(); _state.value = State.Empty }

    /** A refused open (for example while flying) leaves what was open as it was, and says why. */
    fun refuse(message: String) { if (_state.value !is State.Open) _state.value = State.Failed(message) }

    private fun read(uri: Uri, name: String): State.Open {
        val dir = File(context.cacheDir, "review").apply { mkdirs() }
        val tmp = File(dir, "open.${ReviewReader.EXTENSION}")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024); var total = 0L
                    while (true) {
                        val r = input.read(buf); if (r < 0) break
                        total += r
                        if (total > ReviewReader.MAX_BYTES) throw ReviewException("That file is bigger than a review copy can be (200 MB).")
                        out.write(buf, 0, r)
                    }
                }
            } ?: throw ReviewException("Couldn't open that file.")
            val copy = ReviewReader.read(tmp)
            return State.Open(copy, name, overheads(copy))
        } finally {
            tmp.delete()
        }
    }

    private fun overheads(copy: ReviewPackage): Map<String, Bitmap> {
        val out = LinkedHashMap<String, Bitmap>()
        val b = copy.info.bounds
        for (l in copy.layers) {
            val bmp = when (l.kind) {
                ReviewLayerKind.POINTS -> copy.points[l.id]?.let { p ->
                    // about one point per pixel, so the picture reads as a surface without inventing anything between points
                    val side = (sqrt(p.count.toDouble()) * 1.2).toInt().coerceIn(96, 900)
                    ReviewRender.overheadPoints(p, b, side).let { r -> Bitmap.createBitmap(r.pixels, r.width, r.height, Bitmap.Config.ARGB_8888) }
                }
                ReviewLayerKind.GROUND -> copy.ground[l.id]?.takeIf { it.dataCells > 0 }?.let { g ->
                    ReviewRender.overheadGround(g, b, (max(g.cols, g.rows) * 2).coerceIn(128, 900)).let { r -> Bitmap.createBitmap(r.pixels, r.width, r.height, Bitmap.Config.ARGB_8888) }
                }
                ReviewLayerKind.COVERAGE, ReviewLayerKind.IMAGE -> copy.pictures[l.id]?.let { decode(it, 1600) }
            }
            if (bmp != null) out[l.id] = bmp
        }
        return out
    }

    private fun decode(bytes: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    companion object {
        private const val TAG = "DroneSurvey/Review"
        const val GROUND_ONLY = "Models open on the ground only. Land first."
        const val CLOSED_FLYING = "Models closed: the drone isn't on the ground."
    }
}
