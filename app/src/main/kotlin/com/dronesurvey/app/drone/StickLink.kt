package com.dronesurvey.app.drone

import com.dronesurvey.core.FailSafe
import com.dronesurvey.core.PilotInput
import com.dronesurvey.core.StickCommand
import kotlinx.coroutines.flow.StateFlow

/**
 * Feature fork: virtual sticks and the drone's signal-loss setting. Only [com.dronesurvey.app.fork.AutoSticksController]
 * calls these, and only after the pilot turned automated sticks on, armed them and started a move on screen.
 */
interface StickLink {
    /** What the pilot is doing on the remote (sticks, pause button). Null sticks: the remote doesn't report them. */
    val pilot: StateFlow<PilotInput>
    /** The drone's own choice when the remote's signal is lost completely. */
    val failSafe: StateFlow<FailSafe>
    /** When [failSafe] was last read back from the drone (SystemClock.elapsedRealtime), or null if never on this link. */
    val failSafeReadAtMs: Long?
    /** The drone's return-home height above takeoff, metres, if read. */
    val returnHeightM: StateFlow<Int?>

    /** Reads the signal-loss setting from the drone again. Sends nothing that changes the drone. */
    fun refreshFailSafe()
    /** Changes the drone's signal-loss setting. Only on the pilot's press. */
    fun setFailSafe(value: FailSafe, done: Done)

    /** The pilot armed (or disarmed) automated sticks. The demo drone stops circling and hovers; the real drone is untouched. */
    fun armed(on: Boolean) {}

    /** Virtual stick mode on or off. Off gives the drone back to the remote's sticks. */
    fun setVirtualSticks(on: Boolean, done: Done)
    /** One stick command; needs repeating 5 to 25 times a second, or the drone hovers. */
    fun send(command: StickCommand, done: Done)
}
