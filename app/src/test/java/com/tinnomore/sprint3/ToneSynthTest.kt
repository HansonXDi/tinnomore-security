package com.tinnomore.sprint3

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** 0.5.10: los cuatro sonidos de comparación suenan distinto y con un volumen parecido. */
class ToneSynthTest {
    private val rate = 48_000
    private fun render(kind: ToneKind, hz: Double, seconds: Double = 1.0): DoubleArray {
        val synth = ToneSynth(rate)
        return DoubleArray((rate * seconds).toInt()) { synth.next(kind, hz) }
    }
    private fun rms(x: DoubleArray) = sqrt(x.sumOf { it * it } / x.size)
    /** Energía relativa en una frecuencia (Goertzel). */
    private fun power(x: DoubleArray, hz: Double): Double {
        val k = 2 * cos(2 * PI * hz / rate); var s1 = 0.0; var s2 = 0.0
        for (v in x) { val s = v + k * s1 - s2; s2 = s1; s1 = s }
        return (s1 * s1 + s2 * s2 - k * s1 * s2) / x.size
    }

    @Test fun pureToneIsConcentratedAtItsFrequency() {
        val x = render(ToneKind.PURE, 4000.0)
        assertTrue(power(x, 4000.0) > 1000 * power(x, 5000.0))
        assertEquals(sqrt(0.5), rms(x), 0.01)
    }

    @Test fun noiseIsNarrowAroundTheFrequencyAndAsLoudAsTheTone() {
        val x = render(ToneKind.NOISE, 4000.0, 2.0).drop(rate / 2).toDoubleArray()
        assertTrue(power(x, 4000.0) > 10 * power(x, 8000.0))
        assertTrue(power(x, 4000.0) > 10 * power(x, 2000.0))
        assertEquals(sqrt(0.5), rms(x), 0.15)
        assertTrue(x.maxOf { abs(it) } < 4.0)
    }

    @Test fun pulsedToneHasSilentGaps() {
        val x = render(ToneKind.PULSED, 1000.0)
        val gap = x.slice((0.35 * rate).toInt() until (0.45 * rate).toInt())
        assertTrue(gap.all { it == 0.0 })
        assertTrue(rms(x.sliceArray((0.05 * rate).toInt() until (0.25 * rate).toInt())) > 0.6)
    }

    @Test fun warbleSpreadsEnergyAroundTheCenter() {
        val pure = render(ToneKind.PURE, 4000.0)
        val warble = render(ToneKind.WARBLE, 4000.0)
        assertTrue(power(warble, 4000.0) < 0.5 * power(pure, 4000.0))
        assertTrue(power(warble, 4150.0) > 10 * power(pure, 4150.0))
    }
}
