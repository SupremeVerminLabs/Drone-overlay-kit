package com.dronesurvey.app.fork

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.mesh.FromRadio
import com.dronesurvey.core.mesh.MeshBook
import com.dronesurvey.core.mesh.MeshMsgs
import com.dronesurvey.core.mesh.MeshNode
import com.dronesurvey.core.mesh.MeshShare
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** A paired Bluetooth device the pilot can pick. */
data class MeshDevice(val address: String, val name: String)

enum class MeshLinkState { OFF, CONNECTING, LIVE, LOST, FAILED }

/** What the mesh view shows (pack 03 O/P). */
data class MeshView(
    val state: MeshLinkState = MeshLinkState.OFF,
    val radioName: String? = null,
    val message: String? = null,
    val nodes: List<MeshNode> = emptyList(),
    /** The radio's primary channel name ("" = the preset's default name), once the radio has said. */
    val channelName: String? = null,
    val sending: Boolean = false,
    /** After a send: what happened locally. Channel messages have no delivery receipt, so this never says "received". */
    val sendResult: String? = null,
)

/**
 * Feature fork, Astra pack 03 O and P: Meshtastic nodes from the pilot's own radio, over Bluetooth.
 * Connects only when the pilot presses Connect. Then it only listens: the one write on connect asks the radio for its node
 * list (it changes nothing on the node). The only other write is one position packet, when the pilot presses Send, with a
 * fresh drone fix and a live link: no queue, no retries, no automatic sends. No settings, channels or admin messages, ever.
 */
@SuppressLint("MissingPermission")
class MeshFeatures(private val context: Context, private val telemetry: StateFlow<Telemetry>) {
    companion object {
        private val SERVICE: UUID = UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd")
        private val TO_RADIO: UUID = UUID.fromString("f75c76d2-129e-4dad-a1dd-7866124401e7")
        private val FROM_RADIO: UUID = UUID.fromString("2c55e69e-4993-11ed-b878-0242ac120002")
        private val FROM_NUM: UUID = UUID.fromString("ed9da18c-a800-4f66-a670-aa7547e34453")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val h = Handler(Looper.getMainLooper())
    private val _view = MutableStateFlow(MeshView())
    val view: StateFlow<MeshView> = _view
    private val book = MeshBook()

    private var gatt: BluetoothGatt? = null
    private var device: MeshDevice? = null
    private var toRadio: BluetoothGattCharacteristic? = null
    private var fromRadio: BluetoothGattCharacteristic? = null
    private var fromNum: BluetoothGattCharacteristic? = null
    private var attempts = 0
    private var live = false
    private var closed = true

    private sealed class Op { class Write(val b: ByteArray, val isSend: Boolean) : Op(); object Read : Op(); object Subscribe : Op() }
    private val queue = ArrayDeque<Op>()
    private var busy = false
    private var readPending = false
    private var lastReadMs = 0L
    private val poll = object : Runnable {
        override fun run() {
            if (closed) return
            if (fromRadio != null && !busy && queue.isEmpty() && SystemClock.elapsedRealtime() - lastReadMs > 2000) enqueue(Op.Read)
            refreshNodes()
            h.postDelayed(this, 1000)
        }
    }

    private fun canConnect() = Build.VERSION.SDK_INT < 31 ||
        context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Paired devices, Meshtastic-looking names first. Empty when Bluetooth is off or not allowed. */
    fun pairedDevices(): List<MeshDevice> = runCatching {
        if (!canConnect()) return emptyList()
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        adapter.bondedDevices.orEmpty().map { MeshDevice(it.address, it.name ?: it.address) }
            .sortedWith(compareByDescending<MeshDevice> { d -> listOf("meshtastic", "rak", "heltec", "t-beam", "tbeam", "wisblock").any { d.name.lowercase().contains(it) } }.thenBy { it.name })
    }.getOrDefault(emptyList())

    fun bluetoothProblem(): String? = runCatching {
        if (!canConnect()) return "Allow Nearby devices for this app to list your radio"
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: return "This phone has no Bluetooth"
        if (!adapter.isEnabled) "Bluetooth is off" else null
    }.getOrDefault("Bluetooth isn't available")

    /** On the pilot's press only. */
    fun connect(d: MeshDevice) {
        disconnect(silent = true)
        device = d; closed = false; attempts = 0; live = false
        _view.value = _view.value.copy(state = MeshLinkState.CONNECTING, radioName = d.name, message = "Connecting to ${d.name}…", sendResult = null)
        connectGatt()
        h.postDelayed(poll, 1000)
    }

    fun disconnect(silent: Boolean = false) {
        closed = true; live = false
        h.removeCallbacksAndMessages(null)
        runCatching { gatt?.disconnect(); gatt?.close() }
        gatt = null; toRadio = null; fromRadio = null; fromNum = null
        queue.clear(); busy = false; readPending = false
        if (!silent) _view.value = _view.value.copy(state = MeshLinkState.OFF, message = null, sending = false)
    }

    private fun connectGatt() {
        attempts++
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: run { fail("This phone has no Bluetooth"); return }
        val d = device ?: return
        gatt = runCatching { adapter.getRemoteDevice(d.address).connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE) }.getOrNull()
        if (gatt == null) fail("Couldn't start Bluetooth")
    }

