package com.tinnomore.util

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 0.5.13: sonómetro aproximado para el análisis de ruido ambiental.
 *
 * Antes se usaba `MediaRecorder.maxAmplitude`: el PICO de 10 s (un golpe o una tos bastaba para
 * marcar «peligroso»), con un desfase fijo de +90 dB que nunca podía pasar de 90 dB, y con la
 * fuente MIC, que en muchos teléfonos trae control automático de ganancia.
 *
 * Ahora:
 *  - Se graba PCM de 16 bits con `AudioSource.VOICE_RECOGNITION`. El CDD de Android pide que esa
 *    fuente no tenga control automático de ganancia y recomienda calibrarla para que 90 dB SPL a
 *    1 kHz den un RMS de 2500 (16 bits). Esa es la referencia que se usa aquí.
 *  - Se aplica ponderación A (la misma de los límites de exposición, como 85 dB(A)).
 *  - Se informa el nivel equivalente (Leq, energía promedio de los 10 s) y el máximo en bloques
 *    de 125 ms («rápido»), y si el micrófono se saturó.
 *
 * Es una estimación: el micrófono de un teléfono no está calibrado (error típico ±5 dB o más).
 */
class SoundLevelMeter(private val sampleRate: Int) {
    private val weighting = AWeighting(sampleRate)
    private val blockSize = max(1, sampleRate / 8)          // 125 ms
    private var totalEnergy = 0.0
    private var totalSamples = 0L
    private var blockEnergy = 0.0
    private var blockSamples = 0
    private var maxBlockMeanSquare = 0.0
    var clippedSamples = 0L
        private set

    fun process(samples: ShortArray, count: Int = samples.size) {
        for (i in 0 until count) {
            val raw = samples[i].toInt()
            if (raw >= CLIP || raw <= -CLIP) clippedSamples++
            val y = weighting.next(raw.toDouble())
            val e = y * y
            totalEnergy += e; totalSamples++
            blockEnergy += e; blockSamples++
            if (blockSamples == blockSize) {
                maxBlockMeanSquare = max(maxBlockMeanSquare, blockEnergy / blockSamples)
                blockEnergy = 0.0; blockSamples = 0
            }
        }
    }

    /** Nivel equivalente en dB(A) aproximados. */
    fun leq(): Float = if (totalSamples == 0L) 0f else toSpl(totalEnergy / totalSamples)

    /** Máximo de los bloques de 125 ms, en dB(A) aproximados. */
    fun lmax(): Float {
        val partial = if (blockSamples > 0) blockEnergy / blockSamples else 0.0
        return toSpl(max(maxBlockMeanSquare, partial))
    }

    /** Más de 0,1% de las muestras en el tope: el nivel real puede ser mayor que el informado. */
    val saturated: Boolean get() = totalSamples > 0 && clippedSamples * 1000 > totalSamples

    companion object {
        const val REFERENCE_RMS = 2500.0     // RMS de 16 bits que corresponde a 90 dB SPL (CDD de Android)
        const val REFERENCE_SPL = 90.0
        private const val CLIP = 32_700

        fun toSpl(meanSquare: Double): Float {
            if (meanSquare <= 0.0) return 0f
            val db = REFERENCE_SPL + 20.0 * log10(sqrt(meanSquare) / REFERENCE_RMS)
            return db.toFloat().coerceIn(0f, 140f)
        }
    }
}

/** Filtro de ponderación A (IEC 61672) como 6 secciones de primer orden con transformada bilineal. */
internal class AWeighting(sampleRate: Int) {
    private class Section(val b0: Double, val b1: Double, val a1: Double) {
        var x1 = 0.0; var y1 = 0.0
        fun next(x: Double): Double { val y = b0 * x + b1 * x1 - a1 * y1; x1 = x; y1 = y; return y }
    }

    private val sections: List<Section>
    private val gain: Double

    init {
        val k = 2.0 * sampleRate
        fun omega(f: Double) = k * tan(PI * minOf(f, sampleRate * 0.45) / sampleRate) // con pre-distorsión
        fun highPass(f: Double): Section { val w = omega(f); return Section(k / (k + w), -k / (k + w), (w - k) / (k + w)) }
        fun lowPass(f: Double): Section { val w = omega(f); return Section(w / (k + w), w / (k + w), (w - k) / (k + w)) }
        sections = listOf(highPass(20.598997), highPass(20.598997), highPass(107.65265), highPass(737.86223),
            lowPass(12194.217), lowPass(12194.217))
        gain = 1.0 / response(1000.0, sampleRate)
    }

    private fun response(f: Double, sampleRate: Int): Double {
        val w = 2 * PI * f / sampleRate
        var mag = 1.0
        for (s in sections) {
            // H(z) = (b0 + b1 z^-1) / (1 + a1 z^-1), evaluado en z = e^{jw}
            val nr = s.b0 + s.b1 * cos(w); val ni = -s.b1 * sin(w)
            val dr = 1 + s.a1 * cos(w); val di = -s.a1 * sin(w)
            mag *= hypot(nr, ni) / hypot(dr, di)
        }
        return mag
    }

    fun gainDb(f: Double, sampleRate: Int): Double = 20 * log10(abs(response(f, sampleRate) * gain))

    fun next(x: Double): Double {
        var y = x
        for (s in sections) y = s.next(y)
        return y * gain
    }
}
