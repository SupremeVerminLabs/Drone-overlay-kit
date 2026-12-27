package com.dronesurvey.app.fork

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import com.dronesurvey.core.LowBattery
import com.dronesurvey.core.LowBatteryAlert
import com.dronesurvey.core.Telemetry
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The drone's own low-battery return home (core/LowBattery.kt), watched from its telemetry and said aloud. Read only: nothing
 * here starts, confirms or cancels DJI's countdown. Once the drone is returning, Cancel return home on the alert uses the
 * flight column's existing Stop return home path.
 */
class LowBatteryWatch(private val context: Context, scope: CoroutineScope, telemetry: StateFlow<Telemetry>) {
    private val _alert = MutableStateFlow<LowBatteryAlert?>(null)
    /** What to show now, or null. */
    val alert: StateFlow<LowBatteryAlert?> = _alert
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pending: String? = null
    /** Spoken warnings can be switched off by tests (the CI emulator has no voice). */
    var speak = true

    init {
        scope.launch {
            telemetry.collect { t ->
                val now = LowBattery.alert(t)
                val prev = _alert.value
                if (now != prev) _alert.value = now
                LowBattery.speech(prev, now)?.let { say(it) }
            }
        }
    }

    private fun say(text: String) {
        if (!speak) return
        val e = tts
        if (e != null && ttsReady) { runCatching { e.speak(text, TextToSpeech.QUEUE_FLUSH, null, "low-battery") }; return }
        pending = text
        if (e == null) tts = runCatching {
            TextToSpeech(context.applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    runCatching { tts?.setLanguage(Locale.US) }
                    pending?.let { p -> runCatching { tts?.speak(p, TextToSpeech.QUEUE_FLUSH, null, "low-battery") } }
                } else Log.w(TAG, "no text-to-speech on this phone")
                pending = null
            }
        }.getOrNull()
    }

    companion object { private const val TAG = "DroneSurvey/LowBattery" }
}