    private fun fail(msg: String) { _view.value = _view.value.copy(state = MeshLinkState.FAILED, message = msg, sending = false) }

    private fun refreshNodes() { _view.value = _view.value.copy(nodes = book.all()) }

    private fun onFromRadio(b: ByteArray) {
        val now = System.currentTimeMillis()
        when (val m = runCatching { MeshMsgs.decodeFromRadio(b) }.getOrDefault(FromRadio.Other)) {
            is FromRadio.MyInfo -> book.myNodeNum = m.myNodeNum
            is FromRadio.Node -> book.onNodeInfo(m.node, now)
            is FromRadio.Packet -> book.onPacket(m.packet, now)
            is FromRadio.Channel -> if (m.index == 0) _view.value = _view.value.copy(channelName = m.name)
            is FromRadio.ConfigComplete -> _view.value = _view.value.copy(message = null)
            FromRadio.Other -> {}
        }
        refreshNodes()
    }

    /**
     * Pack 03 P: one position packet with the drone's fix, on the pilot's press. Refused (with the reason) unless the link is
     * live, the fix is fresh and nothing is already sending. The result only ever says it was handed to the radio.
     */
    fun sendDronePosition(fixAgeMs: Long?): String? {
        val v = _view.value
        MeshShare.blocker(live && toRadio != null, fixAgeMs, v.sending)?.let { return it }
        val p = telemetry.value.position?.takeIf { it.valid } ?: return "No drone position to share"
        val id = (System.nanoTime() and 0x7fffffffL).coerceAtLeast(1)
        _view.value = v.copy(sending = true, sendResult = null)
        enqueue(Op.Write(MeshMsgs.positionPacket(p.lat, p.lon, System.currentTimeMillis() / 1000, id), isSend = true))
        return null
    }

    private fun enqueue(op: Op) {
        if (op is Op.Read) { if (readPending) return; readPending = true }
        queue.addLast(op); pump()
    }

    private fun pump() {
        if (busy || closed) return
        val g = gatt ?: return
        val op = queue.removeFirstOrNull() ?: return
        busy = true
        val ok = runCatching {
            when (op) {
                is Op.Write -> write(g, toRadio!!, op.b)
                Op.Read -> { readPending = false; lastReadMs = SystemClock.elapsedRealtime(); g.readCharacteristic(fromRadio) }
                Op.Subscribe -> subscribe(g)
            }
        }.getOrDefault(false)
        if (!ok) {
            busy = false
            when (op) {
                // a send that didn't go is reported, never retried
                is Op.Write -> if (op.isSend) _view.value = _view.value.copy(sending = false, sendResult = "Not sent: the radio didn't take it") else h.postDelayed({ queue.addFirst(op); pump() }, 300)
                Op.Read -> h.postDelayed({ enqueue(Op.Read) }, 300)
                Op.Subscribe -> h.postDelayed({ queue.addFirst(op); pump() }, 300)
            }
        } else if (op is Op.Write && op.isSend) pendingSend = true
    }

