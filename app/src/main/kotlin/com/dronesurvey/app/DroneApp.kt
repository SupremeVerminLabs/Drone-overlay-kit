package com.dronesurvey.app

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log

/** Loads DJI's SDK as the app starts, the way DJI requires (before anything else touches it). */
class DroneApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // The phone's main processor type must be ARM: DJI ships no x86 64-bit code, and emulators that translate ARM still install x86_64 libraries
        DjiSupport.cpuSupported = Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("arm") == true
        if (DjiSupport.cpuSupported) {
            try {
                com.cySdkyc.clx.Helper.install(this)
                DjiSupport.loaded = true
            } catch (t: Throwable) {
                // never crash at start: demo mode, the map and the KMZ pins still work without DJI
                DjiSupport.loadError = t.javaClass.simpleName + ": " + (t.message ?: "")
                Log.e("DroneSurvey", "DJI SDK failed to load", t)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val s = com.dronesurvey.app.data.SettingsStore(this).settings.value
        com.dronesurvey.app.data.LocalData.set(s.localData)
        CrashReports.set(this, s.crashReports)
    }

    companion object { lateinit var instance: DroneApp; private set }
}

/** Whether DJI's SDK can run on this phone, and why not. */
object DjiSupport {
    @Volatile var cpuSupported = false
    @Volatile var loaded = false
    @Volatile var loadError: String? = null
    val available: Boolean get() = cpuSupported && loaded
}
