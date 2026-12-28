package com.dronesurvey.app.companion

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.dronesurvey.core.AccessUnits
import com.dronesurvey.core.AnnexBSplitter
import com.dronesurvey.core.H264
import com.dronesurvey.core.KeyframeGate
import java.nio.ByteBuffer

/**
 * The second phone's live stream decoder (docs/COMPANION.md, "Picture options"): the main phone's DJI video bytes come
 * in over the link, are cut into pictures, and Android's H.264 decoder draws them on the screen's surface. It starts
 * only at a keyframe with its parameter sets; when the decoder is busy it drops to the next keyframe rather than
 * queueing, so the picture skips instead of falling behind. [onFail] fires once if the stream can't be shown, and the
 * second phone then asks for the light picture.
 *
 * Assumption, not yet checked on a real drone: DJI's VideoDataListener hands over a plain H.264 Annex-B stream.
 */
class LiveDecoder(private val onFail: (String) -> Unit, private val onFrame: () -> Unit) {
    private val lock = Any()
    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    private val splitter = AnnexBSplitter()
    private val pictures = AccessUnits()
    private val gate = KeyframeGate()
    private val info = MediaCodec.BufferInfo()
    private var width = 1280
    private var height = 720
    private var firstBytesAt = 0L
    private var decoded = false
    private var failed = false
    private var pts = 0L

    fun setSize(w: Int, h: Int) { if (w > 0 && h > 0) { width = w; height = h } }

    fun attach(s: Surface) = synchronized(lock) { releaseCodec(); surface = s; restart() }

    fun detach(s: Surface) = synchronized(lock) { if (surface === s) { releaseCodec(); surface = null; restart() } }

    /** Starts over: the next keyframe starts the picture again (also clears an earlier failure). */
    fun reset() = synchronized(lock) { releaseCodec(); failed = false; decoded = false; firstBytesAt = 0L; restart() }

    private fun restart() { splitter.reset(); pictures.reset(); gate.skip() }

    /** Bytes from the link, on the link's reading thread. */
    fun push(data: ByteArray) = synchronized(lock) {
        if (failed) return@synchronized
        val s = surface ?: return@synchronized
        val now = SystemClock.elapsedRealtime()
        if (firstBytesAt == 0L) firstBytesAt = now
        if (!decoded && now - firstBytesAt > START_TIMEOUT_MS) { fail("No picture came from the live stream."); return@synchronized }
        for (nal in splitter.push(data)) {
            val pic = pictures.push(nal) ?: continue
            for (p in gate.feed(pic)) if (!decode(s, p)) return@synchronized
        }
    }

    private fun decode(s: Surface, pic: ByteArray): Boolean {
        val c = codec ?: start(s, pic) ?: return false
        try {
            val i = c.dequeueInputBuffer(0)
            if (i < 0) { gate.skip(); drain(c); return true } // busy: skip to the next keyframe, don't wait
            val b: ByteBuffer = c.getInputBuffer(i) ?: return true
            b.clear()
            if (pic.size > b.capacity()) { c.queueInputBuffer(i, 0, 0, 0, 0); gate.skip(); return true }
            b.put(pic)
            pts += 33_333
            c.queueInputBuffer(i, 0, pic.size, pts, 0)
            drain(c)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "live decode failed", e)
            fail("The live stream couldn't be decoded on this phone.")
            return false
        }
    }

    private fun drain(c: MediaCodec) {
        repeat(8) {
            val o = c.dequeueOutputBuffer(info, 0)
            when {
                o >= 0 -> { c.releaseOutputBuffer(o, true); decoded = true; onFrame() }
                o == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                else -> {} // format or buffers changed: look again
            }
        }
    }

    /** The decoder, set up from the keyframe picture's own parameter sets. */
    private fun start(s: Surface, keyframe: ByteArray): MediaCodec? = try {
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        H264.unit(keyframe, H264.SPS)?.let { f.setByteBuffer("csd-0", ByteBuffer.wrap(it)) }
        H264.unit(keyframe, H264.PPS)?.let { f.setByteBuffer("csd-1", ByteBuffer.wrap(it)) }
        MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply { configure(f, s, null, 0); start() }.also { codec = it }
    } catch (e: Exception) {
        Log.w(TAG, "live decoder start failed", e)
        fail("This phone has no decoder for the live stream.")
        null
    }

    private fun fail(why: String) {
        if (failed) return
        failed = true
        releaseCodec()
        onFail(why)
    }

    private fun releaseCodec() {
        val c = codec ?: return
        codec = null
        runCatching { c.stop() }; runCatching { c.release() }
    }

    fun close() = synchronized(lock) { releaseCodec(); surface = null }

    private companion object {
        const val TAG = "DroneSurvey/Live"
        /** No decoded picture this long after the first live bytes: give up and ask for the light picture. */
        const val START_TIMEOUT_MS = 8_000L
    }
}
