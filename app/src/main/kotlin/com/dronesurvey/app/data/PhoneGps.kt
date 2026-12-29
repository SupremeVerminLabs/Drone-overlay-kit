package com.dronesurvey.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.dronesurvey.core.LatLon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The phone's own position, for the map and for pins when no drone is linked. */
data class PhoneFix(val position: LatLon, val accuracyM: Float?, val timeMs: Long)

/**
 * Follows the phone's GPS (and network location as a rough first fix) while the app is on screen. Read-only: it only
 * listens to Android's location service and sends nothing anywhere.
 */
class PhoneGps(context: Context) {
    private val ctx = context.applicationContext
    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val _fix = MutableStateFlow<PhoneFix?>(null)
    val fix: StateFlow<PhoneFix?> = _fix
    private var running = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) = offer(l)
        @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start() {
        if (running || !hasPermission()) return
        running = true
        // the last known fix shows straight away; live updates replace it
        runCatching { lm.getProviders(true).mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }.maxByOrNull { it.time }?.let(::offer) }
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching { if (lm.isProviderEnabled(p)) lm.requestLocationUpdates(p, 2000L, 2f, listener, Looper.getMainLooper()) }
        }
    }

    /** Full survey mode's GCP averaging: every GPS fix once a second, even standing still, while [on]. */
    @SuppressLint("MissingPermission")
    fun everyFix(on: Boolean) {
        if (!running) return
        runCatching {
            lm.removeUpdates(listener)
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (lm.isProviderEnabled(p)) lm.requestLocationUpdates(p, if (on) 1000L else 2000L, if (on) 0f else 2f, listener, Looper.getMainLooper())
            }
        }
    }

    /** Emulator tests only: a fix as if the phone's GPS gave it. */
    internal fun feedForTest(f: PhoneFix) { _fix.value = f }

    fun stop() {
        if (!running) return
        running = false
        runCatching { lm.removeUpdates(listener) }
    }

    /** Keeps the better of the current and the new fix: newer wins unless it is much less accurate and only a few seconds newer. */
    private fun offer(l: Location) {
        val p = LatLon(l.latitude, l.longitude).takeIf { it.valid } ?: return
        val acc = if (l.hasAccuracy()) l.accuracy else null
        val cur = _fix.value
        if (cur != null && l.time - cur.timeMs < 10_000 && acc != null && cur.accuracyM != null && acc > cur.accuracyM * 3 && acc > 30f) return
        _fix.value = PhoneFix(p, acc, l.time)
    }
}
