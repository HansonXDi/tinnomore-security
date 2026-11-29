package com.tinnomore

import com.tinnomore.sprint3.CustomAudioNames
import org.junit.Test
import org.junit.Assert.*

class CustomAudioNamesTest {
    @Test fun preservesOriginalNameAndUsesShortSuffix() {
        assertEquals("Mi canción favorita-Notch-4000Hz-12345678.wav",CustomAudioNames.output("Mi canción favorita.mp3",4000,"12345678-abcd"))
        assertEquals("Audio-Notch-500Hz-abcdefgh.wav",CustomAudioNames.output(".wav",500,"abcdefgh"))
    }
    @Test fun fileNameCannotEscapeDirectoryAndFitsUtf8Limit() {
        val result=CustomAudioNames.output("../carpeta/"+"🎵".repeat(120)+".mp3",12000,"abcdefgh")
        assertFalse(result.contains('/'));assertFalse(result.contains('\\'))
        assertTrue(result.toByteArray().size<255)
    }
    @Test fun readsFrequencyFromNewAndLegacyNamesOnly() {
        assertEquals(4000,CustomAudioNames.frequency("Tema-Notch-4000Hz-12345678.wav"))
        assertEquals(2000,CustomAudioNames.frequency("Notch-2000Hz-12345678-abcd-1234.wav"))
        assertEquals(8000,CustomAudioNames.frequency("Tema-Notch-4000Hz-xxxx-Notch-8000Hz-abcd.wav"))
        assertNull(CustomAudioNames.frequency("song4000.wav"))
        assertNull(CustomAudioNames.frequency("Notch-99999Hz-xxxx.wav"))
    }
}
