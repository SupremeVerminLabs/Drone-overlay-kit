package com.dronesurvey.app.companion

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import com.dronesurvey.core.PairInfo
import com.dronesurvey.core.Pairing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.Inet4Address
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Finding the main phone without typing or a QR (docs/COMPANION.md, "Joining by itself"). The main phone shows itself on the
 * local network (mDNS) and over Bluetooth LE, and opens a Wi-Fi of its own when it has none. Neither carries the one-time
 * code: a phone that joins this way is let in only when the pilot allows it on the main phone (once; it is remembered).
 */
object NearbyJoin {
    const val SERVICE_TYPE = "_dscompanion._tcp."
    /** The Bluetooth service and its one readable value: [PairInfo.nearby] as text. */
    val SERVICE: UUID = UUID.fromString("6b0d1a52-3f4e-4c1a-9d57-5e0c0f2a7d10")
    val INFO: UUID = UUID.fromString("6b0d1a53-3f4e-4c1a-9d57-5e0c0f2a7d10")
    private const val TAG = "DroneSurvey/NearbyJoin"
    internal fun log(m: String, e: Throwable? = null) { Log.i(TAG, m + (e?.let { ": ${it.message}" } ?: "")) }
}

/** The Wi-Fi the main phone opened itself: its name, password and whether it is WPA3 only. */
data class OwnWifi(val ssid: String, val pass: String, val wpa3: Boolean)

