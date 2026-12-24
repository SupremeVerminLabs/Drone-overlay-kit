package com.dronesurvey.core

/** Who holds the DJI remote's USB link: this app, or (after a switch away) another app such as DJI Fly. */
enum class LinkState { HELD, HANDED_OFF, RECONNECTING }

/**
 * Switching between this app and DJI Fly mid-flight. Only one app at a time can use the remote's USB link, so this app
 * lets go of it whenever it goes to the background (so DJI Fly can pick it up) and asks for it back when it returns.
 *
 * Nothing here sends anything to the drone. While no app holds the link, the drone keeps flying on the remote's sticks,
 * and the remote's own pause and return-home buttons still work, because the remote talks to the drone directly.
 *
 * Pure logic with an injected clock, so it can be unit-tested; the DJI calls live in the app's DjiDrone.
 */
class Handoff(private val now: () -> Long) {
    // Read from DJI's callback threads as well as the main thread: fields are volatile and changes are synchronized.
    @Volatile var state: LinkState = LinkState.HELD; private set
    @Volatile private var since = 0L
    /** Whether the drone was in the air when the link was let go, so the screen doesn't offer Take off while reconnecting. */
    @Volatile var wasFlying = false; private set

    /** The app went to the background (or the DJI Fly button was pressed). Returns true when the link should be let go. */
    @Synchronized
    fun leave(connected: Boolean, flying: Boolean): Boolean {
        if (state != LinkState.HELD || !connected) return false
        state = LinkState.HANDED_OFF; since = now(); wasFlying = flying
        return true
    }

    /** The app came back to the front. Returns true when it should ask for the link again. */
    @Synchronized
    fun back(): Boolean {
        if (state != LinkState.HANDED_OFF) return false
        state = LinkState.RECONNECTING; since = now()
        return true
    }

    /** The drone is connected again (or was never handed off). */
    @Synchronized
    fun connected() { state = LinkState.HELD; wasFlying = false }

    /** Gives up waiting (for example the remote was unplugged): back to the normal not-connected screen. */
    @Synchronized
    fun reset() { state = LinkState.HELD; wasFlying = false }

    val waitingMs: Long get() = if (state == LinkState.RECONNECTING) now() - since else 0L

    /** The one line the screen shows about the switch, or null when there's nothing to say. */
    fun message(): String? = when (state) {
        LinkState.HELD -> null
        LinkState.HANDED_OFF -> "The remote is free for DJI Fly. Come back here to reconnect."
        LinkState.RECONNECTING -> if (waitingMs < SLOW_MS)
            "Reconnecting to the remote…" + if (wasFlying) " The drone keeps flying on the sticks." else ""
        else
            "Still reconnecting. If DJI Fly is open, swipe it away in Recents (the drone keeps flying), or unplug and replug the remote's cable."
    }

    companion object {
        /** After this long without the drone, the message suggests closing DJI Fly or replugging. */
        const val SLOW_MS = 10_000L
    }
}
