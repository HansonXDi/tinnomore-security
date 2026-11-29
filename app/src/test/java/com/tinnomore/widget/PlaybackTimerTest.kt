package com.tinnomore.widget

import org.junit.Assert.*
import org.junit.Test

class PlaybackTimerTest {
    @Test fun pausesAndRepeatedCommandsDoNotInflateTherapyHours() {
        var now=1000L
        val timer=AudibleTimer { now }
        now+=3000 // generation time
        assertEquals(0L,timer.elapsedMs())
        timer.start(); timer.start()
        now+=1500
        timer.pause(); timer.pause()
        now+=60000
        assertEquals(1500L,timer.elapsedMs())
        timer.start(); now+=500
        assertEquals(2000L,timer.elapsedMs())
        timer.reset()
        assertEquals(0L,timer.elapsedMs())
    }
    @Test fun invalidConfigurationCannotBecomeAPlayableDefault() {
        assertFalse(TherapyAudioConfig(0,4000).valid())
        assertFalse(TherapyAudioConfig(1,0).valid())
        assertFalse(TherapyAudioConfig(1,4000,volumeDb=Float.NaN).valid())
        assertFalse(TherapyAudioConfig(1,4000,volumeDb=1f).valid())
        assertTrue(TherapyAudioConfig(1,4000,volumeDb=-12f).valid())
    }
}
