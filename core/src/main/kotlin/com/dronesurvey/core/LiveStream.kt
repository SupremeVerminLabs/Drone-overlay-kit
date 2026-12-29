package com.dronesurvey.core

import java.net.URI

/** The drone's live video going out to an RTMP server the pilot typed (YouTube, Facebook, a client's own server). */
data class LiveStreamState(
    val streaming: Boolean = false,
    /** Where it goes, with the stream key hidden ([LiveStream.shown]). */
    val to: String? = null,
    val videoKbps: Double? = null,
    val fps: Double? = null,
    /** Why it stopped or didn't start; null while all is well. */
    val problem: String? = null,
)

object LiveStream {
    /**
     * Null when [url] can be streamed to, else why not. DJI's live stream speaks RTMP only; rtmps:// is let through for
     * servers that take it, but whether SDK 4.18 can is unchecked (docs/FLIGHT_TESTS.md L3).
     */
    fun problem(url: String): String? {
        val u = url.trim()
        if (u.isEmpty()) return "Type the server's address, starting rtmp://."
        val parsed = runCatching { URI(u) }.getOrNull() ?: return "That isn't a web address."
        if (parsed.scheme?.lowercase() !in setOf("rtmp", "rtmps")) return "The address must start with rtmp:// (the kind YouTube and Facebook give for streaming software)."
        if (parsed.host.isNullOrBlank()) return "The address has no server name."
        if (u.any { it.isWhitespace() }) return "The address can't have spaces."
        return null
    }

    /**
     * The address with its last part (usually the private stream key) hidden, for the screen and the log:
     * rtmp://a.rtmp.youtube.com/live2/abcd-1234 -> rtmp://a.rtmp.youtube.com/live2/••••1234.
     */
    fun shown(url: String): String {
        val u = url.trim()
        val cut = u.lastIndexOf('/')
        if (cut < 0 || cut < u.indexOf("://") + 3) return u
        val key = u.substring(cut + 1)
        return if (key.length <= 4) u.substring(0, cut + 1) + "••••" else u.substring(0, cut + 1) + "••••" + key.takeLast(4)
    }

    /** One line for the panel. */
    fun line(s: LiveStreamState): String = when {
        s.streaming -> "Live to ${s.to ?: "the server"}" + listOfNotNull(s.videoKbps?.let { "${it.toInt()} kbps" }, s.fps?.let { "${it.toInt()} fps" })
            .joinToString(" · ").let { if (it.isEmpty()) "" else " · $it" }
        s.problem != null -> "Not streaming. ${s.problem}"
        else -> "Not streaming."
    }
}