/** The main phone's side: shows it to second phones nearby while sharing. */
@SuppressLint("MissingPermission") // every call is in runCatching; a missing permission only means that way is off
class HostBeacon(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var nsd: NsdManager.RegistrationListener? = null
    private var gatt: BluetoothGattServer? = null
    private var adv: AdvertiseCallback? = null
    private var hotspot: WifiManager.LocalOnlyHotspotReservation? = null
    private val _own = MutableStateFlow<OwnWifi?>(null)
    /** The Wi-Fi this phone opened, or null. */
    val own: StateFlow<OwnWifi?> = _own
    /** Bluetooth reads come in pieces; each phone gets the value it started reading. */
    private val reading = HashMap<String, ByteArray>()
    @Volatile var info: () -> PairInfo? = { null }

    /** Starts mDNS and Bluetooth. Returns why a way couldn't start, or null when both did. */
    fun start(port: Int, name: String, fp: String): String? {
        val problems = mutableListOf<String>()
        runCatching {
            val m = ctx.getSystemService(NsdManager::class.java)
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(s: NsdServiceInfo?) { NearbyJoin.log("mDNS on as ${s?.serviceName}") }
                override fun onRegistrationFailed(s: NsdServiceInfo?, code: Int) { NearbyJoin.log("mDNS failed $code") }
                override fun onServiceUnregistered(s: NsdServiceInfo?) {}
                override fun onUnregistrationFailed(s: NsdServiceInfo?, code: Int) {}
            }
            m.registerService(NsdServiceInfo().apply {
                serviceName = name.ifBlank { "Main phone" }; serviceType = NearbyJoin.SERVICE_TYPE; this.port = port
                setAttribute("f", fp); setAttribute("v", com.dronesurvey.core.CompanionWire.PROTOCOL.toString())
            }, NsdManager.PROTOCOL_DNS_SD, l)
            nsd = l
        }.onFailure { NearbyJoin.log("mDNS", it); problems += "the local network" }
        runCatching { startBluetooth() }.onFailure { NearbyJoin.log("Bluetooth", it); problems += "Bluetooth (${it.message ?: "off"})" }
        return problems.takeIf { it.isNotEmpty() }?.let { "Can't show this phone over ${it.joinToString(" or ")}. The QR and code still work." }
    }

    private fun startBluetooth() {
        val bm = ctx.getSystemService(BluetoothManager::class.java)
        val adapter = bm?.adapter ?: error("no Bluetooth")
        if (!adapter.isEnabled) error("Bluetooth is off")
        val advertiser = adapter.bluetoothLeAdvertiser ?: error("no Bluetooth LE advertising")
        val server = bm.openGattServer(ctx, object : BluetoothGattServerCallback() {
            override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, ch: BluetoothGattCharacteristic) {
                val key = device.address
                val v = synchronized(reading) {
                    if (offset == 0) reading[key] = (info()?.nearby()?.toQr() ?: "").toByteArray()
                    reading[key] ?: ByteArray(0)
                }
                val part = if (offset < v.size) v.copyOfRange(offset, v.size) else ByteArray(0)
                runCatching { gatt?.sendResponse(device, requestId, android.bluetooth.BluetoothGatt.GATT_SUCCESS, offset, part) }
            }
        }) ?: error("no Bluetooth server")
        gatt = server
        server.addService(BluetoothGattService(NearbyJoin.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(BluetoothGattCharacteristic(NearbyJoin.INFO, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ))
        })
        val cb = object : AdvertiseCallback() {
            override fun onStartFailure(errorCode: Int) { NearbyJoin.log("advertising failed $errorCode") }
        }
        advertiser.startAdvertising(
            AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY).setConnectable(true)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM).build(),
            AdvertiseData.Builder().addServiceUuid(ParcelUuid(NearbyJoin.SERVICE)).setIncludeDeviceName(false).build(), cb)
        adv = cb
    }

    /**
     * Opens a Wi-Fi only the phones that get its name and password can join (Android's local-only hotspot; no internet is
     * shared). [done] gets null once it is up, or why it couldn't open.
     */
    fun openOwnWifi(done: (String?) -> Unit) {
        if (hotspot != null) return done(null)
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return done("This phone has no Wi-Fi.")
        runCatching {
            wm.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) {
                    hotspot = r
                    val w = if (Build.VERSION.SDK_INT >= 30) {
                        val c = r.softApConfiguration
                        OwnWifi(c.ssid ?: "", c.passphrase ?: "", c.securityType == android.net.wifi.SoftApConfiguration.SECURITY_TYPE_WPA3_SAE)
                    } else {
                        @Suppress("DEPRECATION") val c = r.wifiConfiguration
                        OwnWifi(c?.SSID?.trim('"') ?: "", c?.preSharedKey?.trim('"') ?: "", false)
                    }
                    if (w.ssid.isEmpty() || w.pass.length < 8) { done("Its Wi-Fi opened without a usable name or password."); return }
                    _own.value = w
                    done(null)
                }
                override fun onStopped() { hotspot = null; _own.value = null }
                override fun onFailed(reason: Int) {
                    done(when (reason) {
                        WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE -> "It can't open its own Wi-Fi while its hotspot or another Wi-Fi mode is on."
                        WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED -> "This phone doesn't allow a hotspot."
                        WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL -> "No free Wi-Fi channel for its own Wi-Fi."
                        else -> "It couldn't open its own Wi-Fi (code $reason)."
                    })
                }
            }, main)
        }.onFailure { done(if (it is SecurityException) "It needs the Nearby devices or location permission to open its own Wi-Fi." else "It couldn't open its own Wi-Fi: ${it.message}") }
    }

    fun stop() {
        nsd?.let { l -> runCatching { ctx.getSystemService(NsdManager::class.java).unregisterService(l) } }; nsd = null
        adv?.let { cb -> runCatching { ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeAdvertiser?.stopAdvertising(cb) } }; adv = null
        gatt?.let { runCatching { it.close() } }; gatt = null
        hotspot?.let { runCatching { it.close() } }; hotspot = null; _own.value = null
        synchronized(reading) { reading.clear() }
    }
}

/** A main phone this phone found nearby, and how: "Same Wi-Fi" or "Bluetooth". */
data class FoundPhone(val pair: PairInfo, val via: String)

