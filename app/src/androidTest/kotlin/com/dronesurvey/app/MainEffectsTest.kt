@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.os.Looper
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * In the app, a coroutine started by the screen (LaunchedEffect, rememberCoroutineScope) always carries on on the main thread,
 * even after waiting on background work. The test rules must do the same: when such a coroutine carried on on a worker thread,
 * it recomposed and touched views and the map from there (CalledFromWrongThreadException in InspectionAppTest,
 * CalledFromWorkerThreadException in ScreenFitTest, PR 119's phone maps).
 */
@RunWith(AndroidJUnit4::class)
class MainEffectsTest {
    @get:Rule val compose = createComposeRule(MainEffects.context())

    @Test fun screenCoroutinesCarryOnOnTheMainThread() {
        val afterWork = MutableStateFlow<Thread?>(null)
        val afterFlow = MutableStateFlow<Thread?>(null)
        val fed = MutableStateFlow(0)
        compose.setContent {
            LaunchedEffect(Unit) {
                withContext(Dispatchers.Default) { Thread.sleep(50) }
                afterWork.value = Thread.currentThread()
            }
            LaunchedEffect(Unit) { fed.collect { if (it == 1) afterFlow.value = Thread.currentThread() } }
        }
        compose.waitForIdle()
        // a value from a background scope, like the demo drone's telemetry
        kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch { fed.value = 1 }
        compose.waitUntil(5_000) { afterWork.value != null && afterFlow.value != null }
        val main = Looper.getMainLooper().thread
        assertEquals("after withContext(Dispatchers.Default)", main.name, afterWork.value?.name)
        assertEquals("after a value from Dispatchers.Default", main.name, afterFlow.value?.name)
    }
}
