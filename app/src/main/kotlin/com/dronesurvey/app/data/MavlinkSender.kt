package com.dronesurvey.app.data

import android.util.Log
import com.dronesurvey.core.MavlinkOut
import com.dronesurvey.core.Telemetry
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Sends the drone's telemetry as MAVLink over UDP (core/MavlinkOut.kt) to a laptop on the same Wi-Fi: position, attitude,
 * gauges and GPS five times a second, heartbeat and battery once a second, a "watch only" line every 10 s, and nothing at all while the drone's link is lost
 * or stale. Send only: the socket is never read.
 */
class MavlinkSender(private val scope: CoroutineScope, private val telemetry: () -> Telemetry, private val altAmslM: () -> Double?, val sysId: Int) {
    /**
     * [paused]: sending is on, but the drone's link isn't live, so nothing is going out until it is (MavlinkOut.live).
     * [retrying]: the phone couldn't send (Wi-Fi dropped or roaming); it keeps trying five times a second.
     */
    data class State(val sending: Boolean = false, val to: String? = null, val packets: Long = 0, val problem: String? = null,
                     val paused: Boolean = false, val retrying: Boolean = false)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var job: Job? = null
    /** Bumped by every start and stop; a job only writes the state while it is still the current one, so a stopped job can't. */
    private var gen = 0

    private fun set(myGen: Int, s: State): Unit = synchronized(this) { if (gen == myGen) _state.value = s }

    fun start(target: Pair<String, Int>): Unit = synchronized(this) {
        stop()
        val my = gen
        val (host, port) = target
        job = scope.launch(Dispatchers.IO) {
            val boot = System.currentTimeMillis()
            var seq = 0
            var sent = 0L
            try {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    val to = InetAddress.getByName(host)
                    set(my, State(true, "$host:$port"))
                    var tick = 0
                    while (isActive) {
                        val t = telemetry()
                        val now = System.currentTimeMillis()
                        val alt = altAmslM()
                        val live = MavlinkOut.live(t)
                        // a lost link sends nothing, so the laptop shows "lost communication" instead of a frozen drone
                        val frames = if (!live) emptyList() else buildList {
                            if (tick % 5 == 0) { add(MavlinkOut.heartbeat(t, seq++, sysId)); add(MavlinkOut.sysStatus(t, seq++, sysId)) }
                            // every 10 s, so the ground station's message list says its Return/Land buttons do nothing here
                            if (tick % 50 == 0) add(MavlinkOut.statusText(MavlinkOut.WATCH_ONLY_TEXT, seq++, sysId))
                            MavlinkOut.position(t, now - boot, alt, seq++, sysId)?.let { add(it) }
                            add(MavlinkOut.attitude(t, now - boot, seq++, sysId))
                            add(MavlinkOut.vfrHud(t, seq++, sysId))
                            add(MavlinkOut.gps(t, now * 1000, alt, seq++, sysId))
                        }
                        // a Wi-Fi blip (no network while roaming, a hotspot dropping) skips this round only; the next one tries again
                        val ok = try { for (f in frames) { socket.send(DatagramPacket(f, f.size, to, port)); sent++ }; true } catch (e: java.io.IOException) { false }
                        seq = seq and 0xFF
                        val s = State(true, "$host:$port", sent, paused = !live, retrying = !ok)
                        val shown = _state.value
                        if (tick % 5 == 0 || shown.paused != s.paused || shown.retrying != s.retrying) set(my, s)
                        tick++
                        delay(200)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("DroneSurvey/Mavlink", "send: ${e.javaClass.simpleName}")
                set(my, State(problem = "Stopped: couldn't send to $host:$port (${e.javaClass.simpleName}). Is the phone on the laptop's Wi-Fi?"))
            }
        }
    }

    fun stop(): Unit = synchronized(this) {
        gen++
        job?.cancel(); job = null
        if (_state.value.sending) _state.value = State()
    }
}