/** The second phone's side: looks for main phones on the local network and over Bluetooth while the join screen is open. */
@SuppressLint("MissingPermission")
class MainPhoneFinder(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val _found = MutableStateFlow<List<FoundPhone>>(emptyList())
    val found: StateFlow<List<FoundPhone>> = _found
    private var nsd: NsdManager.DiscoveryListener? = null
    private var scan: ScanCallback? = null
    private var reading: BluetoothGatt? = null
    private val lastRead = HashMap<String, Long>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    /** Starts looking. Returns why Bluetooth isn't looking, or null. */
    fun start(): String? {
        if (nsd != null || scan != null) return null
        runCatching {
            val m = ctx.getSystemService(NsdManager::class.java)
            val l = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(t: String?) {}
                override fun onDiscoveryStopped(t: String?) {}
                override fun onStartDiscoveryFailed(t: String?, code: Int) { NearbyJoin.log("mDNS search failed $code") }
                override fun onStopDiscoveryFailed(t: String?, code: Int) {}
                override fun onServiceFound(s: NsdServiceInfo) { main.post { resolveQueue.addLast(s); resolveNext() } }
                override fun onServiceLost(s: NsdServiceInfo) {
                    main.post { _found.update { l -> l.filterNot { it.via == VIA_WIFI && it.pair.name == s.serviceName } } }
                }
            }
            m.discoverServices(NearbyJoin.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
            nsd = l
        }.onFailure { NearbyJoin.log("mDNS search", it) }
        return runCatching { startScan(); null }.getOrElse { NearbyJoin.log("Bluetooth search", it); it.message ?: "Bluetooth is off" }
    }

    // Android resolves one service at a time
    private fun resolveNext() {
        if (resolving) return
        val s = resolveQueue.removeFirstOrNull() ?: return
        resolving = true
        @Suppress("DEPRECATION")
        runCatching {
            ctx.getSystemService(NsdManager::class.java).resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo?, code: Int) { main.post { resolving = false; resolveNext() } }
                override fun onServiceResolved(si: NsdServiceInfo) {
                    val ip = (si.host as? Inet4Address)?.hostAddress
                    val fp = si.attributes["f"]?.let { String(it) }
                    val v = si.attributes["v"]?.let { String(it) }
                    main.post {
                        resolving = false
                        if (ip != null && Pairing.isPrivateIpv4(ip) && v == com.dronesurvey.core.CompanionWire.PROTOCOL.toString())
                            add(FoundPhone(PairInfo(listOf(ip), si.port, "", si.serviceName.take(40), fp = fp?.takeIf { it.length == 64 }), VIA_WIFI))
                        resolveNext()
                    }
                }
            })
        }.onFailure { resolving = false }
    }

    private fun startScan() {
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: error("no Bluetooth")
        if (!adapter.isEnabled) error("Bluetooth is off")
        val scanner = adapter.bluetoothLeScanner ?: error("no Bluetooth LE")
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) { main.post { read(r.device) } }
            override fun onScanFailed(errorCode: Int) { NearbyJoin.log("scan failed $errorCode") }
        }
        scanner.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(NearbyJoin.SERVICE)).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        scan = cb
    }

    /** Reads one main phone's join info over Bluetooth (one at a time, again every 10 s at most). */
    private fun read(d: BluetoothDevice) {
        val now = SystemClock.elapsedRealtime()
        if (reading != null || now - (lastRead[d.address] ?: 0L) < 10_000) return
        lastRead[d.address] = now
        reading = d.connectGatt(ctx, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
                if (state == BluetoothProfile.STATE_CONNECTED) g.discoverServices() else done(g)
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val ch = g.getService(NearbyJoin.SERVICE)?.getCharacteristic(NearbyJoin.INFO)
                if (ch == null || !g.readCharacteristic(ch)) done(g)
            }
            @Deprecated("needed below Android 13")
            override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
                @Suppress("DEPRECATION") got(g, ch.value, status)
            }
            override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) = got(g, value, status)
            private fun got(g: BluetoothGatt, value: ByteArray?, status: Int) {
                val pair = if (status == BluetoothGatt.GATT_SUCCESS && value != null) PairInfo.fromQr(String(value)) else null
                main.post { if (pair != null) add(FoundPhone(pair, VIA_BT)) }
                g.disconnect(); done(g)
            }
            private fun done(g: BluetoothGatt) { runCatching { g.close() }; main.post { if (reading === g || reading == null) reading = null } }
        }, BluetoothDevice.TRANSPORT_LE)
    }

    /** Keeps one entry per main phone (by its key): its Wi-Fi addresses, plus its own Wi-Fi from Bluetooth when it has one. */
    private fun add(f: FoundPhone) = _found.update { list ->
        val same = list.firstOrNull { (f.pair.fp != null && it.pair.fp == f.pair.fp) || (f.pair.fp == null && it.pair.name == f.pair.name) }
        if (same == null) return@update list + f
        val merged = if (f.via == VIA_WIFI || same.via == VIA_WIFI) {
            val wifi = if (f.via == VIA_WIFI) f else same; val other = if (f.via == VIA_WIFI) same else f
            FoundPhone(wifi.pair.copy(addresses = (wifi.pair.addresses + other.pair.addresses).distinct().take(4),
                ssid = other.pair.ssid ?: wifi.pair.ssid, pass = other.pair.pass ?: wifi.pair.pass, wpa3 = other.pair.wpa3 || wifi.pair.wpa3), VIA_WIFI)
        } else f
        list.map { if (it === same) merged else it }
    }

    fun stop() {
        nsd?.let { l -> runCatching { ctx.getSystemService(NsdManager::class.java).stopServiceDiscovery(l) } }; nsd = null
        scan?.let { cb -> runCatching { ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(cb) } }; scan = null
        reading?.let { runCatching { it.close() } }; reading = null
        resolveQueue.clear(); resolving = false
        lastRead.clear()
        _found.value = emptyList()
    }

    companion object {
        const val VIA_WIFI = "Same Wi-Fi"
        const val VIA_BT = "Bluetooth"
    }
}

