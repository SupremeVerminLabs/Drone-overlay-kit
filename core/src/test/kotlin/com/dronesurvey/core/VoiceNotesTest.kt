package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceNotesTest {
    @Test fun noteKeepsWordsAndAudioAndReadsBack() {
        val n = VoiceNotes.note("dead oak by the gate [check] \"soon\"", "camera centre, 40 ft from the drone", "voice-20261229-042706.wav")
        assertEquals("Voice note: \"dead oak by the gate (check) 'soon'\", camera centre, 40 ft from the drone [audio voice-20261229-042706.wav]", n)
        assertEquals("voice-20261229-042706.wav", VoiceNotes.audioFile(n))
        assertEquals("dead oak by the gate (check) 'soon'", VoiceNotes.words(n))
    }

    @Test fun noWordsStillNamesTheAudio() {
        val n = VoiceNotes.note("  ", "at the drone", "voice-1.wav")
        assertEquals("Voice note (no text), at the drone [audio voice-1.wav]", n)
        assertNull(VoiceNotes.words(n))
        assertEquals("voice-1.wav", VoiceNotes.audioFile(n))
    }

    @Test fun ordinarySpotsAreNotVoiceNotes() {
        assertNull(VoiceNotes.audioFile("drone position, 120 ft up"))
        assertNull(VoiceNotes.audioFile("see [audio ../../etc/passwd]"))
    }

    @Test fun survivesTheSpotsKml() {
        val n = VoiceNotes.note("fence down", "at the drone", "voice-20261229-042706.wav")
        val back = Spots.fromDocument(Kml.parseAny(Spots.toKml(listOf(Spot("Spot 1", LatLon(38.9, -120.8), n))).toByteArray()))
        assertEquals("voice-20261229-042706.wav", VoiceNotes.audioFile(back[0].note))
        assertEquals("fence down", VoiceNotes.words(back[0].note))
    }

    @Test fun fileNameIsUtcAndHeaderIsWav() {
        assertEquals("voice-20261229-042706.wav", VoiceNotes.fileName(1798518426000L))
        val h = VoiceNotes.wavHeader(32_000)
        assertEquals(44, h.size)
        assertEquals("RIFF", String(h, 0, 4)); assertEquals("WAVE", String(h, 8, 4)); assertEquals("data", String(h, 36, 4))
        assertEquals(32_000 + 36, java.nio.ByteBuffer.wrap(h, 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(1000L, VoiceNotes.durationMs(32_000))
    }
}
