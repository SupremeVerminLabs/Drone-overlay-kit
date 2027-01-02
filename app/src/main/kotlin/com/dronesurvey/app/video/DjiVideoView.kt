package com.dronesurvey.app.video

import android.graphics.SurfaceTexture
import android.util.Log
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import dji.sdk.camera.VideoFeeder
import dji.sdk.codec.DJICodecManager

/**
 * The drone's live camera picture. DJI's decoder draws straight onto a TextureView. [onSize] reports the stream's own
 * width and height so the AR layer can match its shape.
 */
@Composable
fun DjiVideoView(modifier: Modifier, onSize: (Int, Int) -> Unit) {
    val ctx = LocalContext.current
    val holder = remember { VideoHolder(onSize) }
    // the second phone's video copy (companion mode) reads this view; it only reads the picture
    val tv = remember { arrayOfNulls<TextureView>(1) }
    DisposableEffect(Unit) {
        com.dronesurvey.app.companion.LiveTap.viewShown(true)
        onDispose { holder.release(); tv[0]?.let { com.dronesurvey.app.companion.VideoTap.detach(it) }; com.dronesurvey.app.companion.LiveTap.viewShown(false) }
    }
    AndroidView(modifier = modifier, factory = {
        TextureView(ctx).apply { surfaceTextureListener = holder.listener(ctx); tv[0] = this; com.dronesurvey.app.companion.VideoTap.attach(this) }
    })
}

private class VideoHolder(private val onSize: (Int, Int) -> Unit) {
    @Volatile private var codec: DJICodecManager? = null
    private val lock = Any()
    // frames arrive on DJI's thread while release() runs on the main thread: both hold the lock, so a frame never goes
    // to a decoder that is being destroyed
    // the second phone's live stream reads the same bytes after the pilot's decoder has them (LiveTap copies only while
    // a second phone takes the live stream)
    private val data = VideoFeeder.VideoDataListener { buf, size ->
        synchronized(lock) { codec?.sendDataToDecoder(buf, size) }
        com.dronesurvey.app.companion.LiveTap.offer(buf, size)
    }
    private var attached = false

    fun listener(ctx: android.content.Context) = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            try {
                if (codec == null) codec = DJICodecManager(ctx, surface, width, height).apply {
                    setOnVideoSizeChangedListener { w, h -> if (w > 0 && h > 0) { onSize(w, h); com.dronesurvey.app.companion.LiveTap.size(w, h) } }
                }
                if (!attached) attached = VideoFeeder.getInstance()?.primaryVideoFeed?.addVideoDataListener(data) == true
            } catch (t: Throwable) { Log.e("DroneSurvey/Video", "video start failed", t) }
        }
        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
            runCatching { codec?.onSurfaceSizeChanged(width, height, 0) }
        }
        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { release(); return true }
        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = com.dronesurvey.app.data.VideoFrames.drawn()
    }

    fun release() {
        runCatching { if (attached) VideoFeeder.getInstance()?.primaryVideoFeed?.removeVideoDataListener(data) }
        attached = false
        val c = synchronized(lock) { codec.also { codec = null } }
        runCatching { c?.cleanSurface(); c?.destroyCodec() }
    }
}