    private var pendingSend = false
    private fun done() { busy = false; pump() }

    @Suppress("DEPRECATION")
    private fun write(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, v, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
        else { c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; c.value = v; g.writeCharacteristic(c) }

    @Suppress("DEPRECATION")
    private fun subscribe(g: BluetoothGatt): Boolean {
        val c = fromNum ?: return false
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(CCCD) ?: return false
        val v = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == BluetoothGatt.GATT_SUCCESS else { d.value = v; g.writeDescriptor(d) }
    }

    private fun onRead(value: ByteArray, status: Int) {
        if (status != BluetoothGatt.GATT_SUCCESS) { fail("Reading the radio failed. Pair it in Android's Bluetooth settings first."); done(); return }
        if (value.isNotEmpty()) { onFromRadio(value); enqueue(Op.Read) }
        done()
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) { h.post {
            if (g != gatt || closed) return@post
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                if (!g.requestMtu(512)) g.discoverServices()
            } else if (!live && attempts < 3) {
                runCatching { g.close() }; gatt = null
                h.postDelayed({ if (!closed) connectGatt() }, 1500)
            } else {
                runCatching { g.close() }; gatt = null
                val wasLive = live; live = false; toRadio = null; fromRadio = null; fromNum = null; queue.clear(); busy = false
                // positions keep their own age; only the link state changes
                _view.value = _view.value.copy(state = if (wasLive) MeshLinkState.LOST else MeshLinkState.FAILED, sending = false,
                    message = if (wasLive) "Link to the radio lost. Positions keep their age." else
                        "Couldn't connect. Is the Meshtastic app connected to it? A radio takes one phone at a time.")
            }
        } }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { h.post { if (g == gatt) g.discoverServices() } }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { h.post {
            if (g != gatt) return@post
            val s = g.getService(SERVICE)
            toRadio = s?.getCharacteristic(TO_RADIO); fromRadio = s?.getCharacteristic(FROM_RADIO); fromNum = s?.getCharacteristic(FROM_NUM)
            if (toRadio == null || fromRadio == null || fromNum == null) { fail("That device isn't a Meshtastic radio"); return@post }
            live = true
            _view.value = _view.value.copy(state = MeshLinkState.LIVE, message = "Reading the node list…")
            enqueue(Op.Subscribe)
            // asks for the node list; changes nothing on the node
            enqueue(Op.Write(MeshMsgs.wantConfig((System.nanoTime() and 0x7fffffffL) or 0x10000L), isSend = false))
        } }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { h.post {
            if (g != gatt) return@post
            if (pendingSend) {
                pendingSend = false
                _view.value = _view.value.copy(sending = false, sendResult = if (status == BluetoothGatt.GATT_SUCCESS)
                    "Handed to your radio to send once. Channel messages have no delivery receipt." else "Not sent: the radio refused it ($status)")
            } else if (status != BluetoothGatt.GATT_SUCCESS) fail("Writing to the radio failed ($status). Is it paired?")
            if (status == BluetoothGatt.GATT_SUCCESS) enqueue(Op.Read)
            done()
        } }

        @Deprecated("pre-33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) { val v = c.value?.copyOf() ?: ByteArray(0); h.post { if (g == gatt) onRead(v, status) } }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            val v = value.copyOf(); h.post { if (g == gatt) onRead(v, status) }
        }

        @Deprecated("pre-33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33 && c.uuid == FROM_NUM) h.post { if (g == gatt) enqueue(Op.Read) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (c.uuid == FROM_NUM) h.post { if (g == gatt) enqueue(Op.Read) }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { h.post { if (g == gatt) done() } }
    }

    /** Demo / tests only: show nodes without a radio (the demo never connects to anything). */
    fun demoNodes(nodes: List<com.dronesurvey.core.mesh.MeshNodeInfo>) {
        val now = System.currentTimeMillis()
        nodes.forEach { book.onNodeInfo(it, now) }
        refreshNodes()
    }
}
