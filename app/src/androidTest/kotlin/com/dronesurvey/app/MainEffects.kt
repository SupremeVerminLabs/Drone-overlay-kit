package com.dronesurvey.app

import android.os.Handler
import android.os.Looper
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher

/**
 * The coroutine context every Compose test rule here runs the app's LaunchedEffects and rememberCoroutineScope in.
 *
 * Compose test rules default to an unconfined dispatcher: a screen coroutine that waits on background work (withContext(IO),
 * a flow fed from the demo drone's Dispatchers.Default scope, a DJI or MapLibre callback) carries on on that worker thread,
 * then recomposes and touches views or the map from there. In the app the effect dispatcher is the main thread, so that
 * never happens to a user. This queues those coroutines instead: Compose runs the queue on the UI thread when its clock
 * moves, and the pump below runs whatever is due every 16 ms on the main thread, so a test that sleeps still sees work end.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object MainEffects {
    @Volatile private var current: TestDispatcher? = null
    private val main = Handler(Looper.getMainLooper())
    private val pump = object : Runnable {
        override fun run() {
            runCatching { current?.scheduler?.runCurrent() }.onFailure { android.util.Log.w("DroneSurvey", "test effects pump", it) }
            main.postDelayed(this, 16)
        }
    }
    init { main.post(pump) }

    /** A new dispatcher for each rule, so one test's queue and clock never carry into the next. */
    fun context(): CoroutineContext = StandardTestDispatcher().also { current = it }
}
