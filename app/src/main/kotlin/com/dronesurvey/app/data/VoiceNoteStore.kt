package com.dronesurvey.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.dronesurvey.core.VoiceNotes
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Records one voice note into a file. [stop] returns the milliseconds of audio kept, or below zero when the file couldn't be written. */
interface VoiceCapture {
    /** Starts writing to [file]; false when the microphone couldn't be opened. [onFail] runs (on any thread) if writing fails mid-note. */
    fun start(file: File, onFail: () -> Unit = {}): Boolean
    fun stop(): Long
}

/**
 * Spoken field notes (core VoiceNotes): the microphone, the audio files in the app's own storage, the phone's on-device
 * speech-to-text and playback. Only reads the microphone; it has no way to reach the drone or its controls.
 */
class VoiceNoteStore(private val context: Context) {
    val dir: File get() = File(context.filesDir, VoiceNotes.DIR).apply { mkdirs() }

    /** Swapped by the emulator tests, which have no microphone. */
    var capture: () -> VoiceCapture = { MicCapture() }
    /** Swapped by the emulator tests: the words in a recorded WAV file, or null when the phone can't say. */
    var transcribe: suspend (File) -> String? = { f -> onDeviceText(context, f) }
    /** Tests that swap [capture] for a fake say so, so no microphone permission is asked for. */
    var needsMicPermission = true

    fun micAllowed(): Boolean = !needsMicPermission ||
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun file(name: String): File? = File(dir, name).takeIf { it.isFile && it.parentFile == dir }

    // ---- playback ----
    private var player: MediaPlayer? = null
    private val _playing = MutableStateFlow<String?>(null)
    /** The audio file playing now, if any. */
    val playing: StateFlow<String?> = _playing

    /** Plays [name], or stops it when it is the one playing. Returns an error to show, or null. */
    fun togglePlay(name: String): String? {
        val was = _playing.value
        stopPlaying()
        if (was == name) return null
        val f = file(name) ?: return "That note's audio isn't on this phone."
        return try {
            player = MediaPlayer().apply {
                setDataSource(f.path); prepare()
                setOnCompletionListener { stopPlaying() }
                start()
            }
            _playing.value = name
            null
        } catch (e: Exception) { stopPlaying(); "Couldn't play the note: ${e.message}" }
    }

    fun stopPlaying() {
        runCatching { player?.release() }
        player = null
        _playing.value = null
    }

    companion object {
        private const val TAG = "DroneSurvey"

        /**
         * The words in a 16 kHz mono WAV file from the phone's on-device recognizer (Android 13 and later, when the phone has
         * one), so nothing is sent off the phone. Null when there is none, it heard nothing, or it took too long.
         */
        suspend fun onDeviceText(context: Context, wav: File): String? {
            if (Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return null
            return withTimeoutOrNull(20_000) {
                withContext(Dispatchers.Main) { recognise(context, wav) }
            }
        }

        @SuppressLint("NewApi")
        private suspend fun recognise(context: Context, wav: File): String? = suspendCancellableCoroutine { cont ->
            val pipe = ParcelFileDescriptor.createPipe()
            // the samples after the 44-byte header, fed through a pipe as the recognizer reads them
            val feeder = Thread {
                runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                        wav.inputStream().use { inp -> inp.skip(44); inp.copyTo(out) }
                    }
                }
            }
            val sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            fun done(text: String?) {
                runCatching { sr.destroy() }; runCatching { pipe[0].close() }
                if (cont.isActive) cont.resume(text)
            }
            // a segmented session runs to the end of the file, a piece of text per stretch of speech, so a pause doesn't cut it short
            val heard = ArrayList<String>()
            fun first(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            fun joined() = heard.joinToString(" ").takeIf { it.isNotBlank() }
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onSegmentResults(b: Bundle) { first(b)?.let { heard += it } }
                override fun onEndOfSegmentedSession() = done(joined())
                override fun onResults(b: Bundle?) { first(b)?.let { heard += it }; done(joined()) }
                override fun onError(error: Int) { Log.i(TAG, "voice note: speech-to-text stopped ($error)"); done(joined()) }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(b: Bundle?) {}
                override fun onEvent(t: Int, b: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, VoiceNotes.SAMPLE_RATE)
                .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            cont.invokeOnCancellation { runCatching { sr.destroy() }; runCatching { pipe[0].close() } }
            try {
                feeder.start()
                sr.startListening(intent)
            } catch (e: Exception) { Log.w(TAG, "voice note: recognizer failed", e); done(null) }
        }
    }
}

/** The phone's microphone as 16 kHz mono 16-bit PCM, written to a WAV file on its own thread. */
class MicCapture : VoiceCapture {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var bytes = 0L
    @Volatile private var failed = false

    @SuppressLint("MissingPermission")   // the button asks for the microphone before it starts a recording
    override fun start(file: File, onFail: () -> Unit): Boolean {
        val min = AudioRecord.getMinBufferSize(VoiceNotes.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, VoiceNotes.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4)
        } catch (e: Exception) { return false }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
        try { rec.startRecording() } catch (e: Exception) { rec.release(); return false }
        running = true; bytes = 0; failed = false
        thread = Thread {
            try {
                RandomAccessFile(file, "rw").use { out ->
                    out.setLength(0); out.write(VoiceNotes.wavHeader(0))
                    val buf = ByteArray(min)
                    while (running) {
                        val n = rec.read(buf, 0, buf.size)
                        if (n > 0) { out.write(buf, 0, n); bytes += n }
                    }
                    out.seek(0); out.write(VoiceNotes.wavHeader(bytes.toInt()))
                }
            } catch (e: Exception) {
                // a full or unwritable phone must end the note, not the app (an uncaught throw here kills the whole app in flight)
                Log.w("DroneSurvey", "voice note: write failed", e); running = false; failed = true
                onFail()
            } finally { runCatching { rec.stop() }; rec.release() }
        }.apply { name = "voice-note"; start() }
        return true
    }

    override fun stop(): Long {
        running = false
        thread?.join(2_000)
        thread = null
        return if (failed) -1 else VoiceNotes.durationMs(bytes)
    }
}
