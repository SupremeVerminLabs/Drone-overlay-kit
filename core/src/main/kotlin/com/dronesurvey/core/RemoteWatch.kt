package com.dronesurvey.core

/**
 * Picks the remote up as soon as DJI Fly lets go of it, with no replugging.
 *
 * Only one app at a time can hold the remote's USB link. When DJI Fly closes, Android doesn't tell this app that the
 * remote is free again, so a single "connect" try made while DJI Fly still held it stays failed until the cable is
 * replugged. While this app is on screen without a link, this keeps asking again: every few seconds at first, then less
 * often. It also says when the remote is plugged in but still not linked after a while, which almost always means another
 * app (DJI Fly) has it, so the screen can offer to close DJI Fly.
 *
 * Asking for the link sends nothing to the drone. Pure logic with an injected clock; the DJI calls live in the app.
 */
class RemoteWatch(private val now: () -> Long) {
    private var since = -1L
    private var lastAsk = -1L

    /** Starts over: the app left the screen, or the link came up. */
    fun reset() { since = -1L; lastAsk = -1L }

    /**
     * Called about once a second. True when it is time to ask for the remote again. Never while the app is off screen,
     * already linked, or has handed the remote to DJI Fly on purpose. The first call only starts the clock, because the
     * app asks once by itself when it comes on screen.
     */
    fun shouldAsk(onScreen: Boolean, linked: Boolean, handedOff: Boolean): Boolean {
        if (!onScreen || linked || handedOff) { reset(); return false }
        val t = now()
        if (since < 0) { since = t; lastAsk = t; return false }
        val gap = if (t - since < FAST_FOR_MS) FAST_GAP_MS else SLOW_GAP_MS
        if (t - lastAsk < gap) return false
        lastAsk = t
        return true
    }

    /** The remote is plugged in and on screen, yet nothing has linked for [BUSY_AFTER_MS]: another app most likely has it. */
    fun busy(onScreen: Boolean, linked: Boolean, handedOff: Boolean, plugged: Boolean): Boolean =
        onScreen && !linked && !handedOff && plugged && since >= 0 && now() - since >= BUSY_AFTER_MS

    companion object {
        const val FAST_GAP_MS = 3_000L
        const val FAST_FOR_MS = 60_000L
        const val SLOW_GAP_MS = 10_000L
        const val BUSY_AFTER_MS = 10_000L
    }
}
