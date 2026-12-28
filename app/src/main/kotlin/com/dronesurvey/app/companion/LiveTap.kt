package com.dronesurvey.app.companion

import android.os.SystemClock

/**
 * The live stream for the second phone (docs/COMPANION.md, "Picture options"): DJI's video feed hands its bytes to
 * DjiVideoView's decoder, and the same listener offers them here. Nothing is copied unless a second phone is taking
 * the live stream, nothing extra is asked of the drone's radio, and the pilot's own picture is untouched.
 */
object LiveTap {
    /** Set by the main phone's link while it sends the live stream; called on DJI's video thread. */
    @Volatile var sink: ((ByteArray) -> Unit)? = null
    /** The stream's own size, from DJI's decoder. */
    @Volatile var width = 0; private set
    @Volatile var height = 0; private set
    @Volatile private var lastAt = 0L
    @Volatile private var viewOn = false

    /** DjiVideoView is on screen (it goes away while the pilot is switched to DJI Fly). */
    fun viewShown(on: Boolean) { viewOn = on; if (!on) lastAt = 0L }

    fun size(w: Int, h: Int) { if (w > 0 && h > 0) { width = w; height = h } }

    /** From DJI's video listener, after the bytes went to the pilot's own decoder. */
    fun offer(buf: ByteArray, size: Int) {
        lastAt = SystemClock.elapsedRealtime()
        val s = sink ?: return
        if (size <= 0 || size > buf.size) return
        runCatching { s(buf.copyOf(size)) }
    }

    /** A real live feed is coming in: the video view is up and DJI sent bytes in the last 2 seconds. */
    fun present(): Boolean = viewOn && lastAt > 0 && SystemClock.elapsedRealtime() - lastAt < 2_000
}
