package com.tinnomore.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** 0.5.13: el sonómetro usa la calibración del CDD (90 dB SPL a 1 kHz = RMS 2500) y ponderación A. */
class SoundLevelMeterTest {
    private val rate = 44_100

    private fun tone(hz: Double, rms: Double, seconds: Double): ShortArray {
        val amp = rms * sqrt(2.0)
        return ShortArray((rate * seconds).toInt()) { (amp * sin(2 * PI * hz * it / rate)).roundToInt().toShort() }
    }

    private fun measure(vararg parts: ShortArray) = SoundLevelMeter(rate).apply { parts.forEach { process(it) } }

    @Test fun calibrationToneReadsNinetyDbA() {
        val m = measure(tone(1000.0, 2500.0, 2.0))
        assertEquals(90f, m.leq(), 0.5f)
        assertEquals(90f, m.lmax(), 0.5f)
        assertFalse(m.saturated)
    }

    @Test fun twentyDbLessSignalReadsTwentyDbLess() {
        assertEquals(70f, measure(tone(1000.0, 250.0, 2.0)).leq(), 0.5f)
    }

    @Test fun aWeightingAttenuatesLowFrequencies() {
        // Ponderación A normalizada: -19,1 dB a 100 Hz y -0,0 dB a 1 kHz.
        assertEquals(90f - 19.1f, measure(tone(100.0, 2500.0, 2.0)).leq(), 1.0f)
        assertEquals(-19.1, AWeighting(rate).gainDb(100.0, rate), 0.5)
        assertEquals(1.2, AWeighting(rate).gainDb(2500.0, rate), 0.5)
    }

    @Test fun aShortBangRaisesTheMaximumButNotTheAverage() {
        // 1 s fuerte (90 dB) y 9 s a 60 dB: el máximo es 90 y el promedio queda cerca de 80, no 90.
        val m = measure(tone(1000.0, 2500.0, 1.0), tone(1000.0, 2500.0 / 31.62, 9.0))
        assertEquals(90f, m.lmax(), 0.5f)
        assertEquals(80.0f, m.leq(), 0.6f)
        assertTrue(m.leq() < SAFE_THRESHOLD)
    }

    @Test fun clippingIsReported() {
        val m = measure(ShortArray(rate) { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE })
        assertTrue(m.saturated)
    }

    @Test fun silenceIsZero() {
        assertEquals(0f, measure(ShortArray(rate)).leq(), 0f)
    }

    private companion object { const val SAFE_THRESHOLD = 85f }
}
