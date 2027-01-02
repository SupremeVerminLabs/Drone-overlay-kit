package com.dronesurvey.app

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import kotlinx.coroutines.cancel

/**
 * Shared helpers for the emulator acceptance tests (Astra pack 02). Test code only: nothing here changes the app, and
 * nothing here can reach a real drone (the demo drone is a pure-maths simulation; the DJI SDK doesn't load on x86_64).
 */
internal object Ds {
    const val TAG = "DS-TREE"   // the CI log step keeps lines with this tag

    val instr get() = InstrumentationRegistry.getInstrumentation()
    val ctx: Context get() = instr.targetContext

    fun log(msg: String) { Log.i(TAG, msg) }

    /** Runs a shell command as the shell user and returns its output (reading it to the end waits for the command). */
    fun shell(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instr.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }

    /** Saves a screenshot the CI job pulls into its artifacts and prints into the log. */
    fun shot(name: String) { shell("screencap -p /data/local/tmp/ds_$name.png") }

    // MainActivity keeps one AppState for the whole process (companion field "holder"). Tests that need their own saved
    // settings drop it first, so the next launch builds a fresh one from the seeded preferences.
    private val holderField by lazy { MainActivity::class.java.getDeclaredField("holder").apply { isAccessible = true } }
    fun appOrNull(): AppState? = holderField.get(null) as AppState?
    fun app(): AppState = appOrNull() ?: error("MainActivity hasn't built its AppState yet")

    /** Stops the old AppState's demo drone and coroutines and forgets it. Call with no activity open. */
    fun resetApp() {
        com.dronesurvey.app.ui.MenuPlace.reset()
        val old = appOrNull() ?: return
        runCatching { (field(old, "demo").get(old) as DemoDrone?)?.stop() }
        runCatching { old.scope.cancel() }
        holderField.set(null, null)
    }

    /** Saved settings for the next launch: demo on, safety notes already read. Keys as SettingsStore writes them. */
    fun seed(demo: Boolean = true, sun: Boolean = false) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("json",
            """{"safetyOk":true,"demo":$demo,"ar":true,"sun":$sun,"freeRemote":true,"map":{"base":"base:osm","footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
    }

    fun demoDrone(): DemoDrone = app().source.value as? DemoDrone ?: error("the screen's drone is not the demo drone: ${app().source.value}")

    fun field(o: Any, name: String) = o.javaClass.getDeclaredField(name).apply { isAccessible = true }

    /** Runs [block] on the demo drone's simulation under the demo drone's own lock (its 100 ms loop uses the same lock). */
    fun <T> withSim(block: (DemoSim) -> T): T {
        val d = demoDrone()
        val lock = field(d, "lock").get(d)!!
        val sim = field(d, "sim").get(d) as DemoSim
        return synchronized(lock) { block(sim) }
    }

    fun simPhase(): DemoSim.Phase = withSim { it.phase }

    /**
     * Puts the demo drone straight into "waiting for landing confirm" (0.6 m up, as DemoSim stops there), optionally
     * [farM] metres north of home so a second warning ("... ft from home") shows under the landing one.
     */
    fun demoWaitingForLandingConfirm(farM: Double? = null) = withSim { s ->
        field(s, "phase").set(s, DemoSim.Phase.WAIT_CONFIRM)
        field(s, "phaseTime").set(s, 0.0)
        field(s, "height").set(s, DemoSim.CONFIRM_HEIGHT_M)
        if (farM != null) {
            val home = field(s, "home").get(s) as LatLon
            field(s, "pos").set(s, Geo.fromEastNorth(home, 0.0, farM))
        }
    }
}
