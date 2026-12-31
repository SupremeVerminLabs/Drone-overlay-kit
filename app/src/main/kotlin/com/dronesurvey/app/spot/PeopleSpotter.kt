package com.dronesurvey.app.spot

import android.content.Context
import android.graphics.Bitmap
import com.dronesurvey.app.AppState
import com.dronesurvey.app.companion.VideoTap
import com.dronesurvey.core.Sighting
import com.dronesurvey.core.Spotting
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * People and vehicle spotting on the live video: EfficientDet-Lite0 (Apache 2.0, assets/spotting/NOTICE) run on the phone with
 * TensorFlow Lite, about twice a second, on its own thread so the flight screen never waits for it. Reads a copy of the picture
 * only; nothing leaves the phone and nothing is sent to the drone.
 */
object PeopleSpotter {
    const val MODEL = "spotting/efficientdet_lite0.tflite"
    const val SIZE = 320
    const val EVERY_MS = 500L
    /** The picture copy is this wide; the two tiles of a 16:9 frame are then about 400 px each before the model's 320. */
    const val FRAME_W = 800
    private const val SLOTS = 25

    /** What the spotter sees now, best first; empty while it's off or there's no picture. */
    val spots = MutableStateFlow<List<Sighting>>(emptyList())

    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "spotter").apply { isDaemon = true } }.asCoroutineDispatcher()
    private var interpreter: Interpreter? = null
    private val input: ByteBuffer = ByteBuffer.allocateDirect(SIZE * SIZE * 3).order(ByteOrder.nativeOrder())
    private val pixels = IntArray(SIZE * SIZE)

    /** Spots the live picture until cancelled (the switch goes off or the flight screen goes away), then clears and frees the model. */
    suspend fun run(ctx: Context, app: AppState) {
        try {
            while (true) {
                val frame = VideoTap.frame(app, FRAME_W)
                spots.value = if (frame == null) emptyList() else try { detect(ctx, frame) } finally { frame.recycle() }
                delay(EVERY_MS)
            }
        } finally {
            spots.value = emptyList()
            withContext(kotlinx.coroutines.NonCancellable + thread) { interpreter?.close(); interpreter = null }
        }
    }

    /** Spots on one picture (any size): two looks across a wide frame, merged. */
    suspend fun detect(ctx: Context, frame: Bitmap): List<Sighting> = withContext(thread) {
        val model = interpreter ?: Interpreter(load(ctx), Interpreter.Options().setNumThreads(2)).also { interpreter = it }
        val found = ArrayList<Sighting>()
        for (tile in Spotting.tiles(frame.width, frame.height)) {
            val x = (tile.left * frame.width).toInt(); val w = ((tile.right - tile.left) * frame.width).toInt().coerceAtLeast(1)
            val y = (tile.top * frame.height).toInt(); val h = ((tile.bottom - tile.top) * frame.height).toInt().coerceAtLeast(1)
            val crop = Bitmap.createBitmap(frame, x, y, w.coerceAtMost(frame.width - x), h.coerceAtMost(frame.height - y))
            val scaled = Bitmap.createScaledBitmap(crop, SIZE, SIZE, true)
            if (crop !== frame) crop.recycle()
            scaled.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
            if (scaled !== crop) scaled.recycle()
            input.rewind()
            for (p in pixels) { input.put((p shr 16 and 0xFF).toByte()); input.put((p shr 8 and 0xFF).toByte()); input.put((p and 0xFF).toByte()) }
            input.rewind()
            // the model's own post-processing gives, in this order: boxes (ymin, xmin, ymax, xmax), class, score, count
            val boxes = Array(1) { Array(SLOTS) { FloatArray(4) } }
            val classes = Array(1) { FloatArray(SLOTS) }
            val scores = Array(1) { FloatArray(SLOTS) }
            val count = FloatArray(1)
            model.runForMultipleInputsOutputs(arrayOf<Any>(input), mapOf(0 to boxes, 1 to classes, 2 to scores, 3 to count))
            for (i in 0 until count[0].toInt().coerceIn(0, SLOTS)) {
                val b = boxes[0][i]
                Spotting.inFrame(tile, classes[0][i].toInt(), scores[0][i], b[0], b[1], b[2], b[3])?.let { s -> found += s }
            }
        }
        Spotting.merge(found)
    }

    private fun load(ctx: Context): ByteBuffer {
        val bytes = ctx.assets.open(MODEL).use { it.readBytes() }
        return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply { put(bytes); rewind() }
    }
}
