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
 * BT5) and Wi-Fi beacons (Android 11+). Listening only; nothing is sent. All callbacks and [tick] run on the main thread.
 * shortcut: Wi-Fi NaN Remote ID isn't heard, and Wi-Fi beacons only every 30 s (Android's scan limit); add NaN if a drone needs it.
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
    private var wifiAskedAt = 0L
    private var demoCount = 0

    fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_FINE_LOCATION)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun allowed() = permissions().all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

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
        _problem.value = notes.joinToString(" ").takeIf { it.isNotEmpty() }
        _listening.value = true
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        ble?.let { cb -> runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(cb) } }
        wifi?.let { runCatching { context.unregisterReceiver(it) } }
        ble = null; wifi = null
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
