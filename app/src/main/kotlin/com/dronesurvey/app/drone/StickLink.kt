package com.dronesurvey.app.drone

import com.dronesurvey.core.FailSafe
import com.dronesurvey.core.PilotEdges
import com.dronesurvey.core.PilotInput
import com.dronesurvey.core.StickCommand
import kotlinx.coroutines.flow.StateFlow

/**
 * Feature fork: virtual sticks and the drone's signal-loss setting. Only [com.dronesurvey.app.fork.AutoSticksController]
 * calls these, and only after the pilot turned automated sticks on, armed them and started a move on screen.
 *
 * Times are SystemClock.elapsedRealtime() on this phone, taken when the report arrived (pack 05: receipt times, not the
 * drone's clock, decide what is fresh).
 */
interface StickLink {
    /** What the pilot is doing on the remote (sticks, pause button). Null sticks: the remote doesn't report them. */
    val pilot: StateFlow<PilotInput>
    /** When the remote last reported its sticks on this link, or null if never. Missing is never the same as centred. */
    val pilotAtMs: Long?
    /** The remote has reported a pushed stick on this link, so a touch is known to reach the app. */
    val sticksSeen: Boolean get() = true
    /** When the flight controller last reported its state on this link (the heartbeat), or null if never. */
    val stateAtMs: Long?
    /** The drone's own choice when the remote's signal is lost completely. */
    val failSafe: StateFlow<FailSafe>
    /** When [failSafe] was last read back from the drone, or null if never on this link. */
    val failSafeReadAtMs: Long?
    /** The drone's return-home height above takeoff, metres, if read. */
    val returnHeightM: StateFlow<Int?>

    /**
     * Pause, return-home, mode-switch changes and stick movement, latched the moment the remote reported them and handed over
     * once: a press shorter than one tick still counts (pack 05 P0).
     */
    fun takeEdges(): PilotEdges

    /** Called with no argument whenever this link ends or changes (USB unplugged, a new drone), so the app can react at once. */
    fun onLinkChange(listener: (() -> Unit)?) {}

    /** Reads the signal-loss setting from the drone again. Sends nothing that changes the drone. */
    fun refreshFailSafe()
    /** Changes the drone's signal-loss setting. Only on the pilot's press. */
    fun setFailSafe(value: FailSafe, done: Done)

    /** The pilot armed (or disarmed) automated sticks. The demo drone stops circling and hovers; the real drone is untouched. */
    fun armed(on: Boolean) {}

    /** Virtual stick mode on or off. Off gives the drone back to the remote's sticks. A success answer alone proves nothing. */
    fun setVirtualSticks(on: Boolean, done: Done)
    /** Reads back whether virtual stick mode is on: on = null with an error when it couldn't be read. */
    fun readVirtualSticks(done: (on: Boolean?, error: String?) -> Unit)
    /** One stick command; needs repeating 5 to 25 times a second, or the drone hovers. */
    fun send(command: StickCommand, done: Done)
}
