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
 * gauges and GPS five times a second, heartbeat and battery once a second, and nothing at all while the drone's link is lost
 * or stale. Send only: the socket is never read.
 */
class MavlinkSender(private val scope: CoroutineScope, private val telemetry: () -> Telemetry, private val altAmslM: () -> Double?) {
    /** [paused]: sending is on, but the drone's link isn't live, so nothing is going out until it is (MavlinkOut.live). */
    data class State(val sending: Boolean = false, val to: String? = null, val packets: Long = 0, val problem: String? = null, val paused: Boolean = false)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var job: Job? = null

    fun start(target: Pair<String, Int>) {
        stop()
        val (host, port) = target
        job = scope.launch(Dispatchers.IO) {
            val boot = System.currentTimeMillis()
            var seq = 0
            var sent = 0L
            try {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    val to = InetAddress.getByName(host)
                    _state.value = State(true, "$host:$port")
                    var tick = 0
                    while (isActive) {
                        val t = telemetry()
                        val now = System.currentTimeMillis()
                        val alt = altAmslM()
                        val live = MavlinkOut.live(t)
                        // a lost link sends nothing, so the laptop shows "lost communication" instead of a frozen drone
                        val frames = if (!live) emptyList() else buildList {
                            if (tick % 5 == 0) { add(MavlinkOut.heartbeat(t, seq++)); add(MavlinkOut.sysStatus(t, seq++)) }
                            MavlinkOut.position(t, now - boot, alt, seq++)?.let { add(it) }
                            add(MavlinkOut.attitude(t, now - boot, seq++))
                            add(MavlinkOut.vfrHud(t, seq++))
                            add(MavlinkOut.gps(t, now * 1000, alt, seq++))
                        }
                        for (f in frames) { socket.send(DatagramPacket(f, f.size, to, port)); sent++ }
                        seq = seq and 0xFF
                        if (tick % 5 == 0 || _state.value.paused == live) _state.value = State(true, "$host:$port", sent, paused = !live)
                        tick++
                        delay(200)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("DroneSurvey/Mavlink", "send: ${e.javaClass.simpleName}")
                _state.value = State(problem = "Stopped: couldn't send to $host:$port (${e.javaClass.simpleName}). Is the phone on the laptop's Wi-Fi?")
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null
        if (_state.value.sending) _state.value = State()
    }
}