/**
 * Joins the Wi-Fi a main phone opened itself. Android shows one "Connect" prompt; nothing to type. Returns the network
 * (the link's sockets must be made on it, since it has no internet) or null with why in [why]. Close with [release].
 */
class OwnWifiJoin(private val ctx: Context) {
    private var cb: ConnectivityManager.NetworkCallback? = null

    suspend fun join(w: OwnWifi, why: (String) -> Unit): Network? {
        if (Build.VERSION.SDK_INT < 29) { why("This phone's Android is too old to join by itself. Join the Wi-Fi \"${w.ssid}\" in Settings (password ${w.pass}), then try again."); return null }
        release()
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val spec = android.net.wifi.WifiNetworkSpecifier.Builder().setSsid(w.ssid)
            .apply { if (w.wpa3) setWpa3Passphrase(w.pass) else setWpa2Passphrase(w.pass) }.build()
        val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(spec).build()
        return suspendCancellableCoroutine { c ->
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(n: Network) { if (c.isActive) c.resume(n) }
                override fun onUnavailable() { if (c.isActive) { why("Didn't join the main phone's Wi-Fi \"${w.ssid}\". Tap Connect when Android asks."); c.resume(null) } }
            }
            cb = callback
            runCatching { cm.requestNetwork(req, callback, 60_000) }.onFailure { why("Couldn't ask to join its Wi-Fi: ${it.message}"); if (c.isActive) c.resume(null) }
            c.invokeOnCancellation { release() }
        }
    }

    /** The gateway of the joined Wi-Fi: the main phone, when its address isn't known yet. */
    fun gateway(n: Network): String? = runCatching {
        ctx.getSystemService(ConnectivityManager::class.java).getLinkProperties(n)?.routes
            ?.firstNotNullOfOrNull { r -> (r.gateway as? Inet4Address)?.hostAddress?.takeIf { Pairing.isPrivateIpv4(it) } }
    }.getOrNull()

    fun release() {
        cb?.let { runCatching { ctx.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        cb = null
    }
}
