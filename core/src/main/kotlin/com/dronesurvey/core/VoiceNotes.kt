package com.dronesurvey.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Spoken field notes: hold the Note button in flight and talk; the audio is kept as a WAV file and the note is pinned in
 * My spots where the middle of the camera picture met the ground. The spot's note holds the words (when the phone could
 * turn them into text) and the audio file's name, so the KML stays readable in Google Earth and the app can find the audio.
 */
object VoiceNotes {
    /** The button must be held this long, finger still on it, before anything is recorded: a brush past it does nothing. */
    const val ARM_MS = 600L
    /** Recordings shorter than this are thrown away as a slip of the finger. */
    const val MIN_RECORD_MS = 800L
    /** A held button stops recording on its own after this, so a stuck press doesn't fill the phone. */
    const val MAX_RECORD_MS = 60_000L
    const val SAMPLE_RATE = 16_000
    const val DIR = "voice-notes"

    private val AUDIO = Regex("""\[audio ([A-Za-z0-9._-]+\.wav)]""")
    private val SAID = Regex("""^Voice note: "(.*)", """)

    /** "voice-20261229-042706.wav" (UTC), unique to the second. */
    fun fileName(epochMs: Long): String =
        "voice-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(epochMs)) + ".wav"

    /** The spot's note: the words in quotes (or a plain label with none), where it was pinned, and the audio file's name. */
    fun note(words: String?, where: String, audioFile: String): String {
        // the quotes and brackets are what [words] and [audioFile] read back, so they are kept out of the words themselves
        val w = words?.replace('"', '\'')?.replace('[', '(')?.replace(']', ')')?.trim()?.takeIf { it.isNotEmpty() }
        return (if (w != null) "Voice note: \"$w\", " else "Voice note (no text), ") + where + " [audio $audioFile]"
    }

    /** The audio file named in a spot's note, or null for a spot that isn't a voice note. */
    fun audioFile(note: String): String? = AUDIO.find(note)?.groupValues?.get(1)

    /** The spoken words in a voice note's spot note, or null when there were none. */
    fun words(note: String): String? = SAID.find(note)?.groupValues?.get(1)

    /** A 44-byte WAV header for 16-bit mono PCM at [sampleRate] with [dataBytes] of samples after it. */
    fun wavHeader(dataBytes: Int, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(dataBytes)
        return b.array()
    }

    /** Milliseconds of audio in [dataBytes] of 16-bit mono PCM. */
    fun durationMs(dataBytes: Long, sampleRate: Int = SAMPLE_RATE): Long = dataBytes * 1000 / (sampleRate * 2L)
}
