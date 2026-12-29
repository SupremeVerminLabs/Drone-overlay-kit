package com.dronesurvey.app

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** The coroutine context every Compose test rule here runs the app's LaunchedEffects and rememberCoroutineScope in. */
object MainEffects {
    fun context(): CoroutineContext = EmptyCoroutineContext
}
