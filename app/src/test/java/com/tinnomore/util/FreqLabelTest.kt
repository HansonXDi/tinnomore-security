package com.tinnomore.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** 0.5.14: 1000 y 1500 Hz se veían los dos como «1k» por la división entera. */
class FreqLabelTest {
    @Test fun labelsKeepTheDecimal() {
        assertEquals("500 Hz", FrequencyPredictor.freqLabel(500))
        assertEquals("1 kHz", FrequencyPredictor.freqLabel(1000))
        assertEquals("1,5 kHz", FrequencyPredictor.freqLabel(1500))
        assertEquals("3 kHz", FrequencyPredictor.freqLabel(3000))
        assertEquals("6,3 kHz", FrequencyPredictor.freqLabel(6300))
        assertEquals("1,23 kHz", FrequencyPredictor.freqLabel(1234))
        assertEquals("1,5k", FrequencyPredictor.freqShortLabel(1500))
        assertEquals("250", FrequencyPredictor.freqShortLabel(250))
    }

    @Test fun standardAudiogramFrequenciesAreAllDistinct() {
        val freqs = listOf(125, 250, 500, 750, 1000, 1500, 2000, 3000, 4000, 6000, 8000)
        assertEquals(freqs.size, freqs.map(FrequencyPredictor::freqLabel).toSet().size)
        assertNotEquals(FrequencyPredictor.freqShortLabel(1000), FrequencyPredictor.freqShortLabel(1500))
    }
}
