package com.dronesurvey.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareSession
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.RemoteId
import com.dronesurvey.core.RidDrone
import com.dronesurvey.core.RidTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Listens for other drones' Remote ID (core/RemoteId.kt): Bluetooth adverts (legacy and, where the phone can, long-range
 * BT5), Wi-Fi beacons (Android 11+) and Wi-Fi Aware (NAN) where the phone has it. Listening only; nothing is sent. All
 * callbacks and [tick] run on the main thread.
 * shortcut: Wi-Fi beacons are read only every 30 s (Android's scan limit).
 */
class RemoteIdScanner(private val context: Context) {
    private val tracker = RidTracker()
    private val uuid = ParcelUuid.fromString(RemoteId.SERVICE_UUID)
    private val _drones = MutableStateFlow<List<RidDrone>>(emptyList())
    val drones: StateFlow<List<RidDrone>> = _drones
    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening
    /** What stops some of the listening (Bluetooth off, location off, old Android); null when all of it runs. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem
    private var ble: ScanCallback? = null
    private var wifi: BroadcastReceiver? = null
    private var aware: WifiAwareSession? = null
    private var awareStarting = false
    private var wifiAskedAt = 0L
    private var demoCount = 0

    private fun needed(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_FINE_LOCATION)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    /** What the first prompt asks for: the needed ones, plus Nearby Wi-Fi devices on Android 13+ for Wi-Fi Aware (optional). */
    fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 33) needed() + Manifest.permission.NEARBY_WIFI_DEVICES else needed()

    fun allowed() = needed().all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @SuppressLint("MissingPermission")
    fun start() {
        if (_listening.value) return
        if (!allowed()) { _problem.value = "Android hasn't allowed Nearby devices and Location for this app, so nothing is heard."; return }
        val notes = mutableListOf<String>()
        val lm = context.getSystemService(LocationManager::class.java)
        if (Build.VERSION.SDK_INT >= 28 && lm != null && !lm.isLocationEnabled) notes += "The phone's location is off, so Android passes on no broadcasts."
        runCatching {
            val ad = context.getSystemService(BluetoothManager::class.java)?.adapter
            when {
                ad == null -> notes += "This phone has no Bluetooth."
                !ad.isEnabled -> notes += "Bluetooth is off, so only Wi-Fi Remote ID is heard."
                else -> {
                    val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).apply {
                        // long-range (BT5) adverts carry the whole message pack; not every phone can hear them
                        if (ad.isLeExtendedAdvertisingSupported) { setLegacy(false); setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED) }
                    }.build()
                    val cb = object : ScanCallback() {
                        override fun onScanResult(callbackType: Int, result: ScanResult) = heard(result)
                        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { heard(it) }
                        override fun onScanFailed(errorCode: Int) { _problem.value = "Bluetooth listening failed (Android error $errorCode)." }
                    }
                    val filter = ScanFilter.Builder().setServiceData(uuid, byteArrayOf(RemoteId.APP_CODE.toByte()), byteArrayOf(0xFF.toByte())).build()
                    ad.bluetoothLeScanner.startScan(listOf(filter), settings, cb)
                    ble = cb
                }
            }
        }.onFailure { Log.w(TAG, "Bluetooth scan", it); notes += "Bluetooth listening couldn't start." }
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val wm = context.applicationContext.getSystemService(WifiManager::class.java)!!
            val r = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) = readWifi(wm) }
            val f = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else context.registerReceiver(r, f)
            wifi = r
            readWifi(wm)
        }.onFailure { Log.w(TAG, "Wi-Fi scan", it); notes += "Wi-Fi listening couldn't start." }
        else notes += "Wi-Fi Remote ID needs Android 11 or newer; only Bluetooth is heard."
        startAware(notes)
        _problem.value = notes.joinToString(" ").takeIf { it.isNotEmpty() }
        _listening.value = true
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        ble?.let { cb -> runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(cb) } }
        wifi?.let { runCatching { context.unregisterReceiver(it) } }
        aware?.let { runCatching { it.close() } }
        ble = null; wifi = null; aware = null; awareStarting = false
        tracker.clear(); _drones.value = emptyList(); _problem.value = null
        _listening.value = false
    }

    /** Once a second: drops drones not heard for a minute; asks Android for a Wi-Fi scan every 30 s (its limit is 4 in 2 min). */
    @Suppress("DEPRECATION")
    fun tick(nowMs: Long) {
        if (!_listening.value) return
        if (wifi != null && nowMs - wifiAskedAt > 30_000) {
            wifiAskedAt = nowMs
            runCatching { context.applicationContext.getSystemService(WifiManager::class.java)?.startScan() }
        }
        _drones.value = tracker.drones(nowMs)
    }

    /** Demo mode: a pretend drone circling 120 m round a spot 350 m north-east of [home], its pilot in the middle. */
    fun feedDemo(home: LatLon, nowMs: Long) {
        val a = (nowMs % 120_000) / 120_000.0 * 2 * Math.PI
        val mid = Geo.fromEastNorth(home, 250.0, 250.0)
        val pos = Geo.fromEastNorth(mid, 120 * cos(a), 120 * sin(a))
        val track = Math.toDegrees(atan2(-sin(a), cos(a)))
        tracker.onBluetooth("demo-remote-id", RemoteId.encode("PRETEND-DEMO", pos, 70.0, null, 6.3, track, mid, demoCount++), nowMs)
    }

    /**
     * Wi-Fi Aware: subscribes to the Remote ID service ("org.opendroneid.remoteid"); each drone's service info is a counter and
     * a message pack. Many phones have no Wi-Fi Aware; then a plain note says so and Bluetooth and beacons carry on.
     */
    @SuppressLint("MissingPermission")
    private fun startAware(notes: MutableList<String>) {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)) {
            notes += "This phone has no Wi-Fi Aware, so drones that send Remote ID only that way aren't heard."; return
        }
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
            notes += "Wi-Fi Aware needs Nearby Wi-Fi devices allowed in Android's settings for this app."; return
        }
        val wam = context.getSystemService(WifiAwareManager::class.java)
        if (wam == null || !wam.isAvailable) { notes += "Wi-Fi Aware is off right now (Wi-Fi off, or the phone is a hotspot), so it isn't listened to."; return }
        val main = Handler(Looper.getMainLooper())
        awareStarting = true
        runCatching {
            wam.attach(object : AttachCallback() {
                override fun onAttached(session: WifiAwareSession) {
                    if (!awareStarting) { session.close(); return }   // stopped while attaching
                    aware = session
                    session.subscribe(SubscribeConfig.Builder().setServiceName("org.opendroneid.remoteid").build(), object : DiscoverySessionCallback() {
                        override fun onServiceDiscovered(peer: PeerHandle, info: ByteArray?, filter: MutableList<ByteArray>?) {
                            if (info != null) tracker.onNan("nan-" + peer.hashCode(), info, System.currentTimeMillis())
                        }
                    }, main)
                }
                override fun onAttachFailed() {
                    awareStarting = false; Log.w(TAG, "Wi-Fi Aware attach failed")
                    if (_listening.value) _problem.value = listOfNotNull(_problem.value, "Wi-Fi Aware listening couldn't start.").joinToString(" ")
                }
            }, main)
        }.onFailure { Log.w(TAG, "Wi-Fi Aware", it); awareStarting = false; notes += "Wi-Fi Aware listening couldn't start." }
    }

    private fun heard(r: ScanResult) {
        val data = r.scanRecord?.getServiceData(uuid) ?: return
        tracker.onBluetooth(r.device.address, data, System.currentTimeMillis())
    }

    @SuppressLint("MissingPermission")
    private fun readWifi(wm: WifiManager) {
        if (Build.VERSION.SDK_INT < 30) return
        val now = System.currentTimeMillis()
        val bootUs = SystemClock.elapsedRealtimeNanos() / 1000
        runCatching { wm.scanResults }.getOrNull().orEmpty().forEach { r ->
            // a result from an older scan is dated by when it was seen, so it never looks newer than it is
            val seen = now - (bootUs - r.timestamp) / 1000
            r.informationElements.filter { it.id == 221 }.forEach { ie ->
                val b = ByteArray(ie.bytes.remaining()).also { ie.bytes.duplicate().get(it) }
                tracker.onWifi(r.BSSID ?: return@forEach, b, seen)
            }
        }
    }

    private companion object { const val TAG = "DroneSurvey" }
}
